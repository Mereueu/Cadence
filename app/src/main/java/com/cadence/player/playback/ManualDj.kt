package com.cadence.player.playback

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.cadence.player.audio.AnalysisManager
import com.cadence.player.audio.LiveAudio
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.data.Song
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Hands-on two-deck mixing: play/cue, pitch, sync, jog nudge and search, hot cues, beat loops,
 * a 3-band EQ and filter per channel, channel faders, a crossfader and a beat-synced echo.
 *
 * Deck A is the app's normal player (so the notification, lock screen and queue keep working);
 * deck B is the second player Auto DJ uses for its transitions. While the decks are open the
 * automatic mixing is paused.
 */
@OptIn(UnstableApi::class)
object ManualDj {

    enum class Side { A, B }

    const val CUE_COUNT = 8
    private val NO_CUES: List<Long?> = List(CUE_COUNT) { null }
    private val NO_LABELS: List<String?> = List(CUE_COUNT) { null }

    data class Deck(
        val songId: Long? = null,
        val title: String = "",
        val artist: String = "",
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val playing: Boolean = false,
        val ready: Boolean = false,
        /** Pitch fader −1..1 (scaled by the pitch range). */
        val pitch: Float = 0f,
        /** Effective speed including jog bends. */
        val speed: Float = 1f,
        val cueMs: Long = 0L,
        /** Eight hot cues (A–H), like rekordbox performance pads. */
        val hotCues: List<Long?> = NO_CUES,
        /** Phrase names for cues placed automatically ("DROP", "BREAK"…), shown on the pads. */
        val cueLabels: List<String?> = NO_LABELS,
        /** Size of the one-button auto loop (½ and ×2 change it). */
        val autoLoopBeats: Float = 4f,
        val loopStartMs: Long? = null,
        val loopEndMs: Long? = null,
        val loopBeats: Float = 0f,
        /** Knobs 0..1, 0.5 = centre. */
        val eqHigh: Float = 0.5f,
        val eqMid: Float = 0.5f,
        val eqLow: Float = 0.5f,
        val filter: Float = 0.5f,
        val volume: Float = 1f,
        val echo: Boolean = false,
        val synced: Boolean = false,
        val level: Float = 0f,
        /** Key shift in semitones (tempo unchanged). */
        val keyShift: Int = 0,
        /** True while KEY has matched this deck to the other one; pressing KEY again undoes it. */
        val keySynced: Boolean = false,
        /** The key shift this deck had before KEY matched it, restored when KEY is pressed again. */
        val keyBeforeSync: Int = 0,
        /** Slip: loops, rolls and held hot cues return to where the track would have been. */
        val slip: Boolean = false,
        /** 0 full mix, 1 instrumental, 2 vocals (approximate). */
        val stem: Int = 0,
        /** True while the hot cues shown were placed automatically from the phrase analysis. */
        val autoCues: Boolean = false,
        val rolling: Boolean = false,
    )

