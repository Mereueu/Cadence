package com.cadence.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScratchVoiceTest {
    private val rate = 48000
    private val burst = 192

    /** A song in which the sound itself tells how fast it is played: a steady 500 Hz tone. */
    private class Tone(override val sampleRate: Int, seconds: Int) : PcmSource {
        override val frames = sampleRate.toLong() * seconds
        override fun sample(frame: Long, channel: Int) = (0.5 * sin(2 * PI * 500 * frame / sampleRate)).toFloat()
    }

    private inner class Deck(sourceRate: Int = 44100) {
        val voice = ScratchVoice(rate)
        val song = Tone(sourceRate, 60)
        val buffer = ShortArray(burst * 2)
        val sound = ArrayList<Short>()
        var ns = 1_000_000_000L

        /** Runs for [seconds]; [hand] gives the finger's place at each touch event (every 8 ms). */
        fun run(seconds: Double, hand: ((Double) -> Double)? = null) {
            val tracker = HandTracker()
            val bursts = (seconds * rate / burst).toInt()
            var nextEvent = 0.0
            for (b in 0 until bursts) {
                val t = b * burst.toDouble() / rate
                if (hand != null && t >= nextEvent) {
                    if (b == 0) tracker.start(hand(0.0), ns) else voice.move(hand(t), tracker.add(hand(t), ns), ns)
                    nextEvent += 0.008
                }
                buffer.fill(0)
                voice.render(buffer, burst, ns)
                for (i in 0 until burst) sound.add(buffer[i * 2])
                ns += (burst * 1e9 / rate).toLong()
            }
        }

        /** Loudest sample of the last [seconds]. */
        fun loudness(seconds: Double) = sound.takeLast((seconds * rate).toInt()).maxOf { abs(it.toInt()) }

        /** Pitch of the last [seconds], from how often the wave crosses zero. */
        fun hz(seconds: Double): Double {
            val s = sound.takeLast((seconds * rate).toInt())
            return s.zipWithNext().count { (a, b) -> a < 0 && b >= 0 } / seconds
        }

        /** Largest jump from one sample to the next: a click would show up here. */
        fun roughest() = sound.zipWithNext().maxOf { (a, b) -> abs(a - b) }

        val position get() = voice.positionAt(ns)
    }

    @Test
    fun aHandHoldingTheRecordStopsTheSound() {
        val d = Deck()
        d.voice.touch(d.song, 10.0, 1.0, d.ns)
        d.run(0.4) { 10.0 }
        assertTrue("still ${d.loudness(0.2)}", d.loudness(0.2) < 40)
        assertEquals(10.0, d.position, 0.001)
    }

    @Test
    fun theSoundFollowsTheHandForwardsAndBackwards() {
        for (speed in listOf(1.0, 2.0, 0.5, -1.0, -2.0)) {
            val d = Deck()
            d.voice.touch(d.song, 20.0, 1.0, d.ns)
            d.run(0.8) { t -> 20.0 + speed * t }
            assertEquals("pitch at $speed", 500 * abs(speed), d.hz(0.4), 500 * abs(speed) * 0.03 + 3)
            assertEquals("place at $speed", 20.0 + speed * 0.8, d.position, 0.02)
        }
    }

    @Test
    fun quickBackAndForthStaysUnderTheFinger() {
        // A baby scratch: 5 strokes a second over about a tenth of a turn.
        val d = Deck()
        val hand = { t: Double -> 15.0 + 0.09 * sin(2 * PI * 5 * t) }
        d.voice.touch(d.song, 15.0, 1.0, d.ns)
        var worst = 0.0
        val tracker = HandTracker()
        for (b in 0 until 400) {
            val t = b * burst.toDouble() / rate
            if (b % 2 == 0) { if (b == 0) tracker.start(hand(t), d.ns) else d.voice.move(hand(t), tracker.add(hand(t), d.ns), d.ns) }
            d.voice.render(d.buffer, burst, d.ns)
            d.ns += (burst * 1e9 / rate).toLong()
            if (t > 0.2) worst = maxOf(worst, abs(d.position - hand(t + burst.toDouble() / rate)))
        }
        // 20 ms of song is a 4° turn of the platter.
        assertTrue("up to ${worst * 1000} ms behind the finger", worst < 0.020)
    }

    @Test
    fun lettingGoSpinsBackToNormalSpeed() {
        val d = Deck()
        d.voice.touch(d.song, 10.0, 1.0, d.ns)
        d.run(0.3) { 10.0 }
        d.voice.release(1.0)
        d.run(0.06)
        assertTrue(!d.voice.settled)
        d.run(0.4)
        assertTrue(d.voice.settled)
        assertEquals(500.0, d.hz(0.2), 6.0)
    }

    @Test
    fun aHardFlickBackSpinsAndTurnsRound() {
        val d = Deck()
        d.voice.touch(d.song, 30.0, 1.0, d.ns)
        d.run(0.2) { t -> 30.0 - 6 * t }
        d.voice.release(1.0)
        d.run(0.3)
        assertTrue("still spinning back", d.voice.speed < -1.0)
        d.run(0.6)
        assertEquals(1.0, d.voice.speed, 0.01)
    }

    @Test
    fun aStoppedDeckStaysWhereTheHandLeftIt() {
        val d = Deck()
        d.voice.touch(d.song, 5.0, 0.0, d.ns)
        d.run(0.5) { t -> 5.0 + minOf(t, 0.3) }
        d.voice.release(0.0)
        d.run(0.3)
        assertEquals(5.3, d.position, 0.01)
        assertTrue(d.loudness(0.1) < 40)
    }

    @Test
    fun noClicksAnywhere() {
        val d = Deck()
        d.voice.touch(d.song, 10.0, 1.0, d.ns)
        d.run(0.5) { t -> 10.0 + 0.05 * sin(2 * PI * 4 * t) }
        d.voice.release(1.0)
        d.run(0.4)
        d.voice.align(d.position + 0.012)
        d.run(0.1)
        d.voice.finish(0.03)
        d.run(0.1)
        assertTrue(!d.voice.active)
        assertEquals(0, d.loudness(0.03))
        // The tone itself moves at most about 1100 per sample at normal speed, 1.3 times that here.
        assertTrue("jump of ${d.roughest()}", d.roughest() < 2600)
    }

    @Test
    fun theEndsOfTheSongAreSafe() {
        val d = Deck()
        d.voice.touch(d.song, 0.1, 1.0, d.ns)
        d.run(0.5) { t -> 0.1 - 2 * t }
        assertEquals(0.0, d.position, 0.02)
        d.voice.touch(d.song, 59.9, 1.0, d.ns)
        d.run(0.5) { t -> 59.9 + 2 * t }
        assertTrue(d.position <= 60.0)
    }
}
