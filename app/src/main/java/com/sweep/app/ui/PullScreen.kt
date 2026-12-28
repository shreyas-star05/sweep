package com.sweep.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.sweep.app.MainViewModel
import com.sweep.app.analysis.PullResult
import com.sweep.app.analysis.Pulled
import com.sweep.app.data.MediaItem
import com.sweep.app.data.Source
import kotlinx.coroutines.delay

// ====================================================================== choose the photo to start from

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PickScreen(vm: MainViewModel) {
    var source by rememberSaveable { mutableStateOf<Source?>(null) }
    val list = remember(vm.items, source) {
        (if (source == null) vm.items else vm.items.filter { it.source == source }).sortedByDescending { it.date }
    }
    val present = remember(vm.items) { Source.entries.filter { s -> vm.items.any { it.source == s } } }

    Column(Modifier.fillMaxSize()) {
        TopBar("🧲 Pull the rest", "Tap a photo and Sweep gathers what belongs with it", onBack = { vm.back() })
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Pill("All", if (source == null) Accent2 else TextLo) { source = null }
            present.forEach { s ->
                Pill("${s.emoji} ${s.label}", if (source == s) Accent2 else TextLo) { source = s }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(list, key = { it.id }) { m ->
                ThumbCell(
                    m,
                    Modifier
                        .aspectRatio(1f)
                        .combinedClickable(onClick = { vm.openPull(m.id) }, onLongClick = { vm.openPull(m.id) }),
                )
            }
        }
    }
}

// ====================================================================== everything that belongs with it

@Composable
fun PullScreen(vm: MainViewModel, anchorId: Long) {
    val r = vm.pull?.takeIf { it.anchor == anchorId }
    if (r == null) {
        Column(Modifier.fillMaxSize()) {
            TopBar("🧲 Pulling the rest…", onBack = { vm.back() })
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
        }
        return
    }

    val hasEvent = (r.event?.size ?: 0) > 1
    // Your own ticks survive the list refreshing when the gallery scan finishes.
    val flips = remember(anchorId) { mutableStateMapOf<Long, Boolean>() }
    var showEvent by remember(anchorId, hasEvent) { mutableStateOf((r.event?.sure?.size ?: 0) > 1) }
    var big by remember { mutableStateOf<MediaItem?>(null) }

    val p: Pulled = if (showEvent) r.event ?: r.looks else r.looks
    val sure = remember(p, vm.items) { p.sure.mapNotNull { vm.item(it) } }
    val maybe = remember(p, vm.items) { p.maybe.mapNotNull { vm.item(it) } }
    val sureIds = remember(sure) { sure.mapTo(HashSet()) { it.id } }
    fun ticked(id: Long) = flips[id] ?: (id in sureIds && vm.preTick(id))

    val chosen = (sure + maybe).filter { ticked(it.id) }
    val canTick = sure.filter { it.id !in vm.favs }
    val allOn = canTick.isNotEmpty() && canTick.all { ticked(it.id) }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            "🧲 ${fmtInt(sure.size)} pulled",
            if (showEvent) eventLabel(r) else "Any date · closest match first",
            onBack = { vm.back() },
        ) {
            Pill(if (allOn) "Untick all" else "Tick all", Accent2) {
                if (allOn) (sure + maybe).forEach { flips[it.id] = false }
                else canTick.forEach { flips[it.id] = true }
            }
        }
        if (hasEvent) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tab("${if (r.sent) "Came together" else "Same event"} · ${r.event?.sure?.size ?: 0}", showEvent, Modifier.weight(1f)) {
                    showEvent = true
                    flips.clear()
                }
                Tab("Looks the same · ${r.looks.sure.size}", !showEvent, Modifier.weight(1f)) {
                    showEvent = false
                    flips.clear()
                }
            }
        }
        Text(
            if (vm.matching) "Still scanning: ${fmtInt(vm.matched)} of ${fmtInt(vm.matchTotal)} photos. More may appear when it's done."
            else if (sure.size <= 1 && maybe.isEmpty()) "Nothing else in your gallery matches this one."
            else "Tap to untick what you want to keep. Hold to see it bigger.",
            color = if (vm.matching) Amber else TextLo,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(sure, key = { it.id }) { m ->
                PullCell(vm, m, ticked(m.id), m.id == anchorId, { flips[m.id] = !ticked(m.id) }, { big = m })
            }
            if (maybe.isNotEmpty()) {
                item(key = "maybe", span = { GridItemSpan(maxLineSpan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Maybe related · ${fmtInt(maybe.size)}", color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("Not ticked. Sweep isn't sure about these.", color = TextLo, fontSize = 12.sp)
                        }
                        val on = maybe.all { ticked(it.id) || it.id in vm.favs }
                        Pill(if (on) "Untick" else "Tick these", Amber) {
                            maybe.forEach { if (it.id !in vm.favs) flips[it.id] = !on }
                        }
                    }
                }
                items(maybe, key = { it.id }) { m ->
                    PullCell(vm, m, ticked(m.id), m.id == anchorId, { flips[m.id] = !ticked(m.id) }, { big = m })
                }
            }
        }
        BigButton(
            if (chosen.isEmpty()) "Nothing ticked" else "Bin ${fmtInt(chosen.size)} · ${fmtBytes(chosen.sumOf { it.size })}",
            BinRed,
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            enabled = chosen.isNotEmpty(),
        ) { vm.binBatch(chosen.map { it.id }) { vm.back() } }
    }

    val m = big
    if (m != null) {
        Dialog(onDismissRequest = { big = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.9f))
                    .clickable { big = null },
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = Thumb(m.uri, 1280),
                    contentDescription = m.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                PhotoChip("${fmtDate(m.date)} · ${fmtBytes(m.size)}", Modifier.align(Alignment.BottomCenter).padding(28.dp))
            }
        }
    }
}