    data class State(
        val active: Boolean = false,
        val a: Deck = Deck(),
        val b: Deck = Deck(),
        val crossfader: Float = 0.5f,
        val sharpCurve: Boolean = false,
        val pitchRange: Int = 8,
        val echoBeats: Float = 0.5f,
        /** Beat FX depth 0..1 (wet level and feedback of the echo). */
        val fxDepth: Float = 0.6f,
        val note: String? = null,
        val quantize: Boolean = true,
        val smartFader: Boolean = false,
    ) {
        fun deck(side: Side) = if (side == Side.A) a else b
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var loop: Job? = null
    private var prefs: SharedPreferences? = null

    // Mutable engine state mirrored into [state] on every tick.
    private val decks = mutableMapOf(Side.A to Deck(), Side.B to Deck())
    private var crossfader = 0.5f
    private var sharp = false
    private var range = 8
    private var echoBeats = 0.5f
    private var fxDepth = 0.6f
    private var note: String? = null
    private var quantize = true
    private var smart = false
    private var publishTick = 0
    // Slip: where the track "really" is while a loop, roll or held cue plays something else.
    private val slipBase = mutableMapOf<Side, Long?>(Side.A to null, Side.B to null)
    private val slipStart = mutableMapOf(Side.A to 0L, Side.B to 0L)
    private val bend = mutableMapOf(Side.A to 0f, Side.B to 0f)
    private val bendUntil = mutableMapOf(Side.A to 0L, Side.B to 0L)

    private fun player(side: Side): ExoPlayer? = if (side == Side.A) AutoDj.playerA else AutoDj.playerB
    private fun fx(side: Side) = if (side == Side.A) Decks.fxA else Decks.fxB
    private fun analysis(side: Side): TrackAnalysis? = decks[side]?.songId?.let { AnalysisManager.get(it) }
    private fun loopSink(side: Side) = if (side == Side.A) Decks.loopA else Decks.loopB

    // ------------------------------------------------------------------ lifecycle

    fun open(context: Context) {
        if (_state.value.active) return
        prefs = context.applicationContext.getSharedPreferences("manual_dj", Context.MODE_PRIVATE)
        AutoDj.suspendForManual()
        val a = AutoDj.playerA
        decks[Side.A] = Deck(volume = 1f).withSong(a?.currentMediaItem?.mediaId?.toLongOrNull(), a)
        decks[Side.B] = decks[Side.B]!!.copy(volume = 1f)
        crossfader = if (AutoDj.playerB?.isPlaying == true) 0.5f else 0f
        note = null
        // Keep recent audio so loops can start on a beat that has already played.
        Decks.loopA?.setRecording(true)
        Decks.loopB?.setRecording(true)
        loop?.cancel()
        loop = scope.launch {
            while (isActive) {
                runCatching { tick() }
                if (++publishTick % 2 == 0) publish(true)
                delay(16L)
            }
        }
        publish(true)
    }

    /**
     * Leaves the decks. If deck B is the one the crowd is hearing, its song moves onto the main
     * player at the same position so the music carries on without a gap.
     */
    fun close() {
        if (!_state.value.active) return
        loop?.cancel()
        loop = null
        for (side in Side.entries) {
            loopSink(side)?.exitLoop(slip = true)
            loopSink(side)?.setRecording(false)
            decks[side] = decks[side]!!.copy(loopStartMs = null, loopEndMs = null, loopBeats = 0f, rolling = false)
        }
        val pa = AutoDj.playerA
        val pb = AutoDj.playerB
        val bAudible = pb != null && pb.isPlaying && (pa?.isPlaying != true || crossfader > 0.5f)
        if (bAudible && pa != null && pb != null) {
            val item = pb.currentMediaItem
            val pos = pb.currentPosition
            val speed = pb.playbackParameters.speed
            if (item != null) {
                val insertAt = if (pa.mediaItemCount == 0) 0 else pa.currentMediaItemIndex + 1
                pa.addMediaItem(insertAt, item)
                pa.seekTo(insertAt, pos + 120)
                pa.playbackParameters = PlaybackParameters(speed)
                pa.play()
            }
        }
        pb?.pause()
        pb?.volume = 0f
        pa?.volume = 1f
        if (pa != null && abs(pa.playbackParameters.speed - 1f) > 0.001f && !bAudible) pa.playbackParameters = PlaybackParameters(1f)
        Decks.fxA.clearEffects()
        Decks.fxB.clearEffects()
        LiveAudio.deckA.gain = 1f
        LiveAudio.deckB.gain = 0f
        AutoDj.resumeAfterManual()
        _state.value = _state.value.copy(active = false)
    }

    // ------------------------------------------------------------------ loading

    fun load(side: Side, song: Song) {
        val p = player(side) ?: return
        dropLoop(side)
        if (side == Side.A) {
            // Keep the queue: put the song right after the current one and jump to it, paused.
            val insertAt = if (p.mediaItemCount == 0) 0 else p.currentMediaItemIndex + 1
            p.addMediaItem(insertAt, song.toMediaItem())
            p.playWhenReady = false
            p.seekTo(insertAt, 0L)
        } else {
            p.setMediaItem(song.toMediaItem())
            p.prepare()
            p.playWhenReady = false
        }
        AnalysisManager.requestUrgent(song.id)
        val cues = loadCues(song.id)
        val start = AnalysisManager.get(song.id)?.firstDownbeatMs ?: 0L
        decks[side] = decks[side]!!.copy(
            songId = song.id, title = song.title, artist = song.artist, durationMs = song.duration,
            positionMs = start, cueMs = start, hotCues = cues, cueLabels = NO_LABELS, playing = false, synced = false, pitch = 0f,
            keyShift = 0, keySynced = false, keyBeforeSync = 0, autoCues = false, rolling = false,
        )
        slipBase[side] = null
        p.playbackParameters = PlaybackParameters(1f)
        if (start > 0) p.seekTo(start)
        note = "Loaded “${song.title}” on deck ${side.name}"
    }

    private fun Deck.withSong(id: Long?, p: ExoPlayer?): Deck {
        if (id == null || p == null) return this
        val meta = p.currentMediaItem?.mediaMetadata
        return copy(
            songId = id, title = meta?.title?.toString() ?: "", artist = meta?.artist?.toString() ?: "",
            durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L, positionMs = p.currentPosition,
            playing = p.isPlaying, hotCues = loadCues(id), cueMs = p.currentPosition,
            pitch = ((p.playbackParameters.speed - 1f) * 100f / range).coerceIn(-1f, 1f),
        )
    }

    // ------------------------------------------------------------------ transport

    fun togglePlay(side: Side) {
        val p = player(side) ?: return
        if (decks[side]?.songId == null) return
        if (p.isPlaying) p.pause() else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(decks[side]!!.cueMs)
            p.play()
        }
    }

