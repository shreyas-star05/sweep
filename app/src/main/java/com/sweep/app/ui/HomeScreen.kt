package com.sweep.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sweep.app.Deck
import com.sweep.app.DeckType
import com.sweep.app.MainViewModel
import com.sweep.app.PermState
import com.sweep.app.Screen

private class TileSpec(
    val emoji: String,
    val title: String,
    val sub: String,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

@Composable
fun HomeScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val t = vm.totals
    val tiles = vm.tiles

    fun deckTile(type: DeckType, needsScan: Boolean = false): TileSpec {
        val tile = tiles[type]
        val count = tile?.count ?: 0
        val sub = when {
            count > 0 -> "${fmtInt(count)} · ${fmtBytes(tile?.bytes ?: 0L)}"
            needsScan && vm.analyzing -> "Scanning…"
            else -> "Nothing here"
        }
        return TileSpec(type.emoji, type.title, sub, count > 0) {
            if (type == DeckType.LOOKALIKES) vm.go(Screen.Looks()) else vm.startSession(Deck(type))
        }
    }

    fun pileTile(type: DeckType, count: Int): TileSpec =
        TileSpec(type.emoji, type.title, if (count > 0) "${fmtInt(count)} items" else "Empty", true) {
            vm.go(Screen.Pile(type))
        }

    val quickWins = listOf(
        deckTile(DeckType.LOOKALIKES, true),
        deckTile(DeckType.SCREENSHOTS),
        deckTile(DeckType.WHATSAPP),
        deckTile(DeckType.VIDEOS),
        deckTile(DeckType.LARGE),
        deckTile(DeckType.BLURRY, true),
        deckTile(DeckType.DARK, true),
        deckTile(DeckType.TEXT, true),
    )
    val browse = listOf(
        deckTile(DeckType.PEOPLE, true),
        deckTile(DeckType.CAMERA),
        deckTile(DeckType.DOWNLOADS),
        deckTile(DeckType.SOCIAL),
        deckTile(DeckType.OTHER),
        deckTile(DeckType.ON_THIS_DAY),
        deckTile(DeckType.RANDOM),
        deckTile(DeckType.OLDEST),
        TileSpec("📅", "By month", "${vm.months.size} months", vm.months.isNotEmpty()) { vm.go(Screen.Months) },
    )
    val piles = listOf(
        pileTile(DeckType.LATER, t.later),
        pileTile(DeckType.MAYBE, t.maybe),
        pileTile(DeckType.FAVS, t.favs),
        TileSpec("🗑️", "Recycle bin", "Restore or empty", true) { vm.go(Screen.Bin) },
        TileSpec("📊", "Your stats", "What Sweep learned", true) { vm.go(Screen.Stats) },
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🧹", fontSize = 26.sp)
                Spacer(Modifier.width(8.dp))
                Text("Sweep", color = TextHi, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                if (vm.streak > 0) Pill("🔥 ${vm.streak}-day streak", Amber)
                IconButton(onClick = { vm.rescan() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Rescan", tint = TextLo)
                }
            }
        }

        item { Hero(vm) }

        if (vm.permission == PermState.PARTIAL) {
            item {
                Banner(
                    "Sweep can only see the photos you picked.",
                    "Allow all for a full clean-up",
                    Sky,
                ) { openAppSettings(ctx) }
            }
        }

        if (t.pending > 0) {
            item {
                Banner(
                    "${fmtInt(t.pending)} waiting for the bin · ${fmtBytes(t.pendingBytes)}",
                    "Move to bin now",
                    BinRed,
                ) { vm.applyPending() }
            }
        }

        if (vm.analyzing) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface1)
                        .padding(14.dp),
                ) {
                    Text(
                        "🔍 Studying your gallery on the phone… ${fmtInt(vm.analyzed)} / ${fmtInt(t.total)}",
                        color = TextHi,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { if (t.total > 0) vm.analyzed.toFloat() / t.total else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = Surface2,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Blur, darkness, text, faces and look-alikes appear as it goes. You can swipe meanwhile.", color = TextLo, fontSize = 12.sp)
                }
            }
        }

        val batch = vm.lastBatch
        if (batch != null && System.currentTimeMillis() - batch.at < 86_400_000L) {
            item {
                Banner(
                    "Last pull: ${fmtInt(batch.count)} binned · ${fmtBytes(batch.bytes)}",
                    "Undo, bring them all back",
                    KeepGreen,
                ) { vm.undoBatch() }
            }
        }

        if (vm.matching) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface1)
                        .padding(14.dp),
                ) {
                    Text(
                        "🧲 Learning what's in your photos… ${fmtInt(vm.matched)} / ${fmtInt(vm.matchTotal)}",
                        color = TextHi,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { if (vm.matchTotal > 0) vm.matched.toFloat() / vm.matchTotal else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = Surface2,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("One time only. Keep Sweep open; you can use it meanwhile.", color = TextLo, fontSize = 12.sp)
                }
            }
        }

        item { SmartRow(vm) }

        item {
            Banner("🧲 Pull the rest", "Pick a photo, bin its whole event", Accent) { vm.go(Screen.Pick) }
        }

        item {
            Banner("🌟 Best of me", "Your best shots, picked on this phone", Amber) { vm.openBest() }
        }

        item { SectionTitle("Quick wins") }
        item { TileGrid(quickWins) }
        item { SectionTitle("Browse & sort") }
        item { TileGrid(browse) }
        item { SectionTitle("Your piles") }
        item { TileGrid(piles) }

        if (Build.VERSION.SDK_INT >= 31) {
            item {
                Banner(
                    if (vm.canManageMedia) "No-popup mode is on ✓" else "Tired of Android's confirm pop-ups?",
                    if (vm.canManageMedia) "Bins and album moves apply instantly" else "Turn on no-popup mode",
                    if (vm.canManageMedia) KeepGreen else Accent,
                ) {
                    if (!vm.canManageMedia) {
                        try {
                            ctx.startActivity(
                                Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        } catch (e: Exception) {
                            openAppSettings(ctx)
                        }
                    }
                }
            }
        }

        item {
            Text(
                "🔒 100% offline. Sweep has no internet permission, so nothing ever leaves your phone.",
                color = TextLo,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun Hero(vm: MainViewModel) {
    val t = vm.totals
    val reviewed = t.total - t.undecided
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Accent, AccentDeep)))
            .padding(20.dp),
    ) {
        Text("Cleared so far", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
        Text(fmtBytes(vm.clearedBytes), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroChip("🗑️ ${fmtInt(t.binned)} binned")
            HeroChip("✅ ${fmtInt(t.kept)} kept")
            if (vm.freedBytes > 0) HeroChip("✨ ${fmtBytes(vm.freedBytes)} freed")
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "${fmtInt(t.undecided)} photos & videos to go",
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { if (t.total > 0) reviewed.toFloat() / t.total else 0f },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = Color.White,
            trackColor = Color.White.copy(alpha = 0.25f),
        )
    }
}

