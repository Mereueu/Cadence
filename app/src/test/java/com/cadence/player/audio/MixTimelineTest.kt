package com.cadence.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixTimelineTest {
    private val block = 480 // 10 ms

    /** A deck that sends clicks to an output with a delay, like a real player. */
    private class Deck(val rate: Int, val delayMs: Double, val everyMs: Double, val startsAtMs: Double) {
        val lane = MixLane()
        private var sent = 0L
        private val random = Random(3)

        fun send(untilMs: Double) {
            val target = ((untilMs - startsAtMs + delayMs) * rate / 1000).toLong()
            val n = (target - sent).toInt()
            if (n <= 0) return
            val from = sent
            val every = everyMs * rate / 1000
            val f = { i: Int -> if ((from + i) % every < rate * 0.002) 0.5f else 0f }
            lane.stream.put(n, rate, f, f)
            sent += n
        }

        fun note(nowMs: Double) {
            // What is heard now was sent delayMs ago; phones report it with a little jitter.
            val heard = (nowMs - startsAtMs) * MIX_RATE / 1000 + random.nextDouble(-40.0, 40.0)
            lane.log.add((nowMs * 1e6).toLong(), if (nowMs < startsAtMs) 0.0 else heard, nowMs >= startsAtMs)
        }
    }

    private fun clicks(x: FloatArray): List<Double> {
        val out = ArrayList<Double>()
        var i = 0
        while (i < x.size / 2) {
            if (abs(x[i * 2]) > 0.2f) { out += i * 1000.0 / MIX_RATE; i += MIX_RATE / 20 } else i++
        }
        return out
    }

    private fun record(ms: Int, decks: List<Deck>): List<FloatArray> {
        val out = decks.map { FloatArray(ms * MIX_RATE / 1000 * 2) }
        var now = 0.0
        while (now < ms + 1000) {
            decks.forEach { it.send(now); it.note(now) }
            val t = now - 1000
            if (t >= 0 && t < ms) decks.forEachIndexed { k, d ->
                val part = FloatArray(block * 2)
                d.lane.render(part, block, (t * 1e6).toLong())
                part.copyInto(out[k], (t * MIX_RATE / 1000).toInt() * 2)
            }
            now += 10
        }
        return out
    }

    @Test
    fun twoDecksWithDifferentDelaysStayTogether() {
        // Both click every half second and were in time when heard, but one output is much slower.
        val a = Deck(44100, 120.0, 500.0, 0.0)
        val b = Deck(48000, 210.0, 500.0, 0.0)
        val (x, y) = record(20_000, listOf(a, b))
        val ca = clicks(x); val cb = clicks(y)
        assertTrue(ca.size >= 38 && cb.size >= 38)
        for (t in ca.drop(1)) {
            val nearest = cb.minByOrNull { abs(it - t) }!!
            assertEquals("click at $t ms", t, nearest, 2.0)
            assertEquals(0.0, abs(t / 500 - Math.round(t / 500)) * 500, 2.0)
        }
    }

    @Test
    fun aDeckThatStartsLaterComesInOnTime() {
        val (x) = record(6000, listOf(Deck(44100, 150.0, 1000.0, 2340.0)))
        assertEquals(2340.0, clicks(x).first(), 2.0)
        // Even when the start falls between two notes.
        val (y) = record(6000, listOf(Deck(44100, 150.0, 1000.0, 2347.0)))
        assertEquals(2347.0, clicks(y).first(), 2.0)
    }

    @Test
    fun aJumpIsFollowedWithoutDrifting() {
        val lane = MixLane()
        val tone = { i: Int -> (0.4 * sin(2 * PI * 300 * i / MIX_RATE)).toFloat() }
        lane.stream.put(MIX_RATE * 5, MIX_RATE, tone, tone)
        for (k in 0..100) lane.log.add(k * 20_000_000L, k * 960.0 + if (k > 50) 40_000.0 else 0.0)
        val out = FloatArray(MIX_RATE * 2 * 2)
        for (b in 0 until 200) { val p = FloatArray(960); lane.render(p, 480, b * 10_000_000L); p.copyInto(out, b * 960) }
        // No clicks: a 300 Hz tone at this level never moves more than about 0.016 a sample.
        val roughest = (4000 until out.size / 2 - 1).maxOf { abs(out[it * 2 + 2] - out[it * 2]) }
        assertTrue("jump of $roughest", roughest < 0.04f)
    }

    @Test
    fun silenceUnderAScratchIsKept() {
        val lane = MixLane()
        val one = { _: Int -> 0.5f }
        lane.stream.put(MIX_RATE * 3, MIX_RATE, one, one)
        for (k in 0..120) lane.log.add(k * 20_000_000L, k * 960.0)
        lane.gains.set(1_000_000_000L, 0f)
        lane.gains.set(1_500_000_000L, 1f)
        val level = { ms: Int -> val p = FloatArray(960); lane.render(p, 480, ms * 1_000_000L); p[958] }
        for (ms in 0 until 990 step 10) level(ms)
        assertEquals(0.5f, level(990), 0.01f)
        for (ms in 1000 until 1400 step 10) level(ms)
        assertEquals(0f, level(1400), 0.001f)
        for (ms in 1410 until 1600 step 10) level(ms)
        assertEquals(0.5f, level(1600), 0.01f)
    }

    @Test
    fun theLimiterLeavesNormalSoundAloneAndNeverClips() {
        assertEquals(0.7f, softLimit(0.7f), 0f)
        assertEquals(-0.8f, softLimit(-0.8f), 0f)
        var last = 0f
        for (i in 0..400) { val y = softLimit(i / 100f); assertTrue(y < 1f && y >= last); last = y }
    }
}
