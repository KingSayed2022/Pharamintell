package com.example.data.repository

import android.util.Log
import com.example.core.AppErrorLogger
import com.example.data.local.PdfGroundingContext
import com.example.data.model.ComplianceQaMessage
import com.example.data.model.ComplianceQaStructuredAnswer
import com.example.data.model.DocumentDraftType
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.SimilarCaseMatch
import com.example.data.model.SituationAnalysisResult
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val AI_TAG = "AiComplianceService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 90_000L
private const val FALLBACK_TIMEOUT_MS = 75_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class AiComplianceService {

    private val qaSchema = Schema.obj(
        properties = mapOf(
            "guidelinesAnswer" to Schema.string(description = "Well-spaced, readable regulatory / cGMP guidance explanation (use short paragraphs separated by blank lines and bullet points where helpful; do NOT mix FDA 483 inspection observations here)"),
            "guidelinesReference" to Schema.string(description = "Exact regulatory guideline citations (e.g., 21 CFR 211.192, ICH Q7 Section 12.10, WHO TRS, EU GMP, CDSCO Schedule M, PDF filename & page)"),
            "guidelinesExample" to Schema.string(description = "Practical real-world cGMP shop-floor, CSV, or lab compliance example"),
            "guidelinesSource" to Schema.string(description = "Primary guideline PDF filename & page number(s), or standard regulatory guideline"),
            "fda483Answer" to Schema.string(description = "Well-spaced summary ONLY of relevant US FDA Form 483 inspection observations, warning trends, and what investigators cite (separate each observation with a blank line; if no local 483 matches, provide typical FDA 483 citation patterns for this topic)"),
            "fda483Reference" to Schema.string(description = "Exact FDA 483 observation numbers, years, and CFR citations referenced"),
            "fda483Example" to Schema.string(description = "Concrete CAPA / inspection-readiness action to prevent this FDA 483 observation"),
            "fda483Source" to Schema.string(description = "Source of 483 records (e.g., Local FDA 483 Database / US FDA Inspection Patterns)")
        )
    )

    private val situationSchema = Schema.obj(
        properties = mapOf(
            "situationSummary" to Schema.string(description = "Concise summary of the observed deviation or compliance issue"),
            "regulatoryRiskLevel" to Schema.enumeration(
                values = listOf("HIGH", "MODERATE", "LOW"),
                description = "Severity risk during an FDA/EMA/WHO/CDSCO inspection"
            ),
            "similarCases" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "citationLabel" to Schema.string(description = "Short citation such as 'FDA 483 – 2023' or 'ICH Q7 – 7.1.4'"),
                        "detail" to Schema.string(description = "How that precedent or guideline section relates to this situation")
                    )
                ),
                description = "3 to 5 similar FDA 483 cases and ICH/WHO/EU/21 CFR guideline sections"
            ),
            "rootCauseAndImpact" to Schema.string(description = "Compliance impact on batch quality, data integrity, and audit readiness"),
            "immediateCapaSteps" to Schema.array(
                items = Schema.string(),
                description = "Concrete immediate containment and CAPA steps"
            ),
            "primaryReference" to Schema.string(description = "Primary regulatory reference string")
        )
    )

    private val draftSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Formal cGMP SOP or Protocol title"),
            "docNumber" to Schema.string(description = "Controlled document code such as SOP-QA-042 or VAL-PRO-019"),
            "sections" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "heading" to Schema.string(description = "Section heading such as 1. Purpose, 2. Scope, 3. Responsibilities, 4. Procedure, 5. Data Integrity & References"),
                        "body" to Schema.string(description = "Detailed inspection-ready section content")
                    )
                ),
                description = "Ordered sections of the drafted SOP or Protocol"
            )
        )
    )

    private val fda483ExtractSchema = Schema.obj(
        properties = mapOf(
            "observations" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "observationNumber" to Schema.string(description = "Clean observation number like 1, 2, 3"),
                        "auditorNames" to Schema.string(description = "Semicolon-separated FDA investigator full names"),
                        "citationTitle" to Schema.string(description = "Exact verbatim FDA regulatory citation sentence opening the observation"),
                        "year" to Schema.integer(description = "4-digit inspection year"),
                        "inspectionDates" to Schema.string(description = "Date range like 5/6/2026 - 5/15/2026"),
                        "firmName" to Schema.string(description = "Full legal firm/company name"),
                        "feiNumber" to Schema.string(description = "7-10 digit FEI number"),
                        "keyReferences" to Schema.string(description = "Semicolon-separated Protocols, SOPs, Equipment IDs, Complaint Nos, Line/Block"),
                        "summaryOfSpecificFindings" to Schema.string(description = "Concise factual findings formatted as A) ... B) ... C) ..."),
                        "category" to Schema.string(description = "Domain / Subcategory label"),
                        "cfrCitation" to Schema.string(description = "21 CFR citation tag if stated or clear"),
                        "status" to Schema.string(description = "Always Open - Response Draft Pending")
                    )
                ),
                description = "All Form FDA 483 observations extracted from the PDF"
            )
        )
    )

    private val warningLetterExtractSchema = Schema.obj(
        properties = mapOf(
            "observations" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "obsNumber" to Schema.string(description = "WL-1, WL-2, WL-3..."),
                        "auditorNames" to Schema.string(description = "FDA signatory name(s) and/or issuing office (e.g., Francis Godwin / CDER & CVM)"),
                        "subjectCitation" to Schema.string(description = "Exact violation heading or 21 CFR citation opening the finding"),
                        "year" to Schema.integer(description = "4-digit inspection year"),
                        "inspectionDates" to Schema.string(description = "Inspection date range from the opening paragraph (e.g., March 18 - March 26, 2026)"),
                        "firmName" to Schema.string(description = "Exact legal firm name"),
                        "feiNumber" to Schema.string(description = "7-10 digit FEI number stated in the letter"),
                        "keyReferences" to Schema.string(description = "Semicolon-separated MARCS-CMS #, 21 CFR clauses, SOPs, batches, equipment/instruments (HPLC/FTIR), or products"),
                        "summaryOfViolations" to Schema.string(description = "Concise factual violation summary formatted as A) ... B) ... C) ..."),
                        "category" to Schema.string(description = "Domain / Subcategory label such as Investigations / CAPA or Data Integrity / Computer Systems"),
                        "status" to Schema.string(description = "Open - Warning Letter Issued (date)")
                    )
                ),
                description = "All distinct violations/observations from the FDA Warning Letter"
            )
        )
    )

    private fun jsonConfig(schema: Schema, maxTokens: Int, level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun createModel(modelName: String, schema: Schema, maxTokens: Int, level: ThinkingLevel, systemText: String): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = jsonConfig(schema, maxTokens, level),
            systemInstruction = content { text(systemText) }
        )

    private val qaSystemPrompt =
        "You are GMPilot, a senior pharmaceutical cGMP regulatory compliance AI specialist covering US FDA (21 CFR 210/211/11), " +
            "ICH (Q7/Q8/Q9/Q10/Q11/Q12), WHO TRS, EU GMP & Annex 11, Health Canada, CDSCO Schedule M, and GAMP 5. " +
            "ALWAYS separate your answer cleanly into TWO distinct sections: " +
            "(1) guidelines* — strictly regulatory/guideline rules & PDF excerpts, using short paragraphs and bullet points with blank lines between points, and " +
            "(2) fda483* — strictly US FDA Form 483 observations, citations, and preventive actions. " +
            "When PDF excerpts are provided, prioritize them and cite exact PDF filename and page number(s)."

    private val primaryQaModel by lazy { createModel(PRIMARY_MODEL, qaSchema, 8192, ThinkingLevel.LOW, qaSystemPrompt) }
    private val fallbackQaModel by lazy { createModel(FALLBACK_MODEL, qaSchema, 8192, ThinkingLevel.MINIMAL, qaSystemPrompt) }

    private val situationSystemPrompt =
        "You are GMPilot, a senior pharma QA inspection readiness and FDA 483 analyst. " +
            "Evaluate observed batch record, lab, CSV, or manufacturing situations against US FDA Form 483 precedents, " +
            "ICH, WHO, EU GMP, Health Canada, CDSCO guidelines, and matched excerpts from the user's PDF library."

    private val primarySituationModel by lazy { createModel(PRIMARY_MODEL, situationSchema, 8192, ThinkingLevel.LOW, situationSystemPrompt) }
    private val fallbackSituationModel by lazy { createModel(FALLBACK_MODEL, situationSchema, 8192, ThinkingLevel.MINIMAL, situationSystemPrompt) }

    private val draftSystemPrompt =
        "You are GMPilot, a pharmaceutical Quality Assurance technical writer. " +
            "Draft clear, audit-ready cGMP SOPs and validation/CAPA protocols aligned with 21 CFR 211, ALCOA+ data integrity, ICH Q10, and GAMP."

    private val primaryDraftModel by lazy { createModel(PRIMARY_MODEL, draftSchema, 8192, ThinkingLevel.LOW, draftSystemPrompt) }
    private val fallbackDraftModel by lazy { createModel(FALLBACK_MODEL, draftSchema, 8192, ThinkingLevel.MINIMAL, draftSystemPrompt) }

    private val primary483Model by lazy {
        createModel(PRIMARY_MODEL, fda483ExtractSchema, 8192, ThinkingLevel.LOW, Fda483PdfParser.AI_EXTRACTION_SYSTEM_PROMPT)
    }
    private val fallback483Model by lazy {
        createModel(FALLBACK_MODEL, fda483ExtractSchema, 8192, ThinkingLevel.MINIMAL, Fda483PdfParser.AI_EXTRACTION_SYSTEM_PROMPT)
    }

    private val primaryWarningModel by lazy {
        createModel(PRIMARY_MODEL, warningLetterExtractSchema, 8192, ThinkingLevel.LOW, FdaWarningLettersService.AI_SYSTEM_PROMPT)
    }
    private val fallbackWarningModel by lazy {
        createModel(FALLBACK_MODEL, warningLetterExtractSchema, 8192, ThinkingLevel.MINIMAL, FdaWarningLettersService.AI_SYSTEM_PROMPT)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        val message = e.message.orEmpty().lowercase()
        val causeMessage = e.cause?.message.orEmpty().lowercase()
        val combined = "$message $causeMessage"
        if ("app check" in combined || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined)) {
            return false
        }
        if (e is ServerException) {
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in combined }
        }
        val name = e::class.simpleName.orEmpty().lowercase()
        return "unknown" in name || "ioexception" in name || "socket" in combined || "timeout" in combined
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            AppErrorLogger.log("AiService", "Primary model ($PRIMARY_MODEL) timed out after ${PRIMARY_TIMEOUT_MS}ms; trying fallback", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                AppErrorLogger.log("AiService", "Primary model ($PRIMARY_MODEL) non-transient failure", e)
                throw e
            }
            AppErrorLogger.log("AiService", "Primary model ($PRIMARY_MODEL) transient failure; trying fallback", e)
        }
        return try {
            withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppErrorLogger.log("AiService", "Fallback model ($FALLBACK_MODEL) failed", e)
            throw e
        }
    }

    private fun parseJsonSafely(raw: String, operation: String): JSONObject {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            AppErrorLogger.log(
                "AiJsonParse",
                "$operation returned invalid JSON (${cleaned.length} chars): ${cleaned.take(240)}",
                e
            )
            throw IllegalStateException("AI response format error during $operation. Check Error Log for details.", e)
        }
    }

    suspend fun answerComplianceQuestion(
        question: String,
        history: List<ComplianceQaMessage>,
        pdfGrounding: PdfGroundingContext,
        relevant483s: List<Fda483RecordEntity>
    ): ComplianceQaStructuredAnswer {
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
            pdfGrounding.matchedExcerpts.joinToString("\n\n") { excerpt ->
                "=== [${excerpt.fileName} | Page ${excerpt.pageNumber}] ===\n${excerpt.text}"
            }
        }

        val recentTurns = history.takeLast(4).joinToString("\n") {
            val speaker = if (it.isFromUser) "User" else "GMPilot"
            "$speaker: ${it.questionOrText.take(220)}"
        }

        val promptContent = content {
            pdfGrounding.scannedPdfFallbacks.take(1).forEach { (fileName, bytes) ->
                text("Attached Scanned PDF: $fileName")
                inlineData(bytes, "application/pdf")
            }
            text(
                buildString {
                    appendLine("Recent conversation context:")
                    appendLine(recentTurns.ifBlank { "None" })
                    appendLine("\nMatched Excerpts from User's PDF Library (${pdfGrounding.searchedPdfCount} PDFs searched):")
                    appendLine(pdfExcerptsText)
                    appendLine("\nRelevant FDA 483 database context:")
                    appendLine(fdaContext)
                    appendLine("\nUser Question: $question")
                    appendLine("Respond with a concise cGMP answer, exact regulatory reference, practical example, and source citation (include PDF filename & page number when matched above).")
                }
            )
        }

        val jsonString = runWithFallback(primaryQaModel, fallbackQaModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) throw IllegalStateException("AI returned an empty answer.")
        val json = parseJsonSafely(jsonString, "AskQuestion")
        val fallbackGuidelineSource = pdfGrounding.matchedExcerpts.firstOrNull()?.let { "${it.fileName}, Page ${it.pageNumber}" }
            ?: "Regulatory cGMP Guidance"
        val fallback483Source = relevant483s.firstOrNull()?.let { "Local FDA 483 DB (${it.obsNumber})" }
            ?: "US FDA 483 Citation Patterns"
        val gAnswer = json.optString("guidelinesAnswer")
            .ifBlank { json.optString("answer", "No guideline summary generated.") }
        val gRef = json.optString("guidelinesReference")
            .ifBlank { json.optString("reference", "21 CFR Part 211 / ICH Q10") }
        val gExample = json.optString("guidelinesExample")
            .ifBlank { json.optString("example", "Maintain contemporaneous ALCOA+ audit trails.") }
        val gSource = json.optString("guidelinesSource")
            .ifBlank { json.optString("source", fallbackGuidelineSource) }
        val fAnswer = json.optString("fda483Answer").ifBlank {
            if (relevant483s.isNotEmpty()) {
                relevant483s.take(4).joinToString("\n\n") {
                    "• ${it.obsNumber} (${it.year}, ${it.company}) — ${it.title}\n${it.summary}"
                }
            } else {
                "No direct local Form FDA 483 record matched this exact query. Review related CFR citations under the Guidelines tab or sync more 483 PDFs from Drive."
            }
        }
        val fRef = json.optString("fda483Reference").ifBlank {
            relevant483s.take(3).joinToString("; ") { "${it.obsNumber} [${it.citation}]" }
                .ifBlank { "21 CFR Part 211" }
        }
        val fExample = json.optString("fda483Example").ifBlank {
            relevant483s.firstOrNull()?.preventiveControl?.takeIf { it.isNotBlank() }
                ?: "Perform documented QA impact assessment and verify CAPA effectiveness before closing."
        }
        val fSource = json.optString("fda483Source").ifBlank { fallback483Source }

        return ComplianceQaStructuredAnswer(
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
    }

    suspend fun analyzeObservedSituation(
        situation: String,
        relevant483s: List<Fda483RecordEntity>,
        pdfGrounding: PdfGroundingContext
    ): SituationAnalysisResult {
        val fdaContext = relevant483s.take(6).joinToString("\n") {
            "- ${it.obsNumber} (${it.year}): ${it.title} [${it.citation}] — ${it.summary}"
        }

        val pdfExcerptsText = if (pdfGrounding.matchedExcerpts.isEmpty()) {
            "No matching excerpts across ${pdfGrounding.searchedPdfCount} selected PDFs."
        } else {
            pdfGrounding.matchedExcerpts.take(6).joinToString("\n\n") { excerpt ->
                "=== [${excerpt.fileName} | Page ${excerpt.pageNumber}] ===\n${excerpt.text}"
            }
        }

        val promptContent = content {
            pdfGrounding.scannedPdfFallbacks.take(1).forEach { (fileName, bytes) ->
                text("Attached Scanned PDF: $fileName")
                inlineData(bytes, "application/pdf")
            }
            text(
                "Observed Situation: $situation\n\n" +
                    "Matched Excerpts from User's PDF Library:\n$pdfExcerptsText\n\n" +
                    "Local FDA 483 Records for comparison:\n$fdaContext\n\n" +
                    "Identify regulatory risk level, similar FDA 483 / ICH / WHO / EU / CDSCO / 21 CFR cases, compliance impact, and immediate CAPA steps."
            )
        }

        val jsonString = runWithFallback(primarySituationModel, fallbackSituationModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) throw IllegalStateException("AI returned an empty situation analysis.")
        val json = parseJsonSafely(jsonString, "SituationObserved")
        val casesArray = json.optJSONArray("similarCases")
        val cases = if (casesArray != null) {
            (0 until casesArray.length()).mapNotNull { i ->
                val obj = casesArray.optJSONObject(i) ?: return@mapNotNull null
                SimilarCaseMatch(
                    citationLabel = obj.optString("citationLabel", "FDA 483"),
                    detail = obj.optString("detail", "")
                )
            }
        } else emptyList()

        val capaArray = json.optJSONArray("immediateCapaSteps")
        val capas = if (capaArray != null) {
            (0 until capaArray.length()).mapNotNull { capaArray.optString(it).takeIf { s -> s.isNotBlank() } }
        } else emptyList()

        return SituationAnalysisResult(
            situationSummary = json.optString("situationSummary", situation),
            regulatoryRiskLevel = json.optString("regulatoryRiskLevel", "MODERATE"),
            similarCases = cases,
            rootCauseAndImpact = json.optString("rootCauseAndImpact", ""),
            immediateCapaSteps = capas,
            primaryReference = json.optString("primaryReference", "21 CFR 211 / ICH Q7")
        )
    }

    suspend fun draftComplianceDocument(
        docType: DocumentDraftType,
        topicOrContext: String
    ): DraftedDocumentResult {
        if (docType == DocumentDraftType.ANSWER_PDF) {
            val sections = listOf(
                "1. Compliance Summary" to topicOrContext.trim()
            )
            return DraftedDocumentResult(
                docType = docType,
                title = "GMPilot Compliance Reference Export",
                docNumber = "GMP-EXP-${(System.currentTimeMillis() % 10000).toString().padStart(4, '0')}",
                sections = sections,
                rawText = topicOrContext.trim()
            )
        }

        val docKind = if (docType == DocumentDraftType.SOP) {
            "Standard Operating Procedure (SOP)"
        } else {
            "Validation / CAPA Investigation Protocol"
        }

        val prompt =
            "Draft a structured, inspection-ready pharmaceutical $docKind based on the following topic or compliance finding:\n" +
                "$topicOrContext\n\n" +
                "Include sections: 1. Purpose, 2. Scope, 3. Responsibilities, 4. Step-by-Step Procedure, 5. Data Integrity & ALCOA+ Controls, 6. Regulatory References."

        val jsonString = runWithFallback(primaryDraftModel, fallbackDraftModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) throw IllegalStateException("AI returned an empty draft.")
        val json = parseJsonSafely(jsonString, "CreateDocument")
        val sectionsArray = json.optJSONArray("sections")
        val sections = if (sectionsArray != null) {
            (0 until sectionsArray.length()).mapNotNull { i ->
                val obj = sectionsArray.optJSONObject(i) ?: return@mapNotNull null
                val heading = obj.optString("heading", "Section ${i + 1}")
                val body = obj.optString("body", "")
                if (body.isNotBlank()) heading to body else null
            }
        } else emptyList()

        val rawText = sections.joinToString("\n\n") { "${it.first}\n${it.second}" }
        return DraftedDocumentResult(
            docType = docType,
            title = json.optString("title", "cGMP $docKind"),
            docNumber = json.optString("docNumber", if (docType == DocumentDraftType.SOP) "SOP-QA-001" else "PRO-CAPA-001"),
            sections = sections,
            rawText = rawText
        )
    }

    suspend fun extractStructured483Observations(
        rawText: String,
        sourceFileName: String,
        driveFileId: String
    ): List<Parsed483Observation> {
        val prompt = Fda483PdfParser.buildAiUserPrompt(rawText, sourceFileName)
        val jsonString = runWithFallback(primary483Model, fallback483Model) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }
        if (jsonString.isBlank()) return emptyList()
        val json = parseJsonSafely(jsonString, "Fda483AiExtract")
        val arr = json.optJSONArray("observations") ?: return emptyList()
        return Fda483PdfParser.parseFromAiJsonArray(arr, sourceFileName, driveFileId)
    }

    suspend fun extractStructuredWarningLetters(
        letter: WarningLetterIndexItem,
        rawText: String
    ): List<ParsedWarningLetterObservation> {
        val prompt = FdaWarningLettersService.buildAiUserPrompt(letter, rawText)
        val jsonString = runWithFallback(primaryWarningModel, fallbackWarningModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }
        if (jsonString.isBlank()) return emptyList()
        val json = parseJsonSafely(jsonString, "WarningLetterAiExtract")
        val arr = json.optJSONArray("observations") ?: return emptyList()
        return FdaWarningLettersService.parseFromAiJsonArray(arr, letter)
    }
}
