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

/** [intro] and [outro]: bars without bass and with little else, at the beginning and the end. */
private fun song(
    id: Long, bpm: Float, key: Int = 0, bars: Int = 96, intro: Int = 0, outro: Int = 0, first: Long = 200, silentEndMs: Long = 0,
): TrackAnalysis {
    val bar = 240_000.0 / bpm
    val dur = (first + bars * bar).toLong() + silentEndMs
    fun wave(full: Int, thin: Int) = ByteArray(2400) {
        val at = ((it + 0.5) * dur / 2400 - first) / bar
        (if (at >= bars) 0 else if (at < intro || at >= bars - outro) thin else full).toByte()
    }
    return TrackAnalysis(
        id, dur, bpm, first, key, 0.5f, (if (intro > 0) first + intro * bar else 0.0).toLong(),
        (if (outro > 0) first + (bars - outro) * bar else dur.toDouble()).toLong(), emptyList(), 0.5f, 0.5f,
        wave(220, 60), wave(200, 20), wave(180, 70), wave(170, 60), FloatArray(bars) { 0.8f }, 0.12f,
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

    private fun bar(a: TrackAnalysis, ms: Long) = (ms - a.firstDownbeatMs) / a.barMs

    /** How loud the whole mix is at its thinnest moment, compared with a full song. */
    private fun thinnest(a: TrackAnalysis, b: TrackAnalysis, p: AutoDj.Plan): Float {
        val x = MixPlanner.Bands(a); val y = MixPlanner.Bands(b)
        val o = Math.round(bar(a, p.outStartMs)).toInt(); val i = Math.round(bar(b, p.inStartMs)).toInt()
        return (0 until p.bars + 8).minOf { k ->
            if (k >= p.bars) return@minOf y.low(i + k) * 0.45f + y.mid(i + k) * 0.35f + y.high(i + k) * 0.2f
            val (s, t) = MixCurves.at(p.style, (k + 0.5f) / p.bars, p.bars * 4)
            val low = max(x.low(o + k) * s.volume * gain(s.lowDb), y.low(i + k) * t.volume * gain(t.lowDb))
            val mid = Math.hypot((x.mid(o + k) * s.volume * gain(s.midDb)).toDouble(), (y.mid(i + k) * t.volume * gain(t.midDb)).toDouble()).toFloat()
            val high = Math.hypot((x.high(o + k) * s.volume * gain(s.highDb)).toDouble(), (y.high(i + k) * t.volume * gain(t.highDb)).toDouble()).toFloat()
            low * 0.45f + mid * 0.35f + high * 0.2f
        }
    }

    @Test
    fun theBassArrivesWhenItIsHandedOver() {
        // A long quiet intro after a full song: this is where a hole would be.
        val a = song(1, 130f, bars = 112)
        val b = song(2, 134f, intro = 16)
        val p = plan(a, b)
        assertEquals(16.0, bar(b, p.inStartMs) + p.bars / 2.0, 0.05)
        assertTrue("${thinnest(a, b, p)}", thinnest(a, b, p) > 0.7f)
        // Mixing it in from its first bar over 16 bars, as 2.2.0 did, nearly went silent.
        val old = p.copy(inStartMs = b.firstDownbeatMs, bars = 16, lengthMs = (16 * a.barMs).toLong(), outStartMs = (a.firstDownbeatMs + 96 * a.barMs).toLong())
        println("thinnest moment before: ${thinnest(a, b, old)}, now: ${thinnest(a, b, p)}")
        assertTrue(thinnest(a, b, old) < 0.4f)
    }

    @Test
    fun noHolesWhateverTheSongsLookLike() {
        for (intro in listOf(0, 4, 8, 12, 16, 24, 32, 48)) for (outro in listOf(0, 4, 8, 16)) for (max in listOf(4, 8, 16, 32)) {
            val a = song(1, 124f, outro = outro); val b = song(2, 126f, intro = intro, bars = 128)
            val p = plan(a, b, auto.copy(maxBars = max))
            assertTrue("intro $intro outro $outro max $max: ${thinnest(a, b, p)} $p", thinnest(a, b, p) > 0.62f)
            assertTrue(p.outStartMs + p.lengthMs <= a.durationMs)
            assertEquals(0.0, (bar(a, p.outStartMs) + 2) % 4 - 2, 0.02)
        }
    }

    @Test
    fun fullSongsAreMixedNearTheEndOnAPhrase() {
        val a = song(1, 120f)
        val p = plan(a, song(2, 122f))
        assertEquals(80.0, bar(a, p.outStartMs), 0.02)
        assertEquals(16, p.bars)
        assertEquals(120.0 / 122.0, p.speed.toDouble(), 1e-4)
        assertTrue(thinnest(a, song(2, 122f), p) > 0.8f)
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
        val a = song(1, 120f)
        val p = plan(a, song(2, 120f, intro = 16))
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
