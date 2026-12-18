package com.example.data.local

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.PdfDocumentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PdfStorageManager(private val context: Context) {

    private val pdfDir: File
        get() = File(context.filesDir, "pdfs").apply { mkdirs() }

    suspend fun importPdfFromUri(uri: Uri): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val displayName = queryDisplayName(uri) ?: "Document_${System.currentTimeMillis()}.pdf"
            val safeFileName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val targetFile = File(pdfDir, "${System.currentTimeMillis()}_$safeFileName")

            context.contentResolver.openInputStream(uri)?.use { input ->
                targetFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected PDF stream."))

            val sizeBytes = targetFile.length()
            if (sizeBytes <= 0L) {
                targetFile.delete()
                return@withContext Result.failure(IllegalStateException("Selected PDF file is empty."))
            }

            val pageCount = countPdfPages(targetFile)
            val sourceOrigin = if (uri.authority?.contains("google", ignoreCase = true) == true) {
                "Google Drive"
            } else {
                "Device / Drive"
            }

            val title = displayName.removeSuffix(".pdf").removeSuffix(".PDF")
            Result.success(
                PdfDocumentEntity(
                    title = title,
                    fileName = displayName,
                    localPath = targetFile.absolutePath,
                    pageCount = pageCount,
                    sizeBytes = sizeBytes,
                    sourceOrigin = sourceOrigin,
                    selectedForAi = true
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun readPdfBytesForAi(doc: PdfDocumentEntity, maxBytes: Int = 18 * 1024 * 1024): ByteArray? =
        withContext(Dispatchers.IO) {
            val file = File(doc.localPath)
            if (!file.exists() || file.length() > maxBytes) return@withContext null
            try {
                file.readBytes()
            } catch (_: Exception) {
                null
            }
        }

    fun deleteLocalFile(localPath: String) {
        runCatching {
            val file = File(localPath)
            if (file.exists()) file.delete()
        }
    }

    fun openPdfExternally(doc: PdfDocumentEntity): Result<Unit> {
        return try {
            val file = File(doc.localPath)
            if (!file.exists()) {
                return Result.failure(IllegalStateException("Cached PDF file no longer exists on device."))
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open PDF with"))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun countPdfPages(file: File): Int {
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            }
        } catch (_: Exception) {
            1
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        } catch (_: Exception) {
            null
        }
    }
}

class DocumentExporter(private val context: Context) {

    private val exportsDir: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    suspend fun exportRecordsToCsvFile(records: List<Fda483RecordEntity>): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                val file = File(exportsDir, "GMPilot_FDA_483_Records_${System.currentTimeMillis()}.csv")
                val csv = buildCsvString(records)
                file.writeText(csv, Charsets.UTF_8)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                Result.success(uri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun buildCsvString(records: List<Fda483RecordEntity>): String {
        val sb = StringBuilder("\uFEFF") // UTF-8 BOM for clean Excel / Google Sheets opening
        sb.appendLine("Obs #,Year,Company,Category,Title,Citation,Summary,Preventive Control")
        records.forEach { r ->
            sb.appendLine(
                listOf(
                    r.obsNumber,
                    r.year.toString(),
                    r.company,
                    r.category,
                    r.title,
                    r.citation,
                    r.summary,
                    r.preventiveControl
                ).joinToString(",") { cell ->
                    "\"${cell.replace("\"", "\"\"").replace("\n", " ")}\""
                }
            )
        }
        return sb.toString()
    }

    suspend fun renderDraftToPdfFile(draft: DraftedDocumentResult): Result<Pair<File, Uri>> =
        withContext(Dispatchers.IO) {
            try {
                val safeName = draft.docNumber.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val file = File(exportsDir, "${safeName}_${System.currentTimeMillis()}.pdf")
                val pdfBytes = renderDraftToPdfBytes(draft)
                file.writeBytes(pdfBytes)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                Result.success(file to uri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun renderDraftToPdfBytes(draft: DraftedDocumentResult): ByteArray {
        val document = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 44f
        val maxLineWidth = pageWidth - (margin * 2)

        val headerPaint = Paint().apply {
            color = Color.rgb(11, 60, 120)
            textSize = 16f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val subHeaderPaint = Paint().apply {
            color = Color.rgb(71, 85, 105)
            textSize = 10f
            isAntiAlias = true
        }
        val sectionPaint = Paint().apply {
            color = Color.rgb(11, 60, 120)
            textSize = 12f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val bodyPaint = Paint().apply {
            color = Color.rgb(15, 23, 42)
            textSize = 10.5f
            isAntiAlias = true
        }

        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        var canvas = page.canvas
        var y = 52f

        fun ensureSpace(needed: Float) {
            if (y + needed > pageHeight - 52f) {
                document.finishPage(page)
                pageNumber++
                page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                canvas = page.canvas
                y = 52f
            }
        }

        canvas.drawText("GMPilot • Pharma Compliance Document", margin, y, subHeaderPaint)
        y += 20f
        canvas.drawText(draft.title.take(58), margin, y, headerPaint)
        y += 16f
        canvas.drawText("Document ID: ${draft.docNumber}   |   Type: ${draft.docType.label}", margin, y, subHeaderPaint)
        y += 24f

        draft.sections.forEach { (heading, content) ->
            ensureSpace(36f)
            canvas.drawText(heading, margin, y, sectionPaint)
            y += 16f

            val lines = wrapText(content, bodyPaint, maxLineWidth)
            lines.forEach { line ->
                ensureSpace(15f)
                canvas.drawText(line, margin, y, bodyPaint)
                y += 14f
            }
            y += 10f
        }

        document.finishPage(page)
        return java.io.ByteArrayOutputStream().use { out ->
            document.writeTo(out)
            document.close()
            out.toByteArray()
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        text.split("\n").forEach { paragraph ->
            val words = paragraph.trim().split(Regex("\\s+"))
            if (words.isEmpty() || (words.size == 1 && words[0].isEmpty())) {
                result.add("")
                return@forEach
            }
            val current = StringBuilder()
            words.forEach { word ->
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current.clear()
                    current.append(candidate)
                } else {
                    if (current.isNotEmpty()) result.add(current.toString())
                    current.clear()
                    current.append(word)
                }
            }
            if (current.isNotEmpty()) result.add(current.toString())
        }
        return result
    }

    fun shareFileUri(uri: Uri, mimeType: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    fun openGoogleSheetsWebOrApp() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://docs.google.com/spreadsheets/u/0/")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
