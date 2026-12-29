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
import com.cadence.player.R
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.withStyle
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
import com.cadence.player.ui.visualizer.SmallMilk
import com.cadence.player.ui.visualizer.SmallMilkView
import com.cadence.player.ui.visualizer.rememberSmallMilk
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ------------------------------------------------------------------ palette

private val Bg = Color(0xFF131415)
private val WaveBg = Color(0xFF08090A)
private val PanelBg = Color(0xFF202325)
private val PadBorder = Color(0xFF44494D)
private val PadBg = Color(0xFF2A2D30)
private val Key = Color(0xFF2A2D30)
private val KeyEdge = Color(0xFF44494D)
private val RowBg = Color(0xFF1D2022)
private val Cap = Color(0xFF9BA2A6)
private val Ink = Color(0xFFF1F3F4)
private val Soft = Color(0xFFC4CACD)
private val Dim = Color(0xFFA0A7AB)
private val Off = Color(0xFF2A2E31)
/** Deck A and deck B. */
private val Blue = Color(0xFF23A9FF)
private val Green = Color(0xFF8CEB1F)
private val Lime = Green
private val Gold = Color(0xFFF0B95A)
private val Amber = Color(0xFFD9A441)
private val Red = Color(0xFFFF5A5F)
private val RecordRed = Color(0xFFD9303A)
private val Sans = FontFamily(Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold), Font(R.font.barlow_bold, FontWeight.Bold))

/** Eight hot-cue colours (A–H). */
private val CueColors = listOf(
    Color(0xFF22E5FF), Color(0xFFFF3DCB), Color(0xFFB6FF3D), Color(0xFFFFD23D),
    Color(0xFFFF8A3D), Color(0xFF9D7BFF), Color(0xFF3DFFB0), Color(0xFFFF4D6D),
)
private val CueNames = listOf("A", "B", "C", "D", "E", "F", "G", "H")

/** Tall, narrow figures for times and deck letters. */
private val Mono = FontFamily(Font(R.font.barlow_condensed_bold, FontWeight.Bold))

private fun accent(side: Side) = if (side == Side.A) Blue else Green

/** Colours of the moving waveforms. The shape is always bass inside, treble outside. */
private enum class WaveMode(val label: String, val colors: WaveColors) {
    COLOUR("colour", WaveColors(Color(0xFFE5325F), Color(0xFFF0A02A), Color(0xFF8FD13A), WaveBg)),
    BAND3("blue", WaveColors(Color(0xFF2F6BFF), Color(0xFFFF9A1F), Color(0xFFF4F4FF), WaveBg)),
    CLEAN("white", WaveColors(Color(0xFFEBEBF2), Color(0xFF85858E), Color(0xFF45454F), WaveBg)),
}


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

// ------------------------------------------------------------------ header (deck info)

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

/** What is open below the decks. */
private enum class Panel(val label: String) {
    SONGS("Songs"), CUES("Hot cues"), LOOPS("Loops"), ROLLS("Rolls"), JUMP("Jump"), FX("FX"), KEY("Key")
}

