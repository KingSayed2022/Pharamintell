package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AiProviderMode
import com.example.data.model.DocumentDraftType
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.OpenRouterConfigState
import com.example.ui.components.ProviderModeSelector
import com.example.ui.theme.SheetsEmerald
import com.example.ui.theme.SheetsEmeraldContainer
import com.example.ui.viewmodel.UiState

@Composable
fun CreateDocumentScreen(
    pendingTopic: String,
    draftState: UiState<DraftedDocumentResult>,
    providerMode: AiProviderMode,
    openRouterConfig: OpenRouterConfigState,
    onSelectProviderMode: (AiProviderMode) -> Unit,
    onOpenModelPicker: () -> Unit,
    onGenerateDocument: (DocumentDraftType, String) -> Unit,
    onGenerateLastOffline: () -> Unit,
    onSharePdf: (DraftedDocumentResult) -> Unit,
    getDraftPdfBytes: (DraftedDocumentResult) -> ByteArray,
    onSaveFeedback: (String) -> Unit,
    onViewErrorLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var topicInput by remember { mutableStateOf(pendingTopic) }
    var selectedType by remember { mutableStateOf(DocumentDraftType.SOP) }

    LaunchedEffect(pendingTopic) {
        if (pendingTopic.isNotBlank()) {
            topicInput = pendingTopic
        }
    }

    val currentDraft = (draftState as? UiState.Success)?.data
    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val draft = currentDraft
        if (uri != null && draft != null) {
            runCatching {
                val bytes = getDraftPdfBytes(draft)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                } ?: error("Cannot write to selected location")
            }.onSuccess {
                onSaveFeedback("Saved ${draft.docNumber}.pdf")
            }.onFailure {
                onSaveFeedback(it.localizedMessage ?: "Failed to save PDF")
            }
        }
    }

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
                    testTagPrefix = "doc",
                    onSelectMode = onSelectProviderMode,
                    onOpenModelPicker = onOpenModelPicker
                )
            }

            item {
                Text(
                    text = "Choose an option:",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DocumentOptionCard(
                        title = "Draft SOP",
                        subtitle = "(Optional) Standard Operating Procedure with 21 CFR & ALCOA+ controls",
                        icon = Icons.Filled.Description,
                        iconBg = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.primary,
                        selected = selectedType == DocumentDraftType.SOP,
                        onClick = { selectedType = DocumentDraftType.SOP },
                        modifier = Modifier.testTag("option_draft_sop")
                    )
                    DocumentOptionCard(
                        title = "Draft Protocol",
                        subtitle = "(Optional) Qualification / Validation / CAPA Effectiveness Protocol",
                        icon = Icons.Filled.Assignment,
                        iconBg = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.secondary,
                        selected = selectedType == DocumentDraftType.PROTOCOL,
                        onClick = { selectedType = DocumentDraftType.PROTOCOL },
                        modifier = Modifier.testTag("option_draft_protocol")
                    )
                    DocumentOptionCard(
                        title = "Export Answer as PDF",
                        subtitle = "Clean QA compliance briefing sheet ready for audit binder",
                        icon = Icons.Filled.PictureAsPdf,
                        iconBg = SheetsEmeraldContainer,
                        iconTint = SheetsEmerald,
                        selected = selectedType == DocumentDraftType.ANSWER_PDF,
                        onClick = { selectedType = DocumentDraftType.ANSWER_PDF },
                        modifier = Modifier.testTag("option_export_pdf")
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = topicInput,
                    onValueChange = { topicInput = it.take(1500) },
                    label = { Text("Topic, QA Answer, or Deviation Context") },
                    placeholder = { Text("e.g. Electronic Audit Trail Review for HPLC & BMR Signatures") },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("document_topic_input")
                )
            }

            item {
                Button(
                    onClick = { onGenerateDocument(selectedType, topicInput) },
                    enabled = topicInput.isNotBlank() && draftState !is UiState.Loading,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("generate_document_button")
                ) {
                    if (draftState is UiState.Loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            when (providerMode) {
                                AiProviderMode.OFFLINE -> "Preparing Offline ${selectedType.label}..."
                                AiProviderMode.OPENROUTER -> "Drafting via OpenRouter..."
                                AiProviderMode.GEMINI -> "Generating ${selectedType.label}..."
                            }
                        )
                    } else {
                        Icon(
                            imageVector = if (providerMode == AiProviderMode.OFFLINE) {
                                Icons.Filled.WifiOff
                            } else {
                                Icons.Filled.AutoAwesome
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            when (providerMode) {
                                AiProviderMode.OFFLINE -> "Generate Offline Template"
                                AiProviderMode.OPENROUTER -> "Generate (OpenRouter)"
                                AiProviderMode.GEMINI -> "Generate"
                            }
                        )
                    }
                }
            }

            when (draftState) {
                is UiState.Error -> {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = draftState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = onGenerateLastOffline,
                                        modifier = Modifier.testTag("doc_generate_offline_button")
                                    ) {
                                        Text("Offline Template")
                                    }
                                    TextButton(
                                        onClick = onViewErrorLog,
                                        modifier = Modifier.testTag("doc_view_error_log_button")
                                    ) {
                                        Text("Error Log")
                                    }
                                }
                            }
                        }
                    }
                }

                is UiState.Success -> {
                    val draft = draftState.data
                    item {
                        ElevatedCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = draft.docNumber,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                    Text(
                                        text = draft.docType.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Text(
                                    text = draft.title,
                                    style = MaterialTheme.typography.titleLarge
                                )

                                draft.sections.forEach { (heading, body) ->
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = heading,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = body,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            val safeName = draft.docNumber.replace(Regex("[^A-Za-z0-9._-]"), "_")
                                            createPdfLauncher.launch("${safeName}.pdf")
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("save_pdf_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Save PDF")
                                    }

                                    OutlinedButton(
                                        onClick = { onSharePdf(draft) },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("share_pdf_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Share,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Share PDF")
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

@Composable
private fun DocumentOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        border = if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = iconBg,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
