package com.example.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DocumentExporter
import com.example.data.local.PdfGroundingContext
import com.example.data.local.PdfStorageManager
import com.example.data.model.ComplianceHistoryEntity
import com.example.data.model.DocumentDraftType
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.PdfDocumentEntity
import com.example.data.model.ComplianceQaMessage
import com.example.data.model.SituationAnalysisResult
import com.example.data.repository.AiComplianceService
import com.example.data.repository.ComplianceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface UiState<out T> {
    data object Idle : UiState<Nothing>
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

class GmPilotViewModel(
    private val repository: ComplianceRepository,
    private val pdfStorage: PdfStorageManager,
    private val exporter: DocumentExporter,
    private val aiService: AiComplianceService
) : ViewModel() {

    val pdfDocuments: StateFlow<List<PdfDocumentEntity>> = repository.pdfDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val fda483Records: StateFlow<List<Fda483RecordEntity>> = repository.fda483Records
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val complianceHistory: StateFlow<List<ComplianceHistoryEntity>> = repository.complianceHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _qaMessages = MutableStateFlow(
        listOf(
            ComplianceQaMessage(
                id = "welcome",
                isFromUser = false,
                questionOrText = "Data integrity is the assurance that data is accurate, complete, consistent, and reliable throughout its lifecycle.",
                reference = "FDA, Data Integrity (Q&A), 2018, Q3, p.12",
                example = "Keep immutable electronic audit trails for all changes in analytical or batch records.",
                source = "FDA Guidance Page 12"
            )
        )
    )
    val qaMessages: StateFlow<List<ComplianceQaMessage>> = _qaMessages.asStateFlow()

    private val _isQaLoading = MutableStateFlow(false)
    val isQaLoading: StateFlow<Boolean> = _isQaLoading.asStateFlow()

    private val _qaError = MutableStateFlow<String?>(null)
    val qaError: StateFlow<String?> = _qaError.asStateFlow()

    private val _situationState = MutableStateFlow<UiState<SituationAnalysisResult>>(UiState.Idle)
    val situationState: StateFlow<UiState<SituationAnalysisResult>> = _situationState.asStateFlow()

    private val _draftState = MutableStateFlow<UiState<DraftedDocumentResult>>(UiState.Idle)
    val draftState: StateFlow<UiState<DraftedDocumentResult>> = _draftState.asStateFlow()

    private val _lastSyncedLabel = MutableStateFlow("Local Offline Cache")
    val lastSyncedLabel: StateFlow<String> = _lastSyncedLabel.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isImportingPdfs = MutableStateFlow(false)
    val isImportingPdfs: StateFlow<Boolean> = _isImportingPdfs.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _pendingDocumentTopic = MutableStateFlow("")
    val pendingDocumentTopic: StateFlow<String> = _pendingDocumentTopic.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureSeeded483Data()
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun prepareDocumentTopic(topic: String) {
        _pendingDocumentTopic.value = topic
        _draftState.value = UiState.Idle
    }

    fun askQuestion(question: String) {
        val clean = question.trim()
        if (clean.isEmpty() || _isQaLoading.value) return

        val userMsg = ComplianceQaMessage(
            id = UUID.randomUUID().toString(),
            isFromUser = true,
            questionOrText = clean
        )
        val historySnapshot = _qaMessages.value
        _qaMessages.value = historySnapshot + userMsg
        _qaError.value = null
        _isQaLoading.value = true

        viewModelScope.launch {
            try {
                val pdfGrounding = loadSmartPdfGrounding(clean)
                val all483s = repository.getAll483Once()
                val matching483s = rank483Matches(clean, all483s)

                val structured = aiService.answerComplianceQuestion(
                    question = clean,
                    history = historySnapshot,
                    pdfGrounding = pdfGrounding,
                    relevant483s = matching483s
                )

                val aiMsg = ComplianceQaMessage(
                    id = UUID.randomUUID().toString(),
                    isFromUser = false,
                    questionOrText = structured.answer,
                    reference = structured.reference,
                    example = structured.example,
                    source = structured.source
                )
                _qaMessages.value = _qaMessages.value + aiMsg

                repository.saveHistoryEntry(
                    entryType = "QA",
                    questionOrTopic = clean,
                    answerBody = structured.answer,
                    referenceText = structured.reference,
                    exampleText = structured.example,
                    sourceText = structured.source
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Ask question timed out", e)
                _qaError.value = "Request timed out. Check connection or simplify PDF selection."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Ask question failed", e)
                _qaError.value = e.localizedMessage ?: "Failed to answer compliance question."
            } finally {
                _isQaLoading.value = false
            }
        }
    }

    fun analyzeSituation(situation: String) {
        val clean = situation.trim()
        if (clean.isEmpty()) return

        viewModelScope.launch {
            _situationState.value = UiState.Loading
            try {
                val all483s = repository.getAll483Once()
                val matched483s = rank483Matches(clean, all483s)
                val pdfGrounding = loadSmartPdfGrounding(clean)

                val analysis = aiService.analyzeObservedSituation(
                    situation = clean,
                    relevant483s = matched483s,
                    pdfGrounding = pdfGrounding
                )
                _situationState.value = UiState.Success(analysis)

                repository.saveHistoryEntry(
                    entryType = "SITUATION",
                    questionOrTopic = clean,
                    answerBody = analysis.rootCauseAndImpact,
                    referenceText = analysis.primaryReference,
                    exampleText = analysis.immediateCapaSteps.firstOrNull().orEmpty(),
                    sourceText = analysis.similarCases.joinToString(", ") { it.citationLabel }
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Situation analysis timed out", e)
                _situationState.value = UiState.Error("Analysis timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Situation analysis failed", e)
                _situationState.value = UiState.Error(e.localizedMessage ?: "Failed to analyze situation.")
            }
        }
    }

    fun generateDocument(docType: DocumentDraftType, topicOrContext: String) {
        val clean = topicOrContext.trim()
        if (clean.isEmpty()) {
            _statusMessage.value = "Enter a topic or compliance answer to generate a document."
            return
        }

        viewModelScope.launch {
            _draftState.value = UiState.Loading
            try {
                val draft = aiService.draftComplianceDocument(docType, clean)
                _draftState.value = UiState.Success(draft)
                repository.saveHistoryEntry(
                    entryType = "DOCUMENT",
                    questionOrTopic = draft.title,
                    answerBody = draft.rawText,
                    referenceText = draft.docNumber,
                    exampleText = docType.label,
                    sourceText = "GMPilot Document Studio"
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Document drafting timed out", e)
                _draftState.value = UiState.Error("Document generation timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Document drafting failed", e)
                _draftState.value = UiState.Error(e.localizedMessage ?: "Failed to generate document.")
            }
        }
    }

    fun exportDraftAsPdfAndShare(draft: DraftedDocumentResult) {
        viewModelScope.launch {
            val result = exporter.renderDraftToPdfFile(draft)
            result.fold(
                onSuccess = { (_, uri) ->
                    exporter.shareFileUri(uri, "application/pdf", "Export ${draft.title} as PDF")
                },
                onFailure = {
                    _statusMessage.value = it.localizedMessage ?: "Failed to render PDF."
                }
            )
        }
    }

    fun getDraftPdfBytes(draft: DraftedDocumentResult): ByteArray = exporter.renderDraftToPdfBytes(draft)

    fun export483RecordsToCsv(records: List<Fda483RecordEntity>) {
        viewModelScope.launch {
            val result = exporter.exportRecordsToCsvFile(records)
            result.fold(
                onSuccess = { uri ->
                    exporter.shareFileUri(uri, "text/csv", "Export FDA 483 Records (Excel / Sheets)")
                },
                onFailure = {
                    _statusMessage.value = it.localizedMessage ?: "Failed to export CSV."
                }
            )
        }
    }

    fun openGoogleSheetsApp() {
        runCatching { exporter.openGoogleSheetsWebOrApp() }
            .onFailure { _statusMessage.value = "Install Google Sheets or a browser to open Sheets." }
    }

    fun importPdfs(uris: List<Uri>) {
        if (uris.isEmpty() || _isImportingPdfs.value) return
        viewModelScope.launch {
            _isImportingPdfs.value = true
            try {
                var imported = 0
                var lastError: String? = null
                uris.forEach { uri ->
                    val res = pdfStorage.importPdfFromUri(uri)
                    res.fold(
                        onSuccess = { entity ->
                            repository.savePdfDocument(entity)
                            imported++
                        },
                        onFailure = {
                            lastError = it.localizedMessage ?: "Could not import PDF."
                        }
                    )
                }
                _statusMessage.value = when {
                    imported > 0 -> "Added & indexed $imported PDF${if (imported > 1) "s" else ""} offline."
                    else -> lastError ?: "No PDF imported."
                }
            } finally {
                _isImportingPdfs.value = false
            }
        }
    }

    fun togglePdfForAi(doc: PdfDocumentEntity) {
        viewModelScope.launch {
            repository.setPdfSelectedForAi(doc.id, !doc.selectedForAi)
        }
    }

    fun setAllPdfsSelectedForAi(selected: Boolean) {
        viewModelScope.launch {
            pdfDocuments.value.forEach { doc ->
                if (doc.selectedForAi != selected) {
                    repository.setPdfSelectedForAi(doc.id, selected)
                }
            }
        }
    }

    fun openPdfExternally(doc: PdfDocumentEntity) {
        val result = pdfStorage.openPdfExternally(doc)
        if (result.isFailure) {
            _statusMessage.value = result.exceptionOrNull()?.localizedMessage ?: "No PDF viewer app found."
        }
    }

    fun deletePdf(doc: PdfDocumentEntity) {
        viewModelScope.launch {
            pdfStorage.deleteLocalFile(doc.localPath)
            repository.deletePdfDocument(doc.id)
            _statusMessage.value = "Removed ${doc.fileName}."
        }
    }

    fun addManual483Record(
        obsNumber: String,
        year: Int,
        company: String,
        category: String,
        title: String,
        citation: String,
        summary: String
    ) {
        viewModelScope.launch {
            val cleanObs = obsNumber.trim().ifEmpty { "483-${System.currentTimeMillis() % 1000}" }
            repository.addLocal483Record(
                Fda483RecordEntity(
                    obsNumber = cleanObs,
                    year = year.coerceIn(1990, 2100),
                    company = company.trim().ifEmpty { "Internal Audit" },
                    category = category.trim().ifEmpty { "Documentation" },
                    title = title.trim().ifEmpty { "Observation" },
                    citation = citation.trim().ifEmpty { "21 CFR 211" },
                    summary = summary.trim().ifEmpty { title },
                    preventiveControl = "Investigate root cause and document CAPA.",
                    syncedToCloud = false
                )
            )
            _statusMessage.value = "Saved $cleanObs locally."
        }
    }

    fun delete483Record(record: Fda483RecordEntity) {
        viewModelScope.launch {
            repository.deleteLocal483Record(record.obsNumber)
            _statusMessage.value = "Deleted ${record.obsNumber}."
        }
    }

    fun syncWithCloud() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            val result = repository.sync483RecordsWithCloud()
            _isSyncing.value = false
            result.fold(
                onSuccess = { count ->
                    val stamp = SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.getDefault()).format(Date())
                    _lastSyncedLabel.value = "Synced: $stamp"
                    _statusMessage.value = "Synced $count FDA 483 records with your Google account."
                },
                onFailure = { error ->
                    _statusMessage.value = error.localizedMessage ?: "Cloud sync unavailable."
                }
            )
        }
    }

    private suspend fun loadSmartPdfGrounding(query: String): PdfGroundingContext {
        val selected = repository.getSelectedPdfsForAi()
        return pdfStorage.buildSmartGroundingContext(selectedDocs = selected, query = query)
    }

    private fun rank483Matches(query: String, records: List<Fda483RecordEntity>): List<Fda483RecordEntity> {
        val tokens = query.lowercase().split(Regex("\\W+")).filter { it.length >= 3 }
        if (tokens.isEmpty()) return records.take(4)
        return records.sortedByDescending { rec ->
            val haystack = "${rec.title} ${rec.category} ${rec.citation} ${rec.summary}".lowercase()
            tokens.count { it in haystack }
        }.take(5)
    }

    private companion object {
        const val TAG = "GmPilotVM"
    }
}
