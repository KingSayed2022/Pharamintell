package com.example.data.repository

import com.example.data.model.Fda483RecordEntity
import org.json.JSONArray
import java.security.MessageDigest
import java.util.Calendar

data class Parsed483Observation(
    val record: Fda483RecordEntity,
    val obsSeqNumber: String,
    val citationTitle: String,
    val sourceFileName: String,
    val auditorNames: String,
    val inspectionDates: String,
    val feiNumber: String,
    val keyReferences: String,
    val location: String,
    val status: String = DEFAULT_STATUS
) {
    companion object {
        const val DEFAULT_STATUS = "Open - Response Draft Pending"
    }
}

/**
 * Deterministic on-device FDA Form 483 parser + shared schema/prompt helpers used by
 * Gemini and OpenRouter AI structured extraction so all 3 modes output the exact same
 * executive 11-column spreadsheet format.
 */
object Fda483PdfParser {

    const val AI_EXTRACTION_SYSTEM_PROMPT =
        "You are a senior US FDA cGMP compliance analyst. Extract EVERY observation from the provided FDA Form 483 text " +
            "into a strictly accurate, audit-ready table.\n" +
            "Rules:\n" +
            "1. Return ONLY a valid JSON object with key \"observations\" containing an array of objects.\n" +
            "2. Each object MUST have these exact string/int keys:\n" +
            "   - observationNumber: clean integer string like \"1\", \"2\", \"3\" (NO prefix like 483-).\n" +
            "   - auditorNames: semicolon-separated full names of FDA investigator(s)/auditor(s) from the signature block or header (e.g. \"Brandy N Lepage; Jessica S Estriplet\"). Empty string if not visible.\n" +
            "   - citationTitle: the EXACT verbatim FDA regulatory citation sentence opening the observation (e.g. \"Equipment used in the manufacture, processing, packing or holding of drug products is not of appropriate design to facilitate operations for its intended use.\"). Strip any \"OBSERVATION N\", \"Specifically\", or FDA page headers.\n" +
            "   - year: 4-digit inspection year integer (e.g. 2026).\n" +
            "   - inspectionDates: exact date range string (e.g. \"5/6/2026 - 5/15/2026\").\n" +
            "   - firmName: clean full legal firm/company name (e.g. \"Emcure Pharmaceuticals Limited\"). NEVER put header boilerplate here.\n" +
            "   - feiNumber: 7-10 digit FEI number string (empty if not present).\n" +
            "   - keyReferences: semicolon-separated specific Protocols, SOPs, Equipment IDs, Complaint Nos, Line/Block, ISO areas, or software referenced (e.g. \"RQ/MFG/048-01; Equipment ID# ES/MFG/366; Block (b)(4) Line (b)(4) Vial Filling and Stoppering Machine\").\n" +
            "   - summaryOfSpecificFindings: concise, factual bulleted summary formatted as \"A) ... B) ... C) ...\" keeping specific dates, counts, lot/complaint numbers, and (b)(4) redactions, with ZERO FDA form boilerplate.\n" +
            "   - category: concise \"Domain / Subcategory\" (e.g. \"Equipment Qualification / PQ-RQ\", \"Complaint Handling / Batch Failure Investigation\", \"Laboratory Controls / Raw Material Testing\", \"Aseptic Process Validation / Airflow Visualization (Smoke Studies)\", \"Aseptic Processing / Contamination Control / Facility Hygiene\", \"Computer System Controls / Data Integrity / Audit Trails\").\n" +
            "   - cfrCitation: concise CFR/ICH tag if explicitly stated or inferred from the citation sentence (e.g. \"21 CFR 211.63\").\n" +
            "   - status: always \"Open - Response Draft Pending\"."

    fun buildAiUserPrompt(rawText: String, sourceFileName: String): String {
        val trimmed = rawText
            .replace("\u00A0", " ")
            .replace("\u2007", " ")
            .replace("\u202F", " ")
            .trim()
            .take(36_000)
        return buildString {
            appendLine("Source PDF Filename: $sourceFileName")
            appendLine("Note: If the inspection dates, firm name, or location appear in the filename, use them only to cross-check/fill missing redacted header details.")
            appendLine()
            appendLine("Extracted FDA Form 483 Text:")
            appendLine(trimmed)
        }
    }

