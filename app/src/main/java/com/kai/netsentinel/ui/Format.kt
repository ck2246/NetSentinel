package com.kai.netsentinel.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

fun formatRate(bytesPerSec: Double): String {
    if (bytesPerSec <= 0.5 || bytesPerSec.isNaN()) return "0 B/s"
    val v = abs(bytesPerSec)
    return when {
        v < 1024.0 -> "${v.toInt()} B/s"
        v < 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f KB/s", v / 1024.0)
        v < 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f MB/s", v / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB/s", v / (1024.0 * 1024.0 * 1024.0))
    }
}

fun formatRateShort(bytesPerSec: Double): String {
    if (bytesPerSec <= 0.5 || bytesPerSec.isNaN()) return "0"
    val v = abs(bytesPerSec)
    return when {
        v < 1024.0 -> "${v.toInt()}"
        v < 1024.0 * 1024.0 -> "${(v / 1024.0).toInt()}K"
        v < 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.1fM", v / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2fG", v / (1024.0 * 1024.0 * 1024.0))
    }
}

fun formatBytes(total: Long): String {
    if (total <= 0L) return "0 B"
    val v = total.toDouble()
    return when {
        v < 1024.0 -> "${total} B"
        v < 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f KB", v / 1024.0)
        v < 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f MB", v / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", v / (1024.0 * 1024.0 * 1024.0))
    }
}

fun formatDateTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

fun formatDate(ms: Long): String {
    if (ms <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ms))
}

fun formatClock(ms: Long): String {
    if (ms <= 0L) return "—"
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
}

fun formatLimit(kbps: Int): String = if (kbps <= 0) "不限" else "$kbps KB/s"