    /** CDJ-style cue: while paused, sets the cue point here; while playing, jumps back to it and stops. */
    fun cue(side: Side) {
        val p = player(side) ?: return
        val d = decks[side] ?: return
        if (p.isPlaying) {
            dropLoop(side)
            p.pause()
            p.seekTo(d.cueMs)
        } else {
            val at = snapBeat(side, p.currentPosition)
            dropLoop(side)
            decks[side] = decks[side]!!.copy(cueMs = at)
            p.seekTo(at)
        }
    }

    fun seek(side: Side, ms: Long) {
        val p = player(side) ?: return
        val d = decks[side] ?: return
        dropLoop(side)
        p.seekTo(ms.coerceIn(0L, (d.durationMs - 100).coerceAtLeast(0L)))
    }

    // ------------------------------------------------------------------ tempo

    fun setPitch(side: Side, value: Float) {
        decks[side] = decks[side]!!.copy(pitch = value.coerceIn(-1f, 1f), synced = false)
    }

    fun setPitchRange(pct: Int) {
        range = pct
    }

    /** Matches this deck's tempo to the other deck and lines its beats up with the other deck's. */
    fun sync(side: Side) {
        val other = if (side == Side.A) Side.B else Side.A
        val me = analysis(side)
        val them = analysis(other)
        val po = player(other)
        val pm = player(side)
        if (me == null || them == null || po == null || pm == null) {
            note = "Sync needs both songs analysed — open the song once on Auto DJ or wait a moment"
            return
        }
        val otherSpeed = po.playbackParameters.speed
        val targetBpm = them.bpm * otherSpeed
        val ratio = com.cadence.player.audio.Camelot.tempoRatio(me.bpm, targetBpm)
        val pct = (ratio - 1f) * 100f
        if (abs(pct) > range) {
            note = "Tempo too far apart (${"%.1f".format(pct)}%) for ±$range% — widen the pitch range"
            return
        }
        decks[side] = decks[side]!!.copy(pitch = pct / range, synced = true)
        // Phase: put this deck at the same position within the beat as the other deck.
        if (pm.isPlaying && po.isPlaying) {
            val fo = frac(them.beatAt(po.currentPosition))
            val fm = frac(me.beatAt(pm.currentPosition))
            var diff = fo - fm
            if (diff > 0.5) diff -= 1.0
            if (diff < -0.5) diff += 1.0
            if (decks[side]!!.loopStartMs != null) {
                // Looping: slide the loop back within its own history instead of seeking.
                var shiftMs = diff * me.beatMs
                if (shiftMs > 0) shiftMs -= me.beatMs
                loopSink(side)?.shiftLoop(shiftMs)
            } else {
                pm.seekTo(pm.currentPosition + (diff * me.beatMs).roundToLong())
            }
        } else if (!pm.isPlaying && po.isPlaying) {
            dropLoop(side)
            // Paused: align to the other deck's bar so pressing play lands on the beat.
            val fo = frac(them.beatAt(po.currentPosition) / 4.0)
            val bar = Math.floor(me.beatAt(pm.currentPosition) / 4.0)
            pm.seekTo((me.firstDownbeatMs + (bar + fo) * me.barMs).roundToLong().coerceAtLeast(0L))
        }
        note = null
    }

