package com.sweep.app

import android.Manifest
import android.app.Application
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sweep.app.analysis.Analyzer
import com.sweep.app.analysis.Embedder
import com.sweep.app.analysis.Features
import com.sweep.app.analysis.Group
import com.sweep.app.analysis.Learner
import com.sweep.app.analysis.Lookalikes
import com.sweep.app.analysis.PullResult
import com.sweep.app.analysis.Puller
import com.sweep.app.analysis.Vec
import com.sweep.app.analysis.Verdict
import com.sweep.app.data.MediaItem
import com.sweep.app.data.MediaRepository
import com.sweep.app.data.Source
import com.sweep.app.data.Status
import com.sweep.app.data.SweepDb
import com.sweep.app.ui.fmtBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.random.Random

enum class PermState { UNKNOWN, NONE, PARTIAL, FULL }

enum class DeckType(val title: String, val emoji: String) {
    SMART("Smart Sweep", "✨"),
    LOOKALIKES("Look-alikes", "👯"),
    SCREENSHOTS("Screenshots", "📱"),
    WHATSAPP("WhatsApp", "💬"),
    VIDEOS("Biggest videos", "🎬"),
    LARGE("Large files", "🐘"),
    BLURRY("Blurry", "🌫️"),
    DARK("Dark & pocket shots", "🌑"),
    TEXT("Docs & text", "📄"),
    PEOPLE("People", "🙂"),
    CAMERA("Camera", "📸"),
    DOWNLOADS("Downloads", "⬇️"),
    SOCIAL("Social apps", "📲"),
    OTHER("Other folders", "🗂️"),
    ON_THIS_DAY("On this day", "🎂"),
    RANDOM("Random 100", "🎲"),
    OLDEST("Oldest first", "🕰️"),
    MONTH("Month", "📅"),
    LATER("Review later", "⏰"),
    MAYBE("Delete later", "🕓"),
    FAVS("Favourites", "💖"),
}

data class Deck(val type: DeckType, val year: Int = 0, val month: Int = 0, val blitz: Boolean = false) {
    val title: String
        get() = when {
            blitz -> "60-sec Blitz"
            type == DeckType.MONTH ->
                YearMonth.of(year, month).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
            else -> type.title
        }
}

sealed class Screen {
    data object Home : Screen()
    data class Swipe(val deck: Deck) : Screen()
    data class Pile(val type: DeckType) : Screen()
    data class Looks(val groupId: Int? = null) : Screen()
    data object Months : Screen()
    data object Pick : Screen()
    data class Pull(val anchor: Long) : Screen()
    data object Best : Screen()
    data object Bin : Screen()
    data object Stats : Screen()
}

enum class Action { KEEP, BIN, LATER, MAYBE, FAV, ALBUM }

data class SessionStats(
    val swiped: Int = 0,
    val kept: Int = 0,
    val binned: Int = 0,
    val binBytes: Long = 0L,
    val later: Int = 0,
    val maybe: Int = 0,
    val favs: Int = 0,
)

data class Tile(val count: Int, val bytes: Long)

data class MonthRow(val year: Int, val month: Int, val count: Int, val bytes: Long, val reviewed: Int)

data class Totals(
    val kept: Int = 0,
    val binned: Int = 0,
    val pending: Int = 0,
    val pendingBytes: Long = 0L,
    val undecided: Int = 0,
    val later: Int = 0,
    val maybe: Int = 0,
    val favs: Int = 0,
    val total: Int = 0,
)

/** A system confirmation (bin / restore / delete / move) waiting to be shown. */
class SysReq(val sender: IntentSender, val onResult: (Boolean) -> Unit) {
    var launched = false
}

class Insight(val label: String, val binRate: Float, val total: Int, val bins: Int)

class SourceRow(val source: Source, val count: Int, val bytes: Long)

/** One mass bin, kept so the whole lot can come back in one tap (also after closing the app). */
class Batch(val prev: Map<Long, Status?>, val favs: Set<Long>, val bytes: Long, val at: Long) {
    val count: Int get() = prev.size

    fun encode(): String =
        "$at;$bytes;" + prev.entries.joinToString(",") { (id, s) -> "$id:${s?.code ?: 0}:${if (id in favs) 1 else 0}" }

    companion object {
        fun decode(s: String?): Batch? = try {
            val p = s.orEmpty().split(";")
            val prev = LinkedHashMap<Long, Status?>()
            val fv = HashSet<Long>()
            for (e in p[2].split(",")) {
                val (id, st, f) = e.split(":")
                prev[id.toLong()] = Status.of(st.toInt())
                if (f == "1") fv += id.toLong()
            }
            Batch(prev, fv, p[1].toLong(), p[0].toLong())
        } catch (e: Exception) {
            null
        }
    }
}

