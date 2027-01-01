package com.cadence.player.playback

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.cadence.player.audio.AnalysisManager
import com.cadence.player.audio.DjFxProcessor
import com.cadence.player.audio.LiveAudio
import com.cadence.player.audio.WaveDetailStore
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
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

/** Evens out loudness between songs (only ever turns loud songs down, never boosts). */
object Normalizer {
    private const val TARGET = 0.11f
    private var prefs: android.content.SharedPreferences? = null

    @Volatile var enabled = false
        set(value) {
            field = value
            prefs?.edit()?.putBoolean("normalize", value)?.apply()
        }

    fun load(context: Context) {
        val p = context.getSharedPreferences("auto_dj", Context.MODE_PRIVATE)
        prefs = p
        enabled = p.getBoolean("normalize", false)
    }

    fun gainFor(songId: Long?): Float {
        if (!enabled || songId == null) return 1f
        val a = AnalysisManager.get(songId) ?: run {
            if (songId > 0) AnalysisManager.requestUrgent(songId)
            return 1f
        }
        return (TARGET / a.loudness.coerceAtLeast(0.01f)).coerceIn(0.35f, 1f)
    }
}

/**
 * A two-deck DJ. While deck A (the session's player) plays the current song, deck B gets the next one ready
 * the way a DJ does in the headphones: it plays along unheard, at the same tempo, until its beats sit on top
 * of deck A's. Only then does the mix begin, on a phrase, with the EQ moves of [MixCurves]. Afterwards
 * deck A takes the song over at exactly the same place, unheard as well, and its tempo drifts back to normal.
 */
@OptIn(UnstableApi::class)
object AutoDj {

    enum class Style(val label: String) {
        AUTO("Auto"),
        BLEND("Smooth EQ"),
        BASS_SWAP("Bass swap"),
        FILTER("Filter sweep"),
        ECHO("Echo out"),
        CUT("Cut"),
    }

    enum class Phase { IDLE, PLANNED, LOADING, MIXING, SETTLING, HANDOFF }

    data class Config(
        val enabled: Boolean = false,
        val style: Style = Style.AUTO,
        val maxBars: Int = 16,
        val beatMatch: Boolean = true,
        val maxTempoPct: Int = 8,
        /** Start incoming songs where the intro ends (no slow build-ups), used by Gym mode. */
        val skipIntros: Boolean = false,
    )

    data class Plan(
        val fromId: Long,
        val toId: Long,
        val fromIndex: Int,
        val toIndex: Int,
        val outStartMs: Long,
        val lengthMs: Long,
        val inStartMs: Long,
        val speed: Float,
        val style: Style,
        val bars: Int,
        val beatMatched: Boolean,
        val keyScore: Float?,
        val analysed: Boolean,
    )

    data class State(
        val config: Config = Config(),
        val phase: Phase = Phase.IDLE,
        val plan: Plan? = null,
        val progress: Float = 0f,
        val manual: Boolean = false,
        val deckBPositionMs: Long = 0L,
        val deckBSpeed: Float = 1f,
        val note: String? = null,
        /** The next song is running along unheard, on the beat. */
        val linedUp: Boolean = false,
    )

    private const val TAG = "CadenceMix"

    /** How long before the mix the next song starts to run along. */
    private const val CUE_MS = 9000L
    /** Least time it takes to get a song ready and in time. */
    private const val LEAST_CUE_MS = 4200L
    /** EQ and filter moves are heard this much later than fader moves, because of the sound buffer. */
    private const val FX_DELAY_MS = 170L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var prefs: SharedPreferences? = null
    private var main: ExoPlayer? = null
    private var deck: ExoPlayer? = null
    private var loop: Job? = null

