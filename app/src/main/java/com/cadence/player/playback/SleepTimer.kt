package com.cadence.player.playback

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Gives app-wide code access to the service's player while the service is alive. */
object PlaybackBridge {
    @Volatile
    var player: Player? = null
}

/** Pauses playback after a delay, fading the volume out over the last few seconds. */
object SleepTimer {
    private const val FADE_MS = 8_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    /** How far the timer has turned the music down (1 = not at all). Auto DJ and the decks apply it. */
    @Volatile var level = 1f
        private set

    private fun set(value: Float) {
        level = value   // applied inside the sound by AutoDj and ManualDj, never as the player's volume
    }

    private val _endsAt = MutableStateFlow<Long?>(null)
    /** Wall-clock time (ms) at which playback will stop, or null when no timer is set. */
    val endsAt: StateFlow<Long?> = _endsAt.asStateFlow()

    fun start(minutes: Int) {
        cancel()
        val duration = minutes * 60_000L
        _endsAt.value = System.currentTimeMillis() + duration
        job = scope.launch {
            delay((duration - FADE_MS).coerceAtLeast(0))
            if (PlaybackBridge.player?.isPlaying == true) {
                fadeOut()
            } else {
                delay(FADE_MS)
                PlaybackBridge.player?.pause()
            }
            _endsAt.value = null
        }
    }

    /**
     * Sleep mode: lowers the volume slowly over the whole duration (to ~35 %),
     * then fades out completely and pauses.
     */
    fun startGradual(minutes: Int) {
        cancel()
        val duration = minutes * 60_000L
        _endsAt.value = System.currentTimeMillis() + duration
        job = scope.launch {
            val start = System.currentTimeMillis()
            while (true) {
                val t = ((System.currentTimeMillis() - start).toFloat() / (duration - FADE_MS)).coerceIn(0f, 1f)
                if (PlaybackBridge.player?.isPlaying == true) set(1f - t * 0.65f)
                if (t >= 1f) break
                delay(5_000)
            }
            fadeOut()
            _endsAt.value = null
        }
    }

    private suspend fun fadeOut() {
        val from = level
        for (i in 1..40) {
            set(from * (1f - i / 40f))
            delay(FADE_MS / 40)
        }
        PlaybackBridge.player?.pause()
        set(1f)
    }

    fun cancel() {
        job?.cancel()
        job = null
        if (level < 1f) set(1f)
        _endsAt.value = null
    }
}
