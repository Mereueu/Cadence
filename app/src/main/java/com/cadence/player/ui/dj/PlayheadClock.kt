package com.cadence.player.ui.dj

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.cadence.player.playback.PositionSmoother

/**
 * A playhead that moves evenly on every frame. Read [ms] while drawing (or in a graphicsLayer),
 * not in composition: then only the moving part is redrawn, never the whole screen.
 */
@Stable
class PlayheadClock {
    private val smoother = PositionSmoother()
    private var lastNs = 0L

    var ms by mutableDoubleStateOf(0.0)
        private set

    fun frame(nowNs: Long, measuredMs: Long, playing: Boolean, speed: Float) {
        val elapsed = if (lastNs == 0L) 0.0 else (nowNs - lastNs) / 1e6
        lastNs = nowNs
        ms = smoother.update(measuredMs.toDouble(), playing, speed.toDouble(), elapsed)
    }

    /** Follows a position that a hand is moving: exactly, without smoothing. */
    fun follow(nowNs: Long, positionMs: Long) {
        smoother.reset()
        lastNs = nowNs
        ms = positionMs.toDouble()
    }

    fun set(positionMs: Long) {
        smoother.reset()
        lastNs = 0L
        ms = positionMs.toDouble()
    }
}

/**
 * A clock following [position]. It runs only while [playing], so a paused screen costs nothing;
 * [pausedAt] is where to stand still.
 */
@Composable
fun rememberPlayheadClock(playing: Boolean, speed: Float, pausedAt: Long, position: () -> Long): PlayheadClock {
    val clock = remember { PlayheadClock() }
    val read by rememberUpdatedState(position)
    val currentSpeed by rememberUpdatedState(speed)
    if (playing) {
        LaunchedEffect(clock) {
            while (true) withFrameNanos { now -> clock.frame(now, read(), true, currentSpeed) }
        }
    } else {
        LaunchedEffect(clock, pausedAt) { clock.set(pausedAt) }
    }
    return clock
}
