package com.cadence.player.playback

import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.audio.WaveData
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun song(
    id: Long, bpm: Float, key: Int = 0, bars: Int = 96, introBars: Int = 0, outroBars: Int = 0, first: Long = 200, silentEndMs: Long = 0,
    loud: Float = 0.12f, bright: Float = 0.5f,
): TrackAnalysis {
    val bar = 240_000.0 / bpm
    val dur = (first + bars * bar).toLong() + silentEndMs
    val peaks = ByteArray(1000) { if (it * dur / 1000 < dur - silentEndMs) 200.toByte() else 2 }
    return TrackAnalysis(
        id, dur, bpm, first, key, 0.5f, if (introBars > 0) (first + introBars * bar).toLong() else 0L,
        if (outroBars > 0) (first + (bars - outroBars) * bar).toLong() else dur, emptyList(), 0.5f, bright,
        peaks, peaks, peaks, peaks, FloatArray(bars) { 0.8f }, loud,
    )
}

class AutoMixTest {
    private val auto = AutoDj.Config(enabled = true)
    private fun plan(a: TrackAnalysis, b: TrackAnalysis, cfg: AutoDj.Config = auto) =
        MixPlanner.plan(a, b, a.songId, b.songId, 0, 1, a.durationMs, cfg)

    private fun gain(db: Float) = 10f.pow(db / 20)

    @Test
    fun onlyOneSongHasTheBass() {
        for (style in listOf(AutoDj.Style.BLEND, AutoDj.Style.BASS_SWAP, AutoDj.Style.FILTER)) for (i in 0..200) {
            val (a, b) = MixCurves.at(style, i / 200f, 64)
            val la = a.volume * gain(a.lowDb); val lb = b.volume * gain(b.lowDb)
            assertTrue("$style at $i: $la + $lb", la + lb < 1.06f)
            // …and there is never a hole either.
            assertTrue("$style at $i: $la + $lb", max(la, lb) > 0.15f)
        }
    }

    @Test
    fun theNewBassIsThereOnTheBar() {
        val (a, b) = MixCurves.at(AutoDj.Style.BLEND, 0.5f, 64)
        assertEquals(0f, b.lowDb, 0.01f)
        assertEquals(MixCurves.BASS_OUT, a.lowDb, 0.01f)
    }

    @Test
    fun highsOfTheOutgoingSongGoDownSmoothly() {
        var last = 1f
        for (i in 0..200) {
            val a = MixCurves.at(AutoDj.Style.BLEND, i / 200f, 64).first
            assertTrue(a.highDb <= last && last - a.highDb < 1.2f)
            last = a.highDb
        }
        assertEquals(-20f, last, 0.1f)
    }

    @Test
    fun mixesBeginAndEndWithoutAStep() {
        for (style in AutoDj.Style.entries) {
            val (a0, b0) = MixCurves.at(style, 0f, 32)
            assertEquals(Tone(), a0)
            assertEquals(0f, b0.volume, 0.001f)
            val (a1, b1) = MixCurves.at(style, 1f, 32)
            assertEquals(0f, a1.volume, 0.001f)
            assertEquals(Tone(), b1)
        }
    }

    @Test
    fun aHouseMixFillsTheOutroAndLandsOnPhrases() {
        val a = song(1, 124f, introBars = 16, outroBars = 16)
        val b = song(2, 126f, introBars = 16, outroBars = 16)
        val p = plan(a, b)
        assertEquals(16, p.bars)
        assertEquals(AutoDj.Style.BLEND, p.style)
        assertEquals(124.0 / 126.0, p.speed.toDouble(), 1e-4)
        assertEquals(80.0, (p.outStartMs - a.firstDownbeatMs) / a.barMs, 0.01)
        assertEquals(0.0, (p.inStartMs - b.firstDownbeatMs) / b.barMs, 0.01)
    }

