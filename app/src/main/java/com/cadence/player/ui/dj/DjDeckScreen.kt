package com.cadence.player.ui.dj

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.player.MusicViewModel
import com.cadence.player.audio.Camelot
import com.cadence.player.audio.SectionType
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.audio.WaveData
import com.cadence.player.audio.WaveDetailStore
import com.cadence.player.data.Song
import com.cadence.player.playback.DjMath
import com.cadence.player.playback.ManualDj
import com.cadence.player.playback.ManualDj.Side
import com.cadence.player.ui.components.ArtImage
import com.cadence.player.ui.theme.LineIcons
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ------------------------------------------------------------------ Neon Club palette

private val Bg = Color(0xFF05050A)
private val PanelBg = Color(0xFF08080F)
private val PanelBorder = Color(0xFF22223A)
private val PadBg = Color(0xFF07070C)
private val PadBorder = Color(0xFF2A2A44)
private val Ink = Color(0xFFE6E6FF)
private val Dim = Color(0xFF8484A8)
private val Off = Color(0xFF1C1C2C)
private val Cyan = Color(0xFF22E5FF)
private val Magenta = Color(0xFFFF3DCB)
private val Lime = Color(0xFFB6FF3D)
private val Gold = Color(0xFFFFD23D)
private val Red = Color(0xFFFF4D6D)

/** Eight hot-cue colours (A–H). */
private val CueColors = listOf(
    Color(0xFF22E5FF), Color(0xFFFF3DCB), Color(0xFFB6FF3D), Color(0xFFFFD23D),
    Color(0xFFFF8A3D), Color(0xFF9D7BFF), Color(0xFF3DFFB0), Color(0xFFFF4D6D),
)
private val CueNames = listOf("A", "B", "C", "D", "E", "F", "G", "H")

/** rekordbox-style "3-band" waveform colours: blue lows, orange mids, white highs. */
private val Band3Low = Color(0xFF2F6BFF)
private val Band3Mid = Color(0xFFFF9A1F)
private val Band3High = Color(0xFFF4F4FF)

private val Mono = FontFamily.Monospace

private fun accent(side: Side) = if (side == Side.A) Cyan else Magenta

/**
 * How the scrolling waveforms are drawn: CLEAN is the Auto DJ look (white bands stacked lows in
 * the middle, mids and highs outside); 3BAND is the same shape in rekordbox colours.
 */
private enum class WaveMode(val label: String) { CLEAN("CLEAN"), BAND3("3BAND") }

/** The Auto DJ look: white bass, softer mids and highs. */
private val CleanWave = WaveColors(Color(0xFFEBEBF2), Color(0xFF85858E), Color(0xFF45454F), Bg)
private val Band3Wave = WaveColors(Band3Low, Band3Mid, Band3High, Bg)

/** Phrase colours for the overview strip (intro, groove, build, drop, breakdown, outro). */
private fun phraseColor(t: SectionType): Color = when (t) {
    SectionType.INTRO -> Color(0xFF3B82F6)
    SectionType.GROOVE -> Color(0xFF22C55E)
    SectionType.BUILD -> Color(0xFFF59E0B)
    SectionType.DROP -> Color(0xFFEF4444)
    SectionType.BREAKDOWN -> Color(0xFFA855F7)
    SectionType.OUTRO -> Color(0xFF64748B)
}

private fun phraseName(t: SectionType): String = when (t) {
    SectionType.INTRO -> "INTRO"
    SectionType.GROOVE -> "GROOVE"
    SectionType.BUILD -> "BUILD"
    SectionType.DROP -> "DROP"
    SectionType.BREAKDOWN -> "BREAK"
    SectionType.OUTRO -> "OUTRO"
}

/** Key colour on the Camelot wheel, so compatible keys look alike at a glance. */
private fun keyColor(keyIndex: Int): Color {
    val n = Camelot.number(keyIndex)
    val hue = ((n - 1) * 30f + 165f) % 360f
    val minor = keyIndex >= 12
    return Color.hsv(hue, if (minor) 0.7f else 0.5f, 1f)
}

/** Scales the 844×390 design to whatever landscape screen the phone has. */
@Immutable
private class Sc(val u: Float) {
    fun d(v: Number): Dp = (v.toFloat() * u).dp
    fun s(v: Number): TextUnit = (v.toFloat() * u).sp
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Full-screen, landscape two-deck DJ setup in the Neon Club style, laid out like a rekordbox
 * performance screen: deck info with key colours and phrase countdown, an enlarged waveform area
 * with both decks' beat grids stacked around a phase meter, 8 performance pads per deck
 * (hot cue, beat loop, beat jump, roll, key shift), a mixer with 3-band EQ, filter and stems,
 * Beat FX and a smart crossfader.
 */
@Composable
fun DjDeckScreen(vm: MusicViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val st by ManualDj.state.collectAsStateWithLifecycle()
    val analyses by vm.analyses.collectAsStateWithLifecycle()
    val waves by WaveDetailStore.waves.collectAsStateWithLifecycle()
    // The two playheads. Only what moves with them reads them, while drawing.
    val clockA = remember { PlayheadClock() }
    val clockB = remember { PlayheadClock() }
    LaunchedEffect(Unit) {
        while (true) withFrameNanos { now ->
            val s = ManualDj.state.value
            if (s.a.scratching) clockA.follow(now, ManualDj.positionMs(Side.A))
            else clockA.frame(now, ManualDj.positionMs(Side.A), s.a.playing, s.a.speed)
            if (s.b.scratching) clockB.follow(now, ManualDj.positionMs(Side.B))
            else clockB.frame(now, ManualDj.positionMs(Side.B), s.b.playing, s.b.speed)
        }
    }
    var loadFor by remember { mutableStateOf<Side?>(null) }
    var waveMode by remember { mutableStateOf(WaveMode.CLEAN) }

    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        ManualDj.open(context)
        onDispose {
            ManualDj.close()
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = previous
        }
    }
    BackHandler { onClose() }
    LaunchedEffect(st.a.songId, st.b.songId) {
        listOfNotNull(st.a.songId, st.b.songId).forEach {
            vm.requestAnalysis(it)
            WaveDetailStore.request(it)
        }
    }
    LaunchedEffect(st.note) {
        st.note?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            ManualDj.consumeNote()
        }
    }

    val aA = st.a.songId?.let { analyses[it] }
    val aB = st.b.songId?.let { analyses[it] }
    // Coarse waveform straight away, the detailed one as soon as it's ready.
    val waveA = remember(aA, waves[st.a.songId]) { waves[st.a.songId] ?: aA?.let { WaveData.coarse(it) } }
    val waveB = remember(aB, waves[st.b.songId]) { waves[st.b.songId] ?: aB?.let { WaveData.coarse(it) } }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF1B0B2E), Bg), radius = 1400f, center = Offset(1000f, 1600f)))
            .background(Bg.copy(alpha = 0.35f))
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        val u = min(maxWidth.value / 844f, maxHeight.value / 390f)
        val sc = remember(u) { Sc(u) }
        Column(
            Modifier.width(sc.d(844)).height(sc.d(390)).padding(sc.d(8)),
            verticalArrangement = Arrangement.spacedBy(sc.d(4)),
        ) {
            Header(
                sc, st.a, st.b, st.smartFader, st.sharpCurve, st.quantize, aA, aB, clockA, clockB, waveMode,
                onClose = onClose,
                onLoad = { loadFor = it },
                onWaveMode = { waveMode = if (waveMode == WaveMode.CLEAN) WaveMode.BAND3 else WaveMode.CLEAN },
            )
            WaveArea(sc, st.a, st.b, aA, aB, waveA, waveB, clockA, clockB, waveMode)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Deck(sc, Side.A, st.a, st.pitchRange, vm, clockA)
                Mixer(sc, st)
                Deck(sc, Side.B, st.b, st.pitchRange, vm, clockB)
            }
        }
    }

    loadFor?.let { side ->
        LoadSheet(vm, side, st, analyses, onDismiss = { loadFor = null })
    }
}

