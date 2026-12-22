package com.example

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.GoogleDriveAuthHelper
import com.example.core.attemptAutoSignIn
import com.example.core.configureAppCheck
import com.example.core.onGoogleSignInClicked
import com.example.core.signOutUser
import com.example.data.local.DocumentExporter
import com.example.data.local.DriveSyncPreferences
import com.example.data.local.OpenRouterPreferences
import com.example.data.local.PdfStorageManager
import com.example.data.repository.AiComplianceService
import com.example.data.repository.ComplianceRepository
import com.example.data.repository.DriveAutoSyncCoordinator
import com.example.data.repository.DriveAutoSyncWorker
import com.example.data.repository.FdaWarningLettersService
import com.example.data.repository.FdaWarningLettersWorker
import com.example.ui.components.DeveloperBottomBanner
import com.example.ui.components.DeveloperIntroScreen
import com.example.ui.components.ErrorLogDialog
import com.example.ui.components.OpenRouterModelPickerDialog
import com.example.ui.screens.AskQuestionScreen
import com.example.ui.screens.CreateDocumentScreen
import com.example.ui.screens.Fda483SearchScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MyPdfsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SheetsRecordsScreen
import com.example.ui.screens.SituationObservedScreen
import com.example.ui.theme.PharmaGuardTheme
import com.example.ui.viewmodel.GmPilotViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class GmPilotRoute(val title: String) {
    HOME("GMPilot"),
    ASK_QUESTION("Ask a Question"),
    SITUATION("Situation Observed"),
    FDA_483("FDA 483 Search"),
    SHEETS("Google Sheets View"),
    CREATE_DOC("Create Document"),
    MY_PDFS("My PDFs"),
    SETTINGS("Settings")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure App Check with launch intent before any UI, ViewModels, or Firebase operations.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            PharmaGuardTheme {
                var showIntro by rememberSaveable { mutableStateOf(true) }

                LaunchedEffect(showIntro) {
                    if (showIntro) {
                        delay(2400L)
                        showIntro = false
                    }
                }

                Crossfade(targetState = showIntro, label = "intro_to_app") { isIntro ->
                    if (isIntro) {
                        DeveloperIntroScreen(onContinue = { showIntro = false })
                    } else {
                        GmPilotApp()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GmPilotApp(auth: FirebaseAuth = Firebase.auth) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(auth.currentUser) }
    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    // Silently restore previously authorized Google account if available; offline mode stays usable if not.
    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = { currentUser = auth.currentUser },
            onUnauthenticated = {},
            scope = scope
        )
    }

    val viewModel: GmPilotViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as Application
                val repo = ComplianceRepository(app)
                val pdfStorage = PdfStorageManager(app)
                val drivePrefs = DriveSyncPreferences(app)
                GmPilotViewModel(
                    repository = repo,
                    pdfStorage = pdfStorage,
                    exporter = DocumentExporter(app),
                    aiService = AiComplianceService(),
                    openRouterPrefs = OpenRouterPreferences(app),
                    drivePrefs = drivePrefs,
                    driveCoordinator = DriveAutoSyncCoordinator(app, repo, pdfStorage, drivePrefs),
                    warningLettersService = FdaWarningLettersService(app, drivePrefs),
                    onScheduleDriveWorker = { enabled -> DriveAutoSyncWorker.schedule(app, enabled) },
                    onScheduleWarningWorker = { enabled -> FdaWarningLettersWorker.schedule(app, enabled) },
                    onClearDriveToken = { token -> GoogleDriveAuthHelper.clearToken(app, token) }
                )
            }
        }
    )

    val pdfDocuments by viewModel.pdfDocuments.collectAsStateWithLifecycle()
    val fda483Records by viewModel.fda483Records.collectAsStateWithLifecycle()
    val complianceHistory by viewModel.complianceHistory.collectAsStateWithLifecycle()
    val qaMessages by viewModel.qaMessages.collectAsStateWithLifecycle()
    val isQaLoading by viewModel.isQaLoading.collectAsStateWithLifecycle()
    val qaError by viewModel.qaError.collectAsStateWithLifecycle()
    val situationState by viewModel.situationState.collectAsStateWithLifecycle()
    val draftState by viewModel.draftState.collectAsStateWithLifecycle()
    val lastSyncedLabel by viewModel.lastSyncedLabel.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val isImportingPdfs by viewModel.isImportingPdfs.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val pendingDocumentTopic by viewModel.pendingDocumentTopic.collectAsStateWithLifecycle()
    val errorLogs by viewModel.errorLogs.collectAsStateWithLifecycle()
    val providerMode by viewModel.providerMode.collectAsStateWithLifecycle()
    val openRouterConfig by viewModel.openRouterConfig.collectAsStateWithLifecycle()
    val driveSyncState by viewModel.driveSyncState.collectAsStateWithLifecycle()
    val warningLettersState by viewModel.warningLettersState.collectAsStateWithLifecycle()

    var currentRoute by rememberSaveable { mutableStateOf(GmPilotRoute.HOME) }
    var showErrorLogDialog by rememberSaveable { mutableStateOf(false) }
    var showModelPickerDialog by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val tokenRes = GoogleDriveAuthHelper.extractTokenFromIntent(context, result.data)
        tokenRes.fold(
            onSuccess = { token ->
                viewModel.runDriveSyncWithToken(token, silent = false)
            },
            onFailure = { err ->
                scope.launch {
                    snackbarHostState.showSnackbar(err.localizedMessage ?: "Google Drive consent cancelled.")
                }
            }
        )
    }

    val startInteractiveDriveSync: () -> Unit = {
        scope.launch {
            when (val outcome = GoogleDriveAuthHelper.authorize(context, allowInteractivePrompt = true)) {
                is GoogleDriveAuthHelper.AuthOutcome.Authorized ->
                    viewModel.runDriveSyncWithToken(outcome.accessToken, silent = false)
                is GoogleDriveAuthHelper.AuthOutcome.NeedsConsent ->
                    driveConsentLauncher.launch(outcome.intentSenderRequest)
                is GoogleDriveAuthHelper.AuthOutcome.Failed ->
                    snackbarHostState.showSnackbar(outcome.message)
            }
        }
    }

    var pendingWarningLetterUrl by rememberSaveable { mutableStateOf<String?>(null) }

    val warningConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val tokenRes = GoogleDriveAuthHelper.extractTokenFromIntent(context, result.data)
        val pendingUrl = pendingWarningLetterUrl
        pendingWarningLetterUrl = null
        tokenRes.fold(
            onSuccess = { token ->
                if (!pendingUrl.isNullOrBlank()) {
                    viewModel.runSingleWarningLetterUrlWithToken(token, pendingUrl)
                } else {
                    viewModel.runWarningLettersSyncWithToken(token, silent = false)
                }
            },
            onFailure = { err ->
                scope.launch {
                    snackbarHostState.showSnackbar(err.localizedMessage ?: "Google Sheets consent cancelled.")
                }
            }
        )
    }

    val startInteractiveWarningLettersSync: () -> Unit = {
        pendingWarningLetterUrl = null
        scope.launch {
            when (val outcome = GoogleDriveAuthHelper.authorize(context, allowInteractivePrompt = true)) {
                is GoogleDriveAuthHelper.AuthOutcome.Authorized ->
                    viewModel.runWarningLettersSyncWithToken(outcome.accessToken, silent = false)
                is GoogleDriveAuthHelper.AuthOutcome.NeedsConsent ->
                    warningConsentLauncher.launch(outcome.intentSenderRequest)
                is GoogleDriveAuthHelper.AuthOutcome.Failed ->
                    snackbarHostState.showSnackbar(outcome.message)
            }
        }
    }

    val startInteractiveWarningUrlImport: (String) -> Unit = { rawUrl ->
        pendingWarningLetterUrl = rawUrl
        scope.launch {
            when (val outcome = GoogleDriveAuthHelper.authorize(context, allowInteractivePrompt = true)) {
                is GoogleDriveAuthHelper.AuthOutcome.Authorized -> {
                    pendingWarningLetterUrl = null
                    viewModel.runSingleWarningLetterUrlWithToken(outcome.accessToken, rawUrl)
                }
                is GoogleDriveAuthHelper.AuthOutcome.NeedsConsent ->
                    warningConsentLauncher.launch(outcome.intentSenderRequest)
                is GoogleDriveAuthHelper.AuthOutcome.Failed -> {
                    pendingWarningLetterUrl = null
                    snackbarHostState.showSnackbar(outcome.message)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val shouldDrive = viewModel.shouldAutoSyncDriveNow()
        val shouldWarnings = viewModel.shouldAutoSyncWarningLettersNow()
        if (shouldDrive || shouldWarnings) {
            when (val outcome = GoogleDriveAuthHelper.authorize(context, allowInteractivePrompt = false)) {
                is GoogleDriveAuthHelper.AuthOutcome.Authorized -> {
                    if (shouldDrive) {
                        viewModel.runDriveSyncWithToken(outcome.accessToken, silent = true)
                    }
                    if (shouldWarnings) {
                        viewModel.runWarningLettersSyncWithToken(outcome.accessToken, silent = true)
                    }
                }
                else -> Unit
            }
        }
    }

    val openModelPickerOrSettings: () -> Unit = {
        if (openRouterConfig.isConfigured) {
            showModelPickerDialog = true
        } else {
            currentRoute = GmPilotRoute.SETTINGS
        }
    }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    BackHandler(enabled = currentRoute != GmPilotRoute.HOME) {
        currentRoute = GmPilotRoute.HOME
    }

    val launchGoogleSignIn: (syncAfterSignIn: Boolean) -> Unit = { syncAfterSignIn ->
        onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                currentUser = auth.currentUser
                if (syncAfterSignIn) {
                    viewModel.syncWithCloud()
                } else {
                    scope.launch {
                        snackbarHostState.showSnackbar("Signed in to Google Sync.")
                    }
                }
            },
            onAuthError = { err ->
                scope.launch {
                    snackbarHostState.showSnackbar(err)
                }
            },
            scope = scope
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            DeveloperBottomBanner()
        },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = currentRoute.title,
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    if (currentRoute != GmPilotRoute.HOME) {
                        IconButton(
                            onClick = { currentRoute = GmPilotRoute.HOME },
                            modifier = Modifier.testTag("topbar_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Home"
                            )
                        }
                    }
                },
                actions = {
                    if (currentRoute == GmPilotRoute.HOME) {
                        IconButton(
                            onClick = { currentRoute = GmPilotRoute.CREATE_DOC },
                            modifier = Modifier.testTag("topbar_create_doc_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EditNote,
                                contentDescription = "Create Document",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = { currentRoute = GmPilotRoute.SETTINGS },
                            modifier = Modifier.testTag("topbar_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = "Settings",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentRoute) {
                GmPilotRoute.HOME -> HomeScreen(
                    pdfCount = pdfDocuments.size,
                    activePdfCount = pdfDocuments.count { it.selectedForAi },
                    fda483Count = fda483Records.size,
                    signedInEmail = currentUser?.email,
                    onOpenAskQuestion = { currentRoute = GmPilotRoute.ASK_QUESTION },
                    onOpenSituationObserved = { currentRoute = GmPilotRoute.SITUATION },
                    onOpenFda483s = { currentRoute = GmPilotRoute.FDA_483 },
                    onOpenGoogleSheets = { currentRoute = GmPilotRoute.SHEETS },
                    onOpenMyPdfs = { currentRoute = GmPilotRoute.MY_PDFS },
                    onOpenSettings = { currentRoute = GmPilotRoute.SETTINGS },
                    onOpenCreateDocument = {
                        viewModel.prepareDocumentTopic("")
                        currentRoute = GmPilotRoute.CREATE_DOC
                    }
                )

                GmPilotRoute.ASK_QUESTION -> AskQuestionScreen(
                    messages = qaMessages,
                    isLoading = isQaLoading,
                    errorMessage = qaError,
                    selectedPdfs = pdfDocuments.filter { it.selectedForAi },
                    providerMode = providerMode,
                    openRouterConfig = openRouterConfig,
                    onSelectProviderMode = viewModel::setProviderMode,
                    onOpenModelPicker = openModelPickerOrSettings,
                    onAskQuestion = { viewModel.askQuestion(it) },
                    onSearchLastOffline = viewModel::retryLastQuestionOffline,
                    onManagePdfs = { currentRoute = GmPilotRoute.MY_PDFS },
                    onDraftDocumentFromAnswer = { answerContext ->
                        viewModel.prepareDocumentTopic(answerContext)
                        currentRoute = GmPilotRoute.CREATE_DOC
                    },
                    onViewErrorLog = { showErrorLogDialog = true }
                )

                GmPilotRoute.SITUATION -> SituationObservedScreen(
                    situationState = situationState,
                    providerMode = providerMode,
                    openRouterConfig = openRouterConfig,
                    onSelectProviderMode = viewModel::setProviderMode,
                    onOpenModelPicker = openModelPickerOrSettings,
                    onSearchAndAnalyse = { viewModel.analyzeSituation(it) },
                    onAnalyseLastOffline = viewModel::retryLastSituationOffline,
                    onCreateDocumentFromAnalysis = { analysisContext ->
                        viewModel.prepareDocumentTopic(analysisContext)
                        currentRoute = GmPilotRoute.CREATE_DOC
                    },
                    onViewErrorLog = { showErrorLogDialog = true }
                )

                GmPilotRoute.FDA_483 -> Fda483SearchScreen(
                    records = fda483Records,
                    onViewInSheets = { currentRoute = GmPilotRoute.SHEETS },
                    onExportToExcel = viewModel::export483RecordsToCsv
                )

                GmPilotRoute.SHEETS -> SheetsRecordsScreen(
                    records = fda483Records,
                    lastSyncedLabel = lastSyncedLabel,
                    isSyncing = isSyncing,
                    driveSyncState = driveSyncState,
                    signedInEmail = currentUser?.email,
                    onSyncNow = viewModel::syncWithCloud,
                    onSyncDrive483s = startInteractiveDriveSync,
                    onRequestGoogleSignIn = { launchGoogleSignIn(true) },
                    onExportCsv = viewModel::export483RecordsToCsv,
                    onOpenGoogleSheetsApp = viewModel::openGoogleSheetsApp,
                    onAddRecord = viewModel::addManual483Record,
                    onDeleteRecord = viewModel::delete483Record
                )

                GmPilotRoute.CREATE_DOC -> CreateDocumentScreen(
                    pendingTopic = pendingDocumentTopic,
                    draftState = draftState,
                    providerMode = providerMode,
                    openRouterConfig = openRouterConfig,
                    onSelectProviderMode = viewModel::setProviderMode,
                    onOpenModelPicker = openModelPickerOrSettings,
                    onGenerateDocument = { type, topic -> viewModel.generateDocument(type, topic) },
                    onGenerateLastOffline = viewModel::retryLastDocumentOffline,
                    onSharePdf = viewModel::exportDraftAsPdfAndShare,
                    getDraftPdfBytes = viewModel::getDraftPdfBytes,
                    onSaveFeedback = { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    },
                    onViewErrorLog = { showErrorLogDialog = true }
                )

                GmPilotRoute.MY_PDFS -> MyPdfsScreen(
                    pdfs = pdfDocuments,
                    isImporting = isImportingPdfs,
                    driveSyncState = driveSyncState,
                    onSyncDriveNow = startInteractiveDriveSync,
                    onImportPdfs = viewModel::importPdfs,
                    onTogglePdfForAi = viewModel::togglePdfForAi,
                    onSetAllPdfsForAi = viewModel::setAllPdfsSelectedForAi,
                    onOpenPdfExternally = viewModel::openPdfExternally,
                    onDeletePdf = viewModel::deletePdf
                )

                GmPilotRoute.SETTINGS -> SettingsScreen(
                    signedInEmail = currentUser?.email,
                    pdfCount = pdfDocuments.size,
                    fda483Count = fda483Records.size,
                    historyCount = complianceHistory.size,
                    lastSyncedLabel = lastSyncedLabel,
                    isSyncing = isSyncing,
                    errorLogCount = errorLogs.size,
                    providerMode = providerMode,
                    openRouterConfig = openRouterConfig,
                    driveSyncState = driveSyncState,
                    warningLettersState = warningLettersState,
                    onSelectProviderMode = viewModel::setProviderMode,
                    onSaveOpenRouterKey = viewModel::saveOpenRouterApiKey,
                    onClearOpenRouterKey = viewModel::clearOpenRouterApiKey,
                    onOpenModelPicker = { showModelPickerDialog = true },
                    onRefreshOpenRouterModels = viewModel::refreshOpenRouterFreeModels,
                    onToggleOpenRouterAutoSwitch = viewModel::setOpenRouterAutoSwitch,
                    onSaveDriveFolder = viewModel::saveDriveRootFolder,
                    onToggleDriveAutoSync = viewModel::setDriveAutoSyncEnabled,
                    onSyncDriveNow = startInteractiveDriveSync,
                    onToggleWarningWeekly = viewModel::setWarningLettersWeeklyEnabled,
                    onToggleWarningPharmaOnly = viewModel::setWarningLettersPharmaOnly,
                    onSyncWarningLettersNow = startInteractiveWarningLettersSync,
                    onImportWarningLetterUrl = startInteractiveWarningUrlImport,
                    onOpenBankSheet = viewModel::openGoogleSheetsApp,
                    onSignInClick = { launchGoogleSignIn(false) },
                    onSignOutClick = {
                        signOutUser(credentialManager, scope) {
                            currentUser = null
                        }
                    },
                    onSyncNow = viewModel::syncWithCloud,
                    onOpenErrorLog = { showErrorLogDialog = true },
                    onClearErrorLogs = viewModel::clearErrorLogs
                )
            }
        }
    }

    if (showModelPickerDialog) {
        OpenRouterModelPickerDialog(
            models = openRouterConfig.availableFreeModels,
            selectedModelId = openRouterConfig.selectedModelId,
            isRefreshing = openRouterConfig.isRefreshingModels,
            onSelectModel = viewModel::selectOpenRouterModel,
            onRefreshModels = viewModel::refreshOpenRouterFreeModels,
            onDismiss = { showModelPickerDialog = false }
        )
    }

    if (showErrorLogDialog) {
        ErrorLogDialog(
            entries = errorLogs,
            onClear = viewModel::clearErrorLogs,
            onCopied = {
                scope.launch {
                    snackbarHostState.showSnackbar("Copied diagnostic error log to clipboard.")
                }
            },
            onDismiss = { showErrorLogDialog = false }
        )
    }
}
