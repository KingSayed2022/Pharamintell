package com.example.apqr.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.apqr.domain.EvaluatedPoint
import com.example.apqr.domain.SpcSummary
import com.example.apqr.domain.StabilityRegressionResult
import com.example.apqr.ui.theme.PqColors
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

@Composable
fun ImrControlChart(summary: SpcSummary, selectedPointId: String?, onPointSelected: (EvaluatedPoint) -> Unit, modifier: Modifier = Modifier) {
    val validPts = summary.points.filter { it.numericValue != null }
    if (validPts.isEmpty()) { EmptyChartBox("No numeric batch measurements yet.", modifier); return }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            LegendDot(PqColors.AnalyticalTeal, "Batch")
            LegendDot(PqColors.PassEmerald, "Mean")
            LegendDot(PqColors.WarnAmber, "±3σ / OOT")
            LegendDot(PqColors.FailCrimson, "Spec / OOS")
        }
        Canvas(
            modifier = Modifier.fillMaxWidth().height(215.dp)
                .background(Color.White, RoundedCornerShape(10.dp))
                .border(1.dp, PqColors.CrispBorder, RoundedCornerShape(10.dp))
                .pointerInput(validPts) {
                    detectTapGestures { tap ->
                        val padL = 46.dp.toPx(); val padR = 16.dp.toPx()
                        val rel = ((tap.x - padL) / (size.width - padL - padR).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val idx = if (validPts.size > 1) kotlin.math.round(rel * (validPts.size - 1)).toInt() else 0
                        onPointSelected(validPts[idx.coerceIn(0, validPts.lastIndex)])
                    }
                }
        ) {
            val padL = 46.dp.toPx(); val padR = 16.dp.toPx(); val padT = 18.dp.toPx(); val padB = 26.dp.toPx()
            val plotW = size.width - padL - padR; val plotH = size.height - padT - padB
            val plotBottom = size.height - padB
            val vals = validPts.mapNotNull { it.numericValue }
            var minY = minOf(vals.min(), summary.iLcl, summary.parameter.lsl ?: vals.min())
            var maxY = maxOf(vals.max(), summary.iUcl, summary.parameter.usl ?: vals.max())
            val padR2 = ((maxY - minY) * 0.14).coerceAtLeast(0.05)
            minY -= padR2; maxY += padR2
            fun mapY(v: Double) = (plotBottom - ((v - minY) / (maxY - minY)) * plotH).toFloat()

            for (g in 0..4) {
                val gy = padT + (plotH / 4f) * g
                drawLine(Color(0xFFEDF2F7), Offset(padL, gy), Offset(size.width - padR, gy), strokeWidth = 1f)
            }
            val dashCtrl = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
            val dashSpec = PathEffect.dashPathEffect(floatArrayOf(12f, 6f), 0f)
            val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PqColors.InkMuted.toArgb(); textSize = 9.dp.toPx(); typeface = Typeface.MONOSPACE }

            drawLine(PqColors.WarnAmber, Offset(padL, mapY(summary.iUcl)), Offset(size.width - padR, mapY(summary.iUcl)), 1.3.dp.toPx(), pathEffect = dashCtrl)
            drawLine(PqColors.WarnAmber, Offset(padL, mapY(summary.iLcl)), Offset(size.width - padR, mapY(summary.iLcl)), 1.3.dp.toPx(), pathEffect = dashCtrl)
            summary.parameter.usl?.let { drawLine(PqColors.FailCrimson, Offset(padL, mapY(it)), Offset(size.width - padR, mapY(it)), 1.6.dp.toPx(), pathEffect = dashSpec) }
            summary.parameter.lsl?.let { drawLine(PqColors.FailCrimson, Offset(padL, mapY(it)), Offset(size.width - padR, mapY(it)), 1.6.dp.toPx(), pathEffect = dashSpec) }
            drawLine(PqColors.PassEmerald, Offset(padL, mapY(summary.mean)), Offset(size.width - padR, mapY(summary.mean)), 1.5.dp.toPx())

            val step = if (validPts.size > 1) plotW / (validPts.size - 1) else 0f
            val path = Path()
            validPts.forEachIndexed { idx, pt ->
                val px = padL + idx * step; val py = mapY(pt.numericValue!!)
                if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, PqColors.AnalyticalTeal, style = Stroke(width = 2.dp.toPx()))
            validPts.forEachIndexed { idx, pt ->
                val px = padL + idx * step; val py = mapY(pt.numericValue!!)
                val sel = pt.measurement.id == selectedPointId
                val col = when { pt.isOos -> PqColors.FailCrimson; pt.ootRules.isNotEmpty() -> PqColors.WarnAmber; pt.isCensored -> PqColors.ChartPurple; else -> PqColors.ClinicalNavy }
                if (sel) drawCircle(col.copy(alpha = 0.25f), 10.dp.toPx(), Offset(px, py))
                drawCircle(Color.White, 5.dp.toPx(), Offset(px, py))
                drawCircle(col, if (sel) 5.dp.toPx() else 3.5.dp.toPx(), Offset(px, py))
            }
            drawContext.canvas.nativeCanvas.drawText(fmtNum(maxY), 6f, padT + 10f, lbl)
            drawContext.canvas.nativeCanvas.drawText(fmtNum(summary.mean), 6f, mapY(summary.mean) + 4f, Paint(lbl).apply { color = PqColors.PassEmerald.toArgb() })
            drawContext.canvas.nativeCanvas.drawText(fmtNum(minY), 6f, plotBottom, lbl)
            drawContext.canvas.nativeCanvas.drawText(validPts.first().measurement.batchNo, padL, size.height - 6f, lbl)
            val lastB = validPts.last().measurement.batchNo
            drawContext.canvas.nativeCanvas.drawText(lastB, size.width - padR - lbl.measureText(lastB), size.height - 6f, lbl)
        }
    }
}

