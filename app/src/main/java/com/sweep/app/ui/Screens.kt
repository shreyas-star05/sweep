package com.sweep.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sweep.app.Action
import com.sweep.app.Deck
import com.sweep.app.DeckType
import com.sweep.app.MainViewModel

// ====================================================================== permission

@Composable
fun PermissionScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        vm.checkPermission()
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("🧹", fontSize = 64.sp)
        Text("Sweep", color = TextHi, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Swipe right to keep, left to bin.\nFree up space one flick at a time.",
            color = TextLo,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        FeatureLine("🔒", "100% offline. No internet permission at all.")
        FeatureLine("♻️", "Binned items wait 30 days in Android's recycle bin")
        FeatureLine("✨", "Learns what you bin and finds more of it")
        FeatureLine("👯", "Spots look-alikes and keeps the sharpest")
        Spacer(Modifier.height(28.dp))
        BigButton("Allow photo & video access", Accent, Modifier.fillMaxWidth()) {
            launcher.launch(MainViewModel.mediaPermissions())
        }
        if (asked) {
            TextButton(onClick = { openAppSettings(ctx) }) { Text("Open settings instead", color = TextLo) }
        }
    }
}

@Composable
private fun FeatureLine(emoji: String, text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(emoji, fontSize = 20.sp)
        Spacer(Modifier.width(12.dp))
        Text(text, color = TextHi, fontSize = 14.sp)
    }
}

// ====================================================================== piles: review later / delete later / favourites

@Composable
fun PileScreen(vm: MainViewModel, type: DeckType) {
    val list by remember(type) { derivedStateOf { vm.pileItems(type) } }
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    var albumOpen by remember { mutableStateOf(false) }
    val chosen = selected.filterValues { it }.keys
    val target = if (chosen.isEmpty()) list.map { it.id } else chosen.toList()
    val targetBytes = list.filter { it.id in target }.sumOf { it.size }
    val scope = if (chosen.isEmpty()) "all ${list.size}" else "${chosen.size} selected"

    val blurb = when (type) {
        DeckType.LATER -> "Things you weren't sure about. Swipe them again when you have a minute."
        DeckType.MAYBE -> "Probably junk. Bin them in one go when you're sure."
        else -> "Your favourites. Sweep never suggests binning these."
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("${type.emoji} ${type.title}", "${fmtInt(list.size)} items · ${fmtBytes(list.sumOf { it.size })}", onBack = { vm.back() })
        if (list.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(type.emoji, "Nothing here yet", blurb)
            }
        } else {
        Text(blurb, color = TextLo, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(list, key = { it.id }) { m ->
                val on = selected[m.id] == true
                ThumbCell(
                    m,
                    Modifier
                        .aspectRatio(1f)
                        .clickable { selected[m.id] = !on },
                ) {
                    if (on) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Accent.copy(alpha = 0.35f))
                                .border(3.dp, Accent, RoundedCornerShape(12.dp)),
                        )
                        Text("✓", color = Color.White, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    }
                }
            }
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (chosen.isEmpty()) {
                BigButton("Swipe through these", Accent, Modifier.fillMaxWidth()) { vm.startSession(Deck(type)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (type) {
                    DeckType.FAVS -> {
                        BigButton("📁 Album · $scope", Surface2, Modifier.weight(1f)) { albumOpen = true }
                        BigButton("Unfavourite", Surface2, Modifier.weight(1f)) {
                            vm.unfavourite(target)
                            selected.clear()
                        }
                    }
                    else -> {
                        BigButton("Keep $scope", KeepGreen, Modifier.weight(1f)) {
                            vm.bulk(target, Action.KEEP)
                            selected.clear()
                        }
                        BigButton("Bin $scope · ${fmtBytes(targetBytes)}", BinRed, Modifier.weight(1f)) {
                            vm.bulk(target, Action.BIN, thenApply = true)
                            selected.clear()
                        }
                    }
                }
            }
        }
        }
    }

    if (albumOpen) {
        AlbumDialog(
            albums = vm.albums,
            onPick = { name ->
                albumOpen = false
                vm.bulk(target, Action.ALBUM, album = name, thenApply = true)
                selected.clear()
            },
            onDismiss = { albumOpen = false },
        )
    }
}

// ====================================================================== look-alikes

