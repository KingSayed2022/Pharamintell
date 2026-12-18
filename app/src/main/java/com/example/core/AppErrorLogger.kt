package com.example.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ErrorLogEntry(
    val timestamp: String,
    val source: String,
    val summary: String,
    val details: String
)

object AppErrorLogger {
    private const val TAG = "GMPilotErrorLog"
    private const val MAX_ENTRIES = 60

    @Volatile
    private var logFile: File? = null

    private val _entries = MutableStateFlow<List<ErrorLogEntry>>(emptyList())
    val entries: StateFlow<List<ErrorLogEntry>> = _entries.asStateFlow()

    fun init(context: Context) {
        if (logFile != null) return
        runCatching {
            val dir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
            val file = File(dir, "gmpilot_error_log.txt")
            logFile = file
            if (file.exists()) {
                val loaded = file.readText(Charsets.UTF_8)
                    .split("\n---ENTRY---\n")
                    .mapNotNull { block ->
                        val lines = block.lines()
                        if (lines.size < 3) null
                        else ErrorLogEntry(
                            timestamp = lines[0],
                            source = lines[1],
                            summary = lines[2],
                            details = lines.drop(3).joinToString("\n")
                        )
                    }
                    .takeLast(MAX_ENTRIES)
                _entries.value = loaded
            }
        }
    }

    fun log(source: String, message: String, throwable: Throwable? = null) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val causeChain = buildCauseSummary(throwable)
        val summary = if (causeChain.isNotBlank()) "$message — $causeChain" else message
        val details = buildString {
            appendLine("Time: $stamp")
            appendLine("Area: $source")
            appendLine("Message: $message")
            if (throwable != null) {
                appendLine("Cause Chain: $causeChain")
                appendLine("Stack Trace:")
                appendLine(throwable.stackTraceToString().take(2500))
            }
        }.trim()

        Log.e(TAG, "[$source] $summary", throwable)

        val entry = ErrorLogEntry(
            timestamp = stamp,
            source = source,
            summary = summary,
            details = details
        )
        synchronized(this) {
            val updated = (_entries.value + entry).takeLast(MAX_ENTRIES)
            _entries.value = updated
            runCatching {
                logFile?.writeText(
                    updated.joinToString("\n---ENTRY---\n") {
                        "${it.timestamp}\n${it.source}\n${it.summary}\n${it.details}"
                    },
                    Charsets.UTF_8
                )
            }
        }
    }

    fun clear() {
        synchronized(this) {
            _entries.value = emptyList()
            runCatching { logFile?.delete() }
        }
    }

    fun exportAllAsText(): String {
        val list = _entries.value
        if (list.isEmpty()) return "No errors logged."
        return list.asReversed().joinToString("\n\n====================\n\n") { it.details }
    }

    fun formatUserError(throwable: Throwable, fallback: String): String {
        val primary = throwable.localizedMessage?.takeIf { it.isNotBlank() } ?: fallback
        val root = generateSequence(throwable) { it.cause }
            .drop(1)
            .mapNotNull { t ->
                val name = t::class.simpleName ?: "Error"
                val msg = t.localizedMessage?.takeIf { it.isNotBlank() }
                if (msg != null) "$name: $msg" else name
            }
            .firstOrNull()
        return if (root != null && !primary.contains(root, ignoreCase = true)) {
            "$primary ($root)"
        } else {
            val exName = throwable::class.simpleName
            if (exName != null && primary == "Something unexpected happened.") {
                "$primary [$exName]"
            } else {
                primary
            }
        }
    }

    private fun buildCauseSummary(throwable: Throwable?): String {
        if (throwable == null) return ""
        return generateSequence(throwable) { it.cause }
            .take(5)
            .joinToString(" -> ") { t ->
                val name = t::class.simpleName ?: "Exception"
                val msg = t.localizedMessage?.takeIf { it.isNotBlank() } ?: ""
                if (msg.isNotEmpty()) "$name: $msg" else name
            }
    }
}