@Composable
fun CapabilityHistogramChart(summary: SpcSummary, modifier: Modifier = Modifier) {
    val vals = summary.points.mapNotNull { it.numericValue }
    if (vals.size < 3) { EmptyChartBox("Need at least 3 numeric values for histogram.", modifier); return }
    Canvas(modifier = modifier.fillMaxWidth().height(170.dp).background(Color.White, RoundedCornerShape(10.dp)).border(1.dp, PqColors.CrispBorder, RoundedCornerShape(10.dp))) {
        val padL = 22.dp.toPx(); val padR = 16.dp.toPx(); val padT = 18.dp.toPx(); val padB = 26.dp.toPx()
        val plotW = size.width - padL - padR; val plotH = size.height - padT - padB; val plotBottom = size.height - padB
        val bins = 7
        var minX = minOf(vals.min(), summary.parameter.lsl ?: vals.min())
        var maxX = maxOf(vals.max(), summary.parameter.usl ?: vals.max())
        val span = (maxX - minX).coerceAtLeast(1e-3); minX -= span * 0.08; maxX += span * 0.08
        val totalSpan = maxX - minX; val binW = totalSpan / bins
        val counts = IntArray(bins)
        vals.forEach { v -> counts[floor((v - minX) / binW).toInt().coerceIn(0, bins - 1)]++ }
        val maxCnt = (counts.maxOrNull() ?: 1).coerceAtLeast(1)
        val slot = plotW / bins
        for (b in 0 until bins) {
            val h = (counts[b].toFloat() / maxCnt) * (plotH * 0.85f)
            drawRect(PqColors.AnalyticalTeal.copy(alpha = 0.28f), Offset(padL + b * slot + 3f, plotBottom - h), Size((slot - 6f).coerceAtLeast(4f), h))
            drawRect(PqColors.AnalyticalTeal, Offset(padL + b * slot + 3f, plotBottom - h), Size((slot - 6f).coerceAtLeast(4f), h), style = Stroke(1.dp.toPx()))
        }
        if (summary.stdDevOverall > 1e-12) {
            val sd = summary.stdDevOverall; val peak = 1.0 / (sd * sqrt(2.0 * Math.PI))
            val path = Path()
            for (i in 0..60) {
                val xv = minX + totalSpan * i / 60.0
                val pdf = (1.0 / (sd * sqrt(2.0 * Math.PI))) * exp(-0.5 * ((xv - summary.mean) / sd).pow(2))
                val px = padL + (i / 60f) * plotW; val py = plotBottom - (pdf / peak).toFloat() * (plotH * 0.9f)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, PqColors.ClinicalNavy, style = Stroke(2.dp.toPx()))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
        fun mapX(v: Double) = (padL + ((v - minX) / totalSpan) * plotW).toFloat()
        summary.parameter.lsl?.let { drawLine(PqColors.FailCrimson, Offset(mapX(it), padT), Offset(mapX(it), plotBottom), 1.6.dp.toPx(), pathEffect = dash) }
        summary.parameter.usl?.let { drawLine(PqColors.FailCrimson, Offset(mapX(it), padT), Offset(mapX(it), plotBottom), 1.6.dp.toPx(), pathEffect = dash) }
    }
}

@Composable
fun StageYieldBarChart(items: List<Pair<String, Double>>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) { EmptyChartBox("No stage yield parameters configured.", modifier); return }
    Canvas(modifier = modifier.fillMaxWidth().height(170.dp).background(Color.White, RoundedCornerShape(10.dp)).border(1.dp, PqColors.CrispBorder, RoundedCornerShape(10.dp))) {
        val padL = 24.dp.toPx(); val padR = 16.dp.toPx(); val padT = 22.dp.toPx(); val padB = 34.dp.toPx()
        val plotW = size.width - padL - padR; val plotH = size.height - padT - padB
        val slot = plotW / items.size; val barW = (slot * 0.52f).coerceAtMost(54.dp.toPx())
        val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PqColors.InkSecondary.toArgb(); textSize = 9.5.dp.toPx(); isFakeBoldText = true }
        val numLbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PqColors.ClinicalNavy.toArgb(); textSize = 9.5.dp.toPx(); typeface = Typeface.MONOSPACE; isFakeBoldText = true }
        items.forEachIndexed { i, (code, pct) ->
            val h = (pct / 100.0).coerceIn(0.0, 1.0).toFloat() * plotH
            val cx = padL + i * slot + slot / 2f; val top = padT + (plotH - h)
            drawRoundRect(if (pct >= 88.0) PqColors.AnalyticalTeal else PqColors.WarnAmber, Offset(cx - barW / 2f, top), Size(barW, h), CornerRadius(6.dp.toPx()))
            val t = "${fmtNum(pct, 1)}%"
            drawContext.canvas.nativeCanvas.drawText(t, cx - numLbl.measureText(t) / 2f, top - 6f, numLbl)
            drawContext.canvas.nativeCanvas.drawText(code, cx - lbl.measureText(code) / 2f, size.height - 10f, lbl)
        }
    }
}

