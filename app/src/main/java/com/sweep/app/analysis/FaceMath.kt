package com.sweep.app.analysis

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The sums behind finding and matching faces. No Android in here, so they can be checked on any computer. */
object FaceMath {
    const val DET = 640

    /** One face: its box and five points (eyes, nose, mouth corners), in the pixels of the picture that was searched. */
    class Found(val score: Float, val x: Float, val y: Float, val w: Float, val h: Float, val pts: FloatArray)

    /**
     * Reads the face finder's twelve lists (score, box and points at three sizes of grid).
     * [scale] is how much the picture was shrunk to fit the 640-pixel square.
     */
    fun decode(cls: List<FloatArray>, obj: List<FloatArray>, box: List<FloatArray>, kps: List<FloatArray>, scale: Float, least: Float = 0.7f): List<Found> {
        val all = ArrayList<Found>()
        val strides = intArrayOf(8, 16, 32)
        for (g in 0 until 3) {
            val s = strides[g]
            val cols = DET / s
            for (i in cls[g].indices) {
                val sc = sqrt(cls[g][i].coerceIn(0f, 1f) * obj[g][i].coerceIn(0f, 1f))
                if (sc < least) continue
                val c = i % cols
                val r = i / cols
                val cx = (c + box[g][4 * i]) * s
                val cy = (r + box[g][4 * i + 1]) * s
                val w = exp(box[g][4 * i + 2]) * s
                val h = exp(box[g][4 * i + 3]) * s
                val p = FloatArray(10) { k -> (kps[g][10 * i + k] + if (k % 2 == 0) c else r) * s / scale }
                all += Found(sc, (cx - w / 2) / scale, (cy - h / 2) / scale, w / scale, h / scale, p)
            }
        }
        all.sortByDescending { it.score }
        val keep = ArrayList<Found>()
        for (f in all) if (keep.none { overlap(it, f) > 0.3f }) keep += f
        return keep
    }

    fun overlap(a: Found, b: Found): Float {
        val w = max(0f, min(a.x + a.w, b.x + b.w) - max(a.x, b.x))
        val h = max(0f, min(a.y + a.h, b.y + b.h) - max(a.y, b.y))
        val i = w * h
        return i / (a.w * a.h + b.w * b.h - i)
    }

    /** Where the eyes, nose and mouth corners sit in the 112-pixel square the matching model was trained on. */
    private val PLACE = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)

    /** The turn, zoom and move that puts [pts] on those places: x' = a*x - b*y + tx, y' = b*x + a*y + ty. */
    fun align(pts: FloatArray): FloatArray {
        var mx = 0f; var my = 0f; var nx = 0f; var ny = 0f
        for (k in 0 until 5) { mx += pts[2 * k] / 5; my += pts[2 * k + 1] / 5; nx += PLACE[2 * k] / 5; ny += PLACE[2 * k + 1] / 5 }
        var v = 0f; var a = 0f; var b = 0f
        for (k in 0 until 5) {
            val sx = pts[2 * k] - mx; val sy = pts[2 * k + 1] - my
            val dx = PLACE[2 * k] - nx; val dy = PLACE[2 * k + 1] - ny
            v += sx * sx + sy * sy
            a += sx * dx + sy * dy
            b += sx * dy - sy * dx
        }
        if (v == 0f) return floatArrayOf(1f, 0f, 0f, 0f)
        a /= v; b /= v
        return floatArrayOf(a, b, nx - a * mx + b * my, ny - b * mx - a * my)
    }

    /**
     * How crisp a face is: the strength of its fine detail for its contrast, from an 80 x 88 grey crop of the aligned face.
     * About 0.6 for a crisp face, 0.04 for a slightly soft one, under 0.015 for a blurred one, whatever the light.
     */
    fun crisp(l: FloatArray, w: Int, h: Int): Float {
        var s = 0.0; var q = 0.0
        for (x in l) { s += x; q += x * x }
        val mean = s / l.size
        val contrast = q / l.size - mean * mean
        var ls = 0.0; var lq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val d = (4 * l[i] - l[i - 1] - l[i + 1] - l[i - w] - l[i + w]).toDouble()
            ls += d; lq += d * d; n++
        }
        val m = ls / n
        return ((lq / n - m * m) / (contrast + 30)).toFloat()
    }

    /** What the 468 points of a face say: how open the eyes are, how much of a smile, and how far the head is turned. */
    class Look(val eyes: Float, val smile: Float, val turned: Float)

    fun look(p: FloatArray): Look {
        fun d(a: Int, b: Int): Float { val x = p[3 * a] - p[3 * b]; val y = p[3 * a + 1] - p[3 * b + 1]; return sqrt(x * x + y * y) }
        fun y(a: Int) = p[3 * a + 1]
        val left = (d(160, 144) + d(158, 153)) / (2 * d(33, 133))
        val right = (d(385, 380) + d(387, 373)) / (2 * d(362, 263))
        val eyes = d(33, 263)
        val wide = d(61, 291) / eyes
        val lift = ((y(13) + y(14)) / 2 - (y(61) + y(291)) / 2) / eyes          // corners above the middle of the mouth
        val face = d(234, 454)
        val turned = abs(abs(p[3 * 1] - p[3 * 234]) - abs(p[3 * 454] - p[3 * 1])) / face
        // a head turned away hides one eye, so the more open one counts more then
        val open = if (turned > 0.25f) max(left, right) else (left + right) / 2
        return Look(open, (((wide - 0.56f) / 0.16f).coerceIn(0f, 1f) * 0.6f + ((lift - 0f) / 0.08f).coerceIn(0f, 1f) * 0.4f), turned)
    }

    /** Two faces: 0.8 is a typical pair of photos of one person, under 0.45 is two people. */
    fun same(a: ByteArray, b: ByteArray): Float {
        if (a.size != b.size) return 0f
        var ab = 0; var aa = 0; var bb = 0
        for (i in a.indices) { ab += a[i] * b[i]; aa += a[i] * a[i]; bb += b[i] * b[i] }
        return if (aa == 0 || bb == 0) 0f else ab / sqrt(aa.toFloat() * bb)
    }
}
