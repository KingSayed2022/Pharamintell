package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.data.model.ComplianceQaMessage
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.PdfDocumentEntity
import com.example.ui.components.ProviderModeSelector

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskQuestionScreen(
    messages: List<ComplianceQaMessage>,
    isLoading: Boolean,
    errorMessage: String?,
    selectedPdfs: List<PdfDocumentEntity>,
    providerMode: AiProviderMode,
    openRouterConfig: OpenRouterConfigState,
    onSelectProviderMode: (AiProviderMode) -> Unit,
    onOpenModelPicker: () -> Unit,
    onAskQuestion: (String) -> Unit,
    onSearchLastOffline: () -> Unit,
    onManagePdfs: () -> Unit,
    onDraftDocumentFromAnswer: (String) -> Unit,
    onViewErrorLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val offlineSearchMode = providerMode == AiProviderMode.OFFLINE
    var questionInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ProviderModeSelector(
                providerMode = providerMode,
                openRouterConfig = openRouterConfig,
                testTagPrefix = "qa",
                onSelectMode = onSelectProviderMode,
                onOpenModelPicker = onOpenModelPicker
            )

            Surface(
                color = if (offlineSearchMode) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PictureAsPdf,
                            contentDescription = null,
                            tint = if (offlineSearchMode) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = when {
                                offlineSearchMode && selectedPdfs.isEmpty() ->
                                    "Offline Search: Local FDA 483s (0 PDFs attached, No Internet)"
                                offlineSearchMode ->
                                    "Offline Search: ${selectedPdfs.size} PDF${if (selectedPdfs.size > 1) "s" else ""} + FDA 483s (No Internet)"
                                selectedPdfs.isEmpty() ->
                                    "Grounding: FDA 483s + cGMP Guidelines (0 PDFs attached)"
                                else ->
                                    "Grounding: ${selectedPdfs.size} PDF${if (selectedPdfs.size > 1) "s" else ""} (Smart Index) + FDA 483s"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (offlineSearchMode) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    }
                    TextButton(
                        onClick = onManagePdfs,
                        modifier = Modifier.testTag("qa_manage_pdfs_button")
                    ) {
                        Text("My PDFs")
                    }
                }
            }

            if (messages.size <= 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "Explain data integrity requirements with example.",
                        "What does 21 CFR 211.192 require for OOS?",
                        "ALCOA+ rules for batch manufacturing records"
                    ).forEach { prompt ->
                        AssistChip(
                            onClick = { onAskQuestion(prompt) },
                            label = { Text(prompt, style = MaterialTheme.typography.bodySmall) }
                        )
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    if (msg.isFromUser) {
                        UserQuestionBubble(text = msg.questionOrText)
                    } else {
                        StructuredAnswerCard(
                            message = msg,
                            onCreateDoc = {
                                val combined = buildString {
                                    appendLine(msg.questionOrText)
                                    if (msg.reference.isNotBlank()) appendLine("\nReference: ${msg.reference}")
                                    if (msg.example.isNotBlank()) appendLine("Example: ${msg.example}")
                                    if (msg.source.isNotBlank()) appendLine("Source: ${msg.source}")
                                }
                                onDraftDocumentFromAnswer(combined)
                            }
                        )
                    }
                }

                if (isLoading) {
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(
                                    text = when (providerMode) {
                                        AiProviderMode.OFFLINE -> "Searching local PDFs & 483 records..."
                                        AiProviderMode.OPENROUTER -> "Querying OpenRouter free model..."
                                        AiProviderMode.GEMINI -> "Searching PDFs & regulatory citations..."
                                    },
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = onSearchLastOffline,
                                enabled = !isLoading,
                                modifier = Modifier.testTag("qa_search_offline_button")
                            ) {
                                Text("Search Offline")
                            }
                            TextButton(
                                onClick = onViewErrorLog,
                                modifier = Modifier.testTag("qa_view_error_log_button")
                            ) {
                                Text("Error Log")
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = questionInput,
                    onValueChange = { questionInput = it.take(400) },
                    placeholder = { Text("Ask another question...") },
                    maxLines = 3,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ask_question_input")
                )
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(54.dp)
                ) {
                    IconButton(
                        onClick = {
                            val text = questionInput.trim()
                            if (text.isNotEmpty() && !isLoading) {
                                questionInput = ""
                                onAskQuestion(text)
                            }
                        },
                        enabled = questionInput.isNotBlank() && !isLoading,
                        modifier = Modifier.testTag("ask_question_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send question",
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UserQuestionBubble(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(0.86f)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(14.dp)
            )
        }
    }
}

@Composable
private fun StructuredAnswerCard(
    message: ComplianceQaMessage,
    onCreateDoc: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val isOfflineResult = message.source.startsWith("Offline", ignoreCase = true)
            val isOpenRouterResult = message.source.startsWith("OpenRouter", ignoreCase = true)
            val badgeTint = when {
                isOfflineResult -> MaterialTheme.colorScheme.secondary
                isOpenRouterResult -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary
            }
            val badgeIcon = when {
                isOfflineResult -> Icons.Filled.WifiOff
                isOpenRouterResult -> Icons.Filled.AutoAwesome
                else -> Icons.Filled.VerifiedUser
            }
            val badgeLabel = when {
                isOfflineResult -> "Offline Search Result"
                isOpenRouterResult -> "OpenRouter Free Answer"
                else -> "GMPilot Answer"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = badgeIcon,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = badgeTint
                )
            }

            Text(
                text = message.questionOrText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (message.reference.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Reference:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = message.reference,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (message.example.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Example:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = message.example,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Source: ${message.source.ifBlank { "cGMP Guidance" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TextButton(
                    onClick = onCreateDoc,
                    modifier = Modifier.testTag("answer_draft_doc_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.EditNote,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Draft / PDF")
                }
            }
        }
    }
}
