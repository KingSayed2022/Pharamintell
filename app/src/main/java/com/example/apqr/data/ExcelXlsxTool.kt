package com.example.apqr.data

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.example.apqr.domain.ApqrDataset
import com.example.apqr.domain.BatchMeasurement
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportedDataResult(
    val fileName: String,
    val sha256: String,
    val parsedRows: List<BatchMeasurement>,
    val skippedRows: Int,
    val matchedColumnsNote: String
)

object ExcelXlsxTool {
    private const val OFFICE_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types"

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun exportWorkbook(context: Context, dataset: ApqrDataset, blankTemplate: Boolean): File {
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val tag = if (blankTemplate) "Blank_Template" else "Full_Data"
        val code = dataset.productCode.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val outFile = File(dir, "PharmaQlines_${code}_${dataset.reviewYear}_${tag}.xlsx")

        val stageMap = dataset.stages.associateBy { it.id }
        val paramMap = dataset.parameters.associateBy { it.id }

        val instructions = listOf(
            listOf("PharmaQlines APQR Workbook", tag.replace('_', ' ')),
            listOf("Product", "${dataset.productName} (${dataset.productCode})"),
            listOf("Period", "${dataset.periodStart} to ${dataset.periodEnd}"),
            listOf("How To Use", "Fill the Batch_Data sheet and re-import into PharmaQlines. Use ND, <LOQ, or NT for censored lab entries.")
        )

        val specs = mutableListOf(
            listOf("Stage Code", "Type", "Stage Name", "Category", "Parameter", "Unit", "Spec Type", "LSL", "Target", "USL", "LOQ")
        )
        dataset.parameters.forEach { p ->
            val st = stageMap[p.stageId]
            specs += listOf(
                st?.code.orEmpty(), st?.type?.label.orEmpty(), st?.name.orEmpty(),
                p.category.label, p.name, p.unit, p.specType.label,
                p.lsl?.toString().orEmpty(), p.target?.toString().orEmpty(),
                p.usl?.toString().orEmpty(), p.loq?.toString().orEmpty()
            )
        }

        val batchData = mutableListOf(
            listOf("Stage Code", "Parameter Name", "Batch No", "Batch Date", "Result Value", "Equipment / Supplier", "Disposition")
        )
        if (blankTemplate) {
            dataset.parameters.forEach { p ->
                batchData += listOf(stageMap[p.stageId]?.code.orEmpty(), p.name, "", "", "", "", "Released")
            }
        } else {
            dataset.measurements.forEach { m ->
                batchData += listOf(
                    stageMap[m.stageId]?.code.orEmpty(),
                    paramMap[m.parameterId]?.name.orEmpty(),
                    m.batchNo, m.batchDate, m.rawValue, m.equipmentOrSupplier, m.disposition
                )
            }
        }

        val qmsRows = mutableListOf(
            listOf("Event ID", "Type", "Stage", "Batch", "Severity", "Root Cause", "Summary", "Status", "Opened", "Closed")
        )
        if (!blankTemplate) {
            dataset.qmsEvents.forEach { q ->
                qmsRows += listOf(q.eventNumber, q.type.label, q.stageName, q.relatedBatch, q.severity.label, q.rootCauseCategory, q.summary, q.status, q.openedDate, q.closedDate)
            }
        }

        val stabRows = mutableListOf(
            listOf("Batch", "Condition", "Pack", "Parameter", "Unit", "Months", "Result", "LSL", "USL")
        )
        if (!blankTemplate) {
            dataset.stabilityPoints.forEach { s ->
                stabRows += listOf(s.batchNo, s.condition, s.packType, s.parameterName, s.unit, s.timepointMonths.toString(), s.value.toString(), s.lsl?.toString().orEmpty(), s.usl?.toString().orEmpty())
            }
        }

        val sheets = listOf(
            "Instructions" to instructions,
            "Batch_Data" to batchData,
            "Stages_Specs" to specs,
            "QMS_Events" to qmsRows,
            "Stability_Data" to stabRows
        )

        ZipOutputStream(FileOutputStream(outFile)).use { z ->
            addEntry(z, "[Content_Types].xml", buildContentTypes(sheets.size))
            addEntry(z, "_rels/.rels", """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="$PKG_REL_NS"><Relationship Id="rId1" Type="$REL_NS/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            addEntry(z, "xl/workbook.xml", buildWorkbook(sheets.map { it.first }))
            addEntry(z, "xl/_rels/workbook.xml.rels", buildWorkbookRels(sheets.size))
            addEntry(z, "xl/styles.xml", buildStyles())
            sheets.forEachIndexed { idx, (_, rows) ->
                addEntry(z, "xl/worksheets/sheet${idx + 1}.xml", buildSheet(rows))
            }
        }
        return outFile
    }

    fun importFile(context: Context, uri: Uri, displayName: String, dataset: ApqrDataset): ImportedDataResult {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read selected file.")
        val hash = sha256Hex(bytes)
        val isXlsx = displayName.lowercase().endsWith(".xlsx") ||
            (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())
        val rows = if (isXlsx) readXlsx(bytes) else readCsv(bytes)
        if (rows.isEmpty()) return ImportedDataResult(displayName, hash, emptyList(), 0, "Empty file")

        val stageByCode = dataset.stages.associateBy { it.code.uppercase() }
        val paramByName = dataset.parameters.associateBy { it.name.uppercase() }
        val imported = mutableListOf<BatchMeasurement>()
        var skipped = 0

        for (i in 1 until rows.size) {
            val r = rows[i]
            val stageCode = r.getOrElse(0) { "" }.trim()
            val paramName = r.getOrElse(1) { "" }.trim()
            val batchNo = r.getOrElse(2) { "" }.trim()
            val batchDate = r.getOrElse(3) { "" }.trim().ifEmpty { "2026-12-01" }
            val resultVal = r.getOrElse(4) { "" }.trim()
            if (batchNo.isEmpty() || resultVal.isEmpty()) { skipped++; continue }
            val stage = stageByCode[stageCode.uppercase()]
            val param = paramByName[paramName.uppercase()]
                ?: dataset.parameters.firstOrNull { it.name.contains(paramName, true) && (stage == null || it.stageId == stage.id) }
            if (param == null) { skipped++; continue }
            imported += BatchMeasurement(
                stageId = param.stageId,
                parameterId = param.id,
                batchNo = batchNo,
                batchDate = batchDate,
                rawValue = resultVal,
                equipmentOrSupplier = r.getOrElse(5) { "Imported" }.ifBlank { "Imported" },
                sourceRef = "$displayName!Row${i + 1}",
                disposition = r.getOrElse(6) { "Released" }.ifBlank { "Released" }
            )
        }
        return ImportedDataResult(displayName, hash, imported, skipped, if (isXlsx) "OpenXML .xlsx" else "CSV sheet")
    }

    private fun readCsv(bytes: ByteArray): List<List<String>> {
        val out = mutableListOf<List<String>>()
        BufferedReader(InputStreamReader(bytes.inputStream(), Charsets.UTF_8)).useLines { lines ->
            lines.filter { it.isNotBlank() }.forEach { line ->
                val cols = mutableListOf<String>()
                val buf = StringBuilder()
                var quoted = false
                for (c in line) {
                    when {
                        c == '"' -> quoted = !quoted
                        c == ',' && !quoted -> { cols += buf.toString().trim(); buf.clear() }
                        else -> buf.append(c)
                    }
                }
                cols += buf.toString().trim()
                out += cols
            }
        }
        return out
    }

    private fun readXlsx(bytes: ByteArray): List<List<String>> {
        val zipMap = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    val buf = ByteArrayOutputStream()
                    z.copyTo(buf)
                    zipMap[e.name] = buf.toByteArray()
                }
                e = z.nextEntry
            }
        }
        val shared = zipMap["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        zipMap["xl/worksheets/sheet2.xml"]?.let { s2 ->
            val rows = parseSheetXml(s2, shared)
            if (rows.size > 1 && rows[0].any { it.contains("Batch", true) }) return rows
        }
        return zipMap["xl/worksheets/sheet1.xml"]?.let { parseSheetXml(it, shared) }.orEmpty()
    }

    private fun parseSharedStrings(data: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = Xml.newPullParser().apply { setInput(data.inputStream(), "UTF-8") }
        val sb = StringBuilder()
        var inText = false
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "si") sb.clear()
                    if (parser.name == "t") inText = true
                }
                XmlPullParser.TEXT -> if (inText) sb.append(parser.text)
                XmlPullParser.END_TAG -> {
                    if (parser.name == "t") inText = false
                    if (parser.name == "si") list += sb.toString()
                }
            }
            ev = parser.next()
        }
        return list
    }

    private fun parseSheetXml(data: ByteArray, shared: List<String>): List<List<String>> {
        val out = mutableListOf<List<String>>()
        val parser = Xml.newPullParser().apply { setInput(data.inputStream(), "UTF-8") }
        var row = mutableListOf<String>()
        var cellType = ""
        var readingVal = false
        val buf = StringBuilder()
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> row = mutableListOf()
                    "c" -> cellType = parser.getAttributeValue(null, "t").orEmpty()
                    "v", "t" -> { readingVal = true; buf.clear() }
                }
                XmlPullParser.TEXT -> if (readingVal) buf.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v", "t" -> if (readingVal) {
                        val txt = buf.toString()
                        row += if (cellType == "s") txt.toIntOrNull()?.let { shared.getOrNull(it) } ?: txt else txt
                        readingVal = false
                    }
                    "row" -> if (row.isNotEmpty()) out += row
                }
            }
            ev = parser.next()
        }
        return out
    }

    private fun addEntry(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun colLetter(i: Int): String {
        var n = i
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, 'A' + (n % 26))
            n = (n / 26) - 1
        }
        return sb.toString()
    }

    private fun buildSheet(rows: List<List<String>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="$OFFICE_NS"><sheetData>""")
        rows.forEachIndexed { rIdx, cols ->
            append("""<row r="${rIdx + 1}">""")
            cols.forEachIndexed { cIdx, v ->
                val ref = "${colLetter(cIdx)}${rIdx + 1}"
                val s = if (rIdx == 0) """ s="1"""" else ""
                val num = if (rIdx > 0 && v.matches(Regex("-?\\d+(\\.\\d+)?"))) v.toDoubleOrNull() else null
                if (num != null) append("""<c r="$ref"$s><v>${esc(v)}</v></c>""")
                else append("""<c r="$ref" t="inlineStr"$s><is><t>${esc(v)}</t></is></c>""")
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun buildContentTypes(count: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><Types xmlns="$CT_NS">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        for (i in 1..count) append("""<Override PartName="/xl/worksheets/sheet$i.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        append("</Types>")
    }

    private fun buildWorkbook(names: List<String>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="$OFFICE_NS" xmlns:r="$REL_NS"><sheets>""")
        names.forEachIndexed { i, n -> append("""<sheet name="${esc(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""") }
        append("</sheets></workbook>")
    }

    private fun buildWorkbookRels(count: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="$PKG_REL_NS">""")
        for (i in 1..count) append("""<Relationship Id="rId$i" Type="$REL_NS/worksheet" Target="worksheets/sheet$i.xml"/>""")
        append("""<Relationship Id="rId${count + 1}" Type="$REL_NS/styles" Target="styles.xml"/></Relationships>""")
    }

    private fun buildStyles(): String =
        """<?xml version="1.0" encoding="UTF-8"?><styleSheet xmlns="$OFFICE_NS"><fonts count="2"><font><sz val="10"/><name val="Calibri"/></font><font><b/><sz val="10"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF0F2942"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" applyFont="1" applyFill="1"/></cellXfs></styleSheet>"""
}
