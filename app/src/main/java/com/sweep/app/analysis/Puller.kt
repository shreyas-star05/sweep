package com.sweep.app.analysis

import com.sweep.app.data.MediaItem
import com.sweep.app.data.Source
import java.util.Calendar
import kotlin.math.abs

/** `sure` starts ticked, `maybe` is shown but starts unticked. */
class Pulled(val sure: List<Long>, val maybe: List<Long>) {
    val size: Int get() = sure.size + maybe.size
}

/**
 * @param event   everything from the same occasion as the anchor; null when it can't be placed in one
 * @param looks   pictures from any date that look like the anchor
 * @param sent    true when `event` means "arrived together" (WhatsApp, downloads) and not "shot together"
 */
class PullResult(
    val anchor: Long,
    val event: Pulled?,
    val looks: Pulled,
    val from: Long,
    val to: Long,
    val sent: Boolean,
)

/**
 * "Pull the rest": starts at one photo and gathers everything that belongs with it.
 *
 * Same event = plain clock work. Walk out from the photo until nothing was shot for [GAP] either
 * side, then add received copies (WhatsApp etc.) that look like something shot at the event, since
 * those carry the date they arrived.
 * Looks the same = the image model, across the whole gallery.
 *
 * Cut-offs were set on ~1,200 real photos: unrelated pairs score under 0.3 (99.9% of the time),
 * same-place pairs about 0.6, recompressed copies above 0.8.
 */
object Puller {

    const val SURE = 0.55f
    const val MAYBE = 0.40f
    private const val SEED = 0.60f
    private const val LINK = 0.35f          // enough for things that also arrived minutes apart
    private const val MAX_MAYBE = 120
    private const val HOUR = 3_600_000L
    const val GAP = 4 * HOUR
    private const val BURST_GAP = 10 * 60_000L
    private const val AFTER = 7 * 24 * HOUR  // friends keep sending photos for about a week
    private const val AROUND = 36 * HOUR
    private const val REPS = 60

    /** Received and saved files carry an arrival date; only these know when they were shot. */
    private fun shot(m: MediaItem) = m.source == Source.CAMERA || m.source == Source.OTHER

    private val stamp = Regex("(?<!\\d)(20\\d{2})(0[1-9]|1[0-2])([0-2]\\d|3[01])[_-]?([01]\\d|2[0-3])([0-5]\\d)([0-5]\\d)")

    /**
     * When it was really shot, or 0 if unknown. Photos copied from an old phone can lose their date
     * and all get the copy date; reading the file name (20261014_183022.jpg) avoids treating
     * thousands of them as one giant event.
     */
    fun shotAt(m: MediaItem): Long {
        if (!shot(m)) return 0L
        if (m.taken) return m.date
        val g = stamp.find(m.name)?.groupValues ?: return 0L
        val c = Calendar.getInstance()
        c.clear()
        c.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
        return c.timeInMillis
    }

    fun pull(
        anchor: MediaItem,
        items: List<MediaItem>,
        vecs: Map<Long, Vec>,
        feats: Map<Long, Features>,
    ): PullResult {
        val av = vecs[anchor.id]
        val looks = looks(anchor, items, vecs, av)

        // Work out which shot-time to build the event around.
        var centre = shotAt(anchor)
        if (centre == 0L && !shot(anchor) && av != null) {
            // A photo a friend sent: find the event you were at that it matches.
            var best = 0f
            for (m in items) {
                val t = shotAt(m)
                if (t == 0L || t > anchor.date + HOUR || t < anchor.date - AFTER) continue
                val s = vecs[m.id]?.sim(av) ?: continue
                if (s > best) {
                    best = s
                    if (s >= SEED) centre = t
                }
            }
        }
        if (centre != 0L) return event(anchor, centre, items, vecs, feats, looks)

        if (!shot(anchor) && anchor.source != Source.SCREENSHOT) {
            burst(anchor, items, vecs)?.let { (p, from, to) ->
                return PullResult(anchor.id, p, looks, from, to, sent = true)
            }
        }
        return PullResult(anchor.id, null, looks, anchor.date, anchor.date, sent = false)
    }

    private fun looks(anchor: MediaItem, items: List<MediaItem>, vecs: Map<Long, Vec>, av: Vec?): Pulled {
        if (av == null) return Pulled(listOf(anchor.id), emptyList())
        val direct = ArrayList<Pair<Long, Float>>()
        for (m in items) if (m.id != anchor.id) vecs[m.id]?.let { direct += m.id to it.sim(av) }
        // The closest few help find the rest: same thing from another angle.
        val seeds = direct.filter { it.second >= SEED }.sortedByDescending { it.second }.take(11)
            .mapNotNull { vecs[it.first] } + av
        val scored = direct.map { (id, d) ->
            if (d < 0.2f || seeds.size == 1) id to d
            else {
                val v = vecs.getValue(id)
                var s = 0f
                for (x in seeds) s += x.sim(v)
                id to maxOf(d, s / seeds.size)
            }
        }.filter { it.second >= MAYBE }.sortedByDescending { it.second }
        return Pulled(
            sure = listOf(anchor.id) + scored.filter { it.second >= SURE }.map { it.first },
            maybe = scored.filter { it.second < SURE }.take(MAX_MAYBE).map { it.first },
        )
    }