    /**
     * Jog wheel. While playing, turning bends the tempo for a moment (nudge); while paused it
     * scrubs through the track like searching on a record. [degrees] is the rotation since the last call.
     */
    fun jog(side: Side, degrees: Float) {
        val p = player(side) ?: return
        if (p.isPlaying) {
            bend[side] = (degrees / 40f).coerceIn(-0.12f, 0.12f)
            bendUntil[side] = SystemClock.elapsedRealtime() + 90
        } else {
            // One full turn ≈ 1.8 s, like a record at 33⅓ rpm.
            val ms = (degrees / 360f * 1800f).toLong()
            if (decks[side]?.loopStartMs != null) dropLoop(side)
            p.seekTo((p.currentPosition + ms).coerceIn(0L, (decks[side]!!.durationMs - 50).coerceAtLeast(0L)))
        }
    }

    // ------------------------------------------------------------------ hot cues & loops

    fun hotCue(side: Side, index: Int) {
        val p = player(side) ?: return
        val d = decks[side] ?: return
        val existing = d.hotCues.getOrNull(index)
        if (existing == null) {
            val at = snapBeat(side, p.currentPosition)
            val cues = d.hotCues.toMutableList().also { it[index] = at }
            val labels = d.cueLabels.toMutableList().also { it[index] = null }
            decks[side] = d.copy(hotCues = cues, cueLabels = labels, autoCues = false)
            d.songId?.let { saveCues(it, cues) }
        } else {
            val target = quantized(side, p, existing)
            dropLoop(side)
            if (d.slip && p.isPlaying) beginSlip(side, p)
            p.seekTo(target)
            if (!p.isPlaying) p.play()
        }
    }

    /** Releasing a hot cue in slip mode returns to where the track would have been. */
    fun hotCueRelease(side: Side) {
        if (decks[side]?.slip == true && decks[side]?.loopStartMs == null) endSlip(side)
    }

    /** With quantize on, jumps keep the current position within the beat so the groove never stumbles. */
    private fun quantized(side: Side, p: ExoPlayer, target: Long): Long {
        val a = analysis(side) ?: return target
        if (!quantize || !p.isPlaying) return target
        val phase = frac(a.beatAt(p.currentPosition))
        val tPhase = frac(a.beatAt(target))
        var diff = phase - tPhase
        if (diff > 0.5) diff -= 1.0
        if (diff < -0.5) diff += 1.0
        return (target + diff * a.beatMs).roundToLong().coerceAtLeast(0L)
    }

    private fun beginSlip(side: Side, p: ExoPlayer) {
        if (slipBase[side] != null) return
        slipBase[side] = p.currentPosition
        slipStart[side] = SystemClock.elapsedRealtime()
    }

    private fun endSlip(side: Side) {
        val base = slipBase[side] ?: return
        val p = player(side) ?: return
        val elapsed = SystemClock.elapsedRealtime() - slipStart[side]!!
        slipBase[side] = null
        p.seekTo(base + (elapsed * p.playbackParameters.speed).toLong())
    }

    // ------------------------------------------------------------------ modern performance features

    /** Beat jump: moves the playhead by [beats] beats (negative = back), keeping the beat phase. */
    fun beatJump(side: Side, beats: Int) {
        val p = player(side) ?: return
        val d = decks[side] ?: return
        val beatMs = analysis(side)?.beatMs ?: 500.0
        val target = (p.currentPosition + beats * beatMs).roundToLong().coerceIn(0L, (d.durationMs - 100).coerceAtLeast(0L))
        val looping = d.loopStartMs != null && !d.rolling && d.loopBeats > 0f
        val loopBeats = d.loopBeats
        dropLoop(side)
        p.seekTo(target)
        if (looping) {
            // The loop travels with the jump: it restarts on the first beat after landing, same length.
            val start = nextBeat(side, target + 30)
            val lengthMs = loopBeats * beatMs
            loopSink(side)?.setLoop(start, lengthMs, slip = d.slip, resize = false)
            decks[side] = decks[side]!!.copy(
                loopStartMs = start, loopEndMs = start + lengthMs.roundToLong(), loopBeats = loopBeats, rolling = false,
            )
        }
    }

    /** Loop roll: a short momentary loop; when released the track carries on as if it never stopped. */
    fun rollStart(side: Side, beats: Float) {
        val p = player(side) ?: return
        if (!p.isPlaying) return
        val beatMs = analysis(side)?.beatMs ?: 500.0
        val start = snapBeat(side, p.currentPosition, floor = true)
        val lengthMs = beats * beatMs
        loopSink(side)?.setLoop(start, lengthMs, slip = true, resize = false)
        decks[side] = decks[side]!!.copy(
            loopStartMs = start, loopEndMs = start + lengthMs.roundToLong(), loopBeats = beats, rolling = true,
        )
    }