// ------------------------------------------------------------------ header (deck info)

@Composable
private fun Header(
    sc: Sc,
    a: ManualDj.Deck,
    b: ManualDj.Deck,
    smartFader: Boolean,
    sharpCurve: Boolean,
    quantize: Boolean,
    aA: TrackAnalysis?,
    aB: TrackAnalysis?,
    clockA: PlayheadClock,
    clockB: PlayheadClock,
    waveMode: WaveMode,
    onClose: () -> Unit,
    onLoad: (Side) -> Unit,
    onWaveMode: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(sc.d(26)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
        Box(
            Modifier.size(sc.d(26)).clip(CircleShape).border(1.dp, PadBorder, CircleShape).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Text("✕", color = Dim, fontSize = sc.s(11)) }
        DeckInfo(sc, Side.A, a, aA, b, aB, clockA, Modifier.weight(1f)) { onLoad(Side.A) }
        Column(Modifier.width(sc.d(180)), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
                Toggle(sc, "SMART", smartFader, Lime, sc.d(46)) { ManualDj.toggleSmartFader() }
                Toggle(sc, "CUT", sharpCurve, Gold, sc.d(32)) { ManualDj.setSharpCurve(!sharpCurve) }
                Toggle(sc, "QUANT", quantize, Cyan, sc.d(44)) { ManualDj.toggleQuantize() }
                Toggle(sc, waveMode.label, true, if (waveMode == WaveMode.BAND3) Band3Mid else Ink, sc.d(46), onWaveMode)
            }
        }
        DeckInfo(sc, Side.B, b, aB, a, aA, clockB, Modifier.weight(1f)) { onLoad(Side.B) }
    }
}

/**
 * One deck's info, like a rekordbox deck header: title and artist (tap to load), tempo,
 * key in its Camelot colour with a compatibility dot, a countdown to the next phrase and the
 * remaining time, which flashes red in the last 30 seconds.
 */
@Composable
private fun DeckInfo(
    sc: Sc,
    side: Side,
    d: ManualDj.Deck,
    a: TrackAnalysis?,
    other: ManualDj.Deck,
    otherA: TrackAnalysis?,
    clock: PlayheadClock,
    modifier: Modifier,
    onLoad: () -> Unit,
) {
    val right = side == Side.B
    val acc = accent(side)
    val title = @Composable {
        Row(
            Modifier.clip(RoundedCornerShape(sc.d(4))).clickable(onClick = onLoad).padding(horizontal = sc.d(2)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!right) DeckBadge(sc, side)
            if (!right) Spacer(Modifier.width(sc.d(6)))
            Column(horizontalAlignment = if (right) Alignment.End else Alignment.Start) {
                Text(
                    d.title.ifEmpty { "Tap to load a track" }, color = if (d.songId == null) Dim else Color.White,
                    fontSize = sc.s(11.5), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (d.songId == null) "Deck ${side.name}" else d.artist, color = Dim, fontSize = sc.s(9.5),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (right) Spacer(Modifier.width(sc.d(6)))
            if (right) DeckBadge(sc, side)
        }
    }
    val readout = @Composable {
        Column(horizontalAlignment = if (right) Alignment.Start else Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sc.d(4))) {
                if (right) KeyChip(sc, d, a, other, otherA)
                Text(a?.let { "%.1f".format(it.bpm * d.speed) } ?: "—", color = Color.White, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = sc.s(13))
                if (!right) KeyChip(sc, d, a, other, otherA)
            }
            CountdownText(sc, d.speed, a, clock, acc)
        }
    }
    val time = @Composable {
        Column(horizontalAlignment = if (right) Alignment.Start else Alignment.End) {
            ClockTexts(sc, d.durationMs, d.playing, clock)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
        if (!right) {
            Box(Modifier.weight(1f)) { title() }
            readout()
            time()
        } else {
            time()
            readout()
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { title() }
        }
    }
}

/** Tempo change and the countdown to the next phrase; redrawn once per beat, not once per frame. */
@Composable
private fun CountdownText(sc: Sc, speed: Float, a: TrackAnalysis?, clock: PlayheadClock, color: Color) {
    val count by remember(a, clock) { derivedStateOf { a?.let { countdown(it, clock.ms.toLong()) } } }
    val tempo = (speed - 1f) * 100f
    Text(
        "${if (tempo >= 0) "+" else ""}${"%.1f".format(tempo)}%" + (count?.let { "  ▸ $it" } ?: ""),
        color = color, fontFamily = Mono, fontSize = sc.s(8.5), maxLines = 1,
    )
}

/** Remaining and elapsed time; remaining flashes red in the last 30 seconds. */
@Composable
private fun ClockTexts(sc: Sc, durationMs: Long, playing: Boolean, clock: PlayheadClock) {
    val remaining by remember(durationMs, clock) {
        derivedStateOf { "-" + formatClock((durationMs - clock.ms.toLong()).coerceAtLeast(0L)) }
    }
    val elapsed by remember(clock) { derivedStateOf { formatClock(clock.ms.toLong().coerceAtLeast(0L)) } }
    val color by remember(durationMs, playing, clock) {
        derivedStateOf {
            val nearEnd = playing && durationMs > 0 && durationMs - clock.ms < 30_000
            if (!nearEnd) Color.White else if ((clock.ms / 500).toLong() % 2 == 0L) Red else Gold
        }
    }
    Text(remaining, color = color, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = sc.s(12))
    Text(elapsed, color = Dim, fontFamily = Mono, fontSize = sc.s(8.5))
}

@Composable
private fun DeckBadge(sc: Sc, side: Side) {
    Box(
        Modifier.size(sc.d(16)).clip(RoundedCornerShape(sc.d(3))).background(accent(side).copy(alpha = 0.18f))
            .border(1.dp, accent(side), RoundedCornerShape(sc.d(3))),
        contentAlignment = Alignment.Center,
    ) { Text(side.name, color = accent(side), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = sc.s(9)) }
}

/** Key in its Camelot colour, with a dot showing how well it mixes with the other deck. */
@Composable
private fun KeyChip(sc: Sc, d: ManualDj.Deck, a: TrackAnalysis?, other: ManualDj.Deck, otherA: TrackAnalysis?) {
    if (a == null) {
        Text("—", color = Dim, fontFamily = Mono, fontSize = sc.s(10))
        return
    }
    val key = ManualDj.shiftedKey(a.keyIndex, d.keyShift)
    val color = keyColor(key)
    val compat = otherA?.let { Camelot.compatibility(key, ManualDj.shiftedKey(it.keyIndex, other.keyShift)) }
    Row(
        Modifier.clip(RoundedCornerShape(sc.d(3))).background(color.copy(alpha = 0.16f))
            .border(1.dp, color, RoundedCornerShape(sc.d(3))).padding(horizontal = sc.d(4), vertical = sc.d(1)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            Camelot.code(key) + if (d.keyShift != 0) "${if (d.keyShift > 0) "+" else ""}${d.keyShift}" else "",
            color = color, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = sc.s(9),
        )
        if (compat != null) {
            Spacer(Modifier.width(sc.d(3)))
            Box(
                Modifier.size(sc.d(5)).clip(CircleShape).background(
                    when {
                        compat >= 0.85f -> Lime
                        compat >= 0.55f -> Gold
                        else -> Red
                    },
                ),
            )
        }
    }
}

/** Beats left until the next phrase, as bars.beats (CDJ beat countdown), e.g. "DROP 7.3". */
private fun countdown(a: TrackAnalysis, posMs: Long): String {
    val next = a.sections.firstOrNull { it.startMs > posMs + 30 }
    val target = next?.startMs ?: a.durationMs
    val name = next?.let { phraseName(it.type) } ?: "END"
    val beats = ((target - posMs) / a.beatMs).coerceAtLeast(0.0)
    val bars = (beats / 4).toInt()
    val beat = (beats % 4).toInt() + 1
    return "$name $bars.$beat"
}

private fun formatClock(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun Toggle(sc: Sc, label: String, on: Boolean, color: Color, width: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width, sc.d(16))
            .clip(RoundedCornerShape(sc.d(8)))
            .background(if (on) color.copy(alpha = 0.18f) else PadBg)
            .border(1.dp, if (on) color else PadBorder, RoundedCornerShape(sc.d(8)))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) color else Dim, fontSize = sc.s(8), fontWeight = FontWeight.Bold, letterSpacing = sc.s(0.6)) }
}

