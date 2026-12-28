package com.sweep.app.ui

import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.sweep.app.Action
import com.sweep.app.Deck
import com.sweep.app.MainViewModel
import com.sweep.app.Screen
import com.sweep.app.data.MediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class FlyDir { LEFT, RIGHT, UP, DOWN }

/** A button press asks the top card to fly away, then the decision is recorded. */
class Fly(val dir: FlyDir, val heart: Boolean = false, val done: () -> Unit)

@Composable
fun SwipeScreen(vm: MainViewModel, deck: Deck) {
    val queue = vm.queue
    val s = vm.session
    var fly by remember { mutableStateOf<Fly?>(null) }
    var showSummary by remember { mutableStateOf(false) }
    var albumFor by remember { mutableStateOf<Long?>(null) }
    var blitzLeft by remember { mutableIntStateOf(if (deck.blitz) 60 else -1) }

    if (deck.blitz) {
        LaunchedEffect(Unit) {
            while (blitzLeft > 0) {
                delay(1000)
                blitzLeft--
            }
            showSummary = true
        }
    }

    BackHandler(enabled = !showSummary) {
        if (vm.session.swiped > 0) showSummary = true else vm.back()
    }

    fun act(dir: FlyDir, action: Action, album: String? = null) {
        if (fly != null) return
        val id = queue.firstOrNull() ?: return
        fly = Fly(dir, heart = action == Action.FAV) { vm.decide(id, action, album) }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            title = deck.title,
            sub = if (vm.queueLoading) "Shuffling the deck…" else "${fmtInt(queue.size)} left · ${s.swiped} swiped",
            onBack = { if (vm.session.swiped > 0) showSummary = true else vm.back() },
        ) {
            if (blitzLeft >= 0) {
                Pill("⏱ ${blitzLeft}s", if (blitzLeft <= 10) BinRed else Amber, Modifier.padding(end = 6.dp))
            }
            if (s.binBytes > 0) Pill("−${fmtBytes(s.binBytes)}", KeepGreen)
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                vm.queueLoading -> CircularProgressIndicator(color = Accent)
                queue.isEmpty() -> DoneCard(vm) { showSummary = true }
                else -> {
                    val topId = queue[0]
                    val nextId = queue.getOrNull(1)
                    if (nextId != null) {
                        val next = vm.item(nextId)
                        if (next != null) key(nextId) {
                            MediaCard(vm, next, isTop = false, fly = null, onFlown = {}, onSwiped = {}, onDoubleTap = {}, onLooks = {})
                        }
                    }
                    val top = vm.item(topId)
                    if (top == null) {
                        LaunchedEffect(topId) { vm.decide(topId, Action.KEEP) }
                    } else {
                        key(topId) {
                            MediaCard(
                                vm = vm,
                                item = top,
                                isTop = true,
                                fly = fly,
                                onFlown = {
                                    val f = fly
                                    fly = null
                                    f?.done?.invoke()
                                },
                                onSwiped = { keep -> vm.decide(topId, if (keep) Action.KEEP else Action.BIN) },
                                onDoubleTap = { act(FlyDir.RIGHT, Action.FAV) },
                                onLooks = { gid -> vm.go(Screen.Looks(gid)) },
                                onPull = if (deck.blitz) null else ({ if (fly == null) vm.openPull(topId) }),
                            )
                        }
                    }
                }
            }
            Milestone(vm, Modifier.align(Alignment.TopCenter))
        }

        // ---- tap actions
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SmallAction("⏰", "Later", Modifier.weight(1f)) { act(FlyDir.UP, Action.LATER) }
            SmallAction("🕓", "Delete later", Modifier.weight(1f)) { act(FlyDir.DOWN, Action.MAYBE) }
            SmallAction("📁", "Album", Modifier.weight(1f)) {
                if (fly == null) albumFor = queue.firstOrNull()
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(Icons.AutoMirrored.Filled.Undo, "Rewind", Amber, 52.dp, enabled = vm.undoCount > 0) {
                if (fly == null) vm.rewind()
            }
            RoundButton(Icons.Filled.Close, "Bin", BinRed, 70.dp) { act(FlyDir.LEFT, Action.BIN) }
            RoundButton(Icons.Filled.Favorite, "Favourite", Pink, 52.dp) { act(FlyDir.RIGHT, Action.FAV) }
            RoundButton(Icons.Filled.Check, "Keep", KeepGreen, 70.dp) { act(FlyDir.RIGHT, Action.KEEP) }
        }
    }

    val albumId = albumFor
    if (albumId != null) {
        AlbumDialog(
            albums = vm.albums,
            onPick = { name ->
                albumFor = null
                if (queue.firstOrNull() == albumId) act(FlyDir.RIGHT, Action.ALBUM, name)
            },
            onDismiss = { albumFor = null },
        )
    }

    if (showSummary) {
        SummaryDialog(vm, deck, timeUp = blitzLeft == 0, onContinue = { showSummary = false })
    }
}

