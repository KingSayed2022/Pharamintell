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
import java.util.Calendar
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
    val auditorNames: String,
    val postedDate: String,
    val letterIssueDate: String,
    val year: Int,
    val inspectionDates: String,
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
    val targetTabTitle: String = "",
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
            val bankSheetId = drivePrefs.loadState().linkedBankSheetId
            if (bankSheetId.isNullOrBlank()) {
                return missingSheetResult()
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
                drivePrefs.saveWarningSyncSnapshot(
                    label = "Up to date • Checked $stamp",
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

            processAndWriteLetters(
                accessToken = accessToken,
                bankSheetId = bankSheetId,
                letters = newCandidates,
                totalChecked = filteredItems.size,
                trackedUrls = trackedUrls,
                onProgress = onProgress
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleSyncError(e)
        }
    }

    /**
     * Fetches and parses a single official https://www.fda.gov/... warning letter URL
     * directly into the SAME main 483 tab of the linked US FDA Bank Google Sheet.
     */
    suspend fun syncSingleWarningLetterUrl(
        accessToken: String,
        rawUrl: String,
        onProgress: (String) -> Unit = {}
    ): Result<WarningLettersSyncResult> {
        return try {
            val cleanUrl = normalizeFdaUrl(rawUrl)
            if (!isAllowedFdaUrl(cleanUrl)) {
                return Result.failure(
                    IllegalArgumentException("Enter a valid official https://www.fda.gov/... Warning Letter URL.")
                )
            }
            val bankSheetId = drivePrefs.loadState().linkedBankSheetId
            if (bankSheetId.isNullOrBlank()) {
                return missingSheetResult()
            }

            val slugFirm = deriveFirmFromSlug(cleanUrl)
            val slugDate = deriveDateFromSlug(cleanUrl)
            val seedItem = WarningLetterIndexItem(
                postedDate = slugDate,
                letterIssueDate = slugDate,
                firmName = slugFirm,
                issuingOffice = "",
                subject = "FDA Warning Letter",
                letterUrl = cleanUrl
            )
            val trackedUrls = drivePrefs.loadTrackedWarningLetterUrls().toMutableSet()
            processAndWriteLetters(
                accessToken = accessToken,
                bankSheetId = bankSheetId,
                letters = listOf(seedItem),
                totalChecked = 1,
                trackedUrls = trackedUrls,
                onProgress = onProgress
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleSyncError(e)
        }
    }

    private suspend fun processAndWriteLetters(
        accessToken: String,
        bankSheetId: String,
        letters: List<WarningLetterIndexItem>,
        totalChecked: Int,
        trackedUrls: MutableSet<String>,
        onProgress: (String) -> Unit
    ): Result<WarningLettersSyncResult> {
        val parsedObservations = mutableListOf<ParsedWarningLetterObservation>()
        val processedUrls = mutableListOf<String>()
        var fetchFailures = 0
        var lastEngineLabel = "On-device"
        var aiExtractedLetterCount = 0

        for ((idx, letter) in letters.withIndex()) {
            onProgress("Reading letter ${idx + 1}/${letters.size}: ${letter.firmName.take(26)}...")
            val pageData = try {
                fetchLetterPageData(letter.letterUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fetchFailures++
                AppErrorLogger.log("WarningLetters", "Failed fetching ${letter.letterUrl}", e)
                continue
            }

            if (pageData.plainText.length < 80) {
                processedUrls.add(letter.letterUrl)
                continue
            }

            val enrichedLetter = enrichIndexItem(letter, pageData)
            onProgress("Extracting violations (${idx + 1}/${letters.size}): ${enrichedLetter.firmName.take(22)}...")
            val (obsList, engineUsed) = extractObservationsSmart(enrichedLetter, pageData)
            lastEngineLabel = engineUsed
            if (engineUsed.startsWith("AI")) aiExtractedLetterCount++

            if (obsList.isNotEmpty()) {
                parsedObservations.addAll(obsList)
            } else {
                parsedObservations.add(buildMetadataFallbackObservation(enrichedLetter, pageData))
            }
            processedUrls.add(letter.letterUrl)

            if (idx < letters.lastIndex) {
                delay(FETCH_DELAY_MS)
            }
        }

        // Write into the EXACT SAME main 483 tab used for PDF 483s, aligned strictly to Row 1 headings!
        var rowsAppended = 0
        val (_, mainTabTitle) = driveService.getFirstSheetInfo(accessToken, bankSheetId)
        if (parsedObservations.isNotEmpty()) {
            onProgress("Updating '$mainTabTitle' tab in US FDA Bank...")
            val existingRows = driveService.readSheetRows(accessToken, bankSheetId, mainTabTitle, "A:Z")
            val detectedHeaderIdx = detectHeaderRowIndex(existingRows)
            val headerMissing = detectedHeaderIdx < 0
            val headerRowIndex = if (headerMissing) 0 else detectedHeaderIdx
            val activeHeaders = if (headerMissing) {
                driveService.ensureHeaders(accessToken, bankSheetId, mainTabTitle, DEFAULT_483_HEADERS)
                DEFAULT_483_HEADERS
            } else {
                existingRows[headerRowIndex].map { it.trim() }
            }

            val obsColIdx = findHeaderIndex(activeHeaders) { isObsNumberHeader(it) }.takeIf { it >= 0 } ?: 0
            val yearIdx = findHeaderIndex(activeHeaders) { "year" in it }
            val datesIdx = findHeaderIndex(activeHeaders) { isInspectionDatesHeader(it) }
            val firmIdx = findHeaderIndex(activeHeaders) { isFirmHeader(it) }
            val feiIdx = findHeaderIndex(activeHeaders) { "fei" in it }

            val dataRows = existingRows.drop(if (headerMissing) 1 else headerRowIndex + 1)
            val existingKeys = dataRows.mapNotNull { row ->
                val obsVal = row.getOrNull(obsColIdx)?.trim().orEmpty()
                if (obsVal.isEmpty()) return@mapNotNull null
                val firmVal = if (firmIdx >= 0) row.getOrNull(firmIdx)?.trim().orEmpty() else ""
                val feiVal = if (feiIdx >= 0) row.getOrNull(feiIdx)?.trim().orEmpty() else ""
                val dateVal = if (datesIdx >= 0) row.getOrNull(datesIdx)?.trim().orEmpty() else ""
                val yearVal = if (yearIdx >= 0) row.getOrNull(yearIdx)?.trim().orEmpty() else ""
                compositeKey(feiVal.ifBlank { firmVal }, dateVal.ifBlank { yearVal }, obsVal)
            }.toSet()

            val rowsToWrite = parsedObservations
                .distinctBy {
                    compositeKey(
                        it.feiNumber.ifBlank { it.firmName },
                        it.inspectionDates.ifBlank { it.year.toString() },
                        it.obsSeqNumber
                    )
                }
                .filter {
                    val key = compositeKey(
                        it.feiNumber.ifBlank { it.firmName },
                        it.inspectionDates.ifBlank { it.year.toString() },
                        it.obsSeqNumber
                    )
                    key !in existingKeys
                }
                .map { obs -> mapObservationToHeaders(activeHeaders, obs) }

            if (rowsToWrite.isNotEmpty()) {
                val lastNonEmptyRowOneBased = maxOf(
                    headerRowIndex + 1,
                    existingRows.indexOfLast { row -> row.any { it.isNotBlank() } } + 1
                )
                driveService.writeRowsAt(
                    accessToken = accessToken,
                    spreadsheetId = bankSheetId,
                    sheetTitle = mainTabTitle,
                    startRowOneBased = lastNonEmptyRowOneBased + 1,
                    rows = rowsToWrite,
                    columnCount = activeHeaders.size
                )
                rowsAppended = rowsToWrite.size
            }
        }

        if (processedUrls.isNotEmpty()) {
            trackedUrls.addAll(processedUrls)
            drivePrefs.saveTrackedWarningLetterUrls(trackedUrls)
        }

        val stamp = currentTimestamp()
        val warning = when {
            fetchFailures > 0 && processedUrls.isEmpty() ->
                "Could not download $fetchFailures warning letter page(s) from FDA.gov."
            fetchFailures > 0 ->
                "Added $rowsAppended row(s) to '$mainTabTitle'; $fetchFailures page(s) failed."
            processedUrls.size > aiExtractedLetterCount -> "AI extraction failed for ${processedUrls.size - aiExtractedLetterCount} warning letter(s) — used on-device fallback ($lastEngineLabel)."
            else -> null
        }
        val label = "Synced $stamp • +${processedUrls.size} letter(s), +$rowsAppended row(s) → $mainTabTitle ($lastEngineLabel)"
        drivePrefs.saveWarningSyncSnapshot(
            label = label,
            timestampMillis = System.currentTimeMillis(),
            error = warning
        )

        return Result.success(
            WarningLettersSyncResult(
                lettersChecked = totalChecked,
                newLettersProcessed = processedUrls.size,
                rowsAppended = rowsAppended,
                engineLabel = lastEngineLabel,
                targetTabTitle = mainTabTitle,
                warningMessage = warning,
                updatedState = drivePrefs.loadWarningLettersState()
            )
        )
    }

    private fun missingSheetResult(): Result<WarningLettersSyncResult> {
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

    private fun handleSyncError(e: Exception): Result<WarningLettersSyncResult> {
        AppErrorLogger.log("WarningLetters", "Warning Letters sync failed", e)
        val errMsg = AppErrorLogger.formatUserError(e, "FDA Warning Letters sync failed.")
        drivePrefs.saveWarningSyncSnapshot(
            label = drivePrefs.loadWarningLettersState().lastSyncLabel,
            timestampMillis = drivePrefs.getLastWarningSyncTimeMillis(),
            error = errMsg
        )
        return Result.failure(e)
    }

    private data class LetterPageData(
        val plainText: String,
        val htmlTitle: String,
        val linked483PdfUrl: String
    )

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
        val postedHtml = obj.optAnyString("field_posted_date", "posted_date", "postedDate")
        val issueHtml = obj.optAnyString(
            "field_letter_issue_datetime",
            "letter_issue_date",
            "field_issue_date",
            "issue_date",
            "issueDate"
        )
        val companyHtml = obj.optAnyString(
            "field_company_name_testimonial",
            "field_company_name",
            "company_name",
            "companyName",
            "firm_name",
            "title"
        )
        val officeHtml = obj.optAnyString("field_issuing_office", "issuing_office", "issuingOffice")
        val subjectHtml = obj.optAnyString("field_subject", "subject", "summary")
        val directUrl = obj.optAnyString("letter_url", "url", "href")
        val url = extractFirstFdaHref(companyHtml)
            .ifBlank { directUrl }
            .ifBlank { extractFirstFdaHref(obj.toString()) }
        if (url.isBlank()) return null
        return WarningLetterIndexItem(
            postedDate = stripHtml(postedHtml),
            letterIssueDate = stripHtml(issueHtml),
            firmName = stripHtml(companyHtml).ifBlank { deriveFirmFromSlug(url) },
            issuingOffice = stripHtml(officeHtml),
            subject = stripHtml(subjectHtml),
            letterUrl = normalizeFdaUrl(url)
        )
    }

    private fun JSONObject.optAnyString(vararg keys: String): String {
        for (k in keys) {
            val v = optString(k).trim()
            if (v.isNotEmpty() && v != "null") return v
        }
        return ""
    }

    private fun parseJsonArrayRow(arr: JSONArray): WarningLetterIndexItem? {
        if (arr.length() < 4) return null
        val postedHtml = arr.optString(0)
        val issueHtml = arr.optString(1)
        val companyHtml = arr.optString(2)
        val officeHtml = arr.optString(3)
        val subjectHtml = if (arr.length() > 4) arr.optString(4) else ""
        val url = extractFirstFdaHref(companyHtml)
            .ifBlank { extractFirstFdaHref(postedHtml) }
            .ifBlank { extractFirstFdaHref(issueHtml) }
        if (url.isBlank()) return null
        return WarningLetterIndexItem(
            postedDate = stripHtml(postedHtml),
            letterIssueDate = stripHtml(issueHtml),
            firmName = stripHtml(companyHtml).ifBlank { deriveFirmFromSlug(url) },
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
            val firm = stripHtml(cells[2]).ifBlank { deriveFirmFromSlug(normalizedUrl) }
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

    private suspend fun fetchLetterPageData(url: String): LetterPageData = withContext(Dispatchers.IO) {
        require(isAllowedFdaUrl(url)) { "Blocked non-FDA URL." }
        val html = executeFdaGet(url, "text/html")
        val htmlTitle = TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let { stripHtml(it) }
            ?.substringBefore("|")
            ?.trim()
            .orEmpty()

        val linked483Pdf = findLinked483PdfUrl(html)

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

        val cleanText = formatted
            .replace('\u00A0', ' ')
            .replace('\u2007', ' ')
            .replace('\u202F', ' ')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .take(MAX_LETTER_TEXT_CHARS)

        LetterPageData(
            plainText = cleanText,
            htmlTitle = htmlTitle,
            linked483PdfUrl = linked483Pdf
        )
    }

    private fun findLinked483PdfUrl(html: String): String {
        val anchorRegex = Regex("<a[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
        for (m in anchorRegex.findAll(html)) {
            val href = normalizeFdaUrl(m.groupValues[1])
            val text = stripHtml(m.groupValues[2]).lowercase(Locale.US)
            if (isAllowedFdaUrl(href) && (href.contains("/media/") || href.endsWith(".pdf", ignoreCase = true)) && "483" in text) {
                return href
            }
        }
        return ""
    }

    private fun enrichIndexItem(item: WarningLetterIndexItem, page: LetterPageData): WarningLetterIndexItem {
        val text = page.plainText
        val firmFromPage = page.htmlTitle.substringBefore(" - ").trim()
            .takeIf { it.length >= 3 && !it.equals("Warning Letters", ignoreCase = true) }
            ?: item.firmName
        val officeFromPage = ISSUING_OFFICE_LINE_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val issueFromPage = DATE_TOP_REGEX.find(text.take(2000))?.value?.trim().orEmpty()
        return item.copy(
            firmName = item.firmName.ifBlank { firmFromPage },
            issuingOffice = item.issuingOffice.ifBlank { officeFromPage },
            letterIssueDate = item.letterIssueDate.ifBlank { issueFromPage },
            postedDate = item.postedDate.ifBlank { issueFromPage }
        )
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
            return if (body.length > MAX_RESPONSE_BYTES) body.take(MAX_RESPONSE_BYTES) else body
        }
    }

    private suspend fun extractObservationsSmart(
        letter: WarningLetterIndexItem,
        page: LetterPageData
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
                            rawText = page.plainText
                        )
                        if (outcome.data.isNotEmpty()) {
                            return attachMetaFallbacks(outcome.data, letter, page) to "AI (OpenRouter)"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppErrorLogger.log("WarningLettersAi", "OpenRouter extraction failed for ${letter.firmName}; using offline parser", e)
                    }
                }
                parseOffline(letter, page) to "On-device fallback"
            }

            AiProviderMode.GEMINI -> {
                try {
                    val aiList = aiService.extractStructuredWarningLetters(letter, page.plainText)
                    if (aiList.isNotEmpty()) {
                        return attachMetaFallbacks(aiList, letter, page) to "AI (Gemini)"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppErrorLogger.log("WarningLettersAi", "Gemini extraction failed for ${letter.firmName}; using offline parser", e)
                }
                parseOffline(letter, page) to "On-device fallback"
            }

            AiProviderMode.OFFLINE -> parseOffline(letter, page) to "On-device"
        }
    }

    private fun attachMetaFallbacks(
        list: List<ParsedWarningLetterObservation>,
        letter: WarningLetterIndexItem,
        page: LetterPageData
    ): List<ParsedWarningLetterObservation> {
        val extractedFei = FEI_REGEX.find(page.plainText)?.groupValues?.getOrNull(1).orEmpty()
        val extractedCms = CMS_REGEX.find(page.plainText)?.groupValues?.getOrNull(1).orEmpty()
        val extractedInspDates = INSPECTION_DATES_REGEX.find(page.plainText)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        val extractedYear = extractYear(extractedInspDates, letter.letterIssueDate, page.plainText)
        val extractedOffice = letter.issuingOffice.ifBlank {
            ISSUING_OFFICE_LINE_REGEX.find(page.plainText)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        val extraPdfRef = if (page.linked483PdfUrl.isNotBlank()) "483 PDF: ${page.linked483PdfUrl}" else ""

        return list.mapIndexed { idx, obs ->
            val seq = obs.obsSeqNumber.ifBlank { "WL-${idx + 1}" }
            val normalizedSeq = if (seq.startsWith("WL-", ignoreCase = true)) seq.uppercase(Locale.US) else "WL-$seq"
            val refs = buildList {
                if (obs.keyReferences.isNotBlank()) add(obs.keyReferences)
                if (extractedCms.isNotBlank() && "cms" !in obs.keyReferences.lowercase(Locale.US)) add("CMS #$extractedCms")
                if (extraPdfRef.isNotBlank() && extraPdfRef !in obs.keyReferences) add(extraPdfRef)
            }.joinToString("; ")
            obs.copy(
                obsSeqNumber = normalizedSeq,
                auditorNames = obs.auditorNames.ifBlank { extractedOffice.ifBlank { "FDA Warning Letter" } },
                year = if (obs.year in 1995..2035) obs.year else extractedYear,
                inspectionDates = obs.inspectionDates.ifBlank {
                    extractedInspDates.ifBlank { letter.letterIssueDate }
                },
                firmName = obs.firmName.ifBlank { letter.firmName },
                feiNumber = obs.feiNumber.ifBlank { extractedFei.ifBlank { if (extractedCms.isNotBlank()) "CMS $extractedCms" else "" } },
                issuingOffice = obs.issuingOffice.ifBlank { extractedOffice },
                keyReferences = refs,
                status = obs.status.ifBlank { buildStatusLabel(letter.letterIssueDate) }
            )
        }
    }

    private fun parseOffline(
        letter: WarningLetterIndexItem,
        page: LetterPageData
    ): List<ParsedWarningLetterObservation> {
        val rawText = page.plainText
        val fei = FEI_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty()
        val cms = CMS_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty()
        val inspDates = INSPECTION_DATES_REGEX.find(rawText)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
            .ifBlank { letter.letterIssueDate }
        val year = extractYear(inspDates, letter.letterIssueDate, rawText)
        val office = letter.issuingOffice.ifBlank {
            ISSUING_OFFICE_LINE_REGEX.find(rawText)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        val signatory = SIGNATORY_REGEX.find(rawText.takeLast(2500))?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val auditorLabel = listOf(signatory, office).filter { it.isNotBlank() }.joinToString(" / ")
            .ifBlank { "FDA Issuing Office" }
        val cfrAll = CFR_REGEX.findAll(rawText).map { it.value.trim() }.distinct().take(6).joinToString("; ")
        val extraPdf = if (page.linked483PdfUrl.isNotBlank()) "483 PDF: ${page.linked483PdfUrl}" else ""

        // Split on numbered violations ("1. Your firm...", "1) ...") OR bold CFR violation lines.
        val matches = NUMBERED_VIOLATION_REGEX.findAll(rawText).toList()
        if (matches.isEmpty()) {
            return listOf(buildMetadataFallbackObservation(letter, page))
        }

        val results = mutableListOf<ParsedWarningLetterObservation>()
        for (i in matches.indices) {
            val start = matches[i].range.first
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else minOf(rawText.length, start + 2200)
            val block = rawText.substring(start, end).trim()
            if (block.length < 60) continue
            val obsNum = matches[i].groupValues[1].trim()
            val cleanedBody = block.replace(Regex("^\\d{1,2}[.)]\\s*"), "").trim()
            val firstSentence = cleanedBody.substringBefore(".").trim().take(240)
            val blockCfrs = CFR_REGEX.findAll(block).map { it.value.trim() }.distinct().take(5).joinToString("; ")
            val refs = listOf(
                blockCfrs.ifBlank { cfrAll },
                if (cms.isNotBlank()) "MARCS-CMS $cms" else "",
                extraPdf
            ).filter { it.isNotBlank() }.joinToString("; ")

            results.add(
                ParsedWarningLetterObservation(
                    obsSeqNumber = "WL-$obsNum",
                    auditorNames = auditorLabel,
                    postedDate = letter.postedDate,
                    letterIssueDate = letter.letterIssueDate,
                    year = year,
                    inspectionDates = inspDates,
                    firmName = letter.firmName,
                    feiNumber = fei.ifBlank { if (cms.isNotBlank()) "CMS $cms" else "" },
                    issuingOffice = office,
                    subjectCitation = firstSentence.ifBlank { letter.subject.ifBlank { "FDA Warning Letter Violation" } },
                    keyReferences = refs,
                    summaryOfViolations = cleanedBody.replace(Regex("\\s+"), " ").take(1100),
                    category = inferCategory("$cleanedBody ${letter.subject}"),
                    letterUrl = letter.letterUrl,
                    status = buildStatusLabel(letter.letterIssueDate)
                )
            )
            if (results.size >= 12) break
        }
        return if (results.isNotEmpty()) results else listOf(buildMetadataFallbackObservation(letter, page))
    }

    private fun buildMetadataFallbackObservation(
        letter: WarningLetterIndexItem,
        page: LetterPageData
    ): ParsedWarningLetterObservation {
        val rawText = page.plainText
        val fei = FEI_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty()
        val cms = CMS_REGEX.find(rawText)?.groupValues?.getOrNull(1).orEmpty()
        val inspDates = INSPECTION_DATES_REGEX.find(rawText)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
            .ifBlank { letter.letterIssueDate }
        val year = extractYear(inspDates, letter.letterIssueDate, rawText)
        val office = letter.issuingOffice.ifBlank {
            ISSUING_OFFICE_LINE_REGEX.find(rawText)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        val cfrs = CFR_REGEX.findAll(rawText).map { it.value.trim() }.distinct().take(6).joinToString("; ")
        val refs = listOf(
            cfrs,
            if (cms.isNotBlank()) "MARCS-CMS $cms" else "",
            if (page.linked483PdfUrl.isNotBlank()) "483 PDF: ${page.linked483PdfUrl}" else ""
        ).filter { it.isNotBlank() }.joinToString("; ")
        return ParsedWarningLetterObservation(
            obsSeqNumber = "WL-1",
            auditorNames = office.ifBlank { "FDA Warning Letter" },
            postedDate = letter.postedDate,
            letterIssueDate = letter.letterIssueDate,
            year = year,
            inspectionDates = inspDates,
            firmName = letter.firmName,
            feiNumber = fei.ifBlank { if (cms.isNotBlank()) "CMS $cms" else "" },
            issuingOffice = office,
            subjectCitation = letter.subject.ifBlank { "FDA Warning Letter" },
            keyReferences = refs,
            summaryOfViolations = rawText.replace(Regex("\\s+"), " ").take(1100),
            category = inferCategory("${letter.subject} $office ${rawText.take(800)}"),
            letterUrl = letter.letterUrl,
            status = buildStatusLabel(letter.letterIssueDate)
        )
    }

    private fun extractYear(vararg samples: String): Int {
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        for (sample in samples) {
            val match = FOUR_DIGIT_YEAR_REGEX.find(sample)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (match != null && match in 1995..(currentYear + 1)) return match
        }
        return currentYear
    }

    private fun buildStatusLabel(issueDate: String): String =
        if (issueDate.isNotBlank()) "Open - Warning Letter Issued ($issueDate)" else DEFAULT_STATUS

    private fun deriveFirmFromSlug(url: String): String {
        val slug = url.substringAfterLast('/').substringBefore('?').trim()
        val cleaned = slug.replace(Regex("-\\d{5,8}-\\d{8}$"), "").replace('-', ' ').trim()
        return cleaned.split(" ").filter { it.isNotBlank() }.joinToString(" ") { part ->
            part.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        }.ifBlank { "FDA Warning Letter Firm" }
    }

    private fun deriveDateFromSlug(url: String): String {
        val m = Regex("-(\\d{2})(\\d{2})(\\d{4})$").find(url.substringBefore('?')) ?: return ""
        return "${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}"
    }

    private fun isPharmaRelated(item: WarningLetterIndexItem): Boolean {
        val haystack = "${item.issuingOffice} ${item.subject} ${item.firmName}".lowercase(Locale.US)
        return PHARMA_KEYWORDS.any { it in haystack }
    }

    private fun extractFirstFdaHref(htmlSnippet: String): String =
        HREF_REGEX.find(htmlSnippet)?.groupValues?.getOrNull(1)?.trim().orEmpty()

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

    private fun normalizeHeader(header: String): String =
        header.lowercase(Locale.US)
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun findHeaderIndex(headers: List<String>, predicate: (String) -> Boolean): Int =
        headers.indexOfFirst { predicate(normalizeHeader(it)) }

    private fun detectHeaderRowIndex(rows: List<List<String>>): Int {
        var bestIdx = -1
        var bestScore = 0
        for (i in 0 until minOf(rows.size, 5)) {
            val score = rows[i].count { cell ->
                val h = normalizeHeader(cell)
                h.isNotEmpty() && (
                    isObsNumberHeader(h) || "auditor" in h || isCitationTitleHeader(h) ||
                        h == "year" || isInspectionDatesHeader(h) || isFirmHeader(h) ||
                        "fei" in h || isKeyRefHeader(h) || isSummaryHeader(h) ||
                        isCategoryHeader(h) || "status" in h
                    )
            }
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return if (bestScore >= 2) bestIdx else -1
    }

    private fun isObsNumberHeader(h: String): Boolean =
        ("obs" in h && ("#" in h || OBS_NUM_WORD_REGEX.containsMatchIn(h))) ||
            h == "id" || h == "record id" || h == "letter / obs #"

    private fun isInspectionDatesHeader(h: String): Boolean =
        ("inspection" in h && "date" in h) || "date(s)" in h || h == "dates" || h == "date"

    private fun isFirmHeader(h: String): Boolean =
        "firm" in h || "company" in h || "site" in h || "facility" in h || "establishment" in h

    private fun isKeyRefHeader(h: String): Boolean =
        "reference" in h || "protocol" in h || "sop" in h || "equip" in h

    private fun isCategoryHeader(h: String): Boolean =
        "category" in h || "subsystem" in h || "system" in h || "domain" in h || "area" in h

    private fun isCitationTitleHeader(h: String): Boolean =
        ("citation" in h && ("title" in h || "observation" in h || "subject" in h)) ||
            ("observation" in h && "#" !in h && !OBS_NUM_WORD_REGEX.containsMatchIn(h)) ||
            h == "title" || h == "subject"

    private fun isSummaryHeader(h: String): Boolean =
        "summary" in h || "finding" in h || "violation" in h || "description" in h || "detail" in h

    private fun mapObservationToHeaders(headers: List<String>, obs: ParsedWarningLetterObservation): List<String> =
        headers.map { rawHeader ->
            val h = normalizeHeader(rawHeader)
            when {
                h.isEmpty() -> ""
                isObsNumberHeader(h) -> obs.obsSeqNumber
                "auditor" in h || "investigator" in h || "inspector" in h -> obs.auditorNames
                "posted" in h && "date" in h -> obs.postedDate
                "issue" in h && "date" in h -> obs.letterIssueDate
                "issuing" in h || "office" in h -> obs.issuingOffice
                isCitationTitleHeader(h) -> obs.subjectCitation
                h == "year" || "year" in h -> obs.year.toString()
                isInspectionDatesHeader(h) -> obs.inspectionDates
                isFirmHeader(h) -> obs.firmName
                "fei" in h -> obs.feiNumber
                isKeyRefHeader(h) -> obs.keyReferences
                isSummaryHeader(h) -> obs.summaryOfViolations
                isCategoryHeader(h) -> obs.category
                "url" in h || "link" in h -> obs.letterUrl
                "status" in h -> obs.status
                else -> ""
            }
        }

    private fun compositeKey(urlOrFirm: String, dateOrYear: String, obsNum: String): String {
        val u = urlOrFirm.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").take(24)
        val d = dateOrYear.replace(Regex("[^0-9]"), "")
        val o = obsNum.trim().lowercase(Locale.US).replace(Regex("^0+"), "").ifBlank { "1" }
        return "$u|$d|$o"
    }

    private fun currentTimestamp(): String =
        SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.getDefault()).format(Date())

    companion object {
        const val DEFAULT_STATUS = "Open - Warning Letter Issued"
        const val FDA_WARNING_LETTERS_JSON_URL = "https://www.fda.gov/files/api/datatables/static/warning-letters.json"
        const val FDA_WARNING_LETTERS_PAGE_URL =
            "https://www.fda.gov/inspections-compliance-enforcement-and-criminal-investigations/compliance-actions-and-activities/warning-letters"

        private const val USER_AGENT = "GMPilot-Android/1.0 (Regulatory Compliance Monitor)"
        private const val MAX_INDEX_SCAN = 120
        private const val MAX_LETTERS_PER_RUN = 8
        private const val MAX_LETTER_TEXT_CHARS = 34_000
        private const val MAX_RESPONSE_BYTES = 5_000_000
        private const val FETCH_DELAY_MS = 350L

        val DEFAULT_483_HEADERS = listOf(
            "Observation #",
            "Auditor Name(s)",
            "Citation / Observation Title",
            "Year",
            "Inspection Dates",
            "Firm Name",
            "FEI Number",
            "Key References (Protocols/SOPs/Equip)",
            "Summary of Specific Findings",
            "Category",
            "Status"
        )

        const val AI_SYSTEM_PROMPT =
            "You are a senior US FDA pharmaceutical compliance analyst. Extract EVERY distinct violation / numbered CGMP observation " +
                "from the provided official FDA Warning Letter into the EXACT same 11-column structure used for Form FDA 483 spreadsheets.\n" +
                "Return ONLY a valid JSON object (no markdown) with key \"observations\" containing an array of objects. " +
                "Each object MUST have these exact keys (fill every field accurately from the letter — avoid blank fields!):\n" +
                "- obsNumber: \"WL-1\", \"WL-2\", \"WL-3\"...\n" +
                "- auditorNames: FDA signatory name(s) and/or issuing office (e.g., \"Francis Godwin / CDER & CVM\").\n" +
                "- subjectCitation: verbatim violation heading or 21 CFR citation opening the finding (e.g., \"Failure to thoroughly investigate any unexplained discrepancy... (21 CFR 211.192)\").\n" +
                "- year: 4-digit inspection year integer (e.g., 2026).\n" +
                "- inspectionDates: exact inspection date range from the opening paragraph (e.g., \"March 18 - March 26, 2026\").\n" +
                "- firmName: exact legal firm name (e.g., \"Westwood Laboratories, LLC\").\n" +
                "- feiNumber: 7-10 digit FEI number stated in the letter (e.g., \"2020372\").\n" +
                "- keyReferences: semicolon-separated MARCS-CMS #, Warning Letter Ref #, 21 CFR clauses, instruments (HPLC/FTIR), SOPs, batches, or drug products.\n" +
                "- summaryOfViolations: concise factual findings formatted as A) ... B) ... C) ... (no boilerplate legal threats).\n" +
                "- category: Domain / Subcategory (e.g., \"Investigations / CAPA\", \"Data Integrity / Computer Systems\", \"CGMP / Laboratory Controls\", \"Unapproved / OTC Drugs\").\n" +
                "- status: \"Open - Warning Letter Issued (date)\"."

        fun buildAiUserPrompt(letter: WarningLetterIndexItem, rawText: String): String = buildString {
            appendLine("Firm Name Hint: ${letter.firmName}")
            appendLine("Letter Issue Date Hint: ${letter.letterIssueDate}")
            appendLine("Issuing Office Hint: ${letter.issuingOffice}")
            appendLine("Subject Hint: ${letter.subject}")
            appendLine("Official URL: ${letter.letterUrl}")
            appendLine()
            appendLine("FDA Warning Letter Text:")
            appendLine(rawText.take(30_000))
        }

        fun parseFromAiJsonArray(
            arr: JSONArray,
            letter: WarningLetterIndexItem
        ): List<ParsedWarningLetterObservation> {
            val fallbackYear = Calendar.getInstance().get(Calendar.YEAR)
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val summary = obj.optString("summaryOfViolations").trim()
                    val subject = obj.optString("subjectCitation").trim()
                    if (summary.isBlank() && subject.isBlank()) continue
                    val rawObs = obj.optString("obsNumber").trim().ifBlank { "WL-${i + 1}" }
                    val rawYear = obj.optInt("year", fallbackYear)
                    add(
                        ParsedWarningLetterObservation(
                            obsSeqNumber = if (rawObs.startsWith("WL-", ignoreCase = true)) rawObs.uppercase(Locale.US) else "WL-$rawObs",
                            auditorNames = obj.optString("auditorNames").trim().ifBlank { letter.issuingOffice },
                            postedDate = letter.postedDate,
                            letterIssueDate = letter.letterIssueDate,
                            year = if (rawYear in 1995..2035) rawYear else fallbackYear,
                            inspectionDates = obj.optString("inspectionDates").trim().ifBlank { letter.letterIssueDate },
                            firmName = obj.optString("firmName").trim().ifBlank { letter.firmName },
                            feiNumber = obj.optString("feiNumber").filter(Char::isDigit).take(12),
                            issuingOffice = letter.issuingOffice,
                            subjectCitation = subject.ifBlank { letter.subject.ifBlank { "FDA Warning Letter Violation" } },
                            keyReferences = obj.optString("keyReferences").trim(),
                            summaryOfViolations = summary.ifBlank { subject },
                            category = obj.optString("category").trim()
                                .ifBlank { inferCategory("$subject $summary ${letter.subject}") },
                            letterUrl = letter.letterUrl,
                            status = obj.optString("status").trim().ifBlank { DEFAULT_STATUS }
                        )
                    )
                }
            }
        }

        private fun inferCategory(text: String): String {
            val lower = text.lowercase(Locale.US)
            return when {
                "data integrity" in lower || "audit trail" in lower || "falsif" in lower || "alcoa" in lower || "211.68" in lower ->
                    "Data Integrity / Computer Systems"
                "aseptic" in lower || "steril" in lower || "media fill" in lower || "endotoxin" in lower ->
                    "Aseptic Processing / Sterility"
                "stability" in lower ->
                    "Stability Program"
                "complaint" in lower ->
                    "Complaint Handling"
                "investigation" in lower || "deviation" in lower || "capa" in lower || "oos" in lower || "211.192" in lower ->
                    "Investigations / CAPA"
                "validation" in lower || "qualification" in lower || "cleaning" in lower ->
                    "Validation / Qualification"
                "quality unit" in lower || "laboratory" in lower || "testing" in lower || "211.160" in lower ->
                    "CGMP / Laboratory Controls"
                "unapproved" in lower || "misbrand" in lower || "503a" in lower || "503b" in lower || "otc" in lower ->
                    "Unapproved / OTC Drugs"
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
        private val CMS_REGEX = Regex("(?:MARCS-CMS|CMS)\\s*#?\\s*[:\\-]?\\s*(\\d{5,9})", RegexOption.IGNORE_CASE)
        private val INSPECTION_DATES_REGEX = Regex(
            "(?i)from\\s+([A-Z][a-z]+\\s+\\d{1,2}(?:,?\\s*\\d{4})?\\s*(?:to|through|[\\-–—])\\s*(?:[A-Z][a-z]+\\s+)?\\d{1,2},\\s*\\d{4}|\\d{1,2}/\\d{1,2}/\\d{2,4}\\s*(?:to|through|[\\-–—])\\s*\\d{1,2}/\\d{1,2}/\\d{2,4})"
        )
        private val DATE_TOP_REGEX = Regex("(?:January|February|March|April|May|June|July|August|September|October|November|December)\\s+\\d{1,2},\\s*\\d{4}")
        private val ISSUING_OFFICE_LINE_REGEX = Regex("(?m)^\\s*(Center for [A-Za-z &()]{4,70}|Office of [A-Za-z &()]{4,70}|Division of [A-Za-z &()]{4,70})\\s*$")
        private val SIGNATORY_REGEX = Regex("(?m)^\\s*(?:Sincerely,?)\\s*\\n+([^\\n]{3,60})")
        private val FOUR_DIGIT_YEAR_REGEX = Regex("\\b(199\\d|20[0-3]\\d)\\b")
        private val CFR_REGEX = Regex("21\\s*CFR\\s*(?:Part\\s*)?\\d{2,3}(?:\\.\\d+[a-z0-9()]*)*", RegexOption.IGNORE_CASE)
        private val NUMBERED_VIOLATION_REGEX = Regex("(?m)^\\s*(\\d{1,2})[.)]\\s+(?=(?:Your firm|You failed|Failure|During|Specifically|The firm|Unapproved|Adulterat|Misbrand))")
        private val OBS_NUM_WORD_REGEX = Regex("\\b(num|number|no|id)\\b")
        private val TITLE_TAG_REGEX = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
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
