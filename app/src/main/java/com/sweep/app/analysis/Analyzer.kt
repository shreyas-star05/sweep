package com.sweep.app.analysis

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.FaceDetector
import android.util.Size
import com.sweep.app.data.MediaItem
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What Sweep "sees" in a picture. All computed on the phone from a small thumbnail.
 *
 * dhash     64-bit fingerprint of the picture's layout (near-identical shots share most bits)
 * sharp     variance of the Laplacian; low = blurry
 * bright    average brightness 0..255
 * colorful  how colourful the picture is (0 = grey)
 * texty     0..1, flat background + lots of crisp edges = text, chats, documents, forwards
 * faces     number of faces found
 * emb       32-number summary used to find pictures that "look like" ones you binned
 */
class Features(
    val dhash: Long,
    val sharp: Float,
    val bright: Float,
    val colorful: Float,
    val texty: Float,
    val faces: Int,
    val emb: FloatArray,
)

object Analyzer {
    const val VERSION = 1
    const val EMB_SIZE = 32
    private const val S = 96

    fun analyze(cr: ContentResolver, item: MediaItem): Features? {
        val raw: Bitmap = try {
            cr.loadThumbnail(item.uri, Size(256, 256), null)
        } catch (e: Throwable) {
            return null
        }
        var soft: Bitmap? = null
        return try {
            soft = if (raw.config == Bitmap.Config.HARDWARE) raw.copy(Bitmap.Config.ARGB_8888, false) else raw
            if (soft == null) null else compute(soft, item)
        } catch (e: Throwable) {
            null
        } finally {
            if (soft != null && soft !== raw) soft.recycle()
            raw.recycle()
        }
    }

    private fun compute(src: Bitmap, item: MediaItem): Features {
        // ---- colour and brightness on a fixed 96x96 copy
        val small = Bitmap.createScaledBitmap(src, S, S, true)
        val n = S * S
        val px = IntArray(n)
        small.getPixels(px, 0, S, 0, 0, S, S)
        if (small !== src) small.recycle()

        val lum = FloatArray(n)
        val hueHist = FloatArray(8)
        val lumHist = IntArray(16)
        var sumL = 0.0
        var sumRG = 0.0
        var sumYB = 0.0
        var sumRG2 = 0.0
        var sumYB2 = 0.0
        var white = 0
        for (i in 0 until n) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val l = 0.299f * r + 0.587f * g + 0.114f * b
            lum[i] = l
            sumL += l
            lumHist[min(15, (l / 16f).toInt())]++
            val rg = (r - g).toDouble()
            val yb = 0.5 * (r + g) - b
            sumRG += rg
            sumYB += yb
            sumRG2 += rg * rg
            sumYB2 += yb * yb
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val sat = if (mx == 0) 0f else (mx - mn).toFloat() / mx
            if (l > 205f && sat < 0.12f) white++
            if (sat > 0.25f && mx > 50) {
                val d = (mx - mn).toFloat()
                var h = when (mx) {
                    r -> 60f * (((g - b) / d) % 6f)
                    g -> 60f * (((b - r) / d) + 2f)
                    else -> 60f * (((r - g) / d) + 4f)
                }
                if (h < 0f) h += 360f
                hueHist[min(7, (h / 45f).toInt())] += sat
            }
        }
        val bright = (sumL / n).toFloat()
        val mRG = sumRG / n
        val mYB = sumYB / n
        val sdRG = sqrt(max(0.0, sumRG2 / n - mRG * mRG))
        val sdYB = sqrt(max(0.0, sumYB2 / n - mYB * mYB))
        val colorful = (sqrt(sdRG * sdRG + sdYB * sdYB) + 0.3 * sqrt(mRG * mRG + mYB * mYB)).toFloat()

        // ---- edges on the 96px copy (used for "texty")
        var edges = 0
        var cnt = 0
        for (y in 1 until S - 1) {
            for (x in 1 until S - 1) {
                val i = y * S + x
                val gx = abs(lum[i + 1] - lum[i - 1])
                val gy = abs(lum[i + S] - lum[i - S])
                if (gx + gy > 80f) edges++
                cnt++
            }
        }
        val edgeDensity = edges.toFloat() / cnt
        val bgFrac = (lumHist.maxOrNull() ?: 0).toFloat() / n
        val whiteFrac = white.toFloat() / n
        var texty = sqrt(min(1f, bgFrac * 1.4f) * min(1f, edgeDensity * 7f))
        if (colorful > 40f) texty *= 0.8f

