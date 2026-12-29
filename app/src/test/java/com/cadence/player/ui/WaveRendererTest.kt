package com.cadence.player.ui

import com.cadence.player.ui.dj.WaveRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveRendererTest {
    @Test
    fun zoomedOutViewsMergeSlicesSoDrawingStaysCheap() {
        assertEquals(1, WaveRenderer.strideFor(9.0, 6.6))
        for (windowMs in listOf(2_500, 8_000, 12_000, 32_000)) {
            val binPx = 10.0 * 2400 / windowMs
            val stride = WaveRenderer.strideFor(binPx, 6.6)
            assertTrue("bars too thin at $windowMs", binPx * stride >= 6.6)
            assertTrue("too many bars at $windowMs", 2400 / (binPx * stride) <= 364)
        }
    }
}
