package com.cadence.player.playback

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.cadence.player.audio.AnalysisManager
import com.cadence.player.audio.HandTracker
import com.cadence.player.audio.LiveAudio
import com.cadence.player.audio.MixRecorder
import com.cadence.player.audio.OutputTap
import com.cadence.player.audio.PcmCache
import com.cadence.player.audio.ScratchEngine
import com.cadence.player.audio.ScratchVoice
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.data.Mix
import com.cadence.player.data.MixStore
import com.cadence.player.data.MixTrack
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
import kotlinx.coroutines.withContext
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

    /** Inaudible, but not zero: some phones mute every player when one is at exactly 0. */
    private const val SILENT = 0.0005f

    const val CUE_COUNT = 8
    private val NO_CUES: List<Long?> = List(CUE_COUNT) { null }
    private val NO_LABELS: List<String?> = List(CUE_COUNT) { null }

    /**
     * Everything shown on one deck except the playhead, which moves all the time: screens read that
     * from [positionMs] once per frame, so the rest of the deck is only redrawn when it changes.
     */
    @Immutable
    data class Deck(
        val songId: Long? = null,
        val title: String = "",
        val artist: String = "",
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
        /** Vinyl mode: touching the platter scratches. Off: the whole wheel only nudges. */
        val vinyl: Boolean = true,
        /** True while the record is under a hand, or still spinning back after one. */
        val scratching: Boolean = false,
    )

    @Immutable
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
        /** Seconds recorded so far, or null when no mix is being recorded. */
        val recordingSec: Int? = null,
    ) {
        fun deck(side: Side) = if (side == Side.A) a else b
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var loop: Job? = null
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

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
    // Beat lock: after SYNC, keeps the deck on the other deck's beat with small tempo corrections.
    private val beatLock = mutableMapOf(Side.A to false, Side.B to false)
    private val lockBend = mutableMapOf(Side.A to 0f, Side.B to 0f)
    private val lockHoldUntil = mutableMapOf(Side.A to 0L, Side.B to 0L)
    private val smoothers = mapOf(Side.A to PositionSmoother(), Side.B to PositionSmoother())
    private val smoothPos = mutableMapOf(Side.A to 0.0, Side.B to 0.0)
    private var lastTickNs = 0L
    private val shownError = mutableMapOf<Side, PlaybackException?>(Side.A to null, Side.B to null)
    // Slip: where the track "really" is while a loop, roll or held cue plays something else.
    private val slipBase = mutableMapOf<Side, Long?>(Side.A to null, Side.B to null)
    private val slipStart = mutableMapOf(Side.A to 0L, Side.B to 0L)
    private val bend = mutableMapOf(Side.A to 0f, Side.B to 0f)
    private val bendUntil = mutableMapOf(Side.A to 0L, Side.B to 0L)

    private fun player(side: Side): ExoPlayer? = if (side == Side.A) AutoDj.playerA else AutoDj.playerB
    private fun fx(side: Side) = if (side == Side.A) Decks.fxA else Decks.fxB
    private fun analysis(side: Side): TrackAnalysis? = decks[side]?.songId?.let { AnalysisManager.get(it) }
    private fun loopSink(side: Side) = if (side == Side.A) Decks.loopA else Decks.loopB

    /** Where the deck is in its song right now. Cheap; meant to be read once per frame. */
    fun positionMs(side: Side): Long =
        if (scratches[side] != null) (voice(side)!!.positionAt(System.nanoTime()) * 1000).toLong() else player(side)?.currentPosition ?: 0L

    // ------------------------------------------------------------------ scratching

    private enum class Phase { HELD, SPINNING, HANDOVER }

    /** One scratch, from the touch until the normal player has taken over again. */
    private class Scratch(var playAfter: Boolean, var position: Double) {
        var phase = Phase.HELD
        val hand = HandTracker()
        var target = 0L
        var since = 0L
    }

    private var engine: ScratchEngine? = null
    /** How far ahead of the record to start the player so both meet; learned from each scratch. */
    private var leadMs = 60.0
    private val pcm = mutableMapOf<Side, PcmCache>()
    private val scratches = mutableMapOf<Side, Scratch?>(Side.A to null, Side.B to null)
    private fun voice(side: Side): ScratchVoice? = engine?.let { if (side == Side.A) it.voiceA else it.voiceB }

    // ------------------------------------------------------------------ recording a mix

    private var recorder: MixRecorder? = null
    private val heardFor = mutableMapOf(Side.A to 0L, Side.B to 0L)
    private val listed = mutableMapOf<Side, Long?>(Side.A to null, Side.B to null)
    private val tracks = mutableListOf<MixTrack>()
    private var lastNoteNs = 0L

    /** Starts recording the decks, or stops and saves the mix. */
    fun toggleRecording() {
        if (recorder != null) {
            finishRecording()
            return
        }
        val app = appContext ?: return
        if (!OutputTap.available) {
            note = "This phone can't record the decks"
            return
        }
        val name = "Mix " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.US).format(java.util.Date())
        val r = MixRecorder(app, name)
        recorder = r
        tracks.clear()
        for (side in Side.entries) { heardFor[side] = 0L; listed[side] = null }
        Decks.tapA.start(r.laneA)
        Decks.tapB.start(r.laneB)
        engine?.recordTo = r.scratch
        for (side in Side.entries) if (scratches[side] != null) lane(r, side).gains.set(r.startedNs, 0f)
        note = "Recording. Press REC again to save the mix"
    }

    private fun lane(r: MixRecorder, side: Side) = if (side == Side.A) r.laneA else r.laneB

    private fun finishRecording() {
        val r = recorder ?: return
        recorder = null
        r.stop()
        val list = tracks.toList()
        val app = appContext
        // The last second is still on its way through; the taps close once it is in.
        scope.launch {
            repeat(12) { Decks.tapA.note(); Decks.tapB.note(); delay(20L) }
            Decks.tapA.stop()
            Decks.tapB.stop()
            engine?.recordTo = null
            val uri = withContext(Dispatchers.IO) { r.await() }
            if (uri == null) {
                PlaybackNotices.post("The mix couldn't be saved. Is there enough free space?")
            } else {
                MixStore.add(Mix(uri, r.name, System.currentTimeMillis(), r.lengthMs, list))
                PlaybackNotices.post("Saved “${r.name}”. It's in Library under My mixes")
            }
            if (app != null && _state.value.active) note = if (uri == null) "The mix couldn't be saved" else "Mix saved in Library, My mixes"
        }
    }

    /** While recording: notes what is heard when, and writes down each song once it has been on for a while. */
    private fun updateRecording(nowNs: Long, elapsedMs: Double) {
        val r = recorder ?: return
        if (r.failed) {
            finishRecording()
            return
        }
        if (nowNs - lastNoteNs > 30_000_000L) {
            lastNoteNs = nowNs
            Decks.tapA.note()
            Decks.tapB.note()
        }
        for (side in Side.entries) {
            val d = decks[side]!!
            if (d.songId == null || d.songId == listed[side]) continue
            heardFor[side] = if (d.playing && d.level > 0.12f) heardFor[side]!! + elapsedMs.toLong() else 0L
            if (heardFor[side]!! > 8000) {
                listed[side] = d.songId
                tracks += MixTrack((r.lengthMs - heardFor[side]!!).coerceAtLeast(0L), d.title, d.artist)
                heardFor[side] = 0L
            }
        }
    }

    fun toggleVinyl(side: Side) {
        decks[side] = decks[side]!!.copy(vinyl = !decks[side]!!.vinyl)
    }

    /**
     * A hand lands on the platter. Returns false when this can't scratch (vinyl mode off, or the
     * song isn't decoded yet); the wheel then nudges and searches instead.
     */
    fun scratchStart(side: Side): Boolean {
        val d = decks[side] ?: return false
        val p = player(side) ?: return false
        val v = voice(side) ?: return false
        if (!d.vinyl || d.songId == null || engine?.alive != true) return false
        val now = System.nanoTime()
        val again = scratches[side]
        val at = if (again != null) v.positionAt(now) else p.currentPosition / 1000.0
        val source = pcm[side]?.at(d.songId, (at * 1000).toLong())
        if (source == null) {
            if (again != null) endScratch(side)
            note = "Getting this song ready to scratch, one moment"
            return false
        }
        val playing = again?.playAfter ?: p.isPlaying
        val s = Scratch(playing, at)
        s.hand.start(at, now)
        v.touch(source, at, if (again != null) v.speed else if (playing) p.playbackParameters.speed.toDouble() else 0.0, now, fresh = again == null)
        scratches[side] = s
        // The player runs on silently underneath: with slip it is where the track would have been.
        p.volume = SILENT
        recorder?.let { lane(it, side).gains.set(now, 0f) }
        return true
    }

    /** The hand turned the platter by [degrees]; [timeNs] is when the finger was there. */
    fun scratchMove(side: Side, degrees: Float, timeNs: Long) {
        val s = scratches[side] ?: return
        if (s.phase != Phase.HELD) return
        val end = ((decks[side]!!.durationMs - 20) / 1000.0).coerceAtLeast(0.0)
        s.position = (s.position + degrees / 360.0 * ScratchVoice.SECONDS_PER_TURN).coerceIn(0.0, end)
        voice(side)?.move(s.position, s.hand.add(s.position, timeNs), timeNs)
    }

    fun scratchEnd(side: Side) {
        val s = scratches[side] ?: return
        if (s.phase != Phase.HELD) return
        val d = decks[side]!!
        if (d.slip && s.playAfter && player(side)?.isPlaying == true) {
            // Slip: straight back to where the track would have been.
            endScratch(side)
        } else {
            voice(side)?.release(if (s.playAfter) steadySpeed(side) else 0.0)
            s.phase = Phase.SPINNING
        }
    }

    /** Another control was pressed: put the player where the record is and carry on from there. */
    private fun finishScratchNow(side: Side) {
        val s = scratches[side] ?: return
        val p = player(side) ?: return
        val v = voice(side) ?: return
        if (s.phase != Phase.HANDOVER && !(decks[side]!!.slip && p.isPlaying)) {
            dropLoop(side)
            p.seekTo((v.positionAt(System.nanoTime()) * 1000).toLong())
        }
        if (s.playAfter != p.playWhenReady) { if (s.playAfter) p.play() else p.pause() }
        endScratch(side)
    }

    private fun steadySpeed(side: Side): Double = 1.0 + decks[side]!!.pitch * range / 100.0

    /** Back to the normal player as it is now. */
    private fun endScratch(side: Side) {
        if (scratches[side] == null) return
        scratches[side] = null
        voice(side)?.finish(0.04)
        player(side)?.volume = 1f
        recorder?.let { lane(it, side).gains.set(System.nanoTime(), 1f) }
        smoothers[side]!!.reset()
        lockHoldUntil[side] = SystemClock.elapsedRealtime() + 350
    }

    /** Moves a finished scratch over to the normal player without a gap. */
    private fun updateScratch(side: Side, p: ExoPlayer, now: Long) {
        val s = scratches[side] ?: return
        val v = voice(side)
        if (v == null || engine?.alive != true) {
            p.seekTo((s.position * 1000).toLong())
            if (!s.playAfter) p.pause()
            endScratch(side)
            return
        }
        val speed = steadySpeed(side)
        when (s.phase) {
            // Don't let the silent player underneath run into the next song.
            Phase.HELD -> if (p.isPlaying && p.duration != C.TIME_UNSET && p.duration - p.currentPosition < 1500) p.pause()
            Phase.SPINNING -> {
                v.playSpeed = if (s.playAfter) speed else 0.0
                if (!v.settled) return
                val at = v.positionAt(System.nanoTime()) * 1000
                dropLoop(side)
                if (s.playAfter) {
                    // Getting the player going at the new place takes a moment; the record plays on meanwhile.
                    s.target = (at + leadMs * speed).toLong().coerceIn(0L, (decks[side]!!.durationMs - 100).coerceAtLeast(0L))
                    p.seekTo(s.target)
                    if (!p.playWhenReady) p.play()
                    s.phase = Phase.HANDOVER
                    s.since = now
                } else {
                    p.pause()
                    p.seekTo(at.roundToLong())
                    endScratch(side)
                }
            }
            Phase.HANDOVER -> {
                v.playSpeed = speed
                val running = p.isPlaying && p.currentPosition > s.target + 30
                if (running || now - s.since > 1500) {
                    // Line the record up with what is coming out of the player, then fade across.
                    val player = p.currentPosition + (engine?.latencyMs ?: 40.0) * speed
                    if (running) leadMs = (leadMs - (player - v.positionAt(System.nanoTime()) * 1000) / speed * 0.8).coerceIn(-150.0, 400.0)
                    Log.i("CadenceDj", "scratch over: player ready after ${now - s.since} ms, moved ${"%.0f".format(player - v.positionAt(System.nanoTime()) * 1000)} ms to line up, output delay ${"%.0f".format(engine?.latencyMs ?: 0.0)} ms")
                    if (running) v.align(player / 1000.0)
                    endScratch(side)
                    if (!s.playAfter) p.pause()
                }
            }
        }
    }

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
        val app = context.applicationContext
        appContext = app
        // With the app's equalizer on, scratches go through it too (a little slower on some phones).
        engine = ScratchEngine(app, if (AudioEffects.state.value.enabled) a?.audioSessionId ?: 0 else 0)
        for (side in Side.entries) pcm.getOrPut(side) { PcmCache(app) }.request(decks[side]!!.songId)
        // Keep recent audio so loops can start on a beat that has already played.
        Decks.loopA?.setRecording(true)
        Decks.loopB?.setRecording(true)
        loop?.cancel()
        loop = scope.launch {
            while (isActive) {
                runCatching { tick() }
                publish(true)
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
        finishRecording()
        for (side in Side.entries) {
            finishScratchNow(side)
            pcm[side]?.clear()
        }
        engine?.close()
        engine = null
        for (side in Side.entries) {
            loopSink(side)?.exitLoop(slip = true)
            loopSink(side)?.setRecording(false)
            beatLock[side] = false
            lockBend[side] = 0f
            smoothers[side]!!.reset()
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
        endScratch(side)
        pcm[side]?.request(song.id)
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
            cueMs = start, hotCues = cues, cueLabels = NO_LABELS, playing = false, synced = false, pitch = 0f,
            keyShift = 0, keySynced = false, keyBeforeSync = 0, autoCues = false, rolling = false,
        )
        slipBase[side] = null
        beatLock[side] = false
        lockBend[side] = 0f
        smoothers[side]!!.reset()
        p.playbackParameters = PlaybackParameters(1f)
        if (start > 0) p.seekTo(start)
        note = "Loaded “${song.title}” on deck ${side.name}"
    }

    private fun Deck.withSong(id: Long?, p: ExoPlayer?): Deck {
        if (id == null || p == null) return this
        val meta = p.currentMediaItem?.mediaMetadata
        return copy(
            songId = id, title = meta?.title?.toString() ?: "", artist = meta?.artist?.toString() ?: "",
            durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
            playing = p.isPlaying, hotCues = loadCues(id), cueMs = p.currentPosition,
            pitch = ((p.playbackParameters.speed - 1f) * 100f / range).coerceIn(-1f, 1f),
        )
    }

    // ------------------------------------------------------------------ transport

    fun togglePlay(side: Side) {
        val p = player(side) ?: return
        if (decks[side]?.songId == null) return
        scratches[side]?.let { s ->
            // Under a hand: this decides what happens once it lets go.
            s.playAfter = !s.playAfter
            return
        }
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
        val playing = scratches[side]?.playAfter ?: p.isPlaying
        finishScratchNow(side)
        if (playing) {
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
        finishScratchNow(side)
        dropLoop(side)
        p.seekTo(ms.coerceIn(0L, (d.durationMs - 100).coerceAtLeast(0L)))
    }

    // ------------------------------------------------------------------ tempo

    fun setPitch(side: Side, value: Float) {
        decks[side] = decks[side]!!.copy(pitch = value.coerceIn(-1f, 1f), synced = false)
        beatLock[side] = false
    }

    /** Changes how far the pitch fader reaches. The tempo being heard stays the same. */
    fun setPitchRange(pct: Int) {
        val old = range
        range = pct
        for (side in Side.entries) {
            val d = decks[side]!!
            val wanted = d.pitch * old / pct
            val fits = abs(wanted) <= 1f
            decks[side] = d.copy(pitch = wanted.coerceIn(-1f, 1f), synced = d.synced && fits)
            if (!fits) beatLock[side] = false
        }
    }

    /** Matches this deck's tempo to the other deck and lines its beats up with the other deck's. */
    fun sync(side: Side) {
        val other = if (side == Side.A) Side.B else Side.A
        val me = analysis(side)
        val them = analysis(other)
        finishScratchNow(side)
        val po = player(other)
        val pm = player(side)
        if (me == null || them == null || po == null || pm == null) {
            note = "Sync needs both songs analysed — open the song once on Auto DJ or wait a moment"
            return
        }
        // The other deck's steady tempo, without a momentary jog bend.
        val otherSpeed = 1f + decks[other]!!.pitch * range / 100f
        val pct = DjMath.syncPercent(me.bpm, them.bpm, otherSpeed)
        if (abs(pct) > range) {
            note = "Tempo too far apart (${"%.1f".format(pct)}%) for ±$range% — widen the pitch range"
            return
        }
        decks[side] = decks[side]!!.copy(pitch = pct / range, synced = true)
        val ratio = DjMath.beatRatio(me.bpm * (1.0 + pct / 100.0), them.bpm.toDouble() * otherSpeed) ?: 1.0
        // Phase: put this deck at the same position within the beat as the other deck.
        if (pm.isPlaying && po.isPlaying) {
            val error = DjMath.phaseError(me.beatAt(pm.currentPosition), them.beatAt(po.currentPosition), ratio)
            if (decks[side]!!.loopStartMs != null) {
                // Looping: slide the loop back within its own history instead of seeking.
                loopSink(side)?.shiftLoop(DjMath.loopShiftMs(error, me.beatMs))
            } else if (abs(error * me.beatMs) > 25) {
                pm.seekTo((pm.currentPosition + error * me.beatMs).roundToLong().coerceAtLeast(0L))
            }
        } else if (!pm.isPlaying && po.isPlaying) {
            dropLoop(side)
            // Paused: align to the other deck's bar so pressing play lands on the beat.
            val fo = frac(them.beatAt(po.currentPosition) * ratio / 4.0)
            val bar = Math.floor(me.beatAt(pm.currentPosition) / 4.0)
            pm.seekTo((me.firstDownbeatMs + (bar + fo) * me.barMs).roundToLong().coerceAtLeast(0L))
        }
        // Moving a playing deck costs a moment, so finish the job by ear: hold the beat from here on.
        beatLock[side] = true
        beatLock[other] = false
        lockBend[side] = 0f
        lockHoldUntil[side] = SystemClock.elapsedRealtime() + 350
        note = null
    }

    /**
     * Jog wheel. While playing, turning bends the tempo for a moment (nudge); while paused it
     * scrubs through the track like searching on a record. [degrees] is the rotation since the last call.
     */
    fun jog(side: Side, degrees: Float) {
        val p = player(side) ?: return
        if (p.isPlaying) {
            beatLock[side] = false // the hand on the jog wheel always wins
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
        finishScratchNow(side)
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
        val diff = DjMath.phaseError(a.beatAt(target), a.beatAt(p.currentPosition))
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
        finishScratchNow(side)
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
        finishScratchNow(side)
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
        val best = DjMath.bestKeyShift(me.keyIndex, theirKey)
        val d = decks[side]!!
        decks[side] = d.copy(keyShift = best, keySynced = true, keyBeforeSync = d.keyShift)
        val fits = com.cadence.player.audio.Camelot.compatibility(shiftedKey(me.keyIndex, best), theirKey) >= 0.85f
        val shifted = "Key shifted ${if (best > 0) "+" else ""}$best"
        note = when {
            !fits && best == 0 -> "These keys don't mix well and are too far apart to match"
            !fits -> "$shifted, the closest these two keys get"
            best == 0 -> "Keys already match"
            else -> shifted
        }
    }

    /** Key index after shifting by [n] semitones (keeps major/minor). */
    fun shiftedKey(keyIndex: Int, n: Int): Int = DjMath.shiftedKey(keyIndex, n)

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
        finishScratchNow(side)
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
            beatLock[side] = false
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

    /**
     * Keeps a synced deck on the beat. Corrections are small, steady tempo changes (2–4%, pitch
     * unchanged) that start when the beats are audibly apart and stop once they line up again.
     */
    private fun updateBeatLock(side: Side, now: Long) {
        val other = if (side == Side.A) Side.B else Side.A
        val me = analysis(side)
        val them = analysis(other)
        val mine = decks[side]!!
        val theirs = decks[other]!!
        val ratio = if (me == null || them == null) null else DjMath.beatRatio(
            me.bpm * (1.0 + mine.pitch * range / 100.0), them.bpm * (1.0 + theirs.pitch * range / 100.0),
        )
        if (beatLock[side] != true || me == null || them == null || ratio == null || !mine.playing || !theirs.playing ||
            mine.rolling || theirs.rolling || mine.scratching || theirs.scratching || now < lockHoldUntil[side]!!
        ) {
            lockBend[side] = 0f
            return
        }
        val errorMs = DjMath.phaseError(me.beatAt(smoothPos[side]!!.toLong()), them.beatAt(smoothPos[other]!!.toLong()), ratio) * me.beatMs
        val correcting = lockBend[side] != 0f
        val size = if (abs(errorMs) > 60) 0.04f else 0.02f
        lockBend[side] = when {
            abs(errorMs) < (if (correcting) 4.0 else 14.0) -> 0f
            errorMs > 0 -> size
            else -> -size
        }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val nowNs = System.nanoTime()
        val elapsedMs = if (lastTickNs == 0L) 16.0 else (nowNs - lastTickNs) / 1e6
        lastTickNs = nowNs
        for (side in Side.entries) {
            val p = player(side) ?: continue
            smoothPos[side] = smoothers[side]!!.update(p.currentPosition.toDouble(), p.isPlaying, p.playbackParameters.speed.toDouble(), elapsedMs)
        }
        for (side in Side.entries) player(side)?.let { updateScratch(side, it, now) }
        updateRecording(nowNs, elapsedMs)
        for (side in Side.entries) updateBeatLock(side, now)
        for (side in Side.entries) {
            val p = player(side) ?: continue
            var d = decks[side] ?: continue
            if (d.songId != null && d.hotCues.size < CUE_COUNT) {
                d = d.copy(hotCues = d.hotCues + List(CUE_COUNT - d.hotCues.size) { null }, cueLabels = NO_LABELS)
            }

            // Deck A can change song underneath us (end of track, notification skip).
            if (side == Side.A) {
                val id = p.currentMediaItem?.mediaId?.toLongOrNull()
                if (id != d.songId) d = Deck(volume = d.volume, eqHigh = d.eqHigh, eqMid = d.eqMid, eqLow = d.eqLow, filter = d.filter, slip = d.slip, vinyl = d.vinyl).withSong(id, p)
                if (id != decks[side]?.songId) {
                    endScratch(side)
                    pcm[side]?.request(id)
                }
            }

            // A track that can't be played says so instead of just staying silent.
            val error = p.playerError
            if (error !== shownError[side]) {
                shownError[side] = error
                if (error != null) note = "Can't play “${d.title}”: ${PlaybackNotices.reason(error.errorCode)}"
            }

            // Tempo: pitch fader plus any jog bend.
            if (now > bendUntil[side]!!) bend[side] = 0f
            val speed = (1f + d.pitch * range / 100f) * (1f + bend[side]!! + lockBend[side]!!)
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
            val scratch = scratches[side]
            val volume = if (scratch != null) SILENT else 1f
            if (p.volume != volume) p.volume = volume
            engine?.let { (if (side == Side.A) it.fxA else it.fxB).copyFrom(fx) }
            // The visualizer tap sits after the effects chain, so it already hears the fader level.
            if (side == Side.A) LiveAudio.deckA.gain = 1f else LiveAudio.deckB.gain = 1f

            val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: d.durationMs
            val playing = scratch?.playAfter ?: p.isPlaying
            decks[side] = d.copy(
                durationMs = dur, playing = playing, scratching = scratch != null,
                ready = p.playbackState == Player.STATE_READY, speed = (1f + d.pitch * range / 100f) * (1f + bend[side]!!),
                level = if (playing) vol else 0f,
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

    private fun frac(v: Double): Double = DjMath.frac(v)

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
        // Reuse unchanged decks so only what really changed is redrawn.
        val old = _state.value
        val a = decks[Side.A]!!.let { if (it == old.a) old.a else it }
        val b = decks[Side.B]!!.let { if (it == old.b) old.b else it }
        _state.value = State(
            active = active, a = a, b = b, crossfader = crossfader,
            sharpCurve = sharp, pitchRange = range, echoBeats = echoBeats, fxDepth = fxDepth, note = note,
            quantize = quantize, smartFader = smart, recordingSec = recorder?.let { (it.lengthMs / 1000).toInt() },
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