@Composable
fun LookalikesScreen(vm: MainViewModel, groupId: Int?) {
    val groups = remember(vm.groups, groupId) {
        if (groupId == null) vm.groups else vm.groups.filter { it.id == groupId }
    }
    // true = keep. Default: keep the best shot of each set, bin the rest.
    val marks = remember(groups) {
        mutableStateMapOf<Long, Boolean>().apply {
            groups.forEach { g -> g.ids.forEach { put(it, it == g.best || vm.favs.contains(it)) } }
        }
    }
    val binIds = groups.flatMap { g -> g.ids.filter { marks[it] == false } }
    val binBytes = binIds.sumOf { vm.item(it)?.size ?: 0L }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            "👯 Look-alikes",
            "${groups.size} sets · keep the best, bin the rest",
            onBack = { vm.back() },
        )
        if (groups.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(
                    "👯",
                    if (vm.analyzing) "Still scanning…" else "No look-alikes",
                    if (vm.analyzing) "Sets show up here as Sweep studies your photos." else "Nice! No near-duplicate shots found.",
                )
            }
        } else {
        Text(
            "Tap a photo to flip keep ✓ / bin ✕. Sweep picked the sharpest one in each set.",
            color = TextLo,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(groups, key = { it.id }) { g ->
                val gBin = g.ids.filter { marks[it] == false }
                val gKeep = g.ids.filter { marks[it] != false }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Surface1)
                        .padding(12.dp),
                ) {
                    Text(
                        "${g.ids.size} similar · ${fmtDay(g.date)} · ${fmtBytes(g.reclaim)} to save",
                        color = TextHi,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(g.ids) { id ->
                            val m = vm.item(id)
                            if (m != null) {
                                val keep = marks[id] != false
                                ThumbCell(
                                    m,
                                    Modifier
                                        .size(118.dp)
                                        .clickable { marks[id] = !keep },
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .border(3.dp, if (keep) KeepGreen else BinRed, RoundedCornerShape(12.dp))
                                            .background(if (keep) Color.Transparent else Color.Black.copy(alpha = 0.45f)),
                                    )
                                    Text(
                                        if (keep) "✓" else "✕",
                                        color = Color.White,
                                        fontWeight = FontWeight.Black,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(if (keep) KeepGreen else BinRed)
                                            .padding(horizontal = 7.dp, vertical = 1.dp),
                                    )
                                    if (id == g.best) PhotoChip("Best", Modifier.align(Alignment.BottomEnd).padding(4.dp), color = Amber)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BigButton("Keep all", Surface2, Modifier.weight(1f)) { vm.applyGroup(g.ids, emptyList()) }
                        BigButton(
                            if (gBin.isEmpty()) "Nothing to bin" else "Bin ${gBin.size} · ${fmtBytes(gBin.sumOf { vm.item(it)?.size ?: 0L })}",
                            BinRed,
                            Modifier.weight(1.4f),
                            enabled = gBin.isNotEmpty(),
                        ) { vm.applyGroup(gKeep, gBin) }
                    }
                }
            }
        }
        if (groups.size > 1) {
            BigButton(
                "Bin all marked · ${binIds.size} · ${fmtBytes(binBytes)}",
                BinRed,
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                enabled = binIds.isNotEmpty(),
            ) {
                val keepIds = groups.flatMap { g -> g.ids.filter { marks[it] != false } }
                vm.applyGroup(keepIds, binIds)
            }
        }
        }
    }
}

// ====================================================================== by month

@Composable
fun MonthsScreen(vm: MainViewModel) {
    Column(Modifier.fillMaxSize()) {
        TopBar("📅 By month", "Clear one month at a time", onBack = { vm.back() })
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(vm.months, key = { it.year * 100 + it.month }) { r ->
                val done = r.count > 0 && r.reviewed >= r.count
                val frac = if (r.count > 0) r.reviewed.toFloat() / r.count else 0f
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface1)
                        .clickable(enabled = !done) { vm.startSession(Deck(DeckType.MONTH, r.year, r.month)) }
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(Deck(DeckType.MONTH, r.year, r.month).title, color = TextHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("${fmtInt(r.count)} items · ${fmtBytes(r.bytes)}", color = TextLo, fontSize = 13.sp)
                        }
                        Text(
                            if (done) "✓ Done" else "${(frac * 100).toInt()}%",
                            color = if (done) KeepGreen else TextLo,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier.fillMaxWidth(),
                        color = if (done) KeepGreen else Accent,
                        trackColor = Surface2,
                    )
                }
            }
        }
    }
}

// ====================================================================== Android's recycle bin

