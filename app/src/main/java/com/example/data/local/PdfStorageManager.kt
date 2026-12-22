package com.example.data.local

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.core.AppErrorLogger
import com.example.data.model.DraftedDocumentResult
import com.example.data.model.Fda483RecordEntity
import com.example.data.model.PdfDocumentEntity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PdfPageExcerpt(
    val fileName: String,
    val pageNumber: Int,
    val text: String,
    val score: Int
)

data class PdfGroundingContext(
    val searchedPdfCount: Int,
    val matchedExcerpts: List<PdfPageExcerpt>,
    val scannedPdfFallbacks: List<Pair<String, ByteArray>>
)

class PdfStorageManager(private val context: Context) {

    private val pdfDir: File
        get() = File(context.filesDir, "pdfs").apply { mkdirs() }

    private val indexDir: File
        get() = File(context.filesDir, "pdf_index").apply { mkdirs() }

    @Volatile
    private var pdfBoxInitialized = false
    private val pdfBoxInitMutex = Mutex()

    private suspend fun ensurePdfBoxInitialized() {
        if (pdfBoxInitialized) return
        pdfBoxInitMutex.withLock {
            if (!pdfBoxInitialized) {
                PDFBoxResourceLoader.init(context.applicationContext)
                pdfBoxInitialized = true
            }
        }
    }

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

            // Pre-build on-device text index immediately so future Q&A queries run in milliseconds.
            ensureIndexCached(targetFile)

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

    fun createPdfDestination(displayName: String): File {
        val safeFileName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(pdfDir, "${System.currentTimeMillis()}_$safeFileName")
    }

