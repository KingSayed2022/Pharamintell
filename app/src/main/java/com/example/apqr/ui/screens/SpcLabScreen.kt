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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.CapabilityVerdict
import com.example.apqr.domain.EvaluatedPoint
import com.example.apqr.domain.SpcSummary
import com.example.apqr.ui.components.CapabilityHistogramChart
import com.example.apqr.ui.components.ImrControlChart
import com.example.apqr.ui.components.MonoStatCell
import com.example.apqr.ui.components.PqSectionCard
import com.example.apqr.ui.components.VerdictBadge
import com.example.apqr.ui.components.fmtNum
import com.example.apqr.ui.theme.PqColors

@Composable
fun SpcLabScreen(
    dataset: ApqrDataset,
    summaries: List<SpcSummary>,
    selectedStageId: String?,
    selectedParamId: String?,
    onSelectStage: (String) -> Unit,
    onSelectParam: (String) -> Unit
) {
    val activeStage = dataset.stages.firstOrNull { it.id == selectedStageId } ?: dataset.stages.lastOrNull()
    val stageSummaries = summaries.filter { it.parameter.stageId == activeStage?.id }
    val activeSummary = stageSummaries.firstOrNull { it.parameter.id == selectedParamId } ?: stageSummaries.firstOrNull()
    var inspected by remember(activeSummary?.parameter?.id) { mutableStateOf<EvaluatedPoint?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                dataset.stages.sortedBy { it.sequence }.forEach { st ->
                    FilterChip(selected = st.id == activeStage?.id, onClick = { onSelectStage(st.id) }, label = { Text(st.code) })
                }
            }
        }
        item {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                stageSummaries.forEach { s ->
                    FilterChip(selected = s.parameter.id == activeSummary?.parameter?.id, onClick = { onSelectParam(s.parameter.id) }, label = { Text(s.parameter.name) })
                }
            }
        }

        if (activeSummary == null) {
            item { PqSectionCard { Text("No parameters configured for this stage.", style = MaterialTheme.typography.bodyMedium, color = PqColors.InkMuted) } }
        } else {
            val s = activeSummary; val p = s.parameter
            item {
                PqSectionCard(
                    title = "${p.name} (${p.unit})",
                    subtitle = "${p.category.label} • ${p.specType.label} • n=${s.n}" + if (s.censoredCount > 0) " (${s.censoredCount} censored)" else "",
                    trailing = { VerdictBadge(s.verdict) }
                ) {
                    val col = when (s.verdict) {
                        CapabilityVerdict.HIGHLY_CAPABLE, CapabilityVerdict.CAPABLE -> PqColors.PassEmerald
                        CapabilityVerdict.MARGINAL -> PqColors.WarnAmber
                        CapabilityVerdict.NOT_CAPABLE -> PqColors.FailCrimson
                        else -> PqColors.InkPrimary
                    }
                    Text("Short-Term Capability (Within σ = ${fmtNum(s.stdDevWithin, 4)})", style = MaterialTheme.typography.labelMedium, color = PqColors.InkSecondary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        MonoStatCell("Cp", fmtNum(s.cp), modifier = Modifier.weight(1f))
                        MonoStatCell("Cpu", fmtNum(s.cpu), modifier = Modifier.weight(1f))
                        MonoStatCell("Cpl", fmtNum(s.cpl), modifier = Modifier.weight(1f))
                        MonoStatCell("Cpk", fmtNum(s.cpk), col, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Long-Term Performance (Overall s = ${fmtNum(s.stdDevOverall, 4)})", style = MaterialTheme.typography.labelMedium, color = PqColors.InkSecondary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        MonoStatCell("Pp", fmtNum(s.pp), modifier = Modifier.weight(1f))
                        MonoStatCell("Ppu", fmtNum(s.ppu), modifier = Modifier.weight(1f))
                        MonoStatCell("Ppl", fmtNum(s.ppl), modifier = Modifier.weight(1f))
                        MonoStatCell("Ppk", fmtNum(s.ppk), col, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        MonoStatCell("Mean", fmtNum(s.mean), modifier = Modifier.weight(1f))
                        MonoStatCell("Median", fmtNum(s.median), modifier = Modifier.weight(1f))
                        MonoStatCell("Range", "${fmtNum(s.min, 1)}–${fmtNum(s.max, 1)}", modifier = Modifier.weight(1.3f))
                        MonoStatCell("Exp PPM", s.expectedPpmOos?.let { fmtNum(it, 0) } ?: "—", modifier = Modifier.weight(1f))
                    }
                    if (!s.isNormal) {
                        Spacer(Modifier.height(10.dp))
                        Surface(color = PqColors.WarnAmberTint, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, PqColors.WarnAmberBorder), modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = PqColors.WarnAmber, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Non-Normal Distribution (Skew=${fmtNum(s.skewness)}, JB p=${fmtNum(s.normalityPValue, 3)}). Interpret normal Cpk/Ppk with caution.", style = MaterialTheme.typography.bodySmall, color = PqColors.WarnAmber)
                            }
                        }
                    }
                }
            }
            item {
                PqSectionCard("I-MR Individual Control Chart", "Tap any batch point to inspect source cell & OOT rules") {
                    ImrControlChart(
                        summary = s,
                        selectedPointId = inspected?.measurement?.id,
                        onPointSelected = { inspected = it }
                    )
                    inspected?.let { pt ->
                        Spacer(Modifier.height(8.dp))
                        Column(modifier = Modifier.fillMaxWidth().background(PqColors.PorcelainCanvas, RoundedCornerShape(8.dp)).padding(10.dp)) {
                            Text("${pt.measurement.batchNo} • ${pt.measurement.rawValue} ${p.unit} (${pt.measurement.batchDate})", style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy)
                            Text("MR: ${fmtNum(pt.movingRange, 3)} • ${pt.measurement.equipmentOrSupplier} • Src: ${pt.measurement.sourceRef}", style = MaterialTheme.typography.labelSmall, color = PqColors.InkSecondary)
                            if (pt.ootRules.isNotEmpty()) Text("Flagged: ${pt.ootRules.joinToString(" | ")}", style = MaterialTheme.typography.labelSmall, color = PqColors.WarnAmber)
                        }
                    }
                }
            }
            item {
                PqSectionCard("Capability Histogram & Normal Curve", "Distribution relative to LSL / USL spec boundaries") {
                    CapabilityHistogramChart(s)
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
