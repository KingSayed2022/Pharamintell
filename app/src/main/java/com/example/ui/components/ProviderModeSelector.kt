package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AiProviderMode
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.OpenRouterModelInfo

@Composable
fun ProviderModeSelector(
    providerMode: AiProviderMode,
    openRouterConfig: OpenRouterConfigState,
    testTagPrefix: String,
    onSelectMode: (AiProviderMode) -> Unit,
    onOpenModelPicker: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = providerMode == AiProviderMode.GEMINI,
                onClick = { onSelectMode(AiProviderMode.GEMINI) },
                label = { Text(AiProviderMode.GEMINI.shortLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.CloudDone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                modifier = Modifier.testTag("${testTagPrefix}_mode_gemini_chip")
            )
            FilterChip(
                selected = providerMode == AiProviderMode.OPENROUTER,
                onClick = { onSelectMode(AiProviderMode.OPENROUTER) },
                label = { Text(AiProviderMode.OPENROUTER.shortLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                modifier = Modifier.testTag("${testTagPrefix}_mode_openrouter_chip")
            )
            FilterChip(
                selected = providerMode == AiProviderMode.OFFLINE,
                onClick = { onSelectMode(AiProviderMode.OFFLINE) },
                label = { Text(AiProviderMode.OFFLINE.shortLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.WifiOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                modifier = Modifier.testTag("${testTagPrefix}_mode_offline_chip")
            )
        }

        if (providerMode == AiProviderMode.OPENROUTER) {
            Surface(
                color = if (openRouterConfig.isConfigured) {
                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (openRouterConfig.isConfigured) {
                                "Model: ${openRouterConfig.selectedModelDisplayName}"
                            } else {
                                "OpenRouter API key needed"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (openRouterConfig.isConfigured) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                        if (openRouterConfig.isConfigured && openRouterConfig.autoSwitchFreeModels) {
                            Text(
                                text = "Auto-switch ON if a free model is busy",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                    TextButton(
                        onClick = onOpenModelPicker,
                        modifier = Modifier.testTag("${testTagPrefix}_switch_model_button")
                    ) {
                        Text(if (openRouterConfig.isConfigured) "Switch" else "Setup")
                    }
                }
            }
        }
    }
}

@Composable
fun OpenRouterModelPickerDialog(
    models: List<OpenRouterModelInfo>,
    selectedModelId: String,
    isRefreshing: Boolean,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) models
        else models.filter { it.displayName.lowercase().contains(clean) || it.id.lowercase().contains(clean) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose Free Model") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter free models...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("openrouter_model_search_input")
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    items(filtered, key = { it.id }) { model ->
                        val selected = model.id == selectedModelId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectModel(model.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (model.contextLength > 0) {
                                        "${model.id} • ${model.contextLength / 1000}k ctx"
                                    } else {
                                        model.id
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onRefreshModels,
                enabled = !isRefreshing,
                modifier = Modifier.testTag("openrouter_dialog_refresh_button")
            ) {
                Text(if (isRefreshing) "Refreshing..." else "Refresh List")
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("openrouter_dialog_close_button")
            ) {
                Text("Close")
            }
        }
    )
}
