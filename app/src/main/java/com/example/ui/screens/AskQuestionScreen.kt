package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AiProviderMode
import com.example.data.model.ComplianceQaMessage
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.PdfDocumentEntity
import com.example.ui.components.ProviderModeSelector

private enum class AnswerOutputTab {
    GUIDELINES,
    FDA_483
}

private const val DEFAULT_FONT_SIZE_SP = 16f
private const val MIN_FONT_SIZE_SP = 13f
private const val MAX_FONT_SIZE_SP = 28f
private const val FONT_STEP_SP = 2f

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
    var outputFontSizeSp by rememberSaveable { mutableFloatStateOf(DEFAULT_FONT_SIZE_SP) }
    var expandedMessageId by rememberSaveable { mutableStateOf<String?>(null) }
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
                        val msgIdx = messages.indexOfFirst { it.id == msg.id }
                        val resolvedQuery = msg.userQuery.ifBlank {
                            if (msgIdx > 0 && messages[msgIdx - 1].isFromUser) messages[msgIdx - 1].questionOrText else ""
                        }
                        StructuredAnswerCard(
                            message = msg,
                            highlightQuery = resolvedQuery,
                            fontSizeSp = outputFontSizeSp,
                            isExpanded = false,
                            onDecreaseFont = {
                                outputFontSizeSp = (outputFontSizeSp - FONT_STEP_SP).coerceAtLeast(MIN_FONT_SIZE_SP)
                            },
                            onIncreaseFont = {
                                outputFontSizeSp = (outputFontSizeSp + FONT_STEP_SP).coerceAtMost(MAX_FONT_SIZE_SP)
                            },
                            onToggleExpand = { expandedMessageId = msg.id },
                            onCreateDoc = { selectedTab ->
                                onDraftDocumentFromAnswer(buildDraftText(msg, selectedTab))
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

    val expandedMessage = messages.firstOrNull { it.id == expandedMessageId }
    if (expandedMessage != null) {
        val msgIdx = messages.indexOfFirst { it.id == expandedMessage.id }
        val resolvedQuery = expandedMessage.userQuery.ifBlank {
            if (msgIdx > 0 && messages[msgIdx - 1].isFromUser) messages[msgIdx - 1].questionOrText else ""
        }
        Dialog(
            onDismissRequest = { expandedMessageId = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(12.dp)
            ) {
                StructuredAnswerCard(
                    message = expandedMessage,
                    highlightQuery = resolvedQuery,
                    fontSizeSp = outputFontSizeSp,
                    isExpanded = true,
                    onDecreaseFont = {
                        outputFontSizeSp = (outputFontSizeSp - FONT_STEP_SP).coerceAtLeast(MIN_FONT_SIZE_SP)
                    },
                    onIncreaseFont = {
                        outputFontSizeSp = (outputFontSizeSp + FONT_STEP_SP).coerceAtMost(MAX_FONT_SIZE_SP)
                    },
                    onToggleExpand = { expandedMessageId = null },
                    onCreateDoc = { selectedTab ->
                        expandedMessageId = null
                        onDraftDocumentFromAnswer(buildDraftText(expandedMessage, selectedTab))
                    },
                    modifier = Modifier.fillMaxSize()
                )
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
    highlightQuery: String,
    fontSizeSp: Float,
    isExpanded: Boolean,
    onDecreaseFont: () -> Unit,
    onIncreaseFont: () -> Unit,
    onToggleExpand: () -> Unit,
    onCreateDoc: (AnswerOutputTab) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable(message.id) { mutableStateOf(AnswerOutputTab.GUIDELINES) }
    val scrollState = rememberScrollState()

    val isGuidelineTab = selectedTab == AnswerOutputTab.GUIDELINES
    val activeBody = if (isGuidelineTab) {
        message.guidelinesAnswer.ifBlank { message.questionOrText }
    } else {
        message.fda483Answer.ifBlank {
            "No separate FDA 483 observations were returned for this query. Try syncing your US FDA 483 PDFs from Drive or asking with specific keywords (e.g., audit trail, OOS, sterility)."
        }
    }
    val activeRef = if (isGuidelineTab) {
        message.guidelinesReference.ifBlank { message.reference }
    } else {
        message.fda483Reference
    }
    val activeExample = if (isGuidelineTab) {
        message.guidelinesExample.ifBlank { message.example }
    } else {
        message.fda483Example
    }
    val activeSource = if (isGuidelineTab) {
        message.guidelinesSource.ifBlank { message.source }
    } else {
        message.fda483Source.ifBlank { "US FDA 483 Database" }
    }

    val isOfflineResult = activeSource.startsWith("Offline", ignoreCase = true)
    val isOpenRouterResult = activeSource.startsWith("OpenRouter", ignoreCase = true)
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
        isOfflineResult -> "Offline Result"
        isOpenRouterResult -> "OpenRouter AI"
        else -> "GMPilot Answer"
    }

    val bodyFontSize = fontSizeSp.sp
    val bodyLineHeight = (fontSizeSp * 1.48f).sp
    val labelFontSize = (fontSizeSp * 0.88f).coerceAtLeast(13f).sp
    val highlightColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 3.dp else 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .let { if (isExpanded) it.fillMaxSize() else it }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top bar: Provider badge + A- / A+ / Expand-Collapse arrow on top right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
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
                        color = badgeTint,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(
                        onClick = onDecreaseFont,
                        enabled = fontSizeSp > MIN_FONT_SIZE_SP,
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier
                            .widthIn(min = 48.dp)
                            .height(48.dp)
                            .testTag("qa_font_decrease_button")
                    ) {
                        Text(
                            text = "A-",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TextButton(
                        onClick = onIncreaseFont,
                        enabled = fontSizeSp < MAX_FONT_SIZE_SP,
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier
                            .widthIn(min = 48.dp)
                            .height(48.dp)
                            .testTag("qa_font_increase_button")
                    ) {
                        Text(
                            text = "A+",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(if (isExpanded) "qa_collapse_answer_button" else "qa_expand_answer_button")
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                            contentDescription = if (isExpanded) "Collapse output window" else "Expand output window",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Two dedicated switcher buttons: Guidelines vs 483
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val gSelected = selectedTab == AnswerOutputTab.GUIDELINES
                val fSelected = selectedTab == AnswerOutputTab.FDA_483

                if (gSelected) {
                    Button(
                        onClick = { selectedTab = AnswerOutputTab.GUIDELINES },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("qa_tab_guidelines_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Guidelines", fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { selectedTab = AnswerOutputTab.GUIDELINES },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("qa_tab_guidelines_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Guidelines")
                    }
                }

                if (fSelected) {
                    Button(
                        onClick = { selectedTab = AnswerOutputTab.FDA_483 },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("qa_tab_483_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FactCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("483", fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { selectedTab = AnswerOutputTab.FDA_483 },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("qa_tab_483_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FactCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("483")
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Scrollable output body with visible vertical scrollbar & bold user keywords
            val bodyModifier = if (isExpanded) {
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp, max = 290.dp)
            }

            Column(
                modifier = bodyModifier
                    .verticalScrollbar(
                        state = scrollState,
                        thumbColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    )
                    .verticalScroll(scrollState)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val paragraphs = remember(activeBody) {
                    activeBody
                        .replace("\r\n", "\n")
                        .split(Regex("\n{2,}"))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    paragraphs.forEach { para ->
                        Text(
                            text = buildHighlightedText(
                                text = para,
                                query = highlightQuery,
                                highlightColor = highlightColor
                            ),
                            fontSize = bodyFontSize,
                            lineHeight = bodyLineHeight,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (activeRef.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (isGuidelineTab) "Guideline Reference" else "FDA 483 Citation / Obs #",
                                fontSize = labelFontSize,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = buildHighlightedText(activeRef, highlightQuery, highlightColor),
                                fontSize = (fontSizeSp * 0.92f).coerceAtLeast(13f).sp,
                                lineHeight = (fontSizeSp * 1.38f).sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (activeExample.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (isGuidelineTab) "Practical Example" else "Preventive Control / CAPA",
                                fontSize = labelFontSize,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = buildHighlightedText(activeExample, highlightQuery, highlightColor),
                                fontSize = (fontSizeSp * 0.92f).coerceAtLeast(13f).sp,
                                lineHeight = (fontSizeSp * 1.38f).sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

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
                        text = "Source: ${activeSource.ifBlank { "cGMP Guidance" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TextButton(
                    onClick = { onCreateDoc(selectedTab) },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("answer_draft_doc_button")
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

private fun buildDraftText(msg: ComplianceQaMessage, selectedTab: AnswerOutputTab): String = buildString {
    if (selectedTab == AnswerOutputTab.GUIDELINES) {
        appendLine("=== GUIDELINES ===")
        appendLine(msg.guidelinesAnswer.ifBlank { msg.questionOrText })
        val ref = msg.guidelinesReference.ifBlank { msg.reference }
        val ex = msg.guidelinesExample.ifBlank { msg.example }
        val src = msg.guidelinesSource.ifBlank { msg.source }
        if (ref.isNotBlank()) appendLine("\nReference: $ref")
        if (ex.isNotBlank()) appendLine("Example: $ex")
        if (src.isNotBlank()) appendLine("Source: $src")
    } else {
        appendLine("=== FDA 483 OBSERVATIONS ===")
        appendLine(msg.fda483Answer)
        if (msg.fda483Reference.isNotBlank()) appendLine("\nCitation: ${msg.fda483Reference}")
        if (msg.fda483Example.isNotBlank()) appendLine("CAPA: ${msg.fda483Example}")
        if (msg.fda483Source.isNotBlank()) appendLine("Source: ${msg.fda483Source}")
    }
}

private fun buildHighlightedText(
    text: String,
    query: String,
    highlightColor: Color
): AnnotatedString {
    val keywords = extractHighlightKeywords(query)
    if (keywords.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    val pattern = keywords.joinToString("|") { Regex.escape(it) }
    val regex = Regex("(?i)\\b(?:$pattern)\\b")
    val matches = regex.findAll(text).toList()
    if (matches.isEmpty()) return AnnotatedString(text)

    return buildAnnotatedString {
        append(text)
        matches.forEach { match ->
            addStyle(
                style = SpanStyle(
                    fontWeight = FontWeight.Bold,
                    color = highlightColor
                ),
                start = match.range.first,
                end = match.range.last + 1
            )
        }
    }
}

private fun extractHighlightKeywords(query: String): List<String> =
    query.lowercase()
        .split(Regex("[^a-z0-9+]+"))
        .filter { it.length >= 3 && it !in HIGHLIGHT_STOP_WORDS }
        .distinct()
        .sortedByDescending { it.length }
        .take(12)

private fun Modifier.verticalScrollbar(
    state: ScrollState,
    thumbColor: Color,
    trackColor: Color
): Modifier = drawWithContent {
    drawContent()
    val maxScroll = state.maxValue
    if (maxScroll <= 0) return@drawWithContent

    val barWidth = 4.dp.toPx()
    val x = size.width - barWidth
    val viewHeight = size.height
    val contentHeight = viewHeight + maxScroll
    val thumbHeight = ((viewHeight / contentHeight) * viewHeight).coerceIn(28.dp.toPx(), viewHeight)
    val scrollableTrack = (viewHeight - thumbHeight).coerceAtLeast(1f)
    val thumbTop = (state.value.toFloat() / maxScroll.toFloat()) * scrollableTrack

    drawRoundRect(
        color = trackColor,
        topLeft = Offset(x, 0f),
        size = Size(barWidth, viewHeight),
        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
    )
    drawRoundRect(
        color = thumbColor,
        topLeft = Offset(x, thumbTop),
        size = Size(barWidth, thumbHeight),
        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
    )
}

private val HIGHLIGHT_STOP_WORDS = setOf(
    "the", "and", "for", "with", "what", "when", "where", "why", "how", "who",
    "are", "was", "were", "have", "has", "had", "does", "did", "can", "could",
    "will", "would", "should", "may", "might", "that", "this", "these", "those",
    "from", "into", "about", "explain", "tell", "give", "show", "example",
    "require", "requires", "required", "please", "need", "your", "our", "all"
)