@Composable
fun StabilityRegressionChart(regression: StabilityRegressionResult, modifier: Modifier = Modifier) {
    val palette = listOf(PqColors.AnalyticalTeal, PqColors.ClinicalNavy, PqColors.ChartPurple, PqColors.PassEmerald)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            regression.batchSeries.keys.forEachIndexed { i, b -> LegendDot(palette[i % palette.size], b) }
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(205.dp).background(Color.White, RoundedCornerShape(10.dp)).border(1.dp, PqColors.CrispBorder, RoundedCornerShape(10.dp))) {
            val padL = 46.dp.toPx(); val padR = 16.dp.toPx(); val padT = 18.dp.toPx(); val padB = 28.dp.toPx()
            val plotW = size.width - padL - padR; val plotH = size.height - padT - padB; val plotBottom = size.height - padB
            val maxT = (regression.maxTimepoint * 1.15).coerceAtLeast(6.0)
            val allVals = regression.batchSeries.values.flatten().map { it.value }
            var minY = minOf(allVals.min(), regression.lsl ?: allVals.min())
            var maxY = maxOf(allVals.max(), regression.usl ?: allVals.max())
            val yPad = ((maxY - minY) * 0.14).coerceAtLeast(0.02); minY -= yPad; maxY += yPad
            fun mapX(t: Double) = (padL + (t / maxT) * plotW).toFloat()
            fun mapY(v: Double) = (plotBottom - ((v - minY) / (maxY - minY)) * plotH).toFloat()
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
            regression.usl?.let { drawLine(PqColors.FailCrimson, Offset(padL, mapY(it)), Offset(padL + plotW, mapY(it)), 1.5.dp.toPx(), pathEffect = dash) }
            regression.lsl?.let { drawLine(PqColors.FailCrimson, Offset(padL, mapY(it)), Offset(padL + plotW, mapY(it)), 1.5.dp.toPx(), pathEffect = dash) }
            drawLine(PqColors.WarnAmber, Offset(mapX(0.0), mapY(regression.intercept).coerceIn(padT, plotBottom)), Offset(mapX(maxT), mapY(regression.intercept + regression.slopePerMonth * maxT).coerceIn(padT, plotBottom)), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f))
            regression.batchSeries.entries.forEachIndexed { i, (_, pts) ->
                val col = palette[i % palette.size]; val p = Path()
                pts.forEachIndexed { idx, sp ->
                    val px = mapX(sp.timepointMonths.toDouble()); val py = mapY(sp.value)
                    if (idx == 0) p.moveTo(px, py) else p.lineTo(px, py)
                    drawCircle(col, 3.6.dp.toPx(), Offset(px, py))
                }
                drawPath(p, col, style = Stroke(1.6.dp.toPx()))
            }
        }
    }
}

