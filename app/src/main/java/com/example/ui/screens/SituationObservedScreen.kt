package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AiProviderMode
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.SituationAnalysisResult
import com.example.ui.components.ProviderModeSelector
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.CautionAmberContainer
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.viewmodel.UiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SituationObservedScreen(
    situationState: UiState<SituationAnalysisResult>,
    providerMode: AiProviderMode,
    openRouterConfig: OpenRouterConfigState,
    onSelectProviderMode: (AiProviderMode) -> Unit,
    onOpenModelPicker: () -> Unit,
    onSearchAndAnalyse: (String) -> Unit,
    onAnalyseLastOffline: () -> Unit,
    onCreateDocumentFromAnalysis: (String) -> Unit,
    onViewErrorLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val offlineSearchMode = providerMode == AiProviderMode.OFFLINE
    var situationInput by remember { mutableStateOf("") }
    var showFullDetails by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                ProviderModeSelector(
                    providerMode = providerMode,
                    openRouterConfig = openRouterConfig,
                    testTagPrefix = "situation",
                    onSelectMode = onSelectProviderMode,
                    onOpenModelPicker = onOpenModelPicker
                )
            }

            item {
                Surface(
                    color = CautionAmberContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = CautionAmber
                        )
                        Text(
                            text = if (offlineSearchMode) {
                                "Offline Search matches local FDA 483 records & indexed PDFs — zero internet needed."
                            } else {
                                "Enter the situation (e.g. Missing signature in BMR for API batch)"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            item {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = situationInput,
                            onValueChange = { situationInput = it.take(500) },
                            label = { Text("Describe observed manufacturing / QC situation") },
                            minLines = 3,
                            maxLines = 5,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("situation_input")
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                "Missing signature in BMR for API batch.",
                                "Shared QC login on HPLC workstation",
                                "OOS dissolution result invalidated without lab error"
                            ).forEach { example ->
                                SuggestionChip(
                                    onClick = { situationInput = example },
                                    label = { Text(example, style = MaterialTheme.typography.bodySmall) }
                                )
                            }
                        }

                        Button(
                            onClick = {
                                showFullDetails = false
                                onSearchAndAnalyse(situationInput)
                            },
                            enabled = situationInput.isNotBlank() && situationState !is UiState.Loading,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("search_analyse_button")
                        ) {
                            if (situationState is UiState.Loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    when (providerMode) {
                                        AiProviderMode.OFFLINE -> "Searching Local PDFs & 483s..."
                                        AiProviderMode.OPENROUTER -> "Analysing via OpenRouter..."
                                        AiProviderMode.GEMINI -> "Searching Precedents & Analysing..."
                                    }
                                )
                            } else {
                                Icon(
                                    imageVector = when (providerMode) {
                                        AiProviderMode.OFFLINE -> Icons.Filled.WifiOff
                                        AiProviderMode.OPENROUTER -> Icons.Filled.AutoAwesome
                                        AiProviderMode.GEMINI -> Icons.Filled.Search
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    when (providerMode) {
                                        AiProviderMode.OFFLINE -> "Search Offline"
                                        AiProviderMode.OPENROUTER -> "Analyse (OpenRouter)"
                                        AiProviderMode.GEMINI -> "Search & Analyse"
                                    }
                                )
                            }
                        }
                    }
                }
            }

            when (situationState) {
                is UiState.Error -> {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = situationState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = onAnalyseLastOffline,
                                        modifier = Modifier.testTag("situation_analyse_offline_button")
                                    ) {
                                        Text("Analyse Offline")
                                    }
                                    TextButton(
                                        onClick = onViewErrorLog,
                                        modifier = Modifier.testTag("situation_view_error_log_button")
                                    ) {
                                        Text("Error Log")
                                    }
                                }
                            }
                        }
                    }
                }
                is UiState.Success -> {
                    val result = situationState.data
                    item {
                        val (badgeBg, badgeFg) = when (result.regulatoryRiskLevel.uppercase()) {
                            "HIGH" -> DangerCrimsonContainer to DangerCrimson
                            "LOW" -> SafeEmeraldContainer to SafeEmerald
                            else -> CautionAmberContainer to CautionAmber
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                val isOfflineResult = result.rootCauseAndImpact.startsWith("[Offline", ignoreCase = true)
                                val isOpenRouterResult = result.rootCauseAndImpact.startsWith("OpenRouter", ignoreCase = true)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isOfflineResult) "Offline Matches Found:" else "Similar Cases Found:",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (isOfflineResult) {
                                            Text(
                                                text = "Offline PDF & 483 Search",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        } else if (isOpenRouterResult) {
                                            Text(
                                                text = "OpenRouter Free Model",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary
                                            )
                                        }
                                    }
                                    Surface(color = badgeBg, shape = RoundedCornerShape(8.dp)) {
                                        Text(
                                            text = "${result.regulatoryRiskLevel} RISK",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeFg,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                Surface(
                                    color = SafeEmeraldContainer.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        result.similarCases.forEach { caseMatch ->
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = "• ${caseMatch.citationLabel}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = SafeEmerald,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                if (showFullDetails && caseMatch.detail.isNotBlank()) {
                                                    Text(
                                                        text = "  ${caseMatch.detail}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = showFullDetails) {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(
                                                text = "Compliance Impact & Root Cause",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                text = result.rootCauseAndImpact,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (result.immediateCapaSteps.isNotEmpty()) {
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(
                                                    text = "Recommended CAPA Steps",
                                                    style = MaterialTheme.typography.titleSmall
                                                )
                                                result.immediateCapaSteps.forEach { step ->
                                                    Text(
                                                        text = "• $step",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = "Primary Reference: ${result.primaryReference}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showFullDetails = !showFullDetails },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("view_details_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Visibility,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(if (showFullDetails) "Hide Details" else "View Details")
                                    }

                                    FilledTonalButton(
                                        onClick = {
                                            val summary = buildString {
                                                appendLine("Observed Situation: ${result.situationSummary}")
                                                appendLine("Risk Level: ${result.regulatoryRiskLevel}")
                                                appendLine("Reference: ${result.primaryReference}")
                                                appendLine("Impact: ${result.rootCauseAndImpact}")
                                                appendLine("CAPA Steps: ${result.immediateCapaSteps.joinToString("; ")}")
                                            }
                                            onCreateDocumentFromAnalysis(summary)
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("situation_draft_doc_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.EditNote,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Draft SOP/CAPA")
                                    }
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}
