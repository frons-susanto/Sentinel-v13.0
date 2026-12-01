package com.example.mt5aiagent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ServicesHelper {
    fun formatLog(tag: String, msg: String): String = "[$tag] $msg"

    fun formatTimestamp(ts: Long): String {
        return try {
            SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ts))
        } catch (_: Exception) {
            "??:??:??"
        }
    }

    fun formatDateTime(ts: Long): String {
        return try {
            SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(Date(ts))
        } catch (_: Exception) {
            "??/??/????"
        }
    }

    fun formatDuration(ms: Long): String {
        val s = ms / 1000
        val m = s / 60
        val h = m / 60
        return when {
            h > 0 -> "${h}h ${m % 60}m"
            m > 0 -> "${m}m ${s % 60}s"
            else -> "${s}s"
        }
    }

    fun formatPoints(pts: Int): String {
        return if (pts >= 0) "+$pts pts" else "$pts pts"
    }

    fun formatPercent(value: Double): String {
        return String.format(Locale.US, "%.1f%%", value)
    }
}
