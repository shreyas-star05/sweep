package com.sweep.app.analysis

import com.sweep.app.data.MediaItem
import kotlin.math.abs
import kotlin.math.ln

/** A set of near-identical photos: burst shots, retakes, the same forward saved twice. */
class Group(val id: Int, val ids: List<Long>, val best: Long, val reclaim: Long, val date: Long)

object Lookalikes {

    private const val WINDOW_MS = 5 * 60_000L   // shots taken within 5 minutes of each other
    private const val NEAR_BITS = 8             // fingerprints differing in ≤ 8 of 64 bits

    fun build(items: List<MediaItem>, feats: Map<Long, Features>): List<Group> {
        val list = items.filter { !it.isVideo && feats.containsKey(it.id) }.sortedBy { it.date }
        val n = list.size
        if (n < 2) return emptyList()
        val f = Array(n) { feats.getValue(list[it].id) }
        val parent = IntArray(n) { it }

        fun find(x: Int): Int {
            var a = x
            while (parent[a] != a) {
                parent[a] = parent[parent[a]]
                a = parent[a]
            }
            return a
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        // 1) Similar shots taken close together
        for (i in 0 until n) {
            var j = i + 1
            while (j < n && list[j].date - list[i].date <= WINDOW_MS) {
                if (Analyzer.hamming(f[i].dhash, f[j].dhash) <= NEAR_BITS &&
                    sameShape(list[i], list[j]) &&
                    abs(f[i].bright - f[j].bright) < 40f
                ) union(i, j)
                j++
            }
        }

        // 2) Exact-looking duplicates anywhere in time (same fingerprint, same shape)
        val byHash = HashMap<Long, Int>()
        for (i in 0 until n) {
            val h = f[i].dhash
            if (h == 0L || h == -1L || f[i].sharp < 5f) continue  // flat images have meaningless prints
            val prev = byHash[h]
            if (prev == null) byHash[h] = i
            else if (sameShape(list[prev], list[i]) && abs(f[prev].texty - f[i].texty) < 0.15f) union(prev, i)
        }

        val buckets = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) buckets.getOrPut(find(i)) { ArrayList() }.add(i)

        var gid = 0
        return buckets.values
            .filter { it.size >= 2 }
            .map { idx ->
                val members = idx.sortedBy { list[it].date }
                val bestIdx = members.maxBy { quality(list[it], f[it]) }
                val best = list[bestIdx]
                Group(
                    id = gid++,
                    ids = members.map { list[it].id },
                    best = best.id,
                    reclaim = members.sumOf { list[it].size } - best.size,
                    date = list[members.first()].date,
                )
            }
            .sortedByDescending { it.reclaim }
    }

    private fun sameShape(a: MediaItem, b: MediaItem): Boolean {
        if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return true
        val ra = a.width.toFloat() / a.height
        val rb = b.width.toFloat() / b.height
        return abs(ra - rb) < 0.08f
    }

    /** Sharpest, biggest, well-exposed shot wins. */
    private fun quality(item: MediaItem, f: Features): Double {
        val exposure = if (f.bright in 50f..215f) 0.5 else 0.0
        val pixels = (item.width.toLong() * item.height).coerceAtLeast(1L).toDouble()
        return ln(f.sharp + 1.0) + 0.3 * ln(pixels) + exposure + if (f.faces > 0) 0.2 else 0.0
    }
}
