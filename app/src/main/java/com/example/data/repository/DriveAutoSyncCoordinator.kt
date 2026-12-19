package com.example.data.repository

import android.content.Context
import com.example.core.AppErrorLogger
import com.example.data.local.DriveSyncPreferences
import com.example.data.local.DriveSyncState
import com.example.data.local.PdfStorageManager
import com.example.data.local.TrackedDrive483Pdf
import com.example.data.local.TrackedDriveGuideline
import com.example.data.model.Fda483RecordEntity
import kotlinx.coroutines.CancellationException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DriveSyncSummary(
    val newOrUpdatedGuidelines: Int,
    val parsed483Pdfs: Int,
    val newSheetRowsAppended: Int,
    val importedFromSheet: Int,
    val warningMessage: String? = null,
    val updatedState: DriveSyncState
)

class DriveAutoSyncCoordinator(
    private val context: Context,
    private val repository: ComplianceRepository,
    private val pdfStorage: PdfStorageManager,
    private val drivePrefs: DriveSyncPreferences,
    private val driveService: GoogleDriveSheetsService = GoogleDriveSheetsService()
) {

    private val sheetHeaders = listOf(
        "Obs #",
        "Year",
        "Company",
        "Category",
        "Title",
        "Citation",
        "Summary",
        "Preventive Control",
        "Source PDF"
    )

    suspend fun runSync(
        accessToken: String,
        onProgress: (String) -> Unit = {}
    ): Result<DriveSyncSummary> {
        return try {
            val rootFolderId = drivePrefs.getRootFolderId()
            onProgress("Scanning Google Drive folders...")

            val guidelinePdfs = mutableListOf<DriveItem>()
            val guidelineSheets = mutableListOf<DriveItem>()
            val fda483Pdfs = mutableListOf<DriveItem>()
            val bankSheets = mutableListOf<DriveItem>()
            val bankExcelFiles = mutableListOf<DriveItem>()
            val visitedFolders = mutableSetOf<String>()

            scanFolderRecursive(
                accessToken = accessToken,
                folderId = rootFolderId,
                folderPath = "",
                isIn483Folder = false,
                isInBankFolder = false,
                depth = 0,
                visitedFolders = visitedFolders,
                guidelinePdfs = guidelinePdfs,
                guidelineSheets = guidelineSheets,
                fda483Pdfs = fda483Pdfs,
                bankSheets = bankSheets,
                bankExcelFiles = bankExcelFiles
            )

            // Choose the US FDA Bank Google Sheet (prefer one inside "US FDA Bank" folder, else root-level Sheet).
            val chosenBankSheet = bankSheets.firstOrNull()
                ?: guidelineSheets.firstOrNull {
                    it.name.contains("fda", ignoreCase = true) || it.name.contains("483", ignoreCase = true)
                }
            val targetSheetId = chosenBankSheet?.id.orEmpty()

            // 1. Auto-index new or updated Guideline PDFs into GMPilot's private PDF storage & Room DB.
            val trackedGuidelines = drivePrefs.loadTrackedGuidelines().toMutableMap()
            var updatedGuidelineCount = 0

            for ((index, pdfItem) in guidelinePdfs.withIndex()) {
                val existing = trackedGuidelines[pdfItem.id]
                val fileStillPresent = existing != null && File(existing.localPath).exists()
                val isUnchanged = existing != null && existing.modifiedTime == pdfItem.modifiedTime && fileStillPresent
                if (isUnchanged) continue

                onProgress("Indexing guideline ${index + 1}/${guidelinePdfs.size}: ${pdfItem.name}")
                val destFile = pdfStorage.createPdfDestination(pdfItem.name)
                val downloadRes = driveService.downloadPdfToFile(accessToken, pdfItem.id, destFile)
                val downloaded = downloadRes.getOrNull() ?: continue

                val originLabel = if (pdfItem.folderPath.isBlank()) "Drive" else "Drive: ${pdfItem.folderPath.take(22)}"
                val importRes = pdfStorage.importPdfFromLocalFile(downloaded, pdfItem.name, originLabel)
                val entity = importRes.getOrNull()
                if (entity == null) {
                    downloaded.delete()
                    continue
                }

                // Replace old cached PDF & index if this Drive file was updated.
                if (existing != null) {
                    pdfStorage.deleteLocalFile(existing.localPath)
                    if (existing.roomPdfId > 0L) {
                        repository.deletePdfDocument(existing.roomPdfId)
                    }
                }
                val newRowId = repository.savePdfDocument(entity)
                trackedGuidelines[pdfItem.id] = TrackedDriveGuideline(
                    driveFileId = pdfItem.id,
                    fileName = pdfItem.name,
                    modifiedTime = pdfItem.modifiedTime,
                    roomPdfId = newRowId,
                    localPath = entity.localPath
                )
                updatedGuidelineCount++
            }
            drivePrefs.saveTrackedGuidelines(trackedGuidelines)

            // 2. Parse new, updated, OR not-yet-pushed PDFs inside "US FDA 483" folder.
            val tracked483 = drivePrefs.loadTracked483Pdfs().toMutableMap()
            var newlyParsed483Pdfs = 0
            var scanned483Count = 0
            var parseFailureCount = 0
            val candidateRows = mutableListOf<Pair<Fda483RecordEntity, String>>()
            val parsedThisRun = mutableListOf<Pair<DriveItem, Int>>()
            val tempDir = File(context.cacheDir, "fda483_tmp").apply { mkdirs() }

            for ((index, pdfItem) in fda483Pdfs.withIndex()) {
                val existing = tracked483[pdfItem.id]
                val alreadyParsedCurrent = existing != null && existing.modifiedTime == pdfItem.modifiedTime
                val alreadyPushedToCurrentSheet = targetSheetId.isNotEmpty() && existing?.pushedSheetId == targetSheetId
                if (alreadyParsedCurrent && alreadyPushedToCurrentSheet) continue
                if (alreadyParsedCurrent && targetSheetId.isEmpty()) continue

                onProgress("Parsing FDA 483 (${index + 1}/${fda483Pdfs.size}): ${pdfItem.name}")
                val tmpPdf = File(tempDir, "${pdfItem.id}.pdf")
                val dl = driveService.downloadPdfToFile(accessToken, pdfItem.id, tmpPdf)
                if (dl.isFailure) {
                    parseFailureCount++
                    continue
                }

                try {
                    val (text, usedOcr) = pdfStorage.extractTextWithOcrFallback(tmpPdf) { page, total ->
                        onProgress("OCR scanning ${pdfItem.name.take(22)} (p.$page/$total)...")
                    }
                    val records = Fda483PdfParser.parseObservations(text, pdfItem.name, pdfItem.id)
                    if (records.isEmpty()) {
                        scanned483Count++
                        AppErrorLogger.log(
                            "Fda483Parse",
                            "No readable text extracted from ${pdfItem.name} even after OCR (text length=${text.trim().length})."
                        )
                    } else {
                        if (usedOcr) {
                            onProgress("Extracted ${records.size} obs via OCR from ${pdfItem.name.take(22)}")
                        }
                        records.forEach { rec ->
                            repository.addLocal483Record(rec)
                            candidateRows.add(rec to pdfItem.name)
                        }
                        newlyParsed483Pdfs++
                    }
                    parsedThisRun.add(pdfItem to records.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    parseFailureCount++
                    AppErrorLogger.log("Fda483Parse", "Failed to parse ${pdfItem.name}", e)
                } finally {
                    tmpPdf.delete()
                }
            }

            // 3. Sync with the Google Sheet stored in "US FDA Bank" (if present).
            var appendedSheetRows = 0
            var importedFromSheet = 0
            var sheetUrl: String? = null
            if (chosenBankSheet != null) {
                sheetUrl = "https://docs.google.com/spreadsheets/d/${chosenBankSheet.id}/edit"
                onProgress("Updating Google Sheet: ${chosenBankSheet.name}...")
                val tabTitle = driveService.getFirstSheetTitle(accessToken, chosenBankSheet.id)
                val existingRows = driveService.readSheetRows(accessToken, chosenBankSheet.id, tabTitle)
                val headerMissing = existingRows.isEmpty() || existingRows.first().all { it.isBlank() }
                if (headerMissing) {
                    driveService.ensureHeaders(accessToken, chosenBankSheet.id, tabTitle, sheetHeaders)
                }

                val existingObsIds = existingRows.drop(if (headerMissing) 0 else 1)
                    .mapNotNull { it.getOrNull(0)?.trim()?.takeIf { s -> s.isNotEmpty() } }
                    .toSet()

                // Deduplicate within this batch as well as against existing Sheet rows.
                val rowsToAppend = candidateRows
                    .distinctBy { (rec, _) -> rec.obsNumber }
                    .filter { (rec, _) -> rec.obsNumber !in existingObsIds }
                    .map { (rec, sourceFile) ->
                        listOf(
                            rec.obsNumber,
                            rec.year.toString(),
                            rec.company,
                            rec.category,
                            rec.title,
                            rec.citation,
                            rec.summary,
                            rec.preventiveControl,
                            sourceFile
                        )
                    }
                if (rowsToAppend.isNotEmpty()) {
                    driveService.appendRows(accessToken, chosenBankSheet.id, tabTitle, rowsToAppend)
                    appendedSheetRows = rowsToAppend.size
                }

                // Mark PDFs as pushed ONLY after Sheet append succeeded.
                parsedThisRun.forEach { (pdfItem, count) ->
                    tracked483[pdfItem.id] = TrackedDrive483Pdf(
                        driveFileId = pdfItem.id,
                        fileName = pdfItem.name,
                        modifiedTime = pdfItem.modifiedTime,
                        parsedCount = count,
                        pushedSheetId = if (count > 0) chosenBankSheet.id else ""
                    )
                }

                // Also pull any Sheet-only 483 rows into local Room DB so offline search stays updated.
                val localObsIds = repository.getAll483Once().map { it.obsNumber }.toSet()
                existingRows.drop(if (headerMissing) 0 else 1).forEach { row ->
                    val obsId = row.getOrNull(0)?.trim().orEmpty()
                    val title = row.getOrNull(4)?.trim().orEmpty()
                    if (obsId.isNotEmpty() && title.isNotEmpty() && obsId !in localObsIds) {
                        repository.addLocal483Record(
                            Fda483RecordEntity(
                                obsNumber = obsId,
                                year = row.getOrNull(1)?.trim()?.toIntOrNull() ?: 2025,
                                company = row.getOrNull(2)?.trim().orEmpty().ifBlank { "FDA 483 Facility" },
                                category = row.getOrNull(3)?.trim().orEmpty().ifBlank { "Quality Control" },
                                title = title,
                                citation = row.getOrNull(5)?.trim().orEmpty().ifBlank { "21 CFR Part 211" },
                                summary = row.getOrNull(6)?.trim().orEmpty().ifBlank { title },
                                preventiveControl = row.getOrNull(7)?.trim().orEmpty(),
                                syncedToCloud = true
                            )
                        )
                        importedFromSheet++
                    }
                }
            } else {
                // Save parsed status with empty pushedSheetId so rows auto-push once a Google Sheet is linked.
                parsedThisRun.forEach { (pdfItem, count) ->
                    tracked483[pdfItem.id] = TrackedDrive483Pdf(
                        driveFileId = pdfItem.id,
                        fileName = pdfItem.name,
                        modifiedTime = pdfItem.modifiedTime,
                        parsedCount = count,
                        pushedSheetId = ""
                    )
                }
            }
            drivePrefs.saveTracked483Pdfs(tracked483)

            val warnings = buildList {
                if (chosenBankSheet == null && bankExcelFiles.isNotEmpty()) {
                    val excelName = bankExcelFiles.first().name
                    add("Found Excel file '$excelName' — Google Sheets API cannot edit .xlsx directly. Open it in Drive and tap File → Save as Google Sheets.")
                } else if (chosenBankSheet == null) {
                    add("No Google Sheet found in US FDA Bank folder. Create a Google Sheet inside US FDA Bank (or save an Excel file as Google Sheets).")
                }
                if (fda483Pdfs.isEmpty()) {
                    add("No PDFs found in a US FDA 483 folder inside the linked Drive root folder.")
                }
                if (scanned483Count > 0) {
                    add("$scanned483Count 483 PDF(s) appear to be scanned image-only (no readable text).")
                }
                if (parseFailureCount > 0) {
                    add("$parseFailureCount 483 PDF(s) failed to download or parse (check Error Log).")
                }
            }
            val warningText = warnings.joinToString(" ").takeIf { it.isNotBlank() }

            val now = System.currentTimeMillis()
            val stamp = SimpleDateFormat("dd MMM hh:mm a", Locale.getDefault()).format(Date(now))
            val summaryText = buildString {
                append("Synced $stamp • ")
                append("+$updatedGuidelineCount guideline(s), ")
                append("${fda483Pdfs.size} 483 PDF(s), ")
                append("+$appendedSheetRows row(s)")
            }
            drivePrefs.setConnected(true)
            drivePrefs.saveSyncSnapshot(
                label = summaryText,
                timestampMillis = now,
                bankSheetId = chosenBankSheet?.id,
                bankSheetName = chosenBankSheet?.name,
                bankSheetUrl = sheetUrl,
                guidelineCount = trackedGuidelines.size,
                parsed483Count = fda483Pdfs.size,
                guidelineSheetCount = guidelineSheets.size,
                error = warningText
            )

            Result.success(
                DriveSyncSummary(
                    newOrUpdatedGuidelines = updatedGuidelineCount,
                    parsed483Pdfs = newlyParsed483Pdfs,
                    newSheetRowsAppended = appendedSheetRows,
                    importedFromSheet = importedFromSheet,
                    warningMessage = warningText,
                    updatedState = drivePrefs.loadState()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppErrorLogger.log("DriveAutoSync", "Drive & Sheets sync failed", e)
            val errMsg = AppErrorLogger.formatUserError(e, "Google Drive sync failed.")
            drivePrefs.saveSyncSnapshot(
                label = drivePrefs.loadState().lastSyncLabel,
                timestampMillis = drivePrefs.getLastSyncTimeMillis(),
                bankSheetId = drivePrefs.loadState().linkedBankSheetId,
                bankSheetName = drivePrefs.loadState().linkedBankSheetName,
                bankSheetUrl = drivePrefs.loadState().linkedBankSheetUrl,
                guidelineCount = drivePrefs.loadTrackedGuidelines().size,
                parsed483Count = drivePrefs.loadTracked483Pdfs().size,
                guidelineSheetCount = drivePrefs.loadState().discoveredGuidelineSheetCount,
                error = errMsg
            )
            Result.failure(e)
        }
    }

    private suspend fun scanFolderRecursive(
        accessToken: String,
        folderId: String,
        folderPath: String,
        isIn483Folder: Boolean,
        isInBankFolder: Boolean,
        depth: Int,
        visitedFolders: MutableSet<String>,
        guidelinePdfs: MutableList<DriveItem>,
        guidelineSheets: MutableList<DriveItem>,
        fda483Pdfs: MutableList<DriveItem>,
        bankSheets: MutableList<DriveItem>,
        bankExcelFiles: MutableList<DriveItem>
    ) {
        if (depth > 4 || !visitedFolders.add(folderId)) return
        val items = driveService.listFolderItems(accessToken, folderId, folderPath)
        for (item in items) {
            when {
                item.isFolder -> {
                    val normName = item.name.lowercase()
                        .replace(Regex("[_\\-]+"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    val childIsBank = isInBankFolder ||
                        ("fda" in normName && "bank" in normName) ||
                        normName == "bank"
                    val childIs483 = !childIsBank && (isIn483Folder || "483" in normName)
                    val childPath = if (folderPath.isBlank()) item.name else "$folderPath/${item.name}"
                    scanFolderRecursive(
                        accessToken = accessToken,
                        folderId = item.id,
                        folderPath = childPath,
                        isIn483Folder = childIs483,
                        isInBankFolder = childIsBank,
                        depth = depth + 1,
                        visitedFolders = visitedFolders,
                        guidelinePdfs = guidelinePdfs,
                        guidelineSheets = guidelineSheets,
                        fda483Pdfs = fda483Pdfs,
                        bankSheets = bankSheets,
                        bankExcelFiles = bankExcelFiles
                    )
                }
                item.isPdf -> {
                    if (isIn483Folder) fda483Pdfs.add(item)
                    else guidelinePdfs.add(item)
                }
                item.isGoogleSheet -> {
                    if (isInBankFolder) bankSheets.add(item)
                    else guidelineSheets.add(item)
                }
                item.isExcelFile -> {
                    if (isInBankFolder || item.name.contains("fda", ignoreCase = true) || item.name.contains("483", ignoreCase = true)) {
                        bankExcelFiles.add(item)
                    }
                }
            }
        }
    }
}