/**
 * Full-screen, landscape two-deck DJ setup: both moving waveforms on top, two big platters with
 * EQ, tempo and volume beside them, PLAY and CUE always in reach, and tabs that open the song
 * list, hot cues, loops, effects and keys while the waveforms keep running.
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
    val milk = rememberSmallMilk()
    var searchFor by remember { mutableStateOf<Side?>(null) }
    var waveMode by remember { mutableStateOf(WaveMode.COLOUR) }
    var panel by remember { mutableStateOf<Panel?>(null) }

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
    BackHandler { if (panel != null) panel = null else onClose() }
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
        Modifier.fillMaxSize().background(Bg).pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        val u = min(maxWidth.value / 844f, maxHeight.value / 390f)
        val sc = remember(u) { Sc(u) }
        CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, color = Ink)) {
            Column(Modifier.width(sc.d(844)).height(sc.d(390)).padding(horizontal = sc.d(10), vertical = sc.d(3))) {
                Row(Modifier.fillMaxWidth().height(sc.d(35)), horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
                    DeckBar(sc, Side.A, st.a, aA, st.b, aB, clockA, Modifier.weight(1f)) { panel = Panel.SONGS }
                    DeckBar(sc, Side.B, st.b, aB, st.a, aA, clockB, Modifier.weight(1f)) { panel = Panel.SONGS }
                }
                Spacer(Modifier.height(sc.d(3)))
                Waves(sc, st.a, st.b, aA, aB, waveA, waveB, clockA, clockB, waveMode)
                Spacer(Modifier.height(sc.d(2)))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
                    Box(Modifier.weight(1f)) { Overview(sc, Side.A, st.a, aA, clockA) }
                    Box(Modifier.weight(1f)) { Overview(sc, Side.B, st.b, aB, clockB) }
                }
                Spacer(Modifier.height(sc.d(3)))
                if (panel == null) {
                    Row(Modifier.fillMaxWidth().height(sc.d(174)), horizontalArrangement = Arrangement.SpaceBetween) {
                        DeckZone(sc, Side.A, st.a, aA, st.pitchRange, vm, clockA)
                        Middle(sc, st, aA, aB, clockA, clockB, milk)
                        DeckZone(sc, Side.B, st.b, aB, st.pitchRange, vm, clockB)
                    }
                    Spacer(Modifier.height(sc.d(4)))
                }
                Row(Modifier.fillMaxWidth().height(sc.d(42)), horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
                    Transport(sc, Side.A, st.a, st.quantize, Modifier.weight(1f))
                    Transport(sc, Side.B, st.b, st.quantize, Modifier.weight(1f))
                }
                Spacer(Modifier.height(sc.d(4)))
                Row(
                    Modifier.fillMaxWidth().height(sc.d(34)).clip(RoundedCornerShape(sc.d(4))).background(PanelBg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Panel.entries.forEach { p ->
                        val on = p == panel
                        Box(
                            Modifier.width(sc.d(72)).fillMaxHeight().clip(RoundedCornerShape(sc.d(4))).background(if (on) Ink else Color.Transparent)
                                .clickable { panel = if (on) null else p },
                            contentAlignment = Alignment.Center,
                        ) { Text(p.label, color = if (on) Bg else Soft, fontSize = sc.s(13.5), maxLines = 1) }
                    }
                    Spacer(Modifier.weight(1f))
                    RecordKey(sc, st.recordingSec)
                    if (panel != null) {
                        HFader(sc, sc.d(220), sc.d(34), st.crossfader, onChange = { ManualDj.setCrossfader(it) }, onReset = { ManualDj.setCrossfader(0.5f) })
                        Spacer(Modifier.width(sc.d(8)))
                    } else {
                        TextKey(sc, "Waves: ${waveMode.label}") { waveMode = WaveMode.entries[(waveMode.ordinal + 1) % WaveMode.entries.size] }
                        TextKey(sc, "Close decks", onClose)
                    }
                }
                panel?.let { open ->
                    Spacer(Modifier.height(sc.d(4)))
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        when (open) {
                            Panel.SONGS -> SongPanel(sc, vm, st, analyses) { searchFor = it }
                            Panel.FX -> Row(horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
                                FxPanel(sc, Side.A, st.a, st, Modifier.weight(1f)); FxPanel(sc, Side.B, st.b, st, Modifier.weight(1f))
                            }
                            else -> Row(horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
                                val mode = when (open) { Panel.CUES -> PadMode.CUE; Panel.LOOPS -> PadMode.LOOP; Panel.ROLLS -> PadMode.ROLL; Panel.JUMP -> PadMode.JUMP; else -> PadMode.KEY }
                                PadGrid(sc, Side.A, st.a, mode, Modifier.weight(1f)); PadGrid(sc, Side.B, st.b, mode, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }

    searchFor?.let { side ->
        LoadSheet(vm, side, st, analyses, onDismiss = { searchFor = null })
    }
}

/** Records the mix. While it runs, the key shows how long the recording is. */
@Composable
private fun RecordKey(sc: Sc, seconds: Int?) {
    val on = seconds != null
    Row(
        Modifier.height(sc.d(28)).clip(RoundedCornerShape(sc.d(14))).background(if (on) RecordRed else Key)
            .semantics { contentDescription = if (on) "Stop recording and save the mix" else "Record the mix" }
            .clickable { ManualDj.toggleRecording() }.padding(horizontal = sc.d(11)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sc.d(6)),
    ) {
        Box(Modifier.size(sc.d(10)).clip(if (on) RoundedCornerShape(sc.d(2)) else CircleShape).background(if (on) Color.White else RecordRed))
        Text(if (seconds == null) "REC" else formatClock(seconds * 1000L), color = if (on) Color.White else Ink, fontWeight = FontWeight.Bold, fontSize = sc.s(13), maxLines = 1)
    }
}

@Composable
private fun TextKey(sc: Sc, label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(sc.d(4))).clickable(onClick = onClick).padding(horizontal = sc.d(12)), contentAlignment = Alignment.Center) {
        Text(label, fontSize = sc.s(13.5), maxLines = 1)
    }
}

// ------------------------------------------------------------------ deck bar

