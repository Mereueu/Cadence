package com.cadence.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sign

/** Decoded audio that can be read at any point, forwards or backwards. */
interface PcmSource {
    val sampleRate: Int
    /** Frames that can be read so far (grows while the song is still being decoded). */
    val frames: Long
    /** One sample, −1..1. [channel] is 0 or 1; [frame] is always within 0 until [frames]. */
    fun sample(frame: Long, channel: Int): Float
}

/**
 * Where the hand has moved the record to, and how fast it is moving. Touch events arrive unevenly
 * (every 4–16 ms), so the speed is measured over a short window rather than between two events.
 */
class HandTracker {
    private val t = LongArray(SIZE)
    private val p = DoubleArray(SIZE)
    private var count = 0

    fun start(positionSec: Double, timeNs: Long) {
        count = 0
        add(positionSec, timeNs)
    }

    /** Adds a position and returns the hand's speed there (1 = the record's normal speed). */
    fun add(positionSec: Double, timeNs: Long): Double {
        t[count % SIZE] = timeNs
        p[count % SIZE] = positionSec
        count++
        val last = count - 1
        var i = last
        while (i > 0 && last - i < SIZE - 1 && timeNs - t[i % SIZE] < WINDOW_NS) i--
        val dt = (timeNs - t[i % SIZE]) / 1e9
        return if (dt < 0.001) 0.0 else ((positionSec - p[i % SIZE]) / dt).coerceIn(-ScratchVoice.MAX_SPEED, ScratchVoice.MAX_SPEED)
    }

    private companion object {
        const val SIZE = 16
        const val WINDOW_NS = 11_000_000L
    }
}

/**
 * Plays a song like a record under a hand: held still it falls silent, pushed or pulled it plays at
 * exactly the speed of the hand in either direction, and let go it spins back up to normal speed
 * (or, after a hard flick backwards, slows down and turns round first, like a real platter).
 *
 * [render] runs on the audio thread; everything else may be called from the main thread.
 * Positions are in seconds of the song, speeds are relative to normal playback.
 */
class ScratchVoice(private val outRate: Int) {

    private class Hand(val position: Double, val speed: Double, val timeNs: Long)

    private sealed interface Cmd
    private class Touch(val source: PcmSource, val position: Double, val speed: Double, val fresh: Boolean) : Cmd
    private class Release(val speed: Double) : Cmd
    private class Align(val position: Double) : Cmd
    private class Finish(val seconds: Double) : Cmd

    private val commands = java.util.concurrent.ConcurrentLinkedQueue<Cmd>()
    @Volatile private var hand = Hand(0.0, 0.0, 0L)
    /** Speed to settle at once the hand has let go. Follows the pitch fader. */
    @Volatile var playSpeed = 1.0

    // Published after every block.
    private class Out(val position: Double, val speed: Double, val timeNs: Long)
    @Volatile private var out = Out(0.0, 0.0, 0L)
    /** True from the touch until the voice has faded out. */
    @Volatile var active = false
        private set
    /** True once the record runs at its normal speed again after being let go. */
    @Volatile var settled = false
        private set

    // Audio-thread state.
    private var source: PcmSource? = null
    private var pos = 0.0
    private var vel = 0.0
    private var held = false
    private var gain = 0.0
    private var gainStep = 0.0
    private var finishing = false
    private var oldPos = 0.0
    private var oldLeft = 0
    private val oldLen = (outRate * 0.008).toInt().coerceAtLeast(1)

    // ------------------------------------------------------------------ main thread

    /**
     * A hand lands on the record at [positionSec], which was running at [speed]. [fresh] is false
     * when it is caught again while still spinning from the last scratch.
     */
    fun touch(source: PcmSource, positionSec: Double, speed: Double, timeNs: Long, fresh: Boolean = true) {
        hand = Hand(positionSec, 0.0, timeNs)
        if (fresh) out = Out(positionSec, 0.0, timeNs)
        active = true
        settled = false
        commands.add(Touch(source, positionSec, speed, fresh))
    }

    fun move(positionSec: Double, speed: Double, timeNs: Long) {
        hand = Hand(positionSec, speed, timeNs)
    }

    /** The hand lets go; the record goes on to [speed] (0 for a stopped deck). */
    fun release(speed: Double) {
        playSpeed = speed
        commands.add(Release(speed))
    }

    /** Moves the needle a little without a click, to line up with the player before handing over. */
    fun align(positionSec: Double) {
        commands.add(Align(positionSec))
    }

    fun finish(seconds: Double) {
        commands.add(Finish(seconds))
    }

    /** Where the needle is at [nowNs], in seconds. */
    fun positionAt(nowNs: Long): Double {
        val o = out
        return (o.position + o.speed * ((nowNs - o.timeNs) / 1e9).coerceIn(0.0, 0.05)).coerceAtLeast(0.0)
    }

    val speed: Double get() = out.speed

    // ------------------------------------------------------------------ audio thread

