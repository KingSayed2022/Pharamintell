package com.example.data.repository

import android.content.Context
import com.example.core.AppErrorLogger
import com.example.data.local.DriveSyncPreferences
import com.example.data.local.DriveSyncState
import com.example.data.local.OpenRouterPreferences
import com.example.data.local.PdfStorageManager
import com.example.data.local.TrackedDrive483Pdf
import com.example.data.local.TrackedDriveGuideline
import com.example.data.model.AiProviderMode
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
    private val driveService: GoogleDriveSheetsService = GoogleDriveSheetsService(),
    private val openRouterPrefs: OpenRouterPreferences = OpenRouterPreferences(context),
    private val openRouterService: OpenRouterService = OpenRouterService(),
    private val aiService: AiComplianceService = AiComplianceService()
) {

    private val sheetHeaders = listOf(
        "Observation #",
        "Auditor Name(s)",
        "Citation / Observation Title",
        "Year",
        "Inspection Dates",
        "Firm Name",
        "FEI Number",
        "Key References (Protocols/SOPs/Equip)",
        "Summary of Specific Findings",
        "Category",
        "Status"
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
            val targetSheetTag = if (targetSheetId.isNotEmpty()) "$targetSheetId:$PARSER_VERSION" else ""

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

            // 2. Extract new, updated, OR older-parser-version PDFs inside "US FDA 483".
            val tracked483 = drivePrefs.loadTracked483Pdfs().toMutableMap()
            var newlyParsed483Pdfs = 0
            var scanned483Count = 0
            var parseFailureCount = 0
            var aiExtractedPdfCount = 0
            var lastEngineLabel = "On-device"
            val candidateObservations = mutableListOf<Parsed483Observation>()
            val parsedThisRun = mutableListOf<Pair<DriveItem, Int>>()
            val tempDir = File(context.cacheDir, "fda483_tmp").apply { mkdirs() }

            for ((index, pdfItem) in fda483Pdfs.withIndex()) {
                val existing = tracked483[pdfItem.id]
                val alreadyParsedCurrent = existing != null && existing.modifiedTime == pdfItem.modifiedTime
                val alreadyPushedCurrentVersion = targetSheetTag.isNotEmpty() && existing?.pushedSheetId == targetSheetTag
                if (alreadyParsedCurrent && alreadyPushedCurrentVersion) continue
                if (alreadyParsedCurrent && targetSheetTag.isEmpty() && (existing?.parsedCount ?: 0) > 0) continue

                onProgress("Reading FDA 483 (${index + 1}/${fda483Pdfs.size}): ${pdfItem.name}")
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
                    if (text.trim().length < 40) {
                        scanned483Count++
                        AppErrorLogger.log(
                            "Fda483Parse",
                            "No readable text extracted from ${pdfItem.name} even after OCR (text length=${text.trim().length})."
                        )
                        parsedThisRun.add(pdfItem to 0)
                        continue
                    }

                    if (usedOcr) {
                        onProgress("Structuring OCR text with AI: ${pdfItem.name.take(22)}...")
                    } else {
                        onProgress("Structuring FDA 483 with AI: ${pdfItem.name.take(22)}...")
                    }

                    val (observations, engineUsed) = extractObservationsSmart(
                        rawText = text,
                        sourceFileName = pdfItem.name,
                        driveFileId = pdfItem.id
                    )
                    lastEngineLabel = engineUsed
                    if (engineUsed.startsWith("AI")) aiExtractedPdfCount++

                    if (observations.isEmpty()) {
                        scanned483Count++
                    } else {
                        observations.forEach { obs ->
                            repository.addLocal483Record(obs.record)
                            candidateObservations.add(obs)
                        }
                        newlyParsed483Pdfs++
                    }
                    parsedThisRun.add(pdfItem to observations.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    parseFailureCount++
                    AppErrorLogger.log("Fda483Parse", "Failed to parse ${pdfItem.name}", e)
                } finally {
                    tmpPdf.delete()
                }
            }

            // 3. Sync with the Google Sheet stored in "US FDA Bank" using Row 1 dynamic column mapping.
            var appendedSheetRows = 0
            var importedFromSheet = 0
            var sheetUrl: String? = null
            if (chosenBankSheet != null) {
                sheetUrl = "https://docs.google.com/spreadsheets/d/${chosenBankSheet.id}/edit"
                onProgress("Updating Google Sheet: ${chosenBankSheet.name}...")
                val tabTitle = driveService.getFirstSheetTitle(accessToken, chosenBankSheet.id)
                val existingRows = driveService.readSheetRows(accessToken, chosenBankSheet.id, tabTitle, "A:Z")
                val headerMissing = existingRows.isEmpty() || existingRows.first().all { it.isBlank() }
                val activeHeaders = if (headerMissing) {
                    driveService.ensureHeaders(accessToken, chosenBankSheet.id, tabTitle, sheetHeaders)
                    sheetHeaders
                } else {
                    existingRows.first().map { it.trim() }
                }

                val obsColIndex = findHeaderIndex(activeHeaders) { h ->
                    ("obs" in h && ("#" in h || "num" in h || "id" in h || "no" in h)) || h == "id"
                }.takeIf { it >= 0 } ?: 0
                val yearIdx = findHeaderIndex(activeHeaders) { h -> "year" in h }
                val datesIdx = findHeaderIndex(activeHeaders) { h -> ("inspection" in h && "date" in h) || "date(s)" in h || h == "dates" || h == "date" }
                val companyIdx = findHeaderIndex(activeHeaders) { h -> "firm" in h || "company" in h || "site" in h || "facility" in h || "establishment" in h }
                val feiIdx = findHeaderIndex(activeHeaders) { h -> "fei" in h }
                val categoryIdx = findHeaderIndex(activeHeaders) { h -> "category" in h || "system" in h || "area" in h || "domain" in h }
                val titleIdx = findHeaderIndex(activeHeaders) { h -> "title" in h || ("observation" in h && "#" !in h && "num" !in h) }
                val citationIdx = findHeaderIndex(activeHeaders) { h -> h == "cfr" || h == "citation" || "regulation" in h }
                val summaryIdx = findHeaderIndex(activeHeaders) { h -> "summary" in h || "finding" in h || "description" in h || "detail" in h }
                val refsIdx = findHeaderIndex(activeHeaders) { h -> "reference" in h || "protocol" in h || "sop" in h || "equip" in h }

                val dataRows = existingRows.drop(if (headerMissing) 0 else 1)

                // Composite deduplication key so two different companies can both have Observation # 1, 2, 3.
                val existingCompositeKeys = dataRows.mapNotNull { row ->
                    val obsVal = row.getOrNull(obsColIndex)?.trim().orEmpty()
                    if (obsVal.isEmpty()) return@mapNotNull null
                    val firmVal = if (companyIdx >= 0) row.getOrNull(companyIdx)?.trim().orEmpty() else ""
                    val feiVal = if (feiIdx >= 0) row.getOrNull(feiIdx)?.trim().orEmpty() else ""
                    val dateVal = if (datesIdx >= 0) row.getOrNull(datesIdx)?.trim().orEmpty() else ""
                    val yearVal = if (yearIdx >= 0) row.getOrNull(yearIdx)?.trim().orEmpty() else ""
                    compositeKey(feiVal.ifBlank { firmVal }, dateVal.ifBlank { yearVal }, obsVal)
                }.toSet()

                val rowsToAppend = candidateObservations
                    .distinctBy { compositeKey(it.feiNumber.ifBlank { it.record.company }, it.inspectionDates.ifBlank { it.record.year.toString() }, it.obsSeqNumber) }
                    .filter { obs ->
                        val key = compositeKey(
                            obs.feiNumber.ifBlank { obs.record.company },
                            obs.inspectionDates.ifBlank { obs.record.year.toString() },
                            obs.obsSeqNumber
                        )
                        key !in existingCompositeKeys
                    }
                    .map { obs -> mapObservationToRow(activeHeaders, obs) }

                if (rowsToAppend.isNotEmpty()) {
                    driveService.appendRows(
                        accessToken = accessToken,
                        spreadsheetId = chosenBankSheet.id,
                        sheetTitle = tabTitle,
                        rows = rowsToAppend,
                        columnCount = activeHeaders.size
                    )
                    appendedSheetRows = rowsToAppend.size
                }

                // Mark PDFs as pushed with parser version ONLY after Sheet append succeeded.
                parsedThisRun.forEach { (pdfItem, count) ->
                    tracked483[pdfItem.id] = TrackedDrive483Pdf(
                        driveFileId = pdfItem.id,
                        fileName = pdfItem.name,
                        modifiedTime = pdfItem.modifiedTime,
                        parsedCount = count,
                        pushedSheetId = if (count > 0) targetSheetTag else ""
                    )
                }

                // Pull Sheet-only rows into local Room DB using deterministic local IDs.
                val localObsIds = repository.getAll483Once().map { it.obsNumber }.toSet()
                dataRows.forEachIndexed { rowIdx, row ->
                    val rawObs = row.getOrNull(obsColIndex)?.trim().orEmpty()
                    val title = if (titleIdx >= 0) row.getOrNull(titleIdx)?.trim().orEmpty() else ""
                    val firm = (if (companyIdx >= 0) row.getOrNull(companyIdx)?.trim() else null).orEmpty().ifBlank { "FDA 483 Facility" }
                    val localId = if (rawObs.startsWith("483-")) rawObs else "SHEET-${firm.take(8).uppercase().replace(Regex("[^A-Z0-9]"), "")}-${rawObs.ifBlank { (rowIdx + 1).toString() }}"
                    if (rawObs.isNotEmpty() && title.isNotEmpty() && localId !in localObsIds) {
                        repository.addLocal483Record(
                            Fda483RecordEntity(
                                obsNumber = localId,
                                year = (if (yearIdx >= 0) row.getOrNull(yearIdx)?.trim()?.toIntOrNull() else null) ?: 2026,
                                company = firm,
                                category = (if (categoryIdx >= 0) row.getOrNull(categoryIdx)?.trim() else null).orEmpty().ifBlank { "Quality Control" },
                                title = title,
                                citation = (if (citationIdx >= 0) row.getOrNull(citationIdx)?.trim() else null).orEmpty().ifBlank { "21 CFR Part 211" },
                                summary = (if (summaryIdx >= 0) row.getOrNull(summaryIdx)?.trim() else null).orEmpty().ifBlank { title },
                                preventiveControl = (if (refsIdx >= 0) row.getOrNull(refsIdx)?.trim() else null).orEmpty(),
                                syncedToCloud = true
                            )
                        )
                        importedFromSheet++
                    }
                }
            } else {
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
                    add("$scanned483Count 483 PDF(s) had no readable text even after OCR.")
                }
                if (parseFailureCount > 0) {
                    add("$parseFailureCount 483 PDF(s) failed to download or parse (check Error Log).")
                }
            }
            val warningText = warnings.joinToString(" ").takeIf { it.isNotBlank() }

            val now = System.currentTimeMillis()
            val stamp = SimpleDateFormat("dd MMM hh:mm a", Locale.getDefault()).format(Date(now))
            val engineTag = if (newlyParsed483Pdfs > 0) " • $lastEngineLabel" else ""
            val summaryText = buildString {
                append("Synced $stamp • ")
                append("+$updatedGuidelineCount guideline(s), ")
                append("${fda483Pdfs.size} 483 PDF(s), ")
                append("+$appendedSheetRows row(s)")
                append(engineTag)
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

    /**
     * Extracts structured 11-column FDA 483 observations using the user's chosen AI mode
     * (OpenRouter or Gemini), falling back cleanly to the deterministic on-device parser
     * if Offline Search is active or if the AI call fails/times out.
     */
    private suspend fun extractObservationsSmart(
        rawText: String,
        sourceFileName: String,
        driveFileId: String
    ): Pair<List<Parsed483Observation>, String> {
        val mode = openRouterPrefs.loadProviderMode()
        val openRouterKey = openRouterPrefs.getEffectiveApiKey()

        if (mode == AiProviderMode.OPENROUTER && openRouterKey.isNotBlank()) {
            val aiResult = runCatching {
                openRouterService.extractStructured483Observations(
                    apiKey = openRouterKey,
                    preferredModelId = openRouterPrefs.loadSelectedModelId(),
                    autoSwitch = openRouterPrefs.loadAutoSwitch(),
                    cachedModels = openRouterPrefs.loadCachedModels(),
                    rawText = rawText,
                    sourceFileName = sourceFileName,
                    driveFileId = driveFileId
                )
            }.onFailure { e ->
                if (e is CancellationException) throw e
                AppErrorLogger.log("Fda483Ai", "OpenRouter extraction failed for $sourceFileName; using local parser", e)
            }.getOrNull()
            if (aiResult != null && aiResult.data.isNotEmpty()) {
                return aiResult.data to "AI (OpenRouter)"
            }
        } else if (mode == AiProviderMode.GEMINI) {
            val aiResult = runCatching {
                aiService.extractStructured483Observations(
                    rawText = rawText,
                    sourceFileName = sourceFileName,
                    driveFileId = driveFileId
                )
            }.onFailure { e ->
                if (e is CancellationException) throw e
                AppErrorLogger.log("Fda483Ai", "Gemini extraction failed for $sourceFileName; using local parser", e)
            }.getOrNull()
            if (!aiResult.isNullOrEmpty()) {
                return aiResult to "AI (Gemini)"
            }
        }

        // Deterministic fallback keeps Offline mode and error cases 100% functional.
        return Fda483PdfParser.parseObservationsDetailed(rawText, sourceFileName, driveFileId) to "On-device parser"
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

    private fun compositeKey(firmOrFei: String, datesOrYear: String, obsNum: String): String {
        val f = firmOrFei.lowercase().replace(Regex("[^a-z0-9]"), "").take(24)
        val d = datesOrYear.lowercase().replace(Regex("[^0-9]"), "")
        val o = obsNum.lowercase().replace(Regex("^0+"), "").ifBlank { "0" }
        return "$f|$d|$o"
    }

    private fun findHeaderIndex(headers: List<String>, predicate: (String) -> Boolean): Int =
        headers.indexOfFirst { predicate(normalizeHeader(it)) }

    private fun normalizeHeader(header: String): String =
        header.lowercase()
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun mapObservationToRow(headers: List<String>, obs: Parsed483Observation): List<String> {
        val rec = obs.record
        return headers.map { rawHeader ->
            val h = normalizeHeader(rawHeader)
            when {
                h.isEmpty() -> ""
                ("obs" in h && ("#" in h || "num" in h || "id" in h || "no" in h)) || h == "id" || h == "record id" ->
                    obs.obsSeqNumber
                "auditor" in h || "investigator" in h || "inspector" in h ->
                    obs.auditorNames
                ("inspection" in h && "date" in h) || "date(s)" in h || h == "dates" || h == "date" ->
                    obs.inspectionDates
                h == "year" || "year" in h ->
                    rec.year.toString()
                "firm" in h || "company" in h || "site" in h || "facility" in h || "manufacturer" in h || "establishment" in h ->
                    rec.company
                "fei" in h ->
                    obs.feiNumber
                "reference" in h || "protocol" in h || "sop" in h || "equip" in h ->
                    obs.keyReferences
                "location" in h || "city" in h || "country" in h || "address" in h || "state" in h ->
                    obs.location
                "category" in h || "subsystem" in h || "system" in h || "domain" in h || "area" in h || h == "type" ->
                    rec.category
                ("citation" in h && ("title" in h || "observation" in h)) || h == "title" || "heading" in h ->
                    obs.citationTitle
                h == "cfr" || h == "citation" || "regulation" in h || "clause" in h ->
                    rec.citation
                "summary" in h || "finding" in h || "description" in h || "detail" in h || "excerpt" in h ->
                    rec.summary
                "status" in h ->
                    obs.status
                "preventive" in h || "capa" in h || "remediation" in h || "mitigation" in h || "control" in h || "recommendation" in h || "action" in h ->
                    rec.preventiveControl
                "source" in h || "pdf" in h || "file" in h || "document" in h ->
                    obs.sourceFileName
                else -> ""
            }
        }
    }

    private companion object {
        const val PARSER_VERSION = "v3"
    }
}