    fun rollEnd(side: Side) {
        if (decks[side]?.rolling != true) return
        loopSink(side)?.exitLoop(slip = true)
        decks[side] = decks[side]!!.copy(loopStartMs = null, loopEndMs = null, loopBeats = 0f, rolling = false)
    }

    fun shiftKey(side: Side, delta: Int) {
        val d = decks[side]!!
        // A manual shift takes over from key sync.
        decks[side] = d.copy(keyShift = (d.keyShift + delta).coerceIn(-6, 6), keySynced = false)
    }

    fun resetKey(side: Side) {
        decks[side] = decks[side]!!.copy(keyShift = 0, keySynced = false, keyBeforeSync = 0)
    }

    /**
     * KEY button: the first press matches this deck's key to the other deck; the next press
     * puts it back to the key it had before.
     */
    fun toggleKeySync(side: Side) {
        val d = decks[side]!!
        if (d.keySynced) {
            decks[side] = d.copy(keyShift = d.keyBeforeSync, keySynced = false)
            note = if (d.keyBeforeSync == 0) "Original key" else "Key back to ${if (d.keyBeforeSync > 0) "+" else ""}${d.keyBeforeSync}"
        } else {
            keySync(side)
        }
    }

    /** Key sync: shifts this deck by the fewest semitones that make it harmonically compatible with the other. */
    fun keySync(side: Side) {
        val other = if (side == Side.A) Side.B else Side.A
        val me = analysis(side); val them = analysis(other)
        if (me == null || them == null) {
            note = "Key sync needs both songs analysed"
            return
        }
        val theirKey = shiftedKey(them.keyIndex, decks[other]!!.keyShift)
        val best = (-3..3).maxByOrNull { n ->
            com.cadence.player.audio.Camelot.compatibility(shiftedKey(me.keyIndex, n), theirKey) * 10f - abs(n) * 0.3f
        } ?: 0
        val d = decks[side]!!
        decks[side] = d.copy(keyShift = best, keySynced = true, keyBeforeSync = d.keyShift)
        note = if (best == 0) "Keys already match" else "Key shifted ${if (best > 0) "+" else ""}$best"
    }

    /** Key index after shifting by [n] semitones (keeps major/minor). */
    fun shiftedKey(keyIndex: Int, n: Int): Int {
        val minor = keyIndex >= 12
        val root = ((keyIndex % 12) + n % 12 + 12) % 12
        return if (minor) root + 12 else root
    }

    fun toggleSlip(side: Side) {
        val d = decks[side]!!
        if (d.slip) endSlip(side)
        decks[side] = d.copy(slip = !d.slip)
        // An active loop picks up the new slip setting for when it is released.
        val ls = d.loopStartMs
        val le = d.loopEndMs
        if (ls != null && le != null && !d.rolling) loopSink(side)?.setLoop(ls, (le - ls).toDouble(), slip = !d.slip, resize = true)
    }

    fun toggleQuantize() {
        quantize = !quantize
    }

    /** Smart fader: moving the crossfader also swaps the bass and filters the outgoing deck. */
    fun toggleSmartFader() {
        smart = !smart
    }

    fun setStem(side: Side, mode: Int) {
        val d = decks[side]!!
        decks[side] = d.copy(stem = if (d.stem == mode) 0 else mode)
    }

    fun clearHotCue(side: Side, index: Int) {
        val d = decks[side] ?: return
        val cues = d.hotCues.toMutableList().also { it[index] = null }
        val labels = d.cueLabels.toMutableList().also { it[index] = null }
        decks[side] = d.copy(hotCues = cues, cueLabels = labels)
        d.songId?.let { saveCues(it, cues) }
    }

    /**
     * Starts (or resizes) a loop of [beats] beats from the current beat. The loop runs
     * sample-accurately in the audio output, so it repeats with no gap and stays exactly on the
     * beat of a deck it is synced to.
     */
    fun loop(side: Side, beats: Float) {
        val p = player(side) ?: return
        val d = decks[side] ?: return
        val beatMs = analysis(side)?.beatMs ?: 500.0
        val resize = d.loopStartMs != null && !d.rolling
        val start = if (resize) d.loopStartMs!! else snapBeat(side, p.currentPosition, floor = true)
        val lengthMs = beats * beatMs
        loopSink(side)?.setLoop(start, lengthMs, slip = d.slip, resize = resize)
        decks[side] = d.copy(loopStartMs = start, loopEndMs = start + lengthMs.roundToLong(), loopBeats = beats, rolling = false)
    }