// ------------------------------------------------------------------ enlarged waveform area

/**
 * Both decks' waveforms stacked like rekordbox's enlarged waveform, on the same time scale so the
 * beat grids can be compared, with a phase meter between them and a phrase-coloured overview
 * outside each one. Pinch to zoom, double-tap to reset; drag a waveform to nudge (playing) or
 * scrub (paused); tap an overview to jump there.
 */
@Composable
private fun WaveArea(
    sc: Sc,
    a: ManualDj.Deck,
    b: ManualDj.Deck,
    aA: TrackAnalysis?,
    aB: TrackAnalysis?,
    waveA: WaveData?,
    waveB: WaveData?,
    clockA: PlayheadClock,
    clockB: PlayheadClock,
    mode: WaveMode,
) {
    var zoomMs by remember { mutableFloatStateOf(12000f) }
    val onZoom: (Float) -> Unit = { z -> zoomMs = (zoomMs / z).coerceIn(2500f, 32000f) }
    val onReset: () -> Unit = { zoomMs = 12000f }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(sc.d(4))).border(1.dp, PanelBorder, RoundedCornerShape(sc.d(4)))) {
        Overview(sc, Side.A, a, aA, clockA)
        ScrollWave(sc, Side.A, a, aA, waveA, clockA, zoomMs, mode, onZoom, onReset)
        PhaseMeter(sc, a, b, aA, aB, clockA, clockB)
        ScrollWave(sc, Side.B, b, aB, waveB, clockB, zoomMs, mode, onZoom, onReset)
        Overview(sc, Side.B, b, aB, clockB)
    }
}

@Composable
private fun ScrollWave(
    sc: Sc,
    side: Side,
    d: ManualDj.Deck,
    a: TrackAnalysis?,
    wave: WaveData?,
    clock: PlayheadClock,
    zoomMs: Float,
    mode: WaveMode,
    onZoom: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val renderer = remember { WaveRenderer() }
    val zoom by rememberUpdatedState(zoomMs)
    val zoomCb by rememberUpdatedState(onZoom)
    val resetCb by rememberUpdatedState(onReset)
    val acc = accent(side)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(sc.d(64))
            .graphicsLayer { clip = true }
            .background(Bg)
            .pointerInput(side) { detectTapGestures(onDoubleTap = { resetCb() }) }
            .pointerInput(side.name + "drag") {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    if (gestureZoom != 1f) zoomCb(gestureZoom)
                    if (pan.x != 0f && size.width > 0) {
                        // Dragging the waveform left moves the song forward, as on rekordbox.
                        ManualDj.dragWaveform(side, -pan.x / size.width * zoom)
                    }
                }
            },
    ) {
        drawScrollingWave(renderer, a, wave, clock.ms, d, zoomMs.toDouble(), acc, mode)
    }
}

private fun DrawScope.drawScrollingWave(
    renderer: WaveRenderer,
    a: TrackAnalysis?,
    wave: WaveData?,
    positionMs: Double,
    d: ManualDj.Deck,
    windowMs: Double,
    acc: Color,
    mode: WaveMode,
) {
    val w = size.width
    val h = size.height
    val mid = h / 2f
    if (a == null) {
        drawLine(Off, Offset(0f, mid), Offset(w, mid), 1f)
        drawRect(Color.White, Offset(w / 2f - 1f, 0f), Size(2f, h))
        return
    }
    val dur = a.durationMs.coerceAtLeast(1)
    val startMs = positionMs - windowMs / 2
    fun xOf(t: Double): Float = ((t - startMs) / windowMs * w).toFloat()

    // Intro / outro shading, as on the Auto DJ screen.
    if (a.introEndMs > 0) {
        val x1 = xOf(a.introEndMs.toDouble())
        if (x1 > 0) drawRect(Color.White.copy(alpha = 0.05f), Offset(0f, 0f), Size(x1.coerceAtMost(w), h))
    }
    if (a.outroStartMs < dur) {
        val x0 = xOf(a.outroStartMs.toDouble()).coerceAtLeast(0f)
        if (x0 < w) drawRect(Color.White.copy(alpha = 0.05f), Offset(x0, 0f), Size(w - x0, h))
    }
    // Waveform: lows in the middle, mids around them, highs on the outside.
    val clean = mode == WaveMode.CLEAN
    if (wave != null) renderer.draw(this, wave, positionMs, windowMs, if (clean) CleanWave else Band3Wave)
    // Loop region, tinted over the waveform.
    val ls = d.loopStartMs; val le = d.loopEndMs
    if (ls != null && le != null) {
        val x0 = xOf(ls.toDouble()); val x1 = xOf(le.toDouble())
        val loopColor = if (d.rolling) Gold else Lime
        drawRect(loopColor.copy(alpha = 0.2f), Offset(x0, 0f), Size(x1 - x0, h))
        drawRect(loopColor, Offset(x0, 0f), Size(1.5f, h)); drawRect(loopColor, Offset(x1, 0f), Size(1.5f, h))
    }
    // Beat grid: beats short, bars taller, 8-bar phrases full height (the Auto DJ grid).
    val beat = a.beatMs
    var k = Math.ceil((startMs - a.firstDownbeatMs) / beat).toLong()
    while (true) {
        val t = a.firstDownbeatMs + k * beat
        if (t > startMs + windowMs) break
        if (t >= 0) {
            val x = xOf(t)
            val beatInBar = ((k % 4) + 4) % 4
            val barIndex = Math.floorDiv(k, 4L)
            val phrase = beatInBar == 0L && ((barIndex % 8) + 8) % 8 == 0L
            val len = when {
                phrase -> h
                beatInBar == 0L -> h * 0.22f
                else -> h * 0.1f
            }
            val c = when {
                phrase -> Color.White.copy(alpha = 0.55f)
                beatInBar == 0L -> if (clean) Color.White.copy(alpha = 0.6f) else Red.copy(alpha = 0.85f)
                else -> Color.White.copy(alpha = 0.3f)
            }
            drawLine(c, Offset(x, 0f), Offset(x, len), 1f)
            if (!phrase) drawLine(c, Offset(x, h - len), Offset(x, h), 1f)
        }
        k++
    }
    // Hot cues as coloured flags.
    d.hotCues.forEachIndexed { i, c ->
        if (c != null) {
            val x = xOf(c.toDouble())
            if (x in -8f..w) {
                val col = CueColors[i % CueColors.size]
                drawRect(col, Offset(x, 0f), Size(1.5f, h))
                drawRect(col, Offset(x, 0f), Size(8f, 7f))
            }
        }
    }
    // Memory cue (CUE button point) as an orange triangle at the bottom.
    val cx = xOf(d.cueMs.toDouble())
    if (cx in 0f..w) {
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - 5f, h); lineTo(cx + 5f, h); lineTo(cx, h - 7f); close()
        }
        drawPath(path, Color(0xFFFF8A3D))
    }
    // Playhead, with small marks in the deck colour.
    drawRect(Color.White, Offset(w / 2f - 1f, 0f), Size(2f, h))
    drawRect(acc, Offset(w / 2f - 4f, 0f), Size(8f, 2.5f))
    drawRect(acc, Offset(w / 2f - 4f, h - 2.5f), Size(8f, 2.5f))
}

