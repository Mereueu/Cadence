package com.cadence.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds the tempo of a song and exactly where its beats and bars fall.
 *
 * 1. Listens for attacks separately in the bass, the middle and the treble.
 * 2. Tempo: the pulse that explains those attacks over the whole song, together with its half,
 *    double and quarter pulses. That rules out look-alikes such as 4/3 of the real tempo.
 * 3. Beat: kicks, snares and chords decide where the beat is; off-beat hi-hats hardly count.
 * 4. The beat is then placed on the attack itself, to within a few milliseconds.
 * 5. Bar: chord changes, section changes and the backbeat show which beat is the "one".
 */
object BeatTracker {
    class Beats(val bpm: Double, val firstDownbeatMs: Double)

    private const val FRAME = 512
    private const val HOP = 128
    private const val MIN_BPM = 78.0
    private const val MAX_BPM = 180.0

    fun track(x: FloatArray, sampleRate: Int): Beats {
        val attacks = attacks(x, sampleRate)
        val bpm = tempo(attacks)
        val beatSec = 60.0 / bpm
        val coarse = beatPhase(attacks, beatSec)
        val phase = refinePhase(x, sampleRate, beatSec, coarse)
        val bar = barOffset(attacks, beatSec, phase)
        var first = phase + bar * beatSec
        while (first - 4 * beatSec >= -0.02) first -= 4 * beatSec
        return Beats(bpm, max(0.0, first) * 1000)
    }

    /** Attack strength over time per band, plus the short-term spectrum used to notice chord changes. */
    private class Attacks(
        val low: FloatArray,
        val mid: FloatArray,
        val high: FloatArray,
        val level: FloatArray,
        val tone: Array<FloatArray>,
        val framesPerSec: Double,
        val frameOffsetSec: Double,
    ) {
        val size get() = low.size
        fun frameAt(sec: Double): Double = (sec - frameOffsetSec) * framesPerSec
    }

    private fun attacks(x: FloatArray, sr: Int): Attacks {
        val n = max(1, (x.size - FRAME) / HOP)
        val fft = Fft(FRAME)
        val mag = FloatArray(FRAME / 2)
        val prev = FloatArray(FRAME / 2)
        val low = FloatArray(n); val mid = FloatArray(n); val high = FloatArray(n)
        val level = FloatArray(n)
        val binHz = sr.toFloat() / FRAME
        val lowEnd = (150f / binHz).roundToInt().coerceAtLeast(2)
        val midEnd = (1800f / binHz).roundToInt()
        val tone = Array(n) { FloatArray(TONES) }
        // Loudness relative to the song itself, so quiet recordings work as well as loud ones.
        var sum = 0.0
        var i = 0
        while (i < x.size) { sum += x[i] * x[i]; i += 7 }
        val gain = (1.0 / sqrt(sum / (x.size / 7 + 1) + 1e-9)).toFloat().coerceAtMost(200f)
        for (f in 0 until n) {
            if (f * HOP + FRAME > x.size) break
            fft.magnitudes(x, f * HOP, mag)
            var l = 0f; var m = 0f; var h = 0f; var e = 0f
            for (b in 1 until FRAME / 2) {
                val v = ln(1f + gain * mag[b] * 0.15f)
                val d = v - prev[b]
                prev[b] = v
                e += v
                if (d > 0) when {
                    b <= lowEnd -> l += d
                    b <= midEnd -> m += d
                    else -> h += d
                }
                if (b in 5 until 5 + TONES) tone[f][b - 5] = v
            }
            low[f] = l; mid[f] = m; high[f] = h; level[f] = e
        }
        if (n > 0) { low[0] = 0f; mid[0] = 0f; high[0] = 0f }
        val fps = sr.toDouble() / HOP
        return Attacks(normalise(low, fps), normalise(mid, fps), normalise(high, fps), level, tone, fps, FRAME / 2.0 / sr)
    }

    /** Removes the slowly changing average and scales to unit strength; single huge attacks are tamed. */
    private fun normalise(v: FloatArray, fps: Double): FloatArray {
        val half = (fps * 0.4).toInt().coerceAtLeast(1)
        val out = FloatArray(v.size)
        var sum = 0.0
        var a = 0; var b = 0
        for (i in v.indices) {
            while (b < min(v.size, i + half)) sum += v[b++]
            while (a < i - half) sum -= v[a++]
            out[i] = max(0f, v[i] - (sum / (b - a)).toFloat())
        }
        var sq = 0.0
        for (o in out) sq += o * o
        val std = sqrt(sq / max(1, out.size)).toFloat()
        if (std < 1e-6f) return out
        for (i in out.indices) out[i] = min(out[i] / std, 6f)
        return out
    }

