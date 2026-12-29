package com.cadence.player.audio

import androidx.compose.runtime.Immutable
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A waveform ready to draw: loudness and the low / mid / high share of every slice, 0..255. */
@Immutable
class WaveData(
    val msPerBin: Double,
    val peak: ByteArray,
    val low: ByteArray,
    val mid: ByteArray,
    val high: ByteArray,
) {
    val size: Int get() = peak.size

    fun toBytes(): ByteArray {
        val raw = ByteBuffer.allocate(16 + size * 4)
        raw.putInt(FORMAT).putInt(size).putDouble(msPerBin)
        raw.put(peak).put(low).put(mid).put(high)
        val deflater = Deflater(Deflater.BEST_SPEED)
        deflater.setInput(raw.array())
        deflater.finish()
        val out = ByteArrayOutputStream(raw.capacity() / 2)
        val chunk = ByteArray(16 * 1024)
        while (!deflater.finished()) out.write(chunk, 0, deflater.deflate(chunk))
        deflater.end()
        return out.toByteArray()
    }

    companion object {
        private const val FORMAT = 1

        /** Slices per second of a detailed waveform. */
        const val DETAIL_RATE = 100

        fun fromBytes(bytes: ByteArray): WaveData? = runCatching {
            val inflater = Inflater()
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream(bytes.size * 3)
            val chunk = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(chunk)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(chunk, 0, n)
            }
            inflater.end()
            val buf = ByteBuffer.wrap(out.toByteArray())
            if (buf.getInt() != FORMAT) return null
            val n = buf.getInt()
            val ms = buf.getDouble()
            if (n <= 0 || ms <= 0.0 || buf.remaining() != n * 4) return null
            fun next() = ByteArray(n).also { buf.get(it) }
            WaveData(ms, next(), next(), next(), next())
        }.getOrNull()

        /** The coarse waveform every analysed song has: fine for a whole-song view, or until detail is ready. */
        fun coarse(a: TrackAnalysis): WaveData? {
            if (a.wavePeak.isEmpty()) return null
            return WaveData(a.durationMs.coerceAtLeast(1).toDouble() / a.wavePeak.size, a.wavePeak, a.waveLow, a.waveMid, a.waveHigh)
        }

        /**
         * Builds the detailed waveform from mono samples: [DETAIL_RATE] slices a second, each with its
         * peak and the peak of the bass, mid and treble bands, so every kick and hi-hat is visible.
         */
        fun detailed(x: FloatArray, sampleRate: Int): WaveData? {
            val bins = (x.size.toLong() * DETAIL_RATE / sampleRate).toInt()
            if (bins < 1) return null
            val peak = FloatArray(bins)
            val low = FloatArray(bins)
            val mid = FloatArray(bins)
            val high = FloatArray(bins)
            val lowPass = Filter.lowPass(200.0, sampleRate)
            val midHigh = Filter.highPass(200.0, sampleRate)
            val midLow = Filter.lowPass(2000.0, sampleRate)
            val highPass = Filter.highPass(2000.0, sampleRate)
            for (b in 0 until bins) {
                val s0 = (b.toLong() * sampleRate / DETAIL_RATE).toInt()
                val s1 = ((b + 1L) * sampleRate / DETAIL_RATE).toInt().coerceAtMost(x.size)
                var p = 0f; var l = 0f; var m = 0f; var h = 0f
                for (i in s0 until s1) {
                    val v = x[i]
                    p = max(p, abs(v))
                    l = max(l, abs(lowPass.process(v)))
                    m = max(m, abs(midLow.process(midHigh.process(v))))
                    h = max(h, abs(highPass.process(v)))
                }
                peak[b] = p; low[b] = l; mid[b] = m; high[b] = h
            }
            return WaveData(1000.0 / DETAIL_RATE, scale(peak, false), scale(low, true), scale(mid, true), scale(high, true))
        }

        /** Scales to 0..255 against the loudest 0.2%, so one stray click can't flatten the whole song. */
        private fun scale(v: FloatArray, soften: Boolean): ByteArray {
            val sorted = v.copyOf().also { it.sort() }
            val top = sorted[((sorted.size - 1) * 0.998).toInt()].coerceAtLeast(1e-6f)
            return ByteArray(v.size) { i ->
                val n = (v[i] / top).coerceIn(0f, 1f)
                ((if (soften) sqrt(n) else n) * 255f).toInt().toByte()
            }
        }
    }

    /** One second-order (12 dB/octave) filter. */
    private class Filter(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y.toFloat()
        }

        companion object {
            fun lowPass(hz: Double, rate: Int): Filter = design(hz, rate) { c -> doubleArrayOf((1 - c) / 2, 1 - c, (1 - c) / 2) }
            fun highPass(hz: Double, rate: Int): Filter = design(hz, rate) { c -> doubleArrayOf((1 + c) / 2, -(1 + c), (1 + c) / 2) }

            private inline fun design(hz: Double, rate: Int, b: (Double) -> DoubleArray): Filter {
                val w = 2 * PI * hz.coerceAtMost(rate * 0.45) / rate
                val c = cos(w)
                val alpha = sin(w) / (2 * 0.7071)
                val n = b(c)
                val a0 = 1 + alpha
                return Filter(n[0] / a0, n[1] / a0, n[2] / a0, -2 * c / a0, (1 - alpha) / a0)
            }
        }
    }
}