/** Whole track: mini waveform, phrases in colour, cues, loop, and the played part dimmed. Tap to jump. */
@Composable
private fun Overview(sc: Sc, side: Side, d: ManualDj.Deck, a: TrackAnalysis?, clock: PlayheadClock) {
    val currentD by rememberUpdatedState(d)
    val dur = (a?.durationMs ?: d.durationMs).coerceAtLeast(1L)
    // Moves in steps too small to see, so a four-minute song isn't redrawn on every frame.
    val played by remember(dur, clock) { derivedStateOf { (clock.ms / dur * 3000).toInt().coerceIn(0, 3000) / 3000f } }
    Box(
        Modifier
            .fillMaxWidth()
            .height(sc.d(7))
            .background(Color(0xFF0B0B14))
            .pointerInput(side) {
                detectTapGestures { o ->
                    val dd = currentD
                    if (dd.durationMs > 0) ManualDj.seek(side, (o.x / size.width * dd.durationMs).toLong())
                }
            },
    ) {
        // Still: drawn once, then reused.
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            val w = size.width
            val h = size.height
            val phraseH = h * 0.32f
            a?.sections?.forEach { s ->
                val x0 = s.startMs.toFloat() / dur * w
                val x1 = s.endMs.toFloat() / dur * w
                drawRect(phraseColor(s.type), Offset(x0, h - phraseH), Size(max(1f, x1 - x0), phraseH))
            }
            if (a != null) {
                val bins = a.wavePeak.size
                val step = max(1, bins / max(1, w.toInt()))
                var i = 0
                while (i < bins) {
                    val peak = (a.wavePeak[i].toInt() and 0xFF) / 255f
                    val bh = peak * (h - phraseH)
                    drawRect(Color.White.copy(alpha = 0.55f), Offset(i.toFloat() / bins * w, h - phraseH - bh), Size(max(1f, w / bins * step), bh))
                    i += step
                }
            }
        }
        // Moving: playhead, played part, loop and cues.
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            val w = size.width
            val h = size.height
            val ls = d.loopStartMs; val le = d.loopEndMs
            if (ls != null && le != null) {
                drawRect(Lime.copy(alpha = 0.5f), Offset(ls.toFloat() / dur * w, 0f), Size(max(2f, (le - ls).toFloat() / dur * w), h))
            }
            val x = played * w
            drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, 0f), Size(x, h))
            d.hotCues.forEachIndexed { idx, c ->
                if (c != null) drawRect(CueColors[idx % CueColors.size], Offset(c.toFloat() / dur * w, 0f), Size(2f, h))
            }
            drawRect(Color.White, Offset(x - 1f, 0f), Size(2f, h))
        }
    }
}

/**
 * Phase meter between the two waveforms: each deck's position in the bar on its own side, and in
 * the middle how far deck B's beats are from deck A's (green when they line up).
 */
@Composable
private fun PhaseMeter(
    sc: Sc,
    a: ManualDj.Deck,
    b: ManualDj.Deck,
    aA: TrackAnalysis?,
    aB: TrackAnalysis?,
    clockA: PlayheadClock,
    clockB: PlayheadClock,
) {
    Canvas(Modifier.fillMaxWidth().height(sc.d(7)).graphicsLayer { }.background(Color(0xFF09090F))) {
        val posA = clockA.ms.toLong()
        val posB = clockB.ms.toLong()
        val w = size.width
        val h = size.height
        val segW = w * 0.06f
        val gap = 3f
        fun barCells(track: TrackAnalysis?, pos: Long, x0: Float, color: Color) {
            val beatInBar = track?.let { (((Math.floor(it.beatAt(pos)).toLong() % 4) + 4) % 4).toInt() } ?: -1
            for (i in 0 until 4) {
                drawRect(if (i == beatInBar) color else Off, Offset(x0 + i * (segW + gap), h * 0.2f), Size(segW, h * 0.6f))
            }
        }
        barCells(aA, posA, 4f, Cyan)
        barCells(aB, posB, w - 4f - 4 * segW - 3 * gap, Magenta)
        // Offset gauge in the middle (±½ beat).
        val gw = w * 0.36f
        val gx = (w - gw) / 2f
        drawRect(Off, Offset(gx, h * 0.35f), Size(gw, h * 0.3f))
        drawRect(Color.White.copy(alpha = 0.6f), Offset(w / 2f - 0.75f, 0f), Size(1.5f, h))
        if (aA != null && aB != null && a.playing && b.playing) {
            val ratio = DjMath.beatRatio(aA.bpm.toDouble() * a.speed, aB.bpm.toDouble() * b.speed, tolerance = 0.2) ?: 1.0
            // Positive: deck B is ahead of deck A.
            val diff = -DjMath.phaseError(aB.beatAt(posB) * ratio, aA.beatAt(posA))
            val color = when {
                abs(diff) < 0.04 -> Lime
                abs(diff) < 0.15 -> Gold
                else -> Red
            }
            val mx = w / 2f + (diff * 2).toFloat() * gw / 2f
            drawRect(color, Offset(min(w / 2f, mx), h * 0.35f), Size(abs(mx - w / 2f).coerceAtLeast(2f), h * 0.3f))
            drawRect(color, Offset(mx - 2f, 0f), Size(4f, h))
        }
    }
}

// ------------------------------------------------------------------ deck

@Composable
private fun Deck(sc: Sc, side: Side, d: ManualDj.Deck, pitchRange: Int, vm: MusicViewModel, clock: PlayheadClock) {
    val acc = accent(side)
    val pitch = @Composable { PitchColumn(sc, side, d.pitch, d.synced, pitchRange) }
    val center = @Composable {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(sc.d(6))) {
            Jog(side, d, vm, clock, sc.d(146))
            Row(horizontalArrangement = Arrangement.spacedBy(sc.d(8)), verticalAlignment = Alignment.CenterVertically) {
                Toggle(sc, "VINYL", d.vinyl, acc, sc.d(44)) { ManualDj.toggleVinyl(side) }
                RoundButton(sc, sc.d(36), Gold, { ManualDj.cue(side) }) {
                    Text("CUE", color = Gold, fontSize = sc.s(9.5), fontWeight = FontWeight.Bold)
                }
                RoundButton(sc, sc.d(36), Lime, { ManualDj.togglePlay(side) }) {
                    Icon(if (d.playing) LineIcons.Pause else LineIcons.Play, "Play or pause", tint = Lime, modifier = Modifier.size(sc.d(18)))
                }
            }
        }
    }
    val pads = @Composable { PadColumn(sc, side, d, acc) }
    Row(horizontalArrangement = Arrangement.spacedBy(sc.d(6)), verticalAlignment = Alignment.Top) {
        if (side == Side.A) { pitch(); center(); pads() } else { pads(); center(); pitch() }
    }
}

