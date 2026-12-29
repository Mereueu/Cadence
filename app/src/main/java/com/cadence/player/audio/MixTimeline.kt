package com.cadence.player.audio

import kotlin.math.abs

/** Everything recorded is 48 kHz stereo. */
const val MIX_RATE = 48000

/**
 * The last few seconds of what one deck has sent to its audio output. Songs come in at their own
 * sample rate and are converted on the way in, without a break between buffers.
 */
class TapStream(seconds: Int = 6) {
    private val size = seconds * MIX_RATE
    private val data = FloatArray(size * 2)
    private var step = 1.0
    private var phase = 0.0
    private var l0 = 0f; private var r0 = 0f

    /** Frames written since the start (48 kHz). */
    @Volatile var written = 0L
        private set

    /** Adds [n] frames that [left] and [right] read out, recorded at [rate]. */
    inline fun put(n: Int, rate: Int, left: (Int) -> Float, right: (Int) -> Float) {
        for (i in 0 until n) push(left(i), right(i), rate)
        commit()
    }

    private var pending = 0L

    @PublishedApi internal fun push(l: Float, r: Float, rate: Int) {
        step = rate.toDouble() / MIX_RATE
        while (phase < 1.0) {
            val t = phase.toFloat()
            val at = ((pending % size) * 2).toInt()
            data[at] = l0 + (l - l0) * t
            data[at + 1] = r0 + (r - r0) * t
            pending++
            phase += step
        }
        phase -= 1.0
        l0 = l; r0 = r
    }

    @PublishedApi internal fun commit() {
        written = pending
    }

    /** One sample between frames, or 0 where nothing is (or is no longer) available. */
    fun read(index: Double, channel: Int): Float {
        val i = Math.floor(index).toLong()
        val w = written
        if (i < 0 || i + 1 >= w || i < w - size + 64) return 0f
        val a = data[((i % size) * 2).toInt() + channel]
        val b = data[(((i + 1) % size) * 2).toInt() + channel]
        return a + (b - a) * (index - i).toFloat()
    }
}

/** Remembers which frame of a stream was being heard at which moment. */
class PositionLog(private val size: Int = 512) {
    private val time = LongArray(size)
    private val index = DoubleArray(size)
    private val moving = BooleanArray(size)
    private var count = 0L

    /** Notes that [frame] is being heard now, or, when not [playing], that the deck stands still there. */
    @Synchronized fun add(timeNs: Long, frame: Double, playing: Boolean = true) {
        moving[(count % size).toInt()] = playing
        time[(count % size).toInt()] = timeNs
        index[(count % size).toInt()] = frame
        count++
    }

    /** The frame heard at [timeNs], or NaN in silence. Between two notes it is worked out from both. */
    @Synchronized fun at(timeNs: Long): Double {
        val oldest = maxOf(0L, count - size)
        var i = count - 1
        while (i >= oldest && time[(i % size).toInt()] > timeNs) i--
        if (i < oldest) return Double.NaN
        val t0 = time[(i % size).toInt()]
        val f0 = index[(i % size).toInt()]
        if (!moving[(i % size).toInt()]) {
            if (i == count - 1) return Double.NaN
            // It started between two notes: work back to the exact moment.
            val n = ((i + 1) % size).toInt()
            val back = index[n] - (time[n] - timeNs) * (MIX_RATE / 1e9)
            return if (moving[n] && back >= f0 && time[n] - t0 < STALE_NS) back else Double.NaN
        }
        val on = f0 + (timeNs - t0) * (MIX_RATE / 1e9)
        if (i == count - 1) return if (timeNs - t0 < STALE_NS) on else Double.NaN
        val t1 = time[((i + 1) % size).toInt()]
        val f1 = index[((i + 1) % size).toInt()]
        if (!moving[((i + 1) % size).toInt()]) return if (on <= f1) on else Double.NaN
        if (t1 - t0 > STALE_NS) return on
        val expected = f0 + (t1 - t0) * (MIX_RATE / 1e9)
        // The two notes agree: blend. They don't: the deck jumped, so hold on to the earlier one.
        return if (abs(f1 - expected) < 1500) f0 + (f1 - f0) * (timeNs - t0) / (t1 - t0) else on
    }

    private companion object { const val STALE_NS = 400_000_000L }
}

/** Volume changes that happen outside the recorded stream (a deck falls silent under a scratch). */
class GainLog {
    private val events = ArrayDeque<Pair<Long, Float>>()

    @Synchronized fun set(timeNs: Long, gain: Float) {
        if (events.lastOrNull()?.second == gain) return
        events.addLast(timeNs to gain)
        while (events.size > 256) events.removeFirst()
    }

    @Synchronized fun at(timeNs: Long): Float = events.lastOrNull { it.first <= timeNs }?.second ?: 1f
}

/** One deck in the recording: plays its stream back exactly as it was heard. */
class MixLane(val stream: TapStream = TapStream(), val log: PositionLog = PositionLog(), val gains: GainLog = GainLog()) {
    private var pos = Double.NaN
    private var old = 0.0
    private var oldLeft = 0
    private var level = 0f

    /** Adds [n] frames starting at [timeNs] to [out] (stereo). */
    fun render(out: FloatArray, n: Int, timeNs: Long) {
        // A millisecond at a time, so a deck comes in exactly when it did.
        var i = 0
        while (i < n) {
            piece(out, i, minOf(PIECE, n - i), timeNs + i * 1_000_000_000L / MIX_RATE)
            i += PIECE
        }
    }

    private fun piece(out: FloatArray, from: Int, n: Int, timeNs: Long) {
        val want = log.at(timeNs)
        val on = !want.isNaN()
        if (on) {
            if (pos.isNaN()) pos = want
            else if (abs(want - pos) > JUMP) {
                old = pos
                oldLeft = FADE
                pos = want
            }
        } else if (level <= 0f) {
            pos = Double.NaN
            return
        }
        // Small differences are taken up by running a hair faster or slower, far below hearing.
        val step = if (on) 1.0 + ((want - pos) / (MIX_RATE * 0.5)).coerceIn(-0.002, 0.002) else 1.0
        val target = if (on) gains.at(timeNs) else 0f
        for (i in 0 until n) {
            level += (target - level).coerceIn(-1f / FADE, 1f / ATTACK)
            for (c in 0..1) {
                var s = stream.read(pos, c)
                if (oldLeft > 0) {
                    val w = oldLeft.toFloat() / FADE
                    s = s * (1 - w) + stream.read(old, c) * w
                }
                out[(from + i) * 2 + c] += s * level
            }
            pos += step
            if (oldLeft > 0) { old += 1.0; oldLeft-- }
        }
    }

    private companion object {
        const val PIECE = MIX_RATE / 1000
        /** More than 15 ms apart is a real jump (a cue, a loop, a new song). */
        const val JUMP = MIX_RATE * 0.015
        const val FADE = MIX_RATE / 200
        /** Half a millisecond: enough against clicks, too short to blunt a kick drum. */
        const val ATTACK = MIX_RATE / 2000
    }
}

/** Keeps two loud decks together from distorting: untouched up to −2 dB, then rounded off smoothly. */
fun softLimit(x: Float): Float {
    val a = abs(x)
    if (a <= 0.8f) return x
    val over = a - 0.8f
    val y = 0.8f + 0.2f * (over / (over + 0.2f))
    return if (x < 0) -y else y
}