    @Test
    fun songsWithoutIntroAndOutroGetAShortMix() {
        val p = plan(song(1, 120f), song(2, 122f))
        assertEquals(8, p.bars)
        assertEquals(AutoDj.Style.BASS_SWAP, p.style)
    }

    @Test
    fun silenceAtTheEndIsNotMixed() {
        val a = song(1, 120f, silentEndMs = 9000)
        val p = plan(a, song(2, 120f))
        assertTrue(p.outStartMs + p.lengthMs <= a.durationMs - 8000)
    }

    @Test
    fun beatsThatCannotMatchAreNeverOnTopOfEachOther() {
        val b = song(2, 124f)
        val p = plan(song(1, 100f), b)
        assertEquals(AutoDj.Style.ECHO, p.style)
        // The first beat of the new song falls on the bar in the middle.
        assertEquals(b.firstDownbeatMs.toDouble(), p.inStartMs + p.lengthMs / 2.0, 3.0)
        for (i in 0..100) {
            val (x, y) = MixCurves.at(p.style, i / 100f, p.bars * 4)
            assertTrue(x.dry < 0.05f || y.volume < 0.05f || (i in 46..50))
        }
    }

    @Test
    fun aMixCanBeMovedButNotPastTheEnd() {
        val a = song(1, 120f, outroBars = 16)
        val p = plan(a, song(2, 120f, introBars = 16))
        val late = p.movedTo(a.durationMs - 20_000, a, a.durationMs)!!
        assertEquals(8, late.bars)
        assertTrue(late.outStartMs + late.lengthMs <= a.durationMs)
        assertNull(p.movedTo(a.durationMs - 1500, a, a.durationMs))
    }

    @Test
    fun kicksCorrectTheGrid() {
        val a = song(1, 125f)
        for (off in listOf(-18.0, -6.0, 0.0, 9.0, 20.0)) {
            val n = (a.durationMs / 10).toInt()
            val low = FloatArray(n)
            var t = a.firstDownbeatMs + off
            while (t < a.durationMs - 300) {
                // A kick, seen in 10 ms slices: full from its first ms, then dying away.
                for (i in (t / 10).toInt()..(t / 10).toInt() + 12) if (i in 0 until n) {
                    val inSlice = (((i + 1) * 10 - t) / 10).coerceIn(0.0, 1.0)
                    low[i] = max(low[i], (inSlice * Math.exp(-max(0.0, i * 10 - t) / 60)).toFloat())
                }
                t += a.beatMs
            }
            val bytes = ByteArray(n) { (low[it] * 255).toInt().toByte() }
            val s = LocalGrid.shift(a, WaveData(10.0, bytes, bytes, bytes, bytes), 20_000, 50_000)!!
            assertEquals(off, s, 4.0)
        }
        val noise = ByteArray(5000) { Random(it).nextInt(90, 110).toByte() }
        assertNull(LocalGrid.shift(a, WaveData(10.0, noise, noise, noise, noise), 20_000, 45_000))
    }

    /** A deck whose position jitters and whose speed changes are heard 200 ms late. */
    @Test
    fun aDeckGetsInTimeUnheardAndStaysThere() {
        for (start in listOf(-180.0, -40.0, 25.0, 140.0)) {
            val lock = BeatLock()
            val r = Random(start.toInt())
            var error = start; var speed = 1.0
            val queue = ArrayDeque<Double>()
            lock.reset(0)
            var t = 0L; var settled = -1L
            while (t < 9000) {
                lock.update(error + r.nextDouble(-4.0, 4.0), t, 0.09)?.let { speed = it }
                queue += speed
                val heard = if (queue.size > 12) queue.removeFirst() else 1.0
                error += (heard - 1.0) * 16
                t += 16
                if (abs(error) > 6) settled = -1 else if (settled < 0) settled = t
            }
            assertTrue("from $start: still $error off", settled in 0..5500)
        }
    }
}
