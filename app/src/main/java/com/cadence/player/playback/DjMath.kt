package com.cadence.player.playback

import com.cadence.player.audio.Camelot
import kotlin.math.abs
import kotlin.math.roundToLong

/** The beat, tempo and key arithmetic behind the DJ decks. Pure functions, covered by unit tests. */
object DjMath {

    fun frac(v: Double): Double = v - Math.floor(v)

    /** Wraps a difference in beats to −0.5..0.5, the shortest way round. */
    fun wrapBeat(diff: Double): Double {
        val f = frac(diff)
        return if (f >= 0.5) f - 1.0 else f
    }

    /** Pitch change in percent that brings [myBpm] to the other deck's tempo (allowing half/double time). */
    fun syncPercent(myBpm: Float, theirBpm: Float, theirSpeed: Float): Float =
        (Camelot.tempoRatio(myBpm, theirBpm * theirSpeed) - 1f) * 100f

    /**
     * How many of my beats pass during one of theirs: 1 normally, 2 or 0.5 when the decks run at
     * double or half time. Returns null when the tempos do not match at all.
     */
    fun beatRatio(myBpm: Double, theirBpm: Double, tolerance: Double = 0.004): Double? {
        if (myBpm <= 0.0 || theirBpm <= 0.0) return null
        val r = myBpm / theirBpm
        return doubleArrayOf(1.0, 2.0, 0.5).firstOrNull { abs(r / it - 1.0) < tolerance }
    }

    /**
     * How far I am from the other deck's beat, in my beats: positive means I have to move forward.
     * [myBeat] and [theirBeat] are beat positions counted from each track's first downbeat.
     */
    fun phaseError(myBeat: Double, theirBeat: Double, ratio: Double = 1.0): Double =
        wrapBeat(theirBeat * ratio - myBeat)

    /** A loop can only slide back into audio that has already played, so shift by the equivalent earlier beat. */
    fun loopShiftMs(phaseErrorBeats: Double, beatMs: Double): Double {
        val shift = phaseErrorBeats * beatMs
        return if (shift > 0) shift - beatMs else shift
    }

    /** Key index after shifting by [n] semitones (keeps major/minor). */
    fun shiftedKey(keyIndex: Int, n: Int): Int {
        val minor = keyIndex >= 12
        val root = Math.floorMod(keyIndex % 12 + n, 12)
        return if (minor) root + 12 else root
    }

    /** Fewest semitones (−3..3) that make [myKey] mix harmonically with [theirKey]. */
    fun bestKeyShift(myKey: Int, theirKey: Int): Int =
        listOf(0, 1, -1, 2, -2, 3, -3).maxByOrNull { n ->
            Camelot.compatibility(shiftedKey(myKey, n), theirKey) * 10f - abs(n) * 0.3f
        } ?: 0

    /** Time of beat number [n]. */
    fun beatTime(firstDownbeatMs: Long, beatMs: Double, n: Double): Long =
        (firstDownbeatMs + n * beatMs).roundToLong().coerceAtLeast(0L)
}

/**
 * Turns the player's reported position, which arrives in small uneven steps, into one that moves
 * evenly from frame to frame. Real jumps (seeks, loop repeats) are followed at once.
 */
class PositionSmoother {
    private var estimate = Double.NaN

    fun update(measuredMs: Double, playing: Boolean, speed: Double, elapsedMs: Double): Double {
        val predicted = estimate + elapsedMs * speed
        val error = measuredMs - predicted
        estimate = if (estimate.isNaN() || !playing || abs(error) > SNAP_MS) measuredMs else predicted + error * GAIN
        return estimate
    }

    fun reset() {
        estimate = Double.NaN
    }

    private companion object {
        const val SNAP_MS = 45.0
        const val GAIN = 0.08
    }
}