/** One deck's song: title, key, the countdown to the next part and the time left. Tap to pick a song. */
@Composable
private fun DeckBar(
    sc: Sc, side: Side, d: ManualDj.Deck, a: TrackAnalysis?, other: ManualDj.Deck, otherA: TrackAnalysis?,
    clock: PlayheadClock, modifier: Modifier, onLoad: () -> Unit,
) {
    val acc = accent(side)
    Row(
        modifier.fillMaxHeight().clip(RoundedCornerShape(sc.d(4))).background(Color(0xFF1A1C1E)).border(1.5.dp, acc, RoundedCornerShape(sc.d(4)))
            .clickable(onClick = onLoad).padding(horizontal = sc.d(9)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sc.d(8)),
    ) {
        Text(side.name, color = acc, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = sc.s(22))
        Text(
            buildAnnotatedString {
                if (d.songId == null) append("Tap to choose a song") else {
                    append(d.title)
                    withStyle(SpanStyle(color = Soft, fontWeight = FontWeight.Medium)) { append("  " + d.artist) }
                }
            },
            fontSize = sc.s(14.5), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        val count by remember(a, clock) { derivedStateOf { a?.let { countdown(it, clock.ms.toLong()) } } }
        count?.let { Text(it, color = acc, fontSize = sc.s(12), maxLines = 1) }
        if (a != null) {
            val key = ManualDj.shiftedKey(a.keyIndex, d.keyShift)
            val fits = otherA == null || Camelot.compatibility(key, ManualDj.shiftedKey(otherA.keyIndex, other.keyShift)) >= 0.55f
            Text(
                Camelot.code(key) + if (d.keyShift != 0) " ${if (d.keyShift > 0) "+" else ""}${d.keyShift}" else "",
                color = Color(0xFF17130A), fontWeight = FontWeight.Bold, fontSize = sc.s(14), maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(sc.d(3))).background(if (fits) Amber else Red).padding(horizontal = sc.d(8), vertical = sc.d(3)),
            )
        }
        val left by remember(d.durationMs, clock) { derivedStateOf { "-" + formatClock((d.durationMs - clock.ms.toLong()).coerceAtLeast(0L)) } }
        val warn by remember(d.durationMs, d.playing, clock) {
            derivedStateOf { d.playing && d.durationMs > 0 && d.durationMs - clock.ms < 30_000 && (clock.ms / 500).toLong() % 2 == 0L }
        }
        Text(left, color = if (warn) Red else Ink, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = sc.s(23), maxLines = 1)
    }
}

/** Both moving waveforms on one time scale, with a thin gauge between them showing how the beats line up. */
@Composable
private fun Waves(
    sc: Sc, a: ManualDj.Deck, b: ManualDj.Deck, aA: TrackAnalysis?, aB: TrackAnalysis?, waveA: WaveData?, waveB: WaveData?,
    clockA: PlayheadClock, clockB: PlayheadClock, mode: WaveMode,
) {
    var zoomMs by remember { mutableFloatStateOf(9000f) }
    val onZoom: (Float) -> Unit = { z -> zoomMs = (zoomMs / z).coerceIn(2500f, 32000f) }
    val onReset: () -> Unit = { zoomMs = 9000f }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(sc.d(3)))) {
        ScrollWave(sc, Side.A, a, aA, waveA, clockA, zoomMs, mode, onZoom, onReset)
        PhaseMeter(sc, a, b, aA, aB, clockA, clockB)
        ScrollWave(sc, Side.B, b, aB, waveB, clockB, zoomMs, mode, onZoom, onReset)
    }
}

// ------------------------------------------------------------------ deck

@Composable
private fun DeckZone(sc: Sc, side: Side, d: ManualDj.Deck, a: TrackAnalysis?, pitchRange: Int, vm: MusicViewModel, clock: PlayheadClock) {
    val acc = accent(side)
    val eq = @Composable {
        Column(Modifier.width(sc.d(42)).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
            Knob(sc, d.eqHigh, "High", Color(0xFF6FA8FF), sc.d(40)) { ManualDj.setEq(side, 0, it) }
            Knob(sc, d.eqMid, "Mid", Color(0xFF62DE8F), sc.d(40)) { ManualDj.setEq(side, 1, it) }
            Knob(sc, d.eqLow, "Low", Color(0xFFFF6B6B), sc.d(40)) { ManualDj.setEq(side, 2, it) }
        }
    }
    val pitch = @Composable {
        Column(Modifier.width(sc.d(50)).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
            val pct = d.pitch * pitchRange
            Text("${if (pct > 0.04f) "+" else ""}${"%.1f".format(pct)}%", fontSize = sc.s(12), maxLines = 1)
            VFader(
                sc, sc.d(44), sc.d(110), (d.pitch + 1f) / 2f, if (d.synced) acc else Cap, center = true, fill = acc,
                onChange = { ManualDj.setPitch(side, it * 2f - 1f) }, onReset = { ManualDj.setPitch(side, 0f) },
            )
            Text(a?.let { "%.1f".format(it.bpm * d.speed) } ?: "–", color = acc, fontWeight = FontWeight.Bold, fontSize = sc.s(15.5), maxLines = 1)
            Text(
                "±$pitchRange%", color = Soft, fontSize = sc.s(11.5),
                modifier = Modifier.clip(RoundedCornerShape(sc.d(4))).background(Key).clickable { ManualDj.setPitchRange(if (pitchRange == 8) 16 else if (pitchRange == 16) 4 else 8) }
                    .padding(horizontal = sc.d(8), vertical = sc.d(3)),
            )
        }
    }
    val volume = @Composable {
        Column(Modifier.width(sc.d(48)).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(sc.d(48), sc.d(28)).clip(RoundedCornerShape(sc.d(14))).background(if (d.vinyl) acc else Key).clickable { ManualDj.toggleVinyl(side) },
                contentAlignment = Alignment.Center,
            ) { Text("VINYL", color = if (d.vinyl) Bg else Soft, fontWeight = FontWeight.Bold, fontSize = sc.s(12)) }
            VFader(
                sc, sc.d(42), sc.d(122), d.volume, Cap, center = false, fill = acc,
                onChange = { ManualDj.setVolume(side, it) }, onReset = { ManualDj.setVolume(side, 1f) },
            )
            Text("Volume", color = Soft, fontSize = sc.s(11.5), maxLines = 1)
        }
    }
    val jog = @Composable { Jog(side, d, vm, clock, sc.d(174)) }
    Row(horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
        if (side == Side.A) { eq(); pitch(); jog(); volume() } else { volume(); jog(); pitch(); eq() }
    }
}