    fun halveLoop(side: Side) = decks[side]?.loopBeats?.takeIf { it > 0f }?.let { loop(side, (it / 2f).coerceAtLeast(0.125f)) }
    fun doubleLoop(side: Side) = decks[side]?.loopBeats?.takeIf { it > 0f }?.let { loop(side, (it * 2f).coerceAtMost(32f)) }

    /** Leaves the loop: with slip on, jump to where the track would be; otherwise play on from here. */
    fun clearLoop(side: Side) {
        val d = decks[side]!!
        if (d.loopStartMs != null) loopSink(side)?.exitLoop(slip = d.slip || d.rolling)
        decks[side] = d.copy(loopStartMs = null, loopEndMs = null, loopBeats = 0f, rolling = false)
    }

    /** Ends any loop at once, before a seek (cue, hot cue, needle search, load). */
    private fun dropLoop(side: Side) {
        val d = decks[side] ?: return
        if (d.loopStartMs != null) loopSink(side)?.exitLoop(slip = true)
        decks[side] = d.copy(loopStartMs = null, loopEndMs = null, loopBeats = 0f, rolling = false)
    }

    // ------------------------------------------------------------------ mixer

    fun setEq(side: Side, band: Int, value: Float) {
        val d = decks[side]!!
        val v = value.coerceIn(0f, 1f)
        decks[side] = when (band) {
            0 -> d.copy(eqHigh = v)
            1 -> d.copy(eqMid = v)
            2 -> d.copy(eqLow = v)
            else -> d.copy(filter = v)
        }
    }

    fun setVolume(side: Side, value: Float) {
        decks[side] = decks[side]!!.copy(volume = value.coerceIn(0f, 1f))
    }

    fun setCrossfader(value: Float) {
        crossfader = value.coerceIn(0f, 1f)
    }

    fun setSharpCurve(on: Boolean) {
        sharp = on
    }

    fun toggleEcho(side: Side) {
        decks[side] = decks[side]!!.copy(echo = !decks[side]!!.echo)
    }

    fun setEchoBeats(beats: Float) {
        echoBeats = beats
    }

    fun setFxDepth(value: Float) {
        fxDepth = value.coerceIn(0f, 1f)
    }

    /** Key shift pads: sets the shift directly (−6…+6 semitones). */
    fun setKeyShift(side: Side, semitones: Int) {
        decks[side] = decks[side]!!.copy(keyShift = semitones.coerceIn(-6, 6), keySynced = false)
    }

    /** The one-button auto loop (CDJ "4 BEAT LOOP"): on with the current size, or off. */
    fun toggleAutoLoop(side: Side) {
        val d = decks[side] ?: return
        if (d.loopStartMs != null && !d.rolling) clearLoop(side) else loop(side, d.autoLoopBeats)
    }

    /** ½ and ×2: change the auto-loop size, resizing an active loop too. */
    fun scaleAutoLoop(side: Side, factor: Float) {
        val d = decks[side] ?: return
        val beats = (d.autoLoopBeats * factor).coerceIn(1f / 16f, 32f)
        decks[side] = d.copy(autoLoopBeats = beats)
        if (d.loopStartMs != null && !d.rolling) loop(side, beats)
    }

    /** Dragging the waveform: nudges the tempo while playing, scrubs while paused. [deltaMs] is song time. */
    fun dragWaveform(side: Side, deltaMs: Float) {
        val p = player(side) ?: return
        if (p.isPlaying) {
            bend[side] = (deltaMs / 400f).coerceIn(-0.08f, 0.08f)
            bendUntil[side] = SystemClock.elapsedRealtime() + 90
        } else {
            jog(side, deltaMs / 1800f * 360f)
        }
    }

    fun consumeNote() {
        note = null
        publish(_state.value.active)
    }