@Composable
private fun MediaCard(
    vm: MainViewModel,
    item: MediaItem,
    isTop: Boolean,
    fly: Fly?,
    onFlown: () -> Unit,
    onSwiped: (Boolean) -> Unit,
    onDoubleTap: () -> Unit,
    onLooks: (Int) -> Unit,
    onPull: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var widthPx by remember { mutableFloatStateOf(1000f) }
    var playing by remember { mutableStateOf(false) }
    var heart by remember { mutableStateOf(false) }

    // A little buzz when you cross the keep / bin line
    LaunchedEffect(isTop) {
        if (isTop) {
            snapshotFlow { abs(offset.value.x) > widthPx * 0.28f }
                .distinctUntilChanged()
                .collect { past -> if (past) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    // Button-triggered fly-away
    LaunchedEffect(fly) {
        val f = fly ?: return@LaunchedEffect
        if (!isTop) return@LaunchedEffect
        playing = false
        if (f.heart) {
            heart = true
            delay(280)
        }
        val target = when (f.dir) {
            FlyDir.RIGHT -> Offset(widthPx * 1.6f, -widthPx * 0.1f)
            FlyDir.LEFT -> Offset(-widthPx * 1.6f, -widthPx * 0.1f)
            FlyDir.UP -> Offset(0f, -widthPx * 2.4f)
            FlyDir.DOWN -> Offset(0f, widthPx * 2.4f)
        }
        offset.animateTo(target, tween(230))
        onFlown()
    }

    val dragMod = if (!isTop) Modifier else Modifier.pointerInput(item.id) {
        val tracker = VelocityTracker()
        var total = Offset.Zero
        detectDragGestures(
            onDragStart = {
                tracker.resetTracking()
                total = offset.value
                playing = false
            },
            onDragEnd = {
                val v = tracker.calculateVelocity()
                val x = offset.value.x
                val w = size.width.toFloat()
                val decision = when {
                    x > w * 0.28f || (v.x > 1400f && x > 40f) -> 1
                    x < -w * 0.28f || (v.x < -1400f && x < -40f) -> -1
                    else -> 0
                }
                scope.launch {
                    if (decision == 0) {
                        offset.animateTo(Offset.Zero, spring(dampingRatio = 0.62f, stiffness = 420f))
                    } else {
                        offset.animateTo(Offset(decision * w * 1.6f, offset.value.y + v.y * 0.05f), tween(200))
                        onSwiped(decision > 0)
                    }
                }
            },
            onDragCancel = {
                scope.launch { offset.animateTo(Offset.Zero, spring()) }
            },
            onDrag = { change, amount ->
                change.consume()
                total += amount
                tracker.addPosition(change.uptimeMillis, total)
                scope.launch { offset.snapTo(total) }
            },
        )
    }

    val tapMod = if (!isTop) Modifier else Modifier.pointerInput(item.id) {
        detectTapGestures(
            onDoubleTap = { onDoubleTap() },
            onTap = { if (item.isVideo) playing = !playing },
            onLongPress = {
                if (onPull != null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onPull()
                }
            },
        )
    }

    val verdict = if (isTop) remember(item.id, vm.session.swiped) { vm.verdict(item.id) } else null
    val group = remember(item.id, vm.groups) { vm.groupFor(item.id) }
    val p = (offset.value.x / (widthPx * 0.28f)).coerceIn(-1f, 1f)
    val vertical = if (fly != null && isTop) fly.dir else null

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .then(dragMod)
            .then(tapMod)
            .graphicsLayer {
                if (isTop) {
                    translationX = offset.value.x
                    translationY = offset.value.y
                    rotationZ = (offset.value.x / widthPx) * 16f
                } else {
                    scaleX = 0.94f
                    scaleY = 0.94f
                    translationY = 18f
                    alpha = 0.75f
                }
            }
            .clip(RoundedCornerShape(26.dp))
            .background(Surface1),
    ) {
        // soft blurred backdrop so every photo fills the card nicely
        AsyncImage(
            model = Thumb(item.uri, 160),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .blur(30.dp)
                .graphicsLayer { alpha = 0.5f },
        )
        AsyncImage(
            model = if (item.isVideo) Thumb(item.uri, 1280)
            else ImageRequest.Builder(ctx).data(item.uri).size(1600).build(),
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        if (item.isVideo && playing && isTop) {
            VideoPlayer(item.uri, Modifier.fillMaxSize())
        }
        if (item.isVideo && !playing) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("▶", color = Color.White, fontSize = 26.sp)
            }
        }

        // top: where it's from + why it's here
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PhotoChip("${item.source.emoji} ${item.bucket.ifBlank { item.source.label }}")
                if (item.isVideo) PhotoChip("🎬 ${fmtDuration(item.durationMs)}")
            }
            val reason = verdict?.reason
            if (reason != null) PhotoChip("✨ $reason", color = Amber)
        }
        if (verdict != null && vm.learnerReady) {
            val pct = (verdict.prob * 100).toInt()
            PhotoChip(
                "🗑️ $pct%",
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
                color = if (pct >= 60) BinRed else if (pct <= 35) KeepGreen else Color.White,
            )
        }

        // bottom: date, size
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(130.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp),
        ) {
            if (onPull != null && isTop) {
                PhotoChip("🧲 Hold to pull the rest", color = Accent2, onClick = onPull)
                Spacer(Modifier.height(8.dp))
            }
            if (group != null && isTop) {
                PhotoChip(
                    "👯 ${group.ids.size} look-alikes · compare",
                    color = Sky,
                    onClick = { onLooks(group.id) },
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(fmtDate(item.date), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            val dims = if (item.width > 0 && item.height > 0) " · ${item.width}×${item.height}" else ""
            Text("${fmtBytes(item.size)}$dims", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
        }

        // stamps
        if (isTop) {
            if (p > 0.05f) Stamp("KEEP", KeepGreen, -14f, p, Modifier.align(Alignment.TopStart).padding(start = 24.dp, top = 70.dp))
            if (p < -0.05f) Stamp("BIN", BinRed, 14f, -p, Modifier.align(Alignment.TopEnd).padding(end = 24.dp, top = 70.dp))
            when (vertical) {
                FlyDir.UP -> Stamp("LATER", Sky, 0f, 1f, Modifier.align(Alignment.Center))
                FlyDir.DOWN -> Stamp("DELETE LATER", Amber, 0f, 1f, Modifier.align(Alignment.Center))
                else -> {}
            }
        }
        AnimatedVisibility(
            visible = heart,
            enter = scaleIn() + fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Text("💖", fontSize = 96.sp)
        }
    }
}

@Composable
private fun Stamp(text: String, color: Color, rotation: Float, alpha: Float, modifier: Modifier) {
    Text(
        text,
        color = color,
        fontSize = 30.sp,
        fontWeight = FontWeight.Black,
        modifier = modifier
            .graphicsLayer {
                rotationZ = rotation
                this.alpha = alpha.coerceIn(0f, 1f)
            }
            .border(3.dp, color, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun VideoPlayer(uri: Uri, modifier: Modifier) {
    AndroidView(
        factory = { c ->
            FrameLayout(c).apply {
                val v = VideoView(c)
                addView(
                    v,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
                v.setVideoURI(uri)
                v.setOnPreparedListener { mp ->
                    mp.isLooping = true
                    v.start()
                }
            }
        },
        onRelease = { frame -> (frame.getChildAt(0) as? VideoView)?.stopPlayback() },
        modifier = modifier,
    )
}

@Composable
private fun SmallAction(emoji: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Surface1)
            .clickable { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(emoji, fontSize = 16.sp)
        Spacer(Modifier.size(6.dp))
        Text(label, color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    size: Dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Surface1)
            .border(2.dp, (if (enabled) tint else TextLo).copy(alpha = 0.55f), CircleShape)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (enabled) tint else TextLo, modifier = Modifier.size(size * 0.45f))
    }
}

@Composable
private fun Milestone(vm: MainViewModel, modifier: Modifier) {
    var shown by remember { mutableStateOf<String?>(null) }
    val m = vm.milestone
    LaunchedEffect(m) {
        if (m != null) {
            shown = m
            delay(1800)
            vm.milestone = null
            shown = null
        }
    }
    AnimatedVisibility(visible = shown != null, enter = scaleIn() + fadeIn(), exit = fadeOut(), modifier = modifier) {
        Text(
            shown ?: "",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier
                .padding(top = 12.dp)
                .clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(BinRed, Amber)))
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun DoneCard(vm: MainViewModel, onFinish: () -> Unit) {
    val s = vm.session
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
        Text("🎉", fontSize = 64.sp)
        Text("Deck cleared!", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(8.dp))
        Text(
            "${s.swiped} swiped · ${s.kept} kept · ${s.binned} binned",
            color = TextLo,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(20.dp))
        BigButton("Wrap up", Accent, Modifier.fillMaxWidth()) { onFinish() }
    }
}

@Composable
private fun SummaryDialog(vm: MainViewModel, deck: Deck, timeUp: Boolean, onContinue: () -> Unit) {
    val s = vm.session
    val (pending, pendingBytes) = remember(s) { vm.pendingInfo() }
    AlertDialog(
        onDismissRequest = onContinue,
        title = {
            Text(
                if (timeUp) "⚡ Time's up!" else "Nice work 👏",
                fontWeight = FontWeight.ExtraBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (deck.blitz && timeUp) Text("${s.swiped} swipes in 60 seconds", color = Amber, fontWeight = FontWeight.Bold)
                Text("✅ ${s.kept} kept   🗑️ ${s.binned} binned", color = TextHi)
                if (s.later + s.maybe > 0) Text("⏰ ${s.later} to review · 🕓 ${s.maybe} delete-later", color = TextLo)
                if (pending > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${fmtInt(pending)} items (${fmtBytes(pendingBytes)}) are ready for Android's recycle bin. You'll have 30 days to restore them.",
                        color = TextHi,
                    )
                }
            }
        },
        confirmButton = {
            if (pending > 0) {
                TextButton(onClick = { vm.applyPending { vm.endSession() } }) {
                    Text("Move to bin", color = BinRed, fontWeight = FontWeight.Bold)
                }
            } else {
                TextButton(onClick = { vm.endSession() }) { Text("Done", fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onContinue) { Text("Keep swiping") }
                if (pending > 0) TextButton(onClick = { vm.endSession() }) { Text("Later") }
            }
        },
    )
}

@Composable
fun AlbumDialog(albums: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to album", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    "Goes to Pictures/<album>, so it shows up as an album in your gallery app.",
                    color = TextLo,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(albums) { a ->
                        Text(
                            "📁  $a",
                            color = TextHi,
                            fontSize = 16.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(a) }
                                .padding(vertical = 11.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.replace("/", "").take(40) },
                    singleLine = true,
                    label = { Text("New album") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank(), onClick = { onPick(newName.trim()) }) {
                Text("Create & move")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