@Composable
private fun RoundButton(sc: Sc, size: Dp, color: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(PadBg)
            .border(1.5.dp, color, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The part of the jog wheel that is the record; outside it is the rim, which nudges. */
private const val PLATTER = 0.84f

@Composable
private fun Jog(side: Side, d: ManualDj.Deck, vm: MusicViewModel, clock: PlayheadClock, size: Dp) {
    val acc = accent(side)
    val dur = d.durationMs
    // Quarter-degree steps: smooth to the eye, but the ring isn't redrawn on every frame.
    val sweep by remember(dur, clock) {
        derivedStateOf { if (dur > 0) (clock.ms / dur * 1440).toInt().coerceIn(0, 1440) / 4f else 0f }
    }
    val flash by remember(dur, d.playing, clock) {
        derivedStateOf { d.playing && dur > 0 && dur - clock.ms in 0.0..30_000.0 && (clock.ms / 500).toLong() % 2 == 0L }
    }
    // One turn every 1.8 s, like a record at 33⅓ rpm. Read in the layer, so nothing is redrawn.
    fun angle() = (clock.ms % 1800.0 / 1800.0 * 360.0).toFloat()
    var touching by remember { mutableStateOf(false) }
    val song = d.songId?.let { vm.songById(it) }
    Box(
        Modifier
            .size(size)
            .pointerInput(side) {
                fun angleOf(o: Offset) = Math.toDegrees(atan2((o.y - this.size.height / 2f).toDouble(), (o.x - this.size.width / 2f).toDouble())).toFloat()
                awaitEachGesture {
                    // React on contact, not after a drag has been recognised: a record stops when touched.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val radius = this.size.width / 2f
                    val middle = Offset(radius, this.size.height / 2f)
                    val fromCentre = (down.position - middle).getDistance() / radius
                    val scratching = fromCentre < PLATTER && ManualDj.scratchStart(side)
                    // Touch times and the sound engine's clock can differ; measure how far once.
                    val offsetNs = System.nanoTime() - SystemClock.uptimeMillis() * 1_000_000L
                    touching = true
                    var last = angleOf(down.position)
                    fun turnTo(o: Offset, timeMs: Long) {
                        // Right at the centre a tiny move is a huge angle: ignore it.
                        if ((o - middle).getDistance() < radius * 0.1f) return
                        val now = angleOf(o)
                        var delta = now - last
                        if (delta > 180f) delta -= 360f
                        if (delta < -180f) delta += 360f
                        last = now
                        if (scratching) ManualDj.scratchMove(side, delta, timeMs * 1_000_000L + offsetNs) else ManualDj.jog(side, delta)
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            // Phones report several finger positions per screen refresh; use them all.
                            change.historical.forEach { turnTo(it.position, it.uptimeMillis) }
                            turnTo(change.position, change.uptimeMillis)
                            change.consume()
                        }
                    } finally {
                        touching = false
                        if (scratching) ManualDj.scratchEnd(side)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Rim and platter: drawn once (and when touched).
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            val r = this.size.minDimension / 2f
            val c = center
            drawCircle(Color(0xFF0B0B14), r, c)
            for (i in 0 until 72) {
                val t = Math.toRadians(i * 5.0)
                val r0 = r * 0.89f; val r1 = r * 0.945f
                drawLine(Color(0xFF262640), Offset(c.x + r0 * sin(t).toFloat(), c.y - r0 * cos(t).toFloat()), Offset(c.x + r1 * sin(t).toFloat(), c.y - r1 * cos(t).toFloat()), 1f)
            }
            // Platter (brighter while touched).
            drawCircle(if (touching) Color(0xFF14142A) else Color(0xFF08080F), r * 0.82f, c)
            drawCircle(acc.copy(alpha = if (touching) 0.5f else 0.18f), r * 0.82f, c, style = Stroke(1.5f))
        }
        // Position ring with a neon glow (red flashes in the last 30 seconds), loop, cue and hot cues.
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            val r = this.size.minDimension / 2f
            val c = center
            val ringR = r * 0.955f
            val tl = Offset(c.x - ringR, c.y - ringR)
            val sz = Size(ringR * 2, ringR * 2)
            val ringColor = if (flash) Red else acc
            drawArc(ringColor.copy(alpha = 0.22f), -90f, sweep, false, tl, sz, style = Stroke(r * 0.07f, cap = StrokeCap.Round))
            drawArc(ringColor, -90f, sweep, false, tl, sz, style = Stroke(r * 0.025f, cap = StrokeCap.Round))
            if (dur > 0) {
                val ls = d.loopStartMs; val le = d.loopEndMs
                if (ls != null && le != null) {
                    val a0 = ls.toFloat() / dur * 360f - 90f
                    val loopSweep = ((le - ls).toFloat() / dur * 360f).coerceAtLeast(3f)
                    drawArc(if (d.rolling) Gold else Lime, a0, loopSweep, false, tl, sz, style = Stroke(r * 0.07f, cap = StrokeCap.Butt))
                }
                // Memory cue (CUE button) as an orange tick.
                val cueT = Math.toRadians(d.cueMs.toDouble() / dur * 360.0)
                drawLine(
                    Color(0xFFFF8A3D),
                    Offset(c.x + r * 0.86f * sin(cueT).toFloat(), c.y - r * 0.86f * cos(cueT).toFloat()),
                    Offset(c.x + r * sin(cueT).toFloat(), c.y - r * cos(cueT).toFloat()),
                    r * 0.035f,
                )
                d.hotCues.forEachIndexed { i, cue ->
                    if (cue != null) {
                        val ct = Math.toRadians(cue.toDouble() / dur * 360.0)
                        drawCircle(CueColors[i % CueColors.size], r * 0.035f, Offset(c.x + ringR * sin(ct).toFloat(), c.y - ringR * cos(ct).toFloat()))
                    }
                }
            }
        }
        // Marker and album art: turned by the graphics chip, not redrawn.
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle() }) {
            val r = this.size.minDimension / 2f
            drawLine(acc, Offset(center.x, center.y - r * 0.36f), Offset(center.x, center.y - r * 0.8f), r * 0.03f, cap = StrokeCap.Round)
        }
        ArtImage(
            song?.art,
            Modifier.size(size * 0.32f).graphicsLayer { rotationZ = angle() }.clip(CircleShape),
            CircleShape,
            iconSize = size * 0.12f,
        )
    }
}

@Composable
private fun PitchColumn(sc: Sc, side: Side, pitch: Float, synced: Boolean, pitchRange: Int) {
    val acc = accent(side)
    val pct = pitch * pitchRange
    Column(Modifier.width(sc.d(30)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(sc.d(3))) {
        Text("PITCH", color = Dim, fontSize = sc.s(8), letterSpacing = sc.s(0.8))
        VFader(
            sc, sc.d(28), sc.d(124), (pitch + 1f) / 2f, capColor = Cyan.takeIf { synced } ?: Ink, center = true,
            onChange = { ManualDj.setPitch(side, it * 2f - 1f) }, onReset = { ManualDj.setPitch(side, 0f) },
        )
        Text("${if (pct >= 0) "+" else ""}${"%.1f".format(pct)}%", color = acc, fontFamily = Mono, fontSize = sc.s(9))
        SmallKey(sc, "±$pitchRange", false, sc.d(30)) { ManualDj.setPitchRange(if (pitchRange == 8) 16 else if (pitchRange == 16) 4 else 8) }
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(2))) {
            SmallKey(sc, "♭", false, sc.d(14)) { ManualDj.shiftKey(side, -1) }
            SmallKey(sc, "♯", false, sc.d(14)) { ManualDj.shiftKey(side, 1) }
        }
    }
}

