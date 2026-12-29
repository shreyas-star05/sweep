package com.sweep.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.sweep.app.BestOfMe
import com.sweep.app.MainViewModel
import com.sweep.app.analysis.Best
import com.sweep.app.data.MediaItem
import kotlin.math.roundToInt

private const val SHOWN = 60

@Composable
fun BestScreen(vm: MainViewModel) {
    val b = vm.best
    if (!b.ready) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
        return
    }
    if (b.choosing) ChooseMe(vm) else Picks(vm)
}

// ====================================================================== "this is me"

@Composable
private fun ChooseMe(vm: MainViewModel) {
    val b = vm.best
    var all by rememberSaveable { mutableStateOf(false) }
    val list = remember(vm.items, all, vm.analyzed / 500) {
        val l = vm.items.filter { BestOfMe.worth(it, null) }.sortedByDescending { it.date }
        val people = if (all) emptyList() else l.filter { vm.faces(it.id) }
        if (people.size >= 8) people else l
    }
    if (b.me.size >= BestOfMe.LEAST) BackHandler { b.doneChoosing() }
    Column(Modifier.fillMaxSize()) {
        TopBar("🌟 Best of me", "First, show Sweep who you are", onBack = { if (b.me.size >= BestOfMe.LEAST) b.doneChoosing() else vm.back() }) {
            Pill(if (all) "All photos" else "With faces", Accent2) { all = !all }
        }
        Text(
            "Tap 4 or 5 clear photos of yourself, alone. Different days, with and without glasses or a beard, works best. Nothing leaves your phone.",
            color = TextLo, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(list, key = { it.id }) { m ->
                val on = b.me.any { it.id == m.id }
                ThumbCell(m, Modifier.aspectRatio(1f).clickable { b.toggleMe(m) }) {
                    if (on) {
                        Box(Modifier.fillMaxSize().background(KeepGreen.copy(alpha = 0.12f)).border(3.dp, KeepGreen, RoundedCornerShape(12.dp)))
                        PhotoChip("✓ Me", Modifier.align(Alignment.TopEnd).padding(4.dp), color = KeepGreen)
                    }
                    if (b.checking == m.id) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(26.dp))
                    }
                }
            }
        }
        val need = BestOfMe.LEAST - b.me.size
        BigButton(
            if (need > 0) "Pick $need more" else "Find my best · ${b.me.size} photos of me", AccentDeep,
            Modifier.fillMaxWidth().padding(12.dp), enabled = need <= 0,
        ) { b.doneChoosing() }
    }
}

// ====================================================================== the picks

@Composable
private fun Picks(vm: MainViewModel) {
    val b = vm.best
    val r = b.result
    var open by remember { mutableStateOf<Long?>(null) }
    val picks = r?.picks.orEmpty()
    val sub = when {
        r == null -> "Looking…"
        r.mine == 0 -> if (b.scanning) "Looking for you…" else "No photos of you found"
        else -> "${fmtInt(r.mine)} photos of you · ${fmtInt(r.moments)} moment${if (r.moments == 1) "" else "s"}"
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("🌟 Best of me", sub, onBack = { vm.back() }) { Pill("My photos", Accent2) { b.choosing = true } }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Side("Just me", b.solo, Modifier.weight(1f)) { b.switchSolo(true) }
            Side("Anyone with me", !b.solo, Modifier.weight(1f)) { b.switchSolo(false) }
        }
        if (b.scanning) Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            LinearProgressIndicator(progress = { if (b.total > 0) b.done.toFloat() / b.total else 0f }, modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = Surface2)
            Spacer(Modifier.height(4.dp))
            Text("Looking for you: ${fmtInt(b.done)} of ${fmtInt(b.total)} photos. One time only, and you can keep using Sweep.", color = Amber, fontSize = 12.sp)
        }
        if (picks.isEmpty()) {
            if (!b.scanning && r != null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState("🔍", if (r.mine == 0) "Didn't find you" else "Nothing good enough here", if (r.mine == 0) "Tap My photos and pick a few more of yourself, on different days." else "Try Anyone with me.")
            } else Spacer(Modifier.weight(1f))
        } else LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(picks.take(SHOWN), key = { _, p -> p.id }) { i, p ->
                val m = vm.item(p.id)
                if (m != null) ThumbCell(m, Modifier.aspectRatio(0.8f).clickable { open = p.id }) {
                    PhotoChip(if (p.id in b.liked) "💖" else "${i + 1}", Modifier.align(Alignment.TopStart).padding(6.dp), color = Amber)
                    if (p.others.isNotEmpty()) PhotoChip("+${p.others.size}", Modifier.align(Alignment.TopEnd).padding(6.dp))
                    PhotoChip(p.marks.words().removeSuffix(", eyes open"), Modifier.align(Alignment.BottomStart).padding(6.dp))
                }
            }
        }
        if (r != null && picks.isNotEmpty()) Text(
            (if (picks.size > SHOWN) "The top $SHOWN of ${fmtInt(picks.size)}. " else "") + (if (r.weak > 0) "${fmtInt(r.weak)} left out: blurry, dark, eyes closed or too small. " else "") + "Heart or skip a few and it learns your taste.",
            color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    open?.let { id -> BigPick(vm, picks, id, { open = it }) { open = null } }
}

@Composable
private fun Side(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (on) AccentDeep else Surface1).clickable { onClick() }.padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) Color.White else TextLo, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/** One pick, full screen, with the other shots of that moment underneath. */
@Composable
private fun BigPick(vm: MainViewModel, picks: List<Best>, id: Long, show: (Long) -> Unit, close: () -> Unit) {
    val b = vm.best
    val ctx = LocalContext.current
    // the list may reorder while this is open, so hold on to what was opened
    val p = remember(id) { picks.firstOrNull { it.id == id } }
    var now by remember(id) { mutableStateOf(id) }
    val m: MediaItem = vm.item(now) ?: return close()
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (now == id && p != null) p.marks.words() else "Same moment", color = TextHi, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(fmtDate(m.date) + if (now == id && p != null) " · ${p.score.roundToInt()} of 100" else "", color = TextLo, fontSize = 13.sp)
                }
                Pill("Close", TextHi) { close() }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                AsyncImage(model = Thumb(m.uri, 1280), contentDescription = m.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            if (p != null && p.others.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf(p.id) + p.others.take(20)).mapNotNull { vm.item(it) }.forEach { o ->
                    ThumbCell(o, Modifier.size(64.dp).border(if (o.id == now) 2.dp else 0.dp, if (o.id == now) Amber else Color.Transparent, RoundedCornerShape(12.dp)).clickable { now = o.id })
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(if (now in b.liked) "💖 Loved" else "🤍 Love it", if (now in b.liked) Pink.copy(alpha = 0.55f) else Surface2, Modifier.weight(1f)) { vm.loveBest(now) }
                BigButton("Not this one", Surface2, Modifier.weight(1f)) {
                    val i = picks.indexOfFirst { it.id == id }
                    b.reject(now, true)
                    val next = picks.getOrNull(i + 1)?.id
                    if (now == id && next != null) show(next) else close()
                }
                BigButton("Share", AccentDeep, Modifier.weight(1f)) {
                    val send = Intent(Intent.ACTION_SEND).setType(m.mime.ifBlank { "image/*" }).putExtra(Intent.EXTRA_STREAM, m.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
                }
            }
        }
    }
}
