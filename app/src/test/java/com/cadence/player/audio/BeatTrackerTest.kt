package com.cadence.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Generated songs whose beats are known exactly. */
class BeatTrackerTest {
    private val rate = 11025

    private fun song(
        bpm: Double,
        startSec: Double,
        kicks: Set<Int> = (0..15).toSet(),
        hats: Double = 0.3,
        claps: Double = 0.25,
        offBeatBass: Double = 0.0,
        seconds: Int = 120,
    ): FloatArray {
        val x = FloatArray(seconds * rate)
        val rnd = Random(1)
        val noise = FloatArray(rate) { rnd.nextFloat() * 2 - 1 }
        val hiss = FloatArray(rate) { if (it < 4) 0f else (noise[it] - 4 * noise[it - 1] + 6 * noise[it - 2] - 4 * noise[it - 3] + noise[it - 4]) / 8f }
        fun add(at: Double, length: Double, wave: (Double, Int) -> Double) {
            val from = (at * rate).toInt()
            for (i in 0 until (length * rate).toInt()) if (from + i in x.indices) x[from + i] += wave(i.toDouble() / rate, i).toFloat()
        }
        val beat = 60 / bpm
        val chords = listOf(220.0, 174.6, 261.6, 196.0)
        var b = 0
        while (startSec + b * beat < seconds) {
            val t = startSec + b * beat
            val quiet = b / 4 < 8
            if (!quiet && b % 16 in kicks) add(t, 0.22) { s, _ -> 0.8 * sin(2 * PI * (50 * s + 3 * (1 - exp(-s * 30)))) * exp(-s * 16) }
            if (!quiet && b % 2 == 1) add(t, 0.12) { s, i -> claps * noise[i] * exp(-s * 35) }
            if (!quiet) add(t + beat / 2, beat * 0.45) { s, _ -> offBeatBass * sin(2 * PI * 62 * s) * minOf(1.0, s * 60) * exp(-s * 3) }
            add(t + beat / 2, 0.06) { s, i -> hats * hiss[i] * exp(-s * 70) }
            if (b % 4 == 0) {
                val f = chords[b / 4 % 4]
                add(t, beat * 4) { s, _ -> 0.05 * (sin(2 * PI * f * s) + sin(2 * PI * f * 1.2 * s) + sin(2 * PI * f * 1.5 * s)) * minOf(1.0, s * 8) }
            }
            b++
        }
        return x
    }

    private fun check(bpm: Double, startSec: Double, x: FloatArray) {
        val found = BeatTracker.track(x, rate)
        assertEquals("tempo", bpm, found.bpm, 0.01)
        val barMs = 240_000 / bpm
        // Off by how much from the nearest "one", at the start and near the end of the song.
        for (bar in listOf(0, 40)) {
            val k = (found.firstDownbeatMs + bar * 240_000 / found.bpm - startSec * 1000) / barMs
            assertTrue("bar $bar is ${(k - round(k)) * barMs} ms off", abs(k - round(k)) * barMs < 10)
        }
    }

    @Test fun house() = check(124.0, 0.37, song(124.0, 0.37))
    @Test fun loudOffBeatBassAndHats() = check(128.0, 0.21, song(128.0, 0.21, hats = 0.4, offBeatBass = 0.7))
    @Test fun oddTempo() = check(127.37, 0.61, song(127.37, 0.61))
    @Test fun breakbeat() = check(140.0, 0.44, song(140.0, 0.44, kicks = setOf(0, 6, 8, 10), claps = 0.35))
    @Test fun hipHop() = check(92.0, 0.25, song(92.0, 0.25, kicks = setOf(0, 4, 6, 8, 12, 14), claps = 0.35))
    @Test fun drumAndBass() = check(174.0, 0.3, song(174.0, 0.3, kicks = setOf(0, 5, 8, 13), claps = 0.4))

    @Test
    fun oddInputIsHandled() {
        for (x in listOf(FloatArray(0), FloatArray(300), FloatArray(rate), FloatArray(rate * 30), FloatArray(rate * 30) { Random(it).nextFloat() - 0.5f })) {
            val found = BeatTracker.track(x, rate)
            assertTrue(found.bpm in 70.0..190.0)
            assertTrue(found.firstDownbeatMs >= 0)
        }
    }
}
