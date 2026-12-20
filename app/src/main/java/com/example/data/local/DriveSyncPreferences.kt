package com.example.data.local

import android.content.Context
import org.json.JSONObject

data class TrackedDriveGuideline(
    val driveFileId: String,
    val fileName: String,
    val modifiedTime: String,
    val roomPdfId: Long,
    val localPath: String
)

data class TrackedDrive483Pdf(
    val driveFileId: String,
    val fileName: String,
    val modifiedTime: String,
    val parsedCount: Int,
    val pushedSheetId: String = ""
)

data class DriveSyncState(
    val rootFolderId: String = DriveSyncPreferences.DEFAULT_ROOT_FOLDER_ID,
    val autoSyncEnabled: Boolean = true,
    val isConnected: Boolean = false,
    val isSyncing: Boolean = false,
    val progressText: String = "",
    val lastSyncTimeMillis: Long = 0L,
    val lastSyncLabel: String = "Not synced with Google Drive yet",
    val linkedBankSheetId: String? = null,
    val linkedBankSheetName: String? = null,
    val linkedBankSheetUrl: String? = null,
    val indexedGuidelineCount: Int = 0,
    val parsed483PdfCount: Int = 0,
    val discoveredGuidelineSheetCount: Int = 0,
    val syncedAccountEmail: String? = null,
    val lastError: String? = null
)

data class WarningLettersSyncState(
    val weeklyEnabled: Boolean = true,
    val pharmaOnly: Boolean = true,
    val isSyncing: Boolean = false,
    val progressText: String = "",
    val lastSyncTimeMillis: Long = 0L,
    val lastSyncLabel: String = "Not synced with FDA.gov yet",
    val trackedLetterCount: Int = 0,
    val lastError: String? = null
)

class DriveSyncPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun getRootFolderId(): String =
        prefs.getString(KEY_ROOT_FOLDER_ID, null)
            ?.takeIf { DRIVE_ID_REGEX.matches(it) }
            ?: DEFAULT_ROOT_FOLDER_ID

    fun saveRootFolderId(rawInput: String): String? {
        val extracted = extractDriveFolderId(rawInput) ?: return null
        prefs.edit().putString(KEY_ROOT_FOLDER_ID, extracted).apply()
        return extracted
    }

    fun isAutoSyncEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_SYNC, true)

    fun setAutoSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SYNC, enabled).apply()
    }

    fun isConnected(): Boolean = prefs.getBoolean(KEY_CONNECTED, false)

    fun setConnected(connected: Boolean) {
        prefs.edit().putBoolean(KEY_CONNECTED, connected).apply()
    }

    fun getLastSyncTimeMillis(): Long = prefs.getLong(KEY_LAST_SYNC_MILLIS, 0L)

    fun getSyncedAccountEmail(): String? =
        prefs.getString(KEY_SYNCED_ACCOUNT_EMAIL, null)?.takeIf { it.isNotBlank() }

    fun saveSyncedAccountEmail(email: String?) {
        val clean = email?.trim().orEmpty()
        prefs.edit().apply {
            if (clean.isEmpty()) remove(KEY_SYNCED_ACCOUNT_EMAIL)
            else putString(KEY_SYNCED_ACCOUNT_EMAIL, clean)
        }.apply()
    }

    fun saveSyncSnapshot(
        label: String,
        timestampMillis: Long,
        bankSheetId: String?,
        bankSheetName: String?,
        bankSheetUrl: String?,
        guidelineCount: Int,
        parsed483Count: Int,
        guidelineSheetCount: Int,
        error: String?
    ) {
        prefs.edit()
            .putString(KEY_LAST_SYNC_LABEL, label)
            .putLong(KEY_LAST_SYNC_MILLIS, timestampMillis)
            .putString(KEY_BANK_SHEET_ID, bankSheetId)
            .putString(KEY_BANK_SHEET_NAME, bankSheetName)
            .putString(KEY_BANK_SHEET_URL, bankSheetUrl)
            .putInt(KEY_GUIDELINE_COUNT, guidelineCount)
            .putInt(KEY_PARSED_483_COUNT, parsed483Count)
            .putInt(KEY_GUIDELINE_SHEET_COUNT, guidelineSheetCount)
            .putString(KEY_LAST_ERROR, error)
            .apply()
    }

    fun loadState(isSyncing: Boolean = false, progressText: String = ""): DriveSyncState = DriveSyncState(
        rootFolderId = getRootFolderId(),
        autoSyncEnabled = isAutoSyncEnabled(),
        isConnected = isConnected(),
        isSyncing = isSyncing,
        progressText = progressText,
        lastSyncTimeMillis = getLastSyncTimeMillis(),
        lastSyncLabel = prefs.getString(KEY_LAST_SYNC_LABEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: "Not synced with Google Drive yet",
        linkedBankSheetId = prefs.getString(KEY_BANK_SHEET_ID, null)?.takeIf { it.isNotBlank() },
        linkedBankSheetName = prefs.getString(KEY_BANK_SHEET_NAME, null)?.takeIf { it.isNotBlank() },
        linkedBankSheetUrl = prefs.getString(KEY_BANK_SHEET_URL, null)?.takeIf { it.isNotBlank() },
        indexedGuidelineCount = prefs.getInt(KEY_GUIDELINE_COUNT, 0),
        parsed483PdfCount = prefs.getInt(KEY_PARSED_483_COUNT, 0),
        discoveredGuidelineSheetCount = prefs.getInt(KEY_GUIDELINE_SHEET_COUNT, 0),
        syncedAccountEmail = getSyncedAccountEmail(),
        lastError = prefs.getString(KEY_LAST_ERROR, null)?.takeIf { it.isNotBlank() }
    )

    fun loadTrackedGuidelines(): Map<String, TrackedDriveGuideline> {
        val raw = prefs.getString(KEY_TRACKED_GUIDELINES, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val obj = root.optJSONObject(id) ?: continue
                    put(
                        id,
                        TrackedDriveGuideline(
                            driveFileId = id,
                            fileName = obj.optString("fileName"),
                            modifiedTime = obj.optString("modifiedTime"),
                            roomPdfId = obj.optLong("roomPdfId", 0L),
                            localPath = obj.optString("localPath")
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun saveTrackedGuidelines(map: Map<String, TrackedDriveGuideline>) {
        val root = JSONObject()
        map.forEach { (id, item) ->
            root.put(
                id,
                JSONObject()
                    .put("fileName", item.fileName)
                    .put("modifiedTime", item.modifiedTime)
                    .put("roomPdfId", item.roomPdfId)
                    .put("localPath", item.localPath)
            )
        }
        prefs.edit().putString(KEY_TRACKED_GUIDELINES, root.toString()).apply()
    }

    fun loadTracked483Pdfs(): Map<String, TrackedDrive483Pdf> {
        val raw = prefs.getString(KEY_TRACKED_483S, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val obj = root.optJSONObject(id) ?: continue
                    put(
                        id,
                        TrackedDrive483Pdf(
                            driveFileId = id,
                            fileName = obj.optString("fileName"),
                            modifiedTime = obj.optString("modifiedTime"),
                            parsedCount = obj.optInt("parsedCount", 0),
                            pushedSheetId = obj.optString("pushedSheetId", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun saveTracked483Pdfs(map: Map<String, TrackedDrive483Pdf>) {
        val root = JSONObject()
        map.forEach { (id, item) ->
            root.put(
                id,
                JSONObject()
                    .put("fileName", item.fileName)
                    .put("modifiedTime", item.modifiedTime)
                    .put("parsedCount", item.parsedCount)
                    .put("pushedSheetId", item.pushedSheetId)
            )
        }
        prefs.edit().putString(KEY_TRACKED_483S, root.toString()).apply()
    }

    fun isWarningLettersWeeklyEnabled(): Boolean = prefs.getBoolean(KEY_WL_WEEKLY_ENABLED, true)

    fun setWarningLettersWeeklyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WL_WEEKLY_ENABLED, enabled).apply()
    }

    fun isWarningLettersPharmaOnly(): Boolean = prefs.getBoolean(KEY_WL_PHARMA_ONLY, true)

    fun setWarningLettersPharmaOnly(pharmaOnly: Boolean) {
        prefs.edit().putBoolean(KEY_WL_PHARMA_ONLY, pharmaOnly).apply()
    }

    fun getLastWarningSyncTimeMillis(): Long = prefs.getLong(KEY_WL_LAST_MILLIS, 0L)

    fun loadTrackedWarningLetterUrls(): Set<String> {
        val raw = prefs.getString(KEY_WL_TRACKED_URLS, null).orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun saveTrackedWarningLetterUrls(urls: Set<String>) {
        // Keep newest 500 URLs so SharedPreferences stays compact.
        val bounded = urls.toList().takeLast(500).joinToString("\n")
        prefs.edit().putString(KEY_WL_TRACKED_URLS, bounded).apply()
    }

    fun saveWarningSyncSnapshot(
        label: String,
        timestampMillis: Long,
        error: String?
    ) {
        prefs.edit()
            .putString(KEY_WL_LAST_LABEL, label)
            .putLong(KEY_WL_LAST_MILLIS, timestampMillis)
            .putString(KEY_WL_LAST_ERROR, error)
            .apply()
    }

    fun loadWarningLettersState(
        isSyncing: Boolean = false,
        progressText: String = ""
    ): WarningLettersSyncState = WarningLettersSyncState(
        weeklyEnabled = isWarningLettersWeeklyEnabled(),
        pharmaOnly = isWarningLettersPharmaOnly(),
        isSyncing = isSyncing,
        progressText = progressText,
        lastSyncTimeMillis = getLastWarningSyncTimeMillis(),
        lastSyncLabel = prefs.getString(KEY_WL_LAST_LABEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: "Not synced with FDA.gov yet",
        trackedLetterCount = loadTrackedWarningLetterUrls().size,
        lastError = prefs.getString(KEY_WL_LAST_ERROR, null)?.takeIf { it.isNotBlank() }
    )

    companion object {
        const val DEFAULT_ROOT_FOLDER_ID = "1yGgqOLCpSxUGL4W6AbF17x1P36wEG5bL"
        private val DRIVE_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,120}$")
        private val FOLDER_URL_REGEX = Regex("/folders/([A-Za-z0-9_-]{8,120})")

        fun extractDriveFolderId(raw: String): String? {
            val trimmed = raw.trim()
            if (DRIVE_ID_REGEX.matches(trimmed)) return trimmed
            return FOLDER_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
        }

        private const val PREFS_NAME = "gmpilot_drive_sync"
        private const val KEY_ROOT_FOLDER_ID = "root_folder_id"
        private const val KEY_AUTO_SYNC = "auto_sync_enabled"
        private const val KEY_CONNECTED = "drive_connected"
        private const val KEY_LAST_SYNC_MILLIS = "last_sync_millis"
        private const val KEY_LAST_SYNC_LABEL = "last_sync_label"
        private const val KEY_BANK_SHEET_ID = "bank_sheet_id"
        private const val KEY_BANK_SHEET_NAME = "bank_sheet_name"
        private const val KEY_BANK_SHEET_URL = "bank_sheet_url"
        private const val KEY_GUIDELINE_COUNT = "guideline_count"
        private const val KEY_PARSED_483_COUNT = "parsed_483_count"
        private const val KEY_GUIDELINE_SHEET_COUNT = "guideline_sheet_count"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_TRACKED_GUIDELINES = "tracked_guidelines"
        private const val KEY_TRACKED_483S = "tracked_483_pdfs"
        private const val KEY_WL_WEEKLY_ENABLED = "wl_weekly_enabled"
        private const val KEY_WL_PHARMA_ONLY = "wl_pharma_only"
        private const val KEY_WL_LAST_MILLIS = "wl_last_millis"
        private const val KEY_WL_LAST_LABEL = "wl_last_label"
        private const val KEY_WL_LAST_ERROR = "wl_last_error"
        private const val KEY_WL_TRACKED_URLS = "wl_tracked_urls"
        private const val KEY_SYNCED_ACCOUNT_EMAIL = "synced_account_email"
    }
}
