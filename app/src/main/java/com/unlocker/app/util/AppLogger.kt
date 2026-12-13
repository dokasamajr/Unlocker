package com.unlocker.app.util

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogCategory(val tag: String) {
    SYSTEM("SYS"),
    YT("YT"),
    TG("TG"),
}

enum class LogLevel(val label: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
}

data class LogEntry(
    val timestampMs: Long,
    val formattedTime: String,
    val level: LogLevel,
    val category: LogCategory,
    val message: String,
) {
    fun formatLine(): String = "[$formattedTime] [${category.tag}] [${level.label}] $message"
}

object AppLogger {
    private const val TAG = "Unlocker"
    private const val MAX_LINES = 500
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_LINES)

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun info(message: String, category: LogCategory = LogCategory.SYSTEM) =
        append(LogLevel.INFO, category, message, null)

    fun warn(message: String, category: LogCategory = LogCategory.SYSTEM) =
        append(LogLevel.WARN, category, message, null)

    fun error(message: String, throwable: Throwable? = null, category: LogCategory = LogCategory.SYSTEM) =
        append(LogLevel.ERROR, category, message, throwable)

    fun infoYt(message: String) = info(message, LogCategory.YT)
    fun warnYt(message: String) = warn(message, LogCategory.YT)
    fun errorYt(message: String, throwable: Throwable? = null) = error(message, throwable, LogCategory.YT)

    fun infoTg(message: String) = info(message, LogCategory.TG)
    fun warnTg(message: String) = warn(message, LogCategory.TG)
    fun errorTg(message: String, throwable: Throwable? = null) = error(message, throwable, LogCategory.TG)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun formatExportText(header: String, filter: (LogEntry) -> Boolean = { true }): String {
        val snapshot = entries.value.filter(filter)
        return buildString {
            appendLine(header.trimEnd())
            appendLine("--- LOGS (${snapshot.size}) ---")
            for (entry in snapshot) {
                appendLine(entry.formatLine())
            }
        }
    }

    private fun append(level: LogLevel, category: LogCategory, message: String, throwable: Throwable?) {
        val fullMsg = if (throwable != null) {
            "$message: ${throwable.message ?: throwable.javaClass.simpleName}"
        } else {
            message
        }
        try {
            when (level) {
                LogLevel.INFO -> Log.i(TAG, "[${category.tag}] $fullMsg")
                LogLevel.WARN -> Log.w(TAG, "[${category.tag}] $fullMsg")
                LogLevel.ERROR -> Log.e(TAG, "[${category.tag}] $fullMsg", throwable)
            }
        } catch (_: RuntimeException) {
            // Pure JVM unit tests do not mock android.util.Log.
        }
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val formatted = synchronized(timeFormat) {
                timeFormat.format(Date(now))
            }
            if (buffer.size >= MAX_LINES) {
                buffer.removeFirst()
            }
            buffer.addLast(
                LogEntry(
                    timestampMs = now,
                    formattedTime = formatted,
                    level = level,
                    category = category,
                    message = fullMsg,
                )
            )
            _entries.value = buffer.toList()
        }
    }
}