/** Between the decks: the MilkDrop visuals, how the crossfader behaves, and the crossfader. */
@Composable
private fun Middle(sc: Sc, st: ManualDj.State, aA: TrackAnalysis?, aB: TrackAnalysis?, clockA: PlayheadClock, clockB: PlayheadClock, milk: SmallMilk) {
    Column(Modifier.width(sc.d(132)).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
        SmallMilkView(milk, Modifier.fillMaxWidth().height(sc.d(66)).clip(RoundedCornerShape(sc.d(4)))) { Sunset(st, aA, aB, clockA, clockB) }
        OutlineKey(sc, "Smart fade", st.smartFader, Color(0xFF6CD8E8)) { ManualDj.toggleSmartFader() }
        OutlineKey(sc, "Fast cut", st.sharpCurve, Color(0xFFA48BE8)) { ManualDj.setSharpCurve(!st.sharpCurve) }
        HFader(sc, sc.d(132), sc.d(38), st.crossfader, onChange = { ManualDj.setCrossfader(it) }, onReset = { ManualDj.setCrossfader(0.5f) })
    }
}

/** A simple drawing on the beat, for phones that can't show MilkDrop. */
@Composable
private fun Sunset(st: ManualDj.State, aA: TrackAnalysis?, aB: TrackAnalysis?, clockA: PlayheadClock, clockB: PlayheadClock) {
    val showA = st.a.level >= st.b.level
    Canvas(Modifier.fillMaxSize().background(Color(0xFF0B0720))) {
            val clock = if (showA) clockA else clockB
            val an = if (showA) aA else aB
            val on = if (showA) st.a.level else st.b.level
            val beat = an?.beatAt(clock.ms.toLong()) ?: 0.0
            val kick = if (on > 0f) Math.exp(-DjMath.frac(beat) * 4.0).toFloat() * on.coerceIn(0f, 1f) else 0f
            val horizon = size.height * 0.68f
            val c = Offset(size.width / 2f, horizon - size.height * 0.12f)
            drawCircle(Color(0xFFFF7A4D).copy(alpha = 0.18f + 0.3f * kick), size.height * (0.36f + 0.12f * kick), c)
            drawCircle(Color(0xFFFF7A4D), size.height * (0.27f + 0.05f * kick), c)
            drawRect(Color(0xFF1A0B3A), Offset(0f, horizon), Size(size.width, size.height - horizon))
            val line = Color(0xFFD43CC8).copy(alpha = 0.55f + 0.45f * kick)
            for (i in -8..8) drawLine(line, Offset(size.width / 2f + i * size.width * 0.05f, horizon), Offset(size.width / 2f + i * size.width * 0.19f, size.height), 1.5f)
            for (i in 0..3) {
                val t = ((i + DjMath.frac(beat)) / 4.0).toFloat()
                val y = horizon + t * t * (size.height - horizon)
                drawLine(line, Offset(0f, y), Offset(size.width, y), 1.5f)
            }
        }
}

@Composable
private fun OutlineKey(sc: Sc, label: String, on: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(sc.d(28)).clip(RoundedCornerShape(sc.d(4))).background(if (on) color else Color.Transparent)
            .border(1.5.dp, color, RoundedCornerShape(sc.d(4))).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) Bg else color, fontSize = sc.s(13)) }
}

