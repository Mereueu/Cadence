package com.cadence.player.ui.glow

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.cadence.player.MusicViewModel
import com.cadence.player.audio.Camelot
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.data.Song
import com.cadence.player.playback.AutoDj
import com.cadence.player.ui.LocalActions
import com.cadence.player.ui.Route
import com.cadence.player.ui.Tab
import com.cadence.player.ui.components.ArtImage
import com.cadence.player.ui.components.formatDuration
import com.cadence.player.ui.custom.Gesture
import com.cadence.player.ui.custom.GestureAction
import com.cadence.player.ui.custom.UiStore
import com.cadence.player.ui.theme.LineIcons
import kotlin.math.abs

/** Lets the mini player's cover grow into the big one. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalCoverMotion = compositionLocalOf<SharedTransitionScope?> { null }
val LocalCoverScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedCover(): Modifier {
    val motion = LocalCoverMotion.current ?: return this
    val scope = LocalCoverScope.current ?: return this
    return with(motion) { this@sharedCover.sharedElement(rememberSharedContentState("cover"), scope) }
}

/** The Afterglow player: the cover, its glow, and the song's own waveform as the seek bar. */
@Composable
fun GlowPlayer(vm: MusicViewModel, song: Song, onClose: () -> Unit) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val sleepEndsAt by vm.sleepTimerEndsAt.collectAsStateWithLifecycle()
    val analyses by vm.analyses.collectAsStateWithLifecycle()
    val ui by UiStore.config.collectAsStateWithLifecycle()
    val dj by vm.djForScreens.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val haptics = LocalHapticFeedback.current
    val accent = MaterialTheme.colorScheme.primary
    val analysis = analyses[song.id]
    LaunchedEffect(song.id) { vm.requestAnalysis(song.id) }
    val favorite = song.id in favorites
    val duration = state.durationMs.takeIf { it > 0 } ?: song.duration

    fun toggleFavorite() {
        vm.toggleFavorite(song.id)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        actions.showMessage(if (favorite) "Removed from favorites" else "Added to favorites")
    }

    fun gesture(g: Gesture) {
        when (ui.gestures[g] ?: GestureAction.NONE) {
            GestureAction.NONE -> if (g == Gesture.SWIPE_DOWN) onClose()
            GestureAction.NEXT -> vm.player.next()
            GestureAction.PREVIOUS -> vm.player.previous()
            GestureAction.PLAY_PAUSE -> vm.player.togglePlayPause()
            GestureAction.FAVORITE -> toggleFavorite()
            GestureAction.QUEUE -> actions.selectTab(Tab.QUEUE)
            GestureAction.SONG_MENU -> actions.openSongMenu(song, null)
            GestureAction.VISUALIZER -> actions.openVisualizer()
            GestureAction.MIX_NOW -> AutoDj.mixNow()
            GestureAction.SEEK_FWD -> vm.player.seekBy(30_000)
            GestureAction.SEEK_BACK -> vm.player.seekBy(-10_000)
            GestureAction.SHUFFLE -> vm.player.toggleShuffle()
        }
    }
    val onGesture by rememberUpdatedState(::gesture)

    Box(Modifier.fillMaxSize().background(Glow.Night)) {
        GlowBackdrop(
            song.art,
            Brush.verticalGradient(0f to Glow.Night.copy(alpha = 0.30f), 0.48f to Glow.Night.copy(alpha = 0.40f), 1f to Glow.Night.copy(alpha = 0.82f)),
            Modifier.fillMaxSize(),
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { onGesture(Gesture.DOUBLE_TAP) },
                        onLongPress = { onGesture(Gesture.LONG_PRESS) },
                    )
                }
                .pointerInput(Unit) {
                    var total = Offset.Zero
                    val far = 64.dp.toPx()
                    detectDragGestures(
                        onDragStart = { total = Offset.Zero },
                        onDragEnd = {
                            val (dx, dy) = total
                            when {
                                abs(dx) > abs(dy) && dx < -far -> onGesture(Gesture.SWIPE_LEFT)
                                abs(dx) > abs(dy) && dx > far -> onGesture(Gesture.SWIPE_RIGHT)
                                abs(dy) > abs(dx) && dy < -far -> onGesture(Gesture.SWIPE_UP)
                                abs(dy) > abs(dx) && dy > far -> onGesture(Gesture.SWIPE_DOWN)
                            }
                        },
                    ) { change, amount ->
                        change.consume()
                        total += amount
                    }
                },
        ) {
            // Everything except the cover needs about 440 dp; the cover takes what is left.
            val art = min(maxWidth - 56.dp, maxHeight - 440.dp).coerceIn(96.dp, 460.dp)
            Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlowIcon(LineIcons.Down, "Close player", offset = (-10).dp) { onClose() }
                    Text(
                        if (dj.config.enabled) "Auto DJ is on" else "Now playing",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    GlowIcon(LineIcons.MoreHorizontal, "More options", offset = 10.dp) { actions.openSongMenu(song, null) }
                }
                Spacer(Modifier.weight(0.6f))
                val lift by animateFloatAsState(if (state.isPlaying) 1f else 0.94f, label = "cover")
                ArtImage(
                    song.art,
                    Modifier.sharedCover().size(art).graphicsLayer { scaleX = lift; scaleY = lift },
                    RoundedCornerShape(28.dp),
                    iconSize = 96.dp,
                )
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(song.title, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            song.artist,
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp),
                            color = Glow.Soft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp).clickable { actions.navigate(Route.ArtistDetail(song.artist)) },
                        )
                    }
                    GlowIcon(if (favorite) LineIcons.HeartFilled else LineIcons.Heart, if (favorite) "Remove from favorites" else "Add to favorites", if (favorite) accent else Color.White, 28.dp, 10.dp) { toggleFavorite() }
                }
                Spacer(Modifier.height(16.dp))
                GlowSeek(vm, analysis, duration)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    GlowIcon(LineIcons.Shuffle, if (state.shuffle) "Shuffle is on" else "Shuffle is off", if (state.shuffle) accent else Color.White, offset = (-10).dp) { vm.player.toggleShuffle() }
                    GlowIcon(LineIcons.PreviousFilled, "Previous song", size = 32.dp, box = 56.dp) { vm.player.previous() }
                    Box(
                        Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.player.togglePlayPause()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (state.isPlaying) LineIcons.PauseFilled else LineIcons.PlayFilled,
                            if (state.isPlaying) "Pause" else "Play",
                            tint = Glow.Night,
                            modifier = Modifier.size(36.dp),
                        )
                        if (state.isBuffering) CircularProgressIndicator(Modifier.size(80.dp), color = accent, strokeWidth = 2.dp)
                    }
                    GlowIcon(LineIcons.NextFilled, "Next song", size = 32.dp, box = 56.dp) { vm.player.next() }
                    GlowIcon(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) LineIcons.RepeatOne else LineIcons.Repeat,
                        when (state.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeating this song"; Player.REPEAT_MODE_ALL -> "Repeating the queue"; else -> "Repeat is off" },
                        if (state.repeatMode != Player.REPEAT_MODE_OFF) accent else Color.White,
                        offset = 10.dp,
                    ) { vm.player.cycleRepeat() }
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 14.dp).height(64.dp).clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.13f)),
                ) {
                    GlowTool(LineIcons.Lyrics, "Lyrics") { actions.navigate(Route.Lyrics) }
                    GlowTool(LineIcons.Equalizer, "EQ") { actions.navigate(Route.Equalizer) }
                    GlowTool(LineIcons.Visualizer, "Visuals") { actions.openVisualizer() }
                    GlowTool(LineIcons.Sleep, "Timer", sleepEndsAt != null) { actions.openSleepTimer() }
                    GlowTool(LineIcons.Queue, "Queue") { actions.selectTab(Tab.QUEUE) }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.GlowTool(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    val tint = if (on) MaterialTheme.colorScheme.primary else Color.White
    Column(
        Modifier.weight(1f).fillMaxHeight().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

@Composable
internal fun GlowIcon(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    size: Dp = 24.dp,
    offset: Dp = 0.dp,
    box: Dp = 48.dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier.graphicsLayer { translationX = offset.toPx() }.size(box).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(size)) }
}

/** The song's waveform as a seek bar: tap or drag anywhere on it. Only the drawing follows the music. */
@Composable
private fun GlowSeek(vm: MusicViewModel, analysis: TrackAnalysis?, duration: Long) {
    val position = vm.player.position.collectAsStateWithLifecycle()
    var scrub by remember { mutableStateOf<Float?>(null) }
    val accent = MaterialTheme.colorScheme.primary
    val haptics = LocalHapticFeedback.current
    val length by rememberUpdatedState(duration)
    val bars = remember(analysis) { waveBars(analysis) }
    val seconds by remember { derivedStateOf { (scrub?.let { (it * length).toLong() } ?: position.value) / 1000 } }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .semantics { contentDescription = "Song position, ${formatDuration(seconds * 1000)} of ${formatDuration(length)}" }
            .pointerInput(Unit) { detectTapGestures { o -> vm.player.seekTo((o.x / size.width * length).toLong().coerceIn(0L, length)) } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o ->
                        scrub = (o.x / size.width).coerceIn(0f, 1f)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onDragEnd = {
                        scrub?.let { vm.player.seekTo((it * length).toLong()) }
                        scrub = null
                    },
                    onDragCancel = { scrub = null },
                ) { change, _ ->
                    change.consume()
                    scrub = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
    ) {
        val done = scrub ?: if (length > 0) (position.value.toFloat() / length).coerceIn(0f, 1f) else 0f
        val step = size.width / bars.size
        val w = step * 0.5f
        val x0 = done * size.width
        for (i in bars.indices) {
            val h = (3.dp.toPx() + bars[i] * (size.height - 3.dp.toPx())).coerceAtMost(size.height)
            val x = i * step + (step - w) / 2
            val at = Offset(x, (size.height - h) / 2)
            val r = CornerRadius(w / 2)
            // The bar being played fills up from the left.
            val part = ((x0 - i * step) / step).coerceIn(0f, 1f)
            if (part < 1f) drawRoundRect(Color.White.copy(alpha = 0.36f), at, Size(w, h), r)
            if (part > 0f) drawRoundRect(accent.copy(alpha = part), at, Size(w, h), r)
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        val style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum", fontSize = 14.sp)
        Text(formatDuration(seconds * 1000), style = style)
        if (analysis != null) Text("${Math.round(analysis.bpm)} BPM, key ${Camelot.code(analysis.keyIndex)}", style = style, color = Glow.Soft)
        Text(formatDuration(duration), style = style)
    }
}

private const val BARS = 56

private fun waveBars(a: TrackAnalysis?): FloatArray {
    if (a == null || a.wavePeak.isEmpty()) return FloatArray(BARS) { 0.12f }
    val n = a.wavePeak.size
    val raw = FloatArray(BARS) { i ->
        var sum = 0f
        val from = i * n / BARS
        val to = ((i + 1) * n / BARS).coerceAtLeast(from + 1)
        for (k in from until to) sum += (a.wavePeak[k].toInt() and 0xFF) / 255f
        sum / (to - from)
    }
    val top = raw.max().coerceAtLeast(0.01f)
    val low = raw.min()
    // Spread the difference between quiet and loud parts so the song's shape is visible.
    return FloatArray(BARS) { (0.10f + 0.90f * ((raw[it] - low * 0.7f) / (top - low * 0.7f)).coerceIn(0f, 1f)) }
}

/** The bar above the tabs. Its cover grows into the player. */
@Composable
fun MiniPlayer(vm: MusicViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val song = vm.currentSong.collectAsStateWithLifecycle().value
    val radio = vm.currentRadio.collectAsStateWithLifecycle().value
    val position = vm.player.position.collectAsStateWithLifecycle()
    val accent = MaterialTheme.colorScheme.primary
    val title = song?.title ?: radio?.name ?: return
    val subtitle = song?.artist ?: state.streamTitle ?: "Radio"
    val open by rememberUpdatedState(onOpen)
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .height(68.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Glow.Bar)
            .pointerInput(Unit) {
                var dy = 0f
                var dx = 0f
                detectDragGestures(
                    onDragStart = { dy = 0f; dx = 0f },
                    onDragEnd = {
                        when {
                            dy < -30.dp.toPx() && -dy > abs(dx) -> open()
                            dx < -50.dp.toPx() -> vm.player.next()
                            dx > 50.dp.toPx() -> vm.player.previous()
                        }
                    },
                ) { change, d -> change.consume(); dy += d.y; dx += d.x }
            }
            .clickable(onClick = onOpen),
    ) {
        Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(song?.art, Modifier.sharedCover().size(50.dp), RoundedCornerShape(14.dp), placeholderIcon = if (song == null) LineIcons.Radio else LineIcons.NowPlaying)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp), color = Color(0xFFC3CEDF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GlowIcon(if (state.isPlaying) LineIcons.PauseFilled else LineIcons.PlayFilled, if (state.isPlaying) "Pause" else "Play", size = 26.dp) { vm.player.togglePlayPause() }
            if (song != null) GlowIcon(LineIcons.NextFilled, "Next song", size = 24.dp, box = 44.dp) { vm.player.next() }
        }
        if (song != null) {
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp).height(3.dp)) {
                val length = state.durationMs.takeIf { it > 0 } ?: song.duration
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color.White.copy(alpha = 0.20f), cornerRadius = r)
                if (length > 0) drawRoundRect(accent, size = Size(size.width * (position.value.toFloat() / length).coerceIn(0f, 1f), size.height), cornerRadius = r)
            }
        }
    }
}