    fun parseFromAiJsonArray(
        array: JSONArray,
        sourceFileName: String,
        driveFileId: String
    ): List<Parsed483Observation> {
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        val shortHash = shortHash(driveFileId.ifBlank { sourceFileName })
        val fallbackCompany = cleanFileCompany(sourceFileName)
        val result = mutableListOf<Parsed483Observation>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val rawSeq = obj.optString("observationNumber")
                .ifBlank { (i + 1).toString() }
                .filter(Char::isDigit)
                .trimStart('0')
                .ifBlank { (i + 1).toString() }
            val citationTitle = obj.optString("citationTitle")
                .replace(Regex("\\s+"), " ")
                .trim()
            val summary = obj.optString("summaryOfSpecificFindings")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (citationTitle.isBlank() && summary.isBlank()) continue

            val rawYear = obj.optInt("year", currentYear)
            val year = if (rawYear in 1995..(currentYear + 1)) rawYear else currentYear
            val firm = obj.optString("firmName").trim().ifBlank { fallbackCompany }
            val auditors = obj.optString("auditorNames").trim()
            val dates = obj.optString("inspectionDates").trim()
            val fei = obj.optString("feiNumber").filter(Char::isDigit).take(12)
            val keyRefs = obj.optString("keyReferences").trim()
            val category = obj.optString("category").trim().ifBlank { "Quality Control" }
            val cfr = obj.optString("cfrCitation").trim().ifBlank { "21 CFR Part 211" }
            val status = obj.optString("status").trim().ifBlank { Parsed483Observation.DEFAULT_STATUS }
            val displayTitle = citationTitle.ifBlank { summary.take(120) }
            val roomObsId = "483-$shortHash-${rawSeq.padStart(2, '0')}"

            result.add(
                Parsed483Observation(
                    record = Fda483RecordEntity(
                        obsNumber = roomObsId,
                        year = year,
                        company = firm,
                        category = category,
                        title = displayTitle.take(240),
                        citation = cfr,
                        summary = summary.ifBlank { displayTitle },
                        preventiveControl = keyRefs.ifBlank { defaultPreventiveControl(category) },
                        syncedToCloud = true
                    ),
                    obsSeqNumber = rawSeq,
                    citationTitle = displayTitle,
                    sourceFileName = sourceFileName,
                    auditorNames = auditors,
                    inspectionDates = dates,
                    feiNumber = fei,
                    keyReferences = keyRefs,
                    location = extractLocation("", sourceFileName),
                    status = status
                )
            )
        }
        return result
    }

    private val OBSERVATION_SPLIT_REGEX = Regex(
        "(?im)(?:^|[|\\u2022\\-])\\s*OBSERVATION\\s*(?:#|NO\\.?|NUMBER)?\\s*(\\d{1,2})\\b[:.\\-\\s]*"
    )
    private val CITATION_REGEX = Regex(
        "\\b(?:21\\s*CFR\\s*(?:Part\\s*\\d+|\\d{2,3}\\.\\d+(?:\\([a-z0-9]+\\))*)|ICH\\s*Q\\d{1,2}(?:\\s*[\\d.]+)?|EU\\s*(?:GMP|Annex)\\s*\\d+|Schedule\\s*M)\\b",
        RegexOption.IGNORE_CASE
    )
    private val KEY_REF_REGEX = Regex(
        "\\b(?:SOP[/\\-][A-Z0-9/\\-]+|RQ[/\\-][A-Z0-9/\\-]+|PQ[/\\-][A-Z0-9/\\-]+|IQ[/\\-][A-Z0-9/\\-]+|OQ[/\\-][A-Z0-9/\\-]+|CQ[/\\-][A-Z0-9/\\-]+|ES[/\\-][A-Z0-9/\\-]+|FP[/\\-][A-Z0-9/\\-]+|EM[/\\-][A-Z0-9/\\-]+|PR\\s*\\d{5,8}|ISO\\s*[5-8]|Equipment\\s+ID\\s*#?\\s*[A-Z0-9/\\-]+|Complaint\\s+Nos?\\.?\\s*[0-9,\\s]+)\\b",
        RegexOption.IGNORE_CASE
    )
    private val FOUR_DIGIT_YEAR_REGEX = Regex("\\b(199\\d|20[0-2]\\d)\\b")
    private val SHORT_DATE_YEAR_REGEX = Regex("\\b\\d{1,2}[./\\-]\\d{1,2}[./\\-](\\d{2})\\b")
    private val INSPECTION_DATE_BODY_REGEX = Regex(
        "(?is)DATE\\(?S\\)?\\s*OF\\s*INSPECTION\\s*[:\\-]?\\s*([0-9]{1,2}[./\\-][0-9]{1,2}[./\\-][0-9]{2,4}(?:\\s*[\\-–—to]+\\s*[0-9]{1,2}[./\\-][0-9]{1,2}[./\\-][0-9]{2,4})?)"
    )
    private val DATE_RANGE_FILE_REGEX = Regex(
        "\\b([0-9]{1,2}[./][0-9]{1,2}(?:[./][0-9]{2,4})?\\s*[-–]\\s*[0-9]{1,2}[./][0-9]{1,2}[./][0-9]{2,4})\\b"
    )
    private val FEI_REGEX = Regex("(?is)FEI\\s*(?:NUMBER|NO\\.?)?\\s*[:\\-]?\\s*(\\d{7,10})\\b")
    private val AUDITOR_REGEX = Regex(
        "(?im)(?:EMPLOYEE\\(?S\\)?\\s*(?:NAME|SIGNATURE)[^\\n]*|NAME\\s+AND\\s+TITLE\\s+OF\\s+(?:FDA\\s+)?EMPLOYEE[^\\n]*)"
    )
    private val INVESTIGATOR_LINE_REGEX = Regex(
        "(?im)^\\s*([A-Z][a-z]+(?:\\s+[A-Z]\\.?)?\\s+[A-Z][a-z]+(?:,\\s*(?:Investigator|CSO|Microbiologist|Chemist|Consumer Safety Officer)[^\\n]*)?)\\s*$"
    )
    private val COMPANY_PATTERNS = listOf(
        Regex("(?im)FIRM\\s+NAME\\s*[:\\-]\\s*([^\\n]{3,90})"),
        Regex("(?im)ESTABLISHMENT\\s+NAME\\s*[:\\-]\\s*([^\\n]{3,90})"),
        Regex("(?im)FIRM\\s+NAME\\s*\\n+\\s*([^\\n]{3,90})")
    )
    private val INVALID_COMPANY_SUBSTRINGS = listOf(
        "during an inspection",
        "observed",
        "street address",
        "city, state",
        "city and state",
        "name and title",
        "type establishment",
        "department of health",
        "food and drug",
        "form fda",
        "fei number",
        "date(s) of inspection",
        "this document lists"
    )
    private val BOILERPLATE_PATTERNS = listOf(
        Regex("(?is)DEPARTMENT\\s+OF\\s+HEALTH\\s+AND\\s+HUMAN\\s+SERVICES.*?FOOD\\s+AND\\s+DRUG\\s+ADMINISTRATION"),
        Regex("(?is)FORM\\s+FDA\\s+483\\s*(?:\\([0-9/]+\\))?(?:\\s*PREVIOUS\\s+EDITION\\s+OBSOLETE)?"),
        Regex("(?is)DATE\\(?S\\)?\\s*OF\\s*INSPECTION\\s*[:\\-]?\\s*[0-9./\\-–—\\s]+(?:to\\s+[0-9./\\-–—\\s]+)?"),
        Regex("(?is)FEI\\s*(?:NUMBER|NO\\.?)?\\s*[:\\-]?\\s*\\d{0,10}"),
        Regex("(?is)NAME\\s+AND\\s+TITLE\\s+OF\\s+INDIVIDUAL\\s+TO\\s+WHOM\\s+REPORT\\s+ISSUED"),
        Regex("(?is)STREET\\s+ADDRESS\\s*(?:CITY,?\\s*STATE,?\\s*ZIP\\s*CODE)?"),
        Regex("(?is)This\\s+document\\s+lists\\s+observations\\s+made\\s+by\\s+the\\s+FDA\\s+representative.*?observations\\."),
        Regex("(?is)This\\s+document\\s+lists\\s+observations\\s+made\\s+by[^.\\n]{0,160}"),
        Regex("(?is)DURING\\s+AN\\s+INSPECTION\\s+OF\\s+YOUR\\s+FIRM\\s+(?:WE|I)\\s+OBSERVED\\s*[:\\-]?"),
        Regex("(?is)SEE\\s+REVERSE\\s+OF\\s+THIS\\s+PAGE"),
        Regex("(?is)EMPLOYEE\\(?S\\)?\\s+SIGNATURE.*$"),
        Regex("(?is)PAGE\\s+\\d+\\s+OF\\s+\\d+\\s+PAGES?")
    )

    fun parseObservationsDetailed(
        rawText: String,
        sourceFileName: String,
        driveFileId: String
    ): List<Parsed483Observation> {
        val normalized = rawText
            .replace("\u00A0", " ")
            .replace("\u2007", " ")
            .replace("\u202F", " ")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.length < 40) return emptyList()

        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        val inspectionDates = extractInspectionDates(normalized, sourceFileName)
        val year = extractInspectionYear(inspectionDates, sourceFileName, normalized, currentYear)
        val company = extractCompanyName(normalized, sourceFileName)
        val feiNumber = FEI_REGEX.find(normalized.take(4000))?.groupValues?.getOrNull(1).orEmpty()
        val location = extractLocation(normalized, sourceFileName)
        val auditorNames = extractAuditors(normalized)
        val shortHash = shortHash(driveFileId.ifBlank { sourceFileName })

        val matches = OBSERVATION_SPLIT_REGEX.findAll(normalized).toList()
        if (matches.isEmpty()) {
            val cleaned = cleanBlock(normalized)
            if (cleaned.length < 25) return emptyList()
            val (titleSentence, findingsBody) = splitCitationAndFindings(cleaned)
            val citation = extractCitations(cleaned)
            val category = classifyCategory(cleaned)
            val keyRefs = extractKeyReferences(cleaned)
            return listOf(
                Parsed483Observation(
                    record = Fda483RecordEntity(
                        obsNumber = "483-$shortHash-01",
                        year = year,
                        company = company,
                        category = category,
                        title = titleSentence,
                        citation = citation,
                        summary = findingsBody.take(1500),
                        preventiveControl = keyRefs.ifBlank { defaultPreventiveControl(category) },
                        syncedToCloud = true
                    ),
                    obsSeqNumber = "1",
                    citationTitle = titleSentence,
                    sourceFileName = sourceFileName,
                    auditorNames = auditorNames,
                    inspectionDates = inspectionDates,
                    feiNumber = feiNumber,
                    keyReferences = keyRefs,
                    location = location
                )
            )
        }

        return matches.mapIndexed { idx, match ->
            val obsIndex = match.groupValues.getOrNull(1)?.toIntOrNull() ?: (idx + 1)
            val bodyStart = match.range.last + 1
            val bodyEnd = matches.getOrNull(idx + 1)?.range?.first ?: normalized.length
            val rawSection = normalized.substring(bodyStart, bodyEnd).trim()
            val cleaned = cleanBlock(rawSection)
            val (titleSentence, findingsBody) = splitCitationAndFindings(cleaned)
            val citation = extractCitations(rawSection)
            val category = classifyCategory(cleaned)
            val keyRefs = extractKeyReferences(cleaned)
            Parsed483Observation(
                record = Fda483RecordEntity(
                    obsNumber = "483-$shortHash-${obsIndex.toString().padStart(2, '0')}",
                    year = year,
                    company = company,
                    category = category,
                    title = titleSentence,
                    citation = citation,
                    summary = findingsBody.take(1500),
                    preventiveControl = keyRefs.ifBlank { defaultPreventiveControl(category) },
                    syncedToCloud = true
                ),
                obsSeqNumber = obsIndex.toString(),
                citationTitle = titleSentence,
                sourceFileName = sourceFileName,
                auditorNames = auditorNames,
                inspectionDates = inspectionDates,
                feiNumber = feiNumber,
                keyReferences = keyRefs,
                location = location
            )
        }.filter { it.record.summary.length >= 15 }
    }

    private fun splitCitationAndFindings(cleaned: String): Pair<String, String> {
        val trimmed = cleaned.replace(Regex("^(?:Specifically,?\\s*)+", RegexOption.IGNORE_CASE), "").trim()
        val splitIdx = Regex("(?i)\\bSpecifically,\\s*").find(trimmed)?.range
        return if (splitIdx != null && splitIdx.first > 20) {
            val citation = trimmed.substring(0, splitIdx.first).trim(' ', '.', ':', ';') + "."
            val body = trimmed.substring(splitIdx.last + 1).trim()
            citation to body.ifBlank { trimmed }
        } else {
            val firstSentence = trimmed.substringBefore(".").trim()
            if (firstSentence.length in 25..260 && firstSentence.length < trimmed.length - 10) {
                "$firstSentence." to trimmed.substringAfter(".").trim()
            } else {
                trimmed.take(180) to trimmed
            }
        }
    }

    private fun extractKeyReferences(text: String): String =
        KEY_REF_REGEX.findAll(text)
            .map { it.value.replace(Regex("\\s+"), " ").trim() }
            .distinct()
            .take(8)
            .joinToString("; ")

    private fun extractCompanyName(text: String, fileName: String): String {
        val header = text.take(2800)
        for (regex in COMPANY_PATTERNS) {
            val candidate = regex.find(header)?.groupValues?.getOrNull(1)
                ?.replace(Regex("\\s+"), " ")
                ?.replace(Regex("^[:\\-|\\s]+"), "")
                ?.trim()
                ?.take(80)
            if (isValidCompanyCandidate(candidate)) {
                return candidate!!
            }
        }
        return cleanFileCompany(fileName)
    }

    private fun cleanFileCompany(fileName: String): String {
        val cleanedFile = fileName
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("(?i)^\\s*emailing\\s+"), "")
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("\\b[0-9]{1,2}\\.[0-9]{1,2}(?:\\.[0-9]{2,4})?\\b"), "")
            .replace(Regex("\\b483\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(?i)\\b(?:redacted|final)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val firstPart = cleanedFile.substringBefore(",").trim()
        return (if (firstPart.length >= 4) firstPart else cleanedFile)
            .take(65)
            .ifBlank { "FDA 483 Facility" }
    }

    private fun isValidCompanyCandidate(candidate: String?): Boolean {
        if (candidate.isNullOrBlank() || candidate.length < 4) return false
        val lower = candidate.lowercase()
        if (INVALID_COMPANY_SUBSTRINGS.any { it in lower }) return false
        if (candidate.count(Char::isLetter) < 3) return false
        return true
    }

    private fun extractInspectionDates(text: String, fileName: String): String {
        INSPECTION_DATE_BODY_REGEX.find(text.take(3500))?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        DATE_RANGE_FILE_REGEX.find(fileName)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return ""
    }

    private fun extractLocation(text: String, fileName: String): String {
        val fromFile = fileName
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("(?i)^\\s*emailing\\s+"), "")
        if ("," in fromFile) {
            val loc = fromFile.substringAfter(",")
                .replace(Regex("\\b[0-9]{1,2}[./][0-9]{1,2}(?:[-–][0-9]{1,2}[./][0-9]{1,2})?[./][0-9]{2,4}\\b"), "")
                .replace(Regex("(?i)[_\\-]*(?:483|redacted|final)\\b"), "")
                .replace(Regex("[_]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(' ', ',', '-', '_')
            if (loc.length >= 4) return loc.take(70)
        }
        val cityMatch = Regex("(?im)CITY,\\s*STATE,\\s*ZIP\\s*CODE\\s*[:\\-]?\\s*([^\\n]{4,70})")
            .find(text.take(3000))
            ?.groupValues?.getOrNull(1)
            ?.trim()
        return cityMatch.orEmpty()
    }

    private fun extractAuditors(text: String): String {
        val tail = if (text.length > 3500) text.takeLast(3500) else text
        val marker = AUDITOR_REGEX.find(tail) ?: return ""
        val window = tail.substring(marker.range.first, minOf(tail.length, marker.range.first + 900))
        val names = INVESTIGATOR_LINE_REGEX.findAll(window)
            .map { it.groupValues[1].trim() }
            .filter { name ->
                val lower = name.lowercase()
                "department" !in lower &&
                    "administration" !in lower &&
                    "inspection" !in lower &&
                    "signature" !in lower &&
                    "previous edition" !in lower &&
                    "employee" !in lower &&
                    "form fda" !in lower
            }
            .distinct()
            .take(4)
            .toList()
        return names.joinToString("; ")
    }

    private fun extractInspectionYear(
        inspectionDates: String,
        fileName: String,
        body: String,
        currentYear: Int
    ): Int {
        val validRange = 1995..(currentYear + 1)
        listOf(inspectionDates, fileName, body.take(2500)).forEach { sample ->
            if (sample.isBlank()) return@forEach
            FOUR_DIGIT_YEAR_REGEX.findAll(sample)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .firstOrNull { it in validRange }
                ?.let { return it }
            SHORT_DATE_YEAR_REGEX.findAll(sample)
                .mapNotNull { it.groupValues[1].toIntOrNull()?.let { yy -> 2000 + yy } }
                .firstOrNull { it in validRange }
                ?.let { return it }
        }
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
            "Computer System Controls / Data Integrity" to listOf("audit trail", "alcoa", "deleted", "electronic record", "password", "shared login", "backup", "metadata", "raw data", "chromato", "hplc"),
            "Laboratory Controls / OOS Investigation" to listOf("oos", "out-of-specification", "out of specification", "retest", "invalidat", "dissolution", "testing into compliance", "lab error"),
            "Equipment Qualification / Validation" to listOf("validation", "qualification", "ppq", "pq", "rq", "cpv", "cleaning validation", "hold time", "computerized", "gamp", "spreadsheet"),
            "Complaint Handling / CAPA Investigation" to listOf("complaint", "deviation", "capa", "investigation", "root cause", "discrepancy", "unexplained", "effectiveness"),
            "Equipment Maintenance / Calibration" to listOf("calibration", "equipment", "balance", "preventive maintenance", "utensil", "cleaning log", "use log", "sanitiz"),
            "Aseptic Processing / Contamination Control" to listOf("steril", "aseptic", "environmental monitoring", "viabl", "grade a", "iso 5", "media fill", "airflow", "smoke", "endotoxin"),
            "Documentation / Batch Records" to listOf("bmr", "batch record", "signature", "backdat", "incomplete record", "sop", "written procedure", "control record")
        )
        return scores.maxByOrNull { (_, keywords) -> keywords.count { it in lower } }
            ?.takeIf { (_, keywords) -> keywords.any { it in lower } }
            ?.key
            ?: "Quality Control"
    }

    private fun defaultPreventiveControl(category: String): String = when {
        "Data Integrity" in category -> "Enable immutable audit trails, enforce unique user credentials, and require QA audit-trail review prior to batch release."
        "OOS" in category -> "Follow Phase I/II OOS investigation SOP; preserve original test solutions and prohibit retesting to override failing results."
        "Qualification" in category || "Validation" in category -> "Execute formal qualification/validation protocols with predefined acceptance criteria and QA approval."
        "Complaint" in category || "CAPA" in category -> "Perform documented root-cause analysis, assess impact on related batches, and verify CAPA effectiveness."
        "Equipment" in category -> "Maintain current calibration schedules, automated overdue lockouts, and contemporaneous equipment use/cleaning logs."
        "Aseptic" in category -> "Assess aseptic/EM excursions for product sterility impact and identify recovered Grade A/B organisms."
        else -> "Investigate root cause, assess batch impact, and implement QA-approved CAPA."
    }

    private fun cleanBlock(text: String): String {
        var result = text
        BOILERPLATE_PATTERNS.forEach { regex ->
            result = result.replace(regex, " ")
        }
        return result
            .replace(Regex("[|\\u2022]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', ',', ';', ':', '-', '|')
    }

    private fun shortHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(3).joinToString("") { "%02X".format(it) }
    }
}