@Composable
private fun SmallKey(sc: Sc, label: String, on: Boolean, width: Dp = sc.d(32), color: Color = Ink, onClick: () -> Unit) {
    Box(
        Modifier.size(width, sc.d(16)).clip(RoundedCornerShape(sc.d(4))).background(if (on) color.copy(alpha = 0.2f) else PadBg)
            .border(1.dp, if (on) color else PadBorder, RoundedCornerShape(sc.d(4))).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) color else Ink, fontSize = sc.s(9), fontWeight = FontWeight.Bold) }
}

/** Performance pad modes, as on rekordbox: hot cue, beat loop, beat jump, roll and key shift. */
private enum class PadMode(val label: String) { CUE("CUE"), LOOP("LOOP"), JUMP("JUMP"), ROLL("ROLL"), KEY("KEY") }

private val LoopSizes = listOf(0.25f, 0.5f, 1f, 2f, 4f, 8f, 16f, 32f)
private val RollSizes = listOf(1f / 16f, 1f / 8f, 0.25f, 0.5f, 1f, 2f, 4f, 8f)
private val JumpSizes = listOf(-1, 1, -4, 4, -16, 16, -32, 32)
private val KeySteps = listOf(-3, -2, -1, 0, 1, 2, 3)

private fun beatLabel(b: Float): String = when {
    b >= 1f -> b.toInt().toString()
    b == 0.5f -> "½"
    b == 0.25f -> "¼"
    else -> "1/${(1f / b).toInt()}"
}

@Composable
private fun PadColumn(sc: Sc, side: Side, d: ManualDj.Deck, acc: Color) {
    var mode by remember { mutableStateOf(PadMode.CUE) }
    val w = 136
    Column(Modifier.width(sc.d(w)), verticalArrangement = Arrangement.spacedBy(sc.d(3))) {
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
            PadButton(sc, "SYNC", sc.d(43), sc.d(20), if (d.synced) acc else null, acc, onTap = { ManualDj.sync(side) })
            PadButton(
                sc, "KEY", sc.d(43), sc.d(20), if (d.keySynced || d.keyShift != 0) Gold else null, Gold,
                onTap = { ManualDj.toggleKeySync(side) }, onLong = { ManualDj.resetKey(side) },
            )
            PadButton(sc, "SLIP", sc.d(44), sc.d(20), if (d.slip) Gold else null, Gold, onTap = { ManualDj.toggleSlip(side) })
        }
        // Pad mode tabs.
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(2.5))) {
            PadMode.entries.forEach { m ->
                Box(
                    Modifier.size(sc.d(25.2), sc.d(14)).clip(RoundedCornerShape(sc.d(4)))
                        .background(if (m == mode) acc else PadBg)
                        .border(1.dp, if (m == mode) acc else PadBorder, RoundedCornerShape(sc.d(4)))
                        .clickable { mode = m },
                    contentAlignment = Alignment.Center,
                ) { Text(m.label, color = if (m == mode) Bg else Dim, fontSize = sc.s(7), fontWeight = FontWeight.Bold, maxLines = 1) }
            }
        }
        // 8 pads: 2 columns × 4 rows.
        val padW = sc.d((w - 4) / 2)
        val padH = sc.d(26)
        Column(verticalArrangement = Arrangement.spacedBy(sc.d(3))) {
            for (row in 0..3) {
                Row(horizontalArrangement = Arrangement.spacedBy(sc.d(4))) {
                    for (col in 0..1) {
                        val i = row * 2 + col
                        Pad(sc, side, d, mode, i, padW, padH, acc)
                    }
                }
            }
        }
        // CDJ-style auto loop: ½ · LOOP n · ×2 (tap the middle again to exit).
        val looping = d.loopStartMs != null && !d.rolling
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
            PadButton(sc, "½", sc.d(30), sc.d(20), null, Ink, onTap = { ManualDj.scaleAutoLoop(side, 0.5f) })
            PadButton(
                sc, "LOOP ${beatLabel(if (looping) d.loopBeats else d.autoLoopBeats)}", sc.d(70), sc.d(20),
                if (looping) Lime else null, Lime, onTap = { ManualDj.toggleAutoLoop(side) },
            )
            PadButton(sc, "×2", sc.d(30), sc.d(20), null, Ink, onTap = { ManualDj.scaleAutoLoop(side, 2f) })
        }
    }
}

@Composable
private fun Pad(sc: Sc, side: Side, d: ManualDj.Deck, mode: PadMode, i: Int, w: Dp, h: Dp, acc: Color) {
    when (mode) {
        PadMode.CUE -> {
            val set = d.hotCues.getOrNull(i) != null
            val color = CueColors[i % CueColors.size]
            PadButton(
                sc, CueNames[i], w, h, if (set) color else null, color,
                sub = if (set) d.cueLabels.getOrNull(i) else null,
                onPress = { ManualDj.hotCue(side, i) }, onRelease = { ManualDj.hotCueRelease(side) },
                onLong = { ManualDj.clearHotCue(side, i) },
            )
        }
        PadMode.LOOP -> {
            val beats = LoopSizes[i]
            val on = !d.rolling && d.loopStartMs != null && d.loopBeats == beats
            PadButton(
                sc, beatLabel(beats), w, h, if (on) Lime else null, Lime, sub = if (i == 0) "BEATS" else null,
                onTap = { if (on) ManualDj.clearLoop(side) else ManualDj.loop(side, beats) },
            )
        }
        PadMode.JUMP -> {
            val beats = JumpSizes[i]
            PadButton(
                sc, if (beats > 0) "$beats ▶" else "◀ ${-beats}", w, h, null, acc,
                onTap = { ManualDj.beatJump(side, beats) },
            )
        }
        PadMode.ROLL -> {
            val beats = RollSizes[i]
            PadButton(
                sc, beatLabel(beats), w, h, if (d.rolling && d.loopBeats == beats) Gold else null, Gold,
                onPress = { ManualDj.rollStart(side, beats) }, onRelease = { ManualDj.rollEnd(side) },
            )
        }
        PadMode.KEY -> {
            if (i < KeySteps.size) {
                val n = KeySteps[i]
                PadButton(
                    sc, if (n == 0) "ORIG" else if (n > 0) "+$n" else "$n", w, h,
                    if (d.keyShift == n && !d.keySynced) Gold else null, Gold,
                    onTap = { ManualDj.setKeyShift(side, n) },
                )
            } else {
                PadButton(
                    sc, "MATCH", w, h, if (d.keySynced) Gold else null, Gold,
                    onTap = { ManualDj.toggleKeySync(side) },
                )
            }
        }
    }
}