@Composable
fun QmsParetoChart(items: List<Pair<String, Int>>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) { EmptyChartBox("No QMS events recorded yet.", modifier); return }
    Canvas(modifier = modifier.fillMaxWidth().height(170.dp).background(Color.White, RoundedCornerShape(10.dp)).border(1.dp, PqColors.CrispBorder, RoundedCornerShape(10.dp))) {
        val padL = 22.dp.toPx(); val padR = 20.dp.toPx(); val padT = 22.dp.toPx(); val padB = 36.dp.toPx()
        val plotW = size.width - padL - padR; val plotH = size.height - padT - padB
        val maxC = items.maxOf { it.second }.coerceAtLeast(1); val total = items.sumOf { it.second }.coerceAtLeast(1)
        val slot = plotW / items.size; val barW = (slot * 0.56f).coerceAtMost(48.dp.toPx())
        val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PqColors.InkSecondary.toArgb(); textSize = 8.5.dp.toPx() }
        val cum = Path(); var running = 0
        items.forEachIndexed { i, (name, cnt) ->
            running += cnt
            val cx = padL + i * slot + slot / 2f; val h = (cnt.toFloat() / maxC) * plotH
            drawRoundRect(PqColors.ClinicalNavy, Offset(cx - barW / 2f, padT + plotH - h), Size(barW, h), CornerRadius(4.dp.toPx()))
            val short = if (name.length > 10) name.take(9) + "…" else name
            drawContext.canvas.nativeCanvas.drawText(short, cx - lbl.measureText(short) / 2f, size.height - 10f, lbl)
            val cy = padT + plotH * (1f - running.toFloat() / total)
            if (i == 0) cum.moveTo(cx, cy) else cum.lineTo(cx, cy)
            drawCircle(PqColors.WarnAmber, 3.2.dp.toPx(), Offset(cx, cy))
        }
        drawPath(cum, PqColors.WarnAmber, style = Stroke(1.8.dp.toPx()))
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = PqColors.InkSecondary)
    }
}

@Composable
private fun EmptyChartBox(message: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(120.dp).background(PqColors.PorcelainCanvas, RoundedCornerShape(10.dp)).border(1.dp, PqColors.CrispBorder, RoundedCornerShape(10.dp)).padding(16.dp), contentAlignment = Alignment.Center) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = PqColors.InkMuted)
    }
}
