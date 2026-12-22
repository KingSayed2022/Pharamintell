package com.example.data.repository

import com.example.data.local.PdfGroundingContext
import com.example.data.model.ComplianceQaStructuredAnswer
import com.example.data.model.DocumentDraftType
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.SimilarCaseMatch
import com.example.data.model.SituationAnalysisResult

/**
 * 100% on-device regulatory search & document template engine.
 * Works with zero internet, zero cloud calls, and zero timeouts by returning
 * exact matched excerpts from the user's indexed PDF library and Room FDA 483 records.
 */
object OfflineComplianceEngine {

    fun searchQuestionOffline(
        question: String,
        pdfGrounding: PdfGroundingContext,
        matched483s: List<Fda483RecordEntity>
    ): ComplianceQaStructuredAnswer {
        val topExcerpts = pdfGrounding.matchedExcerpts.take(4)
        val top483 = matched483s.take(4)

        val guidelinesAnswer = buildString {
            if (topExcerpts.isNotEmpty()) {
                topExcerpts.forEachIndexed { idx, ex ->
                    if (idx > 0) appendLine()
                    appendLine("• ${ex.fileName} (Page ${ex.pageNumber})")
                    appendLine(condenseExcerpt(ex.text, question, maxChars = 700))
                }
            } else if (pdfGrounding.searchedPdfCount > 0) {
                appendLine("No exact keyword match found in the ${pdfGrounding.searchedPdfCount} active indexed PDF(s) for \"$question\". Try shorter keywords (e.g., validation, audit trail, OOS, signature, GAMP).")
            } else {
                appendLine("No PDFs are currently enabled for search. Open My PDFs to import ICH, WHO, EU, Canada, CDSCO, or SOP PDFs.")
            }
        }.trim()

        val guidelinesRef = topExcerpts.joinToString("; ") { "${it.fileName} p.${it.pageNumber}" }
            .ifBlank { "Offline PDF Library — Add or enable PDFs in My PDFs" }
        val guidelinesExample = "Review the cited guideline page(s) in My PDFs and verify procedures against your approved site SOP."
        val guidelinesSource = if (topExcerpts.isNotEmpty()) {
            "Offline Index: ${topExcerpts.first().fileName}, p.${topExcerpts.first().pageNumber}"
        } else {
            "Offline Guidelines (0 matches)"
        }

        val fda483Answer = if (top483.isNotEmpty()) {
            top483.joinToString("\n\n") { rec ->
                "• ${rec.obsNumber} (${rec.year}, ${rec.company}) — ${rec.title}\n${rec.summary}"
            }
        } else {
            "No matching local FDA 483 record found for \"$question\". Sync your US FDA 483 folder from Drive to add more observations."
        }
        val fda483Ref = top483.joinToString("; ") { "${it.obsNumber} [${it.citation}]" }
            .ifBlank { "Local FDA 483 Database" }
        val fda483Example = top483.firstOrNull()?.preventiveControl
            ?.takeIf { it.isNotBlank() }
            ?: "Initiate root-cause investigation and document CAPA effectiveness verification."
        val fda483Source = if (top483.isNotEmpty()) {
            "Offline FDA 483 DB (${top483.size} match${if (top483.size == 1) "" else "es"})"
        } else {
            "Offline FDA 483 DB (0 matches)"
        }

        return ComplianceQaStructuredAnswer(
            answer = guidelinesAnswer,
            reference = guidelinesRef,
            example = guidelinesExample,
            source = guidelinesSource,
            guidelinesAnswer = guidelinesAnswer,
            guidelinesReference = guidelinesRef,
            guidelinesExample = guidelinesExample,
            guidelinesSource = guidelinesSource,
            fda483Answer = fda483Answer,
            fda483Reference = fda483Ref,
            fda483Example = fda483Example,
            fda483Source = fda483Source
        )
    }

