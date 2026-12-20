package com.example.ui.screens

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
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DriveSyncState
import com.example.data.local.WarningLettersSyncState
import com.example.data.model.AiProviderMode
import com.example.data.model.OpenRouterConfigState
import com.example.ui.components.ProviderModeSelector
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.CautionAmberContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer

@Composable
fun SettingsScreen(
    signedInEmail: String?,
    pdfCount: Int,
    fda483Count: Int,
    historyCount: Int,
    lastSyncedLabel: String,
    isSyncing: Boolean,
    errorLogCount: Int,
    providerMode: AiProviderMode,
    openRouterConfig: OpenRouterConfigState,
    driveSyncState: DriveSyncState,
    warningLettersState: WarningLettersSyncState,
    onSelectProviderMode: (AiProviderMode) -> Unit,
    onSaveOpenRouterKey: (String) -> Unit,
    onClearOpenRouterKey: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onRefreshOpenRouterModels: () -> Unit,
    onToggleOpenRouterAutoSwitch: (Boolean) -> Unit,
    onSaveDriveFolder: (String) -> Unit,
    onToggleDriveAutoSync: (Boolean) -> Unit,
    onSyncDriveNow: () -> Unit,
    onToggleWarningWeekly: (Boolean) -> Unit,
    onToggleWarningPharmaOnly: (Boolean) -> Unit,
    onSyncWarningLettersNow: () -> Unit,
    onImportWarningLetterUrl: (String) -> Unit,
    onOpenBankSheet: () -> Unit,
    onSignInClick: () -> Unit,
    onSignOutClick: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenErrorLog: () -> Unit,
    onClearErrorLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    var apiKeyDraft by remember { mutableStateOf("") }
    var revealKey by remember { mutableStateOf(false) }
    var driveFolderDraft by remember(driveSyncState.rootFolderId) { mutableStateOf(driveSyncState.rootFolderId) }
    var warningUrlDraft by remember { mutableStateOf("") }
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
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AccountCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(34.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Google Account & Sync",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = signedInEmail ?: "Not signed in — Offline Mode active",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            text = "Status: $lastSyncedLabel",
                            style = MaterialTheme.typography.labelMedium,
                            color = SafeEmerald
                        )

                        if (signedInEmail == null) {
                            Button(
                                onClick = onSignInClick,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("settings_google_signin_button")
                            ) {
                                Text(stringResource(id = R.string.sign_in_with_google))
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onSyncNow,
                                    enabled = !isSyncing,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("settings_sync_now_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Sync,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (isSyncing) "Syncing..." else "Sync Now")
                                }
                                OutlinedButton(
                                    onClick = onSignOutClick,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("settings_signout_button")
                                ) {
                                    Text(stringResource(id = R.string.sign_out))
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WifiOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Search & Analysis Mode",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = when (providerMode) {
                                AiProviderMode.GEMINI -> "Gemini (Firebase AI Logic) grounded on your local PDF excerpts — no API key needed."
                                AiProviderMode.OPENROUTER -> "OpenRouter free models with live model switching and auto-failover."
                                AiProviderMode.OFFLINE -> "100% Offline PDF & FDA 483 search + local templates (zero internet)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ProviderModeSelector(
                            providerMode = providerMode,
                            openRouterConfig = openRouterConfig,
                            testTagPrefix = "settings",
                            onSelectMode = onSelectProviderMode,
                            onOpenModelPicker = onOpenModelPicker
                        )
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "OpenRouter Free Models",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Key status: ${openRouterConfig.keySourceLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (openRouterConfig.isConfigured) SafeEmerald else CautionAmber
                                )
                            }
                        }

                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = { apiKeyDraft = it.trim() },
                            label = { Text("OpenRouter API Key (sk-or-...)") },
                            placeholder = { Text(if (openRouterConfig.hasUserKey) "Key saved — paste new key to replace" else "Paste key from openrouter.ai/keys") },
                            singleLine = true,
                            visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(
                                    onClick = { revealKey = !revealKey },
                                    modifier = Modifier.testTag("settings_openrouter_toggle_key_visibility")
                                ) {
                                    Icon(
                                        imageVector = if (revealKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (revealKey) "Hide API key" else "Show API key"
                                    )
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_openrouter_key_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (apiKeyDraft.isNotBlank()) {
                                        onSaveOpenRouterKey(apiKeyDraft)
                                        apiKeyDraft = ""
                                    }
                                },
                                enabled = apiKeyDraft.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_openrouter_save_key_button")
                            ) {
                                Text("Save Key")
                            }
                            if (openRouterConfig.hasUserKey) {
                                OutlinedButton(
                                    onClick = onClearOpenRouterKey,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("settings_openrouter_clear_key_button")
                                ) {
                                    Text("Clear")
                                }
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Selected: ${openRouterConfig.selectedModelDisplayName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${openRouterConfig.selectedModelId}\n${openRouterConfig.lastRefreshedLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                openRouterConfig.lastModelUsed?.let { used ->
                                    Text(
                                        text = "Last answered by: $used",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SafeEmerald
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onOpenModelPicker,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("settings_openrouter_choose_model_button")
                                    ) {
                                        Text("Switch Model")
                                    }
                                    OutlinedButton(
                                        onClick = onRefreshOpenRouterModels,
                                        enabled = !openRouterConfig.isRefreshingModels,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("settings_openrouter_refresh_models_button")
                                    ) {
                                        if (openRouterConfig.isRefreshingModels) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.Refresh,
                                                contentDescription = "Refresh free models",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Refresh")
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-switch busy free models",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "Automatically tries another free model on rate limit or timeout.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = openRouterConfig.autoSwitchFreeModels,
                                onCheckedChange = onToggleOpenRouterAutoSwitch,
                                modifier = Modifier.testTag("settings_openrouter_autoswitch_switch")
                            )
                        }

                        Surface(
                            color = CautionAmberContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Free-tier privacy tip: Some OpenRouter free providers may log prompts. Avoid sending confidential batch data — use Offline Search for sensitive SOPs.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudSync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Google Drive Auto-Sync",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = driveSyncState.lastSyncLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (driveSyncState.isConnected) SafeEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        OutlinedTextField(
                            value = driveFolderDraft,
                            onValueChange = { driveFolderDraft = it },
                            label = { Text("Drive Root Folder Link or ID") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_drive_folder_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onSyncDriveNow,
                                enabled = !driveSyncState.isSyncing,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_drive_sync_now_button")
                            ) {
                                if (driveSyncState.isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Syncing...")
                                } else {
                                    Text(if (driveSyncState.isConnected) "Sync Drive Now" else "Connect & Sync")
                                }
                            }
                            if (driveFolderDraft.trim() != driveSyncState.rootFolderId) {
                                OutlinedButton(
                                    onClick = { onSaveDriveFolder(driveFolderDraft) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("settings_drive_save_folder_button")
                                ) {
                                    Text("Save")
                                }
                            }
                        }

                        if (driveSyncState.linkedBankSheetName != null) {
                            Surface(
                                color = SafeEmeraldContainer.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "US FDA Bank Sheet Linked",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SafeEmerald,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = buildString {
                                                append("${driveSyncState.linkedBankSheetName} • ${driveSyncState.indexedGuidelineCount} guideline(s), ${driveSyncState.parsed483PdfCount} FDA 483 PDF(s)")
                                                driveSyncState.syncedAccountEmail?.let { email ->
                                                    append("\nAccount: $email")
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    IconButton(
                                        onClick = onOpenBankSheet,
                                        modifier = Modifier.testTag("settings_open_bank_sheet_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.OpenInNew,
                                            contentDescription = "Open US FDA Bank Sheet",
                                            tint = SafeEmerald
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-sync guidelines & 483 PDFs",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "Checks Drive on app open and every 6 hours in the background.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = driveSyncState.autoSyncEnabled,
                                onCheckedChange = onToggleDriveAutoSync,
                                modifier = Modifier.testTag("settings_drive_autosync_switch")
                            )
                        }

                        driveSyncState.lastError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = CautionAmber
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "FDA Warning Letters (Weekly Sync)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = warningLettersState.lastSyncLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (warningLettersState.trackedLetterCount > 0) SafeEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            text = "Reads fda.gov Warning Letters and appends all 11 columns directly into the SAME main 483 sheet tab of your linked US FDA Bank Google Sheet (${warningLettersState.trackedLetterCount} letter(s) tracked).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = warningUrlDraft,
                            onValueChange = { warningUrlDraft = it },
                            label = { Text("Single FDA Warning Letter Link (optional)") },
                            placeholder = { Text("https://www.fda.gov/.../warning-letters/...") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_warning_url_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onSyncWarningLettersNow,
                                enabled = !warningLettersState.isSyncing,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_warning_letters_sync_now_button")
                            ) {
                                if (warningLettersState.isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Syncing...")
                                } else {
                                    Text("Sync Weekly Now")
                                }
                            }
                            if (warningUrlDraft.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        val url = warningUrlDraft.trim()
                                        warningUrlDraft = ""
                                        onImportWarningLetterUrl(url)
                                    },
                                    enabled = !warningLettersState.isSyncing,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("settings_warning_url_import_button")
                                ) {
                                    Text("Import Link")
                                }
                            }
                        }

                        if (warningLettersState.isSyncing && warningLettersState.progressText.isNotBlank()) {
                            Text(
                                text = warningLettersState.progressText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Weekly auto-sync (every 7 days)",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "Checks fda.gov automatically in the background once a week.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = warningLettersState.weeklyEnabled,
                                onCheckedChange = onToggleWarningWeekly,
                                modifier = Modifier.testTag("settings_warning_letters_weekly_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Pharma / CDER / CGMP only",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "Filters out unrelated food, tobacco, and cosmetic letters.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = warningLettersState.pharmaOnly,
                                onCheckedChange = onToggleWarningPharmaOnly,
                                modifier = Modifier.testTag("settings_warning_letters_pharma_switch")
                            )
                        }

                        warningLettersState.lastError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Storage,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "On-Device Storage (SQLite)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        StatLine("Offline PDF Library", "$pdfCount files")
                        StatLine("US FDA 483 Records", "$fda483Count records")
                        StatLine("Saved Compliance History", "$historyCount entries")
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Security Design",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }

                        listOf(
                            "Access only selected PDFs from Phone or Drive",
                            "No automatic background uploads",
                            "Protected AI Logic & App Check attestation",
                            "User approval for every export or sync action",
                            "Data stays on your device unless you sync"
                        ).forEach { guarantee ->
                            Surface(
                                color = SafeEmeraldContainer.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = SafeEmerald,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = guarantee,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BugReport,
                                contentDescription = null,
                                tint = if (errorLogCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Diagnostic Error Log",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "$errorLogCount recorded event${if (errorLogCount == 1) "" else "s"} on this device",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onOpenErrorLog,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_view_error_log_button")
                            ) {
                                Text("View & Copy Log")
                            }
                            if (errorLogCount > 0) {
                                OutlinedButton(
                                    onClick = onClearErrorLogs,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("settings_clear_error_log_button")
                                ) {
                                    Text("Clear")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
    }
}