    // ------------------------------------------------------------------ engine

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        for (side in Side.entries) {
            val p = player(side) ?: continue
            var d = decks[side] ?: continue
            if (d.songId != null && d.hotCues.size < CUE_COUNT) {
                d = d.copy(hotCues = d.hotCues + List(CUE_COUNT - d.hotCues.size) { null }, cueLabels = NO_LABELS)
            }

            // Deck A can change song underneath us (end of track, notification skip).
            if (side == Side.A) {
                val id = p.currentMediaItem?.mediaId?.toLongOrNull()
                if (id != d.songId) d = Deck(volume = d.volume, eqHigh = d.eqHigh, eqMid = d.eqMid, eqLow = d.eqLow, filter = d.filter, slip = d.slip).withSong(id, p)
            }

            // Tempo: pitch fader plus any jog bend.
            if (now > bendUntil[side]!!) bend[side] = 0f
            val speed = (1f + d.pitch * range / 100f) * (1f + bend[side]!!)
            val pitch = 2.0.pow(d.keyShift / 12.0).toFloat()
            if (abs(p.playbackParameters.speed - speed) > 0.0004f || abs(p.playbackParameters.pitch - pitch) > 0.0004f) {
                p.playbackParameters = PlaybackParameters(speed, pitch)
            }

            // Automatic hot cues from the phrase analysis (intro end, drop, breakdown, outro) when none are saved.
            val an = analysis(side)
            if (an != null && d.songId != null && d.hotCues.all { it == null } && !d.autoCues) {
                val (cues, labels) = autoCues(an)
                d = d.copy(hotCues = cues, cueLabels = labels, autoCues = true)
            }

            // Loops run inside the audio output (LoopingAudioSink). Mirror its real bounds, which can
            // move on by one loop length if the start is no longer in history (e.g. after a seek).
            val sink = loopSink(side)
            if (sink != null && sink.loopActive && d.loopStartMs != null && sink.loopStartMs >= 0 &&
                (sink.loopStartMs != d.loopStartMs || sink.loopEndMs != d.loopEndMs)
            ) {
                d = d.copy(loopStartMs = sink.loopStartMs, loopEndMs = sink.loopEndMs)
            }
            val pos = p.currentPosition

            // EQ, filter, echo.
            val fx = fx(side)
            fx.eqHighDb = knobDb(d.eqHigh)
            fx.eqMidDb = knobDb(d.eqMid)
            fx.eqLowDb = knobDb(d.eqLow)
            val fv = d.filter
            when {
                fv < 0.47f -> { fx.lowPassHz = (200.0 * 100.0.pow((fv / 0.47f).toDouble())).toFloat(); fx.highPassHz = 0f }
                fv > 0.53f -> { fx.highPassHz = (20.0 * 10.0.pow(((fv - 0.53f) / 0.47f * 2.3).toDouble())).toFloat(); fx.lowPassHz = 20000f }
                else -> { fx.lowPassHz = 20000f; fx.highPassHz = 0f }
            }
            val beatMs = analysis(side)?.beatMs ?: 500.0
            fx.echoDelayMs = (beatMs * echoBeats / speed).toFloat().coerceIn(40f, 1900f)
            fx.echoFeedback = 0.3f + fxDepth * 0.4f
            fx.echoWet = if (d.echo) 0.15f + fxDepth * 0.75f else 0f
            fx.gain = Normalizer.gainFor(d.songId)
            fx.stemMode = d.stem

            // Channel fader × crossfader curve.
            val xf = if (side == Side.A) curve(1f - crossfader) else curve(crossfader)
            if (smart) {
                // How far this deck is being faded out (0 = fully in, 1 = gone).
                val out = ((if (side == Side.A) crossfader else 1f - crossfader) - 0.5f).coerceAtLeast(0f) * 2f
                if (out > 0f) {
                    fx.eqLowDb = minOf(fx.eqLowDb, -40f * minOf(1f, out * 1.6f))
                    val hp = (20.0 * 10.0.pow(out * 2.2)).toFloat()
                    if (hp > fx.highPassHz) fx.highPassHz = hp
                }
            }
            val vol = (d.volume * d.volume) * xf
            // Levels are applied inside the effects chain, not with the player's volume: a player
            // at volume 0 sharing an audio session can silence the whole output on some phones.
            fx.level = vol
            if (p.volume != 1f) p.volume = 1f
            // The visualizer tap sits after the effects chain, so it already hears the fader level.
            if (side == Side.A) LiveAudio.deckA.gain = 1f else LiveAudio.deckB.gain = 1f

            val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: d.durationMs
            decks[side] = d.copy(
                positionMs = pos, durationMs = dur, playing = p.isPlaying,
                ready = p.playbackState == Player.STATE_READY, speed = speed,
                level = if (p.isPlaying) vol else 0f,
            )
        }
    }

    /** Crossfader gain for one side: constant power, or a near-instant cut for scratch-style mixing. */
    private fun curve(x: Float): Float = if (sharp) {
        if (x >= 0.06f) 1f else x / 0.06f
    } else if (x >= 0.5f) 1f else sin(x * PI).toFloat()

    /** Knob 0..1 → dB: full left ≈ kill (−40 dB), centre 0 dB, full right +6 dB. */
    private fun knobDb(v: Float): Float = when {
        v < 0.48f -> -40f * (1f - v / 0.48f).pow(0.6f)
        v > 0.52f -> 6f * (v - 0.52f) / 0.48f
        else -> 0f
    }

    private fun snapBeat(side: Side, ms: Long, floor: Boolean = false): Long {
        val a = analysis(side) ?: return ms
        val b = a.beatAt(ms)
        val n = if (floor) Math.floor(b) else Math.round(b).toDouble()
        return (a.firstDownbeatMs + n * a.beatMs).roundToLong().coerceAtLeast(0L)
    }

    private fun frac(v: Double): Double = v - Math.floor(v)

    /** The first beat at or after [ms] (or [ms] itself without analysis). */
    private fun nextBeat(side: Side, ms: Long): Long {
        val a = analysis(side) ?: return ms
        val n = Math.ceil(a.beatAt(ms))
        return (a.firstDownbeatMs + n * a.beatMs).roundToLong().coerceAtLeast(0L)
    }

    /**
     * Automatic hot cues from the phrase analysis, like rekordbox's automatic cue creation:
     * the first downbeat, then the start of each new phrase (build, drop, breakdown, outro),
     * each labelled so the pad says what it jumps to.
     */
    private fun autoCues(a: TrackAnalysis): Pair<List<Long?>, List<String?>> {
        val picks = mutableListOf<Pair<Long, String>>()
        picks += a.firstDownbeatMs to "START"
        var last: com.cadence.player.audio.SectionType? = null
        for (sec in a.sections) {
            if (sec.type != last && sec.startMs > a.firstDownbeatMs + 1000) {
                val label = when (sec.type) {
                    com.cadence.player.audio.SectionType.INTRO -> "INTRO"
                    com.cadence.player.audio.SectionType.GROOVE -> "GROOVE"
                    com.cadence.player.audio.SectionType.BUILD -> "BUILD"
                    com.cadence.player.audio.SectionType.DROP -> "DROP"
                    com.cadence.player.audio.SectionType.BREAKDOWN -> "BREAK"
                    com.cadence.player.audio.SectionType.OUTRO -> "OUTRO"
                }
                picks += sec.startMs to label
            }
            last = sec.type
        }
        // Prefer the musically important points when there are more phrases than pads.
        val priority = mapOf("START" to 0, "DROP" to 1, "BREAK" to 2, "BUILD" to 3, "OUTRO" to 4, "GROOVE" to 5, "INTRO" to 6)
        val chosen = picks.distinctBy { it.first / 500 }
            .sortedBy { priority[it.second] ?: 9 }
            .take(CUE_COUNT)
            .sortedBy { it.first }
        return List(CUE_COUNT) { chosen.getOrNull(it)?.first } to List(CUE_COUNT) { chosen.getOrNull(it)?.second }
    }

    private fun publish(active: Boolean) {
        _state.value = State(
            active = active, a = decks[Side.A]!!, b = decks[Side.B]!!, crossfader = crossfader,
            sharpCurve = sharp, pitchRange = range, echoBeats = echoBeats, fxDepth = fxDepth, note = note,
            quantize = quantize, smartFader = smart,
        )
    }

    // ------------------------------------------------------------------ hot cue storage

    private fun loadCues(songId: Long): List<Long?> = runCatching {
        val arr = JSONArray(prefs?.getString("cues_$songId", null) ?: return NO_CUES)
        List(CUE_COUNT) { i -> if (i < arr.length() && !arr.isNull(i)) arr.getLong(i) else null }
    }.getOrDefault(NO_CUES)

    private fun saveCues(songId: Long, cues: List<Long?>) {
        val arr = JSONArray()
        cues.forEach { arr.put(it ?: JSONObject.NULL) }
        prefs?.edit()?.putString("cues_$songId", arr.toString())?.apply()
    }
}