@Composable
private fun HeroChip(text: String) {
    Text(
        text,
        color = Color.White,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun SmartRow(vm: MainViewModel) {
    val fresh = vm.tiles[DeckType.SMART]?.count ?: 0
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier
                .weight(1.6f)
                .heightIn(min = 104.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Surface1)
                .border(1.5.dp, Accent.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                .clickable(enabled = fresh > 0) { vm.startSession(Deck(DeckType.SMART)) }
                .padding(16.dp),
        ) {
            Text("✨ Smart Sweep", color = TextHi, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                if (vm.learnerReady) "Tuned to what you bin" else "Starts with likely junk, then learns your taste",
                color = TextLo,
                fontSize = 13.sp,
            )
        }
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 104.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Surface1)
                .border(1.5.dp, Amber.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                .clickable(enabled = fresh > 0) { vm.startSession(Deck(DeckType.SMART, blitz = true)) }
                .padding(16.dp),
        ) {
            Text("⚡ Blitz", color = TextHi, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("60 seconds. How much can you clear?", color = TextLo, fontSize = 13.sp)
        }
    }
}

@Composable
private fun TileGrid(specs: List<TileSpec>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in specs.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (s in row) Tile(s, Modifier.weight(1f))
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tile(s: TileSpec, modifier: Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Surface1)
            .clickable(enabled = s.enabled) { s.onClick() }
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(s.emoji, fontSize = 24.sp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                s.title,
                color = if (s.enabled) TextHi else TextLo,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(s.sub, color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun Banner(title: String, action: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(color.copy(alpha = 0.14f))
            .clickable { onClick() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(action, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(color)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text("→", color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

fun openAppSettings(ctx: android.content.Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (e: Exception) {
    }
}
