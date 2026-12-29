package com.cadence.player.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plays a "song" whose every sample says where in the song it is, and checks what comes out of the
 * loop engine sample by sample: no gaps, the exact loop length, and the right place afterwards.
 */
class LoopingAudioSinkTest {
    private val rate = 48_000
    private val out = ArrayList<Short>()
    private var expectedUs = -1L
    private var gaps = 0
    private var playedUs = 0L
    private var limit = 0

    /** Stands in for the phone's audio output and remembers everything it is given. */
    private val output = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, method, args ->
        when (method.name) {
            "handleBuffer" -> {
                val b = (args[0] as ByteBuffer)
                val us = args[1] as Long
                if (out.size >= limit) return@newProxyInstance false // full, like a real output
                if (expectedUs >= 0 && kotlin.math.abs(us - expectedUs) > 50) gaps++
                val frames = b.remaining() / 2
                val s = b.order(ByteOrder.LITTLE_ENDIAN)
                while (s.remaining() >= 2) out += s.getShort()
                expectedUs = us + frames * 1_000_000L / rate
                playedUs = expectedUs
                true
            }
            "getCurrentPositionUs" -> playedUs
            "hashCode" -> 1
            "equals" -> false
            "toString" -> "output"
            else -> when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                else -> null
            }
        }
    } as AudioSink

    private val sink = LoopingAudioSink(output)
    private var fed = 0L

    /** Song position (in frames) → sample. Counts up slowly so the short crossfade can't hide mistakes. */
    private fun sample(frame: Long): Short = (frame / 8 % 30_000).toInt().toShort()

    private fun start() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(rate).setChannelCount(1).build()
        sink.configure(format, 0, null)
        sink.setRecording(true)
    }

    /** The decoded audio waiting to be taken; like the player, it is offered again until it is. */
    private var waiting: ByteBuffer? = null
    private val chunk = 1200

    /** Lets the output play for about [seconds]. */
    private fun play(seconds: Double) {
        limit = out.size + (seconds * rate).toInt()
        while (out.size < limit) {
            val b = waiting ?: ByteBuffer.allocateDirect(chunk * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                for (i in 0 until chunk) putShort(sample(fed + i))
                flip()
            }.also { waiting = it }
            val before = out.size
            if (sink.handleBuffer(b, fed * 1_000_000L / rate, 1)) {
                waiting = null
                fed += chunk
            } else {
                assertTrue("the engine stopped producing sound", out.size > before || out.size >= limit)
            }
        }
    }

    @Test
    fun withoutALoopTheSongPassesThroughUntouched() {
        start()
        play(3.0)
        for (i in 0 until rate * 2) assertEquals(sample(i.toLong()), out[i])
        assertEquals(0, gaps)
    }

    @Test
    fun aLoopRepeatsWithNoGapAndKeepsItsExactLength() {
        start()
        play(2.0)
        val length = rate * 60 / 128 * 4 // four beats at 128 BPM
        sink.setLoop(1000, length * 1000.0 / rate, slip = true, resize = false)
        play(12.0)
        assertTrue(sink.loopActive)
        assertEquals("the output must never pause", 0, gaps)
        // Far into the loop, every sample equals the one exactly one loop earlier.
        var different = 0
        for (i in out.size - 3 * length until out.size) if (out[i] != out[i - length]) different++
        assertEquals("the loop drifted", 0, different)
        // And it holds the right part of the song.
        val inLoop = out.takeLast(length)
        assertTrue(inLoop.min() >= sample(rate.toLong()) - 1)
        assertTrue(inLoop.max() <= sample(rate.toLong() + length) + 1)
    }

    @Test
    fun leavingASlipLoopLandsWhereTheSongWouldHaveBeen() {
        start()
        play(2.0)
        sink.setLoop(1500, 250.0, slip = true, resize = false)
        play(3.0)
        sink.exitLoop(slip = true)
        play(1.0)
        assertFalse(sink.loopActive)
        assertEquals(0, gaps)
        for (i in out.size - rate / 2 until out.size) assertEquals(sample(i.toLong()), out[i])
    }

    @Test
    fun leavingAnOrdinaryLoopPlaysOnWithoutAJump() {
        start()
        play(2.0)
        sink.setLoop(1000, 500.0, slip = false, resize = false)
        play(3.0)
        val leftAt = out.size
        sink.exitLoop(slip = false)
        play(2.0)
        assertEquals(0, gaps)
        for (i in leftAt until out.size) assertTrue("jump at $i", kotlin.math.abs(out[i] - out[i - 1]) <= 1)
    }

    @Test
    fun theReportedPositionStaysInsideTheLoop() {
        start()
        play(2.0)
        sink.setLoop(1000, 500.0, slip = true, resize = false)
        play(2.0)
        repeat(40) {
            play(0.07)
            val ms = sink.getCurrentPositionUs(false) / 1000
            assertTrue("reported $ms", ms in 995..1505)
        }
    }

    @Test
    fun halvingALoopStaysInTime() {
        start()
        play(2.0)
        sink.setLoop(1000, 1000.0, slip = true, resize = false)
        play(4.0)
        sink.setLoop(1000, 500.0, slip = true, resize = true)
        play(4.0)
        val half = rate / 2
        for (i in out.size - half until out.size) assertEquals(out[i - half], out[i])
        assertEquals(0, gaps)
    }
}
