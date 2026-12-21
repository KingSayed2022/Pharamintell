package com.example.apqr.domain

import java.util.UUID

enum class StageType(val label: String, val shortCode: String, val orderHint: Int) {
    KSM("Key Starting Material", "KSM", 1),
    KI("Key Intermediate", "KI", 2),
    IPC("In-Process Control", "IPC", 3),
    INTERMEDIATE("Intermediate Stage", "INT", 4),
    API("API Final Stage", "API", 5)
}

enum class ParameterCategory(val label: String) {
    ANALYTICAL_CQA("Analytical CQA"),
    MANUFACTURING_CPP("Manufacturing CPP"),
    YIELD("Stage Yield")
}

enum class SpecType(val label: String) {
    TWO_SIDED("Two-Sided (LSL–USL)"),
    UPPER_ONLY_NMT("Upper Limit (NMT)"),
    LOWER_ONLY_NLT("Lower Limit (NLT)"),
    INFORMATIONAL("Informational / Trend Only")
}

enum class CensoredRule(val label: String) {
    USE_LOQ("Substitute LOQ"),
    USE_HALF_LOQ("Substitute LOQ / 2"),
    EXCLUDE("Exclude from Normal Stats")
}

enum class QmsEventType(val label: String, val prefix: String) {
    CHANGE_CONTROL("Change Control", "CC"),
    OOS("OOS", "OOS"),
    OOT("OOT", "OOT"),
    DEVIATION("Deviation", "DEV"),
    CAPA("CAPA", "CAPA")
}

enum class QmsSeverity(val label: String) {
    CRITICAL("Critical"),
    MAJOR("Major"),
    MINOR("Minor")
}

enum class CapabilityVerdict(val label: String, val shortLabel: String) {
    HIGHLY_CAPABLE("Highly Capable (≥1.67)", "Highly Capable"),
    CAPABLE("Capable / In Control", "In Control"),
    MARGINAL("Marginal — Monitor", "Monitor"),
    NOT_CAPABLE("Not Capable — Action Req.", "Action Req."),
    INFORMATIONAL("Informational Trend", "Trend Only"),
    INSUFFICIENT_DATA("Need ≥ 4 Numeric Pts", "Low Data")
}

enum class LicensePlan(val label: String, val durationDays: Int?) {
    UNLICENSED("Not Activated", null),
    TRIAL_15_DAYS("15-Day Trial", 15),
    SUBSCRIPTION_2_YEARS("2-Year License", 730),
    PERPETUAL_FOREVER("Perpetual (Forever)", null)
}

data class ProcessStage(
    val id: String = UUID.randomUUID().toString(),
    val type: StageType,
    val sequence: Int,
    val name: String,
    val code: String,
    val departmentOrSupplier: String = "Production Plant A"
)

data class ParameterSpec(
    val id: String = UUID.randomUUID().toString(),
    val stageId: String,
    val category: ParameterCategory,
    val name: String,
    val unit: String,
    val specType: SpecType,
    val lsl: Double? = null,
    val target: Double? = null,
    val usl: Double? = null,
    val loq: Double? = null,
    val censoredRule: CensoredRule = CensoredRule.USE_HALF_LOQ,
    val capableThreshold: Double = 1.33
)

data class BatchMeasurement(
    val id: String = UUID.randomUUID().toString(),
    val stageId: String,
    val parameterId: String,
    val batchNo: String,
    val batchDate: String,
    val rawValue: String,
    val equipmentOrSupplier: String = "Train A",
    val sourceRef: String = "Manual Entry",
    val disposition: String = "Released"
)

data class QmsEvent(
    val id: String = UUID.randomUUID().toString(),
    val eventNumber: String,
    val type: QmsEventType,
    val stageName: String,
    val relatedBatch: String,
    val severity: QmsSeverity,
    val rootCauseCategory: String,
    val summary: String,
    val status: String,
    val openedDate: String,
    val closedDate: String = "",
    val impactAssessment: String = "No impact on released product quality"
)

data class StabilityPoint(
    val id: String = UUID.randomUUID().toString(),
    val batchNo: String,
    val condition: String,
    val packType: String,
    val parameterName: String,
    val unit: String,
    val timepointMonths: Int,
    val value: Double,
    val lsl: Double? = null,
    val usl: Double? = null
)

data class AuditEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampUtc: String,
    val actor: String,
    val action: String,
    val entity: String,
    val details: String,
    val reason: String,
    val sha256Ref: String = ""
)

data class ImportRecord(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val importedAtUtc: String,
    val rowCount: Int,
    val sha256Hash: String,
    val status: String
)

data class ReportTemplateConfig(
    val companyName: String = "Apex Synthetics Pharma Pvt. Ltd.",
    val siteLocation: String = "Unit-II API Manufacturing Block, Hyderabad",
    val documentNo: String = "QA/APQR/2026/001",
    val revisionNo: String = "Rev 04",
    val sopReference: String = "SOP-QA-018 (Annual Product Quality Review)",
    val effectiveDate: String = "2026-01-15",
    val preparedBy: String = "QA Specialist",
    val reviewedBy: String = "QC & Production Heads",
    val approvedBy: String = "Head of Quality Assurance / QP",
    val includeKsmToApiTables: Boolean = true,
    val includeCapabilityCharts: Boolean = true,
    val includeQmsSection: Boolean = true,
    val includeStabilitySection: Boolean = true,
    val executiveConclusion: String = "Based on the annual review of KSM, KI, in-process controls, multi-stage intermediates, final API release attributes, manufacturing CPPs, QMS events, and ongoing stability data, the validated manufacturing process remains in a state of control with targeted monitoring recommended for drying temperature variance."
)

data class LicenseState(
    val machineId: String = "",
    val plan: LicensePlan = LicensePlan.UNLICENSED,
    val licensedOrg: String = "",
    val activatedAtMillis: Long = 0L,
    val expiresAtMillis: Long? = null,
    val lastSeenMillis: Long = 0L,
    val trialConsumedOnDevice: Boolean = false,
    val licenseKeyOrToken: String = "",
    val clockTamperDetected: Boolean = false,
    val simulatedExpired: Boolean = false
) {
    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (simulatedExpired) return true
        if (clockTamperDetected) return true
        val exp = expiresAtMillis ?: return false
        return nowMillis >= exp
    }

    fun daysRemaining(nowMillis: Long = System.currentTimeMillis()): Int? {
        if (simulatedExpired) return 0
        val exp = expiresAtMillis ?: return null
        val diff = exp - nowMillis
        if (diff <= 0L) return 0
        return ((diff + 86_399_999L) / 86_400_000L).toInt()
    }

    val isReadOnly: Boolean
        get() = plan == LicensePlan.UNLICENSED || isExpired()
}

data class ApqrDataset(
    val productName: String = "Atorvastatin Calcium API",
    val productCode: String = "API-ATV-001",
    val gradeOrMarket: String = "USP / Ph.Eur. (Regulated Markets)",
    val reviewYear: String = "2026",
    val periodStart: String = "2026-01-01",
    val periodEnd: String = "2026-12-31",
    val isSampleData: Boolean = true,
    val stages: List<ProcessStage> = emptyList(),
    val parameters: List<ParameterSpec> = emptyList(),
    val measurements: List<BatchMeasurement> = emptyList(),
    val qmsEvents: List<QmsEvent> = emptyList(),
    val stabilityPoints: List<StabilityPoint> = emptyList(),
    val templateConfig: ReportTemplateConfig = ReportTemplateConfig(),
    val imports: List<ImportRecord> = emptyList(),
    val auditLogs: List<AuditEntry> = emptyList()
)