/** A neon pad: lit when [lit] is set; supports tap, press-and-hold (with release) and long-press. */
@Composable
private fun PadButton(
    sc: Sc,
    label: String,
    width: Dp,
    height: Dp,
    lit: Color?,
    color: Color,
    sub: String? = null,
    onTap: (() -> Unit)? = null,
    onPress: (() -> Unit)? = null,
    onRelease: (() -> Unit)? = null,
    onLong: (() -> Unit)? = null,
) {
    var pressed by remember { mutableStateOf(false) }
    val tap by rememberUpdatedState(onTap)
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val long by rememberUpdatedState(onLong)
    val active = lit != null || pressed
    val shape = RoundedCornerShape(sc.d(5))
    Box(
        Modifier
            .size(width, height)
            .clip(shape)
            .background(if (active) (lit ?: color).copy(alpha = if (pressed) 0.38f else 0.2f) else PadBg)
            .border(1.dp, if (active) (lit ?: color) else PadBorder, shape)
            .pointerInput(label) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        press?.invoke()
                        tryAwaitRelease()
                        pressed = false
                        release?.invoke()
                    },
                    onTap = { tap?.invoke() },
                    onLongPress = long?.let { { _: Offset -> it() } },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                label, color = if (active) (lit ?: color) else Ink, fontSize = sc.s(if (sub != null) 9 else 10),
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1,
            )
            if (sub != null) {
                Text(sub, color = (lit ?: color).copy(alpha = 0.85f), fontSize = sc.s(6), fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

// ------------------------------------------------------------------ mixer

@Composable
private fun Mixer(sc: Sc, st: ManualDj.State) {
    Column(
        Modifier
            .width(sc.d(180))
            .clip(RoundedCornerShape(sc.d(10)))
            .background(PanelBg)
            .border(1.dp, PanelBorder, RoundedCornerShape(sc.d(10)))
            .padding(horizontal = sc.d(5), vertical = sc.d(5)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(sc.d(4)),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(4))) {
            Channel(sc, Side.A, st.a)
            Channel(sc, Side.B, st.b)
        }
        // Beat FX: echo per channel, a beat length and a depth knob.
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3)), verticalAlignment = Alignment.CenterVertically) {
            PadButton(sc, "ECHO A", sc.d(42), sc.d(20), if (st.a.echo) Cyan else null, Cyan, onTap = { ManualDj.toggleEcho(Side.A) })
            val beats = listOf(0.25f, 0.5f, 0.75f, 1f)
            val label = mapOf(0.25f to "¼", 0.5f to "½", 0.75f to "¾", 1f to "1").getValue(st.echoBeats.takeIf { it in beats } ?: 0.5f)
            PadButton(sc, "$label BEAT", sc.d(42), sc.d(20), null, Ink, onTap = {
                ManualDj.setEchoBeats(beats[(beats.indexOf(st.echoBeats).coerceAtLeast(0) + 1) % beats.size])
            })
            DepthKnob(sc, st.fxDepth)
            PadButton(sc, "ECHO B", sc.d(42), sc.d(20), if (st.b.echo) Magenta else null, Magenta, onTap = { ManualDj.toggleEcho(Side.B) })
        }
        HFader(sc, sc.d(166), sc.d(24), st.crossfader, onChange = { ManualDj.setCrossfader(it) }, onReset = { ManualDj.setCrossfader(0.5f) })
    }
}

/** Beat FX depth: drag up and down. */
@Composable
private fun DepthKnob(sc: Sc, value: Float) {
    val current by rememberUpdatedState(value)
    var dragValue by remember { mutableFloatStateOf(value) }
    Canvas(
        Modifier
            .size(sc.d(20))
            .pointerInput("depth") {
                detectVerticalDragGestures(
                    onDragStart = { dragValue = current },
                    onVerticalDrag = { ch, dy ->
                        ch.consume()
                        dragValue = (dragValue - dy / (size.height * 4f)).coerceIn(0f, 1f)
                        ManualDj.setFxDepth(dragValue)
                    },
                )
            },
    ) {
        val r = size.minDimension / 2f
        val tl = Offset(center.x - r * 0.9f, center.y - r * 0.9f)
        val sz = Size(r * 1.8f, r * 1.8f)
        drawArc(Color(0xFF1A1A2A), 135f, 270f, false, tl, sz, style = Stroke(r * 0.14f, cap = StrokeCap.Round))
        drawArc(Gold, 135f, 270f * value, false, tl, sz, style = Stroke(r * 0.14f, cap = StrokeCap.Round))
        drawCircle(Color(0xFF0C0C16), r * 0.6f, center)
        val t = Math.toRadians((135f + 270f * value).toDouble())
        drawLine(
            Color.White,
            Offset(center.x + r * 0.15f * cos(t).toFloat(), center.y + r * 0.15f * sin(t).toFloat()),
            Offset(center.x + r * 0.55f * cos(t).toFloat(), center.y + r * 0.55f * sin(t).toFloat()),
            r * 0.12f, cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun Channel(sc: Sc, side: Side, d: ManualDj.Deck) {
    val acc = accent(side)
    val knobs = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(sc.d(1))) {
            Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
                Knob(sc, d.eqHigh, "HI", acc, sc.d(24)) { ManualDj.setEq(side, 0, it) }
                Knob(sc, d.eqMid, "MID", acc, sc.d(24)) { ManualDj.setEq(side, 1, it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
                Knob(sc, d.eqLow, "LOW", acc, sc.d(24)) { ManualDj.setEq(side, 2, it) }
                Knob(sc, d.filter, "CFX", acc, sc.d(24)) { ManualDj.setEq(side, 3, it) }
            }
        }
    }
    val fader = @Composable {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
            if (side == Side.B) VFader(sc, sc.d(20), sc.d(96), d.volume, capColor = Ink, center = false, onChange = { ManualDj.setVolume(side, it) }, onReset = { ManualDj.setVolume(side, 1f) })
            Meter(sc, d.level, acc, sc.d(92))
            if (side == Side.A) VFader(sc, sc.d(20), sc.d(96), d.volume, capColor = Ink, center = false, onChange = { ManualDj.setVolume(side, it) }, onReset = { ManualDj.setVolume(side, 1f) })
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(sc.d(3))) {
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
            PadButton(sc, "INST", sc.d(38), sc.d(15), if (d.stem == 1) acc else null, acc, onTap = { ManualDj.setStem(side, 1) })
            PadButton(sc, "VOX", sc.d(38), sc.d(15), if (d.stem == 2) acc else null, acc, onTap = { ManualDj.setStem(side, 2) })
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
            if (side == Side.A) { knobs(); fader() } else { fader(); knobs() }
        }
    }
}

@Composable
private fun Knob(sc: Sc, value: Float, label: String, acc: Color, knobSize: Dp? = null, onChange: (Float) -> Unit) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    var dragValue by remember { mutableFloatStateOf(value) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier
                .size(knobSize ?: sc.d(30))
                .pointerInput(label) {
                    detectTapGestures(onDoubleTap = { change(0.5f) })
                }
                .pointerInput(label + "drag") {
                    detectVerticalDragGestures(
                        onDragStart = { dragValue = current },
                        onVerticalDrag = { ch, dy ->
                            ch.consume()
                            dragValue = (dragValue - dy / (size.height * 4f)).coerceIn(0f, 1f)
                            // Snap to the centre detent.
                            change(if (abs(dragValue - 0.5f) < 0.025f) 0.5f else dragValue)
                        },
                    )
                },
        ) {
            val r = size.minDimension / 2f
            val tl = Offset(center.x - r * 0.9f, center.y - r * 0.9f)
            val sz = Size(r * 1.8f, r * 1.8f)
            drawArc(Color(0xFF1A1A2A), 135f, 270f, false, tl, sz, style = Stroke(r * 0.1f, cap = StrokeCap.Round))
            val a = 135f + 270f * value
            if (abs(value - 0.5f) > 0.01f) {
                val start = if (value < 0.5f) a else 270f
                drawArc(acc, start, abs(a - 270f), false, tl, sz, style = Stroke(r * 0.1f, cap = StrokeCap.Round))
            }
            drawCircle(Color(0xFF0C0C16), r * 0.66f, center)
            drawCircle(Color(0xFF2E2E4A), r * 0.66f, center, style = Stroke(1f))
            val t = Math.toRadians(a.toDouble())
            drawLine(
                Color.White,
                Offset(center.x + r * 0.2f * cos(t).toFloat(), center.y + r * 0.2f * sin(t).toFloat()),
                Offset(center.x + r * 0.58f * cos(t).toFloat(), center.y + r * 0.58f * sin(t).toFloat()),
                r * 0.1f, cap = StrokeCap.Round,
            )
        }
        Text(label, color = Dim, fontSize = sc.s(7), letterSpacing = sc.s(0.6))
    }
}

