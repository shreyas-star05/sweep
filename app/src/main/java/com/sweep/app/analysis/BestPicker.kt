package com.sweep.app.analysis

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** One face in a photo, as saved after the scan. Box numbers are shares of the photo, 0 to 1. */
class Face(
    val x: Float, val y: Float, val w: Float, val h: Float,
    val eyes: Float, val smile: Float, val turned: Float,
    val crisp: Float,
    /** average brightness of the face, 0 to 255 */
    val light: Float,
    /** how wide the face is in the pixels of the original photo */
    val px: Int,
    val who: ByteArray,
)

/** A photo that was looked at: its faces (none is fine) and how good the picture is on the photo-contest scale, 1 to 10. */
class Portrait(val id: Long, val date: Long, val beauty: Float, val faces: List<Face>)

/** Why a photo ranks where it does. Every part is 0 to 1. */
class Marks(val beauty: Float, val crisp: Float, val light: Float, val eyes: Float, val smile: Float, val frame: Float, val facing: Float) {
    val list: FloatArray get() = floatArrayOf(beauty, crisp, light, eyes, smile, frame, facing)

    /** The two or three things worth saying about it. */
    fun words(): String {
        val out = ArrayList<String>()
        if (crisp > 0.75f) out += "sharp"
        if (light > 0.85f) out += "good light"
        if (smile > 0.6f) out += "smiling"
        if (eyes > 0.7f && out.size < 3) out += "eyes open"
        if (beauty > 0.65f) out += "strong picture"
        if (frame > 0.9f && out.size < 3) out += "well framed"
        if (out.isEmpty()) out += "the best of its moment"
        return out.take(3).joinToString(", ").replaceFirstChar { it.uppercase() }
    }
}

class Best(val id: Long, val score: Float, val marks: Marks, val solo: Boolean, val moment: Int, /** the other photos of this moment, best first */ val others: List<Long>)

class BestResult(val picks: List<Best>, val mine: Int, val moments: Int, /** left out: blurry, dark, eyes closed, too small */ val weak: Int)

/**
 * Best of me: finds you, drops the weak shots, scores the rest and keeps the best one of each moment.
 * "Best" means well shot. What you heart and reject moves the weights towards your own taste.
 */
object BestPicker {
    private const val GAP = 4 * 3_600_000L            // the same gap Pull the rest uses for "one event"
    private val WEIGHTS = floatArrayOf(30f, 20f, 15f, 12f, 10f, 8f, 5f)

    /** How sure Sweep is that this face is yours. Two reference photos have to agree, so one odd pick can't pull in a stranger. */
    fun mine(f: Face, me: List<ByteArray>): Float {
        val s = me.map { FaceMath.same(it, f.who) }.sortedDescending()
        return if (s.isEmpty()) 0f else if (s.size == 1) s[0] else (s[0] + s[1]) / 2
    }

    const val SURE = 0.52f

    fun find(p: Portrait, me: List<ByteArray>): Face? = p.faces.map { it to mine(it, me) }.filter { it.second >= SURE }.maxByOrNull { it.second }?.first

    /** Nobody else of note: someone small in the background doesn't make it a group photo. */
    fun solo(p: Portrait, my: Face): Boolean = p.faces.none { it !== my && it.w * it.h > 0.35f * my.w * my.h }

    fun marks(p: Portrait, f: Face): Marks {
        fun ramp(v: Float, lo: Float, hi: Float) = ((v - lo) / (hi - lo)).coerceIn(0f, 1f)
        val light = if (f.light < 130) ramp(f.light, 45f, 115f) else 1f - ramp(f.light, 195f, 245f)
        val size = max(f.w, f.h)
        val frame = min(ramp(size, 0.05f, 0.14f), 1f - 0.7f * ramp(size, 0.55f, 0.9f)) *
            (if (f.x < -0.02f || f.y < -0.02f || f.x + f.w > 1.02f || f.y + f.h > 1.02f) 0.3f else 1f)
        return Marks(ramp(p.beauty, 4.3f, 6.1f), ramp(ln(max(1e-4f, f.crisp)), ln(0.015f), ln(0.35f)), light, ramp(f.eyes, 0.10f, 0.20f), f.smile, frame, 1f - ramp(abs(f.turned), 0.25f, 0.7f))
    }

