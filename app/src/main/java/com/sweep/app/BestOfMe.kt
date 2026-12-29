package com.sweep.app

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sweep.app.analysis.BestPicker
import com.sweep.app.analysis.BestResult
import com.sweep.app.analysis.FaceMath
import com.sweep.app.analysis.FaceReader
import com.sweep.app.analysis.Portrait
import com.sweep.app.data.MediaItem
import com.sweep.app.data.Source
import com.sweep.app.data.SweepDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** One of the photos you showed Sweep to say "this is me". */
class Me(val id: Long, val who: ByteArray)

/**
 * Best of me. You show it a few photos of yourself; it goes through the gallery once, remembers every face as numbers on
 * this phone, and ranks the ones that are you. Showing it other photos later needs no second pass.
 */
class BestOfMe(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val db: SweepDb,
    private val dbIo: kotlinx.coroutines.CoroutineDispatcher,
    private val say: (String) -> Unit,
    /** Photos to go through, newest first. */
    private val gallery: () -> List<MediaItem>,
    private val near: (Long, Long) -> Boolean,
) {
    val me = mutableStateListOf<Me>()
    var solo by mutableStateOf(true)
        private set
    var liked by mutableStateOf<Set<Long>>(emptySet())
        private set
    var not by mutableStateOf<Set<Long>>(emptySet())
        private set
    var result by mutableStateOf<BestResult?>(null)
        private set
    var done by mutableIntStateOf(0)
        private set
    var total by mutableIntStateOf(0)
        private set
    var scanning by mutableStateOf(false)
        private set
    var checking by mutableStateOf<Long?>(null)
        private set
    /** True while you are choosing your own photos. */
    var choosing by mutableStateOf(false)
    var ready by mutableStateOf(false)
        private set

    private val seen = ConcurrentHashMap<Long, Portrait>()
    private val lanes = List(2) { Dispatchers.Default.limitedParallelism(1) }
    private val readers = arrayOfNulls<FaceReader>(2)
    private var broken = false
    private var job: Job? = null
    private var rankJob: Job? = null

    /** Opens the page: loads what is known, then goes on with the scan if you have shown your photos. */
    fun open() {
        scope.launch {
            if (!ready) {
                val saved = withContext(dbIo) { db.loadPortraits() }
                seen.putAll(saved)
                withContext(dbIo) { db.getString("me_refs") }?.split("|")?.forEach { s ->
                    val (id, v) = s.split(":").takeIf { it.size == 2 } ?: return@forEach
                    runCatching { me += Me(id.toLong(), Base64.decode(v, Base64.NO_WRAP)) }
                }
                liked = ids("me_like"); not = ids("me_not")
                solo = withContext(dbIo) { db.getString("me_solo") } != "0"
                choosing = me.size < LEAST
                ready = true
            }
            rank()
            scan()
        }
    }

    private suspend fun ids(k: String): Set<Long> = withContext(dbIo) { db.getString(k) }.orEmpty().split(",").mapNotNull { it.toLongOrNull() }.toSet()

    private fun keep(k: String, v: String) { scope.launch(dbIo) { db.putString(k, v) } }

    private fun reader(i: Int): FaceReader? {
        if (broken) return null
        return readers[i] ?: try { FaceReader(ctx).also { readers[i] = it } } catch (t: Throwable) {
            android.util.Log.e("Sweep", "face models", t)
            broken = true
            null
        }
    }

    /** Tapped while choosing: adds the photo, or takes it off again. */
    fun toggleMe(m: MediaItem) {
        if (me.any { it.id == m.id }) { me.removeAll { it.id == m.id }; saveMe(); return }
        if (checking != null) return
        if (me.size >= MOST) { say("$MOST is plenty. Take one off to add another."); return }
        checking = m.id
        scope.launch {
            val p = seen[m.id] ?: withContext(lanes[0]) { reader(0)?.read(ctx.contentResolver, m) }?.also { seen[m.id] = it; val s = it; launch(dbIo) { db.savePortraits(listOf(s)) } }
            checking = null
            val clear = p?.faces.orEmpty().filter { it.px >= 80 && it.crisp > 0.02f }
            val f = clear.maxByOrNull { it.w * it.h }
            when {
                broken -> say("The face models couldn't start on this phone.")
                f == null -> say("No clear face in this one. Try another.")
                clear.size > 1 && clear.any { it !== f && it.w * it.h > 0.35f * f.w * f.h } -> say("More than one person here. Pick one where you're alone.")
                me.size >= 2 && me.map { FaceMath.same(it.who, f.who) }.average() < 0.30 -> say("This doesn't look like the person in the others.")
                else -> { me += Me(m.id, f.who); saveMe() }
            }
        }
    }

    private fun saveMe() = keep("me_refs", me.joinToString("|") { "${it.id}:${Base64.encodeToString(it.who, Base64.NO_WRAP)}" })

    fun doneChoosing() {
        if (me.size < LEAST) return
        choosing = false
        result = null
        rank()
        scan()
    }

    fun switchSolo(on: Boolean) { solo = on; keep("me_solo", if (on) "1" else "0"); rank() }

    fun like(id: Long, on: Boolean) {
        liked = if (on) liked + id else liked - id
        if (on) not = not - id
        saveTaste()
    }

    fun reject(id: Long, on: Boolean) {
        not = if (on) not + id else not - id
        if (on) liked = liked - id
        saveTaste()
    }

    private fun saveTaste() { keep("me_like", liked.joinToString(",")); keep("me_not", not.joinToString(",")); rank() }

    fun rank() {
        if (me.size < LEAST) { result = null; return }
        rankJob?.cancel()
        rankJob = scope.launch {
            val live = gallery().mapTo(HashSet()) { it.id }
            val refs = me.map { it.who }; val s = solo; val l = liked; val n = not
            result = withContext(Dispatchers.Default) { BestPicker.pick(seen.values.filter { it.id in live }, refs, s, l, n, near) }
        }
    }

    /** One pass, newest first, two photos at a time. Picks up where it stopped if the app is closed. */
    private fun scan() {
        if (job?.isActive == true || me.size < LEAST) return
        job = scope.launch {
            val all = gallery()
            val todo = all.filter { !seen.containsKey(it.id) }
            total = all.size
            done = all.size - todo.size
            if (todo.isEmpty()) return@launch
            scanning = true
            var since = 0
            for (chunk in todo.chunked(24)) {
                val got = lanes.indices.map { k -> async(lanes[k]) { chunk.filterIndexed { i, _ -> i % lanes.size == k }.mapNotNull { m -> reader(k)?.let { r -> r.read(ctx.contentResolver, m) ?: Portrait(m.id, m.date, 0f, emptyList()) } } } }.awaitAll().flatten()
                if (broken) { say("The face models couldn't start on this phone."); break }
                got.forEach { seen[it.id] = it }
                withContext(dbIo) { db.savePortraits(got) }
                done += chunk.size
                since += chunk.size
                if (since >= 96) { since = 0; rank() }
            }
            scanning = false
            rank()
        }
    }

    /** The gallery changed: forget nothing, just go on with what is new. */
    fun refresh() { if (ready) { rank(); scan() } }

    companion object {
        const val LEAST = 3
        const val MOST = 8

        /** Worth looking for a face in: not a video, a screenshot or a page of text. */
        fun worth(m: MediaItem, texty: Float?): Boolean = !m.isVideo && m.source != Source.SCREENSHOT && m.mime != "image/gif" && (texty == null || texty < 0.6f)
    }
}