/** Loop size, quantize, SYNC, CUE and PLAY. Always on screen. */
@Composable
private fun Transport(sc: Sc, side: Side, d: ManualDj.Deck, quantize: Boolean, modifier: Modifier) {
    val acc = accent(side)
    val looping = d.loopStartMs != null && !d.rolling
    val name = "deck ${side.name}"
    val loop = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(sc.d(3))) {
            MainKey(sc, "½", "Halve the loop on $name", sc.d(38), Key, Ink, 17) { ManualDj.scaleAutoLoop(side, 0.5f) }
            MainKey(sc, beatLabel(if (looping) d.loopBeats else d.autoLoopBeats), "Loop on $name", sc.d(46), if (looping) acc else Key, if (looping) Bg else acc, 17) { ManualDj.toggleAutoLoop(side) }
            MainKey(sc, "×2", "Double the loop on $name", sc.d(38), Key, Ink, 17) { ManualDj.scaleAutoLoop(side, 2f) }
        }
    }
    val q = @Composable { MainKey(sc, "Q", "Quantize", sc.d(42), if (quantize) acc else Key, if (quantize) Bg else Soft, 17) { ManualDj.toggleQuantize() } }
    val sync = @Composable { MainKey(sc, "SYNC", "Sync $name", sc.d(64), if (d.synced) acc else Key, if (d.synced) Bg else Ink, 15) { ManualDj.sync(side) } }
    val cue = @Composable { MainKey(sc, "CUE", "Cue $name", sc.d(64), Key, Gold, 17) { ManualDj.cue(side) } }
    val play = @Composable { MainKey(sc, if (d.playing) "PAUSE" else "PLAY", "Play or pause $name", sc.d(92), if (d.playing) acc else Ink, Bg, 17) { ManualDj.togglePlay(side) } }
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween) {
        if (side == Side.A) { loop(); q(); sync(); cue(); play() } else { play(); cue(); sync(); q(); loop() }
    }
}

@Composable
private fun MainKey(sc: Sc, label: String, description: String, width: Dp, fill: Color, ink: Color, size: Int, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val act by rememberUpdatedState(onClick)
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(width, sc.d(42))
            .graphicsLayer { val s = if (down) 0.95f else 1f; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(sc.d(5)))
            .background(fill)
            .border(1.dp, if (fill == Key) KeyEdge else Color.Transparent, RoundedCornerShape(sc.d(5)))
            .semantics { contentDescription = description; role = Role.Button; onClick { act(); true } }
            // Acts when touched, not when let go: on a deck, timing is everything.
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    down = true
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    act()
                    tryAwaitRelease()
                    down = false
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = ink, fontWeight = FontWeight.Bold, fontSize = sc.s(size), maxLines = 1) }
}

// ------------------------------------------------------------------ panels

@Composable
private fun PadGrid(sc: Sc, side: Side, d: ManualDj.Deck, mode: PadMode, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val gap = sc.d(5)
        val w = (maxWidth - gap * 3) / 4
        val h = (maxHeight - gap) / 2
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (row in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (col in 0..3) Pad(sc, side, d, mode, row * 4 + col, w, h, accent(side))
            }
        }
    }
}

@Composable
private fun FxPanel(sc: Sc, side: Side, d: ManualDj.Deck, st: ManualDj.State, modifier: Modifier) {
    val acc = accent(side)
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val gap = sc.d(5)
        val w = (maxWidth - gap * 3) / 4
        val h = (maxHeight - gap) / 2
        val beats = listOf(0.25f, 0.5f, 0.75f, 1f)
        val at = beats.indexOf(st.echoBeats).coerceAtLeast(0)
        val depths = listOf(0.3f, 0.6f, 0.9f)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                PadButton(sc, "Echo", w, h, if (d.echo) acc else null, acc, sub = if (d.echo) "On" else "Off", onTap = { ManualDj.toggleEcho(side) })
                PadButton(sc, listOf("¼", "½", "¾", "1")[at], w, h, null, acc, sub = "Echo beat", onTap = { ManualDj.setEchoBeats(beats[(at + 1) % beats.size]) })
                PadButton(sc, "${(st.fxDepth * 100).toInt()}%", w, h, null, acc, sub = "Echo depth", onTap = {
                    ManualDj.setFxDepth(depths[(depths.indexOfFirst { abs(it - st.fxDepth) < 0.05f } + 1) % depths.size])
                })
                PadButton(sc, "Slip", w, h, if (d.slip) acc else null, acc, sub = if (d.slip) "On" else "Off", onTap = { ManualDj.toggleSlip(side) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                Column(
                    Modifier.size(w * 2 + gap, h).clip(RoundedCornerShape(sc.d(5))).background(Key).padding(horizontal = sc.d(10), vertical = sc.d(6)),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val f = d.filter
                    Text(if (f < 0.47f) "Filter: treble cut" else if (f > 0.53f) "Filter: bass cut" else "Filter: off", fontSize = sc.s(13))
                    HFader(sc, w * 2 + gap - sc.d(20), sc.d(38), f, plain = acc, onChange = { ManualDj.setEq(side, 3, if (abs(it - 0.5f) < 0.03f) 0.5f else it) }, onReset = { ManualDj.setEq(side, 3, 0.5f) })
                }
                PadButton(sc, "Vocals", w, h, if (d.stem == 2) acc else null, acc, sub = "Only", onTap = { ManualDj.setStem(side, 2) })
                PadButton(sc, "Music", w, h, if (d.stem == 1) acc else null, acc, sub = "Only", onTap = { ManualDj.setStem(side, 1) })
            }
        }
    }
}

