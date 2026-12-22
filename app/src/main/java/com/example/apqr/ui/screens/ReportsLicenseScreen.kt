package com.example.apqr.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LaptopWindows
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.LicensePlan
import com.example.apqr.domain.LicenseState
import com.example.apqr.domain.ReportTemplateConfig
import com.example.apqr.ui.components.PqSectionCard
import com.example.apqr.ui.components.PqStatusPill
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont

@Composable
fun ReportsLicenseScreen(
    dataset: ApqrDataset,
    licenseState: LicenseState,
    onSaveTemplate: (ReportTemplateConfig) -> Unit,
    onExportPdf: () -> Unit,
    onActivateKey: (String, String) -> Unit,
    onToggleSimulatedExpired: (Boolean) -> Unit,
    onExportOfflineRequest: () -> String,
    onResetSampleData: () -> Unit
) {
    val cfg = dataset.templateConfig
    var company by remember(cfg) { mutableStateOf(cfg.companyName) }
    var docNo by remember(cfg) { mutableStateOf(cfg.documentNo) }
    var revNo by remember(cfg) { mutableStateOf(cfg.revisionNo) }
    var sopRef by remember(cfg) { mutableStateOf(cfg.sopReference) }
    var conclusion by remember(cfg) { mutableStateOf(cfg.executiveConclusion) }

    var licenseKeyInput by remember { mutableStateOf("") }
    var orgInput by remember(licenseState.licensedOrg) { mutableStateOf(licenseState.licensedOrg) }
    var offlineReqText by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        // Pre-Approved Report Template Builder
        item {
            PqSectionCard(
                title = "Pre-Approved APQR Report Template",
                subtitle = "Customize controlled corporate headers and export print-ready 3-page PDF"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = company, onValueChange = { company = it }, label = { Text("Company Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = docNo, onValueChange = { docNo = it }, label = { Text("Document No") }, singleLine = true, modifier = Modifier.weight(1.3f))
                        OutlinedTextField(value = revNo, onValueChange = { revNo = it }, label = { Text("Rev") }, singleLine = true, modifier = Modifier.weight(0.7f))
                    }
                    OutlinedTextField(value = sopRef, onValueChange = { sopRef = it }, label = { Text("SOP Reference") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = conclusion, onValueChange = { conclusion = it }, label = { Text("Executive State-of-Control Conclusion") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                onSaveTemplate(cfg.copy(companyName = company, documentNo = docNo, revisionNo = revNo, sopReference = sopRef, executiveConclusion = conclusion))
                            },
                            enabled = !licenseState.isReadOnly,
                            modifier = Modifier.weight(1f).testTag("save_template_btn")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save")
                        }
                        Button(
                            onClick = onExportPdf,
                            enabled = !licenseState.isReadOnly,
                            colors = ButtonDefaults.buttonColors(containerColor = PqColors.ClinicalNavy),
                            modifier = Modifier.weight(1.2f).testTag("generate_pdf_btn")
                        ) {
                            Icon(Icons.Filled.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export PDF")
                        }
                    }
                }
            }
        }

        // Licensing & 15-Day Hardware-Bound Trial Preview
        item {
            val isExp = licenseState.isExpired()
            val daysLeft = licenseState.daysRemaining()
            PqSectionCard(
                title = "Licensing & Hardware Binding (Preview)",
                subtitle = "Demonstrates 15-day one-shot trial, 2-year & perpetual forever keys",
                trailing = {
                    Icon(
                        Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = if (isExp) PqColors.FailCrimson else PqColors.PassEmerald
                    )
                }
            ) {
                Surface(
                    color = if (isExp) PqColors.FailCrimsonTint else PqColors.PorcelainCanvas,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (isExp) PqColors.FailCrimsonBorder else PqColors.CrispBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(licenseState.plan.label, style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy)
                            val badgeText = when {
                                isExp -> "EXPIRED (Read-Only)"
                                licenseState.plan == LicensePlan.PERPETUAL_FOREVER -> "FOREVER ACTIVE"
                                daysLeft != null -> "$daysLeft Days Left"
                                else -> "Active"
                            }
                            PqStatusPill(
                                text = badgeText,
                                fg = if (isExp) PqColors.FailCrimson else PqColors.PassEmerald,
                                bg = if (isExp) PqColors.FailCrimsonTint else PqColors.PassEmeraldTint
                            )
                        }
                        Text("MachineID: ${licenseState.machineId}", fontFamily = PqMonoFont, style = MaterialTheme.typography.labelSmall, color = PqColors.InkSecondary)
                        Text("One-shot trial consumed on this device: ${if (licenseState.trialConsumedOnDevice) "YES (non-resettable)" else "No"}", style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(value = orgInput, onValueChange = { orgInput = it }, label = { Text("Organization Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = licenseKeyInput,
                    onValueChange = { licenseKeyInput = it },
                    label = { Text("Demo Key (PQ2Y-123456 or PQFV-123456)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("license_key_input")
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onActivateKey(licenseKeyInput, orgInput) },
                        modifier = Modifier.weight(1f).testTag("activate_license_btn")
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Activate")
                    }
                    OutlinedButton(
                        onClick = { offlineReqText = onExportOfflineRequest() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Offline .pqreq")
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { onActivateKey("PQ2Y-DEMO-2026", orgInput) }) {
                        Text("Test 2-Yr Key")
                    }
                    TextButton(onClick = { onActivateKey("PQFV-DEMO-EVER", orgInput) }) {
                        Text("Test Forever Key")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Simulate Day-16 Expired (Read-Only)", style = MaterialTheme.typography.bodySmall, color = PqColors.InkSecondary)
                    Switch(
                        checked = licenseState.simulatedExpired,
                        onCheckedChange = onToggleSimulatedExpired
                    )
                }
            }
        }

        // Windows 7 Ultimate Testing Note
        item {
            PqSectionCard(
                title = "Windows 7 Ultimate Compatibility Note",
                trailing = { Icon(Icons.Filled.LaptopWindows, contentDescription = null, tint = PqColors.AnalyticalTeal) }
            ) {
                Text(
                    text = "For your Windows 7 SP1 Ultimate desktop: .NET 8 does not run on Windows 7. When building the real Windows .exe in your PharmaQlines GitHub repo, target .NET Framework 4.8 (WPF) so the same installer works natively on Windows 7 SP1, Windows 10, and Windows 11. Today you can test this interactive build directly inside your browser right here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PqColors.InkSecondary
                )
            }
        }

        // Audit Trail (ALCOA+)
        item {
            PqSectionCard(
                title = "ALCOA+ Audit Trail (${dataset.auditLogs.size})",
                subtitle = "Immutable timestamped log of imports, edits, specs, licenses & exports",
                trailing = {
                    TextButton(onClick = onResetSampleData) {
                        Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("Reset")
                    }
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    dataset.auditLogs.take(10).forEach { log ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PqColors.PorcelainCanvas, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(log.action, fontFamily = PqMonoFont, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall, color = PqColors.AnalyticalTeal)
                                Text(log.timestampUtc, style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                            }
                            Text("${log.entity} — ${log.details}", style = MaterialTheme.typography.bodySmall, color = PqColors.InkPrimary)
                            Text("Reason: ${log.reason}" + if (log.sha256Ref.isNotEmpty()) " • SHA:${log.sha256Ref}" else "", style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    offlineReqText?.let { req ->
        AlertDialog(
            onDismissRequest = { offlineReqText = null },
            title = { Text("Offline Activation Request (.pqreq)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Upload this payload to the PharmaQlines licensing website from an internet-connected PC to receive a signed .pqlic file for air-gapped GMP workstations.", style = MaterialTheme.typography.bodySmall)
                    Surface(color = PqColors.PorcelainCanvas, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, PqColors.CrispBorder)) {
                        Text(req, fontFamily = PqMonoFont, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
                    }
                }
            },
            confirmButton = { Button(onClick = { offlineReqText = null }) { Text("Close") } }
        )
    }
}
