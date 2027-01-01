package com.cadence.player.playback

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Brings a deck into time by playing it slightly faster or slower, like a hand on the platter.
 * Positions reported by the player jitter by some milliseconds and a new speed is only heard after the
 * sound buffer has played out, so this looks at the median of a short while and then waits before looking again.
 */
class BeatLock(private val settleMs: Long = 320, private val windowMs: Long = 260) {
    private val samples = ArrayList<Double>()
    private var listenFrom = 0L
    private var bendUntil = 0L
    var bending = false
        private set

    /** The last measured error in ms (positive: the deck is ahead), or null before the first measurement. */
    var errorMs: Double? = null
        private set

    /** Told about every measurement. */
    var measured: ((Double) -> Unit)? = null

    fun reset(nowMs: Long) {
        samples.clear()
        listenFrom = nowMs + settleMs
        bendUntil = 0L
        bending = false
        errorMs = null
    }

    /**
     * Feed the current error; gives back the speed factor to play at, or null to leave it alone.
     * [strongest] is the largest bend: big while nobody hears the deck, tiny once they do.
     */
    fun update(aheadMs: Double, nowMs: Long, strongest: Double, goodEnoughMs: Double = 3.0): Double? {
        if (bending) {
            if (nowMs < bendUntil) return null
            bending = false
            samples.clear()
            listenFrom = nowMs + settleMs
            return 1.0
        }
        if (nowMs < listenFrom) return null
        samples += aheadMs
        if (nowMs - listenFrom < windowMs || samples.size < 5) return null
        val middle = samples.sorted()[samples.size / 2]
        samples.clear()
        listenFrom = nowMs
        errorMs = middle
        measured?.invoke(middle)
        if (abs(middle) < goodEnoughMs) return null
        // Bend just enough, for just as long as it takes to make up the difference.
        val size = (abs(middle) / 400.0).coerceIn(0.002, strongest)
        bending = true
        bendUntil = nowMs + (abs(middle) / size).roundToInt().coerceIn(60, 2500)
        return if (middle > 0) 1.0 - size else 1.0 + size
    }
}
