package com.example.apqr.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.QmsEventType
import com.example.apqr.domain.QmsSeverity
import com.example.apqr.ui.components.PqSectionCard
import com.example.apqr.ui.components.PqStatusPill
import com.example.apqr.ui.components.QmsParetoChart
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont

@Composable
fun QmsScreen(
    dataset: ApqrDataset,
    isReadOnly: Boolean,
    onAddQmsEvent: (QmsEventType, String, String, String, QmsSeverity, String, String, String, String) -> Unit,
    onUpdateStatus: (String, String) -> Unit
) {
    var filterType by remember { mutableStateOf<QmsEventType?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    val filtered = if (filterType == null) dataset.qmsEvents else dataset.qmsEvents.filter { it.type == filterType }
    val pareto = dataset.qmsEvents.groupingBy { it.rootCauseCategory }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Spacer(Modifier.height(4.dp)) }
        item {
            PqSectionCard(
                "QMS Root-Cause Pareto",
                "Change Controls, OOS, OOT, Deviations & CAPAs",
                trailing = {
                    Button(onClick = { showAdd = true }, enabled = !isReadOnly, modifier = Modifier.testTag("add_qms_event_btn")) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Log")
                    }
                }
            ) { QmsParetoChart(pareto) }
        }
        item {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = filterType == null, onClick = { filterType = null }, label = { Text("All (${dataset.qmsEvents.size})") })
                QmsEventType.entries.forEach { t ->
                    FilterChip(selected = filterType == t, onClick = { filterType = t }, label = { Text("${t.label} (${dataset.qmsEvents.count { it.type == t }})") })
                }
            }
        }
        items(filtered, key = { it.id }) { ev ->
            val (sFg, sBg) = when (ev.severity) {
                QmsSeverity.CRITICAL -> PqColors.FailCrimson to PqColors.FailCrimsonTint
                QmsSeverity.MAJOR -> PqColors.WarnAmber to PqColors.WarnAmberTint
                QmsSeverity.MINOR -> PqColors.InfoSlateBlue to PqColors.InfoSlateTint
            }
            Surface(modifier = Modifier.fillMaxWidth(), color = PqColors.PureSurface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, PqColors.CrispBorder)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(ev.eventNumber, fontFamily = PqMonoFont, style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PqStatusPill(ev.type.label, PqColors.AnalyticalTeal, PqColors.AnalyticalTealTint)
                            PqStatusPill(ev.severity.label, sFg, sBg)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(ev.summary, style = MaterialTheme.typography.bodyMedium, color = PqColors.InkPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text("${ev.stageName} • Batch: ${ev.relatedBatch} • ${ev.rootCauseCategory}", style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val closed = ev.status.equals("Closed", true)
                        PqStatusPill(ev.status, if (closed) PqColors.PassEmerald else PqColors.WarnAmber, if (closed) PqColors.PassEmeraldTint else PqColors.WarnAmberTint)
                        if (!isReadOnly) {
                            OutlinedButton(onClick = {
                                onUpdateStatus(ev.id, when (ev.status) { "Open" -> "Under Investigation"; "Under Investigation" -> "Closed"; else -> "Open" })
                            }) { Text("Cycle Status", style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showAdd) {
        var t by remember { mutableStateOf(QmsEventType.DEVIATION) }
        var sev by remember { mutableStateOf(QmsSeverity.MINOR) }
        var idTxt by remember { mutableStateOf("") }; var batch by remember { mutableStateOf("ATV-2618") }
        var rc by remember { mutableStateOf("Equipment Drift") }; var sum by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Log QMS Event") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QmsEventType.entries.forEach { FilterChip(selected = t == it, onClick = { t = it }, label = { Text(it.prefix) }) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QmsSeverity.entries.forEach { FilterChip(selected = sev == it, onClick = { sev = it }, label = { Text(it.label) }) }
                    }
                    OutlinedTextField(idTxt, { idTxt = it }, label = { Text("Event ID (auto if blank)") }, singleLine = true)
                    OutlinedTextField(batch, { batch = it }, label = { Text("Related Batch") }, singleLine = true)
                    OutlinedTextField(rc, { rc = it }, label = { Text("Root Cause Category") }, singleLine = true)
                    OutlinedTextField(sum, { sum = it }, label = { Text("Summary") }, minLines = 2)
                }
            },
            confirmButton = { Button(onClick = { onAddQmsEvent(t, idTxt, dataset.stages.lastOrNull()?.name ?: "API Stage", batch, sev, rc, sum, "Open", "2026-12-20"); showAdd = false }, enabled = sum.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton({ showAdd = false }) { Text("Cancel") } }
        )
    }
}