    /** Why a photo is left out, or null when it can compete. */
    fun weak(f: Face): String? = when {
        f.px < 70 -> "too small"
        f.crisp < 0.014f -> "blurry"
        f.light < 38 -> "dark"
        f.eyes < 0.095f -> "eyes closed"
        f.x + f.w * 0.75f < 0.2f * f.w || f.x + f.w * 0.25f > 1f - 0.05f * f.w || f.y < -0.25f * f.h -> "cut off"
        else -> null
    }

    /**
     * The weights after your hearts and rejects. A part that is higher in what you heart counts for more, and the other way
     * round. Each part can at most double or lose three quarters, and two of each are needed before anything moves.
     */
    fun taste(liked: List<Marks>, not: List<Marks>): FloatArray {
        if (liked.size < 2 || not.size < 2) return WEIGHTS.copyOf()
        val sure = min(1f, (liked.size + not.size) / 12f)
        val w = FloatArray(WEIGHTS.size) { i ->
            val d = (liked.map { it.list[i] }.average() - not.map { it.list[i] }.average()).toFloat()
            WEIGHTS[i] * (1f + (2.5f * d * sure).coerceIn(-0.75f, 1f))
        }
        val sum = w.sum()
        return FloatArray(w.size) { w[it] * 100f / sum }
    }

    fun score(m: Marks, w: FloatArray): Float { val l = m.list; var s = 0f; for (i in l.indices) s += l[i] * w[i]; return s }

    /**
     * [soloOnly] keeps photos of you alone. [near] says two photos are nearly the same picture (a forward of an old shot);
     * it is only asked about photos that made the list. Hearted photos come first, rejected ones never come back.
     */
    fun pick(all: List<Portrait>, me: List<ByteArray>, soloOnly: Boolean, liked: Set<Long>, not: Set<Long>, near: (Long, Long) -> Boolean = { _, _ -> false }): BestResult {
        class Mine(val p: Portrait, val f: Face, val m: Marks, val solo: Boolean)
        val mine = all.mapNotNull { p -> find(p, me)?.let { f -> Mine(p, f, marks(p, f), solo(p, f)) } }
        val w = taste(mine.filter { it.p.id in liked }.map { it.m }, mine.filter { it.p.id in not }.map { it.m })
        val pool = mine.filter { (!soloOnly || it.solo) }
        val good = pool.filter { it.p.id in liked || (weak(it.f) == null && it.p.id !in not) }
        // moments: walk through time and start a new one after a gap
        val moment = HashMap<Long, Int>()
        var last = Long.MIN_VALUE; var k = -1
        for (x in good.sortedBy { it.p.date }) { if (last == Long.MIN_VALUE || x.p.date - last > GAP) k++; last = x.p.date; moment[x.p.id] = k }
        val ranked = good.groupBy { moment.getValue(it.p.id) }.map { (no, l) ->
            val s = l.sortedWith(compareByDescending<Mine> { it.p.id in liked }.thenByDescending { score(it.m, w) })
            Best(s[0].p.id, score(s[0].m, w), s[0].m, s[0].solo, no, s.drop(1).map { it.p.id })
        }.sortedWith(compareByDescending<Best> { it.id in liked }.thenByDescending { it.score })
        val picks = ArrayList<Best>()
        for (b in ranked) if (b.id in liked || picks.none { near(it.id, b.id) }) picks += b
        return BestResult(picks, mine.size, k + 1, pool.count { it.p.id !in liked && it.p.id !in not && weak(it.f) != null })
    }
}
