package com.example.data.repository

import com.example.core.AppErrorLogger
import com.example.data.local.PdfGroundingContext
import com.example.data.model.ComplianceQaMessage
import com.example.data.model.ComplianceQaStructuredAnswer
import com.example.data.model.DocumentDraftType
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.OpenRouterModelInfo
import com.example.data.model.SimilarCaseMatch
import com.example.data.model.SituationAnalysisResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class OpenRouterService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(100, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()
) {

    data class OpenRouterOutcome<T>(
        val data: T,
        val modelUsed: String
    )

    private class OpenRouterHttpException(
        val code: Int,
        val safeMessage: String,
        val retryable: Boolean
    ) : IOException(safeMessage)

    suspend fun fetchFreeModels(apiKey: String? = null): List<OpenRouterModelInfo> =
        withContext(Dispatchers.IO) {
            val requestBuilder = Request.Builder()
                .url(MODELS_URL)
                .get()
                .header("Accept", "application/json")
            val trimmedKey = apiKey?.trim().orEmpty()
            if (trimmedKey.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $trimmedKey")
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val safe = sanitize(extractErrorMessage(bodyStr, "HTTP ${response.code}"), trimmedKey)
                    throw IOException("Could not load OpenRouter free models ($safe).")
                }
                val root = JSONObject(bodyStr)
                val data = root.optJSONArray("data") ?: JSONArray()
                val freeModels = mutableListOf<OpenRouterModelInfo>()
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim()
                    if (id.isEmpty()) continue
                    val pricing = item.optJSONObject("pricing")
                    val promptCost = pricing?.optString("prompt")?.toDoubleOrNull()
                    val completionCost = pricing?.optString("completion")?.toDoubleOrNull()
                    val isZeroCost = promptCost == 0.0 && completionCost == 0.0
                    if (id == OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL || id.endsWith(":free") || isZeroCost) {
                        val name = item.optString("name", id).ifBlank { id }
                        val ctx = item.optInt("context_length", 0)
                        freeModels.add(OpenRouterModelInfo(id = id, displayName = name, contextLength = ctx))
                    }
                }
                val routerPinned = freeModels.firstOrNull { it.id == OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL }
                    ?: OpenRouterModelInfo(
                        id = OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL,
                        displayName = "Auto Free Router (Recommended)"
                    )
                val others = freeModels
                    .filter { it.id != OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL }
                    .distinctBy { it.id }
                    .sortedBy { it.displayName.lowercase() }
                listOf(routerPinned) + others
            }
        }

    suspend fun answerComplianceQuestion(
        apiKey: String,
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>,
        question: String,
        history: List<ComplianceQaMessage>,
        pdfGrounding: PdfGroundingContext,
        relevant483s: List<Fda483RecordEntity>
    ): OpenRouterOutcome<ComplianceQaStructuredAnswer> {
        val fdaContext = if (relevant483s.isEmpty()) {
            "No matching local 483 records."
        } else {
            relevant483s.take(4).joinToString("\n") {
                "- ${it.obsNumber} (${it.year}, ${it.company}): ${it.title} [${it.citation}] — ${it.summary}"
            }
        }
        val pdfExcerptsText = if (pdfGrounding.matchedExcerpts.isEmpty()) {
            "No text matches found across ${pdfGrounding.searchedPdfCount} selected PDFs."
        } else {
            pdfGrounding.matchedExcerpts.take(6).joinToString("\n\n") { ex ->
                "=== [${ex.fileName} | Page ${ex.pageNumber}] ===\n${ex.text.take(2000)}"
            }
        }
        val recentTurns = history.takeLast(4).joinToString("\n") {
            val speaker = if (it.isFromUser) "User" else "GMPilot"
            "$speaker: ${it.questionOrText.take(200)}"
        }

        val systemPrompt =
            "You are GMPilot, a senior pharmaceutical cGMP compliance specialist covering US FDA (21 CFR 210/211/11), " +
                "ICH (Q7-Q12), WHO TRS, EU GMP & Annex 11, Health Canada, CDSCO Schedule M, and GAMP 5. " +
                "Return ONLY a valid JSON object (no markdown) with exact string keys: " +
                "guidelinesAnswer, guidelinesReference, guidelinesExample, guidelinesSource, " +
                "fda483Answer, fda483Reference, fda483Example, fda483Source. " +
                "Keep guidelines* strictly focused on regulatory guidelines and matched PDF excerpts (short spaced paragraphs & bullets). " +
                "Keep fda483* strictly focused on US FDA Form 483 observations, citations, and preventive CAPAs."

        val userPrompt = buildString {
            appendLine("Recent conversation context:")
            appendLine(recentTurns.ifBlank { "None" })
            appendLine("\nMatched Excerpts from User's PDF Library:")
            appendLine(pdfExcerptsText)
            appendLine("\nRelevant FDA 483 records:")
            appendLine(fdaContext)
            appendLine("\nUser Question: $question")
        }

        val fallbackGuidelineSource = pdfGrounding.matchedExcerpts.firstOrNull()
            ?.let { "${it.fileName}, p.${it.pageNumber}" }
            ?: "Regulatory cGMP Guidance"
        val fallback483Source = relevant483s.firstOrNull()?.let { "Local FDA 483 DB (${it.obsNumber})" }
            ?: "US FDA 483 Citation Patterns"

        val (raw, modelUsed) = callWithAutoSwitch(
            apiKey = apiKey,
            preferredModelId = preferredModelId,
            autoSwitch = autoSwitch,
            cachedModels = cachedModels,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 4096
        )

        val providerPrefix = "OpenRouter (${shortModelName(modelUsed)})"
        val json = extractJsonObject(raw)
        val result = if (json != null) {
            val gAnswer = json.optString("guidelinesAnswer")
                .ifBlank { json.optString("answer") }
                .ifBlank { stripThinking(raw) }
            val gRef = json.optString("guidelinesReference")
                .ifBlank { json.optString("reference", "21 CFR Part 211 / ICH Q10") }
            val gExample = json.optString("guidelinesExample")
                .ifBlank { json.optString("example", "Maintain contemporaneous ALCOA+ audit trails.") }
            val gSource = "$providerPrefix • ${json.optString("guidelinesSource").ifBlank { json.optString("source", fallbackGuidelineSource) }}"

            val fAnswer = json.optString("fda483Answer").ifBlank {
                if (relevant483s.isNotEmpty()) {
                    relevant483s.take(4).joinToString("\n\n") {
                        "• ${it.obsNumber} (${it.year}, ${it.company}) — ${it.title}\n${it.summary}"
                    }
                } else {
                    "No direct local Form FDA 483 record matched this exact query. Check the Guidelines tab or sync additional 483 PDFs from Drive."
                }
            }
            val fRef = json.optString("fda483Reference").ifBlank {
                relevant483s.take(3).joinToString("; ") { "${it.obsNumber} [${it.citation}]" }
                    .ifBlank { "21 CFR Part 211" }
            }
            val fExample = json.optString("fda483Example").ifBlank {
                relevant483s.firstOrNull()?.preventiveControl?.takeIf { it.isNotBlank() }
                    ?: "Implement QA-approved CAPA with documented effectiveness check."
            }
            val fSource = "$providerPrefix • ${json.optString("fda483Source", fallback483Source)}"

            ComplianceQaStructuredAnswer(
                answer = gAnswer,
                reference = gRef,
                example = gExample,
                source = gSource,
                guidelinesAnswer = gAnswer,
                guidelinesReference = gRef,
                guidelinesExample = gExample,
                guidelinesSource = gSource,
                fda483Answer = fAnswer,
                fda483Reference = fRef,
                fda483Example = fExample,
                fda483Source = fSource
            )
        } else {
            val cleanedRaw = stripThinking(raw)
            val fallback483Body = if (relevant483s.isNotEmpty()) {
                relevant483s.take(4).joinToString("\n\n") {
                    "• ${it.obsNumber} (${it.year}, ${it.company}) — ${it.title}\n${it.summary}"
                }
            } else {
                "No direct local Form FDA 483 record matched this query."
            }
            val gRef = pdfGrounding.matchedExcerpts.firstOrNull()
                ?.let { "${it.fileName} p.${it.pageNumber}" } ?: "21 CFR Part 211 / ICH Q10"
            val gSource = "$providerPrefix • $fallbackGuidelineSource"
            val fRef = relevant483s.take(3).joinToString("; ") { "${it.obsNumber} [${it.citation}]" }
                .ifBlank { "21 CFR Part 211" }
            val fSource = "$providerPrefix • $fallback483Source"
            ComplianceQaStructuredAnswer(
                answer = cleanedRaw,
                reference = gRef,
                example = "Verify findings against your approved site SOP and regulatory guidance.",
                source = gSource,
                guidelinesAnswer = cleanedRaw,
                guidelinesReference = gRef,
                guidelinesExample = "Verify findings against your approved site SOP and regulatory guidance.",
                guidelinesSource = gSource,
                fda483Answer = fallback483Body,
                fda483Reference = fRef,
                fda483Example = relevant483s.firstOrNull()?.preventiveControl.orEmpty(),
                fda483Source = fSource
            )
        }
        return OpenRouterOutcome(result, modelUsed)
    }

    suspend fun analyzeObservedSituation(
        apiKey: String,
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>,
        situation: String,
        relevant483s: List<Fda483RecordEntity>,
        pdfGrounding: PdfGroundingContext
    ): OpenRouterOutcome<SituationAnalysisResult> {
        val fdaContext = relevant483s.take(5).joinToString("\n") {
            "- ${it.obsNumber} (${it.year}): ${it.title} [${it.citation}] — ${it.summary}"
        }
        val pdfExcerptsText = if (pdfGrounding.matchedExcerpts.isEmpty()) {
            "No matching excerpts across ${pdfGrounding.searchedPdfCount} selected PDFs."
        } else {
            pdfGrounding.matchedExcerpts.take(5).joinToString("\n\n") { ex ->
                "=== [${ex.fileName} | Page ${ex.pageNumber}] ===\n${ex.text.take(1800)}"
            }
        }

        val systemPrompt =
            "You are GMPilot, a senior pharma QA inspection readiness and FDA 483 analyst. " +
                "Return ONLY a valid JSON object (no markdown) with exact keys: " +
                "situationSummary (string), regulatoryRiskLevel (\"HIGH\"|\"MODERATE\"|\"LOW\"), " +
                "similarCases (array of {citationLabel, detail}), rootCauseAndImpact (string), " +
                "immediateCapaSteps (array of strings), primaryReference (string)."

        val userPrompt =
            "Observed Situation: $situation\n\n" +
                "Matched Excerpts from User's PDF Library:\n$pdfExcerptsText\n\n" +
                "Local FDA 483 Records:\n$fdaContext"

        val (raw, modelUsed) = callWithAutoSwitch(
            apiKey = apiKey,
            preferredModelId = preferredModelId,
            autoSwitch = autoSwitch,
            cachedModels = cachedModels,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 3600
        )

        val json = extractJsonObject(raw)
        val result = if (json != null) {
            val casesArray = json.optJSONArray("similarCases")
            val cases = if (casesArray != null) {
                (0 until casesArray.length()).mapNotNull { i ->
                    val obj = casesArray.optJSONObject(i) ?: return@mapNotNull null
                    SimilarCaseMatch(
                        citationLabel = obj.optString("citationLabel", "FDA 483"),
                        detail = obj.optString("detail", "")
                    )
                }
            } else {
                relevant483s.take(3).map {
                    SimilarCaseMatch("FDA ${it.obsNumber} (${it.year})", "${it.title}: ${it.summary}")
                }
            }

            val capaArray = json.optJSONArray("immediateCapaSteps")
            val capas = if (capaArray != null) {
                (0 until capaArray.length()).mapNotNull { capaArray.optString(it).takeIf { s -> s.isNotBlank() } }
            } else {
                listOf("Quarantine affected records/raw data and initiate QA deviation/CAPA investigation.")
            }

            val risk = json.optString("regulatoryRiskLevel", "MODERATE").uppercase()
                .takeIf { it in setOf("HIGH", "MODERATE", "LOW") } ?: "MODERATE"

            SituationAnalysisResult(
                situationSummary = json.optString("situationSummary", situation),
                regulatoryRiskLevel = risk,
                similarCases = cases,
                rootCauseAndImpact = "OpenRouter (${shortModelName(modelUsed)})\n" +
                    json.optString("rootCauseAndImpact", stripThinking(raw)),
                immediateCapaSteps = capas,
                primaryReference = json.optString("primaryReference", "21 CFR 211 / ICH Q7")
            )
        } else {
            SituationAnalysisResult(
                situationSummary = situation,
                regulatoryRiskLevel = "MODERATE",
                similarCases = relevant483s.take(3).map {
                    SimilarCaseMatch("FDA ${it.obsNumber} (${it.year})", "${it.title}: ${it.summary}")
                },
                rootCauseAndImpact = "OpenRouter (${shortModelName(modelUsed)})\n${stripThinking(raw)}",
                immediateCapaSteps = listOf("Preserve raw electronic records and open a formal QA deviation/CAPA."),
                primaryReference = relevant483s.firstOrNull()?.citation ?: "21 CFR 211 / ICH Q7"
            )
        }
        return OpenRouterOutcome(result, modelUsed)
    }

    suspend fun draftComplianceDocument(
        apiKey: String,
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>,
        docType: DocumentDraftType,
        topicOrContext: String
    ): OpenRouterOutcome<DraftedDocumentResult> {
        val docKind = if (docType == DocumentDraftType.SOP) {
            "Standard Operating Procedure (SOP)"
        } else {
            "Validation / CAPA Investigation Protocol"
        }

        val systemPrompt =
            "You are GMPilot, a pharmaceutical Quality Assurance technical writer. " +
                "Return ONLY a valid JSON object (no markdown) with exact keys: " +
                "title (string), docNumber (string), sections (array of {heading, body}). " +
                "Include sections: 1. Purpose, 2. Scope, 3. Responsibilities, 4. Procedure, 5. Data Integrity & ALCOA+, 6. References."

        val userPrompt = "Draft an inspection-ready $docKind for:\n$topicOrContext"

        val (raw, modelUsed) = callWithAutoSwitch(
            apiKey = apiKey,
            preferredModelId = preferredModelId,
            autoSwitch = autoSwitch,
            cachedModels = cachedModels,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 4096
        )

        val json = extractJsonObject(raw)
        val sections: List<Pair<String, String>>
        val title: String
        val docNumber: String
        if (json != null) {
            val arr = json.optJSONArray("sections")
            sections = if (arr != null) {
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    val h = obj.optString("heading", "Section ${i + 1}")
                    val b = obj.optString("body", "")
                    if (b.isNotBlank()) h to b else null
                }
            } else {
                listOf("1. Draft Content" to stripThinking(raw))
            }
            title = json.optString("title", "cGMP $docKind")
            docNumber = json.optString(
                "docNumber",
                if (docType == DocumentDraftType.SOP) "SOP-OR-001" else "PRO-OR-001"
            )
        } else {
            sections = listOf("1. Draft ($docKind — ${shortModelName(modelUsed)})" to stripThinking(raw))
            title = "cGMP $docKind"
            docNumber = if (docType == DocumentDraftType.SOP) "SOP-OR-001" else "PRO-OR-001"
        }

        val rawText = sections.joinToString("\n\n") { "${it.first}\n${it.second}" }
        return OpenRouterOutcome(
            DraftedDocumentResult(
                docType = docType,
                title = title,
                docNumber = "$docNumber (${shortModelName(modelUsed)})",
                sections = sections,
                rawText = rawText
            ),
            modelUsed
        )
    }

    suspend fun extractStructured483Observations(
        apiKey: String,
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>,
        rawText: String,
        sourceFileName: String,
        driveFileId: String
    ): OpenRouterOutcome<List<Parsed483Observation>> {
        val userPrompt = Fda483PdfParser.buildAiUserPrompt(rawText, sourceFileName) + "\n\nSTRICT RULES: Return ONLY valid JSON with key \"observations\" (no markdown/prose). Exclude boilerplate like \"they are inspectional observations\", \"EMPLOYEE(S) SIGNATURE\", and \"SIGNATURE DATE ISSUED\". Keep auditorNames strictly to investigator names."
        val (raw, modelUsed) = callWithAutoSwitch(
            apiKey = apiKey,
            preferredModelId = preferredModelId,
            autoSwitch = autoSwitch,
            cachedModels = cachedModels,
            systemPrompt = Fda483PdfParser.AI_EXTRACTION_SYSTEM_PROMPT,
            userPrompt = userPrompt,
            maxTokens = 8192
        )
        val arr = extractObservationsArray(raw)
        val parsed = if (arr != null) {
            Fda483PdfParser.parseFromAiJsonArray(arr, sourceFileName, driveFileId)
        } else {
            emptyList()
        }
        return OpenRouterOutcome(parsed, modelUsed)
    }

    suspend fun extractStructuredWarningLetters(
        apiKey: String,
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>,
        letter: WarningLetterIndexItem,
        rawText: String
    ): OpenRouterOutcome<List<ParsedWarningLetterObservation>> {
        val userPrompt = FdaWarningLettersService.buildAiUserPrompt(letter, rawText) + "\n\nSTRICT RULES: Return ONLY valid JSON with key \"observations\" (no markdown/prose). Exclude webpage headers like \"Delivery Method\" or \"Recipient\". Extract true 7-10 digit FEI number and legal firm name."
        val (raw, modelUsed) = callWithAutoSwitch(
            apiKey = apiKey,
            preferredModelId = preferredModelId,
            autoSwitch = autoSwitch,
            cachedModels = cachedModels,
            systemPrompt = FdaWarningLettersService.AI_SYSTEM_PROMPT,
            userPrompt = userPrompt,
            maxTokens = 8192
        )
        val arr = extractObservationsArray(raw)
        val parsed = if (arr != null) {
            FdaWarningLettersService.parseFromAiJsonArray(arr, letter)
        } else {
            emptyList()
        }
        return OpenRouterOutcome(parsed, modelUsed)
    }

    private suspend fun callWithAutoSwitch(
        apiKey: String,
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int
    ): Pair<String, String> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            throw IllegalStateException("OpenRouter API key is missing. Add it in Settings → OpenRouter Free Models.")
        }

        val candidates = buildCandidateModels(preferredModelId, autoSwitch, cachedModels)
        var lastError: Exception? = null

        for (modelId in candidates) {
            try {
                val reply = executeChatCompletion(
                    apiKey = cleanKey,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    maxTokens = maxTokens
                )
                return reply to modelId
            } catch (e: CancellationException) {
                throw e
            } catch (e: OpenRouterHttpException) {
                lastError = e
                AppErrorLogger.log("OpenRouter", "Model $modelId returned HTTP ${e.code}: ${e.safeMessage}", e)
                if (!e.retryable || !autoSwitch) {
                    throw e
                }
            } catch (e: IOException) {
                lastError = e
                AppErrorLogger.log("OpenRouter", "Model $modelId network error; trying next free model", e)
                if (!autoSwitch) throw e
            }
        }
        throw lastError ?: IOException("All selected OpenRouter free models failed. Try refreshing models in Settings or switch to Offline Search.")
    }

    private suspend fun executeChatCompletion(
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int
    ): String = withContext(Dispatchers.IO) {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userPrompt))

        val payload = JSONObject()
            .put("model", modelId)
            .put("messages", messages)
            .put("temperature", 0.0)
            .put("max_tokens", maxTokens)
            .toString()

        val request = Request.Builder()
            .url(CHAT_COMPLETIONS_URL)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("HTTP-Referer", "https://gmpilot.local")
            .header("X-Title", "GMPilot PharmaGuard AI")
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val safeMsg = sanitize(extractErrorMessage(rawBody, "HTTP ${response.code}"), apiKey)
                val friendly = when (response.code) {
                    401 -> "Invalid OpenRouter API key. Update it in Settings → OpenRouter Free Models."
                    402 -> "This model requires credits. Pick a :free model or Auto Free Router."
                    429 -> "Rate limit hit on ${shortModelName(modelId)}. Switching or try again shortly."
                    else -> "OpenRouter (${shortModelName(modelId)}): $safeMsg"
                }
                val retryable = response.code in setOf(404, 408, 429, 500, 502, 503, 504)
                throw OpenRouterHttpException(response.code, friendly, retryable)
            }

            val root = runCatching { JSONObject(rawBody) }.getOrNull()
                ?: throw OpenRouterHttpException(502, "Malformed response from OpenRouter.", true)

            val content = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
                .trim()

            if (content.isEmpty()) {
                throw OpenRouterHttpException(502, "Empty response from ${shortModelName(modelId)}.", true)
            }
            content
        }
    }

    private fun buildCandidateModels(
        preferredModelId: String,
        autoSwitch: Boolean,
        cachedModels: List<OpenRouterModelInfo>
    ): List<String> {
        val preferred = preferredModelId.trim().ifEmpty { OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL }
        if (!autoSwitch) return listOf(preferred)

        val fallbacks = buildList {
            add(preferred)
            if (preferred != OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL) {
                add(OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL)
            }
            cachedModels
                .map { it.id }
                .filter { id ->
                    id != preferred &&
                        id != OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL &&
                        !id.contains("-vl", ignoreCase = true)
                }
                .take(2)
                .forEach { add(it) }
        }
        return fallbacks.distinct()
    }

    private fun extractErrorMessage(body: String, fallback: String): String =
        runCatching {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: fallback
        }.getOrDefault(fallback).take(220)

    private fun sanitize(text: String, secret: String): String =
        if (secret.isBlank()) text else text.replace(secret, "[REDACTED]")

    private fun stripThinking(raw: String): String =
        raw.replace(THINK_BLOCK_REGEX, "")
            .replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()

    private fun extractJsonObject(raw: String): JSONObject? {
        val cleaned = stripThinking(raw)
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(cleaned.substring(start, end + 1)) }.getOrNull()
    }

    private fun extractObservationsArray(raw: String): JSONArray? {
        val cleaned = stripThinking(raw)
        extractJsonObject(cleaned)?.optJSONArray("observations")?.takeIf { it.length() > 0 }?.let { return it }
        val marker = cleaned.indexOf("\"observations\"")
        val from = if (marker >= 0) cleaned.indexOf('[', marker) else cleaned.indexOf('[')
        if (from < 0) return null
        val out = JSONArray()
        var inStr = false; var esc = false; var depth = 0; var start = -1
        for (i in from until cleaned.length) {
            val c = cleaned[i]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) {
                '"' -> inStr = true
                '{' -> { if (depth == 0) start = i; depth++ }
                '}' -> if (depth > 0) { depth--; if (depth == 0 && start >= 0) { runCatching { JSONObject(cleaned.substring(start, i + 1)) }.getOrNull()?.let { out.put(it) }; start = -1 } }
            }
        }
        return out.takeIf { it.length() > 0 }
    }

    private fun shortModelName(modelId: String): String =
        modelId.substringAfterLast('/').removeSuffix(":free").ifBlank { modelId }

    private companion object {
        const val CHAT_COMPLETIONS_URL = "https://openrouter.ai/api/v1/chat/completions"
        const val MODELS_URL = "https://openrouter.ai/api/v1/models"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    }
}