private enum class SongList(val label: String) { MATCHES("Good matches"), ALL("All songs"), FAVORITES("Favorites"), RECENT("Recently added") }

/** Picking the next song without leaving the decks: how well each one fits, and A / B to load it. */
@Composable
private fun SongPanel(sc: Sc, vm: MusicViewModel, st: ManualDj.State, analyses: Map<Long, TrackAnalysis>, onSearch: (Side) -> Unit) {
    val library by vm.library.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    // Songs should fit what people are hearing now.
    val reference = if (st.b.playing && (!st.a.playing || st.crossfader > 0.5f)) st.b else st.a
    val refA = reference.songId?.let { analyses[it] }
    val refKey = refA?.let { ManualDj.shiftedKey(it.keyIndex, reference.keyShift) }
    val refBpm = refA?.let { it.bpm * (1f + reference.pitch * st.pitchRange / 100f) }
    var list by remember { mutableStateOf(if (refA != null) SongList.MATCHES else SongList.ALL) }

    fun fit(a: TrackAnalysis): Float {
        if (refKey == null || refBpm == null) return 0f
        val tempo = (1f - abs(Camelot.tempoRatio(a.bpm, refBpm) - 1f) / 0.08f).coerceIn(0f, 1f)
        return Camelot.compatibility(a.keyIndex, refKey) * 0.6f + tempo * 0.4f
    }
    val songs = remember(library, favorites, analyses, list, refKey, refBpm) {
        when (list) {
            SongList.MATCHES -> library.songs.filter { it.id != reference.songId }.mapNotNull { s -> analyses[s.id]?.let { s to fit(it) } }.filter { it.second > 0.45f }.sortedByDescending { it.second }.take(80).map { it.first }
            SongList.ALL -> library.songs.sortedBy { it.title.lowercase() }
            SongList.FAVORITES -> favorites.mapNotNull { library.byId[it] }
            SongList.RECENT -> library.songs.sortedByDescending { it.dateAdded }.take(100)
        }
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(sc.d(8))) {
        LazyColumn(Modifier.width(sc.d(150)).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(sc.d(3))) {
            items(SongList.entries, key = { it.name }) { l ->
                SideItem(sc, l.label, l == list) { list = l }
            }
            item { SideItem(sc, "Search…", false) { onSearch(if (reference === st.a) Side.B else Side.A) } }
        }
        if (songs.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Text(
                    if (list == SongList.MATCHES) "Nothing that fits well yet. Look under All songs; Cadence gets to know more songs as you play them." else "Nothing here yet.",
                    color = Soft, fontSize = sc.s(14),
                )
            }
        } else LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(sc.d(3))) {
            items(songs, key = { it.id }) { s ->
                val a = analyses[s.id]
                Row(
                    Modifier.fillMaxWidth().height(sc.d(40)).clip(RoundedCornerShape(sc.d(4))).background(RowBg).padding(start = sc.d(12), end = sc.d(3)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(sc.d(8)),
                ) {
                    Text(
                        buildAnnotatedString { append(s.title); withStyle(SpanStyle(color = Soft, fontWeight = FontWeight.Medium)) { append("  " + s.artist) } },
                        fontSize = sc.s(15.5), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (a != null) {
                        val c = refKey?.let { Camelot.compatibility(a.keyIndex, it) }
                        val (word, ink) = when {
                            c == null || s.id == reference.songId -> "" to Soft
                            a.keyIndex == refKey -> "Same key" to Lime
                            c >= 0.85f -> "Fits well" to Lime
                            c >= 0.55f -> "Can work" to Gold
                            else -> "" to Soft
                        }
                        Text(word, color = ink, fontSize = sc.s(13), maxLines = 1, modifier = Modifier.width(sc.d(64)))
                        Text("%.0f".format(a.bpm), fontSize = sc.s(15), maxLines = 1)
                        Text(
                            Camelot.code(a.keyIndex), color = Color(0xFF17130A), fontWeight = FontWeight.Bold, fontSize = sc.s(13), textAlign = TextAlign.Center,
                            modifier = Modifier.width(sc.d(36)).clip(RoundedCornerShape(sc.d(3))).background(Amber).padding(vertical = sc.d(3)),
                        )
                    }
                    LoadKey(sc, "A", Color(0xFF0E4A72), Color(0xFFA6DCFF)) { ManualDj.load(Side.A, s); vm.requestAnalysis(s.id) }
                    LoadKey(sc, "B", Color(0xFF335C0C), Color(0xFFCFF79B)) { ManualDj.load(Side.B, s); vm.requestAnalysis(s.id) }
                }
            }
        }
    }
}

@Composable
private fun SideItem(sc: Sc, label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(sc.d(40)).clip(RoundedCornerShape(sc.d(4))).background(if (on) Color(0xFF37436B) else RowBg).clickable(onClick = onClick).padding(horizontal = sc.d(12)),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, color = if (on) Color.White else Soft, fontSize = sc.s(14), maxLines = 1) }
}

