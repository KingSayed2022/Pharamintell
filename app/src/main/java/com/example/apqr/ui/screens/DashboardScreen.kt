package com.example.apqr.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.CapabilityVerdict
import com.example.apqr.domain.ParameterCategory
import com.example.apqr.domain.SpcSummary
import com.example.apqr.ui.components.PqKpiTile
import com.example.apqr.ui.components.PqSectionCard
import com.example.apqr.ui.components.PqStatusPill
import com.example.apqr.ui.components.StageYieldBarChart
import com.example.apqr.ui.components.VerdictBadge
import com.example.apqr.ui.components.fmtNum
import com.example.apqr.ui.theme.PqColors
import com.example.apqr.ui.theme.PqMonoFont

@Composable
fun DashboardScreen(
    dataset: ApqrDataset,
    summaries: List<SpcSummary>,
    isReadOnly: Boolean,
    onOpenStageData: (String) -> Unit,
    onOpenParameterSpc: (String) -> Unit,
    onDownloadBlankExcel: () -> Unit,
    onTriggerImportExcel: () -> Unit,
    onExportPdf: () -> Unit,
    onOpenQms: () -> Unit
) {
    val inControl = summaries.count { it.verdict == CapabilityVerdict.HIGHLY_CAPABLE || it.verdict == CapabilityVerdict.CAPABLE }
    val marginal = summaries.count { it.verdict == CapabilityVerdict.MARGINAL }
    val notCapable = summaries.count { it.verdict == CapabilityVerdict.NOT_CAPABLE }
    val oosTotal = summaries.sumOf { it.oosCount }
    val ootTotal = summaries.sumOf { it.ootCount }
    val openQms = dataset.qmsEvents.count { !it.status.equals("Closed", true) }
    val stageById = dataset.stages.associateBy { it.id }
    val yieldItems = summaries.filter { it.parameter.category == ParameterCategory.YIELD && it.n > 0 }
        .map { (stageById[it.parameter.stageId]?.code ?: it.parameter.name) to it.mean }
    val attentionItems = summaries.filter {
        it.verdict == CapabilityVerdict.NOT_CAPABLE || it.verdict == CapabilityVerdict.MARGINAL || it.ootCount > 0 || it.oosCount > 0 || !it.isNormal
    }.take(5)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = PqColors.ClinicalNavy) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Science, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("APQR ${dataset.reviewYear}  •  ${dataset.productCode}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFBAE6FD))
                        }
                        if (dataset.isSampleData) {
                            PqStatusPill("Sample Data", Color(0xFFFEF08A), Color(0xFF1E3A5F), Color(0xFF3B82F6).copy(alpha = 0.4f))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(dataset.productName, style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Spacer(Modifier.height(4.dp))
                    Text("${dataset.gradeOrMarket}  •  ${dataset.periodStart} to ${dataset.periodEnd}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFCBD5E1))
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onExportPdf, enabled = !isReadOnly,
                            colors = ButtonDefaults.buttonColors(containerColor = PqColors.AnalyticalTeal),
                            modifier = Modifier.weight(1f).testTag("dashboard_export_pdf_btn")
                        ) {
                            Icon(Icons.Filled.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp)); Text("APQR PDF", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onDownloadBlankExcel,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("dashboard_blank_excel_btn")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp)); Text("Blank Excel", maxLines = 1)
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PqKpiTile("In Control", "$inControl / ${summaries.size}", PqColors.PassEmerald, Icons.Filled.CheckCircle, "Cpk ≥ 1.33 params", Modifier.weight(1f))
                    PqKpiTile("Monitor / Warn", "$marginal", PqColors.WarnAmber, Icons.Filled.WarningAmber, "1.00 ≤ Cpk < 1.33", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PqKpiTile("OOS / OOT Alerts", "$oosTotal / $ootTotal", if (oosTotal > 0 || notCapable > 0) PqColors.FailCrimson else PqColors.AnalyticalTeal, Icons.Filled.ErrorOutline, "$notCapable not capable", Modifier.weight(1f))
                    PqKpiTile("Open QMS Items", "$openQms", PqColors.InfoSlateBlue, Icons.Filled.Assessment, "${dataset.qmsEvents.size} total events", Modifier.weight(1f).clickable { onOpenQms() })
                }
            }
        }

        item {
            PqSectionCard("Manufacturing Pathway (${dataset.stages.size} Stages)", "Tap any stage to view/edit CQAs, CPPs & batch data") {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    dataset.stages.sortedBy { it.sequence }.forEachIndexed { idx, st ->
                        val stCount = dataset.measurements.count { it.stageId == st.id }
                        val stParams = dataset.parameters.count { it.stageId == st.id }
                        Surface(
                            modifier = Modifier.width(136.dp).clickable { onOpenStageData(st.id) }.testTag("stage_chip_${st.code}"),
                            color = PqColors.PorcelainCanvas, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, PqColors.CrispBorder)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(st.code, fontFamily = PqMonoFont, fontWeight = FontWeight.Bold, color = PqColors.AnalyticalTeal, style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.height(2.dp))
                                Text(st.name, style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                Text("$stParams specs • $stCount rows", style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
                            }
                        }
                        if (idx < dataset.stages.lastIndex) Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = PqColors.StrongBorder, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        item {
            PqSectionCard("Hybrid Data Collection (Both Ways)", "Data is saved permanently inside PharmaQlines — enter directly or via Excel") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { onOpenStageData(dataset.stages.lastOrNull()?.id.orEmpty()) }, modifier = Modifier.weight(1f).testTag("dashboard_inapp_entry_btn")) {
                        Icon(Icons.Filled.TableChart, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("In-App Grid", maxLines = 1)
                    }
                    OutlinedButton(onClick = onTriggerImportExcel, enabled = !isReadOnly, modifier = Modifier.weight(1f).testTag("dashboard_import_excel_btn")) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Import .xlsx", maxLines = 1)
                    }
                }
            }
        }

        if (attentionItems.isNotEmpty()) {
            item {
                PqSectionCard("Parameters Requiring QA Attention", "Marginal Cpk, OOT run-rule flags, or non-normal distributions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        attentionItems.forEach { s ->
                            val stCode = stageById[s.parameter.stageId]?.code.orEmpty()
                            Row(
                                modifier = Modifier.fillMaxWidth().background(PqColors.PorcelainCanvas, RoundedCornerShape(8.dp)).clickable { onOpenParameterSpc(s.parameter.id) }.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("$stCode • ${s.parameter.name}", style = MaterialTheme.typography.titleSmall, color = PqColors.ClinicalNavy, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val flags = buildList {
                                        add("Cpk ${fmtNum(s.cpk)}")
                                        if (s.ootCount > 0) add("${s.ootCount} OOT")
                                        if (s.oosCount > 0) add("${s.oosCount} OOS")
                                        if (!s.isNormal) add("Non-Normal")
                                    }.joinToString(" • ")
                                    Text(flags, style = MaterialTheme.typography.labelSmall, color = PqColors.InkMuted)
                                }
                                Spacer(Modifier.width(8.dp))
                                VerdictBadge(s.verdict)
                            }
                        }
                    }
                }
            }
        }

        item {
            PqSectionCard("Average Stage Yields (%)", "Cross-stage comparison from KI through Intermediates to API") {
                StageYieldBarChart(items = yieldItems)
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