private fun eventLabel(r: PullResult): String {
    val a = fmtDate(r.from)
    val b = fmtDate(r.to)
    val head = if (r.sent) "Arrived " else ""
    return when {
        a == b -> head + a
        fmtDay(r.from) == fmtDay(r.to) -> "$head$a – ${b.substringAfter("· ")}"
        else -> "$head${fmtDay(r.from)} – ${fmtDay(r.to)}"
    }
}

@Composable
private fun Tab(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (on) AccentDeep else Surface1)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (on) Color.White else TextLo, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PullCell(vm: MainViewModel, m: MediaItem, on: Boolean, anchor: Boolean, onTap: () -> Unit, onHold: () -> Unit) {
    ThumbCell(
        m,
        Modifier
            .aspectRatio(1f)
            .combinedClickable(onClick = onTap, onLongClick = onHold),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(if (on) BinRed.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.35f))
                .border(if (on || anchor) 3.dp else 0.dp, if (on) BinRed else if (anchor) Accent else Color.Transparent, RoundedCornerShape(12.dp)),
        )
        if (on) {
            Text(
                "✕",
                color = Color.White,
                fontWeight = FontWeight.Black,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(BinRed)
                    .padding(horizontal = 7.dp, vertical = 1.dp),
            )
        }
        val note = when {
            m.id in vm.favs -> "💖"
            vm.keptBefore(m.id) -> "✓ Kept"
            vm.faces(m.id) -> "🙂"
            else -> null
        }
        if (note != null) PhotoChip(note, Modifier.align(Alignment.TopStart).padding(4.dp))
        if (anchor) PhotoChip("This one", Modifier.align(Alignment.BottomEnd).padding(4.dp), color = Accent2)
    }
}

// ====================================================================== undo a mass bin

@Composable
fun UndoBar(vm: MainViewModel, modifier: Modifier = Modifier) {
    val b = vm.undoOffer
    LaunchedEffect(b) {
        if (b != null) {
            delay(10_000)
            if (vm.undoOffer === b) vm.undoOffer = null
        }
    }
    AnimatedVisibility(visible = b != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier.padding(start = 12.dp, end = 12.dp, top = 58.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF2A2D36))
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (b == null) "" else "🗑️ ${fmtInt(b.count)} binned · ${fmtBytes(b.bytes)}",
                color = TextHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.undoBatch() }) {
                Text("UNDO", color = Amber, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}