    // ------------------------------------------------------------------ tempo

    private fun tempo(a: Attacks): Double {
        val env = DoubleArray(a.size) { a.low[it] + 0.8 * a.mid[it] + 0.45 * a.high[it] }
        val mean = env.average()
        val n = env.size
        for (i in env.indices) env[i] = (env[i] - mean) * (0.5 - 0.5 * cos(2 * PI * (i + 0.5) / n))
        // Spectrum of the attack pattern: peaks sit at the pulse rates present in the song.
        var size = 1024
        while (size < n * 4) size *= 2
        val re = DoubleArray(size); val im = DoubleArray(size)
        env.copyInto(re)
        fft(re, im)
        fun power(hz: Double): Double {
            val p = hz / a.framesPerSec * size
            val i = p.toInt()
            if (i < 1 || i + 1 >= size / 2) return 0.0
            val fr = p - i
            return hypot(re[i], im[i]) * (1 - fr) + hypot(re[i + 1], im[i + 1]) * fr
        }
        var best = 120.0
        var bestScore = -1.0
        var bpm = MIN_BPM
        while (bpm <= MAX_BPM) {
            val f = bpm / 60
            val octaves = ln(bpm / 125.0) / ln(2.0)
            val usual = exp(-0.5 * (octaves / 0.55) * (octaves / 0.55))
            val score = (power(f) + 0.6 * power(2 * f) + 0.5 * power(f / 2) + 0.4 * power(4 * f) + 0.4 * power(f / 4)) * usual
            if (score > bestScore) { bestScore = score; best = bpm }
            bpm += 0.02
        }
        // Fine-tune: over a whole song even 0.01 BPM adds up. Faster pulses show it more clearly.
        fun fit(candidate: Double): Double {
            var total = 0.0
            for (mult in intArrayOf(1, 2, 4)) {
                val w = 2 * PI * candidate / 60 * mult / a.framesPerSec
                val cr = cos(w); val ci = sin(w)
                var r = 1.0; var q = 0.0; var sr = 0.0; var si = 0.0
                for (v in env) {
                    sr += v * r; si += v * q
                    val t = r * cr - q * ci
                    q = r * ci + q * cr
                    r = t
                }
                total += hypot(sr, si)
            }
            return total
        }
        var center = best
        for (step in doubleArrayOf(0.02, 0.004, 0.001)) {
            var top = -1.0
            var at = center
            for (k in -6..6) {
                val c = center + k * step
                val s = fit(c)
                if (s > top) { top = s; at = c }
            }
            center = at
        }
        // Most produced music runs at a whole or half BPM; take it when it fits practically as well.
        val round = Math.round(center * 2) / 2.0
        return if (abs(round - center) < 0.04 && fit(round) > fit(center) * 0.985) round else center
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val half = len / 2
            val cosT = DoubleArray(half) { cos(ang * it) }
            val sinT = DoubleArray(half) { sin(ang * it) }
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val p = i + k; val q = p + half
                    val tr = re[q] * cosT[k] - im[q] * sinT[k]
                    val ti = re[q] * sinT[k] + im[q] * cosT[k]
                    re[q] = re[p] - tr; im[q] = im[p] - ti
                    re[p] += tr; im[p] += ti
                }
                i += len
            }
            len *= 2
        }
    }

    // ------------------------------------------------------------------ beat position

    /** Seconds from the start of the song to the first beat, to within one analysis frame. */
    private fun beatPhase(a: Attacks, beatSec: Double): Double {
        val slots = 48
        val fold = DoubleArray(slots)
        for (f in 0 until a.size) {
            val sec = f / a.framesPerSec + a.frameOffsetSec
            val pos = sec / beatSec
            val slot = ((pos - Math.floor(pos)) * slots).toInt().coerceIn(0, slots - 1)
            // Kick drums are bass and middle at once; an off-beat bass note or hi-hat is only one of them.
            val kick = sqrt(a.low[f] * a.mid[f])
            fold[slot] += kick * 1.6 + a.low[f] * 0.5 + a.mid[f] * 0.8 + a.high[f] * 0.12
        }
        var best = 0
        var top = -1.0
        for (s in 0 until slots) {
            val v = fold[s] + 0.6 * (fold[(s + 1) % slots] + fold[(s + slots - 1) % slots])
            if (v > top) { top = v; best = s }
        }
        return (best + 0.5) / slots * beatSec
    }

    /** Moves the beat onto the attack itself, using the sound wave rather than the spectrum. */
    private fun refinePhase(x: FloatArray, sr: Int, beatSec: Double, coarse: Double): Double {
        val step = max(1, sr / 500) // 2 ms
        val n = x.size / step
        val level = FloatArray(n)
        for (i in 0 until n) {
            var p = 0f
            for (k in i * step until (i + 1) * step) p = max(p, abs(x[k]))
            level[i] = p
        }
        val perSec = sr.toDouble() / step
        val reach = (min(0.075, beatSec * 0.2) * perSec).toInt()
        val rise = DoubleArray(2 * reach + 1)
        var beat = coarse
        while (beat < x.size.toDouble() / sr) {
            val c = (beat * perSec).roundToInt()
            for (o in -reach..reach) {
                val i = c + o
                if (i < 6 || i + 3 >= n) continue
                // How much louder the next 6 ms are than the 12 ms before.
                val after = max(level[i], max(level[i + 1], level[i + 2]))
                var before = 0f
                for (k in 1..6) before = max(before, level[i - k])
                if (after > before) rise[o + reach] += (after - before).toDouble()
            }
            beat += beatSec
        }
        val smooth = DoubleArray(rise.size) { i ->
            rise[i] + 0.5 * ((rise.getOrNull(i - 1) ?: 0.0) + (rise.getOrNull(i + 1) ?: 0.0))
        }
        val top = smooth.indices.maxByOrNull { smooth[it] } ?: return coarse
        if (smooth[top] <= 0.0) return coarse
        var refined = coarse + ((top - reach) + 1.5) / perSec
        while (refined < 0) refined += beatSec
        while (refined >= beatSec) refined -= beatSec
        return refined
    }

    // ------------------------------------------------------------------ bars

    /** Which of the first four beats is the "one" (0..3). */
    private fun barOffset(a: Attacks, beatSec: Double, phase: Double): Int {
        val count = ((a.size / a.framesPerSec - phase) / beatSec).toInt() - 1
        if (count < 16) return 0
        val tone = Array(count) { FloatArray(TONES) }
        val level = DoubleArray(count)
        val snare = DoubleArray(count)
        val bass = DoubleArray(count)
        for (b in 0 until count) {
            val f0 = a.frameAt(phase + b * beatSec).toInt().coerceIn(0, a.size - 1)
            val f1 = a.frameAt(phase + (b + 1) * beatSec).toInt().coerceIn(f0 + 1, a.size)
            for (f in f0 until f1) {
                for (t in 0 until TONES) tone[b][t] += a.tone[f][t]
                level[b] += a.level[f].toDouble()
            }
            level[b] /= (f1 - f0)
            for (f in max(0, f0 - 2)..min(a.size - 1, f0 + 3)) {
                snare[b] = max(snare[b], (a.high[f] + a.mid[f]).toDouble())
                bass[b] = max(bass[b], a.low[f].toDouble())
            }
            val norm = sqrt(tone[b].fold(0f) { s, v -> s + v * v }) + 1e-6f
            for (t in 0 until TONES) tone[b][t] /= norm
        }
        val chord = DoubleArray(4); val section = DoubleArray(4); val back = DoubleArray(4); val kick = DoubleArray(4)
        for (b in 4 until count - 4) {
            // Chord change: this beat and the next sound unlike the two before.
            var same = 0f
            for (t in 0 until TONES) same += (tone[b][t] + tone[b + 1][t]) * (tone[b - 1][t] + tone[b - 2][t])
            chord[b % 4] += 1.0 - same / 4.0
            // Section change: a clear step in loudness between the bar before and the bar after.
            val before = (level[b - 1] + level[b - 2] + level[b - 3] + level[b - 4]) / 4
            val after = (level[b] + level[b + 1] + level[b + 2] + level[b + 3]) / 4
            val jump = abs(after - before) / (after + before + 1e-6)
            section[b % 4] += jump * jump
            back[b % 4] += snare[b]
            kick[b % 4] += bass[b]
        }
        fun share(v: DoubleArray): DoubleArray {
            val mean = v.average()
            val spread = sqrt(v.sumOf { (it - mean) * (it - mean) } / 4) + 1e-9
            val certainty = min(1.0, spread / (abs(mean) + 1e-9) * 6) // no opinion when all four look alike
            return DoubleArray(4) { (v[it] - mean) / spread * certainty }
        }
        val c = share(chord); val s = share(section); val k = share(kick)
        val sn = share(DoubleArray(4) { back[(it + 1) % 4] + back[(it + 3) % 4] - back[it] - back[(it + 2) % 4] + 2 * back.sum() })
        return (0..3).maxByOrNull { c[it] * 1.0 + s[it] * 1.0 + sn[it] * 0.6 + k[it] * 0.4 } ?: 0
    }

    private const val TONES = 44 // about 100–1050 Hz
}
