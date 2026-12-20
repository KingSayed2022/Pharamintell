package com.example.data.repository

import com.example.core.AppErrorLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class DriveItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val modifiedTime: String,
    val sizeBytes: Long,
    val folderPath: String
) {
    val isFolder: Boolean get() = mimeType == MIME_FOLDER
    val isPdf: Boolean get() = mimeType == MIME_PDF || name.endsWith(".pdf", ignoreCase = true)
    val isGoogleSheet: Boolean get() = mimeType == MIME_SHEET
    val isExcelFile: Boolean
        get() = mimeType == MIME_XLSX ||
            mimeType == MIME_XLS ||
            name.endsWith(".xlsx", ignoreCase = true) ||
            name.endsWith(".xls", ignoreCase = true)

    companion object {
        const val MIME_FOLDER = "application/vnd.google-apps.folder"
        const val MIME_PDF = "application/pdf"
        const val MIME_SHEET = "application/vnd.google-apps.spreadsheet"
        const val MIME_SHORTCUT = "application/vnd.google-apps.shortcut"
        const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        const val MIME_XLS = "application/vnd.ms-excel"
    }
}

class GoogleApiHttpException(val code: Int, message: String) : IOException(message)

class GoogleDriveSheetsService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
) {

    suspend fun listFolderItems(
        accessToken: String,
        folderId: String,
        folderPath: String = ""
    ): List<DriveItem> = withContext(Dispatchers.IO) {
        val safeId = validateDriveId(folderId)
        val collected = mutableListOf<DriveItem>()
        var pageToken: String? = null

        do {
            val query = URLEncoder.encode("'$safeId' in parents and trashed = false", "UTF-8")
            val fields = URLEncoder.encode(
                "nextPageToken,files(id,name,mimeType,modifiedTime,size,shortcutDetails(targetId,targetMimeType))",
                "UTF-8"
            )
            val tokenParam = pageToken?.let { "&pageToken=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val url = "$DRIVE_API_BASE/files?q=$query&pageSize=100&fields=$fields&includeItemsFromAllDrives=true&supportsAllDrives=true$tokenParam"

            val request = Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $accessToken")
                .build()

            val body = executeForBody(request, accessToken)
            val root = JSONObject(body)
            val files = root.optJSONArray("files") ?: JSONArray()
            for (i in 0 until files.length()) {
                val obj = files.optJSONObject(i) ?: continue
                var id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                var mimeType = obj.optString("mimeType")
                if (mimeType == DriveItem.MIME_SHORTCUT) {
                    val details = obj.optJSONObject("shortcutDetails")
                    val targetId = details?.optString("targetId")?.trim().orEmpty()
                    val targetMime = details?.optString("targetMimeType")?.trim().orEmpty()
                    if (targetId.isNotEmpty() && targetMime.isNotEmpty()) {
                        id = targetId
                        mimeType = targetMime
                    }
                }
                if (id.isEmpty() || name.isEmpty()) continue
                collected.add(
                    DriveItem(
                        id = id,
                        name = name,
                        mimeType = mimeType,
                        modifiedTime = obj.optString("modifiedTime"),
                        sizeBytes = obj.optString("size").toLongOrNull() ?: 0L,
                        folderPath = folderPath
                    )
                )
            }
            pageToken = root.optString("nextPageToken").takeIf { it.isNotBlank() }
        } while (pageToken != null && collected.size < 300)

        collected
    }

    suspend fun downloadPdfToFile(
        accessToken: String,
        fileId: String,
        destinationFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val safeId = validateDriveId(fileId)
            val url = "$DRIVE_API_BASE/files/$safeId?alt=media&supportsAllDrives=true&acknowledgeAbuse=true"
            val request = Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $accessToken")
                .build()

            val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
            var contentType = ""
            client.newCall(request).execute().use { response ->
                contentType = response.header("Content-Type").orEmpty()
                if (!response.isSuccessful) {
                    val err = sanitize(response.body?.string().orEmpty().take(200), accessToken)
                    throw GoogleApiHttpException(response.code, "Drive download failed (HTTP ${response.code}): $err")
                }
                val stream = response.body?.byteStream()
                    ?: throw IOException("Empty PDF response stream.")
                tempFile.outputStream().use { out ->
                    stream.copyTo(out)
                }
            }

            if (tempFile.length() < 16L) {
                tempFile.delete()
                return@withContext Result.failure(IOException("Downloaded PDF is empty or truncated."))
            }

            val headerBytes = tempFile.inputStream().use { input ->
                val buf = ByteArray(minOf(1024L, tempFile.length()).toInt())
                val read = input.read(buf)
                if (read > 0) buf.copyOf(read) else ByteArray(0)
            }
            val headerAscii = String(headerBytes, Charsets.ISO_8859_1)
            if (!headerAscii.contains("%PDF-")) {
                val preview = sanitize(
                    headerAscii.replace(Regex("\\s+"), " ").trim().take(160),
                    accessToken
                )
                val sizeBytes = tempFile.length()
                tempFile.delete()
                val msg = "File is not a valid PDF (type=$contentType, bytes=$sizeBytes): $preview"
                throw IOException(msg)
            }

            if (destinationFile.exists()) destinationFile.delete()
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            Result.success(destinationFile)
        } catch (e: Exception) {
            AppErrorLogger.log("DriveDownload", "Failed downloading PDF $fileId", e)
            Result.failure(e)
        }
    }

    suspend fun getAccountEmail(accessToken: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$DRIVE_API_BASE/about?fields=user(emailAddress)")
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        val body = executeForBody(request, accessToken)
        JSONObject(body)
            .optJSONObject("user")
            ?.optString("emailAddress")
            ?.trim()
            ?.takeIf { it.contains("@") }
    }

    suspend fun getFirstSheetTitle(accessToken: String, spreadsheetId: String): String =
        getFirstSheetInfo(accessToken, spreadsheetId).second

    suspend fun getFirstSheetInfo(accessToken: String, spreadsheetId: String): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val safeId = validateDriveId(spreadsheetId)
            val fields = URLEncoder.encode("properties.title,sheets.properties(sheetId,title)", "UTF-8")
            val url = "$SHEETS_API_BASE/spreadsheets/$safeId?fields=$fields"
            val request = Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $accessToken")
                .build()
            val body = executeForBody(request, accessToken)
            val root = JSONObject(body)
            val props = root.optJSONArray("sheets")
                ?.optJSONObject(0)
                ?.optJSONObject("properties")
            val sheetId = props?.optInt("sheetId", 0) ?: 0
            val title = props?.optString("title")?.takeIf { it.isNotBlank() } ?: "Sheet1"
            sheetId to title
        }

    suspend fun ensureTabExists(
        accessToken: String,
        spreadsheetId: String,
        desiredTitle: String
    ): String = withContext(Dispatchers.IO) {
        val safeId = validateDriveId(spreadsheetId)
        val fields = URLEncoder.encode("sheets.properties.title", "UTF-8")
        val getUrl = "$SHEETS_API_BASE/spreadsheets/$safeId?fields=$fields"
        val getReq = Request.Builder()
            .url(getUrl)
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        val body = executeForBody(getReq, accessToken)
        val sheets = JSONObject(body).optJSONArray("sheets") ?: JSONArray()
        for (i in 0 until sheets.length()) {
            val title = sheets.optJSONObject(i)
                ?.optJSONObject("properties")
                ?.optString("title")
                .orEmpty()
            if (title.equals(desiredTitle, ignoreCase = true)) {
                return@withContext title
            }
        }

        val addSheetBody = JSONObject()
            .put(
                "requests",
                JSONArray().put(
                    JSONObject().put(
                        "addSheet",
                        JSONObject().put(
                            "properties",
                            JSONObject().put("title", desiredTitle)
                        )
                    )
                )
            )
            .toString()
        val postUrl = "$SHEETS_API_BASE/spreadsheets/$safeId:batchUpdate"
        val postReq = Request.Builder()
            .url(postUrl)
            .post(addSheetBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $accessToken")
            .build()
        executeForBody(postReq, accessToken)
        desiredTitle
    }

    suspend fun readSheetRows(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String,
        rangeCols: String = "A:Z"
    ): List<List<String>> = withContext(Dispatchers.IO) {
        val safeId = validateDriveId(spreadsheetId)
        val encodedRange = URLEncoder.encode("${escapeSheetName(sheetTitle)}!$rangeCols", "UTF-8")
        val url = "$SHEETS_API_BASE/spreadsheets/$safeId/values/$encodedRange"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        val body = executeForBody(request, accessToken)
        val values = JSONObject(body).optJSONArray("values") ?: return@withContext emptyList()
        buildList {
            for (r in 0 until values.length()) {
                val rowArr = values.optJSONArray(r) ?: continue
                add(List(rowArr.length()) { c -> rowArr.optString(c, "") })
            }
        }
    }

    suspend fun ensureHeaders(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String,
        headers: List<String>
    ) = withContext(Dispatchers.IO) {
        val safeId = validateDriveId(spreadsheetId)
        val endCol = toColumnLetter(headers.size.coerceAtLeast(1))
        val encodedRange = URLEncoder.encode("${escapeSheetName(sheetTitle)}!A1:${endCol}1", "UTF-8")
        val url = "$SHEETS_API_BASE/spreadsheets/$safeId/values/$encodedRange?valueInputOption=RAW"
        val row = JSONArray().apply { headers.forEach { put(it) } }
        val payload = JSONObject().put("values", JSONArray().put(row)).toString()
        val request = Request.Builder()
            .url(url)
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $accessToken")
            .build()
        executeForBody(request, accessToken)
    }

    suspend fun appendRows(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String,
        rows: List<List<String>>,
        columnCount: Int = 9
    ) = withContext(Dispatchers.IO) {
        if (rows.isEmpty()) return@withContext
        val safeId = validateDriveId(spreadsheetId)
        val maxCols = maxOf(columnCount, rows.maxOfOrNull { it.size } ?: 1).coerceIn(1, 26)
        val endCol = toColumnLetter(maxCols)
        val encodedRange = URLEncoder.encode("${escapeSheetName(sheetTitle)}!A:$endCol", "UTF-8")
        // valueInputOption=RAW prevents untrusted PDF text from being interpreted as spreadsheet formulas.
        val url = "$SHEETS_API_BASE/spreadsheets/$safeId/values/$encodedRange:append?valueInputOption=RAW&insertDataOption=INSERT_ROWS"
        val matrix = JSONArray()
        rows.forEach { row ->
            val arr = JSONArray()
            row.forEach { arr.put(it.take(2500)) }
            matrix.put(arr)
        }
        val payload = JSONObject().put("values", matrix).toString()
        val request = Request.Builder()
            .url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $accessToken")
            .build()
        executeForBody(request, accessToken)
    }

    /**
     * Writes rows explicitly starting at Column A of [startRowOneBased], avoiding
     * Google Sheets :append table-offset guessing when earlier rows have uneven widths.
     */
    suspend fun writeRowsAt(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String,
        startRowOneBased: Int,
        rows: List<List<String>>,
        columnCount: Int
    ) = withContext(Dispatchers.IO) {
        if (rows.isEmpty()) return@withContext
        val safeId = validateDriveId(spreadsheetId)
        val safeStart = startRowOneBased.coerceAtLeast(1)
        val maxCols = maxOf(columnCount, rows.maxOfOrNull { it.size } ?: 1).coerceIn(1, 26)
        val endCol = toColumnLetter(maxCols)
        val endRow = safeStart + rows.size - 1
        val encodedRange = URLEncoder.encode("${escapeSheetName(sheetTitle)}!A$safeStart:$endCol$endRow", "UTF-8")
        val url = "$SHEETS_API_BASE/spreadsheets/$safeId/values/$encodedRange?valueInputOption=RAW"
        val matrix = JSONArray()
        rows.forEach { row ->
            val arr = JSONArray()
            for (c in 0 until maxCols) {
                arr.put(row.getOrNull(c).orEmpty().take(2500))
            }
            matrix.put(arr)
        }
        val payload = JSONObject().put("values", matrix).toString()
        val request = Request.Builder()
            .url(url)
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $accessToken")
            .build()
        executeForBody(request, accessToken)
    }

    suspend fun deleteRowsByIndices(
        accessToken: String,
        spreadsheetId: String,
        sheetId: Int,
        rowIndicesZeroBased: List<Int>
    ) = withContext(Dispatchers.IO) {
        val sortedDesc = rowIndicesZeroBased.filter { it >= 0 }.distinct().sortedDescending()
        if (sortedDesc.isEmpty()) return@withContext
        val safeId = validateDriveId(spreadsheetId)
        val requests = JSONArray()
        sortedDesc.forEach { rowIdx ->
            requests.put(
                JSONObject().put(
                    "deleteDimension",
                    JSONObject().put(
                        "range",
                        JSONObject()
                            .put("sheetId", sheetId)
                            .put("dimension", "ROWS")
                            .put("startIndex", rowIdx)
                            .put("endIndex", rowIdx + 1)
                    )
                )
            )
        }
        val payload = JSONObject().put("requests", requests).toString()
        val request = Request.Builder()
            .url("$SHEETS_API_BASE/spreadsheets/$safeId:batchUpdate")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $accessToken")
            .build()
        executeForBody(request, accessToken)
    }

    private fun toColumnLetter(oneBasedCol: Int): String {
        var n = oneBasedCol.coerceAtLeast(1)
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A' + rem))
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    private fun executeForBody(request: Request, accessToken: String): String {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val rawMsg = extractGoogleApiError(body, "HTTP ${response.code}")
                val helpfulMsg = if (response.code == 403 && request.method != "GET") {
                    "$rawMsg — Make sure the Google Sheet is shared with Editor permission."
                } else {
                    rawMsg
                }
                throw GoogleApiHttpException(response.code, sanitize(helpfulMsg, accessToken))
            }
            return body
        }
    }

    private fun extractGoogleApiError(body: String, fallback: String): String =
        runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback).take(220)

    private fun sanitize(text: String, secret: String): String =
        if (secret.isBlank()) text else text.replace(secret, "[REDACTED]")

    private fun escapeSheetName(name: String): String =
        "'${name.replace("'", "''")}'"

    private fun validateDriveId(id: String): String {
        val clean = id.trim()
        require(SAFE_DRIVE_ID_REGEX.matches(clean)) { "Invalid Google Drive file or folder ID." }
        return clean
    }

    private companion object {
        const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        const val SHEETS_API_BASE = "https://sheets.googleapis.com/v4"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val SAFE_DRIVE_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,120}$")
    }
}