    private var config = Config()
    private var phase = Phase.IDLE
    private var plan: Plan? = null
    private var progress = 0f
    private var manualFader: Float? = null
    private var skippedFor: Long? = null
    private val lock = BeatLock().apply { measured = { Log.d(TAG, "${phase.name.lowercase()}: ${"%.1f".format(it)} ms (corrected ${"%.0f".format(Decks.tapA.correctionMs)}/${"%.0f".format(Decks.tapB.correctionMs)})") } }
    private var gridA = LocalGrid.NONE
    private var gridB = LocalGrid.NONE
    private var bStarted = false
    /**
     * 0 while deck B isn't on the beat yet, 1 once it may be heard. A song that is mixed in from its very first
     * beat has nothing to run along with beforehand, so it gets in time during the first bars of the mix.
     */
    private var gate = 1f
    private var bReseeks = 0
    /** How long a deck needs from "play" or "seek" to sound, learned from how far off it was the last time. */
    private var startLeadMs = 90.0
    private var seekLeadMs = 160.0
    private var handoffAt = 0L
    private var handoffReadyAt = 0L
    private var handoffFadeAt = 0L
    /** The speed the person chose; after a beat-matched mix the tempo drifts back to it. */
    private var glideTo: Float? = null
    private var glideLast = 1f
    private var glideAt = 0L
    /** Turns a louder incoming song down to match, then slowly lets go. */
    private var trimB = 1f
    private var trimA = 1f
    private var note: String? = null

    fun attach(context: Context, player: ExoPlayer, audioSessionId: Int) {
        val p = context.getSharedPreferences("auto_dj", Context.MODE_PRIVATE)
        prefs = p
        config = Config(
            enabled = p.getBoolean("enabled", false),
            style = runCatching { Style.valueOf(p.getString("style", Style.AUTO.name)!!) }.getOrDefault(Style.AUTO),
            maxBars = p.getInt("max_bars", 16),
            beatMatch = p.getBoolean("beat_match", true),
            maxTempoPct = p.getInt("max_tempo", 8),
            skipIntros = p.getBoolean("skip_intros", false),
        )
        startLeadMs = p.getFloat("start_lead", 90f).toDouble()
        seekLeadMs = p.getFloat("seek_lead", 160f).toDouble()
        Normalizer.load(context)
        main = player
        deck = PlayerFactory.create(context, deckB = true).also {
            it.audioSessionId = audioSessionId
            it.volume = 0f
        }
        loop?.cancel()
        loop = scope.launch {
            while (isActive) {
                runCatching { tick() }
                publish()
                delay(if (phase == Phase.IDLE || phase == Phase.PLANNED) 80L else 16L)
            }
        }
    }

    // ------------------------------------------------------------------ manual decks

    /** Deck A (the session player) and deck B, for the manual DJ decks. */
    internal val playerA: ExoPlayer? get() = main
    internal val playerB: ExoPlayer? get() = deck

    /** While true the automatic mixing is paused and [ManualDj] drives both decks. */
    @Volatile var suspended = false
        private set

    fun suspendForManual() {
        if (phase != Phase.IDLE) finish()
        plan = null
        phase = Phase.IDLE
        suspended = true
        publish()
    }

    fun resumeAfterManual() {
        suspended = false
        plan = null
        phase = Phase.IDLE
        publish()
    }

    fun release() {
        loop?.cancel()
        loop = null
        runCatching { deck?.release() }
        deck = null
        main = null
        Decks.fxA.clearEffects()
        Decks.fxB.clearEffects()
        phase = Phase.IDLE
        plan = null
        publish()
    }

    // ------------------------------------------------------------------ settings

    fun updateConfig(transform: (Config) -> Config) {
        config = transform(config)
        prefs?.edit()
            ?.putBoolean("enabled", config.enabled)
            ?.putString("style", config.style.name)
            ?.putInt("max_bars", config.maxBars)
            ?.putBoolean("beat_match", config.beatMatch)
            ?.putInt("max_tempo", config.maxTempoPct)
            ?.putBoolean("skip_intros", config.skipIntros)
            ?.apply()
        if (phase == Phase.PLANNED || phase == Phase.IDLE) plan = null
        if (!config.enabled && phase == Phase.LOADING) cancelMix()
        publish()
    }

    // ------------------------------------------------------------------ manual controls

