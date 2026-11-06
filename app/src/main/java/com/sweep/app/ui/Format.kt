package com.sweep.app.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtBytes(b: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        b >= gb -> String.format(Locale.US, "%.2f GB", b / gb)
        b >= mb * 100 -> String.format(Locale.US, "%.0f MB", b / mb)
        b >= mb -> String.format(Locale.US, "%.1f MB", b / mb)
        b >= kb -> String.format(Locale.US, "%.0f KB", b / kb)
        else -> "$b B"
    }
}

fun fmtInt(n: Int): String = String.format(Locale.US, "%,d", n)

private val dateFmt = SimpleDateFormat("d MMM yyyy · h:mm a", Locale.ENGLISH)
private val dayFmt = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)

fun fmtDate(ms: Long): String = if (ms <= 0L) "Unknown date" else synchronized(dateFmt) { dateFmt.format(Date(ms)) }

fun fmtDay(ms: Long): String = if (ms <= 0L) "Unknown date" else synchronized(dayFmt) { dayFmt.format(Date(ms)) }

fun fmtDuration(ms: Long): String {
    val s = (ms / 1000).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
}
