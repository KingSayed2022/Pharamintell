package com.example.data.repository

import com.example.data.model.Fda483RecordEntity
import java.security.MessageDigest
import java.util.Calendar

/**
 * Deterministic on-device parser that extracts structured FDA Form 483 observations
 * from PDF text without requiring any cloud AI key or API quota.
 */
object Fda483PdfParser {

    private val OBSERVATION_SPLIT_REGEX = Regex(
        "(?im)(?:^|[|\\u2022\\-])\\s*OBSERVATION\\s*(?:#|NO\\.?|NUMBER)?\\s*(\\d{1,2})\\b[:.\\-\\s]*"
    )
    private val CITATION_REGEX = Regex(
        "\\b(?:21\\s*CFR\\s*(?:Part\\s*\\d+|\\d{2,3}\\.\\d+(?:\\([a-z0-9]+\\))*)|ICH\\s*Q\\d{1,2}(?:\\s*[\\d.]+)?|EU\\s*(?:GMP|Annex)\\s*\\d+|Schedule\\s*M)\\b",
        RegexOption.IGNORE_CASE
    )
    private val FOUR_DIGIT_YEAR_REGEX = Regex("\\b(199\\d|20[0-2]\\d)\\b")
    private val SHORT_DATE_YEAR_REGEX = Regex("\\b\\d{1,2}[./\\-]\\d{1,2}[./\\-](\\d{2})\\b")
    private val COMPANY_PATTERNS = listOf(
        Regex("(?im)NAME\\s+AND\\s+TITLE\\s+OF\\s+INDIVIDUAL[^\\n]*\\n+\\s*(?:[^\\n]+\\n)?\\s*FIRM\\s+NAME\\s*[:\\-]?\\s*([^\\n]{3,90})"),
        Regex("(?im)FIRM\\s+NAME\\s*[:\\-]?\\s*([^\\n]{3,90})"),
        Regex("(?im)ESTABLISHMENT\\s+NAME\\s*[:\\-]?\\s*([^\\n]{3,90})")
    )

    fun parseObservations(
        rawText: String,
        sourceFileName: String,
        driveFileId: String
    ): List<Fda483RecordEntity> {
        val normalized = rawText
            .replace("\u00A0", " ")
            .replace("\u2007", " ")
            .replace("\u202F", " ")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.length < 40) {
            return emptyList()
        }

        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        val year = extractInspectionYear(sourceFileName, normalized, currentYear)

        val company = extractCompanyName(normalized, sourceFileName)
        val shortHash = shortHash(driveFileId.ifBlank { sourceFileName })

        val matches = OBSERVATION_SPLIT_REGEX.findAll(normalized).toList()
        if (matches.isEmpty()) {
            val summary = cleanBlock(normalized).take(900)
            val citation = extractCitations(normalized)
            val category = classifyCategory(summary)
            return listOf(
                Fda483RecordEntity(
                    obsNumber = "483-$shortHash-01",
                    year = year,
                    company = company,
                    category = category,
                    title = buildTitle(category, summary),
                    citation = citation,
                    summary = summary,
                    preventiveControl = defaultPreventiveControl(category),
                    syncedToCloud = true
                )
            )
        }

