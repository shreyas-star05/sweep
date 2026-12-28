package com.sweep.app.analysis

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What a picture is *of*, as 1,024 numbers from the image model, packed to one byte each.
 * Two pictures of the same thing point the same way; unrelated ones score close to 0.
 */
class Vec(val b: ByteArray) {
    private val norm: Float

    init {
        var s = 0L
        for (x in b) s += (x * x).toLong()
        norm = sqrt(s.toFloat())
    }

    /** -1..1. About 0 = unrelated, 0.6 = same place or scene, 0.8+ = same shot re-saved. */
    fun sim(o: Vec): Float {
        val n = norm * o.norm
        if (n == 0f || b.size != o.b.size) return 0f
        var dot = 0
        val a = b
        val c = o.b
        for (i in a.indices) dot += a[i] * c[i]
        return dot / n
    }

    companion object {
        fun pack(v: FloatArray): Vec {
            var m = 0f
            for (x in v) if (abs(x) > m) m = abs(x)
            if (m == 0f || m.isNaN()) return Vec(ByteArray(v.size))
            return Vec(ByteArray(v.size) { (v[it] / m * 127f).roundToInt().coerceIn(-127, 127).toByte() })
        }
    }
}
