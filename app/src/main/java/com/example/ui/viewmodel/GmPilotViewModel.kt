package com.example.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.AppErrorLogger
import com.example.core.ErrorLogEntry
import com.example.data.local.DocumentExporter
import com.example.data.local.DriveSyncPreferences
import com.example.data.local.DriveSyncState
import com.example.data.local.OpenRouterPreferences
import com.example.data.local.PdfGroundingContext
import com.example.data.local.PdfStorageManager
import com.example.data.local.WarningLettersSyncState
import com.example.data.model.AiProviderMode
import com.example.data.model.ComplianceHistoryEntity
import com.example.data.model.ComplianceQaMessage
import com.example.data.model.DocumentDraftType
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.PdfDocumentEntity
import com.example.data.model.SituationAnalysisResult
import com.example.data.repository.AiComplianceService
import com.example.data.repository.ComplianceRepository
import com.example.data.repository.DriveAutoSyncCoordinator
import com.example.data.repository.FdaWarningLettersService
import com.example.data.repository.GoogleApiHttpException
import com.example.data.repository.OfflineComplianceEngine
import com.example.data.repository.OpenRouterService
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
    private val aiService: AiComplianceService,
    private val openRouterPrefs: OpenRouterPreferences,
    private val drivePrefs: DriveSyncPreferences,
    private val driveCoordinator: DriveAutoSyncCoordinator,
    private val warningLettersService: FdaWarningLettersService,
    private val onScheduleDriveWorker: (Boolean) -> Unit = {},
    private val onScheduleWarningWorker: (Boolean) -> Unit = {},
    private val onClearDriveToken: suspend (String) -> Unit = {},
    private val openRouterService: OpenRouterService = OpenRouterService()
) : ViewModel() {

    val pdfDocuments: StateFlow<List<PdfDocumentEntity>> = repository.pdfDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val fda483Records: StateFlow<List<Fda483RecordEntity>> = repository.fda483Records
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val complianceHistory: StateFlow<List<ComplianceHistoryEntity>> = repository.complianceHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val errorLogs: StateFlow<List<ErrorLogEntry>> = AppErrorLogger.entries

    private val _qaMessages = MutableStateFlow(
        listOf(
            ComplianceQaMessage(
                id = "welcome",
                isFromUser = false,
                questionOrText = "Data integrity is the assurance that data is accurate, complete, consistent, and reliable throughout its lifecycle.",
                reference = "FDA, Data Integrity (Q&A), 2018, Q3, p.12",
                example = "Keep immutable electronic audit trails for all changes in analytical or batch records.",
                source = "FDA Guidance Page 12",
                userQuery = "data integrity",
                guidelinesAnswer = "Data integrity is the assurance that data is accurate, complete, consistent, and reliable throughout its lifecycle.\n\nUse the Guidelines and 483 buttons above to switch cleanly between regulatory guidance and Form FDA 483 inspection observations.",
                guidelinesReference = "FDA, Data Integrity (Q&A), 2018, Q3, p.12 • 21 CFR 211.68 / Part 11",
                guidelinesExample = "Keep immutable electronic audit trails for all changes in analytical or batch records.",
                guidelinesSource = "FDA Guidance Page 12",
                fda483Answer = "FDA investigators frequently cite missing audit trail reviews, shared user logins, and unapproved deletion or re-integration of chromatographic raw data.\n\nAsk any topic below to view matching FDA 483 observations here.",
                fda483Reference = "21 CFR 211.68(b) / 21 CFR 211.194(a)",
                fda483Example = "Enable unique credentials, lock system clocks, and require QA audit-trail review before batch release.",
                fda483Source = "US FDA 483 Common Patterns"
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

    private val _providerMode = MutableStateFlow(openRouterPrefs.loadProviderMode())
    val providerMode: StateFlow<AiProviderMode> = _providerMode.asStateFlow()

    private val _openRouterConfig = MutableStateFlow(openRouterPrefs.buildConfigState())
    val openRouterConfig: StateFlow<OpenRouterConfigState> = _openRouterConfig.asStateFlow()

    private val _driveSyncState = MutableStateFlow(drivePrefs.loadState())
    val driveSyncState: StateFlow<DriveSyncState> = _driveSyncState.asStateFlow()

    private val _warningLettersState = MutableStateFlow(drivePrefs.loadWarningLettersState())
    val warningLettersState: StateFlow<WarningLettersSyncState> = _warningLettersState.asStateFlow()

    private var lastQuestionText: String = ""
    private var lastSituationText: String = ""
    private var lastDraftRequest: Pair<DocumentDraftType, String>? = null

    init {
        viewModelScope.launch {
            repository.ensureSeeded483Data()
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun clearErrorLogs() {
        AppErrorLogger.clear()
        _statusMessage.value = "Error log cleared."
    }

    fun prepareDocumentTopic(topic: String) {
        _pendingDocumentTopic.value = topic
        _draftState.value = UiState.Idle
    }

    fun setProviderMode(mode: AiProviderMode) {
        _providerMode.value = mode
        openRouterPrefs.saveProviderMode(mode)
        _statusMessage.value = when (mode) {
            AiProviderMode.GEMINI -> "Gemini Mode ON — Firebase AI Logic grounded on local PDFs."
            AiProviderMode.OPENROUTER -> if (openRouterPrefs.getEffectiveApiKey().isNotEmpty()) {
                "OpenRouter Mode ON — ${_openRouterConfig.value.selectedModelDisplayName}."
            } else {
                "OpenRouter selected — add your API key in Settings to start."
            }
            AiProviderMode.OFFLINE -> "Offline Search Mode ON — instant local PDF & 483 lookup."
        }
    }

    fun saveOpenRouterApiKey(apiKey: String) {
        val cleaned = apiKey.trim()
        if (cleaned.isEmpty()) {
            _statusMessage.value = "Paste a valid OpenRouter API key first."
            return
        }
        openRouterPrefs.saveUserApiKey(cleaned)
        val updated = openRouterPrefs.buildConfigState(lastModelUsed = _openRouterConfig.value.lastModelUsed)
        _openRouterConfig.value = updated
        _statusMessage.value = if (updated.hasUserKey) {
            "OpenRouter API key encrypted & saved on this phone."
        } else {
            "Could not securely store API key on this device."
        }
    }

    fun clearOpenRouterApiKey() {
        openRouterPrefs.clearUserApiKey()
        _openRouterConfig.value = openRouterPrefs.buildConfigState()
        _statusMessage.value = "Removed saved OpenRouter API key."
    }

    fun selectOpenRouterModel(modelId: String) {
        openRouterPrefs.saveSelectedModelId(modelId)
        val updated = openRouterPrefs.buildConfigState(lastModelUsed = _openRouterConfig.value.lastModelUsed)
        _openRouterConfig.value = updated
        _statusMessage.value = "Active free model: ${updated.selectedModelDisplayName}"
    }

    fun setOpenRouterAutoSwitch(enabled: Boolean) {
        openRouterPrefs.saveAutoSwitch(enabled)
        _openRouterConfig.value = openRouterPrefs.buildConfigState(lastModelUsed = _openRouterConfig.value.lastModelUsed)
    }

    fun refreshOpenRouterFreeModels() {
        if (_openRouterConfig.value.isRefreshingModels) return
        viewModelScope.launch {
            _openRouterConfig.value = _openRouterConfig.value.copy(isRefreshingModels = true)
            try {
                val models = openRouterService.fetchFreeModels(openRouterPrefs.getEffectiveApiKey())
                val stamp = SimpleDateFormat("dd MMM hh:mm a", Locale.getDefault()).format(Date())
                val label = "Updated $stamp (${models.size} free models)"
                openRouterPrefs.saveCachedModels(models, label)
                _openRouterConfig.value = openRouterPrefs.buildConfigState(
                    isRefreshingModels = false,
                    lastModelUsed = _openRouterConfig.value.lastModelUsed
                )
                _statusMessage.value = "Loaded ${models.size} active free OpenRouter models."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppErrorLogger.log("OpenRouterModels", "Failed to refresh free models", e)
                _openRouterConfig.value = _openRouterConfig.value.copy(isRefreshingModels = false)
                _statusMessage.value = AppErrorLogger.formatUserError(e, "Could not refresh free models.")
            }
        }
    }

    fun retryLastQuestionOffline() {
        val q = lastQuestionText.trim()
        if (q.isNotEmpty()) {
            askQuestion(q, forceOffline = true)
        }
    }

    fun retryLastSituationOffline() {
        val s = lastSituationText.trim()
        if (s.isNotEmpty()) {
            analyzeSituation(s, forceOffline = true)
        }
    }

    fun retryLastDocumentOffline() {
        val req = lastDraftRequest ?: return
        generateDocument(req.first, req.second, forceOffline = true)
    }

    fun askQuestion(question: String, forceOffline: Boolean = false) {
        val clean = question.trim()
        if (clean.isEmpty() || _isQaLoading.value) return
        lastQuestionText = clean

        val userMsg = ComplianceQaMessage(
            id = UUID.randomUUID().toString(),
            isFromUser = true,
            questionOrText = clean
        )
        val historySnapshot = _qaMessages.value
        _qaMessages.value = historySnapshot + userMsg
        _qaError.value = null
        _isQaLoading.value = true

        val mode = if (forceOffline) AiProviderMode.OFFLINE else _providerMode.value

        viewModelScope.launch {
            try {
                val pdfGrounding = loadSmartPdfGrounding(clean)
                val all483s = repository.getAll483Once()
                val matching483s = rank483Matches(clean, all483s)

                val structured = when (mode) {
                    AiProviderMode.OFFLINE -> OfflineComplianceEngine.searchQuestionOffline(
                        question = clean,
                        pdfGrounding = pdfGrounding,
                        matched483s = matching483s
                    )
                    AiProviderMode.OPENROUTER -> {
                        val cfg = _openRouterConfig.value
                        val outcome = openRouterService.answerComplianceQuestion(
                            apiKey = openRouterPrefs.getEffectiveApiKey(),
                            preferredModelId = cfg.selectedModelId,
                            autoSwitch = cfg.autoSwitchFreeModels,
                            cachedModels = cfg.availableFreeModels,
                            question = clean,
                            history = historySnapshot,
                            pdfGrounding = pdfGrounding,
                            relevant483s = matching483s
                        )
                        _openRouterConfig.value = cfg.copy(lastModelUsed = outcome.modelUsed)
                        outcome.data
                    }
                    AiProviderMode.GEMINI -> aiService.answerComplianceQuestion(
                        question = clean,
                        history = historySnapshot,
                        pdfGrounding = pdfGrounding,
                        relevant483s = matching483s
                    )
                }

                val aiMsg = ComplianceQaMessage(
                    id = UUID.randomUUID().toString(),
                    isFromUser = false,
                    questionOrText = structured.answer,
                    reference = structured.reference,
                    example = structured.example,
                    source = structured.source,
                    userQuery = clean,
                    guidelinesAnswer = structured.guidelinesAnswer.ifBlank { structured.answer },
                    guidelinesReference = structured.guidelinesReference.ifBlank { structured.reference },
                    guidelinesExample = structured.guidelinesExample.ifBlank { structured.example },
                    guidelinesSource = structured.guidelinesSource.ifBlank { structured.source },
                    fda483Answer = structured.fda483Answer,
                    fda483Reference = structured.fda483Reference,
                    fda483Example = structured.fda483Example,
                    fda483Source = structured.fda483Source
                )
                _qaMessages.value = _qaMessages.value + aiMsg

                repository.saveHistoryEntry(
                    entryType = when (mode) {
                        AiProviderMode.OFFLINE -> "QA_OFFLINE"
                        AiProviderMode.OPENROUTER -> "QA_OPENROUTER"
                        AiProviderMode.GEMINI -> "QA"
                    },
                    questionOrTopic = clean,
                    answerBody = structured.answer,
                    referenceText = structured.reference,
                    exampleText = structured.example,
                    sourceText = structured.source
                )
            } catch (e: TimeoutCancellationException) {
                AppErrorLogger.log("AskQuestion", "Request timed out", e)
                _qaError.value = "Request timed out. Tap Offline Search for instant local matches."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppErrorLogger.log("AskQuestion", "Ask question failed", e)
                _qaError.value = AppErrorLogger.formatUserError(e, "Failed to answer compliance question.")
            } finally {
                _isQaLoading.value = false
            }
        }
    }

    fun analyzeSituation(situation: String, forceOffline: Boolean = false) {
        val clean = situation.trim()
        if (clean.isEmpty()) return
        lastSituationText = clean
        val mode = if (forceOffline) AiProviderMode.OFFLINE else _providerMode.value

        viewModelScope.launch {
            _situationState.value = UiState.Loading
            try {
                val all483s = repository.getAll483Once()
                val matched483s = rank483Matches(clean, all483s)
                val pdfGrounding = loadSmartPdfGrounding(clean)

                val analysis = when (mode) {
                    AiProviderMode.OFFLINE -> OfflineComplianceEngine.analyzeSituationOffline(
                        situation = clean,
                        matched483s = matched483s,
                        pdfGrounding = pdfGrounding
                    )
                    AiProviderMode.OPENROUTER -> {
                        val cfg = _openRouterConfig.value
                        val outcome = openRouterService.analyzeObservedSituation(
                            apiKey = openRouterPrefs.getEffectiveApiKey(),
                            preferredModelId = cfg.selectedModelId,
                            autoSwitch = cfg.autoSwitchFreeModels,
                            cachedModels = cfg.availableFreeModels,
                            situation = clean,
                            relevant483s = matched483s,
                            pdfGrounding = pdfGrounding
                        )
                        _openRouterConfig.value = cfg.copy(lastModelUsed = outcome.modelUsed)
                        outcome.data
                    }
                    AiProviderMode.GEMINI -> aiService.analyzeObservedSituation(
                        situation = clean,
                        relevant483s = matched483s,
                        pdfGrounding = pdfGrounding
                    )
                }
                _situationState.value = UiState.Success(analysis)

                repository.saveHistoryEntry(
                    entryType = when (mode) {
                        AiProviderMode.OFFLINE -> "SIT_OFFLINE"
                        AiProviderMode.OPENROUTER -> "SIT_OPENROUTER"
                        AiProviderMode.GEMINI -> "SITUATION"
                    },
                    questionOrTopic = clean,
                    answerBody = analysis.rootCauseAndImpact,
                    referenceText = analysis.primaryReference,
                    exampleText = analysis.immediateCapaSteps.firstOrNull().orEmpty(),
                    sourceText = analysis.similarCases.joinToString(", ") { it.citationLabel }
                )
            } catch (e: TimeoutCancellationException) {
                AppErrorLogger.log("SituationObserved", "Situation analysis timed out", e)
                _situationState.value = UiState.Error("Analysis timed out. Tap Offline Search for instant 483 & PDF matches.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppErrorLogger.log("SituationObserved", "Situation analysis failed", e)
                _situationState.value = UiState.Error(
                    AppErrorLogger.formatUserError(e, "Failed to analyze situation.")
                )
            }
        }
    }

    fun generateDocument(docType: DocumentDraftType, topicOrContext: String, forceOffline: Boolean = false) {
        val clean = topicOrContext.trim()
        if (clean.isEmpty()) {
            _statusMessage.value = "Enter a topic or compliance answer to generate a document."
            return
        }
        lastDraftRequest = docType to clean
        val mode = if (forceOffline || docType == DocumentDraftType.ANSWER_PDF) {
            AiProviderMode.OFFLINE
        } else {
            _providerMode.value
        }

        viewModelScope.launch {
            _draftState.value = UiState.Loading
            try {
                val draft = when (mode) {
                    AiProviderMode.OFFLINE -> OfflineComplianceEngine.draftTemplateOffline(docType, clean)
                    AiProviderMode.OPENROUTER -> {
                        val cfg = _openRouterConfig.value
                        val outcome = openRouterService.draftComplianceDocument(
                            apiKey = openRouterPrefs.getEffectiveApiKey(),
                            preferredModelId = cfg.selectedModelId,
                            autoSwitch = cfg.autoSwitchFreeModels,
                            cachedModels = cfg.availableFreeModels,
                            docType = docType,
                            topicOrContext = clean
                        )
                        _openRouterConfig.value = cfg.copy(lastModelUsed = outcome.modelUsed)
                        outcome.data
                    }
                    AiProviderMode.GEMINI -> aiService.draftComplianceDocument(docType, clean)
                }
                _draftState.value = UiState.Success(draft)
                repository.saveHistoryEntry(
                    entryType = when (mode) {
                        AiProviderMode.OFFLINE -> "DOC_OFFLINE"
                        AiProviderMode.OPENROUTER -> "DOC_OPENROUTER"
                        AiProviderMode.GEMINI -> "DOCUMENT"
                    },
                    questionOrTopic = draft.title,
                    answerBody = draft.rawText,
                    referenceText = draft.docNumber,
                    exampleText = docType.label,
                    sourceText = when (mode) {
                        AiProviderMode.OFFLINE -> "GMPilot Offline Template"
                        AiProviderMode.OPENROUTER -> "OpenRouter (${_openRouterConfig.value.lastModelUsed ?: "free"})"
                        AiProviderMode.GEMINI -> "GMPilot Document Studio"
                    }
                )
            } catch (e: TimeoutCancellationException) {
                AppErrorLogger.log("CreateDocument", "Document drafting timed out", e)
                _draftState.value = UiState.Error("Document generation timed out. Tap Offline Template instead.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppErrorLogger.log("CreateDocument", "Document drafting failed", e)
                _draftState.value = UiState.Error(
                    AppErrorLogger.formatUserError(e, "Failed to generate document.")
                )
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
        val state = _driveSyncState.value
        val targetUrl = state.linkedBankSheetUrl
        val syncedEmail = state.syncedAccountEmail
        runCatching { exporter.openGoogleSheetsWebOrApp(targetUrl, syncedEmail) }
            .onFailure { _statusMessage.value = "Install Google Sheets or a browser to open Sheets." }
    }

    fun saveDriveRootFolder(rawInput: String) {
        val savedId = drivePrefs.saveRootFolderId(rawInput)
        if (savedId == null) {
            _statusMessage.value = "Paste a valid Google Drive folder link or folder ID."
            return
        }
        _driveSyncState.value = drivePrefs.loadState()
        _statusMessage.value = "Saved Drive folder ID: $savedId"
    }

    fun setDriveAutoSyncEnabled(enabled: Boolean) {
        drivePrefs.setAutoSyncEnabled(enabled)
        _driveSyncState.value = drivePrefs.loadState()
        onScheduleDriveWorker(enabled && _driveSyncState.value.isConnected)
        _statusMessage.value = if (enabled) {
            "Auto-sync ON — checks Drive on open & every 6 hours."
        } else {
            "Auto-sync OFF — tap Sync Drive Now whenever needed."
        }
    }

    fun shouldAutoSyncDriveNow(): Boolean {
        val state = _driveSyncState.value
        if (!state.autoSyncEnabled || !state.isConnected || state.isSyncing) return false
        val tenMinutesMs = 10L * 60L * 1000L
        return (System.currentTimeMillis() - state.lastSyncTimeMillis) >= tenMinutesMs
    }

    fun runDriveSyncWithToken(accessToken: String, silent: Boolean = false) {
        if (_driveSyncState.value.isSyncing) return
        viewModelScope.launch {
            _driveSyncState.value = _driveSyncState.value.copy(
                isSyncing = true,
                progressText = "Connecting to Google Drive...",
                lastError = null
            )
            val result = driveCoordinator.runSync(accessToken) { step ->
                _driveSyncState.value = _driveSyncState.value.copy(progressText = step)
            }
            result.fold(
                onSuccess = { summary ->
                    _driveSyncState.value = summary.updatedState
                    onScheduleDriveWorker(summary.updatedState.autoSyncEnabled)
                    onScheduleWarningWorker(_warningLettersState.value.weeklyEnabled && summary.updatedState.isConnected)
                    if (!silent || summary.newOrUpdatedGuidelines > 0 || summary.newSheetRowsAppended > 0) {
                        _statusMessage.value = summary.warningMessage
                            ?: "Drive synced: +${summary.newOrUpdatedGuidelines} guideline(s), +${summary.newSheetRowsAppended} 483 row(s) added to US FDA Bank."
                    }
                },
                onFailure = { error ->
                    if (error is GoogleApiHttpException && error.code == 401) {
                        onClearDriveToken(accessToken)
                    }
                    _driveSyncState.value = drivePrefs.loadState()
                    if (!silent) {
                        _statusMessage.value = AppErrorLogger.formatUserError(error, "Google Drive sync failed.")
                    }
                }
            )
        }
    }

    fun setWarningLettersWeeklyEnabled(enabled: Boolean) {
        drivePrefs.setWarningLettersWeeklyEnabled(enabled)
        _warningLettersState.value = drivePrefs.loadWarningLettersState(
            isSyncing = _warningLettersState.value.isSyncing,
            progressText = _warningLettersState.value.progressText
        )
        onScheduleWarningWorker(enabled && _driveSyncState.value.isConnected)
        _statusMessage.value = if (enabled) {
            "Weekly FDA Warning Letters sync ON (every 7 days)."
        } else {
            "Weekly FDA Warning Letters sync OFF."
        }
    }

    fun setWarningLettersPharmaOnly(pharmaOnly: Boolean) {
        drivePrefs.setWarningLettersPharmaOnly(pharmaOnly)
        _warningLettersState.value = drivePrefs.loadWarningLettersState(
            isSyncing = _warningLettersState.value.isSyncing,
            progressText = _warningLettersState.value.progressText
        )
        _statusMessage.value = if (pharmaOnly) {
            "Warning Letters filter: Pharma / CDER / CGMP only."
        } else {
            "Warning Letters filter: All FDA offices."
        }
    }

    fun shouldAutoSyncWarningLettersNow(): Boolean {
        val wl = _warningLettersState.value
        val drive = _driveSyncState.value
        if (!wl.weeklyEnabled || !drive.isConnected || drive.linkedBankSheetId.isNullOrBlank() || wl.isSyncing) {
            return false
        }
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
        return (System.currentTimeMillis() - wl.lastSyncTimeMillis) >= sevenDaysMs
    }

    fun runWarningLettersSyncWithToken(accessToken: String, silent: Boolean = false) {
        if (_warningLettersState.value.isSyncing) return
        viewModelScope.launch {
            _warningLettersState.value = _warningLettersState.value.copy(
                isSyncing = true,
                progressText = "Connecting to FDA.gov...",
                lastError = null
            )
            val result = warningLettersService.syncToGoogleSheet(accessToken) { step ->
                _warningLettersState.value = _warningLettersState.value.copy(progressText = step)
            }
            result.fold(
                onSuccess = { summary ->
                    _warningLettersState.value = summary.updatedState
                    onScheduleWarningWorker(summary.updatedState.weeklyEnabled && _driveSyncState.value.isConnected)
                    if (!silent || summary.rowsAppended > 0) {
                        val tabName = summary.targetTabTitle.ifBlank { "main 483 tab" }
                        _statusMessage.value = summary.warningMessage
                            ?: if (summary.newLettersProcessed == 0) {
                                "FDA Warning Letters are up to date (checked ${summary.lettersChecked})."
                            } else {
                                "Warning Letters synced: +${summary.newLettersProcessed} letter(s), +${summary.rowsAppended} row(s) added to '$tabName'."
                            }
                    }
                },
                onFailure = { error ->
                    if (error is GoogleApiHttpException && error.code == 401) {
                        onClearDriveToken(accessToken)
                    }
                    _warningLettersState.value = drivePrefs.loadWarningLettersState()
                    if (!silent) {
                        _statusMessage.value = AppErrorLogger.formatUserError(error, "FDA Warning Letters sync failed.")
                    }
                }
            )
        }
    }

    fun runSingleWarningLetterUrlWithToken(accessToken: String, rawUrl: String) {
        if (_warningLettersState.value.isSyncing) return
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("https://www.fda.gov/", ignoreCase = true)) {
            _statusMessage.value = "Paste an official https://www.fda.gov/... Warning Letter link."
            return
        }
        viewModelScope.launch {
            _warningLettersState.value = _warningLettersState.value.copy(
                isSyncing = true,
                progressText = "Reading pasted FDA Warning Letter URL...",
                lastError = null
            )
            val result = warningLettersService.syncSingleWarningLetterUrl(accessToken, cleanUrl) { step ->
                _warningLettersState.value = _warningLettersState.value.copy(progressText = step)
            }
            result.fold(
                onSuccess = { summary ->
                    _warningLettersState.value = summary.updatedState
                    val tabName = summary.targetTabTitle.ifBlank { "main 483 tab" }
                    _statusMessage.value = summary.warningMessage
                        ?: "Imported +${summary.rowsAppended} row(s) into '$tabName' (${summary.engineLabel})."
                },
                onFailure = { error ->
                    if (error is GoogleApiHttpException && error.code == 401) {
                        onClearDriveToken(accessToken)
                    }
                    _warningLettersState.value = drivePrefs.loadWarningLettersState()
                    _statusMessage.value = AppErrorLogger.formatUserError(error, "Could not import Warning Letter URL.")
                }
            )
        }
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
                    AppErrorLogger.log("CloudSync", "Cloud sync failed", error)
                    _statusMessage.value = AppErrorLogger.formatUserError(error, "Cloud sync unavailable.")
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
