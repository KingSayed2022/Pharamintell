package com.example.apqr.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apqr.domain.LicensePlan
import com.example.apqr.ui.components.PqStatusPill
import com.example.apqr.ui.screens.DashboardScreen
import com.example.apqr.ui.screens.DataAndExcelScreen
import com.example.apqr.ui.screens.QmsScreen
import com.example.apqr.ui.screens.ReportsLicenseScreen
import com.example.apqr.ui.screens.SpcLabScreen
import com.example.apqr.ui.screens.StabilityLabScreen
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont

private enum class PqTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Filled.Dashboard),
    DATA("Data", Icons.Filled.TableChart),
    SPC("SPC", Icons.Filled.Analytics),
    QMS("QMS", Icons.Filled.ReportProblem),
    STABILITY("Stability", Icons.Filled.ShowChart),
    REPORTS("Reports", Icons.Filled.Description)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PharmaQlinesApp(viewModel: ApqrViewModel = viewModel()) {
    val dataset by viewModel.dataset.collectAsStateWithLifecycle()
    val summaries by viewModel.spcSummaries.collectAsStateWithLifecycle()
    val licenseState by viewModel.licenseState.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val selectedStageId by viewModel.selectedStageId.collectAsStateWithLifecycle()
    val selectedParamId by viewModel.selectedParamId.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(PqTab.HOME) }
    val snackbarHostState = remember { SnackbarHostState() }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importExcelOrCsv(uri)
        }
    }

    val launchExcelImport: () -> Unit = {
        filePickerLauncher.launch(
            arrayOf(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "text/csv",
                "text/comma-separated-values",
                "*/*"
            )
        )
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatus()
        }
    }

    BackHandler(enabled = currentTab != PqTab.HOME) {
        currentTab = PqTab.HOME
    }

    val daysLeft = licenseState.daysRemaining()
    val isExpired = licenseState.isExpired()
    val licenseLabel = when {
        isExpired -> "Expired • RO"
        licenseState.plan == LicensePlan.PERPETUAL_FOREVER -> "Forever"
        licenseState.plan == LicensePlan.SUBSCRIPTION_2_YEARS -> "2-Yr (${daysLeft ?: 730}d)"
        else -> "Trial ${daysLeft ?: 15}d"
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = PqColors.PorcelainCanvas,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "PharmaQlines",
                                style = MaterialTheme.typography.titleLarge,
                                color = PqColors.ClinicalNavy
                            )
                            Text(
                                text = "${dataset.productCode} • APQR ${dataset.reviewYear}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PqColors.InkMuted
                            )
                        }
                    },
                    actions = {
                        PqStatusPill(
                            text = licenseLabel,
                            fg = if (isExpired) PqColors.FailCrimson else if (licenseState.plan == LicensePlan.TRIAL_15_DAYS) PqColors.WarnAmber else PqColors.PassEmerald,
                            bg = if (isExpired) PqColors.FailCrimsonTint else if (licenseState.plan == LicensePlan.TRIAL_15_DAYS) PqColors.WarnAmberTint else PqColors.PassEmeraldTint,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = PqColors.PureSurface)
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = PqColors.PureSurface, tonalElevation = 0.dp) {
                        PqTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(20.dp)) },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = PqColors.ClinicalNavy,
                        modifier = Modifier.fillMaxHeight().width(82.dp)
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                        PqTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = Color.White,
                                    indicatorColor = PqColors.AnalyticalTeal,
                                    unselectedIconColor = Color(0xFF94A3B8),
                                    unselectedTextColor = Color(0xFF94A3B8)
                                )
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (isExpired) {
                        Surface(
                            color = PqColors.FailCrimsonTint,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "READ-ONLY MODE — License expired. Data is preserved safely; open Reports tab to activate.",
                                    fontFamily = PqMonoFont,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PqColors.FailCrimson
                                )
                            }
                        }
                    }

                    if (isLoading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = PqColors.AnalyticalTeal)
                        }
                    } else {
                        when (currentTab) {
                            PqTab.HOME -> DashboardScreen(
                                dataset = dataset,
                                summaries = summaries,
                                isReadOnly = licenseState.isReadOnly,
                                onOpenStageData = { stageId ->
                                    viewModel.selectStage(stageId)
                                    currentTab = PqTab.DATA
                                },
                                onOpenParameterSpc = { paramId ->
                                    viewModel.selectParameter(paramId)
                                    currentTab = PqTab.SPC
                                },
                                onDownloadBlankExcel = { viewModel.exportExcel(blankTemplate = true) },
                                onTriggerImportExcel = launchExcelImport,
                                onExportPdf = viewModel::exportPdfReport,
                                onOpenQms = { currentTab = PqTab.QMS }
                            )

                            PqTab.DATA -> DataAndExcelScreen(
                                dataset = dataset,
                                summaries = summaries,
                                selectedStageId = selectedStageId,
                                selectedParamId = selectedParamId,
                                isReadOnly = licenseState.isReadOnly,
                                onSelectStage = viewModel::selectStage,
                                onSelectParam = viewModel::selectParameter,
                                onExportBlankExcel = { viewModel.exportExcel(blankTemplate = true) },
                                onExportFullExcel = { viewModel.exportExcel(blankTemplate = false) },
                                onImportExcel = launchExcelImport,
                                onAddStage = viewModel::addStage,
                                onAddParameter = viewModel::addParameter,
                                onAddMeasurement = viewModel::addMeasurement,
                                onEditMeasurement = viewModel::updateMeasurementValue
                            )

                            PqTab.SPC -> SpcLabScreen(
                                dataset = dataset,
                                summaries = summaries,
                                selectedStageId = selectedStageId,
                                selectedParamId = selectedParamId,
                                onSelectStage = viewModel::selectStage,
                                onSelectParam = viewModel::selectParameter
                            )

                            PqTab.QMS -> QmsScreen(
                                dataset = dataset,
                                isReadOnly = licenseState.isReadOnly,
                                onAddQmsEvent = viewModel::addQmsEvent,
                                onUpdateStatus = viewModel::updateQmsStatus
                            )

                            PqTab.STABILITY -> StabilityLabScreen(
                                dataset = dataset,
                                isReadOnly = licenseState.isReadOnly,
                                onAddStabilityPoint = viewModel::addStabilityPoint
                            )

                            PqTab.REPORTS -> ReportsLicenseScreen(
                                dataset = dataset,
                                licenseState = licenseState,
                                onSaveTemplate = viewModel::updateTemplateConfig,
                                onExportPdf = viewModel::exportPdfReport,
                                onActivateKey = viewModel::activatePaidKey,
                                onToggleSimulatedExpired = viewModel::toggleSimulatedExpired,
                                onExportOfflineRequest = viewModel::exportOfflineRequest,
                                onResetSampleData = viewModel::resetToSampleData
                            )
                        }
                    }
                }
            }
        }
    }
}