@Composable
fun BinScreen(vm: MainViewModel) {
    LaunchedEffect(Unit) { vm.loadTrash() }
    val list = vm.trashed
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    var confirmDelete by remember { mutableStateOf(false) }
    val chosen = selected.filterValues { it }.keys
    val target = if (chosen.isEmpty()) list.map { it.id } else chosen.toList()
    val targetBytes = list.filter { it.id in target }.sumOf { it.size }
    val scope = if (chosen.isEmpty()) "all" else "${chosen.size}"
    val now = System.currentTimeMillis()

    Column(Modifier.fillMaxSize()) {
        TopBar(
            "🗑️ Recycle bin",
            "${fmtInt(list.size)} items · ${fmtBytes(list.sumOf { it.size })}",
            onBack = { vm.back() },
        )
        Text(
            "Android empties this by itself after about 30 days. Delete forever to get the space back now.",
            color = TextLo,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        val batch = vm.lastBatch
        if (batch != null) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Banner(
                    "Last pull: ${fmtInt(batch.count)} binned on ${fmtDay(batch.at)}",
                    "Undo, bring them all back",
                    KeepGreen,
                ) { vm.undoBatch() }
            }
        }
        when {
            vm.trashLoading && list.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
            list.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState("✨", "Bin is empty", "Everything you bin waits here until it's gone for good.")
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(108.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(list, key = { it.id }) { m ->
                        val on = selected[m.id] == true
                        val days = if (m.expiresAt > 0L) ((m.expiresAt - now) / 86_400_000L).coerceAtLeast(0L) else -1L
                        ThumbCell(
                            m,
                            Modifier
                                .aspectRatio(1f)
                                .clickable { selected[m.id] = !on },
                        ) {
                            if (on) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(Accent.copy(alpha = 0.35f))
                                        .border(3.dp, Accent, RoundedCornerShape(12.dp)),
                                )
                            }
                            if (days >= 0) PhotoChip("${days}d", Modifier.align(Alignment.TopEnd).padding(4.dp))
                        }
                    }
                }
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton("♻️ Restore $scope", KeepGreen, Modifier.weight(1f)) {
                        vm.restore(target)
                        selected.clear()
                    }
                    BigButton("Delete $scope forever", BinRed, Modifier.weight(1f)) { confirmDelete = true }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete forever?", fontWeight = FontWeight.Bold) },
            text = { Text("${fmtInt(target.size)} items · ${fmtBytes(targetBytes)}. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteForever(target)
                    selected.clear()
                }) { Text("Delete forever", color = BinRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

// ====================================================================== stats

@Composable
fun StatsScreen(vm: MainViewModel) {
    val t = vm.totals
    val insights = remember(t) { vm.insights() }
    val sources = remember(t) { vm.sourceRows() }

    Column(Modifier.fillMaxSize()) {
        TopBar("📊 Your stats", onBack = { vm.back() })
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox("Cleared", fmtBytes(vm.clearedBytes), Accent, Modifier.weight(1f))
                        StatBox("Freed for good", fmtBytes(vm.freedBytes), KeepGreen, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox("Reviewed", fmtInt(t.total - t.undecided + t.binned), Sky, Modifier.weight(1f))
                        StatBox("Streak", "${vm.streak} days", Amber, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox("Kept", fmtInt(t.kept), KeepGreen, Modifier.weight(1f))
                        StatBox("Binned", fmtInt(t.binned + t.pending), BinRed, Modifier.weight(1f))
                    }
                }
            }
            item { SectionTitle("What Sweep has learned") }
            if (insights.isEmpty()) {
                item {
                    Text(
                        "Swipe a few dozen and Sweep will show what you tend to bin here.",
                        color = TextLo,
                        fontSize = 14.sp,
                    )
                }
            }
            items(insights) { ins ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface1)
                        .padding(12.dp),
                ) {
                    Row {
                        Text(ins.label, color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            "you bin ${(ins.binRate * 100).toInt()}%",
                            color = if (ins.binRate >= 0.6f) BinRed else if (ins.binRate <= 0.3f) KeepGreen else Amber,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Bar(ins.binRate, BinRed)
                    Spacer(Modifier.height(4.dp))
                    Text("${ins.bins} of ${ins.total} judged", color = TextLo, fontSize = 12.sp)
                }
            }
            item { SectionTitle("Still to review, by source") }
            items(sources) { r ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface1)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(r.source.emoji, fontSize = 20.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(r.source.label, color = TextHi, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${fmtInt(r.count)} · ${fmtBytes(r.bytes)}", color = TextLo, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun StatBox(label: String, value: String, color: Color, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Surface1)
            .padding(14.dp),
    ) {
        Text(label, color = TextLo, fontSize = 12.sp)
        Text(value, color = color, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun Bar(frac: Float, color: Color) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Surface2),
    ) {
        Box(
            Modifier
                .fillMaxWidth(frac.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(color),
        )
    }
}