    suspend fun importPdfFromLocalFile(
        targetFile: File,
        displayName: String,
        sourceOrigin: String = "Google Drive"
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val sizeBytes = targetFile.length()
            if (sizeBytes <= 0L) {
                targetFile.delete()
                return@withContext Result.failure(IllegalStateException("Downloaded PDF is empty."))
            }
            val pageCount = countPdfPages(targetFile)
            ensureIndexCached(targetFile)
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

    suspend fun extractFullText(pdfFile: File): String = withContext(Dispatchers.IO) {
        if (!hasPdfHeader(pdfFile)) return@withContext ""
        ensurePdfBoxInitialized()
        PDDocument.load(pdfFile, MemoryUsageSetting.setupTempFileOnly()).use { pdDoc ->
            val stripper = PDFTextStripper()
            stripper.sortByPosition = true
            stripper.getText(pdDoc)
        }
    }

    /**
     * Extracts text with PDFBox first; if the PDF is scanned/image-only (< 80 chars),
     * automatically runs free, on-device ML Kit OCR page-by-page using Android PdfRenderer.
     */
    suspend fun extractTextWithOcrFallback(
        pdfFile: File,
        maxPages: Int = 20,
        onPageProgress: (page: Int, totalPages: Int) -> Unit = { _, _ -> }
    ): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        val pdfBoxText = runCatching { extractFullText(pdfFile) }.getOrDefault("").trim()
        if (pdfBoxText.length >= 80) {
            return@withContext pdfBoxText to false
        }

        val ocrText = StringBuilder()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val total = minOf(renderer.pageCount, maxPages)
                    for (pageIndex in 0 until total) {
                        onPageProgress(pageIndex + 1, total)
                        var bitmap: Bitmap? = null
                        try {
                            renderer.openPage(pageIndex).use { page ->
                                val maxDim = 2048f
                                val baseScale = 2.0f
                                val scale = minOf(
                                    baseScale,
                                    maxDim / maxOf(page.width, page.height).coerceAtLeast(1)
                                ).coerceAtLeast(1.0f)
                                val width = (page.width * scale).toInt().coerceAtLeast(1)
                                val height = (page.height * scale).toInt().coerceAtLeast(1)
                                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                bitmap!!.eraseColor(Color.WHITE)
                                page.render(bitmap!!, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                            val image = InputImage.fromBitmap(bitmap!!, 0)
                            val recognized = recognizer.process(image).await()
                            val pageText = recognized.text.trim()
                            if (pageText.isNotEmpty()) {
                                ocrText.append(pageText).append("\n\n")
                            }
                        } catch (e: Exception) {
                            AppErrorLogger.log("PdfOcr", "OCR failed on page ${pageIndex + 1} of ${pdfFile.name}", e)
                        } finally {
                            bitmap?.recycle()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            AppErrorLogger.log("PdfOcr", "Could not open scanned PDF for OCR: ${pdfFile.name}", e)
        } finally {
            runCatching { recognizer.close() }
        }

        val combined = ocrText.toString().trim()
        if (combined.length >= 40) combined to true else pdfBoxText to false
    }

    private fun hasPdfHeader(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 8L) return false
        file.inputStream().use { input ->
            val buf = ByteArray(minOf(1024L, file.length()).toInt())
            val read = input.read(buf)
            if (read <= 0) return false
            String(buf, 0, read, Charsets.ISO_8859_1).contains("%PDF-")
        }
    }.getOrDefault(false)

    suspend fun buildSmartGroundingContext(
        selectedDocs: List<PdfDocumentEntity>,
        query: String
    ): PdfGroundingContext = withContext(Dispatchers.IO) {
        if (selectedDocs.isEmpty()) {
            return@withContext PdfGroundingContext(0, emptyList(), emptyList())
        }

        val tokens = tokenizeQuery(query)
        val rawQueryLower = query.trim().lowercase()
        val allScoredPages = mutableListOf<PdfPageExcerpt>()
        val scannedFallbacks = mutableListOf<Pair<String, ByteArray>>()

        for (doc in selectedDocs) {
            val pdfFile = File(doc.localPath)
            if (!pdfFile.exists()) continue

            val pages = loadOrBuildPageIndex(pdfFile)
            val totalExtractedChars = pages.sumOf { it.second.length }

            if (totalExtractedChars < 80) {
                // Likely a scanned image-only PDF: keep binary fallback only for <= 8 MB scanned docs.
                if (scannedFallbacks.isEmpty() && pdfFile.length() <= 8L * 1024L * 1024L) {
                    runCatching { pdfFile.readBytes() }.getOrNull()?.let { bytes ->
                        scannedFallbacks.add(doc.fileName to bytes)
                    }
                }
                continue
            }

            val fileTitleLower = "${doc.fileName} ${doc.title}".lowercase()
            val fileBonus = tokens.count { it in fileTitleLower } * 12

            for ((pageNum, pageText) in pages) {
                if (pageText.isBlank()) continue
                val pageLower = pageText.lowercase()

                var distinctHits = 0
                var frequencyHits = 0
                for (token in tokens) {
                    if (token in pageLower) {
                        distinctHits++
                        // Count up to 4 occurrences per page to reward focused sections without letting TOC pages dominate.
                        var idx = pageLower.indexOf(token)
                        var count = 0
                        while (idx >= 0 && count < 4) {
                            count++
                            idx = pageLower.indexOf(token, idx + token.length)
                        }
                        frequencyHits += count
                    }
                }

                val phraseBonus = if (rawQueryLower.length >= 6 && rawQueryLower in pageLower) 15 else 0
                val score = (distinctHits * 10) + (frequencyHits * 2) + fileBonus + phraseBonus
                if (score > 0 || tokens.isEmpty()) {
                    allScoredPages.add(
                        PdfPageExcerpt(
                            fileName = doc.fileName,
                            pageNumber = pageNum,
                            text = pageText.take(2400),
                            score = score
                        )
                    )
                }
            }
        }

        // Balance diversity across many PDFs (max 4 pages per PDF, max 10 excerpts total, max ~18k chars).
        val sorted = allScoredPages.sortedByDescending { it.score }
        val perDocCounts = mutableMapOf<String, Int>()
        val chosen = mutableListOf<PdfPageExcerpt>()
        var charBudget = 0

        for (excerpt in sorted) {
            val docCount = perDocCounts[excerpt.fileName] ?: 0
            if (docCount >= 4) continue
            if (chosen.size >= 10 || charBudget + excerpt.text.length > 18_500) break
            chosen.add(excerpt)
            perDocCounts[excerpt.fileName] = docCount + 1
            charBudget += excerpt.text.length
        }

        PdfGroundingContext(
            searchedPdfCount = selectedDocs.size,
            matchedExcerpts = chosen,
            scannedPdfFallbacks = scannedFallbacks
        )
    }

    private suspend fun loadOrBuildPageIndex(pdfFile: File): List<Pair<Int, String>> {
        val indexFile = indexFileFor(pdfFile)
        if (indexFile.exists() && indexFile.length() > 0L) {
            val cached = runCatching { readIndexFile(indexFile) }.getOrNull()
            if (cached != null) return cached
        }
        return ensureIndexCached(pdfFile)
    }

    private suspend fun ensureIndexCached(pdfFile: File): List<Pair<Int, String>> {
        val indexFile = indexFileFor(pdfFile)
        val extracted = mutableListOf<Pair<Int, String>>()
        if (!hasPdfHeader(pdfFile)) {
            return extracted
        }
        try {
            ensurePdfBoxInitialized()
            PDDocument.load(pdfFile, MemoryUsageSetting.setupTempFileOnly()).use { pdDoc ->
                val totalPages = pdDoc.numberOfPages
                val stripper = PDFTextStripper()
                for (page in 1..totalPages) {
                    stripper.startPage = page
                    stripper.endPage = page
                    val raw = runCatching { stripper.getText(pdDoc) }.getOrDefault("")
                    val normalized = raw
                        .replace(Regex("[ \\t]+"), " ")
                        .replace(Regex("\\n{3,}"), "\n\n")
                        .trim()
                    if (normalized.isNotEmpty()) {
                        extracted.add(page to normalized)
                    }
                }
            }
            writeIndexFile(indexFile, extracted)
        } catch (e: Exception) {
            AppErrorLogger.log("PdfStorage", "Failed to extract text index for ${pdfFile.name}", e)
        }
        return extracted
    }

    private fun indexFileFor(pdfFile: File): File = File(indexDir, "${pdfFile.name}.idx.json")

    private fun writeIndexFile(file: File, pages: List<Pair<Int, String>>) {
        val array = JSONArray()
        pages.forEach { (pageNum, text) ->
            array.put(
                JSONObject().apply {
                    put("p", pageNum)
                    put("t", text)
                }
            )
        }
        file.writeText(array.toString(), Charsets.UTF_8)
    }

    private fun readIndexFile(file: File): List<Pair<Int, String>> {
        val array = JSONArray(file.readText(Charsets.UTF_8))
        return (0 until array.length()).mapNotNull { idx ->
            val obj = array.optJSONObject(idx) ?: return@mapNotNull null
            val page = obj.optInt("p", idx + 1)
            val text = obj.optString("t", "")
            if (text.isNotBlank()) page to text else null
        }
    }

    private fun tokenizeQuery(query: String): List<String> {
        val stopWords = setOf(
            "what", "are", "the", "is", "in", "of", "for", "and", "or", "to", "a", "an",
            "with", "about", "tell", "me", "explain", "how", "when", "why", "which", "on",
            "by", "from", "this", "that", "these", "those", "should", "must", "can", "into"
        )
        return query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in stopWords }
            .distinct()
    }

    fun deleteLocalFile(localPath: String) {
        runCatching {
            val file = File(localPath)
            if (file.exists()) {
                val idx = indexFileFor(file)
                if (idx.exists()) idx.delete()
                file.delete()
            }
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

    private companion object {
        const val TAG = "PdfStorageManager"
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

    fun openGoogleSheetsWebOrApp(sheetUrl: String? = null, syncedEmail: String? = null) {
        val baseUrl = sheetUrl
            ?.takeIf { it.startsWith("https://docs.google.com/spreadsheets/", ignoreCase = true) }
            ?: "https://docs.google.com/spreadsheets/u/0/"
        val cleanEmail = syncedEmail?.trim().orEmpty()
        val authUrl = if (cleanEmail.contains("@") && !baseUrl.contains("authuser=", ignoreCase = true)) {
            val sep = if ("?" in baseUrl) "&" else "?"
            "$baseUrl${sep}authuser=${android.net.Uri.encode(cleanEmail)}"
        } else {
            baseUrl
        }

        if (cleanEmail.contains("@")) {
            val sheetsIntent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                setPackage("com.google.android.apps.docs.editors.sheets")
                putExtra("android.accounts.extra.ACCOUNT_NAME", cleanEmail)
                putExtra("authAccount", cleanEmail)
                putExtra("accountName", cleanEmail)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val openedInApp = runCatching {
                context.startActivity(sheetsIntent)
                true
            }.getOrDefault(false)
            if (openedInApp) return

            val chooserUrl = "https://accounts.google.com/AccountChooser?Email=${android.net.Uri.encode(cleanEmail)}&continue=${android.net.Uri.encode(authUrl)}"
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(chooserUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browserIntent)
            return
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
