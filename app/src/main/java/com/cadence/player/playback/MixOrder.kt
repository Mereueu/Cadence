package com.cadence.player.playback

import com.cadence.player.audio.Camelot
import com.cadence.player.audio.TrackAnalysis
import kotlin.math.abs
import kotlin.math.min

/** How the energy of an auto mix moves from the first song to the last. */
enum class MixShape(val label: String, val about: String) {
    BUILD("Build up", "Starts easy, ends big"),
    WAVE("Waves", "Goes up, comes down, goes up again"),
    STEADY("Steady", "Every song close to the one before"),
    COOL("Wind down", "Starts big, ends easy");

    /** Wanted energy 0..1 at [t] (0 = first song, 1 = last). */
    fun at(t: Float): Float? = when (this) {
        BUILD -> t
        WAVE -> (0.55 - 0.45 * kotlin.math.cos(t * 3 * Math.PI)).toFloat()
        STEADY -> null
        COOL -> 1f - t
    }
}

/**
 * Puts songs in the order a DJ would: keys that go together, tempos that can be matched, and energy that
 * goes somewhere. Starts from several good guesses and keeps moving songs until nothing gets better.
 */
object MixOrder {

    /** How badly [b] follows [a]: 0 is a perfect match, above 1.5 the beats can't be matched. */
    fun cost(a: TrackAnalysis, b: TrackAnalysis, maxTempo: Float = 0.08f): Float {
        val key = 1f - Camelot.compatibility(a.keyIndex, b.keyIndex)
        val d = abs(Camelot.tempoRatio(b.bpm, a.bpm) - 1f)
        val tempo = if (d <= maxTempo) d / maxTempo * 0.7f else 1.5f + min(d, 0.5f) * 2f
        return key + tempo
    }

    /** Energy of each song compared with the others, 0..1: loud, bright and fast songs are high. */
    fun energies(songs: List<TrackAnalysis>): FloatArray {
        val n = songs.size
        fun rank(of: (TrackAnalysis) -> Float): FloatArray {
            val v = songs.map(of)
            return FloatArray(n) { i -> if (n < 2) 0.5f else (v.count { it < v[i] } + (v.count { it == v[i] } - 1) / 2f) / (n - 1) }
        }
        val loud = rank { it.loudness }; val bright = rank { it.brightness }; val fast = rank { it.bpm }
        val sum = FloatArray(n) { loud[it] * 0.45f + bright[it] * 0.25f + fast[it] * 0.3f }
        val lo = sum.minOrNull() ?: 0f
        val span = ((sum.maxOrNull() ?: 1f) - lo).coerceAtLeast(1e-4f)
        return FloatArray(n) { (sum[it] - lo) / span }
    }

    /** The order as positions in [songs]. [first] fixes the opening song. */
    fun order(songs: List<TrackAnalysis>, shape: MixShape, first: Int? = null, maxTempo: Float = 0.08f): List<Int> {
        val n = songs.size
        if (n < 2) return songs.indices.toList()
        val e = energies(songs)
        val step = Array(n) { i -> FloatArray(n) { j -> if (i == j) 0f else cost(songs[i], songs[j], maxTempo) + abs(e[i] - e[j]) * 0.35f } }
        val place = Array(n) { i -> FloatArray(n) { at -> shape.at(at / (n - 1f))?.let { abs(e[i] - it) * 0.9f } ?: 0f } }
        fun total(o: IntArray): Float {
            var s = place[o[0]][0]
            for (k in 1 until n) s += step[o[k - 1]][o[k]] + place[o[k]][k]
            return s
        }
        fun greedy(start: Int): IntArray {
            val left = (0 until n).toMutableSet().apply { remove(start) }
            val o = IntArray(n)
            o[0] = start
            for (k in 1 until n) {
                val next = left.minByOrNull { step[o[k - 1]][it] + place[it][k] }!!
                o[k] = next
                left -= next
            }
            return o
        }

        val fixed = if (first != null) 1 else 0
        val starts = if (first != null) listOf(first) else (0 until n).sortedBy { place[it][0] }.take(if (n > 120) 3 else 8)
        var best: IntArray? = null
        var bestCost = Float.MAX_VALUE
        for (s in starts) {
            var o = greedy(s)
            var c = total(o)
            var rounds = 0
            do {
                var better = false
                // Take out one to three songs in a row and put them somewhere else, either way round.
                for (len in 1..3) for (from in fixed..n - len) for (to in fixed..n - len) {
                    for (flip in 0..(if (len > 1) 1 else 0)) {
                        if (to == from && flip == 0) continue
                        val moved = move(o, from, len, to, flip == 1)
                        val m = total(moved)
                        if (m < c - 1e-4f) { o = moved; c = m; better = true }
                    }
                    if (n > 120 && len > 1) break
                }
                rounds++
            } while (better && rounds < if (n > 120) 3 else 20)
            if (c < bestCost) { bestCost = c; best = o }
        }
        return best!!.toList()
    }

    private fun move(o: IntArray, from: Int, len: Int, to: Int, flip: Boolean): IntArray {
        val out = IntArray(o.size)
        var read = 0
        for (k in out.indices) {
            if (k in to until to + len) {
                out[k] = o[if (flip) from + len - 1 - (k - to) else from + (k - to)]
            } else {
                if (read == from) read += len
                out[k] = o[read++]
            }
        }
        return out
    }
}