        return matches.mapIndexed { idx, match ->
            val obsIndex = match.groupValues.getOrNull(1)?.toIntOrNull() ?: (idx + 1)
            val bodyStart = match.range.last + 1
            val bodyEnd = matches.getOrNull(idx + 1)?.range?.first ?: normalized.length
            val rawSection = normalized.substring(bodyStart, bodyEnd).trim()
            val cleaned = cleanBlock(rawSection)
            val summary = cleaned.take(900)
            val citation = extractCitations(rawSection)
            val category = classifyCategory(summary)
            Fda483RecordEntity(
                obsNumber = "483-$shortHash-${obsIndex.toString().padStart(2, '0')}",
                year = year,
                company = company,
                category = category,
                title = buildTitle(category, summary),
                citation = citation,
                summary = summary,
                preventiveControl = defaultPreventiveControl(category),
                syncedToCloud = true
            )
        }.filter { it.summary.isNotBlank() }
    }

    private fun extractCompanyName(text: String, fileName: String): String {
        val header = text.take(2500)
        for (regex in COMPANY_PATTERNS) {
            val found = regex.find(header)?.groupValues?.getOrNull(1)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(80)
            if (!found.isNullOrBlank() && found.length >= 3 && !found.equals("street address", ignoreCase = true)) {
                return found
            }
        }
        return fileName
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("(?i)^\\s*emailing\\s+"), "")
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("\\b483\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(?i)\\b(?:redacted|final)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(60)
            .ifBlank { "FDA 483 Facility" }
    }

    private fun extractInspectionYear(fileName: String, body: String, currentYear: Int): Int {
        val validRange = 1995..(currentYear + 1)
        FOUR_DIGIT_YEAR_REGEX.findAll(fileName)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .firstOrNull { it in validRange }
            ?.let { return it }

        SHORT_DATE_YEAR_REGEX.findAll(fileName)
            .mapNotNull { it.groupValues[1].toIntOrNull()?.let { yy -> 2000 + yy } }
            .firstOrNull { it in validRange }
            ?.let { return it }

        val header = body.take(2000)
        FOUR_DIGIT_YEAR_REGEX.findAll(header)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .firstOrNull { it in validRange }
            ?.let { return it }

        SHORT_DATE_YEAR_REGEX.findAll(header)
            .mapNotNull { it.groupValues[1].toIntOrNull()?.let { yy -> 2000 + yy } }
            .firstOrNull { it in validRange }
            ?.let { return it }

        return currentYear
    }

    private fun extractCitations(text: String): String {
        val found = CITATION_REGEX.findAll(text)
            .map { it.value.replace(Regex("\\s+"), " ").trim() }
            .distinct()
            .take(3)
            .toList()
        return found.joinToString(" / ").ifBlank { "21 CFR Part 211" }
    }

    private fun classifyCategory(text: String): String {
        val lower = text.lowercase()
        val scores = mapOf(
            "Data Integrity" to listOf("audit trail", "alcoa", "deleted", "electronic record", "password", "shared login", "backup", "metadata", "raw data", "chromato", "hplc"),
            "OOS/OOT" to listOf("oos", "out-of-specification", "out of specification", "retest", "invalidat", "dissolution", "testing into compliance", "lab error"),
            "Validation" to listOf("validation", "qualification", "ppq", "cpv", "cleaning validation", "hold time", "computerized", "gamp", "spreadsheet"),
            "Deviations" to listOf("deviation", "capa", "investigation", "root cause", "discrepancy", "unexplained", "complaint", "effectiveness"),
            "Equipment" to listOf("calibration", "equipment", "balance", "preventive maintenance", "utensil", "cleaning log", "use log", "sanitiz"),
            "Sterility / EM" to listOf("steril", "aseptic", "environmental monitoring", "viabl", "grade a", "iso 5", "media fill", "endotoxin"),
            "Documentation" to listOf("bmr", "batch record", "signature", "backdat", "incomplete record", "sop", "written procedure", "control record")
        )
        return scores.maxByOrNull { (_, keywords) -> keywords.count { it in lower } }
            ?.takeIf { (_, keywords) -> keywords.any { it in lower } }
            ?.key
            ?: "Quality Control"
    }

    private fun buildTitle(category: String, summary: String): String {
        val firstSentence = summary.split(Regex("[.\\n]"))
            .firstOrNull { it.trim().length > 12 }
            ?.trim()
            ?.take(72)
            .orEmpty()
        return if (firstSentence.isNotEmpty()) "$category – $firstSentence" else "$category Observation"
    }

    private fun defaultPreventiveControl(category: String): String = when (category) {
        "Data Integrity" -> "Enable immutable audit trails, enforce unique user credentials, and require QA audit-trail review prior to batch release."
        "OOS/OOT" -> "Follow Phase I/II OOS investigation SOP; preserve original test solutions and prohibit retesting to override failing results without assignable cause."
        "Validation" -> "Execute formal qualification/validation protocols with predefined acceptance criteria, worst-case testing, and QA approval."
        "Deviations" -> "Perform documented root-cause analysis, assess impact on related batches, and verify CAPA effectiveness."
        "Equipment" -> "Maintain current calibration schedules, automated overdue lockouts, and contemporaneous equipment use/cleaning logs."
        "Sterility / EM" -> "Assess aseptic/EM excursions for product sterility impact and identify recovered Grade A/B organisms."
        "Documentation" -> "Enforce ALCOA+ contemporaneous dual signatures, controlled records, and complete batch review checklists."
        else -> "Investigate root cause, assess batch impact, and implement QA-approved CAPA."
    }

    private fun cleanBlock(text: String): String =
        text.replace(Regex("(?i)EMPLOYEE\\(S\\)\\s+SIGNATURE.*"), "")
            .replace(Regex("(?i)FORM\\s+FDA\\s+483.*PAGE\\s+\\d+\\s+OF\\s+\\d+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun shortHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(3).joinToString("") { "%02X".format(it) }
    }
}
