package com.cadence.player.audio

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveDataTest {
    private val rate = 11025

    private fun tone(hz: Double, seconds: Double) = FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * hz * it / rate)).toFloat() }
    private fun ByteArray.middle() = this[size / 2].toInt() and 0xFF

    @Test
    fun hasOneHundredSlicesASecond() {
        val w = WaveData.detailed(FloatArray(rate * 60), rate)!!
        assertEquals(6000, w.size)
        assertEquals(10.0, w.msPerBin, 0.0)
    }

    @Test
    fun aBeatShowsUpExactlyWhereItIs() {
        val x = FloatArray(rate * 10)
        val at = (rate * 4.0).toInt()
        for (i in 0 until 200) x[at + i] = 0.9f
        val w = WaveData.detailed(x, rate)!!
        val first = w.peak.indexOfFirst { (it.toInt() and 0xFF) > 100 }
        assertEquals(4000.0, first * w.msPerBin, 10.0)
    }

    @Test
    fun bassAndTrebleAreToldApart() {
        val x = tone(60.0, 4.0) + tone(700.0, 4.0) + tone(4000.0, 4.0)
        val w = WaveData.detailed(x, rate)!!
        fun at(sec: Double) = (sec * 100).toInt().let { i -> Triple(w.low[i].toInt() and 0xFF, w.mid[i].toInt() and 0xFF, w.high[i].toInt() and 0xFF) }
        val (l1, m1, h1) = at(2.0); assertTrue(l1 > m1 && l1 > h1)
        val (l2, m2, h2) = at(6.0); assertTrue(m2 > l2 && m2 > h2)
        val (l3, m3, h3) = at(10.0); assertTrue(h3 > l3 && h3 > m3)
    }

    @Test
    fun survivesSavingAndLoading() {
        val w = WaveData.detailed(tone(440.0, 5.0), rate)!!
        val back = WaveData.fromBytes(w.toBytes())!!
        assertEquals(w.msPerBin, back.msPerBin, 0.0)
        assertArrayEquals(w.peak, back.peak)
        assertArrayEquals(w.high, back.high)
        assertNull(WaveData.fromBytes(byteArrayOf(1, 2, 3)))
        assertNull(WaveData.fromBytes(w.toBytes().copyOf(40)))
    }
}
