import com.sweep.app.analysis.*
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** Checks for Best of me that need no phone: bash tests/run.sh. With model outputs in a folder it also compares the sums with Python's. */
var n = 0
val bad = ArrayList<String>()
fun yes(ok: Boolean, what: String) { n++; if (!ok) bad += what }
fun eq(a: Any?, b: Any?, what: String) = yes(a == b, "$what: wanted <$b>, got <$a>")
fun near(a: Float, b: Float, by: Float, what: String) = yes(abs(a - b) <= by, "$what: wanted $b, got $a")

const val DAY = 86_400_000L
val R = java.util.Random(3)
fun person(seed: Long) = java.util.Random(seed).let { r -> ByteArray(128) { (r.nextGaussian() * 40).toInt().coerceIn(-127, 127).toByte() } }
fun like(p: ByteArray, wobble: Int) = ByteArray(p.size) { (p[it] + (R.nextGaussian() * wobble).toInt()).coerceIn(-127, 127).toByte() }

fun main(args: Array<String>) {
    args.firstOrNull()?.let { dir -> File(dir).listFiles()!!.filter { it.name.startsWith("raw_") }.sorted().forEach { compare(it) } }

    val me = person(1); val sis = like(me, 45); val other = person(9)
    val refs = List(4) { like(me, 15) }
    fun face(who: ByteArray, x: Float = 0.4f, size: Float = 0.2f, eyes: Float = 0.25f, smile: Float = 0.5f, crisp: Float = 0.5f, light: Float = 140f, px: Int = 400) =
        Face(x, 0.3f, size, size * 1.3f, eyes, smile, 0f, crisp, light, px, like(who, 12))
    yes(BestPicker.mine(face(me), refs) > 0.8f, "finds me"); yes(BestPicker.mine(face(other), refs) < 0.3f, "not a stranger")
    yes(BestPicker.mine(face(me), listOf(like(me, 10), other)) < BestPicker.mine(face(me), listOf(like(me, 10), like(me, 10))), "one wrong reference photo weakens the match")
    eq(BestPicker.find(Portrait(1, 0, 5f, emptyList()), refs), null, "nobody there")

    fun p(id: Long, day: Double, beauty: Float = 5.2f, vararg f: Face) = Portrait(id, (day * DAY).toLong(), beauty, f.toList())
    val all = listOf(
        p(1, 1.0, 5.2f, face(me)), p(2, 1.01, 5.9f, face(me, smile = 1f)), p(3, 1.02, 5.0f, face(me)),           // one evening: 2 is best
        p(4, 9.0, 5.5f, face(me), face(other, x = 0.7f)),                                                          // with someone
        p(5, 12.0, 5.4f, face(me), face(other, x = 0.8f, size = 0.04f)),                                           // someone far behind
        p(6, 20.0, 6.0f, face(me, crisp = 0.008f)), p(7, 21.0, 6.0f, face(me, light = 25f)), p(8, 22.0, 6.0f, face(me, eyes = 0.06f)), p(9, 23.0, 6.0f, face(me, px = 40)),
        p(10, 30.0, 6.1f, face(other)), p(11, 31.0, 6.1f),
        p(12, 40.0, 4.6f, face(me, smile = 0f, light = 90f)),
    )
    val solo = BestPicker.pick(all, refs, true, emptySet(), emptySet())
    eq(solo.picks.map { it.id }, listOf(2L, 5L, 12L), "alone, the best of each moment, best first"); eq(solo.picks[0].others.toSet(), setOf(1L, 3L), "the rest of that evening")
    eq(solo.weak, 4, "blurry, dark, eyes closed and tiny ones are out"); eq(solo.mine, 10, "photos of me")
    val any = BestPicker.pick(all, refs, false, emptySet(), emptySet()); eq(any.picks.map { it.id }.toSet(), setOf(2L, 4L, 5L, 12L), "the switch adds photos with others")
    val liked = BestPicker.pick(all, refs, true, setOf(12L), setOf(2L)).picks.map { it.id }
    eq(liked[0], 12L, "a heart goes first"); eq(liked.toSet(), setOf(12L, 5L, liked.first { it == 1L || it == 3L }), "a rejected one never returns, and the next best of its moment takes its place")
    yes(6L in BestPicker.pick(all, refs, true, setOf(6L), emptySet()).picks.map { it.id }, "a blurry one you heart still counts")
    eq(BestPicker.pick(all, refs, true, emptySet(), emptySet(), near = { a, b -> setOf(a, b) == setOf(2L, 5L) }).picks.map { it.id }, listOf(2L, 12L), "a forward of the same picture shows once")
    eq(BestPicker.pick(emptyList(), refs, true, emptySet(), emptySet()).picks.size, 0, "empty gallery")
    eq(BestPicker.pick(all, emptyList(), true, emptySet(), emptySet()).mine, 0, "no reference photos, nobody found")

    // taste: he likes serious photos, not smiling ones
    fun m(smile: Float) = Marks(0.5f, 0.8f, 0.9f, 1f, smile, 1f, 1f)
    val base = BestPicker.taste(emptyList(), emptyList()); val w = BestPicker.taste(List(6) { m(0.1f) }, List(6) { m(0.9f) })
    near(base.sum(), 100f, 0.01f, "weights add up"); near(w.sum(), 100f, 0.01f, "still 100 after learning"); yes(w[4] < base[4] * 0.4f && w[0] > base[0], "smile counts for much less"); yes(w[4] > 0f, "but never nothing")
    yes(BestPicker.taste(List(1) { m(0f) }, List(9) { m(1f) }).contentEquals(base), "one heart is not a taste")
    eq(m(0.9f).words(), "Sharp, good light, smiling", "says why"); eq(Marks(0f, 0f, 0f, 0f, 0f, 0f, 0f).words(), "The best of its moment", "or that it's the best there was")
    yes(BestPicker.weak(face(me, x = -0.17f)) == "cut off", "half a face is out"); eq(BestPicker.weak(face(me)), null, "a good one stays")

    val a = FaceMath.align(floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f))
    near(a[0], 1f, 1e-4f, "already in place"); near(a[1], 0f, 1e-4f, "no turn"); near(a[2], 0f, 1e-2f, "no move")
    println("$n checks, ${bad.size} failed"); bad.forEach { println(" - $it") }
    if (bad.isNotEmpty()) kotlin.system.exitProcess(1)
}

private fun compare(f: File) {
    val l = f.readLines().map { s -> s.trim().split(' ').map { it.toFloat() }.toFloatArray() }
    val r = l[15]
    val fs = FaceMath.decode(l.subList(0, 3), l.subList(3, 6), l.subList(6, 9), l.subList(9, 12), l[12][0])
    eq(fs.size, r[0].toInt(), "${f.name}: faces")
    val b = fs[0]; val by = max(b.w, 100f) * 1e-3f
    listOf(b.x, b.y, b.w, b.h).forEachIndexed { i, v -> near(v, r[1 + i], by, "${f.name}: box $i") }
    b.pts.forEachIndexed { i, v -> near(v, r[5 + i], by, "${f.name}: point $i") }
    val a = FaceMath.align(b.pts); near(a[0], r[15], 1e-3f, "turn a"); near(a[1], r[16], 1e-3f, "turn b"); near(a[2], r[17], 0.05f, "move x"); near(a[3], r[18], 0.05f, "move y")
    near(FaceMath.look(l[13]).eyes, r[19], if (FaceMath.look(l[13]).turned > 0.25f) 0.05f else 1e-3f, "${f.name}: eyes"); near(FaceMath.crisp(l[14], 80, 88), r[20], r[20] * 1e-2f, "${f.name}: crisp")
}