private class UndoEntry(
    val id: Long,
    val prevStatus: Status?,
    val prevFav: Boolean,
    val prevMove: String?,
    val action: Action,
    val keys: List<String>,
    val size: Long,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Application = app
    private val repo = MediaRepository(app)
    private val db = SweepDb(app)
    private var learner = Learner()
    private val dbIo = Dispatchers.IO.limitedParallelism(1)
    private val thumbIo = Dispatchers.IO.limitedParallelism(3)
    private val nowMs = System.currentTimeMillis()

    // ------------------------------------------------------------------ navigation

    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen: Screen get() = stack.last()

    fun go(s: Screen) {
        stack.add(s)
    }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        val leaving = stack.removeAt(stack.lastIndex)
        if (leaving is Screen.Swipe) endSessionInternal()
        return true
    }

    // ------------------------------------------------------------------ state

    var permission by mutableStateOf(PermState.UNKNOWN)

        private set
    var canManageMedia by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set

    var items by mutableStateOf<List<MediaItem>>(emptyList())

        private set
    private var byId: Map<Long, MediaItem> = emptyMap()
    val status = mutableStateMapOf<Long, Status>()
    var favs by mutableStateOf<Set<Long>>(emptySet())
        private set
    val moves = mutableStateMapOf<Long, String>()
    private val decisionKeys = LinkedHashMap<Long, List<String>>()

    private val feats = ConcurrentHashMap<Long, Features>()
    private val keyCache = ConcurrentHashMap<Long, List<String>>()
    var analyzed by mutableIntStateOf(0)
        private set
    var analyzing by mutableStateOf(false)
        private set

    var groups by mutableStateOf<List<Group>>(emptyList())

        private set
    private var groupOf: Map<Long, Int> = emptyMap()
    var tiles by mutableStateOf<Map<DeckType, Tile>>(emptyMap())
        private set
    var months by mutableStateOf<List<MonthRow>>(emptyList())
        private set
    var trashed by mutableStateOf<List<MediaItem>>(emptyList())
        private set
    var trashLoading by mutableStateOf(false)
        private set
    var albums by mutableStateOf(DEFAULT_ALBUMS)
        private set
    var totals by mutableStateOf(Totals())
        private set
    var clearedBytes by mutableLongStateOf(0L)
        private set
    var freedBytes by mutableLongStateOf(0L)
        private set
    var streak by mutableIntStateOf(0)
        private set
    private var blurT = 40f

    var sysReq by mutableStateOf<SysReq?>(null)

        private set
    var toast by mutableStateOf<String?>(null)
    var milestone by mutableStateOf<String?>(null)

    // ------------------------------------------------------------------ swipe session

    var deck by mutableStateOf<Deck?>(null)

        private set
    val queue = mutableStateListOf<Long>()
    var queueLoading by mutableStateOf(false)
        private set
    var session by mutableStateOf(SessionStats())
        private set
    private val undo = ArrayList<UndoEntry>()
    var undoCount by mutableIntStateOf(0)
        private set
    private var seedCounter = 0

    val learnerReady: Boolean get() = learner.decisions >= 12

    fun item(id: Long): MediaItem? = byId[id]

    fun groupFor(id: Long): Group? = groupOf[id]?.let { gid -> groups.firstOrNull { it.id == gid } }

    fun verdict(id: Long): Verdict? = byId[id]?.let { learner.score(keysOf(it), feats[it.id]?.emb, true) }

    // ------------------------------------------------------------------ permissions & loading

    fun checkPermission() {
        val full = if (Build.VERSION.SDK_INT >= 33) {
            granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val partial = Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val next = when {
            full -> PermState.FULL
            partial -> PermState.PARTIAL
            else -> PermState.NONE
        }
        canManageMedia = repo.canManageMedia()
        val was = permission
        permission = next
        if (next != PermState.NONE && next != was) load()
    }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    private class Loaded(
        val rows: LinkedHashMap<Long, SweepDb.Row>,
        val favs: Set<Long>,
        val moves: Map<Long, String>,
        val feats: Map<Long, Features>?,
        val media: List<MediaItem>,
        val albums: String?,
        val cleared: Long,
        val freed: Long,
        val batch: String?,
    )

    private var loadJob: Job? = null

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (items.isEmpty()) loading = true
            val needFeats = feats.isEmpty()
            val loaded = withContext(Dispatchers.IO) {
                Loaded(
                    rows = db.loadStatus(),
                    favs = db.loadFavs(),
                    moves = db.loadMoves(),
                    feats = if (needFeats) db.loadFeatures() else null,
                    media = repo.loadAll(),
                    albums = db.getString("albums"),
                    cleared = db.getLong("binned_bytes"),
                    freed = db.getLong("freed_bytes"),
                    batch = db.getString("last_batch"),
                )
            }
            loaded.feats?.let { feats.putAll(it) }
            val live = loaded.media.associateBy { it.id }
            val rows = LinkedHashMap(loaded.rows)

            // Items Sweep binned that are back in the gallery (restored elsewhere): forget that decision.
            val restored = rows.filter { (id, r) ->
                (r.status == Status.BINNED || r.status == Status.PURGED) && live.containsKey(id)
            }.keys.toList()
            restored.forEach { rows.remove(it) }
            if (restored.isNotEmpty()) {
                launch(dbIo) { restored.forEach { db.setStatus(it, null, 0L, emptyList()) } }
            }

            byId = live
            items = loaded.media
            status.clear()
            status.putAll(rows.mapValues { it.value.status })
            decisionKeys.clear()
            rows.forEach { (id, r) -> decisionKeys[id] = r.keys }
            favs = loaded.favs
            moves.clear()
            moves.putAll(loaded.moves)
            loaded.albums?.split("\n")?.filter { it.isNotBlank() }?.let {
                if (it.isNotEmpty()) albums = (it + DEFAULT_ALBUMS).distinct()
            }
            clearedBytes = loaded.cleared
            freedBytes = loaded.freed
            lastBatch = Batch.decode(loaded.batch)
            analyzed = items.count { feats.containsKey(it.id) }
            keyCache.clear()
            loading = false
            rebuildLearner()
            refreshDerived()
            refreshStreak()
            startAnalysis()
            best.refresh()
        }
    }

    fun rescan() {
        load()
        toast = "Rescanning your gallery…"
    }

    // ------------------------------------------------------------------ learning

    private fun learnOf(s: Status?): Pair<Boolean, Float>? = when (s) {
        Status.KEEP -> false to 1f
        Status.BIN_PENDING, Status.BINNED, Status.PURGED -> true to 1f
        Status.MAYBE -> true to 0.5f
        else -> null
    }

    private fun keysOf(item: MediaItem): List<String> =
        keyCache.getOrPut(item.id) { learner.keys(item, feats[item.id], groupOf.containsKey(item.id), nowMs) }

    private fun rebuildLearner() {
        val l = Learner()
        l.blurT = blurT
        for ((id, keys) in decisionKeys) {
            if (keys.isEmpty()) continue // mass bins don't teach
            val st = status[id] ?: continue
            val lw = learnOf(st) ?: continue
            l.add(keys, feats[id]?.emb, id, lw.first, lw.second)
        }
        learner = l
    }

    fun insights(): List<Insight> = learner.stats().mapNotNull { s ->
        val total = s.bin + s.keep
        val label = Learner.labelFor(s.key)
        if (label == null || total < 5f) null
        else Insight(label, s.bin / total, total.toInt(), s.bin.toInt())
    }.sortedByDescending { it.binRate }.take(10)

    fun sourceRows(): List<SourceRow> = Source.entries.map { src ->
        val list = items.filter { it.source == src && status[it.id] == null }
        SourceRow(src, list.size, list.sumOf { it.size })
    }.filter { it.count > 0 }

    // ------------------------------------------------------------------ background image analysis

    private var analysisJob: Job? = null

    private fun startAnalysis() {
        if (analysisJob?.isActive == true) return
        val todo = items.filter { !feats.containsKey(it.id) }
            .sortedWith(compareBy<MediaItem> { if (status[it.id] == null) 0 else 1 }.thenByDescending { it.date })
        if (todo.isEmpty()) {
            startMatching()
            return
        }
        val cr = ctx.contentResolver
        analysisJob = viewModelScope.launch {
            analyzing = true
            var sinceRefresh = 0
            for (chunk in todo.chunked(24)) {
                val results = withContext(thumbIo) {
                    chunk.map { item -> async { item.id to Analyzer.analyze(cr, item) } }.awaitAll()
                }
                val ok = results.mapNotNull { (id, f) -> f?.let { id to it } }
                ok.forEach { (id, f) ->
                    feats[id] = f
                    keyCache.remove(id)
                }
                withContext(dbIo) { db.saveFeatures(ok) }
                analyzed += chunk.size
                sinceRefresh += chunk.size
                if (sinceRefresh >= 600) {
                    sinceRefresh = 0
                    refreshDerived()
                }
            }
            analyzing = false
            refreshDerived()
            startMatching()
        }
    }

    // ------------------------------------------------------------------ pull the rest

    private val vecs = ConcurrentHashMap<Long, Vec>()
    private var vecsLoaded = false
    private val modelIo = Dispatchers.Default.limitedParallelism(1)
    private var embedder: Embedder? = null
    private var modelBroken = false
    private var matchJob: Job? = null

    /** Photos whose contents Sweep knows, out of [matchTotal]. */
    var matched by mutableIntStateOf(0)
        private set
    var matchTotal by mutableIntStateOf(0)
        private set
    var matching by mutableStateOf(false)
        private set

    var pull by mutableStateOf<PullResult?>(null)
        private set
    private var pullJob: Job? = null

    var lastBatch by mutableStateOf<Batch?>(null)
        private set
    /** Shows the "Undo" bar for a few seconds after a mass bin. */
    var undoOffer by mutableStateOf<Batch?>(null)

    private suspend fun ensureVecs() {
        if (vecsLoaded) return
        val saved = withContext(dbIo) { db.loadVecs() }
        saved.forEach { (id, v) -> vecs.putIfAbsent(id, v) }
        vecsLoaded = true
    }

    /** Runs on [modelIo] only. */
    private fun embed(item: MediaItem): Vec? {
        if (modelBroken) return null
        val e = embedder ?: try {
            Embedder(ctx).also { embedder = it }
        } catch (t: Throwable) {
            modelBroken = true
            return null
        }
        return e.embed(ctx.contentResolver, item)
    }

    /** One pass over the gallery, newest first. Picks up where it stopped if the app is closed. */
    private fun startMatching() {
        if (matchJob?.isActive == true) return
        matchJob = viewModelScope.launch {
            ensureVecs()
            val todo = items.filter { !vecs.containsKey(it.id) }
            matchTotal = items.size
            matched = items.size - todo.size
            if (todo.isEmpty()) return@launch
            matching = true
            for (chunk in todo.chunked(40)) {
                val ok = withContext(modelIo) { chunk.mapNotNull { m -> embed(m)?.let { m.id to it } } }
                if (modelBroken) {
                    toast = "Photo matching couldn't start on this phone. Same-event pulls still work."
                    break
                }
                ok.forEach { (id, v) -> vecs[id] = v }
                withContext(dbIo) { db.saveVecs(ok) }
                matched += chunk.size
            }
            matching = false
            (screen as? Screen.Pull)?.let { runPull(it.anchor) }
        }
    }

    /** Hold a photo: gather everything that belongs with it. */
    fun openPull(id: Long) {
        if (!byId.containsKey(id)) return
        pull = null
        go(Screen.Pull(id))
        runPull(id)
    }

    private fun runPull(id: Long) {
        val anchor = byId[id] ?: return
        pullJob?.cancel()
        pullJob = viewModelScope.launch {
            ensureVecs()
            if (!vecs.containsKey(id)) withContext(modelIo) { embed(anchor) }?.let { vecs[id] = it }
            val pool = items.filter { status[it.id] != Status.BIN_PENDING || it.id == id }
            val r = withContext(Dispatchers.Default) { Puller.pull(anchor, pool, vecs, feats) }
            if ((screen as? Screen.Pull)?.anchor == id) pull = r
        }
    }

    // ------------------------------------------------------------------ best of me

    val best = BestOfMe(
        app, viewModelScope, db, dbIo, { toast = it },
        { items.filter { m -> BestOfMe.worth(m, feats[m.id]?.texty) && status[m.id].let { it != Status.BIN_PENDING && it != Status.BINNED } } },
        { a, b ->
            val x = feats[a]; val y = feats[b]
            x != null && y != null && Analyzer.hamming(x.dhash, y.dhash) <= 6 || (vecs[a]?.let { v -> vecs[b]?.sim(v) } ?: 0f) > 0.93f
        },
    )

    fun openBest() {
        go(Screen.Best)
        viewModelScope.launch { ensureVecs(); best.open() }
    }

    /** A heart here also makes it a favourite, so Sweep never suggests binning it. */
    fun loveBest(id: Long) {
        val on = id !in best.liked
        best.like(id, on)
        if (on && id !in favs) {
            favs = favs + id
            viewModelScope.launch(dbIo) { db.setFav(id, true) }
            refreshTotals()
        }
    }

    /** Favourites and photos you already chose to keep are shown but never ticked for you. */
    fun preTick(id: Long): Boolean = id !in favs && status[id] != Status.KEEP

    fun keptBefore(id: Long): Boolean = status[id] == Status.KEEP

    fun faces(id: Long): Boolean = (feats[id]?.faces ?: 0) > 0

    /** Bins exactly these, nothing else that may be waiting. Nothing is recorded if you cancel. */
    fun binBatch(ids: List<Long>, then: () -> Unit) {
        val live = ids.filter { byId.containsKey(it) }
        if (live.isEmpty()) return
        binChunk(live.chunked(400), 0, LinkedHashMap(), HashSet(), 0L, then)
    }

    private fun binChunk(
        chunks: List<List<Long>>,
        i: Int,
        prev: LinkedHashMap<Long, Status?>,
        fv: HashSet<Long>,
        bytes: Long,
        then: () -> Unit,
    ) {
        if (i >= chunks.size) {
            finishBatch(prev, fv, bytes, then)
            return
        }
        val its = chunks[i].mapNotNull { byId[it] }
        request({ repo.trashRequest(its.map { it.uri }, true) }) { ok ->
            if (ok) {
                its.forEach {
                    prev[it.id] = status[it.id]
                    if (it.id in favs) fv += it.id
                }
                binChunk(chunks, i + 1, prev, fv, bytes + its.sumOf { it.size }, then)
            } else if (prev.isEmpty()) {
                if (toast == null) toast = "Nothing was binned."
            } else {
                finishBatch(prev, fv, bytes, then) // some went before you stopped; keep those undoable
            }
        }
    }

    private fun finishBatch(prev: Map<Long, Status?>, fv: Set<Long>, bytes: Long, then: () -> Unit) {
        val sizes = prev.keys.associateWith { byId[it]?.size ?: 0L }
        prev.keys.forEach {
            status[it] = Status.BINNED
            decisionKeys.remove(it)
            moves.remove(it)
        }
        favs = favs - fv
        items = items.filter { it.id !in prev }
        byId = byId - prev.keys
        queue.removeAll { it in prev }
        undo.removeAll { it.id in prev }
        undoCount = undo.size
        clearedBytes += bytes
        val b = Batch(prev, fv, bytes, System.currentTimeMillis())
        lastBatch = b
        undoOffer = b
        viewModelScope.launch(dbIo) {
            db.setMany(sizes.map { (id, size) -> Triple(id, Status.BINNED, size) })
            fv.forEach { db.setFav(it, false) }
            prev.keys.forEach { db.setMove(it, null) }
            db.log(Action.BIN.ordinal, bytes)
            db.addLong("binned_bytes", bytes)
            db.putString("last_batch", b.encode())
        }
        refreshDerived()
        then()
    }

    /** Brings the whole last batch back and restores what you'd decided about each photo before. */
    fun undoBatch() {
        val b = lastBatch ?: return
        undoOffer = null
        viewModelScope.launch {
            val back = withContext(Dispatchers.IO) { repo.loadTrashed() }.filter { b.prev.containsKey(it.id) }
            if (back.isEmpty()) {
                forgetBatch()
                toast = "Those are no longer in the recycle bin."
                return@launch
            }
            restoreChunk(back.chunked(400), 0, ArrayList(), b)
        }
    }

    private fun restoreChunk(chunks: List<List<MediaItem>>, i: Int, done: ArrayList<MediaItem>, b: Batch) {
        if (i < chunks.size) {
            request({ repo.trashRequest(chunks[i].map { it.uri }, false) }) { ok ->
                if (ok) {
                    done += chunks[i]
                    restoreChunk(chunks, i + 1, done, b)
                } else if (done.isNotEmpty()) {
                    finishRestore(done, b, all = false)
                }
            }
            return
        }
        finishRestore(done, b, all = true)
    }

    private fun finishRestore(done: List<MediaItem>, b: Batch, all: Boolean) {
        val bytes = done.sumOf { it.size }
        viewModelScope.launch {
            withContext(dbIo) {
                db.setMany(done.map { Triple(it.id, b.prev[it.id], it.size) })
                done.forEach { if (it.id in b.favs) db.setFav(it.id, true) }
                db.addLong("binned_bytes", -bytes)
            }
            if (all) forgetBatch()
            toast = "♻️ ${done.size} back in your gallery"
            load()
        }
    }

    private suspend fun forgetBatch() {
        lastBatch = null
        undoOffer = null
        withContext(dbIo) { db.putString("last_batch", "") }
    }

    override fun onCleared() {
        // Queued behind any picture still being read, so the model is never closed mid-run.
        CoroutineScope(modelIo).launch {
            embedder?.close()
            embedder = null
        }
    }

    // ------------------------------------------------------------------ derived data (tiles, groups, months)

    private class Derived(
        val groups: List<Group>,
        val groupOf: Map<Long, Int>,
        val tiles: Map<DeckType, Tile>,
        val months: List<MonthRow>,
        val blurT: Float,
    )

    private var derivedJob: Job? = null

    fun refreshDerived() {
        derivedJob?.cancel()
        val its = items
        val st = status.toMap()
        val fv = favs
        derivedJob = viewModelScope.launch {
            val d = withContext(Dispatchers.Default) { computeDerived(its, st, fv) }
            groups = d.groups
            groupOf = d.groupOf
            if (d.blurT != blurT) {
                blurT = d.blurT
                learner.blurT = d.blurT
            }
            keyCache.clear()
            tiles = d.tiles
            months = d.months
            refreshTotals()
        }
    }

    private class Acc {
        var count = 0
        var bytes = 0L
        var reviewed = 0
    }

    private fun computeDerived(its: List<MediaItem>, st: Map<Long, Status>, fv: Set<Long>): Derived {
        // Look-alike sets among everything still in the gallery
        val live = its.filter {
            val s = st[it.id]
            s == null || s == Status.KEEP || s == Status.LATER || s == Status.MAYBE
        }
        val grp = Lookalikes.build(live, feats).filter { g ->
            g.ids.any { st[it] != Status.KEEP && it !in fv }
        }
        val gOf = HashMap<Long, Int>()
        grp.forEach { g -> g.ids.forEach { gOf[it] = g.id } }

        // "Blurry" = least-sharp 7% of your own photos
        val sharps = its.mapNotNull { m ->
            if (m.isVideo) null
            else feats[m.id]?.takeIf { it.texty < Learner.TEXTY && it.bright >= Learner.DARK }?.sharp
        }.sorted()
        val blur = if (sharps.size >= 30) sharps[sharps.size * 7 / 100].coerceIn(5f, 400f) else 40f

        val tiles = HashMap<DeckType, Tile>()
        for (t in DeckType.entries) {
            when (t) {
                DeckType.MONTH, DeckType.SMART -> {}
                DeckType.LOOKALIKES -> tiles[t] = Tile(grp.size, grp.sumOf { it.reclaim })
                else -> {
                    val list = deckItems(Deck(t), its, st, fv, blur)
                    tiles[t] = Tile(list.size, list.sumOf { it.size })
                }
            }
        }
        val fresh = its.filter { st[it.id] == null }
        tiles[DeckType.SMART] = Tile(fresh.size, fresh.sumOf { it.size })

        val cal = Calendar.getInstance()
        val acc = HashMap<Int, Acc>()
        for (m in its) {
            cal.timeInMillis = m.date
            val key = cal.get(Calendar.YEAR) * 100 + cal.get(Calendar.MONTH) + 1
            val a = acc.getOrPut(key) { Acc() }
            a.count++
            a.bytes += m.size
            if (st[m.id] != null) a.reviewed++
        }
        val months = acc.entries
            .sortedByDescending { it.key }
            .map { (k, a) -> MonthRow(k / 100, k % 100, a.count, a.bytes, a.reviewed) }

        return Derived(grp, gOf, tiles, months, blur)
    }

    private fun deckItems(
        d: Deck,
        its: List<MediaItem>,
        st: Map<Long, Status>,
        fv: Set<Long>,
        blur: Float,
    ): List<MediaItem> {
        val fresh = its.filter { st[it.id] == null }
        return when (d.type) {
            DeckType.SMART -> fresh
            DeckType.LOOKALIKES -> emptyList()
            DeckType.SCREENSHOTS -> fresh.filter { it.source == Source.SCREENSHOT }
            DeckType.WHATSAPP -> fresh.filter { it.source == Source.WHATSAPP }
            DeckType.VIDEOS -> fresh.filter { it.isVideo }.sortedByDescending { it.size }
            DeckType.LARGE -> fresh.filter { it.size >= 10L * 1024 * 1024 }.sortedByDescending { it.size }
            DeckType.BLURRY -> fresh.filter { m ->
                val f = feats[m.id]
                !m.isVideo && f != null && f.sharp < blur && f.texty < Learner.TEXTY && f.bright >= Learner.DARK
            }.sortedBy { feats[it.id]?.sharp ?: 0f }
            DeckType.DARK -> fresh.filter { m ->
                val f = feats[m.id]
                f != null && f.bright < Learner.DARK
            }.sortedBy { feats[it.id]?.bright ?: 0f }
            DeckType.TEXT -> fresh.filter { (feats[it.id]?.texty ?: 0f) >= Learner.TEXTY }
                .sortedByDescending { feats[it.id]?.texty ?: 0f }
            DeckType.PEOPLE -> fresh.filter { (feats[it.id]?.faces ?: 0) > 0 }
            DeckType.CAMERA -> fresh.filter { it.source == Source.CAMERA }
            DeckType.DOWNLOADS -> fresh.filter { it.source == Source.DOWNLOAD }
            DeckType.SOCIAL -> fresh.filter { it.source == Source.SOCIAL }
            DeckType.OTHER -> fresh.filter { it.source == Source.OTHER }
            DeckType.ON_THIS_DAY -> {
                val today = Calendar.getInstance()
                val tYear = today.get(Calendar.YEAR)
                val tDoy = today.get(Calendar.DAY_OF_YEAR)
                val c = Calendar.getInstance()
                fresh.filter { m ->
                    c.timeInMillis = m.date
                    c.get(Calendar.YEAR) < tYear && abs(c.get(Calendar.DAY_OF_YEAR) - tDoy) <= 1
                }
            }
            DeckType.RANDOM -> fresh.shuffled().take(100)
            DeckType.OLDEST -> fresh.sortedBy { it.date }
            DeckType.MONTH -> {
                val c = Calendar.getInstance()
                fresh.filter { m ->
                    c.timeInMillis = m.date
                    c.get(Calendar.YEAR) == d.year && c.get(Calendar.MONTH) + 1 == d.month
                }.sortedBy { it.date }
            }
            DeckType.LATER -> its.filter { st[it.id] == Status.LATER }
            DeckType.MAYBE -> its.filter { st[it.id] == Status.MAYBE }
            DeckType.FAVS -> its.filter { it.id in fv }
        }
    }

    fun refreshTotals() {
        var kept = 0
        var binned = 0
        var pend = 0
        var pendB = 0L
        var later = 0
        var maybe = 0
        for ((id, s) in status) {
            when (s) {
                Status.KEEP -> kept++
                Status.BINNED, Status.PURGED -> binned++
                Status.BIN_PENDING -> {
                    pend++
                    pendB += byId[id]?.size ?: 0L
                }
                Status.LATER -> later++
                Status.MAYBE -> maybe++
            }
        }
        val undecided = items.count { !status.containsKey(it.id) }
        totals = Totals(kept, binned, pend, pendB, undecided, later, maybe, favs.size, items.size)
    }

    private fun refreshStreak() {
        viewModelScope.launch {
            val days = withContext(Dispatchers.IO) { db.activeDays() }.toHashSet()
            var d = LocalDate.now()
            if (d.toString() !in days) d = d.minusDays(1)
            var n = 0
            while (d.toString() in days) {
                n++
                d = d.minusDays(1)
            }
            streak = n
        }
    }

    // ------------------------------------------------------------------ sessions

    fun startSession(d: Deck) {
        deck = d
        session = SessionStats()
        undo.clear()
        undoCount = 0
        queue.clear()
        queueLoading = true
        go(Screen.Swipe(d))
        val its = items
        val st = status.toMap()
        val fv = favs
        val blur = blurT
        val l = learner.copy()
        val gOf = groupOf
        val seed = ++seedCounter
        viewModelScope.launch {
            val ids = withContext(Dispatchers.Default) {
                val list = deckItems(d, its, st, fv, blur)
                if (d.type == DeckType.SMART) rankSmart(list, l, gOf, seed) else list.map { it.id }
            }
            if (deck != d) return@launch
            queue.clear()
            queue.addAll(ids)
            queueLoading = false
        }
    }

    fun endSession() {
        if (screen is Screen.Swipe) back() else endSessionInternal()
    }

    private fun endSessionInternal() {
        rerankJob?.cancel()
        deck = null
        queue.clear()
        undo.clear()
        undoCount = 0
        refreshDerived()
        refreshStreak()
    }

    /**
     * Smart ordering: score everything with the trait model, re-score the top 160 with the
     * "looks like" model too, and slip in a wildcard every 6th card so it keeps learning.
     */
    private fun rankSmart(pool: List<MediaItem>, l: Learner, gOf: Map<Long, Int>, seed: Int): List<Long> {
        if (pool.isEmpty()) return emptyList()
        val pre = pool.map { m ->
            m to l.score(l.keys(m, feats[m.id], gOf.containsKey(m.id), nowMs), null, false).prob
        }.sortedByDescending { it.second }
        val headN = minOf(160, pre.size)
        val head = pre.subList(0, headN).map { (m, _) ->
            val f = feats[m.id]
            m.id to l.score(l.keys(m, f, gOf.containsKey(m.id), nowMs), f?.emb, true).prob
        }.sortedByDescending { it.second }.map { it.first }
        val tail = pre.subList(headN, pre.size).map { it.first.id }.toMutableList()
        val rnd = Random(seed)
        val out = ArrayList<Long>(pool.size)
        for ((i, id) in head.withIndex()) {
            out += id
            if (i % 5 == 4 && tail.isNotEmpty()) out += tail.removeAt(rnd.nextInt(tail.size))
        }
        out += tail
        return out
    }

    private var rerankJob: Job? = null

    private fun rerank() {
        if (queue.size <= 3) return
        rerankJob?.cancel()
        val pool = queue.drop(2).mapNotNull { byId[it] }
        val l = learner.copy()
        val gOf = groupOf
        val seed = ++seedCounter
        rerankJob = viewModelScope.launch {
            val ranked = withContext(Dispatchers.Default) { rankSmart(pool, l, gOf, seed) }
            val current = queue.toList()
            val head = current.take(2)
            val currentSet = current.toHashSet()
            val rankedSet = ranked.toHashSet()
            val next = ArrayList<Long>(current.size)
            next += head
            for (id in ranked) if (id in currentSet && id !in head) next += id
            for (id in current) if (id !in rankedSet && id !in head) next += id
            queue.clear()
            queue.addAll(next)
        }
    }

    // ------------------------------------------------------------------ decisions

    /** Called when the top card is swiped or a button is tapped. */
    fun decide(id: Long, action: Action, album: String? = null) {
        if (queue.firstOrNull() != id) return
        val item = byId[id]
        if (item == null) {
            queue.removeAt(0)
            return
        }
        if (album != null) addAlbum(album)
        val entry = record(item, action, album)
        undo += entry
        undoCount = undo.size
        bumpSession(action, item.size, +1)
        queue.removeAt(0)
        if (deck?.type == DeckType.SMART) rerank()
    }

    fun rewind() {
        val e = undo.removeLastOrNull() ?: return
        undoCount = undo.size
        val cur = status[e.id]
        learnOf(cur)?.let { (b, w) -> learner.add(e.keys, feats[e.id]?.emb, e.id, b, -w) }
        learnOf(e.prevStatus)?.let { (b, w) -> learner.add(e.keys, feats[e.id]?.emb, e.id, b, w) }
        val prev = e.prevStatus
        if (prev == null) {
            status.remove(e.id)
            decisionKeys.remove(e.id)
        } else {
            status[e.id] = prev
        }
        favs = if (e.prevFav) favs + e.id else favs - e.id
        val pm = e.prevMove
        if (pm == null) moves.remove(e.id) else moves[e.id] = pm
        bumpSession(e.action, e.size, -1)
        queue.remove(e.id)
        queue.add(0, e.id)
        viewModelScope.launch(dbIo) {
            db.setStatus(e.id, e.prevStatus, e.size, e.keys)
            db.setFav(e.id, e.prevFav)
            db.setMove(e.id, e.prevMove)
        }
    }

    private fun record(item: MediaItem, action: Action, album: String?): UndoEntry {
        val id = item.id
        val prevStatus = status[id]
        val prevFav = id in favs
        val prevMove = moves[id]
        val keys = keysOf(item)
        val newStatus = when (action) {
            Action.BIN -> Status.BIN_PENDING
            Action.LATER -> Status.LATER
            Action.MAYBE -> Status.MAYBE
            else -> Status.KEEP
        }
        learnOf(prevStatus)?.let { (b, w) -> learner.add(keys, feats[id]?.emb, id, b, -w) }
        learnOf(newStatus)?.let { (b, w) -> learner.add(keys, feats[id]?.emb, id, b, w) }
        status[id] = newStatus
        decisionKeys[id] = keys

        val newFav = when (action) {
            Action.FAV -> true
            Action.BIN, Action.MAYBE -> false
            else -> prevFav
        }
        if (newFav != prevFav) favs = if (newFav) favs + id else favs - id

        val newMove = when (action) {
            Action.ALBUM -> album?.let { MediaRepository.cleanAlbum(it) }
            Action.BIN, Action.MAYBE -> null
            else -> prevMove
        }
        if (newMove == null) moves.remove(id) else moves[id] = newMove

        viewModelScope.launch(dbIo) {
            db.setStatus(id, newStatus, item.size, keys)
            if (newFav != prevFav) db.setFav(id, newFav)
            if (newMove != prevMove) db.setMove(id, newMove)
            db.log(action.ordinal, if (action == Action.BIN) item.size else 0L)
        }
        return UndoEntry(id, prevStatus, prevFav, prevMove, action, keys, item.size)
    }

    private fun bumpSession(a: Action, size: Long, sign: Int) {
        val s = session
        val before = s.binBytes / MILESTONE
        val isKeep = a == Action.KEEP || a == Action.FAV || a == Action.ALBUM
        session = s.copy(
            swiped = s.swiped + sign,
            kept = s.kept + if (isKeep) sign else 0,
            binned = s.binned + if (a == Action.BIN) sign else 0,
            binBytes = s.binBytes + if (a == Action.BIN) sign * size else 0L,
            later = s.later + if (a == Action.LATER) sign else 0,
            maybe = s.maybe + if (a == Action.MAYBE) sign else 0,
            favs = s.favs + if (a == Action.FAV) sign else 0,
        )
        val after = session.binBytes / MILESTONE
        if (sign > 0 && after > before) milestone = "💥 ${fmtBytes(after * MILESTONE)} cleared!"
    }

    /** Apply one action to many items (piles, look-alikes). Not undoable; Android's bin still is. */
    fun bulk(ids: Collection<Long>, action: Action, album: String? = null, thenApply: Boolean = false) {
        if (album != null) addAlbum(album)
        ids.forEach { id -> byId[id]?.let { record(it, action, album) } }
        undo.clear()
        undoCount = 0
        if (thenApply) applyPending() else {
            refreshDerived()
        }
    }

    fun unfavourite(ids: Collection<Long>) {
        val set = ids.toHashSet()
        favs = favs - set
        viewModelScope.launch(dbIo) { set.forEach { db.setFav(it, false) } }
        refreshTotals()
    }

    fun applyGroup(keep: Collection<Long>, bin: Collection<Long>) {
        val k = keep.filter { status[it] != Status.KEEP }
        if (k.isNotEmpty()) bulk(k, Action.KEEP)
        if (bin.isNotEmpty()) bulk(bin, Action.BIN, thenApply = true) else refreshDerived()
    }

    fun addAlbum(name: String) {
        val clean = MediaRepository.cleanAlbum(name)
        if (albums.firstOrNull() == clean) return
        albums = (listOf(clean) + albums).distinct()
        val joined = albums.joinToString("\n")
        viewModelScope.launch(dbIo) { db.putString("albums", joined) }
    }

    fun pileItems(type: DeckType): List<MediaItem> = when (type) {
        DeckType.FAVS -> favs.mapNotNull { byId[it] }
        DeckType.LATER -> status.filter { it.value == Status.LATER }.keys.mapNotNull { byId[it] }
        DeckType.MAYBE -> status.filter { it.value == Status.MAYBE }.keys.mapNotNull { byId[it] }
        else -> emptyList()
    }.sortedByDescending { it.date }

    fun pendingInfo(): Pair<Int, Long> {
        var n = 0
        var b = 0L
        for ((id, s) in status) if (s == Status.BIN_PENDING) {
            n++
            b += byId[id]?.size ?: 0L
        }
        return n to b
    }

    // ------------------------------------------------------------------ talking to Android

    fun onSysResult(ok: Boolean) {
        val r = sysReq
        sysReq = null
        r?.onResult?.invoke(ok)
    }

    private fun request(build: () -> IntentSender, onResult: (Boolean) -> Unit) {
        try {
            sysReq = SysReq(build(), onResult)
        } catch (e: Exception) {
            toast = "Android said no: ${e.message ?: "unknown error"}"
            onResult(false)
        }
    }

    /** Sends everything queued for the bin to Android's recycle bin, then files album moves. */
    fun applyPending(then: () -> Unit = {}) {
        val ids = status.filter { it.value == Status.BIN_PENDING }.keys.filter { byId.containsKey(it) }
        if (ids.isEmpty()) {
            applyMoves(then)
            return
        }
        trashChunk(ids.chunked(400), 0, then)
    }

    private fun trashChunk(chunks: List<List<Long>>, i: Int, then: () -> Unit) {
        if (i >= chunks.size) {
            applyMoves(then)
            return
        }
        val ids = chunks[i]
        val uris = ids.mapNotNull { byId[it]?.uri }
        request({ repo.trashRequest(uris, true) }) { ok ->
            if (ok) {
                markBinned(ids)
                trashChunk(chunks, i + 1, then)
            } else {
                toast = "Not moved. They're still waiting in your bin queue."
                refreshTotals()
                then()
            }
        }
    }

    private fun markBinned(ids: List<Long>) {
        var bytes = 0L
        ids.forEach {
            status[it] = Status.BINNED
            bytes += byId[it]?.size ?: 0L
        }
        val gone = ids.toHashSet()
        items = items.filter { it.id !in gone }
        byId = byId - gone
        undo.clear()
        undoCount = 0
        clearedBytes += bytes
        toast = "🗑️ ${ids.size} moved to the bin · ${fmtBytes(bytes)}"
        viewModelScope.launch(dbIo) {
            db.updateStatus(ids, Status.BINNED)
            db.addLong("binned_bytes", bytes)
        }
        refreshDerived()
    }

    private fun applyMoves(then: () -> Unit) {
        val entries = moves.toMap().filterKeys { byId.containsKey(it) }
        if (entries.isEmpty()) {
            refreshTotals()
            then()
            return
        }
        val uris = entries.keys.mapNotNull { byId[it]?.uri }
        request({ repo.writeRequest(uris) }) { ok ->
            if (!ok) {
                toast = "Album moves skipped. They're still queued."
                refreshTotals()
                then()
            } else {
                viewModelScope.launch {
                    val done = withContext(Dispatchers.IO) {
                        entries.filter { (id, album) ->
                            val uri = byId[id]?.uri
                            uri != null && repo.moveToAlbum(uri, album)
                        }.keys
                    }
                    done.forEach { moves.remove(it) }
                    withContext(dbIo) { done.forEach { db.setMove(it, null) } }
                    if (done.isNotEmpty()) toast = "📁 Filed ${done.size} into albums"
                    then()
                    load()
                }
            }
        }
    }

    // ------------------------------------------------------------------ Android's recycle bin

    fun loadTrash() {
        viewModelScope.launch {
            trashLoading = true
            trashed = withContext(Dispatchers.IO) { repo.loadTrashed() }
            trashLoading = false
        }
    }

    fun restore(ids: Collection<Long>) {
        val its = trashed.filter { it.id in ids }
        if (its.isEmpty()) return
        request({ repo.trashRequest(its.map { it.uri }, false) }) { ok ->
            if (ok) {
                its.forEach { if (status.containsKey(it.id)) status[it.id] = Status.KEEP }
                val restoredIds = its.map { it.id }
                viewModelScope.launch(dbIo) { db.updateStatus(restoredIds, Status.KEEP) }
                rebuildLearner()
                toast = "♻️ Restored ${its.size}"
                loadTrash()
                load()
            }
        }
    }

    fun deleteForever(ids: Collection<Long>) {
        val its = trashed.filter { it.id in ids }
        if (its.isEmpty()) return
        request({ repo.deleteRequest(its.map { it.uri }) }) { ok ->
            if (ok) {
                val bytes = its.sumOf { it.size }
                its.forEach { if (status.containsKey(it.id)) status[it.id] = Status.PURGED }
                val purgedIds = its.map { it.id }
                freedBytes += bytes
                viewModelScope.launch(dbIo) {
                    db.updateStatus(purgedIds, Status.PURGED)
                    db.addLong("freed_bytes", bytes)
                }
                toast = "✨ Freed ${fmtBytes(bytes)} for good"
                loadTrash()
            }
        }
    }

    fun refreshManageMedia() {
        canManageMedia = repo.canManageMedia()
    }

    companion object {
        const val MILESTONE = 100L * 1024 * 1024

        val DEFAULT_ALBUMS = listOf("Family", "Friends", "Trips", "Food", "Docs & IDs", "Memes", "Work", "Wallpapers")

        fun mediaPermissions(): Array<String> = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
}