@Composable
private fun VFader(sc: Sc, width: Dp, height: Dp, value: Float, capColor: Color, center: Boolean, onChange: (Float) -> Unit, onReset: () -> Unit) {
    val change by rememberUpdatedState(onChange)
    val reset by rememberUpdatedState(onReset)
    Canvas(
        Modifier
            .size(width, height)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset() }) }
            .pointerInput("drag") {
                val capH = 18.dp.toPx()
                fun valueAt(y: Float) = (1f - (y - capH / 2f) / (size.height - capH)).coerceIn(0f, 1f)
                detectDragGestures(
                    onDragStart = { o -> change(valueAt(o.y)) },
                    onDrag = { ch, _ -> ch.consume(); change(valueAt(ch.position.y)) },
                )
            },
    ) {
        val capH = 18.dp.toPx()
        val top = capH / 2f; val bot = size.height - capH / 2f
        val cx = size.width / 2f
        for (i in 0..10) {
            val y = top + i * (bot - top) / 10f
            val lw = if (i == 0 || i == 5 || i == 10) 6f else 3.5f
            drawLine(Color(0xFF2A2A44), Offset(cx - 6f - lw, y), Offset(cx - 6f, y), 1f)
            drawLine(Color(0xFF2A2A44), Offset(cx + 6f, y), Offset(cx + 6f + lw, y), 1f)
        }
        drawRoundRect(Color(0xFF11111C), Offset(cx - 2.5f, top), Size(5f, bot - top), androidx.compose.ui.geometry.CornerRadius(2.5f))
        val y = top + (1f - value) * (bot - top)
        if (center && abs(value - 0.5f) > 0.005f) {
            val mid = (top + bot) / 2f
            drawRect(capColor.copy(alpha = 0.5f), Offset(cx - 1.5f, min(mid, y)), Size(3f, abs(mid - y)))
        }
        val cw = size.width - 4f
        drawRoundRect(capColor, Offset(cx - cw / 2f, y - capH / 2f), Size(cw, capH), androidx.compose.ui.geometry.CornerRadius(4f))
        drawLine(Bg, Offset(cx - cw / 2f + 3f, y), Offset(cx + cw / 2f - 3f, y), 2f)
    }
}

@Composable
private fun HFader(sc: Sc, width: Dp, height: Dp, value: Float, onChange: (Float) -> Unit, onReset: () -> Unit) {
    val change by rememberUpdatedState(onChange)
    val reset by rememberUpdatedState(onReset)
    Canvas(
        Modifier
            .size(width, height)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset() }) }
            .pointerInput("drag") {
                val capW = 24.dp.toPx()
                fun valueAt(x: Float) = ((x - capW / 2f) / (size.width - capW)).coerceIn(0f, 1f)
                detectDragGestures(
                    onDragStart = { o -> change(valueAt(o.x)) },
                    onDrag = { ch, _ -> ch.consume(); change(valueAt(ch.position.x)) },
                )
            },
    ) {
        val capW = 24.dp.toPx()
        val l = capW / 2f; val r = size.width - capW / 2f
        val cy = size.height / 2f
        for (i in 0..10) {
            val x = l + i * (r - l) / 10f
            drawLine(Color(0xFF2A2A44), Offset(x, cy + 6f), Offset(x, cy + if (i % 5 == 0) 12f else 9f), 1f)
        }
        drawRoundRect(Color(0xFF11111C), Offset(l, cy - 2.5f), Size(r - l, 5f), androidx.compose.ui.geometry.CornerRadius(2.5f))
        drawRoundRect(Magenta.copy(alpha = 0.55f), Offset(l, cy - 2.5f), Size(r - l, 5f), androidx.compose.ui.geometry.CornerRadius(2.5f), style = Stroke(1f))
        val x = l + value * (r - l)
        drawRoundRect(Color.White, Offset(x - capW / 2f, 2f), Size(capW, size.height - 4f), androidx.compose.ui.geometry.CornerRadius(4f))
        drawLine(Bg, Offset(x, 5f), Offset(x, size.height - 5f), 2f)
    }
}

@Composable
private fun Meter(sc: Sc, level: Float, acc: Color, height: Dp? = null) {
    Canvas(Modifier.size(sc.d(5), height ?: sc.d(120))) {
        val segs = 14
        val gap = 1.5f
        val h = (size.height - gap * (segs - 1)) / segs
        val lit = (level * segs).toInt()
        for (i in 0 until segs) {
            val y = size.height - (i + 1) * h - i * gap
            val c = when {
                i >= lit -> Color(0xFF161624)
                i < segs * 0.65 -> acc
                i < segs * 0.88 -> Magenta
                else -> Color.White
            }
            drawRect(c, Offset(0f, y), Size(size.width, h))
        }
    }
}

// ------------------------------------------------------------------ loading tracks

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoadSheet(
    vm: MusicViewModel,
    side: Side,
    st: ManualDj.State,
    analyses: Map<Long, TrackAnalysis>,
    onDismiss: () -> Unit,
) {
    val library by vm.library.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf(true) }
    val other = if (side == Side.A) st.b else st.a
    val otherA = other.songId?.let { analyses[it] }
    val acc = accent(side)

    // Track suggestions: songs whose key and tempo mix well with what's playing on the other deck.
    fun score(s: Song): Float? {
        val a = analyses[s.id] ?: return null
        val o = otherA ?: return null
        val key = Camelot.compatibility(a.keyIndex, ManualDj.shiftedKey(o.keyIndex, other.keyShift))
        val ratio = Camelot.tempoRatio(a.bpm, o.bpm * other.speed)
        val tempo = (1f - abs(ratio - 1f) / 0.08f).coerceIn(0f, 1f)
        return key * 0.6f + tempo * 0.4f
    }

    val list = remember(library, query, matches, analyses, otherA) {
        val q = query.trim().lowercase()
        val base = library.songs.filter { q.isEmpty() || it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) }
        if (matches && otherA != null) {
            base.mapNotNull { s -> score(s)?.let { s to it } }.sortedByDescending { it.second }.take(80).map { it.first }
        } else {
            base.sortedBy { it.title.lowercase() }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PanelBg,
        contentColor = Ink,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Load deck ${side.name}", color = acc, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                if (otherA != null) {
                    Toggle(Sc(1f), "MATCHES", matches, Lime, 72.dp) { matches = true }
                    Toggle(Sc(1f), "ALL", !matches, Ink, 44.dp) { matches = false }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search songs or artists", color = Dim) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = acc, unfocusedBorderColor = PadBorder, cursorColor = acc,
                    focusedTextColor = Ink, unfocusedTextColor = Ink,
                ),
            )
            if (matches && otherA != null) {
                Text(
                    "Best matches for deck ${if (side == Side.A) "B" else "A"} (${"%.1f".format(otherA.bpm * other.speed)} BPM · ${Camelot.code(ManualDj.shiftedKey(otherA.keyIndex, other.keyShift))}). Only analysed songs are listed.",
                    color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().height(260.dp)) {
                items(list, key = { it.id }) { s ->
                    val a = analyses[s.id]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                ManualDj.load(side, s)
                                vm.requestAnalysis(s.id)
                                onDismiss()
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArtImage(s.art, Modifier.size(40.dp), RoundedCornerShape(4.dp), iconSize = 16.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.title, color = Ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.artist, color = Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (a != null) {
                            val compat = otherA?.let { Camelot.compatibility(a.keyIndex, ManualDj.shiftedKey(it.keyIndex, other.keyShift)) }
                            Text(
                                "${"%.0f".format(a.bpm)} · ${a.camelot}",
                                color = when {
                                    compat == null -> Dim
                                    compat >= 0.85f -> Lime
                                    compat >= 0.55f -> Gold
                                    else -> Dim
                                },
                                fontFamily = Mono, fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
