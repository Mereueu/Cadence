package com.cadence.player.playback

import com.cadence.player.audio.Camelot
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjMathTest {
    @Test
    fun wrapTakesTheShortWayRound() {
        assertEquals(0.1, DjMath.wrapBeat(0.1), 1e-9)
        assertEquals(-0.1, DjMath.wrapBeat(0.9), 1e-9)
        assertEquals(0.1, DjMath.wrapBeat(-0.9), 1e-9)
        assertEquals(0.0, DjMath.wrapBeat(7.0), 1e-9)
    }

    @Test
    fun syncBringsBothDecksToTheSameTempo() {
        val pct = DjMath.syncPercent(124f, 128f, 1f)
        assertEquals(128.0, 124.0 * (1 + pct / 100), 0.01)
        // The other deck's own pitch counts too.
        val pct2 = DjMath.syncPercent(124f, 128f, 1.02f)
        assertEquals(130.56, 124.0 * (1 + pct2 / 100), 0.01)
    }

    @Test
    fun syncUsesHalfAndDoubleTime() {
        assertEquals(0f, DjMath.syncPercent(70f, 140f, 1f), 0.01f)
        assertEquals(0f, DjMath.syncPercent(174f, 87f, 1f), 0.01f)
    }

    @Test
    fun beatRatioKnowsHalfAndDoubleTime() {
        assertEquals(1.0, DjMath.beatRatio(128.0, 128.0)!!, 0.0)
        assertEquals(2.0, DjMath.beatRatio(140.0, 70.0)!!, 0.0)
        assertEquals(0.5, DjMath.beatRatio(70.0, 140.0)!!, 0.0)
        assertNull(DjMath.beatRatio(128.0, 124.0))
    }

    @Test
    fun movingByThePhaseErrorLinesTheBeatsUp() {
        for (ratio in listOf(1.0, 2.0, 0.5)) {
            var theirs = 3.0
            while (theirs < 9.0) {
                val mine = 41.37
                val moved = mine + DjMath.phaseError(mine, theirs, ratio)
                // When the slower deck is on a beat, the faster one must be as well.
                assertEquals(0.0, DjMath.wrapBeat(moved - theirs * ratio), 1e-9)
                assertTrue(abs(moved - mine) <= 0.5)
                theirs += 0.23
            }
        }
    }

    @Test
    fun aLoopOnlySlidesBackwards() {
        assertEquals(-100.0, DjMath.loopShiftMs(-0.2, 500.0), 1e-9)
        assertEquals(-400.0, DjMath.loopShiftMs(0.2, 500.0), 1e-9)
    }

    @Test
    fun keyShiftKeepsMajorAndMinor() {
        assertEquals(0, DjMath.shiftedKey(11, 1)) // B major + 1 = C major
        assertEquals(23, DjMath.shiftedKey(12, -1)) // C minor − 1 = B minor
        assertEquals(12, DjMath.shiftedKey(12, 12))
    }

    @Test
    fun keyMatchLeavesCompatibleSongsAlone() {
        for (key in 0 until 24) assertEquals(0, DjMath.bestKeyShift(key, key))
        assertEquals(0, DjMath.bestKeyShift(0, 7)) // C and G major are neighbours on the wheel
    }

    @Test
    fun keyMatchFindsACompatibleKeyWithinTheSameMode() {
        for (mine in 0 until 24) for (theirs in 0 until 24) {
            if (mine / 12 != theirs / 12) continue // major to minor can be out of reach
            val shift = DjMath.bestKeyShift(mine, theirs)
            val result = Camelot.compatibility(DjMath.shiftedKey(mine, shift), theirs)
            assertTrue("$mine to $theirs by $shift gives $result", result >= 0.9f)
        }
    }
}

class PositionSmootherTest {
    @Test
    fun evenMotionFromUnevenReports() {
        val s = PositionSmoother()
        var last = s.update(0.0, true, 1.0, 0.0)
        for (i in 1..600) {
            val real = i * 16.667
            val reported = Math.floor(real / 10.0) * 10.0 // the player only updates every 10 ms
            val now = s.update(reported, true, 1.0, 16.667)
            if (i > 60) assertEquals(16.667, now - last, 1.0)
            assertEquals(real, now, 12.0)
            last = now
        }
    }

    @Test
    fun followsJumpsAndStandsStillWhenPaused() {
        val s = PositionSmoother()
        s.update(10_000.0, true, 1.0, 16.0)
        assertEquals(8_000.0, s.update(8_000.0, true, 1.0, 16.0), 0.0)
        assertEquals(8_020.0, s.update(8_020.0, false, 1.0, 16.0), 0.0)
        assertEquals(8_020.0, s.update(8_020.0, false, 1.0, 16.0), 0.0)
    }
}
