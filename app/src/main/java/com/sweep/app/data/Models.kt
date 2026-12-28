package com.sweep.app.data

import android.net.Uri

/** Where a photo or video came from, worked out from its folder. */
enum class Source(val label: String, val emoji: String) {
    CAMERA("Camera", "📸"),
    WHATSAPP("WhatsApp", "💬"),
    SCREENSHOT("Screenshots", "📱"),
    DOWNLOAD("Downloads", "⬇️"),
    SOCIAL("Social apps", "📲"),
    OTHER("Other folders", "🗂️");

    companion object {
        private val socialApps = listOf(
            "telegram", "instagram", "snapchat", "facebook", "messenger",
            "twitter", "sharechat", "pinterest", "signal", "threads", "moj", "josh",
        )

        fun classify(relPath: String, bucket: String, name: String): Source {
            val p = "$relPath/$bucket".lowercase()
            val n = name.lowercase()
            return when {
                "screenshot" in p || "screen record" in p || "screenrecord" in p || n.startsWith("screenshot") -> SCREENSHOT
                "whatsapp" in p -> WHATSAPP
                socialApps.any { it in p } -> SOCIAL
                "download" in p -> DOWNLOAD
                p.startsWith("dcim/") || bucket.equals("camera", ignoreCase = true) -> CAMERA
                else -> OTHER
            }
        }
    }
}

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val mime: String,
    val name: String,
    val bucket: String,
    val relPath: String,
    val size: Long,
    val date: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val source: Source,
    val expiresAt: Long = 0L,
    /** True when `date` is when it was shot, false when it is only when the file appeared. */
    val taken: Boolean = false,
)

enum class Status(val code: Int) {
    KEEP(1),
    BIN_PENDING(2),   // swiped left, waiting to be sent to Android's bin
    BINNED(3),        // in Android's bin
    LATER(4),         // review later
    MAYBE(5),         // delete later
    PURGED(6);        // deleted forever

    companion object {
        fun of(code: Int): Status? = entries.firstOrNull { it.code == code }
    }
}