@Composable
private fun LoadKey(sc: Sc, name: String, fill: Color, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(sc.d(50), sc.d(34)).clip(RoundedCornerShape(sc.d(4))).background(fill).semantics { contentDescription = "Load on deck $name" }.clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(name, color = ink, fontWeight = FontWeight.Bold, fontSize = sc.s(18)) }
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
            .height(sc.d(33))
            .graphicsLayer { clip = true }
            .background(WaveBg)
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
    if (wave != null) renderer.draw(this, wave, positionMs, windowMs, mode.colors)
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
                beatInBar == 0L -> h * 0.3f
                else -> h * 0.14f
            }
            val c = when {
                phrase -> Color.White.copy(alpha = 0.55f)
                beatInBar == 0L -> Color.White.copy(alpha = 0.75f)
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
            .height(sc.d(12))
            .clip(RoundedCornerShape(sc.d(2)))
            .background(WaveBg)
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
    Canvas(Modifier.fillMaxWidth().height(sc.d(5)).graphicsLayer { }.background(Bg)) {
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
        barCells(aA, posA, 4f, Blue)
        barCells(aB, posB, w - 4f - 4 * segW - 3 * gap, Green)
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

/** The part of the jog wheel that is the record; outside it is the rim, which nudges. */
private const val PLATTER = 0.80f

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
        // Rim with finger dimples, and the grooved record: drawn once (and when touched).
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            val r = this.size.minDimension / 2f
            val c = center
            drawCircle(Brush.linearGradient(listOf(Color(0xFF8A9095), Color(0xFF3A3E41), Color(0xFF6E7478))), r, c)
            drawCircle(Color(0xFF202325), r * 0.965f, c)
            for (i in 0 until 24) {
                val t = Math.toRadians(i * 15.0)
                val at = Offset(c.x + r * 0.885f * sin(t).toFloat(), c.y - r * 0.885f * cos(t).toFloat())
                drawCircle(Color(0xFF4B5155), r * 0.052f, at)
                drawCircle(Color(0xFF101213), r * 0.034f, at)
            }
            drawCircle(if (touching) Color(0xFF17191B) else Color(0xFF0C0D0E), r * 0.79f, c)
            for (k in 0..4) drawCircle(Color(0xFF1F2224), r * (0.47f + k * 0.065f), c, style = Stroke(1.2f))
            drawCircle(if (touching) acc else Color(0xFF383D40), r * 0.79f, c, style = Stroke(if (touching) 3f else 2f))
        }
        // Position ring (red flashes in the last 30 seconds), loop, cue and hot cues.
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            val r = this.size.minDimension / 2f
            val c = center
            val ringR = r * 0.735f
            val tl = Offset(c.x - ringR, c.y - ringR)
            val sz = Size(ringR * 2, ringR * 2)
            val ringColor = if (flash) Red else acc
            drawArc(ringColor, -90f, sweep, false, tl, sz, style = Stroke(r * 0.045f, cap = StrokeCap.Round))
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
                    Offset(c.x + r * 0.68f * sin(cueT).toFloat(), c.y - r * 0.68f * cos(cueT).toFloat()),
                    Offset(c.x + r * 0.79f * sin(cueT).toFloat(), c.y - r * 0.79f * cos(cueT).toFloat()),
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
            drawLine(Color.White, Offset(center.x, center.y - r * 0.48f), Offset(center.x, center.y - r * 0.66f), r * 0.055f, cap = StrokeCap.Round)
        }
        ArtImage(
            song?.art,
            Modifier.size(size * 0.40f).graphicsLayer { rotationZ = angle() }.clip(CircleShape),
            CircleShape,
            iconSize = size * 0.12f,
        )
    }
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
            .background(if (pressed) lerp(lit ?: color, Color.White, 0.25f) else lit ?: PadBg)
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
                label, color = if (active) Bg else Ink, fontSize = sc.s(19),
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1,
            )
            if (sub != null) {
                Text(
                    sub.lowercase().replaceFirstChar { it.uppercase() }, color = if (active) Bg else Soft, fontSize = sc.s(12.5), maxLines = 1,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ mixer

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
            val a = 135f + 270f * value
            drawCircle(Color(0xFF2B2E31), r * 0.9f, center)
            drawCircle(Color(0xFF4A4F53), r * 0.9f, center, style = Stroke(1.5f))
            // How far the band is turned up or down from the middle.
            if (abs(value - 0.5f) > 0.01f) {
                val start = if (value < 0.5f) a else 270f
                drawArc(acc, start, abs(a - 270f), false, Offset(center.x - r * 0.9f, center.y - r * 0.9f), Size(r * 1.8f, r * 1.8f), style = Stroke(r * 0.13f, cap = StrokeCap.Round))
            }
            val t = Math.toRadians(a.toDouble())
            drawLine(
                acc,
                Offset(center.x + r * 0.3f * cos(t).toFloat(), center.y + r * 0.3f * sin(t).toFloat()),
                Offset(center.x + r * 0.72f * cos(t).toFloat(), center.y + r * 0.72f * sin(t).toFloat()),
                r * 0.17f, cap = StrokeCap.Round,
            )
        }
        Text(label, color = Soft, fontSize = sc.s(11.5), lineHeight = sc.s(13))
    }
}

