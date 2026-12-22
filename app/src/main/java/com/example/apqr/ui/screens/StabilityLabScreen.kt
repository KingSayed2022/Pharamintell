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
import com.example.apqr.domain.SpcEngine
import com.example.apqr.ui.components.MonoStatCell
import com.example.apqr.ui.components.PqSectionCard
import com.example.apqr.ui.components.StabilityRegressionChart
import com.example.apqr.ui.components.fmtNum
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont
import java.util.Locale

@Composable
fun StabilityLabScreen(
    dataset: ApqrDataset,
    isReadOnly: Boolean,
    onAddStabilityPoint: (String, String, String, String, Int, Double, Double?, Double?) -> Unit
) {
    val conditions = remember(dataset.stabilityPoints) {
        dataset.stabilityPoints.map { it.condition }.distinct().ifEmpty { listOf("25°C / 60% RH") }
    }
    var selectedCondition by remember(conditions) { mutableStateOf(conditions.first()) }
    val paramsForCond = remember(dataset.stabilityPoints, selectedCondition) {
        dataset.stabilityPoints.filter { it.condition == selectedCondition }.map { it.parameterName }.distinct()
            .ifEmpty { listOf("API Assay") }
    }
    var selectedParam by remember(paramsForCond) { mutableStateOf(paramsForCond.first()) }
    var showAddDialog by remember { mutableStateOf(false) }

    val regression = remember(dataset.stabilityPoints, selectedCondition, selectedParam) {
        SpcEngine.evaluateStability(selectedCondition, selectedParam, dataset.stabilityPoints)
    }
    val filteredRows = dataset.stabilityPoints
        .filter { it.condition == selectedCondition && it.parameterName == selectedParam }
        .sortedWith(compareBy({ it.batchNo }, { it.timepointMonths }))

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Stability Monitoring (ICH Q1E)", style = MaterialTheme.typography.titleMedium, color = PqColors.ClinicalNavy)
                    Text("Ongoing & accelerated shelf-life regression trends", style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                }
                Button(
                    onClick = { showAddDialog = true },
                    enabled = !isReadOnly,
                    modifier = Modifier.testTag("add_stability_btn")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Pull")
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                conditions.forEach { c ->
                    FilterChip(selected = selectedCondition == c, onClick = { selectedCondition = c }, label = { Text(c) })
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                paramsForCond.forEach { p ->
                    FilterChip(selected = selectedParam == p, onClick = { selectedParam = p }, label = { Text(p) })
                }
            }
        }

        if (regression != null) {
            item {
                PqSectionCard(
                    title = "$selectedParam — $selectedCondition",
                    subtitle = "Pooled OLS regression line (amber dashed) & batch trajectories"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        MonoStatCell(
                            "Slope / mo",
                            String.format(Locale.US, "%+.4f", regression.slopePerMonth),
                            modifier = Modifier.weight(1f)
                        )
                        MonoStatCell("R² Fit", fmtNum(regression.rSquared, 3), modifier = Modifier.weight(1f))
                        MonoStatCell(
                            "Est. Spec Hit",
                            regression.projectedShelfLifeMonths?.let { "${fmtNum(it, 1)}M" } ?: ">120M",
                            highlight = PqColors.AnalyticalTeal,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    StabilityRegressionChart(regression = regression)
                }
            }
        }

        item {
            Text("Pull-Point Measurements (${filteredRows.size})", style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy)
        }

        items(filteredRows, key = { it.id }) { pt ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = PqColors.PureSurface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, PqColors.CrispBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(pt.batchNo, fontFamily = PqMonoFont, style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy)
                        Text("${pt.packType} • ${pt.timepointMonths} Months", style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                    }
                    Text(
                        text = "${fmtNum(pt.value)} ${pt.unit}",
                        fontFamily = PqMonoFont,
                        style = MaterialTheme.typography.titleSmall,
                        color = PqColors.AnalyticalTeal
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showAddDialog) {
        AddStabilityDialog(
            defaultCondition = selectedCondition,
            defaultParam = selectedParam,
            onDismiss = { showAddDialog = false },
            onSave = { b, c, p, u, m, v, lsl, usl ->
                onAddStabilityPoint(b, c, p, u, m, v, lsl, usl)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun AddStabilityDialog(
    defaultCondition: String,
    defaultParam: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, Int, Double, Double?, Double?) -> Unit
) {
    var batchNo by remember { mutableStateOf("ATV-2601") }
    var condition by remember { mutableStateOf(defaultCondition) }
    var param by remember { mutableStateOf(defaultParam) }
    var months by remember { mutableStateOf("18") }
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Stability Pull Result") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = batchNo, onValueChange = { batchNo = it }, label = { Text("Batch No") }, singleLine = true)
                OutlinedTextField(value = condition, onValueChange = { condition = it }, label = { Text("Storage Condition") }, singleLine = true)
                OutlinedTextField(value = param, onValueChange = { param = it }, label = { Text("Parameter") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = months, onValueChange = { months = it }, label = { Text("Months") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("Value") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            val mVal = months.toIntOrNull()
            val vVal = value.toDoubleOrNull()
            Button(
                onClick = {
                    if (mVal != null && vVal != null) {
                        val lsl = if (param.contains("Assay", true)) 98.0 else null
                        val usl = if (param.contains("Assay", true)) 102.0 else 0.15
                        onSave(batchNo, condition, param, "% w/w", mVal, vVal, lsl, usl)
                    }
                },
                enabled = mVal != null && vVal != null && batchNo.isNotBlank()
            ) { Text("Save Pull") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
