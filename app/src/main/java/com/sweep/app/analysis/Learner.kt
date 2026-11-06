package com.sweep.app.analysis

import com.sweep.app.data.MediaItem
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

data class Verdict(val prob: Float, val reason: String?)

/**
 * Learns what you bin, on the phone.
 *
 * Two signals are blended:
 *  1. Traits (source app, folder, size, age, blurry, dark, text-heavy, faces, look-alikes...)
 *     scored with a small naive-Bayes model: "of the WhatsApp items you judged, how many did you bin?"
 *  2. Looks: the 32-number picture summary of your last ~500 decisions. A new picture that
 *     sits close to things you binned gets pushed up the queue.
 * Before you've swiped much, a built-in "usual junk" guess ranks the deck.
 */
class Learner {
    private val binC = HashMap<String, Float>()
    private val keepC = HashMap<String, Float>()
    private var nBin = 0f
    private var nKeep = 0f
    private val recentEmb = ArrayList<FloatArray>()
    private val recentLbl = ArrayList<Float>()
    private val recentIds = ArrayList<Long>()

    /** Sharpness below this counts as blurry (set from your own library). */
    var blurT = 40f

    val decisions: Int get() = (nBin + nKeep).toInt()

    fun copy(): Learner {
        val l = Learner()
        l.binC.putAll(binC)
        l.keepC.putAll(keepC)
        l.nBin = nBin
        l.nKeep = nKeep
        l.recentEmb.addAll(recentEmb)
        l.recentLbl.addAll(recentLbl)
        l.recentIds.addAll(recentIds)
        l.blurT = blurT
        return l
    }

    fun keys(item: MediaItem, f: Features?, inGroup: Boolean, now: Long): List<String> {
        val k = ArrayList<String>(14)
        k += "src:${item.source.name}"
        if (item.bucket.isNotBlank()) k += "b:" + item.bucket.lowercase().replace('\u001F', ' ')
        k += if (item.isVideo) "video" else "photo"
        if (item.mime == "image/gif") k += "gif"
        val mb = item.size / 1_048_576f
        k += when {
            mb < 0.5f -> "size:xs"
            mb < 2f -> "size:s"
            mb < 8f -> "size:m"
            mb < 50f -> "size:l"
            else -> "size:xl"
        }
        val years = ((now - item.date) / (365.25 * 86_400_000.0)).toInt()
        k += when {
            years < 1 -> "age:0"
            years < 2 -> "age:1"
            years < 4 -> "age:2"
            else -> "age:4"
        }
        if (item.isVideo) {
            k += when {
                item.durationMs < 10_000L -> "vid:short"
                item.durationMs > 120_000L -> "vid:long"
                else -> "vid:mid"
            }
        }
        if (inGroup) k += "lookalike"
        if (f != null) {
            if (f.texty >= TEXTY) k += "texty"
            if (f.bright < DARK) k += "dark"
            if (!item.isVideo && f.sharp < blurT && f.texty < TEXTY && f.bright >= DARK) k += "blurry"
            if (f.faces > 0) k += "faces"
            if (f.colorful < 12f && f.texty < TEXTY) k += "dull"
        }
        if (item.width > 0 && item.height.toFloat() / item.width > 1.9f) k += "tall"
        return k
    }

    /** w > 0 learns, w < 0 un-learns (used by rewind). */
    fun add(keys: List<String>, emb: FloatArray?, id: Long, isBin: Boolean, w: Float) {
        val map = if (isBin) binC else keepC
        for (k in keys) map[k] = ((map[k] ?: 0f) + w).coerceAtLeast(0f)
        if (isBin) nBin = (nBin + w).coerceAtLeast(0f) else nKeep = (nKeep + w).coerceAtLeast(0f)
        if (w > 0f && emb != null) {
            recentEmb += emb
            recentLbl += if (isBin) w else -w
            recentIds += id
            if (recentEmb.size > 500) {
                recentEmb.removeAt(0)
                recentLbl.removeAt(0)
                recentIds.removeAt(0)
            }
        } else if (w < 0f) {
            val idx = recentIds.lastIndexOf(id)
            if (idx >= 0) {
                recentEmb.removeAt(idx)
                recentLbl.removeAt(idx)
                recentIds.removeAt(idx)
            }
        }
    }

    fun score(keys: List<String>, emb: FloatArray?, useLooks: Boolean): Verdict {
        val n = nBin + nKeep
        var logit = prior(keys) / (1f + n / 25f)
        var bestKey: String? = null
        var bestC = 0.6f
        if (n >= 4f) {
            logit += ln((nBin + 1f) / (nKeep + 1f)) * 0.5f
            var nb = 0f
            for (k in keys) {
                val b = binC[k] ?: 0f
                val pb = (b + 0.5f) / (nBin + 1f)
                val pk = ((keepC[k] ?: 0f) + 0.5f) / (nKeep + 1f)
                val c = ln(pb / pk).coerceIn(-2.5f, 2.5f)
                nb += c
                if (c > bestC && b >= 3f && reasonFor(k, b.toInt()) != null) {
                    bestC = c
                    bestKey = k
                }
            }
            logit += nb.coerceIn(-6f, 6f) * 0.7f
        }

        var looksReason: String? = null
        if (useLooks && emb != null && recentEmb.size >= 8) {
            val d = FloatArray(recentEmb.size) { dist(emb, recentEmb[it]) }
            val nearest = d.indices.sortedBy { d[it] }.take(7)
            var wSum = 0f
            var bSum = 0f
            var closeBins = 0
            for (i in nearest) {
                val w = 1f / (d[i] + 0.08f)
                wSum += w
                if (recentLbl[i] > 0f) {
                    bSum += w
                    if (d[i] < CLOSE) closeBins++
                }
            }
            val frac = if (wSum > 0f) bSum / wSum else 0.5f
            val strength = (1f - d[nearest.first()] / 1.2f).coerceIn(0f, 1f)
            logit += (frac - 0.5f) * 4f * strength
            if (frac > 0.7f && closeBins >= 2) looksReason = "Looks like $closeBins you binned"
        }

        val p = 1f / (1f + exp(-logit))
        val reason = looksReason
            ?: bestKey?.let { reasonFor(it, (binC[it] ?: 0f).toInt()) }
            ?: priorReason(keys)
        return Verdict(p, reason)
    }