    /** Writes [n] stereo frames of 16-bit audio to [buffer]. Returns false if there was nothing to play. */
    fun render(buffer: ShortArray, n: Int, nowNs: Long): Boolean {
        while (true) {
            when (val c = commands.poll() ?: break) {
                is Touch -> {
                    if (c.fresh || source == null) {
                        // Still fading out from the last scratch: glide to the new place.
                        if (source === c.source && gain > 0.0) { oldPos = pos; oldLeft = oldLen }
                        pos = c.position
                        vel = c.speed
                    }
                    source = c.source
                    held = true
                    finishing = false
                    gainStep = 1.0 / (outRate * 0.004)
                    active = true
                }
                is Release -> held = false
                is Align -> if (abs(c.position - pos) > 0.0005) {
                    oldPos = pos
                    oldLeft = oldLen
                    pos = c.position
                }
                is Finish -> {
                    finishing = true
                    gainStep = -1.0 / (outRate * c.seconds).coerceAtLeast(1.0)
                }
            }
        }
        val src = source
        if (src == null) return false
        val total = src.frames
        val ratio = src.sampleRate.toDouble() / outRate
        val lengthSec = total.toDouble() / src.sampleRate
        var i = 0
        while (i < n) {
            val block = minOf(BLOCK, n - i)
            val dt = block.toDouble() / outRate
            val v0 = vel
            vel = nextSpeed(nowNs + (i * 1e9 / outRate).toLong(), dt)
            val step = (vel - v0) / block
            for (k in 0 until block) {
                val v = v0 + step * k
                gain = (gain + gainStep).coerceIn(0.0, 1.0)
                // A needle that barely moves makes hardly any sound.
                val x = (abs(v) / QUIET_BELOW).coerceAtMost(1.0)
                val level = gain * x * x * (3 - 2 * x)
                val at = pos * src.sampleRate
                for (c in 0..1) {
                    var s = if (level > 0.0) read(src, total, at, c, abs(v) * ratio) else 0.0
                    if (oldLeft > 0) {
                        val w = oldLeft.toDouble() / oldLen
                        s = s * (1 - w) + read(src, total, oldPos * src.sampleRate, c, abs(v) * ratio) * w
                    }
                    buffer[(i + k) * 2 + c] = (s * level * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                }
                pos += v / outRate
                if (oldLeft > 0) { oldPos += v / outRate; oldLeft-- }
                if (pos < 0.0) { pos = 0.0; vel = 0.0 } else if (pos > lengthSec) { pos = lengthSec; vel = 0.0 }
            }
            i += block
        }
        out = Out(pos, vel, nowNs + (n * 1e9 / outRate).toLong())
        settled = !held && abs(vel - playSpeed) < 0.01
        if (finishing && gain <= 0.0) {
            source = null
            finishing = false
            settled = false
            active = commands.any { it is Touch }
        }
        return true
    }

    private fun nextSpeed(nowNs: Long, dt: Double): Double {
        if (!held) {
            // The motor pulls the platter back to speed with a constant force.
            val d = playSpeed - vel
            val most = TORQUE * dt
            return if (abs(d) <= most) playSpeed else vel + sign(d) * most
        }
        // Follow the hand. Between touch events carry on at its last speed for a moment, then
        // settle on the exact spot where the finger stopped.
        val h = hand
        val age = ((nowNs - h.timeNs) / 1e9).coerceAtLeast(0.0)
        val fade = (1.0 - (age - 0.024) / 0.03).coerceIn(0.0, 1.0)
        val target = h.position + h.speed * minOf(age, 0.024) * fade
        val targetSpeed = if (age < 0.024) h.speed else 0.0
        val a = FOLLOW * FOLLOW * (target - pos) + 2 * FOLLOW * (targetSpeed - vel)
        return (vel + a * dt).coerceIn(-MAX_SPEED, MAX_SPEED)
    }

    /** Smooth interpolation; when the record runs fast, averages so the treble doesn't turn to grit. */
    private fun read(src: PcmSource, total: Long, at: Double, c: Int, framesPerStep: Double): Double {
        if (framesPerStep > 1.4) {
            val points = ceil(framesPerStep).toInt().coerceAtMost(12)
            var sum = 0.0
            for (j in 0 until points) sum += linear(src, total, at + ((j + 0.5) / points - 0.5) * framesPerStep, c)
            return sum / points
        }
        val f = Math.floor(at)
        val t = at - f
        val i = f.toLong()
        val a = one(src, total, i - 1, c); val b = one(src, total, i, c)
        val d = one(src, total, i + 1, c); val e = one(src, total, i + 2, c)
        return b + 0.5 * t * (d - a + t * (2 * a - 5 * b + 4 * d - e + t * (3 * (b - d) + e - a)))
    }

    private fun linear(src: PcmSource, total: Long, at: Double, c: Int): Double {
        val f = Math.floor(at)
        val a = one(src, total, f.toLong(), c)
        return a + (one(src, total, f.toLong() + 1, c) - a) * (at - f)
    }

    private fun one(src: PcmSource, total: Long, i: Long, c: Int): Double =
        if (i < 0 || i >= total) 0.0 else src.sample(i, c).toDouble()

    companion object {
        /** One turn of a 33⅓ rpm record takes this many seconds. */
        const val SECONDS_PER_TURN = 1.8
        const val MAX_SPEED = 24.0
        private const val BLOCK = 32
        /** How tightly the needle follows the hand (rad/s). */
        private const val FOLLOW = 2 * PI * 26
        /** Speed gained per second by a released platter: stop → normal in about 80 ms. */
        private const val TORQUE = 12.0
        private const val QUIET_BELOW = 0.06
    }
}