@Composable
private fun VFader(sc: Sc, width: Dp, height: Dp, value: Float, capColor: Color, center: Boolean, fill: Color, onChange: (Float) -> Unit, onReset: () -> Unit) {
    val change by rememberUpdatedState(onChange)
    val reset by rememberUpdatedState(onReset)
    Canvas(
        Modifier
            .size(width, height)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset() }) }
            .pointerInput("drag") {
                val capH = sc.d(22).toPx()
                fun valueAt(y: Float) = (1f - (y - capH / 2f) / (size.height - capH)).coerceIn(0f, 1f)
                detectDragGestures(
                    onDragStart = { o -> change(valueAt(o.y)) },
                    onDrag = { ch, _ -> ch.consume(); change(valueAt(ch.position.y)) },
                )
            },
    ) {
        val capH = sc.d(22).toPx()
        val top = capH / 2f; val bot = size.height - capH / 2f
        val cx = size.width / 2f
        val rail = sc.d(4).toPx()
        for (i in 0..6) {
            val y = top + i * (bot - top) / 6f
            val lw = sc.d(if (i == 3) 9 else 5).toPx()
            drawLine(Color(0xFF6D7478), Offset(cx - rail * 1.6f - lw, y), Offset(cx - rail * 1.6f, y), 1.5f)
            drawLine(Color(0xFF6D7478), Offset(cx + rail * 1.6f, y), Offset(cx + rail * 1.6f + lw, y), 1.5f)
        }
        val round = androidx.compose.ui.geometry.CornerRadius(rail / 2f)
        drawRoundRect(Color(0xFF3B4044), Offset(cx - rail / 2f, top), Size(rail, bot - top), round)
        val y = top + (1f - value) * (bot - top)
        val from = if (center) (top + bot) / 2f else bot
        drawRoundRect(fill, Offset(cx - rail / 2f, min(from, y)), Size(rail, abs(from - y)), round)
        val cw = size.width * 0.84f
        drawRoundRect(capColor, Offset(cx - cw / 2f, y - capH / 2f), Size(cw, capH), androidx.compose.ui.geometry.CornerRadius(sc.d(3.5).toPx()))
        for (n in -1..1) drawLine(Color(0xFF25282A), Offset(cx - cw * 0.3f, y + n * capH * 0.2f), Offset(cx + cw * 0.3f, y + n * capH * 0.2f), 2f)
    }
}

@Composable
private fun HFader(sc: Sc, width: Dp, height: Dp, value: Float, plain: Color? = null, onChange: (Float) -> Unit, onReset: () -> Unit) {
    val change by rememberUpdatedState(onChange)
    val reset by rememberUpdatedState(onReset)
    Canvas(
        Modifier
            .size(width, height)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset() }) }
            .pointerInput("drag") {
                val capW = sc.d(36).toPx()
                fun valueAt(x: Float) = ((x - capW / 2f) / (size.width - capW)).coerceIn(0f, 1f)
                detectDragGestures(
                    onDragStart = { o -> change(valueAt(o.x)) },
                    onDrag = { ch, _ -> ch.consume(); change(valueAt(ch.position.x)) },
                )
            },
    ) {
        val capW = sc.d(36).toPx()
        val cy = size.height / 2f
        val rail = sc.d(10).toPx()
        val round = androidx.compose.ui.geometry.CornerRadius(rail / 2f)
        val m = size.width / 2f
        val x = capW / 2f + value * (size.width - capW)
        if (plain != null) {
            drawRoundRect(Color(0xFF3B4044), Offset(0f, cy - rail / 2f), Size(size.width, rail), round)
            drawRoundRect(plain, Offset(min(m, x), cy - rail / 2f), Size(abs(x - m), rail), round)
        } else {
            drawRoundRect(Color(0xFF1787CC), Offset(0f, cy - rail / 2f), Size(m, rail), round)
            drawRoundRect(Color(0xFF69B018), Offset(m, cy - rail / 2f), Size(m, rail), round)
        }
        val ch = min(size.height - 2f, sc.d(32).toPx())
        drawRoundRect(Color(0xFFA3A9AD), Offset(x - capW / 2f, cy - ch / 2f), Size(capW, ch), androidx.compose.ui.geometry.CornerRadius(sc.d(4).toPx()))
        for (n in -1..1) drawLine(Color(0xFF25282A), Offset(x + n * capW * 0.17f, cy - ch * 0.28f), Offset(x + n * capW * 0.17f, cy + ch * 0.28f), 2.5f)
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