        // ---- sharpness on the full thumbnail (more detail = better blur detection)
        val sharp = laplacianVariance(src)

        // ---- dHash: 9x8 block averages, compare neighbours
        val grid = FloatArray(9 * 8)
        for (gy in 0 until 8) {
            for (gx in 0 until 9) {
                val x0 = gx * S / 9
                val x1 = (gx + 1) * S / 9
                val y0 = gy * S / 8
                val y1 = (gy + 1) * S / 8
                var s = 0f
                var k = 0
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        s += lum[y * S + x]
                        k++
                    }
                }
                grid[gy * 9 + gx] = if (k > 0) s / k else 0f
            }
        }
        var dh = 0L
        var bit = 0
        for (gy in 0 until 8) {
            for (gx in 0 until 8) {
                if (grid[gy * 9 + gx] < grid[gy * 9 + gx + 1]) dh = dh or (1L shl bit)
                bit++
            }
        }

        // ---- faces (photos only; skip text images and very dark ones)
        val faces = if (!item.isVideo && bright > 30f && texty < 0.5f) detectFaces(src) else 0

        // ---- 32-number look summary
        val emb = FloatArray(EMB_SIZE)
        val bs = S / 4
        for (gy in 0 until 4) {
            for (gx in 0 until 4) {
                var s = 0f
                for (y in gy * bs until (gy + 1) * bs) {
                    for (x in gx * bs until (gx + 1) * bs) s += lum[y * S + x]
                }
                emb[gy * 4 + gx] = s / (bs * bs) / 255f
            }
        }
        val hs = hueHist.sum()
        for (k in 0 until 8) emb[16 + k] = if (hs > 0f) hueHist[k] / hs else 0f
        emb[24] = bright / 255f
        emb[25] = min(1f, colorful / 100f)
        emb[26] = texty
        emb[27] = min(1f, edgeDensity * 5f)
        emb[28] = whiteFrac
        emb[29] = if (faces > 0) 1f else 0f
        emb[30] = if (item.width > 0 && item.height > 0)
            min(item.width, item.height).toFloat() / max(item.width, item.height) else 0.75f
        emb[31] = if (item.isVideo) 1f else 0f

        return Features(dh, sharp, bright, colorful, texty, faces, emb)
    }

    private fun laplacianVariance(src: Bitmap): Float {
        val w = src.width
        val h = src.height
        if (w < 3 || h < 3) return 0f
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val l = FloatArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            l[i] = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
        }
        var sum = 0.0
        var sq = 0.0
        var k = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val lap = (4f * l[i] - l[i - 1] - l[i + 1] - l[i - w] - l[i + w]).toDouble()
                sum += lap
                sq += lap * lap
                k++
            }
        }
        if (k == 0) return 0f
        val m = sum / k
        return (sq / k - m * m).toFloat()
    }

    private fun detectFaces(src: Bitmap): Int {
        val w0 = src.width
        val h0 = src.height
        if (w0 < 32 || h0 < 32) return 0
        val scale = 240f / max(w0, h0)
        var w = (w0 * scale).toInt()
        val h = (h0 * scale).toInt()
        if (w % 2 == 1) w -= 1
        if (w < 16 || h < 16) return 0
        var scaled: Bitmap? = null
        var rgb: Bitmap? = null
        return try {
            scaled = Bitmap.createScaledBitmap(src, w, h, true)
            rgb = scaled.copy(Bitmap.Config.RGB_565, false)
            if (rgb == null) 0 else FaceDetector(w, h, 4).findFaces(rgb, arrayOfNulls<FaceDetector.Face>(4))
        } catch (e: Throwable) {
            0
        } finally {
            rgb?.recycle()
            if (scaled != null && scaled !== src) scaled.recycle()
        }
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
