package com.example.apqr.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.BatchMeasurement
import com.example.apqr.domain.CensoredRule
import com.example.apqr.domain.ParameterCategory
import com.example.apqr.domain.SpcSummary
import com.example.apqr.domain.SpecType
import com.example.apqr.domain.StageType
import com.example.apqr.ui.components.PqSectionCard
import com.example.apqr.ui.components.PqStatusPill
import com.example.apqr.ui.components.fmtNum
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont

@Composable
fun DataAndExcelScreen(
    dataset: ApqrDataset,
    summaries: List<SpcSummary>,
    selectedStageId: String?,
    selectedParamId: String?,
    isReadOnly: Boolean,
    onSelectStage: (String) -> Unit,
    onSelectParam: (String) -> Unit,
    onExportBlankExcel: () -> Unit,
    onExportFullExcel: () -> Unit,
    onImportExcel: () -> Unit,
    onAddStage: (StageType, String, String, String) -> Unit,
    onAddParameter: (String, ParameterCategory, String, String, SpecType, Double?, Double?, Double?, Double?, CensoredRule) -> Unit,
    onAddMeasurement: (String, String, String, String, String, String, String) -> Unit,
    onEditMeasurement: (String, String, String) -> Unit
) {
    val activeStage = dataset.stages.firstOrNull { it.id == selectedStageId } ?: dataset.stages.firstOrNull()
    val stageParams = dataset.parameters.filter { it.stageId == activeStage?.id }
    val activeParam = stageParams.firstOrNull { it.id == selectedParamId } ?: stageParams.firstOrNull()
    val activeSummary = summaries.firstOrNull { it.parameter.id == activeParam?.id }

    var showAddStage by remember { mutableStateOf(false) }
    var showAddParam by remember { mutableStateOf(false) }
    var showAddRow by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<BatchMeasurement?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            PqSectionCard("Excel Workbook & Hybrid Data Hub", "Collect in blank Excel sheets, import existing .xlsx/.csv, or enter directly below") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onExportBlankExcel, modifier = Modifier.weight(1f).testTag("excel_blank_btn")) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Blank .xlsx", maxLines = 1)
                    }
                    Button(onClick = onImportExcel, enabled = !isReadOnly, modifier = Modifier.weight(1f).testTag("excel_import_btn")) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Import", maxLines = 1)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onExportFullExcel, enabled = !isReadOnly, modifier = Modifier.weight(1f).testTag("excel_export_full_btn")) {
                        Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Export Data", maxLines = 1)
                    }
                    OutlinedButton(onClick = { showAddStage = true }, enabled = !isReadOnly, modifier = Modifier.weight(1f).testTag("add_stage_btn")) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Add Stage", maxLines = 1)
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                dataset.stages.sortedBy { it.sequence }.forEach { st ->
                    FilterChip(selected = st.id == activeStage?.id, onClick = { onSelectStage(st.id) }, label = { Text("${st.code} (${st.type.shortCode})") })
                }
            }
        }

        item {
            PqSectionCard(
                title = activeStage?.name ?: "No Stage Selected",
                subtitle = activeStage?.departmentOrSupplier.orEmpty(),
                trailing = {
                    if (activeStage != null) TextButton(onClick = { showAddParam = true }, enabled = !isReadOnly) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)); Text("Spec")
                    }
                }
            ) {
                if (stageParams.isEmpty()) {
                    Text("No parameters defined yet. Tap '+ Spec' to add an Analytical CQA or Manufacturing CPP.", style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                } else {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        stageParams.forEach { p ->
                            FilterChip(selected = p.id == activeParam?.id, onClick = { onSelectParam(p.id) }, label = { Text("${p.name} (${p.unit})") })
                        }
                    }
                    activeParam?.let { p ->
                        Spacer(Modifier.height(6.dp))
                        val info = buildString {
                            append(p.category.label); append(" • "); append(p.specType.label)
                            p.lsl?.let { append(" • LSL ${fmtNum(it)}") }
                            p.usl?.let { append(" • USL ${fmtNum(it)}") }
                            p.loq?.let { append(" • LOQ ${fmtNum(it)}") }
                        }
                        Text(info, style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Batch Records (${activeSummary?.totalRows ?: 0})", style = MaterialTheme.typography.titleMedium, color = PqColors.ClinicalNavy)
                Button(onClick = { showAddRow = true }, enabled = !isReadOnly && activeParam != null, modifier = Modifier.testTag("add_batch_row_btn")) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Add Result")
                }
            }
        }

        val pts = activeSummary?.points.orEmpty().reversed()
        items(pts, key = { it.measurement.id }) { ep ->
            val m = ep.measurement
            Surface(modifier = Modifier.fillMaxWidth(), color = PqColors.PureSurface, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, PqColors.CrispBorder)) {
                Row(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.batchNo, fontFamily = PqMonoFont, fontWeight = FontWeight.Bold, color = PqColors.ClinicalNavy, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.width(8.dp))
                            Text(m.batchDate, style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                        }
                        Text("${m.equipmentOrSupplier} • Src: ${m.sourceRef}", style = MaterialTheme.typography.bodySmall, color = PqColors.InkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${m.rawValue} ${activeParam?.unit.orEmpty()}", fontFamily = PqMonoFont, fontWeight = FontWeight.Bold, color = if (ep.isOos) PqColors.FailCrimson else if (ep.ootRules.isNotEmpty()) PqColors.WarnAmber else PqColors.InkPrimary)
                        when {
                            ep.isOos -> PqStatusPill("OOS", PqColors.FailCrimson, PqColors.FailCrimsonTint)
                            ep.ootRules.isNotEmpty() -> PqStatusPill("OOT", PqColors.WarnAmber, PqColors.WarnAmberTint)
                            ep.isCensored -> PqStatusPill("Censored", PqColors.ChartPurple, PqColors.ChartPurple.copy(alpha = 0.1f))
                            else -> PqStatusPill("OK", PqColors.PassEmerald, PqColors.PassEmeraldTint)
                        }
                    }
                    IconButton(onClick = { editing = m }, enabled = !isReadOnly) {
                        Icon(Icons.Filled.Edit, contentDescription = "Edit batch result", tint = PqColors.InkSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (dataset.imports.isNotEmpty()) {
            item {
                PqSectionCard("Verified Excel Imports (SHA-256 Vault)") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        dataset.imports.take(5).forEach { imp ->
                            Column(modifier = Modifier.fillMaxWidth().background(PqColors.PorcelainCanvas, RoundedCornerShape(8.dp)).padding(10.dp)) {
                                Text(imp.fileName, style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy)
                                Text("${imp.rowCount} rows • ${imp.importedAtUtc} • SHA256:${imp.sha256Hash}…", style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showAddStage) {
        var t by remember { mutableStateOf(StageType.INTERMEDIATE) }
        var n by remember { mutableStateOf("") }; var c by remember { mutableStateOf("INT-03") }; var d by remember { mutableStateOf("Production Train A") }
        AlertDialog(
            onDismissRequest = { showAddStage = false },
            title = { Text("Add Manufacturing Stage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StageType.entries.forEach { st -> FilterChip(selected = t == st, onClick = { t = st }, label = { Text(st.shortCode) }) }
                    }
                    OutlinedTextField(n, { n = it }, label = { Text("Stage Name") }, singleLine = true)
                    OutlinedTextField(c, { c = it }, label = { Text("Stage Code") }, singleLine = true)
                    OutlinedTextField(d, { d = it }, label = { Text("Plant / Supplier") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { onAddStage(t, n, c, d); showAddStage = false }, enabled = n.isNotBlank() && c.isNotBlank()) { Text("Add") } },
            dismissButton = { TextButton({ showAddStage = false }) { Text("Cancel") } }
        )
    }

    if (showAddParam && activeStage != null) {
        var cat by remember { mutableStateOf(ParameterCategory.ANALYTICAL_CQA) }
        var st by remember { mutableStateOf(SpecType.TWO_SIDED) }
        var n by remember { mutableStateOf("") }; var u by remember { mutableStateOf("% w/w") }
        var lsl by remember { mutableStateOf("") }; var tgt by remember { mutableStateOf("") }; var usl by remember { mutableStateOf("") }; var loq by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddParam = false },
            title = { Text("Add Spec — ${activeStage.code}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ParameterCategory.entries.forEach { c -> FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c.label.substringAfter(" ")) }) }
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpecType.entries.forEach { s -> FilterChip(selected = st == s, onClick = { st = s }, label = { Text(s.label.substringBefore(" ")) }) }
                    }
                    OutlinedTextField(n, { n = it }, label = { Text("Parameter Name") }, singleLine = true)
                    OutlinedTextField(u, { u = it }, label = { Text("Unit") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(lsl, { lsl = it }, label = { Text("LSL") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(tgt, { tgt = it }, label = { Text("Tgt") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(usl, { usl = it }, label = { Text("USL") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(loq, { loq = it }, label = { Text("LOQ (optional)") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { onAddParameter(activeStage.id, cat, n, u, st, lsl.toDoubleOrNull(), tgt.toDoubleOrNull(), usl.toDoubleOrNull(), loq.toDoubleOrNull(), CensoredRule.USE_HALF_LOQ); showAddParam = false }, enabled = n.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton({ showAddParam = false }) { Text("Cancel") } }
        )
    }

    if (showAddRow && activeStage != null && activeParam != null) {
        var b by remember { mutableStateOf("ATV-2619") }; var dt by remember { mutableStateOf("2026-12-18") }
        var v by remember { mutableStateOf("") }; var eq by remember { mutableStateOf("Train A") }; var r by remember { mutableStateOf("Routine entry") }
        AlertDialog(
            onDismissRequest = { showAddRow = false },
            title = { Text("Add Result — ${activeParam.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(b, { b = it }, label = { Text("Batch No") }, singleLine = true)
                    OutlinedTextField(dt, { dt = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                    OutlinedTextField(v, { v = it }, label = { Text("Result (numeric or ND / <LOQ)") }, singleLine = true)
                    OutlinedTextField(eq, { eq = it }, label = { Text("Equipment / Supplier") }, singleLine = true)
                    OutlinedTextField(r, { r = it }, label = { Text("Audit Reason") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { onAddMeasurement(activeStage.id, activeParam.id, b, dt, v, eq, r); showAddRow = false }, enabled = b.isNotBlank() && v.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton({ showAddRow = false }) { Text("Cancel") } }
        )
    }

    editing?.let { m ->
        var nv by remember { mutableStateOf(m.rawValue) }; var rsn by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Audited Edit — ${m.batchNo}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Original: ${m.rawValue} (${m.sourceRef})", style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                    OutlinedTextField(nv, { nv = it }, label = { Text("New Result Value") }, singleLine = true)
                    OutlinedTextField(rsn, { rsn = it }, label = { Text("Mandatory ALCOA+ Reason") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { onEditMeasurement(m.id, nv, rsn); editing = null }, enabled = nv.isNotBlank() && rsn.isNotBlank()) { Text("Update") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } }
        )
    }
}
