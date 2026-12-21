package com.example.apqr.data

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.CapabilityVerdict
import com.example.apqr.domain.SpcEngine
import com.example.apqr.domain.SpcSummary
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object PdfApqrReportGenerator {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 36f
    private val NAVY = Color.parseColor("#0F2942")
    private val TEAL = Color.parseColor("#0D7C8C")
    private val EMERALD = Color.parseColor("#15803D")
    private val AMBER = Color.parseColor("#B45309")
    private val CRIMSON = Color.parseColor("#B91C1C")
    private val BORDER = Color.parseColor("#CBD5E1")
    private val BG_LIGHT = Color.parseColor("#F5F7FA")
    private val TEXT_DARK = Color.parseColor("#112031")
    private val TEXT_MUTED = Color.parseColor("#475569")

    fun generate(context: Context, dataset: ApqrDataset, summaries: List<SpcSummary>): File {
        val doc = PdfDocument()
        val cfg = dataset.templateConfig
        val exportDir = File(context.filesDir, "exports").apply { mkdirs() }
        val safeCode = dataset.productCode.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val outFile = File(exportDir, "APQR_${safeCode}_${dataset.reviewYear}_${cfg.revisionNo.replace(" ", "")}.pdf")
        val utcNow = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_DARK; textSize = 11.5f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_DARK; textSize = 8f }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_MUTED; textSize = 7.2f }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_DARK; textSize = 7.1f; typeface = Typeface.MONOSPACE }

        fun drawFrame(canvas: Canvas, pageNum: Int) {
            canvas.drawRect(MARGIN, 22f, PAGE_W - MARGIN, 62f, Paint().apply { color = NAVY })
            val wb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 10f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
            val ws = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CBD5E1"); textSize = 7.2f }
            canvas.drawText(cfg.companyName.uppercase(Locale.US), MARGIN + 10f, 38f, wb)
            canvas.drawText("ANNUAL PRODUCT QUALITY REVIEW  |  ${dataset.productName} (${dataset.reviewYear})", MARGIN + 10f, 52f, ws)
            val docTag = "${cfg.documentNo} • ${cfg.revisionNo}"
            canvas.drawText(docTag, PAGE_W - MARGIN - wb.measureText(docTag) - 10f, 38f, Paint(wb).apply { textSize = 8f })
            val effTag = "Eff: ${cfg.effectiveDate}"
            canvas.drawText(effTag, PAGE_W - MARGIN - ws.measureText(effTag) - 10f, 52f, ws)
            canvas.drawLine(MARGIN, PAGE_H - 34f, PAGE_W - MARGIN, PAGE_H - 34f, Paint().apply { color = BORDER; strokeWidth = 0.7f })
            val sampleTag = if (dataset.isSampleData) " [SAMPLE DATA]" else ""
            canvas.drawText("${cfg.sopReference}  |  Generated: $utcNow$sampleTag", MARGIN, PAGE_H - 22f, mutedPaint)
            val pg = "Page $pageNum of 3"
            canvas.drawText(pg, PAGE_W - MARGIN - mutedPaint.measureText(pg), PAGE_H - 22f, mutedPaint)
        }

        // Page 1: Metadata & Capability Table
        val p1 = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create())
        val c1 = p1.canvas
        drawFrame(c1, 1)
        var y = 78f
        c1.drawRect(MARGIN, y, PAGE_W - MARGIN, y + 60f, Paint().apply { color = BG_LIGHT })
        c1.drawRect(MARGIN, y, PAGE_W - MARGIN, y + 60f, Paint().apply { color = BORDER; style = Paint.Style.STROKE; strokeWidth = 0.7f })
        c1.drawText("Product: ${dataset.productName} (${dataset.productCode})", MARGIN + 10f, y + 17f, titlePaint)
        c1.drawText("Site: ${cfg.siteLocation}", MARGIN + 10f, y + 32f, bodyPaint)
        c1.drawText("Market: ${dataset.gradeOrMarket}", MARGIN + 10f, y + 46f, bodyPaint)
        c1.drawText("Period: ${dataset.periodStart} to ${dataset.periodEnd}", 335f, y + 32f, bodyPaint)
        c1.drawText("Stages: ${dataset.stages.size}  |  Params: ${dataset.parameters.size}", 335f, y + 46f, bodyPaint)
        y += 74f

        val stageMap = dataset.stages.associateBy { it.id }
        c1.drawText("1. Multi-Stage Process Capability Summary (KSM → KI → IPC → Intermediates → API)", MARGIN, y, titlePaint)
        y += 10f
        val cols = floatArrayOf(MARGIN, 84f, 212f, 250f, 292f, 330f, 368f, 406f, 444f, 484f, PAGE_W - MARGIN)
        val hdrs = listOf("Stage", "Parameter", "n", "Mean", "Cp", "Cpu", "Cpl", "Cpk", "Ppk", "Verdict")
        c1.drawRect(MARGIN, y, PAGE_W - MARGIN, y + 17f, Paint().apply { color = NAVY })
        val hp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 7f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
        hdrs.forEachIndexed { i, h -> c1.drawText(h, cols[i] + 3f, y + 11.5f, hp) }
        y += 17f
        summaries.take(24).forEachIndexed { idx, s ->
            if (idx % 2 == 1) c1.drawRect(MARGIN, y, PAGE_W - MARGIN, y + 16f, Paint().apply { color = BG_LIGHT })
            val col = when (s.verdict) {
                CapabilityVerdict.HIGHLY_CAPABLE, CapabilityVerdict.CAPABLE -> EMERALD
                CapabilityVerdict.MARGINAL -> AMBER
                CapabilityVerdict.NOT_CAPABLE -> CRIMSON
                else -> TEXT_DARK
            }
            c1.drawText(stageMap[s.parameter.stageId]?.code ?: "-", cols[0] + 3f, y + 11f, monoPaint)
            c1.drawText(s.parameter.name.take(25), cols[1] + 3f, y + 11f, bodyPaint.apply { textSize = 7f })
            c1.drawText(s.n.toString(), cols[2] + 3f, y + 11f, monoPaint)
            c1.drawText(fmt(s.mean), cols[3] + 3f, y + 11f, monoPaint)
            c1.drawText(fmtOpt(s.cp), cols[4] + 3f, y + 11f, monoPaint)
            c1.drawText(fmtOpt(s.cpu), cols[5] + 3f, y + 11f, monoPaint)
            c1.drawText(fmtOpt(s.cpl), cols[6] + 3f, y + 11f, monoPaint)
            c1.drawText(fmtOpt(s.cpk), cols[7] + 3f, y + 11f, Paint(monoPaint).apply { color = col; isFakeBoldText = true })
            c1.drawText(fmtOpt(s.ppk), cols[8] + 3f, y + 11f, monoPaint)
            c1.drawText(s.verdict.shortLabel, cols[9] + 3f, y + 11f, Paint(mutedPaint).apply { color = col; textSize = 6.5f })
            y += 16f
        }
        y += 18f
        c1.drawText("2. Executive State-of-Control Conclusion", MARGIN, y, titlePaint)
        y += 14f
        drawWrapped(c1, cfg.executiveConclusion, MARGIN, y, PAGE_W - 2 * MARGIN, 11.5f, bodyPaint.apply { textSize = 8f })
        doc.finishPage(p1)

        // Page 2: Embedded Vector Control Charts & Pareto
        val p2 = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 2).create())
        val c2 = p2.canvas
        drawFrame(c2, 2)
        var y2 = 82f
        val apiAssay = summaries.firstOrNull { it.parameter.name.contains("Assay", true) && it.parameter.stageId.contains("api", true) } ?: summaries.firstOrNull()
        if (apiAssay != null) {
            c2.drawText("3. Control Chart — ${apiAssay.parameter.name} (I-MR Trend)", MARGIN, y2, titlePaint)
            y2 += 12f
            drawImrPdf(c2, RectF(MARGIN, y2, PAGE_W - MARGIN, y2 + 185f), apiAssay)
            y2 += 210f
        }
        val watch = summaries.firstOrNull { it.verdict == CapabilityVerdict.MARGINAL } ?: summaries.firstOrNull { it.ootCount > 0 } ?: summaries.getOrNull(1)
        if (watch != null) {
            c2.drawText("4. Process Monitoring Spotlight — ${watch.parameter.name} (Cpk ${fmtOpt(watch.cpk)})", MARGIN, y2, titlePaint)
            y2 += 12f
            drawImrPdf(c2, RectF(MARGIN, y2, PAGE_W - MARGIN, y2 + 185f), watch)
            y2 += 210f
        }
        c2.drawText("5. QMS Root-Cause Distribution (Pareto Summary)", MARGIN, y2, titlePaint)
        y2 += 12f
        val pareto = dataset.qmsEvents.groupingBy { it.rootCauseCategory }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }
        drawParetoPdf(c2, RectF(MARGIN, y2, PAGE_W - MARGIN, y2 + 170f), pareto)
        doc.finishPage(p2)

        // Page 3: QMS Events, Stability & Approval Block
        val p3 = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 3).create())
        val c3 = p3.canvas
        drawFrame(c3, 3)
        var y3 = 82f
        c3.drawText("6. Quality Management System (QMS) Events", MARGIN, y3, titlePaint)
        y3 += 10f
        val qCols = floatArrayOf(MARGIN, 112f, 185f, 245f, 295f, 470f, PAGE_W - MARGIN)
        val qHdr = listOf("ID", "Type", "Stage", "Severity", "Summary", "Status")
        c3.drawRect(MARGIN, y3, PAGE_W - MARGIN, y3 + 17f, Paint().apply { color = NAVY })
        qHdr.forEachIndexed { i, h -> c3.drawText(h, qCols[i] + 3f, y3 + 11.5f, hp) }
        y3 += 17f
        dataset.qmsEvents.take(14).forEachIndexed { idx, q ->
            if (idx % 2 == 1) c3.drawRect(MARGIN, y3, PAGE_W - MARGIN, y3 + 16f, Paint().apply { color = BG_LIGHT })
            c3.drawText(q.eventNumber, qCols[0] + 3f, y3 + 11f, monoPaint)
            c3.drawText(q.type.label, qCols[1] + 3f, y3 + 11f, bodyPaint.apply { textSize = 6.9f })
            c3.drawText(q.stageName.take(13), qCols[2] + 3f, y3 + 11f, bodyPaint)
            c3.drawText(q.severity.label, qCols[3] + 3f, y3 + 11f, bodyPaint)
            c3.drawText(q.summary.take(36), qCols[4] + 3f, y3 + 11f, bodyPaint)
            c3.drawText(q.status, qCols[5] + 3f, y3 + 11f, bodyPaint)
            y3 += 16f
        }
        y3 += 22f
        c3.drawText("7. Ongoing Stability Regression Summary (ICH Q1E)", MARGIN, y3, titlePaint)
        y3 += 14f
        dataset.stabilityPoints.map { it.condition to it.parameterName }.distinct().forEach { (cond, pName) ->
            val reg = SpcEngine.evaluateStability(cond, pName, dataset.stabilityPoints) ?: return@forEach
            val proj = reg.projectedShelfLifeMonths?.let { "${String.format(Locale.US, "%.1f", it)} mo" } ?: ">120 mo"
            c3.drawText("• $cond | $pName: Slope=${String.format(Locale.US, "%+.4f", reg.slopePerMonth)}/mo, R²=${String.format(Locale.US, "%.3f", reg.rSquared)}, Est=$proj", MARGIN + 6f, y3, monoPaint)
            y3 += 15f
        }
        y3 += 22f
        c3.drawText("8. APQR Review & Approval Signatures", MARGIN, y3, titlePaint)
        y3 += 12f
        val sigW = (PAGE_W - 2 * MARGIN - 16f) / 3f
        listOf("Prepared By" to cfg.preparedBy, "Reviewed By" to cfg.reviewedBy, "Approved By" to cfg.approvedBy).forEachIndexed { idx, (r, p) ->
            val sx = MARGIN + idx * (sigW + 8f)
            c3.drawRect(sx, y3, sx + sigW, y3 + 74f, Paint().apply { color = BORDER; style = Paint.Style.STROKE; strokeWidth = 0.8f })
            c3.drawRect(sx, y3, sx + sigW, y3 + 17f, Paint().apply { color = BG_LIGHT })
            c3.drawText(r.uppercase(Locale.US), sx + 8f, y3 + 11.5f, mutedPaint)
            c3.drawText(p, sx + 8f, y3 + 33f, bodyPaint.apply { textSize = 7.8f })
            c3.drawLine(sx + 8f, y3 + 54f, sx + sigW - 8f, y3 + 54f, Paint().apply { color = BORDER; strokeWidth = 0.6f })
            c3.drawText("Signature / Date", sx + 8f, y3 + 66f, mutedPaint)
        }
        doc.finishPage(p3)
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
        return outFile
    }

    private fun drawImrPdf(canvas: Canvas, rect: RectF, s: SpcSummary) {
        canvas.drawRect(rect, Paint().apply { color = Color.WHITE })
        canvas.drawRect(rect, Paint().apply { color = BORDER; style = Paint.Style.STROKE; strokeWidth = 0.8f })
        val vals = s.points.mapNotNull { it.numericValue }
        if (vals.isEmpty()) return
        val plot = RectF(rect.left + 40f, rect.top + 18f, rect.right - 14f, rect.bottom - 24f)
        var minY = minOf(vals.min(), s.iLcl, s.parameter.lsl ?: vals.min())
        var maxY = maxOf(vals.max(), s.iUcl, s.parameter.usl ?: vals.max())
        val pad = ((maxY - minY) * 0.14).coerceAtLeast(0.05)
        minY -= pad; maxY += pad
        fun mapY(v: Double) = (plot.bottom - ((v - minY) / (maxY - minY)) * plot.height()).toFloat()

        val dash = Paint().apply { color = CRIMSON; strokeWidth = 1f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f) }
        s.parameter.usl?.let { canvas.drawLine(plot.left, mapY(it), plot.right, mapY(it), dash) }
        s.parameter.lsl?.let { canvas.drawLine(plot.left, mapY(it), plot.right, mapY(it), dash) }
        canvas.drawLine(plot.left, mapY(s.mean), plot.right, mapY(s.mean), Paint().apply { color = EMERALD; strokeWidth = 0.9f })

        val step = if (vals.size > 1) plot.width() / (vals.size - 1) else 0f
        val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL; strokeWidth = 1.4f }
        var px = 0f; var py = 0f; var hasPrev = false; var i = 0
        s.points.forEach { pt ->
            val v = pt.numericValue ?: return@forEach
            val nx = plot.left + i * step
            val ny = mapY(v)
            if (hasPrev) canvas.drawLine(px, py, nx, ny, lineP)
            canvas.drawCircle(nx, ny, 2.7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (pt.isOos) CRIMSON else if (pt.ootRules.isNotEmpty()) AMBER else NAVY })
            px = nx; py = ny; hasPrev = true; i++
        }
        val lbl = Paint().apply { color = TEXT_MUTED; textSize = 6.5f }
        canvas.drawText("Mean=${fmt(s.mean)} • Cpk=${fmtOpt(s.cpk)} • Ppk=${fmtOpt(s.ppk)} • n=${s.n}", plot.left, rect.bottom - 8f, lbl)
    }

    private fun drawParetoPdf(canvas: Canvas, rect: RectF, items: List<Pair<String, Int>>) {
        canvas.drawRect(rect, Paint().apply { color = Color.WHITE })
        canvas.drawRect(rect, Paint().apply { color = BORDER; style = Paint.Style.STROKE; strokeWidth = 0.8f })
        if (items.isEmpty()) return
        val maxVal = items.maxOf { it.second }.coerceAtLeast(1)
        val plotW = rect.width() - 40f; val plotH = rect.height() - 48f
        val slot = plotW / items.size; val barW = (slot * 0.56f).coerceAtMost(46f)
        val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_DARK; textSize = 6.5f }
        items.forEachIndexed { idx, (name, cnt) ->
            val cx = rect.left + 20f + idx * slot + slot / 2f
            val h = (cnt.toFloat() / maxVal) * plotH
            canvas.drawRect(cx - barW / 2f, rect.top + 18f + (plotH - h), cx + barW / 2f, rect.top + 18f + plotH, Paint().apply { color = TEAL })
            val short = name.take(11)
            canvas.drawText(short, cx - lbl.measureText(short) / 2f, rect.bottom - 12f, lbl)
        }
    }

    private fun drawWrapped(c: Canvas, text: String, x: Float, startY: Float, maxW: Float, lineH: Float, p: Paint) {
        var line = ""; var y = startY
        for (w in text.split(" ")) {
            val cand = if (line.isEmpty()) w else "$line $w"
            if (p.measureText(cand) > maxW) { c.drawText(line, x, y, p); y += lineH; line = w } else line = cand
        }
        if (line.isNotEmpty()) c.drawText(line, x, y, p)
    }

    private fun fmt(v: Double) = if (kotlin.math.abs(v) >= 100) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.2f", v)
    private fun fmtOpt(v: Double?) = v?.let { String.format(Locale.US, "%.2f", it) } ?: "—"
}