    private fun event(
        anchor: MediaItem,
        centre: Long,
        items: List<MediaItem>,
        vecs: Map<Long, Vec>,
        feats: Map<Long, Features>,
        looks: Pulled,
    ): PullResult {
        val timed = items.mapNotNull { m -> shotAt(m).takeIf { it != 0L }?.let { m to it } }.sortedBy { it.second }
        var lo = timed.indexOfFirst { it.second >= centre }
        if (lo < 0) lo = timed.lastIndex
        var hi = lo
        while (lo > 0 && timed[lo].second - timed[lo - 1].second <= GAP) lo--
        while (hi < timed.lastIndex && timed[hi + 1].second - timed[hi].second <= GAP) hi++
        val core = timed.subList(lo, hi + 1)
        val from = core.first().second
        val to = core.last().second
        val coreIds = core.mapTo(HashSet()) { it.first.id }

        // A bill or ID snapped during the party isn't party clutter: show it, don't tick it.
        val anchorPaper = paper(feats[anchor.id])
        val sure = ArrayList<Long>()
        val maybe = ArrayList<Long>()
        for ((m, _) in core) {
            if (m.id != anchor.id && !anchorPaper && paper(feats[m.id])) maybe += m.id else sure += m.id
        }

        // Compare against an even spread of the event's own pictures.
        val withVec = core.mapNotNull { vecs[it.first.id] }
        val step = maxOf(1, withVec.size / REPS)
        val reps = withVec.filterIndexed { i, _ -> i % step == 0 }
        val extra = ArrayList<Pair<Long, Float>>()
        if (reps.isNotEmpty()) for (m in items) {
            if (m.id in coreIds || m.source == Source.SCREENSHOT) continue
            val v = vecs[m.id] ?: continue
            val t = shotAt(m)
            val near = if (t != 0L) t in (from - AROUND)..(to + AROUND)
            else !shot(m) && m.date in (from - HOUR)..(to + AFTER)
            if (!near) continue
            var best = 0f
            for (r in reps) best = maxOf(best, r.sim(v))
            // Shot on another day by you: likely the same trip, but not the same occasion. Ask.
            if (best >= SURE && t == 0L) extra += m.id to best
            else if (best >= MAYBE + 0.05f) maybe += m.id
        }
        sure += extra.sortedByDescending { it.second }.map { it.first }
        if (anchor.id !in sure) sure.add(0, anchor.id)
        maybe.remove(anchor.id)
        return PullResult(anchor.id, Pulled(sure, maybe.take(MAX_MAYBE)), looks, from, to, sent = false)
    }

    /** Files that landed in the same folder within minutes of each other. */
    private fun burst(anchor: MediaItem, items: List<MediaItem>, vecs: Map<Long, Vec>): Triple<Pulled, Long, Long>? {
        val same = items.filter { it.source == anchor.source && it.bucket == anchor.bucket }.sortedBy { it.date }
        val at = same.indexOfFirst { it.id == anchor.id }
        if (at < 0) return null
        var lo = at
        var hi = at
        while (lo > 0 && same[lo].date - same[lo - 1].date <= BURST_GAP) lo--
        while (hi < same.lastIndex && same[hi + 1].date - same[hi].date <= BURST_GAP) hi++
        if (lo == hi) return null
        val all = same.subList(lo, hi + 1)
        // Several chats can deliver at once, so tick only what connects to the anchor by looks.
        val linked = linkedSetOf(anchor.id)
        val todo = ArrayDeque(listOf(anchor.id))
        while (todo.isNotEmpty() && linked.size < 600) {
            val v = vecs[todo.removeFirst()] ?: continue
            for (m in all) if (m.id !in linked && (vecs[m.id]?.sim(v) ?: 0f) >= LINK) {
                linked += m.id
                todo += m.id
            }
        }
        val rest = all.filter { it.id !in linked }.sortedBy { abs(it.date - anchor.date) }.map { it.id }
        return Triple(
            Pulled(all.filter { it.id in linked }.map { it.id }, rest.take(MAX_MAYBE)),
            all.first().date,
            all.last().date,
        )
    }

    /** Bills, IDs, whiteboards: text-like and bright. Dim party shots can look text-like too, so brightness matters. */
    private fun paper(f: Features?) = f != null && f.texty >= Learner.TEXTY && f.bright >= 100f && f.faces == 0
}
