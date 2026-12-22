package com.example.apqr.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.apqr.data.ApqrRepository
import com.example.apqr.data.ExcelXlsxTool
import com.example.apqr.data.LicenseManager
import com.example.apqr.data.PdfApqrReportGenerator
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.AuditEntry
import com.example.apqr.domain.BatchMeasurement
import com.example.apqr.domain.CensoredRule
import com.example.apqr.domain.ImportRecord
import com.example.apqr.domain.LicenseState
import com.example.apqr.domain.ParameterCategory
import com.example.apqr.domain.ParameterSpec
import com.example.apqr.domain.ProcessStage
import com.example.apqr.domain.QmsEvent
import com.example.apqr.domain.QmsEventType
import com.example.apqr.domain.QmsSeverity
import com.example.apqr.domain.ReportTemplateConfig
import com.example.apqr.domain.SpcEngine
import com.example.apqr.domain.SpcSummary
import com.example.apqr.domain.SpecType
import com.example.apqr.domain.StabilityPoint
import com.example.apqr.domain.StageType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ApqrViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val repository = ApqrRepository(app)
    private val licenseManager = LicenseManager(app)

    private val _dataset = MutableStateFlow(ApqrDataset())
    val dataset: StateFlow<ApqrDataset> = _dataset.asStateFlow()
    private val _licenseState = MutableStateFlow(licenseManager.load())
    val licenseState: StateFlow<LicenseState> = _licenseState.asStateFlow()
    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()
    private val _selectedStageId = MutableStateFlow<String?>(null)
    val selectedStageId: StateFlow<String?> = _selectedStageId.asStateFlow()
    private val _selectedParamId = MutableStateFlow<String?>(null)
    val selectedParamId: StateFlow<String?> = _selectedParamId.asStateFlow()

    val spcSummaries: StateFlow<List<SpcSummary>> = _dataset
        .map { ds ->
            val byParam = ds.measurements.groupBy { it.parameterId }
            ds.parameters.map { p -> SpcEngine.evaluate(p, byParam[p.id].orEmpty()) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            val loaded = repository.loadWorkspace()
            _dataset.value = loaded
            _selectedStageId.value = loaded.stages.lastOrNull()?.id
            _selectedParamId.value = loaded.parameters.firstOrNull { it.stageId == _selectedStageId.value }?.id
                ?: loaded.parameters.firstOrNull()?.id
            _isLoading.value = false
        }
    }

    fun clearStatus() { _statusBanner.value = null }

    fun selectStage(stageId: String) {
        _selectedStageId.value = stageId
        _dataset.value.parameters.firstOrNull { it.stageId == stageId }?.let { _selectedParamId.value = it.id }
    }

    fun selectParameter(paramId: String) {
        _selectedParamId.value = paramId
        _dataset.value.parameters.firstOrNull { it.id == paramId }?.let { _selectedStageId.value = it.stageId }
    }

    private fun requireWritable(): Boolean {
        if (_licenseState.value.isReadOnly) {
            _statusBanner.value = "Read-Only Mode: License expired or inactive. Activate a key to edit or export."
            return false
        }
        return true
    }

    private fun updateAndPersist(action: String, entity: String, details: String, reason: String, shaRef: String = "", transform: (ApqrDataset) -> ApqrDataset) {
        viewModelScope.launch {
            val cur = _dataset.value
            val updated = transform(cur)
            val entry = AuditEntry(timestampUtc = ApqrRepository.utcNowLabel(), actor = cur.templateConfig.preparedBy.ifBlank { "QA User" }, action = action, entity = entity, details = details, reason = reason, sha256Ref = shaRef)
            val finalDs = updated.copy(auditLogs = listOf(entry) + updated.auditLogs)
            _dataset.value = finalDs
            repository.saveWorkspace(finalDs)
        }
    }

    fun addStage(type: StageType, name: String, code: String, dept: String) {
        if (!requireWritable() || name.isBlank() || code.isBlank()) return
        val nextSeq = (_dataset.value.stages.maxOfOrNull { it.sequence } ?: 0) + 1
        val st = ProcessStage(type = type, sequence = nextSeq, name = name.trim(), code = code.trim().uppercase(), departmentOrSupplier = dept.ifBlank { "Production" })
        updateAndPersist("ADD_STAGE", st.code, "Added ${type.label}: ${st.name}", "Synthesis pathway update") { it.copy(isSampleData = false, stages = it.stages + st) }
        _statusBanner.value = "Added stage ${st.name}."
    }

    fun addParameter(stageId: String, category: ParameterCategory, name: String, unit: String, specType: SpecType, lsl: Double?, target: Double?, usl: Double?, loq: Double?, censoredRule: CensoredRule) {
        if (!requireWritable() || name.isBlank()) return
        val p = ParameterSpec(stageId = stageId, category = category, name = name.trim(), unit = unit.trim(), specType = specType, lsl = lsl, target = target, usl = usl, loq = loq, censoredRule = censoredRule)
        updateAndPersist("ADD_PARAMETER", p.name, "Added ${category.label}", "Product spec setup") { it.copy(isSampleData = false, parameters = it.parameters + p) }
        _selectedParamId.value = p.id
        _statusBanner.value = "Added parameter ${p.name}."
    }

    fun addMeasurement(stageId: String, parameterId: String, batchNo: String, batchDate: String, rawValue: String, equipment: String, reason: String) {
        if (!requireWritable() || batchNo.isBlank() || rawValue.isBlank()) return
        val m = BatchMeasurement(stageId = stageId, parameterId = parameterId, batchNo = batchNo.trim(), batchDate = batchDate.trim().ifEmpty { "2026-12-20" }, rawValue = rawValue.trim(), equipmentOrSupplier = equipment.ifBlank { "Train A" }, sourceRef = "In-App Entry")
        updateAndPersist("MANUAL_ENTRY", m.batchNo, "Added result '${m.rawValue}'", reason.ifBlank { "Routine batch entry" }) { it.copy(isSampleData = false, measurements = it.measurements + m) }
        _statusBanner.value = "Saved batch ${m.batchNo}."
    }

    fun updateMeasurementValue(measurementId: String, newValue: String, reason: String) {
        if (!requireWritable()) return
        val old = _dataset.value.measurements.firstOrNull { it.id == measurementId } ?: return
        if (reason.isBlank()) { _statusBanner.value = "Audit reason is required."; return }
        updateAndPersist("EDIT_RESULT", old.batchNo, "Changed '${old.rawValue}' → '${newValue.trim()}'", reason.trim()) { ds ->
            ds.copy(isSampleData = false, measurements = ds.measurements.map { if (it.id == measurementId) it.copy(rawValue = newValue.trim()) else it })
        }
        _statusBanner.value = "Updated ${old.batchNo}."
    }

    fun addQmsEvent(type: QmsEventType, eventNo: String, stageName: String, batch: String, severity: QmsSeverity, rootCause: String, summary: String, status: String, openedDate: String) {
        if (!requireWritable()) return
        val ev = QmsEvent(eventNumber = eventNo.trim().ifEmpty { "${type.prefix}-2026-${(_dataset.value.qmsEvents.size + 1).toString().padStart(3, '0')}" }, type = type, stageName = stageName, relatedBatch = batch.ifBlank { "N/A" }, severity = severity, rootCauseCategory = rootCause.ifBlank { "Other" }, summary = summary.trim(), status = status, openedDate = openedDate.ifBlank { "2026-12-20" })
        updateAndPersist("ADD_QMS", ev.eventNumber, "${type.label}: ${ev.summary.take(60)}", "QMS logging") { it.copy(isSampleData = false, qmsEvents = listOf(ev) + it.qmsEvents) }
        _statusBanner.value = "Logged ${ev.eventNumber}."
    }

    fun updateQmsStatus(eventId: String, newStatus: String) {
        if (!requireWritable()) return
        val existing = _dataset.value.qmsEvents.firstOrNull { it.id == eventId } ?: return
        updateAndPersist("QMS_STATUS", existing.eventNumber, "${existing.status} → $newStatus", "QA tracking update") { ds ->
            ds.copy(qmsEvents = ds.qmsEvents.map { if (it.id == eventId) it.copy(status = newStatus) else it })
        }
    }

    fun addStabilityPoint(batchNo: String, condition: String, parameterName: String, unit: String, months: Int, value: Double, lsl: Double?, usl: Double?) {
        if (!requireWritable()) return
        val pt = StabilityPoint(batchNo = batchNo.trim(), condition = condition, packType = "Triple-laminated Foil / HDPE", parameterName = parameterName, unit = unit, timepointMonths = months, value = value, lsl = lsl, usl = usl)
        updateAndPersist("ADD_STABILITY", batchNo, "$condition | $parameterName @ ${months}M = $value", "Ongoing stability pull") { it.copy(isSampleData = false, stabilityPoints = it.stabilityPoints + pt) }
        _statusBanner.value = "Added stability pull ($batchNo @ ${months}M)."
    }

    fun exportExcel(blankTemplate: Boolean) {
        if (!blankTemplate && !requireWritable()) return
        viewModelScope.launch {
            runCatching {
                val file = withContext(Dispatchers.IO) { ExcelXlsxTool.exportWorkbook(app, _dataset.value, blankTemplate) }
                val hash = withContext(Dispatchers.IO) { ExcelXlsxTool.sha256Hex(file.readBytes()) }.take(12)
                updateAndPersist(if (blankTemplate) "EXPORT_TEMPLATE" else "EXPORT_EXCEL", file.name, "Generated .xlsx workbook", "Data collection / archive", hash) { it }
                shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Share Excel Workbook")
                _statusBanner.value = "Generated ${file.name}"
            }.onFailure { _statusBanner.value = "Excel export failed: ${it.localizedMessage}" }
        }
    }

    fun importExcelOrCsv(uri: Uri) {
        if (!requireWritable()) return
        viewModelScope.launch {
            runCatching {
                val name = resolveDisplayName(uri)
                val res = withContext(Dispatchers.IO) { ExcelXlsxTool.importFile(app, uri, name, _dataset.value) }
                if (res.parsedRows.isEmpty()) { _statusBanner.value = "No matching rows in ${res.fileName}."; return@launch }
                val rec = ImportRecord(fileName = res.fileName, importedAtUtc = ApqrRepository.utcNowLabel(), rowCount = res.parsedRows.size, sha256Hash = res.sha256.take(16), status = "Verified")
                updateAndPersist("EXCEL_IMPORT", res.fileName, "Imported ${res.parsedRows.size} rows (${res.skippedRows} skipped).", "Bulk Excel import", res.sha256.take(12)) { ds ->
                    ds.copy(isSampleData = false, measurements = ds.measurements + res.parsedRows, imports = listOf(rec) + ds.imports)
                }
                _statusBanner.value = "Imported ${res.parsedRows.size} rows from ${res.fileName}."
            }.onFailure { _statusBanner.value = "Import error: ${it.localizedMessage}" }
        }
    }

    fun updateTemplateConfig(config: ReportTemplateConfig) {
        if (!requireWritable()) return
        updateAndPersist("TEMPLATE_UPDATE", config.documentNo, "Updated report template (${config.revisionNo}).", "Template update") { it.copy(templateConfig = config) }
        _statusBanner.value = "Report template saved."
    }

    fun exportPdfReport() {
        if (!requireWritable()) return
        viewModelScope.launch {
            runCatching {
                val file = withContext(Dispatchers.IO) { PdfApqrReportGenerator.generate(app, _dataset.value, spcSummaries.value) }
                val hash = withContext(Dispatchers.IO) { ExcelXlsxTool.sha256Hex(file.readBytes()) }.take(12)
                updateAndPersist("EXPORT_PDF", file.name, "Generated 3-page APQR PDF report.", "APQR report generation", hash) { it }
                shareFile(file, "application/pdf", "Share APQR PDF Report")
                _statusBanner.value = "Generated ${file.name}"
            }.onFailure { _statusBanner.value = "PDF export failed: ${it.localizedMessage}" }
        }
    }

    fun resetToSampleData() {
        viewModelScope.launch {
            val s = repository.resetToSample()
            _dataset.value = s
            _selectedStageId.value = s.stages.lastOrNull()?.id
            _selectedParamId.value = s.parameters.firstOrNull { it.stageId == _selectedStageId.value }?.id
            _statusBanner.value = "Restored sample dataset."
        }
    }

    fun activatePaidKey(rawKey: String, orgName: String) {
        licenseManager.activatePaidDemoKey(rawKey, orgName).onSuccess { st ->
            _licenseState.value = st
            updateAndPersist("LICENSE_ACTIVATE", st.plan.label, "Activated ${st.plan.label} (${st.machineId}).", "License activation") { it }
            _statusBanner.value = "Activated ${st.plan.label}."
        }.onFailure { _statusBanner.value = it.localizedMessage ?: "Invalid key format." }
    }

    fun toggleSimulatedExpired(expired: Boolean) {
        _licenseState.value = licenseManager.setSimulatedExpired(expired)
        _statusBanner.value = if (expired) "Simulating expired Read-Only mode." else "Restored active license preview."
    }

    fun exportOfflineRequest(): String = licenseManager.generateOfflineRequestPayload(_licenseState.value.licensedOrg)

    private fun shareFile(file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun resolveDisplayName(uri: Uri): String {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) return c.getString(i) ?: "import.xlsx"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "import.xlsx"
    }
}