    class KeyStat(val key: String, val bin: Float, val keep: Float)

    fun stats(): List<KeyStat> =
        (binC.keys + keepC.keys).map { KeyStat(it, binC[it] ?: 0f, keepC[it] ?: 0f) }

    private fun dist(a: FloatArray, b: FloatArray): Float {
        val m = minOf(a.size, b.size)
        var s = 0f
        for (i in 0 until m) {
            val w = if (i >= 24) 1.5f else 1f
            val d = (a[i] - b[i]) * w
            s += d * d
        }
        return sqrt(s)
    }

    companion object {
        const val TEXTY = 0.5f
        const val DARK = 36f
        private const val CLOSE = 0.35f

        /** The "usual junk" guess used before Sweep knows your taste. */
        fun prior(keys: List<String>): Float {
            var s = -0.4f
            for (k in keys) {
                s += when (k) {
                    "src:SCREENSHOT" -> 0.7f
                    "src:WHATSAPP" -> 0.6f
                    "src:SOCIAL" -> 0.4f
                    "src:DOWNLOAD" -> 0.4f
                    "src:CAMERA" -> -0.3f
                    "gif" -> 0.4f
                    "blurry" -> 1.0f
                    "dark" -> 0.9f
                    "texty" -> 0.5f
                    "lookalike" -> 0.6f
                    "size:xl" -> 0.4f
                    "size:l" -> 0.2f
                    "faces" -> -0.4f
                    "vid:short" -> 0.2f
                    else -> 0f
                }
            }
            return s
        }

        fun priorReason(keys: List<String>): String? = when {
            "blurry" in keys -> "Looks blurry"
            "dark" in keys -> "Very dark"
            "lookalike" in keys -> "Has look-alikes"
            "src:SCREENSHOT" in keys -> "Old screenshot?"
            "texty" in keys -> "Mostly text"
            "src:WHATSAPP" in keys -> "WhatsApp media"
            "size:xl" in keys -> "Big file"
            else -> null
        }

        fun reasonFor(key: String, n: Int): String? = when {
            key == "src:WHATSAPP" -> "You've binned $n WhatsApp items"
            key == "src:SCREENSHOT" -> "You've binned $n screenshots"
            key == "src:SOCIAL" -> "You've binned $n social-app saves"
            key == "src:DOWNLOAD" -> "You've binned $n downloads"
            key == "texty" -> "Text-heavy, like $n you binned"
            key == "dark" -> "Dark, like $n you binned"
            key == "blurry" -> "Blurry, like $n you binned"
            key == "dull" -> "Flat and grey, like $n you binned"
            key == "lookalike" -> "Look-alike shot, you've binned $n"
            key == "gif" -> "GIF, you've binned $n"
            key == "size:xl" -> "Huge file, you bin these"
            key == "vid:short" -> "Short clip, like $n you binned"
            key == "vid:long" -> "Long video, like $n you binned"
            key == "tall" -> "Screen-shaped, like $n you binned"
            key.startsWith("b:") -> "You've binned $n from this folder"
            else -> null
        }

        /** Friendly names for the stats screen. */
        fun labelFor(key: String): String? = when {
            key == "src:WHATSAPP" -> "WhatsApp media"
            key == "src:SCREENSHOT" -> "Screenshots"
            key == "src:CAMERA" -> "Camera photos"
            key == "src:DOWNLOAD" -> "Downloads"
            key == "src:SOCIAL" -> "Social-app saves"
            key == "src:OTHER" -> "Other folders"
            key == "texty" -> "Text-heavy images"
            key == "dark" -> "Dark shots"
            key == "blurry" -> "Blurry shots"
            key == "faces" -> "Photos with faces"
            key == "lookalike" -> "Look-alike shots"
            key == "gif" -> "GIFs"
            key == "video" -> "Videos"
            key == "photo" -> "Photos"
            key == "size:xl" -> "Files over 50 MB"
            key == "size:l" -> "8–50 MB files"
            key == "size:xs" -> "Tiny files (<0.5 MB)"
            key == "vid:short" -> "Clips under 10 s"
            key == "vid:long" -> "Videos over 2 min"
            key == "age:4" -> "4+ years old"
            key == "age:0" -> "From this year"
            key == "dull" -> "Flat, grey images"
            key == "tall" -> "Screen-shaped images"
            key.startsWith("b:") -> "Folder “${key.removePrefix("b:")}”"
            else -> null
        }
    }
}