    /** Starts a transition at the next bar. */
    fun mixNow() {
        val p = main ?: return
        if (phase != Phase.IDLE && phase != Phase.PLANNED) return
        val curId = p.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val nextIndex = p.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) {
            note = "Nothing queued after this song"
            return
        }
        val nextId = p.getMediaItemAt(nextIndex).mediaId.toLongOrNull() ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: return
        val a = AnalysisManager.get(curId)
        val base = MixPlanner.plan(a, AnalysisManager.get(nextId), curId, nextId, p.currentMediaItemIndex, nextIndex, dur, config)
        val from = p.currentPosition + LEAST_CUE_MS
        val moved = base.movedTo(a?.nextBarMs(from) ?: from, a, dur)
        if (moved == null) {
            note = "This song is nearly over"
            return
        }
        plan = moved
        skippedFor = null
        phase = Phase.PLANNED
        note = null
        publish()
    }

    /** Lengthens the running or upcoming transition by [bars] bars. */
    fun extend(bars: Int = 8) {
        val p = main ?: return
        val pl = plan ?: return
        if (phase != Phase.PLANNED && phase != Phase.LOADING && phase != Phase.MIXING) return
        if (phase == Phase.MIXING && progress > 0.4f) {
            note = "Too late to make this mix longer"
            return publish()
        }
        val a = AnalysisManager.get(pl.fromId)
        val add = ((a?.barMs ?: 2000.0) * bars).toLong()
        val dur = p.duration
        if (pl.outStartMs + pl.lengthMs + add > dur - 300) {
            note = "Not enough of this song left to extend"
        } else {
            plan = pl.copy(lengthMs = pl.lengthMs + add, bars = pl.bars + bars)
            note = "Transition extended by $bars bars"
        }
        publish()
    }

    /** Jumps straight to the next song (during a mix), or skips the planned mix. */
    fun skipTransition() {
        val p = main ?: return
        when (phase) {
            Phase.MIXING, Phase.SETTLING -> beginHandoff()
            Phase.PLANNED, Phase.LOADING -> {
                skippedFor = p.currentMediaItem?.mediaId?.toLongOrNull()
                cancelMix()
                note = "Mix skipped for this song"
            }
            else -> Unit
        }
        publish()
    }

    /** Manual crossfader 0..1 while mixing; null hands control back to the automation. */
    fun setFader(value: Float?) {
        manualFader = value?.coerceIn(0f, 1f)
        publish()
    }

    fun consumeNote() {
        note = null
        publish()
    }

    // ------------------------------------------------------------------ engine

    /** Playing, or about to: not paused by the person, a call or another app. */
    private val ExoPlayer.wantsToPlay: Boolean
        get() = playWhenReady && playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    private fun ExoPlayer.runAt(speed: Float) {
        if (abs(playbackParameters.speed - speed) > 0.0002f) playbackParameters = PlaybackParameters(speed)
    }

    private fun tick() {
        val p = main ?: return
        val d = deck ?: return
        // Loudness: normalisation if it is on, and the match between two songs in a mix.
        Decks.fxA.gain = Normalizer.gainFor(p.currentMediaItem?.mediaId?.toLongOrNull()) * trimA
        if (suspended) {
            trimA = 1f
            glideTo = null
            return
        }
        if (phase != Phase.IDLE && phase != Phase.PLANNED) Decks.fxB.gain = Normalizer.gainFor(plan?.toId) * trimB
        when (phase) {
            Phase.IDLE, Phase.PLANNED -> {
                glide(p)
                if (trimA < 1f) trimA = min(1f, trimA + 0.0025f)
                planAndPreload(p, d)
            }
            Phase.LOADING -> cueing(p, d)
            Phase.MIXING -> mixing(p, d)
            Phase.SETTLING -> settling(p, d)
            Phase.HANDOFF -> handoff(p, d)
        }
    }

    /** After a mix: back to the song's own tempo in steps too small to hear. */
    private fun glide(p: ExoPlayer) {
        val target = glideTo ?: return
        val now = SystemClock.elapsedRealtime()
        val speed = p.playbackParameters.speed
        if (abs(speed - glideLast) > 0.0005f) {   // someone chose another speed meanwhile
            glideTo = null
            return
        }
        if (now - glideAt < 600 || !p.isPlaying) return
        glideAt = now
        val step = 0.002f
        glideLast = if (abs(target - speed) <= step) target else speed + if (target > speed) step else -step
        p.playbackParameters = PlaybackParameters(glideLast)
        if (glideLast == target) glideTo = null
    }

    private fun planAndPreload(p: ExoPlayer, d: ExoPlayer) {
        if (!config.enabled) {
            // "Mix now" works without Auto DJ being on as well: its plan is kept.
            if (phase != Phase.PLANNED || plan?.fromIndex != p.currentMediaItemIndex) {
                plan = null
                phase = Phase.IDLE
                return
            }
        }
        val curId = p.currentMediaItem?.mediaId?.toLongOrNull()
        val nextIndex = p.nextMediaItemIndex
        if (curId == null || nextIndex == C.INDEX_UNSET || p.repeatMode == Player.REPEAT_MODE_ONE) {
            plan = null
            phase = Phase.IDLE
            return
        }
        val nextId = p.getMediaItemAt(nextIndex).mediaId.toLongOrNull()
        val dur = p.duration
        if (nextId == null || dur == C.TIME_UNSET || dur < 30_000 || skippedFor == curId) {
            plan = null
            phase = Phase.IDLE
            return
        }
        AnalysisManager.requestUrgent(curId, nextId)
        val a = AnalysisManager.get(curId)
        val b = AnalysisManager.get(nextId)
        val existing = plan
        if (existing == null || existing.fromId != curId || existing.toId != nextId ||
            existing.fromIndex != p.currentMediaItemIndex || (!existing.analysed && a != null && b != null)
        ) {
            if (!config.enabled) {
                plan = null
                phase = Phase.IDLE
                return
            }
            plan = MixPlanner.plan(a, b, curId, nextId, p.currentMediaItemIndex, nextIndex, dur, config)
        }
        phase = Phase.PLANNED
        var pl = plan ?: return
        val pos = p.currentPosition
        if (pos < pl.outStartMs - 60_000) return
        WaveDetailStore.request(curId)
        WaveDetailStore.request(nextId)
        if (!p.isPlaying || pos < pl.outStartMs - CUE_MS) return
        if (pos > pl.outStartMs - LEAST_CUE_MS + 200) {
            // The person jumped close to the end, or past the planned place: mix on a later bar if there is room.
            val from = pos + LEAST_CUE_MS
            pl = pl.movedTo(a?.nextBarMs(from) ?: from, a, dur) ?: return
            plan = pl
        }
        val waves = WaveDetailStore.waves.value
        gridA = a?.let { LocalGrid.of(it, waves[curId], pl.outStartMs, pl.outStartMs + pl.lengthMs) } ?: LocalGrid.NONE
        gridB = b?.let { LocalGrid.of(it, waves[nextId], max(0L, pl.inStartMs), pl.inStartMs + (pl.lengthMs * pl.speed).toLong()) } ?: LocalGrid.NONE
        trimB = if (a == null || b == null || Normalizer.enabled) 1f else (a.loudness / b.loudness.coerceAtLeast(0.01f)).coerceIn(0.6f, 1f)
        if (glideTo == null) glideLast = p.playbackParameters.speed
        bStarted = false
        bReseeks = 0
        gate = if (pl.beatMatched) 0f else 1f
        Decks.fxB.clearEffects()
        Decks.fxB.wipe()
        manualFader = null
        progress = 0f
        d.volume = 0f
        LiveAudio.deckB.gain = 0f
        d.playWhenReady = false
        d.playbackParameters = PlaybackParameters(p.playbackParameters.speed * pl.speed)
        d.setMediaItem(p.getMediaItemAt(pl.toIndex), max(0L, (placeInB(pl, pos) + 1200 * pl.speed).toLong()))
        d.prepare()
        phase = Phase.LOADING
    }

    /** Where deck B belongs while deck A is at [posA]. */
    private fun placeInB(pl: Plan, posA: Long): Double = pl.inStartMs + (posA - pl.outStartMs) * pl.speed.toDouble()

    /** How many ms deck B is ahead of where it should be. */
    private fun aheadMs(pl: Plan, posA: Long, posB: Long): Double {
        val rough = posB - placeInB(pl, posA)
        val a = AnalysisManager.get(pl.fromId)
        val b = AnalysisManager.get(pl.toId)
        if (!pl.beatMatched || a == null || b == null || abs(rough) > b.beatMs / 2) return rough
        val ratio = DjMath.beatRatio((b.bpm * pl.speed).toDouble(), a.bpm.toDouble()) ?: return rough
        return -DjMath.phaseError(gridB.beatAt(b, posB.toDouble()), gridA.beatAt(a, posA.toDouble()), ratio) * b.beatMs
    }

    /** Starts deck B at the right moment, pauses it along with deck A, and keeps it in time. */
    private fun runDeckB(p: ExoPlayer, d: ExoPlayer, pl: Plan, heard: Float) {
        val now = SystemClock.elapsedRealtime()
        val speed = p.playbackParameters.speed * pl.speed
        if (!p.wantsToPlay) {
            if (d.playWhenReady) {
                d.pause()
                d.runAt(speed)
            }
            lock.reset(now)
            return
        }
        if (!p.isPlaying || d.playbackState != Player.STATE_READY) return
        val posA = p.currentPosition
        if (!bStarted) {
            if (placeInB(pl, posA) + startLeadMs * speed >= d.currentPosition) {
                d.play()
                bStarted = true
                lock.reset(now)
            }
            return
        }
        if (!d.playWhenReady) {
            d.play()
            lock.reset(now)
            return
        }
        // A mix without matched beats only has to start at the right moment.
        if (!pl.beatMatched && heard > 0.02f) return
        val known = lock.errorMs
        val ahead = aheadMs(pl, posA, d.currentPosition)
        // Unheard, a firm push; on the air, one that nobody notices.
        lock.update(ahead, now, if (heard < 0.02f) 0.09 else if (heard < 0.25f) 0.02 else 0.004, if (heard < 0.02f) 3.0 else 7.0)
            ?.let { d.runAt((speed * it).toFloat()) }
        val error = lock.errorMs
        if (known == null && error != null) {
            if (bReseeks == 0) startLeadMs = (startLeadMs - error * 0.7).coerceIn(0.0, 400.0)
            else seekLeadMs = (seekLeadMs - error * 0.7).coerceIn(20.0, 600.0)
            if (abs(error) > 250 && heard < 0.02f && bReseeks < 2) {
                bReseeks++
                d.seekTo(max(0L, (placeInB(pl, posA) + seekLeadMs * speed).toLong()))
                d.runAt(speed)
                lock.reset(now)
            }
        }
    }

    private fun cueing(p: ExoPlayer, d: ExoPlayer) {
        val pl = plan ?: return cancelMix()
        val pos = p.currentPosition
        if (p.currentMediaItemIndex != pl.fromIndex || pos < pl.outStartMs - CUE_MS - 3000) return cancelMix()
        runDeckB(p, d, pl, 0f)
        if (pos < pl.outStartMs) return
        if (d.playbackState == Player.STATE_READY) {
            if (p.isPlaying) {
                phase = Phase.MIXING
                val off = lock.errorMs?.let { "%.1f ms off the beat".format(it) } ?: "not lined up"
                Log.i(TAG, "mix starts: ${pl.style}, ${pl.bars} bars, speed ${"%.4f".format(pl.speed)}, $off")
            }
        } else if (pos >= pl.outStartMs + 2500) {
            // The next song didn't load in time; fall back to a normal track change.
            skippedFor = pl.fromId
            cancelMix()
        }
    }

    private fun mixing(p: ExoPlayer, d: ExoPlayer) {
        val pl = plan ?: return cancelMix()
        if (p.currentMediaItemIndex == pl.toIndex) {
            // Deck A already moved on (song ended or user skipped): hand over right away.
            return beginHandoff()
        }
        val pos = p.currentPosition
        if (p.currentMediaItemIndex != pl.fromIndex || pos < pl.outStartMs - 800) return cancelMix()
        val auto = ((pos - pl.outStartMs).toFloat() / pl.lengthMs.coerceAtLeast(1)).coerceIn(0f, 1f)
        progress = manualFader ?: auto
        openGate(d)
        applyMix(pl, p, d)
        runDeckB(p, d, pl, d.volume)
        if (!p.wantsToPlay) return
        val done = if (manualFader != null) progress >= 0.995f else auto >= 1f
        if (done || pos >= p.duration - 250) {
            phase = Phase.SETTLING
            Log.i(TAG, "mix over, ${lock.errorMs?.let { "%.1f".format(it) } ?: "?"} ms off the beat")
        }
    }

    private fun openGate(d: ExoPlayer) {
        if (gate >= 1f) return
        val onBeat = bStarted && lock.errorMs?.let { abs(it) < 10 } == true && !lock.bending
        if (gate == 0f && !onBeat && progress < 0.34f && manualFader == null) return
        if (gate == 0f) Log.i(TAG, "next song comes in at ${"%.0f".format(progress * 100)}% of the mix, ${lock.errorMs?.let { "%.1f".format(it) } ?: "?"} ms off the beat")
        gate = min(1f, gate + 0.03f)   // about half a second
    }

    private fun settling(p: ExoPlayer, d: ExoPlayer) {
        // Fade out whatever is left of deck A and bring deck B fully in.
        p.volume = max(0f, p.volume - 0.06f)
        d.volume = min(1f, d.volume + 0.06f)
        LiveAudio.deckA.gain = p.volume
        LiveAudio.deckB.gain = d.volume
        if (p.volume <= 0f && d.volume >= 1f) beginHandoff()
    }

    /** Deck A loads the new song and runs along unheard until it is exactly where deck B is. */
    private fun beginHandoff() {
        val p = main ?: return
        val d = deck ?: return
        val pl = plan ?: return cancelMix()
        val userSpeed = glideTo ?: p.playbackParameters.speed
        Decks.fxA.clearEffects()
        Decks.fxA.wipe()
        Decks.fxB.clearEffects()
        p.volume = 0f
        d.volume = 1f
        LiveAudio.deckA.gain = 0f
        LiveAudio.deckB.gain = 1f
        trimA = trimB
        val speed = p.playbackParameters.speed * pl.speed
        d.runAt(speed)
        p.playbackParameters = PlaybackParameters(speed)
        glideLast = speed
        glideTo = userSpeed.takeIf { abs(it - speed) > 0.0005f }
        if (p.wantsToPlay && !d.playWhenReady) d.play()
        p.seekTo(pl.toIndex, d.currentPosition + (seekLeadMs * speed).toLong())
        bReseeks = 0
        handoffAt = SystemClock.elapsedRealtime()
        handoffReadyAt = 0L
        handoffFadeAt = 0L
        phase = Phase.HANDOFF
    }

    private fun handoff(p: ExoPlayer, d: ExoPlayer) {
        val pl = plan ?: return finish()
        val now = SystemClock.elapsedRealtime()
        if (p.currentMediaItemIndex != pl.toIndex) return finish()   // the person skipped on
        if (!p.wantsToPlay) {
            if (d.playWhenReady) d.pause()
            handoffReadyAt = 0L
            handoffAt = now
            return
        }
        if (!d.playWhenReady) d.play()
        if (handoffFadeAt != 0L) {
            // Both decks play the same sound at the same place, so this can be quick.
            val t = ((now - handoffFadeAt) / 50f).coerceIn(0f, 1f)
            p.volume = t
            d.volume = 1f - t
            LiveAudio.deckA.gain = t
            LiveAudio.deckB.gain = 1f - t
            if (t >= 1f) finish()
            return
        }
        val deckOver = d.playbackState == Player.STATE_ENDED || d.playbackState == Player.STATE_IDLE
        if (p.playbackState != Player.STATE_READY) {
            if (now - handoffAt > 8000 || deckOver) finish()
            return
        }
        if (handoffReadyAt == 0L) {
            handoffReadyAt = now
            lock.reset(now)
        }
        val ahead = (p.currentPosition - d.currentPosition).toDouble()
        val known = lock.errorMs
        val bend = lock.update(ahead, now, 0.1, 2.5)
        if (bend != null) p.runAt((glideLast * bend).toFloat())
        val error = lock.errorMs
        if (known == null && error != null) {
            seekLeadMs = (seekLeadMs - error * 0.7).coerceIn(20.0, 600.0)
            if (abs(error) > 250 && bReseeks < 2) {
                bReseeks++
                p.runAt(glideLast)
                p.seekTo(pl.toIndex, d.currentPosition + (seekLeadMs * glideLast).toLong())
                handoffReadyAt = 0L
                return
            }
        }
        val inPlace = error != null && abs(error) < 5 && abs(p.playbackParameters.speed - glideLast) < 0.0005f
        if (inPlace || deckOver || now - handoffReadyAt > 8000) {
            Log.i(TAG, "taken over after ${now - handoffAt} ms, ${error?.let { "%.1f".format(it) } ?: "?"} ms apart${if (inPlace) "" else ", not in place"}")
        }
        if (inPlace || deckOver || now - handoffReadyAt > 8000) {
            p.runAt(glideLast)
            handoffFadeAt = now
        }
    }

    private fun finish() {
        val p = main
        val d = deck
        d?.stop()
        d?.clearMediaItems()
        d?.volume = 0f
        d?.playbackParameters = PlaybackParameters(1f)
        p?.volume = 1f
        Decks.fxA.clearEffects()
        Decks.fxB.clearEffects()
        LiveAudio.deckA.gain = 1f
        LiveAudio.deckB.gain = 0f
        manualFader = null
        plan = null
        progress = 0f
        bStarted = false
        gate = 1f
        phase = Phase.IDLE
        prefs?.edit()?.putFloat("start_lead", startLeadMs.toFloat())?.putFloat("seek_lead", seekLeadMs.toFloat())?.apply()
    }

    private fun cancelMix() {
        finish()
    }

    // ------------------------------------------------------------------ transitions

    private fun applyMix(pl: Plan, p: ExoPlayer, d: ExoPlayer) {
        val beats = max(pl.bars, 1) * 4
        val clash = (pl.keyScore ?: 1f) < 0.5f
        val now = MixCurves.at(pl.style, progress, beats, clash)
        val early = if (manualFader != null) progress else progress + FX_DELAY_MS.toFloat() / pl.lengthMs.coerceAtLeast(1)
        val soon = MixCurves.at(pl.style, early, beats, clash)
        Decks.fxA.echoDelayMs = ((AnalysisManager.get(pl.fromId)?.beatMs ?: 500.0) * 0.75 / p.playbackParameters.speed).toFloat()
        Decks.fxA.echoFeedback = 0.6f
        Decks.fxA.set(soon.first)
        Decks.fxB.set(soon.second)
        p.volume = now.first.volume
        d.volume = now.second.volume * gate
        LiveAudio.deckA.gain = p.volume
        LiveAudio.deckB.gain = d.volume
    }

    private fun DjFxProcessor.set(t: Tone) {
        eqLowDb = t.lowDb
        eqMidDb = t.midDb
        eqHighDb = t.highDb
        highPassHz = t.highPassHz
        lowPassHz = t.lowPassHz
        echoWet = t.echoWet
        dryGain = t.dry
    }

    private fun publish() {
        val d = deck
        _state.value = State(
            config = config,
            phase = phase,
            plan = plan,
            progress = progress,
            manual = manualFader != null,
            deckBPositionMs = if (phase == Phase.MIXING || phase == Phase.SETTLING || phase == Phase.HANDOFF) (d?.currentPosition ?: 0L) else 0L,
            deckBSpeed = d?.playbackParameters?.speed ?: 1f,
            note = note,
            linedUp = phase == Phase.LOADING && bStarted && lock.errorMs?.let { abs(it) < 15 } == true,
        )
    }
}