    fun analyzeSituationOffline(
        situation: String,
        matched483s: List<Fda483RecordEntity>,
        pdfGrounding: PdfGroundingContext
    ): SituationAnalysisResult {
        val tokens = tokenize(situation)

        val scored483s = matched483s.map { rec ->
            val hay = "${rec.title} ${rec.category} ${rec.citation} ${rec.summary} ${rec.preventiveControl}".lowercase()
            val hits = tokens.count { it in hay }
            rec to hits
        }.sortedByDescending { it.second }

        val best483Hits = scored483s.firstOrNull()?.second ?: 0
        val relevant483s = scored483s.filter { it.second > 0 }.take(4).map { it.first }
            .ifEmpty { scored483s.take(3).map { it.first } }

        val pdfMatches = pdfGrounding.matchedExcerpts.take(3)

        val similarCases = buildList {
            relevant483s.forEach { rec ->
                add(
                    SimilarCaseMatch(
                        citationLabel = "FDA ${rec.obsNumber} (${rec.year}) – ${rec.citation}",
                        detail = "${rec.title}: ${rec.summary}"
                    )
                )
            }
            pdfMatches.forEach { ex ->
                add(
                    SimilarCaseMatch(
                        citationLabel = "${ex.fileName} – Page ${ex.pageNumber}",
                        detail = condenseExcerpt(ex.text, situation, maxChars = 320)
                    )
                )
            }
        }

        val riskLabel = when {
            containsHighRiskKeyword(situation) || best483Hits >= 3 -> "HIGH"
            best483Hits >= 1 || pdfMatches.isNotEmpty() -> "MODERATE"
            else -> "LOW"
        }

        val rootCause = buildString {
            appendLine("[Offline Match — Keyword & Database Search]")
            if (relevant483s.isNotEmpty()) {
                appendLine("Matched ${relevant483s.size} local FDA 483 record(s) and ${pdfMatches.size} PDF excerpt(s) for this situation.")
                appendLine("Key pattern from ${relevant483s.first().obsNumber} (${relevant483s.first().category}): ${relevant483s.first().summary}")
            } else {
                appendLine("Evaluate impact on batch quality, data integrity (ALCOA+), and regulatory commitments using approved deviation SOPs.")
            }
        }.trim()

        val capaSteps = buildList {
            add("Quarantine/flag affected records, samples, or system output and preserve raw electronic data & audit trails.")
            relevant483s.map { it.preventiveControl.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(3)
                .forEach { add(it) }
            add("Initiate formal Deviation/CAPA investigation with QA review, impact assessment on other batches, and effectiveness check.")
        }

        val primaryRef = buildString {
            relevant483s.firstOrNull()?.let { append(it.citation) }
            pdfMatches.firstOrNull()?.let {
                if (isNotEmpty()) append(" | ")
                append("${it.fileName}, p.${it.pageNumber}")
            }
        }.ifBlank { "21 CFR Part 211 / ICH Q10" }

        return SituationAnalysisResult(
            situationSummary = situation,
            regulatoryRiskLevel = riskLabel,
            similarCases = similarCases,
            rootCauseAndImpact = rootCause,
            immediateCapaSteps = capaSteps,
            primaryReference = primaryRef
        )
    }

    fun draftTemplateOffline(
        docType: DocumentDraftType,
        topicOrContext: String
    ): DraftedDocumentResult {
        val clean = topicOrContext.trim()
        val idSuffix = (System.currentTimeMillis() % 10000).toString().padStart(4, '0')

        if (docType == DocumentDraftType.ANSWER_PDF) {
            return DraftedDocumentResult(
                docType = docType,
                title = "GMPilot Offline Compliance Export",
                docNumber = "GMP-EXP-$idSuffix",
                sections = listOf("1. Compliance Summary" to clean),
                rawText = clean
            )
        }

        val isSop = docType == DocumentDraftType.SOP
        val sections = if (isSop) {
            listOf(
                "1. Purpose (Offline Template)" to
                    "Establish a standardized, inspection-ready procedure addressing: $clean. Ensure compliance with applicable cGMP, ALCOA+ data integrity, and quality system requirements.",
                "2. Scope" to
                    "Applies to all relevant Manufacturing, Quality Control (QC), Quality Assurance (QA), Validation, and IT/CSV personnel involved in activities described above.",
                "3. Responsibilities" to
                    "• Operator / Analyst: Execute activities contemporaneously and record complete, accurate data.\n" +
                    "• Area Supervisor: Verify execution, review raw data and audit trails before sign-off.\n" +
                    "• Quality Assurance (QA): Approve deviations, CAPAs, document revisions, and final batch/system release.",
                "4. Procedure Outline" to
                    "4.1 Pre-Check: Confirm calibrated equipment, validated methods/software, and approved current SOP version.\n" +
                    "4.2 Execution & Context: $clean\n" +
                    "4.3 Issue Handling: Stop immediately upon discrepancy, preserve original raw data/electronic records, and notify QA.\n" +
                    "4.4 Review & Approval: Complete independent second-person verification prior to completion.",
                "5. Data Integrity & ALCOA+ Controls" to
                    "Ensure all records remain Attributable, Legible, Contemporaneous, Original, Accurate, Complete, Consistent, Enduring, and Available. Electronic systems must enforce unique user logins and immutable audit trails.",
                "6. References" to
                    "21 CFR Parts 210/211/11; ICH Q7, Q9, Q10; WHO TRS; EU GMP & Annex 11; CDSCO Schedule M; applicable site SOPs."
            )
        } else {
            listOf(
                "1. Objective & Scope (Offline Template)" to
                    "Define qualification, validation, or CAPA effectiveness verification steps for: $clean.",
                "2. Prerequisites" to
                    "• Approved User Requirement Specification (URS) / Deviation & CAPA Report.\n" +
                    "• Trained personnel and calibrated test instruments.\n" +
                    "• Data backup and audit trail configuration verified.",
                "3. Test & Verification Plan" to
                    "• Test Case 1 — Normal Operation / Control Check: Verify intended workflow meets pre-defined acceptance criteria.\n" +
                    "• Test Case 2 — Error / Negative Challenge: Confirm wrong method, missing signature, or unauthorized access is blocked or logged.\n" +
                    "• Test Case 3 — Audit Trail & Backup Review: Confirm contemporaneous timestamped logs cannot be altered or deleted.",
                "4. Acceptance Criteria" to
                    "100% of critical test steps pass with zero unresolved critical/major deviations. Deviations require documented QA disposition.",
                "5. Deviation & CAPA Handling" to
                    "Document any test failure with screenshot/raw-data evidence, assess root cause, implement correction, and re-execute affected steps under QA approval.",
                "6. Summary Report & References" to
                    "Compile raw data attachments and sign-offs into the final report. References: 21 CFR 211 / Part 11, ICH Q7/Q9/Q10, GAMP, EU Annex 11."
            )
        }

        val rawText = sections.joinToString("\n\n") { "${it.first}\n${it.second}" }
        return DraftedDocumentResult(
            docType = docType,
            title = if (isSop) "cGMP SOP (Offline Draft Template)" else "Validation / CAPA Protocol (Offline Template)",
            docNumber = if (isSop) "SOP-OFF-$idSuffix" else "PRO-OFF-$idSuffix",
            sections = sections,
            rawText = rawText
        )
    }

    private fun condenseExcerpt(pageText: String, query: String, maxChars: Int): String {
        val clean = pageText.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= maxChars) return clean

        val tokens = tokenize(query)
        val lower = clean.lowercase()
        val firstMatch = tokens.mapNotNull { tok ->
            lower.indexOf(tok).takeIf { it >= 0 }
        }.minOrNull() ?: 0

        val start = (firstMatch - 120).coerceAtLeast(0)
        val end = (start + maxChars).coerceAtMost(clean.length)
        val snippet = clean.substring(start, end).trim()
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < clean.length) "…" else ""
        return "$prefix$snippet$suffix"
    }

    private fun containsHighRiskKeyword(text: String): Boolean {
        val lower = text.lowercase()
        return listOf(
            "wrong method", "missing signature", "deleted", "altered", "backdat",
            "shared login", "password", "oos", "invalidat", "audit trail", "falsif", "unauthoriz"
        ).any { it in lower }
    }

    private fun tokenize(query: String): List<String> {
        val stopWords = setOf(
            "what", "are", "the", "is", "in", "of", "for", "and", "or", "to", "a", "an",
            "with", "about", "tell", "me", "explain", "how", "when", "why", "which", "on",
            "by", "from", "that", "this", "was", "were", "during", "identified", "performed"
        )
        return query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
    }
}
