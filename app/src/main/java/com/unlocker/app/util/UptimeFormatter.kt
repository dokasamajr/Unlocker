package com.unlocker.app.util

object UptimeFormatter {
    fun formatUptime(elapsedMs: Long): String {
        val safeMs = elapsedMs.coerceAtLeast(0L)
        if (safeMs < 60_000L) {
            return "<1мин"
        }
        val totalMinutes = safeMs / 60_000L
        val days = totalMinutes / (24L * 60L)
        val hours = (totalMinutes % (24L * 60L)) / 60L
        val minutes = totalMinutes % 60L

        return when {
            days > 0L -> "${days}д${hours}ч${minutes}мин"
            hours > 0L -> if (minutes > 0L) "${hours}ч${minutes}мин" else "${hours}ч"
            else -> "${minutes}мин"
        }
    }
}
