package com.example.data.repository

import android.content.Context
import androidx.core.text.HtmlCompat
import com.example.core.AppErrorLogger
import com.example.data.local.DriveSyncPreferences
import com.example.data.local.OpenRouterPreferences
import com.example.data.local.WarningLettersSyncState
import com.example.data.model.AiProviderMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class WarningLetterIndexItem(
    val postedDate: String,
    val letterIssueDate: String,
    val firmName: String,
    val issuingOffice: String,
    val subject: String,
    val letterUrl: String
)

data class ParsedWarningLetterObservation(
    val obsSeqNumber: String,
    val postedDate: String,
    val letterIssueDate: String,
    val firmName: String,
    val feiNumber: String,
    val issuingOffice: String,
    val subjectCitation: String,
    val keyReferences: String,
    val summaryOfViolations: String,
    val category: String,
    val letterUrl: String,
    val status: String
)

data class WarningLettersSyncResult(
    val lettersChecked: Int,
    val newLettersProcessed: Int,
    val rowsAppended: Int,
    val engineLabel: String,
    val warningMessage: String? = null,
    val updatedState: WarningLettersSyncState
)

class FdaWarningLettersService(
    private val context: Context,
    private val drivePrefs: DriveSyncPreferences,
    private val driveService: GoogleDriveSheetsService = GoogleDriveSheetsService(),
    private val openRouterPrefs: OpenRouterPreferences = OpenRouterPreferences(context),
    private val openRouterService: OpenRouterService = OpenRouterService(),
    private val aiService: AiComplianceService = AiComplianceService(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {

    suspend fun syncToGoogleSheet(
        accessToken: String,
        onProgress: (String) -> Unit = {}
    ): Result<WarningLettersSyncResult> {
        return try {
            val driveState = drivePrefs.loadState()
            val bankSheetId = driveState.linkedBankSheetId
            if (bankSheetId.isNullOrBlank()) {
                val msg = "Link your US FDA Bank Google Sheet first (tap Drive 483s or Settings → Sync Drive Now)."
                drivePrefs.saveWarningSyncSnapshot(
                    label = "Waiting for US FDA Bank Sheet",
                    timestampMillis = 0L,
                    error = msg
                )
                return Result.success(
                    WarningLettersSyncResult(
                        lettersChecked = 0,
                        newLettersProcessed = 0,
                        rowsAppended = 0,
                        engineLabel = "None",
                        warningMessage = msg,
                        updatedState = drivePrefs.loadWarningLettersState()
                    )
                )
            }

            val pharmaOnly = drivePrefs.isWarningLettersPharmaOnly()
            onProgress("Fetching FDA Warning Letters list...")
            val allItems = fetchWarningLettersIndex()
            if (allItems.isEmpty()) {
                val msg = "FDA.gov returned no warning letter rows. Please try again later."
                drivePrefs.saveWarningSyncSnapshot(
                    label = "No rows returned • ${currentTimestamp()}",
                    timestampMillis = System.currentTimeMillis(),
                    error = msg
                )
                return Result.success(
                    WarningLettersSyncResult(
                        lettersChecked = 0,
                        newLettersProcessed = 0,
                        rowsAppended = 0,
                        engineLabel = "None",
                        warningMessage = msg,
                        updatedState = drivePrefs.loadWarningLettersState()
                    )
                )
            }

            val filteredItems = if (pharmaOnly) {
                allItems.filter { isPharmaRelated(it) }
            } else {
                allItems
            }

            val trackedUrls = drivePrefs.loadTrackedWarningLetterUrls().toMutableSet()
            val newCandidates = filteredItems
                .filter { isAllowedFdaUrl(it.letterUrl) && it.letterUrl !in trackedUrls }
                .take(MAX_LETTERS_PER_RUN)

            if (newCandidates.isEmpty()) {
                val stamp = currentTimestamp()
                val label = "Up to date • Checked $stamp"
                drivePrefs.saveWarningSyncSnapshot(
                    label = label,
                    timestampMillis = System.currentTimeMillis(),
                    error = null
                )
                return Result.success(
                    WarningLettersSyncResult(
                        lettersChecked = filteredItems.size,
                        newLettersProcessed = 0,
                        rowsAppended = 0,
                        engineLabel = "Up to date",
                        updatedState = drivePrefs.loadWarningLettersState()
                    )
                )
            }

            val parsedObservations = mutableListOf<ParsedWarningLetterObservation>()
            val processedUrls = mutableListOf<String>()
            var fetchFailures = 0
            var lastEngineLabel = "On-device"

            for ((idx, letter) in newCandidates.withIndex()) {
                onProgress("Reading letter ${idx + 1}/${newCandidates.size}: ${letter.firmName.take(26)}...")
                val letterText = try {
                    fetchLetterPlainText(letter.letterUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fetchFailures++
                    AppErrorLogger.log("WarningLetters", "Failed fetching ${letter.letterUrl}", e)
                    continue
                }

                if (letterText.length < 80) {
                    processedUrls.add(letter.letterUrl)
                    continue
                }

                onProgress("Extracting violations (${idx + 1}/${newCandidates.size}): ${letter.firmName.take(22)}...")
                val (obsList, engineUsed) = extractObservationsSmart(letter, letterText)
                lastEngineLabel = engineUsed
                if (obsList.isNotEmpty()) {
                    parsedObservations.addAll(obsList)
                    processedUrls.add(letter.letterUrl)
                } else {
                    // Fallback row ensures the letter still appears with its FDA summary metadata.
                    parsedObservations.add(buildMetadataFallbackObservation(letter, letterText))
                    processedUrls.add(letter.letterUrl)
                }

                if (idx < newCandidates.lastIndex) {
                    delay(FETCH_DELAY_MS)
                }
            }

            var rowsAppended = 0
            if (parsedObservations.isNotEmpty()) {
                onProgress("Updating '$TAB_TITLE' tab in US FDA Bank...")
                val actualTabTitle = driveService.ensureTabExists(accessToken, bankSheetId, TAB_TITLE)
                val existingRows = driveService.readSheetRows(accessToken, bankSheetId, actualTabTitle, "A:Z")
                val headerMissing = existingRows.isEmpty() || existingRows.first().all { it.isBlank() }
                if (headerMissing) {
                    driveService.ensureHeaders(accessToken, bankSheetId, actualTabTitle, SHEET_HEADERS)
                }

                val dataRows = existingRows.drop(if (headerMissing) 0 else 1)
                val existingKeys = dataRows.mapNotNull { row ->
                    val obsNum = row.getOrNull(0)?.trim().orEmpty()
                    val issueDate = row.getOrNull(2)?.trim().orEmpty()
                    val firm = row.getOrNull(3)?.trim().orEmpty()
                    val url = row.getOrNull(10)?.trim().orEmpty()
                    if (obsNum.isEmpty() && firm.isEmpty()) return@mapNotNull null
                    compositeKey(url.ifBlank { firm }, issueDate, obsNum)
                }.toSet()

                val rowsToAppend = parsedObservations
                    .distinctBy { compositeKey(it.letterUrl.ifBlank { it.firmName }, it.letterIssueDate, it.obsSeqNumber) }
                    .filter { compositeKey(it.letterUrl.ifBlank { it.firmName }, it.letterIssueDate, it.obsSeqNumber) !in existingKeys }
                    .map { it.toSheetRow() }

                if (rowsToAppend.isNotEmpty()) {
                    driveService.appendRows(
                        accessToken = accessToken,
                        spreadsheetId = bankSheetId,
                        sheetTitle = actualTabTitle,
                        rows = rowsToAppend,
                        columnCount = SHEET_HEADERS.size
                    )
                    rowsAppended = rowsToAppend.size
                }
            }

            // Persist processed URLs only after Google Sheet write succeeded.
            if (processedUrls.isNotEmpty()) {
                trackedUrls.addAll(processedUrls)
                drivePrefs.saveTrackedWarningLetterUrls(trackedUrls)
            }

            val stamp = currentTimestamp()
            val warning = when {
                fetchFailures > 0 && processedUrls.isEmpty() ->
                    "Could not download $fetchFailures warning letter page(s) from FDA.gov."
                fetchFailures > 0 ->
                    "Added $rowsAppended violation row(s); $fetchFailures letter page(s) failed to download."
                else -> null
            }
            val label = "Synced $stamp • +${processedUrls.size} letter(s), +$rowsAppended row(s) ($lastEngineLabel)"
            drivePrefs.saveWarningSyncSnapshot(
                label = label,
                timestampMillis = System.currentTimeMillis(),
                error = warning
            )

            Result.success(
                WarningLettersSyncResult(
                    lettersChecked = filteredItems.size,
                    newLettersProcessed = processedUrls.size,
                    rowsAppended = rowsAppended,
                    engineLabel = lastEngineLabel,
                    warningMessage = warning,
                    updatedState = drivePrefs.loadWarningLettersState()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppErrorLogger.log("WarningLetters", "Warning Letters sync failed", e)
            val errMsg = AppErrorLogger.formatUserError(e, "FDA Warning Letters sync failed.")
            drivePrefs.saveWarningSyncSnapshot(
                label = drivePrefs.loadWarningLettersState().lastSyncLabel,
                timestampMillis = drivePrefs.getLastWarningSyncTimeMillis(),
                error = errMsg
            )
            Result.failure(e)
        }
    }

    private suspend fun fetchWarningLettersIndex(): List<WarningLetterIndexItem> = withContext(Dispatchers.IO) {
        val fromJson = runCatching { fetchFromJsonFeed() }
            .onFailure { AppErrorLogger.log("WarningLetters", "JSON feed fetch failed, trying HTML fallback", it) }
            .getOrDefault(emptyList())
        if (fromJson.isNotEmpty()) return@withContext fromJson
        fetchFromHtmlTableFallback()
    }

    private fun fetchFromJsonFeed(): List<WarningLetterIndexItem> {
        val body = executeFdaGet(FDA_WARNING_LETTERS_JSON_URL, "application/json")
        val root = JSONObject(body)
        val data = root.optJSONArray("data") ?: return emptyList()
        val items = mutableListOf<WarningLetterIndexItem>()

        for (i in 0 until data.length()) {
            val row = data.opt(i) ?: continue
            val item = when (row) {
                is JSONObject -> parseJsonObjectRow(row)
                is JSONArray -> parseJsonArrayRow(row)
                else -> null
            } ?: continue
            if (isAllowedFdaUrl(item.letterUrl) && item.firmName.isNotBlank()) {
                items.add(item)
            }
            if (items.size >= MAX_INDEX_SCAN) break
        }
        return items
    }

    private fun parseJsonObjectRow(obj: JSONObject): WarningLetterIndexItem? {
        val postedHtml = obj.optString("field_posted_date").ifBlank { obj.optString("posted_date") }
        val issueHtml = obj.optString("field_letter_issue_datetime").ifBlank { obj.optString("letter_issue_date") }
        val companyHtml = obj.optString("field_company_name_testimonial").ifBlank {
            obj.optString("company_name").ifBlank { obj.optString("title") }
        }
        val officeHtml = obj.optString("field_issuing_office").ifBlank { obj.optString("issuing_office") }
        val subjectHtml = obj.optString("field_subject").ifBlank { obj.optString("subject") }
        val url = extractFirstFdaHref(companyHtml).ifBlank { extractFirstFdaHref(obj.toString()) }
        if (url.isBlank()) return null
        return WarningLetterIndexItem(
            postedDate = stripHtml(postedHtml),
            letterIssueDate = stripHtml(issueHtml),
            firmName = stripHtml(companyHtml),
            issuingOffice = stripHtml(officeHtml),
            subject = stripHtml(subjectHtml),
            letterUrl = normalizeFdaUrl(url)
        )
    }

    private fun parseJsonArrayRow(arr: JSONArray): WarningLetterIndexItem? {
        if (arr.length() < 4) return null
        val postedHtml = arr.optString(0)
        val issueHtml = arr.optString(1)
        val companyHtml = arr.optString(2)
        val officeHtml = arr.optString(3)
        val subjectHtml = if (arr.length() > 4) arr.optString(4) else ""
        val url = extractFirstFdaHref(companyHtml).ifBlank {
            extractFirstFdaHref(postedHtml).ifBlank { extractFirstFdaHref(issueHtml) }
        }
        if (url.isBlank()) return null
        return WarningLetterIndexItem(
            postedDate = stripHtml(postedHtml),
            letterIssueDate = stripHtml(issueHtml),
            firmName = stripHtml(companyHtml),
            issuingOffice = stripHtml(officeHtml),
            subject = stripHtml(subjectHtml),
            letterUrl = normalizeFdaUrl(url)
        )
    }

    private fun fetchFromHtmlTableFallback(): List<WarningLetterIndexItem> {
        val html = executeFdaGet(FDA_WARNING_LETTERS_PAGE_URL, "text/html")
        val rowRegex = Regex("<tr[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE)
        val cellRegex = Regex("<td[^>]*>([\\s\\S]*?)</td>", RegexOption.IGNORE_CASE)
        val items = mutableListOf<WarningLetterIndexItem>()

        for (rowMatch in rowRegex.findAll(html)) {
            val cells = cellRegex.findAll(rowMatch.groupValues[1]).map { it.groupValues[1] }.toList()
            if (cells.size < 4) continue
            val url = extractFirstFdaHref(cells[2]).ifBlank { extractFirstFdaHref(cells[0]) }
            if (url.isBlank()) continue
            val normalizedUrl = normalizeFdaUrl(url)
            if (!isAllowedFdaUrl(normalizedUrl)) continue
            val firm = stripHtml(cells[2])
            if (firm.isBlank()) continue
            items.add(
                WarningLetterIndexItem(
                    postedDate = stripHtml(cells[0]),
                    letterIssueDate = stripHtml(cells[1]),
                    firmName = firm,
                    issuingOffice = stripHtml(cells[3]),
                    subject = if (cells.size > 4) stripHtml(cells[4]) else "",
                    letterUrl = normalizedUrl
                )
            )
            if (items.size >= MAX_INDEX_SCAN) break
        }
        return items
    }

    private suspend fun fetchLetterPlainText(url: String): String = withContext(Dispatchers.IO) {
        require(isAllowedFdaUrl(url)) { "Blocked non-FDA URL." }
        val html = executeFdaGet(url, "text/html")
        val withoutNoise = html
            .replace(SCRIPT_REGEX, " ")
            .replace(STYLE_REGEX, " ")
            .replace(NAV_REGEX, " ")
            .replace(FOOTER_REGEX, " ")
            .replace(HEADER_REGEX, " ")
            .replace(ASIDE_REGEX, " ")

        val mainContent = MAIN_TAG_REGEX.find(withoutNoise)?.groupValues?.getOrNull(1)
            ?: ARTICLE_TAG_REGEX.find(withoutNoise)?.groupValues?.getOrNull(1)
            ?: withoutNoise

        val formatted = mainContent
            .replace(Regex("</?(?:p|div|li|br|h[1-6]|tr)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .let { stripHtml(it, preserveNewlines = true) }

        formatted
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .take(MAX_LETTER_TEXT_CHARS)
    }

    private fun executeFdaGet(url: String, acceptHeader: String): String {
        require(isAllowedFdaUrl(url)) { "URL must belong to https://www.fda.gov/" }
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept", acceptHeader)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val finalUrl = response.request.url.toString()
            if (!isAllowedFdaUrl(finalUrl)) {
                throw IOException("Blocked redirect outside www.fda.gov.")
            }
            if (!response.isSuccessful) {
                throw IOException("FDA.gov returned HTTP ${response.code}.")
            }
            val body = response.body?.string().orEmpty()
            if (body.length > MAX_RESPONSE_BYTES) {
                return body.take(MAX_RESPONSE_BYTES)
            }
            return body
        }
    }

    private suspend fun extractObservationsSmart(
        letter: WarningLetterIndexItem,
        rawText: String
    ): Pair<List<ParsedWarningLetterObservation>, String> {
        val mode = openRouterPrefs.loadProviderMode()
        return when (mode) {
            AiProviderMode.OPENROUTER -> {
                val apiKey = openRouterPrefs.getEffectiveApiKey()
                if (apiKey.isNotEmpty()) {
                    try {
                        val outcome = openRouterService.extractStructuredWarningLetters(
                            apiKey = apiKey,
                            preferredModelId = openRouterPrefs.loadSelectedModelId(),
                            autoSwitch = openRouterPrefs.loadAutoSwitch(),
                            cachedModels = openRouterPrefs.loadCachedModels(),
                            letter = letter,
                            rawText = rawText
                        )
                        if (outcome.data.isNotEmpty()) {
                            return outcome.data to "AI (OpenRouter)"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppErrorLogger.log("WarningLettersAi", "OpenRouter extraction failed for ${letter.firmName}; using offline parser", e)
                    }
                }
                parseOffline(letter, rawText) to "On-device fallback"
            }

            AiProviderMode.GEMINI -> {
                try {
                    val aiList = aiService.extractStructuredWarningLetters(letter, rawText)
                    if (aiList.isNotEmpty()) {
                        return aiList to "AI (Gemini)"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppErrorLogger.log("WarningLettersAi", "Gemini extraction failed for ${letter.firmName}; using offline parser", e)
                }
                parseOffline(letter, rawText) to "On-device fallback"
            }

            AiProviderMode.OFFLINE -> parseOffline(letter, rawText) to "On-device"
        }
    }

    private fun parseOffline(
        letter: WarningLetterIndexItem,
        rawText: String
    ): List<ParsedWarningLetterObservation> {
        val fei = FEI_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty()
        val cfrAll = CFR_REGEX.findAll(rawText).map { it.value.trim() }.distinct().take(6).joinToString("; ")

        // Split numbered violation blocks such as "1. Your firm failed..." or "1) Your firm failed...".
        val matches = NUMBERED_VIOLATION_REGEX.findAll(rawText).toList()
        if (matches.isEmpty()) {
            return listOf(buildMetadataFallbackObservation(letter, rawText, fei, cfrAll))
        }

        val results = mutableListOf<ParsedWarningLetterObservation>()
        for (i in matches.indices) {
            val start = matches[i].range.first
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else minOf(rawText.length, start + 1800)
            val block = rawText.substring(start, end).trim()
            if (block.length < 60) continue
            val obsNum = matches[i].groupValues[1].trim()
            val firstSentence = block.substringAfter(matches[i].value).trim().lineSequence().firstOrNull().orEmpty().take(220)
            val blockCfrs = CFR_REGEX.findAll(block).map { it.value.trim() }.distinct().take(5).joinToString("; ")
            results.add(
                ParsedWarningLetterObservation(
                    obsSeqNumber = obsNum,
                    postedDate = letter.postedDate,
                    letterIssueDate = letter.letterIssueDate,
                    firmName = letter.firmName,
                    feiNumber = fei,
                    issuingOffice = letter.issuingOffice,
                    subjectCitation = firstSentence.ifBlank { letter.subject.ifBlank { "FDA Warning Letter Violation" } },
                    keyReferences = blockCfrs.ifBlank { cfrAll },
                    summaryOfViolations = block.replace(Regex("\\s+"), " ").take(900),
                    category = inferCategory(block + " " + letter.subject),
                    letterUrl = letter.letterUrl,
                    status = DEFAULT_STATUS
                )
            )
            if (results.size >= 12) break
        }
        return if (results.isNotEmpty()) results else listOf(buildMetadataFallbackObservation(letter, rawText, fei, cfrAll))
    }

    private fun buildMetadataFallbackObservation(
        letter: WarningLetterIndexItem,
        rawText: String,
        fei: String = FEI_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty(),
        cfrs: String = CFR_REGEX.findAll(rawText).map { it.value.trim() }.distinct().take(5).joinToString("; ")
    ): ParsedWarningLetterObservation = ParsedWarningLetterObservation(
        obsSeqNumber = "1",
        postedDate = letter.postedDate,
        letterIssueDate = letter.letterIssueDate,
        firmName = letter.firmName,
        feiNumber = fei,
        issuingOffice = letter.issuingOffice,
        subjectCitation = letter.subject.ifBlank { "FDA Warning Letter" },
        keyReferences = cfrs,
        summaryOfViolations = rawText.replace(Regex("\\s+"), " ").take(900),
        category = inferCategory(letter.subject + " " + letter.issuingOffice + " " + rawText.take(600)),
        letterUrl = letter.letterUrl,
        status = DEFAULT_STATUS
    )

    private fun isPharmaRelated(item: WarningLetterIndexItem): Boolean {
        val haystack = "${item.issuingOffice} ${item.subject} ${item.firmName}".lowercase(Locale.US)
        return PHARMA_KEYWORDS.any { it in haystack }
    }

    private fun extractFirstFdaHref(htmlSnippet: String): String {
        val match = HREF_REGEX.find(htmlSnippet) ?: return ""
        return match.groupValues[1].trim()
    }

    private fun normalizeFdaUrl(rawUrl: String): String {
        val clean = rawUrl.trim().replace("&amp;", "&")
        return when {
            clean.startsWith("https://www.fda.gov/") -> clean
            clean.startsWith("http://www.fda.gov/") -> "https://" + clean.removePrefix("http://")
            clean.startsWith("/") -> "https://www.fda.gov$clean"
            else -> clean
        }
    }

    private fun isAllowedFdaUrl(url: String): Boolean =
        url.startsWith("https://www.fda.gov/") && !url.contains(" ")

    private fun stripHtml(html: String, preserveNewlines: Boolean = false): String {
        val rawText = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
        return if (preserveNewlines) {
            rawText.replace(Regex("[\\t\\x0B\\f\\r ]+"), " ")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        } else {
            rawText.replace(Regex("\\s+"), " ").trim()
        }
    }

    private fun compositeKey(urlOrFirm: String, issueDate: String, obsNum: String): String {
        val u = urlOrFirm.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").takeLast(48)
        val d = issueDate.replace(Regex("[^0-9]"), "")
        val o = obsNum.trim().lowercase(Locale.US).replace(Regex("^0+"), "").ifBlank { "1" }
        return "$u|$d|$o"
    }

    private fun ParsedWarningLetterObservation.toSheetRow(): List<String> = listOf(
        obsSeqNumber,
        postedDate,
        letterIssueDate,
        firmName,
        feiNumber,
        issuingOffice,
        subjectCitation,
        keyReferences,
        summaryOfViolations,
        category,
        letterUrl,
        status
    )

    private fun currentTimestamp(): String =
        SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.getDefault()).format(Date())

    companion object {
        const val TAB_TITLE = "FDA Warning Letters"
        const val DEFAULT_STATUS = "Open - Warning Letter Issued"
        const val FDA_WARNING_LETTERS_JSON_URL = "https://www.fda.gov/files/api/datatables/static/warning-letters.json"
        const val FDA_WARNING_LETTERS_PAGE_URL =
            "https://www.fda.gov/inspections-compliance-enforcement-and-criminal-investigations/compliance-actions-and-activities/warning-letters"

        private const val USER_AGENT = "GMPilot-Android/1.0 (Regulatory Compliance Monitor)"
        private const val MAX_INDEX_SCAN = 120
        private const val MAX_LETTERS_PER_RUN = 8
        private const val MAX_LETTER_TEXT_CHARS = 32_000
        private const val MAX_RESPONSE_BYTES = 5_000_000
        private const val FETCH_DELAY_MS = 350L

        val SHEET_HEADERS = listOf(
            "Letter / Obs #",
            "Posted Date",
            "Letter Issue Date",
            "Firm Name",
            "FEI Number",
            "Issuing Office",
            "Subject / Citation",
            "Key References (21 CFR / SOPs / Equip)",
            "Summary of Specific Violations",
            "Category",
            "Letter URL",
            "Status"
        )

        const val AI_SYSTEM_PROMPT =
            "You are a senior pharmaceutical regulatory compliance analyst extracting structured violations " +
                "from an official US FDA Warning Letter. Return ONLY a valid JSON object (no markdown) " +
                "with key \"observations\" containing an array of objects, one per distinct violation/numbered citation. " +
                "Each object must have exact string keys: " +
                "obsNumber (\"1\", \"2\", \"3\"...), " +
                "feiNumber (7-10 digit FEI if stated in the letter, else \"\"), " +
                "subjectCitation (exact violation heading or 21 CFR citation sentence), " +
                "keyReferences (semicolon-separated 21 CFR clauses, SOPs, batches, equipment IDs, products), " +
                "summaryOfViolations (concise factual findings formatted as A) ... B) ... C) ...; no generic legal boilerplate), " +
                "category (e.g., \"CGMP / Quality Control\", \"Data Integrity\", \"Aseptic Processing\", \"Deviations / CAPA\", \"Equipment / Qualification\", \"Unapproved Drugs\"), " +
                "status (\"Open - Warning Letter Issued\")."

        fun buildAiUserPrompt(letter: WarningLetterIndexItem, rawText: String): String = buildString {
            appendLine("Firm Name: ${letter.firmName}")
            appendLine("Letter Issue Date: ${letter.letterIssueDate}")
            appendLine("Issuing Office: ${letter.issuingOffice}")
            appendLine("Subject: ${letter.subject}")
            appendLine("URL: ${letter.letterUrl}")
            appendLine()
            appendLine("FDA Warning Letter Text:")
            appendLine(rawText.take(28_000))
        }

        fun parseFromAiJsonArray(
            arr: JSONArray,
            letter: WarningLetterIndexItem
        ): List<ParsedWarningLetterObservation> = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val summary = obj.optString("summaryOfViolations").trim()
                val subject = obj.optString("subjectCitation").trim()
                if (summary.isBlank() && subject.isBlank()) continue
                add(
                    ParsedWarningLetterObservation(
                        obsSeqNumber = obj.optString("obsNumber").trim().ifBlank { "${i + 1}" },
                        postedDate = letter.postedDate,
                        letterIssueDate = letter.letterIssueDate,
                        firmName = letter.firmName,
                        feiNumber = obj.optString("feiNumber").trim(),
                        issuingOffice = letter.issuingOffice,
                        subjectCitation = subject.ifBlank { letter.subject.ifBlank { "FDA Warning Letter Violation" } },
                        keyReferences = obj.optString("keyReferences").trim(),
                        summaryOfViolations = summary.ifBlank { subject },
                        category = obj.optString("category").trim()
                            .ifBlank { inferCategory(subject + " " + summary + " " + letter.subject) },
                        letterUrl = letter.letterUrl,
                        status = obj.optString("status").trim().ifBlank { DEFAULT_STATUS }
                    )
                )
            }
        }

        private fun inferCategory(text: String): String {
            val lower = text.lowercase(Locale.US)
            return when {
                "data integrity" in lower || "audit trail" in lower || "falsif" in lower || "alcoa" in lower ->
                    "Data Integrity"
                "aseptic" in lower || "steril" in lower || "media fill" in lower || "endotoxin" in lower ->
                    "Aseptic Processing / Sterility"
                "stability" in lower ->
                    "Stability Program"
                "complaint" in lower ->
                    "Complaint Handling"
                "investigation" in lower || "deviation" in lower || "capa" in lower || "oos" in lower ->
                    "Investigations / CAPA"
                "validation" in lower || "qualification" in lower || "cleaning" in lower ->
                    "Validation / Qualification"
                "quality unit" in lower || "laboratory" in lower || "testing" in lower || "211.160" in lower ->
                    "CGMP / Quality Control"
                "unapproved" in lower || "misbrand" in lower || "503a" in lower || "503b" in lower ->
                    "Unapproved / Compounding Drugs"
                else -> "CGMP Compliance"
            }
        }

        private val PHARMA_KEYWORDS = listOf(
            "cder", "cber", "drug", "pharmaceutical", "cgmp", "biologic",
            "active pharmaceutical", "api", "sterile", "otc", "medical gas",
            "human drug", "opdp", "compounding", "503a", "503b", "211"
        )
        private val HREF_REGEX = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val FEI_REGEX = Regex("FEI\\s*(?:Number|No\\.?|#|:)?\\s*[:#]?\\s*(\\d{7,10})", RegexOption.IGNORE_CASE)
        private val CFR_REGEX = Regex("21\\s*CFR\\s*(?:Part\\s*)?\\d{2,3}(?:\\.\\d+[a-z0-9()]*)*", RegexOption.IGNORE_CASE)
        private val NUMBERED_VIOLATION_REGEX = Regex("(?m)^\\s*(\\d{1,2})[.)]\\s+(?=(?:Your firm|You failed|Failure|During|Specifically|The firm))")
        private val SCRIPT_REGEX = Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
        private val STYLE_REGEX = Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE)
        private val NAV_REGEX = Regex("<nav[\\s\\S]*?</nav>", RegexOption.IGNORE_CASE)
        private val FOOTER_REGEX = Regex("<footer[\\s\\S]*?</footer>", RegexOption.IGNORE_CASE)
        private val HEADER_REGEX = Regex("<header[\\s\\S]*?</header>", RegexOption.IGNORE_CASE)
        private val ASIDE_REGEX = Regex("<aside[\\s\\S]*?</aside>", RegexOption.IGNORE_CASE)
        private val MAIN_TAG_REGEX = Regex("<main[^>]*>([\\s\\S]*?)</main>", RegexOption.IGNORE_CASE)
        private val ARTICLE_TAG_REGEX = Regex("<article[^>]*>([\\s\\S]*?)</article>", RegexOption.IGNORE_CASE)
    }
}
