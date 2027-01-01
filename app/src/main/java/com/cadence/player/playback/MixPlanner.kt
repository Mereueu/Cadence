package com.cadence.player.playback

import com.cadence.player.audio.Camelot
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.audio.WaveData
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Decides where two songs go together, for how long and how. Pure functions, covered by unit tests. */
object MixPlanner {

    /** The last moment of [a] worth mixing out of: a fade-out or silence at the end is left alone. */
    fun usefulEndMs(a: TrackAnalysis, durationMs: Long): Long {
        val peaks = a.wavePeak
        val last = peaks.indexOfLast { (it.toInt() and 0xFF) >= 38 }
        if (last < peaks.size / 2) return durationMs - 300
        return min(durationMs - 300, (last + 1L) * a.durationMs / peaks.size)
    }

    fun plan(
        a: TrackAnalysis?, b: TrackAnalysis?, curId: Long, nextId: Long, fromIndex: Int, toIndex: Int, durA: Long,
        cfg: AutoDj.Config,
    ): AutoDj.Plan {
        if (a == null || b == null) {
            val len = 6000L
            return AutoDj.Plan(
                fromId = curId, toId = nextId, fromIndex = fromIndex, toIndex = toIndex,
                outStartMs = max(0L, durA - len - 400), lengthMs = len, inStartMs = 0L, speed = 1f,
                style = if (cfg.style == AutoDj.Style.AUTO) AutoDj.Style.BLEND else cfg.style, bars = 0,
                beatMatched = false, keyScore = null, analysed = false,
            )
        }
        val barA = a.barMs
        val ratio = Camelot.tempoRatio(b.bpm, a.bpm)
        val matched = cfg.beatMatch && abs(ratio - 1f) <= cfg.maxTempoPct / 100f
        val speed = if (matched) ratio else 1f
        val key = Camelot.compatibility(a.keyIndex, b.keyIndex)
        val end = usefulEndMs(a, durA)
        val style = when {
            cfg.style == AutoDj.Style.CUT -> AutoDj.Style.CUT
            // Two beats that can't be lined up must not be heard together, whatever the chosen style.
            !matched && cfg.beatMatch -> AutoDj.Style.ECHO
            cfg.style != AutoDj.Style.AUTO -> cfg.style
            else -> AutoDj.Style.BLEND
        }
        val outBars = Bands(a)
        val inBars = Bands(b)
        // The bar in which the incoming song has found its bass: nothing before it can carry the music alone.
        val arrival = inBars.arrival()

        if (style == AutoDj.Style.CUT || style == AutoDj.Style.ECHO) {
            val bars = if (style == AutoDj.Style.CUT) 0 else 4
            var lengthMs = if (bars == 0) a.beatMs.toLong() else (bars * barA).toLong()
            var start = a.snapToPhrase(end - lengthMs + (barA / 4).toLong(), 4)
            while (start > end - lengthMs + barA / 4) start -= (barA * 4).toLong()
            start = start.coerceAtLeast(0L)
            lengthMs = min(lengthMs, max(1000L, durA - start - 100))
            // A long quiet beginning right after a loud song would be a hole: come in closer to the bass.
            val enter = if (cfg.skipIntros) arrival else if (arrival > 8) arrival - 8 else 0
            var inStart = b.firstDownbeatMs + (enter * b.barMs).toLong()
            if (style == AutoDj.Style.ECHO) inStart -= (lengthMs * MixCurves.swapAt(style) * speed).toLong()
            return AutoDj.Plan(
                fromId = curId, toId = nextId, fromIndex = fromIndex, toIndex = toIndex,
                outStartMs = start, lengthMs = lengthMs, inStartMs = inStart, speed = speed,
                style = style, bars = bars, beatMatched = matched, keyScore = key, analysed = true,
            )
        }

        // Try the places a DJ would consider and listen, roughly, to what each mix would sound like.
        val clash = key < 0.5f
        val longest = if (clash) min(cfg.maxBars, 16) else cfg.maxBars
        val lengths = listOf(32, 16, 8, 4).filter { it <= longest && it >= min(longest, 8) }
        val endBar = (end - a.firstDownbeatMs) / barA
        var best: Try? = null
        for (bars in lengths) {
            val curve = Array(bars * 2) { MixCurves.at(style, (it + 0.5f) / (bars * 2), bars * 4, clash) }
            val latest = ((endBar + 0.25 - bars) / 4).toInt() * 4
            val outs = (latest downTo max(latest - 24, 0) step 4).toList().ifEmpty { listOf(0) }
            val ins = ((0..min(64, inBars.bars / 2) step 4) + (arrival - bars / 2)).filter { it >= 0 }.distinct()
            for (o in outs) for (i in ins) {
                val c = cost(outBars, inBars, o, i, bars, curve, cfg, longest, endBar, arrival)
                if (best == null || c < best.cost - 1e-4) best = Try(c, o, i, bars)
            }
        }
        val pick = best!!
        val bars = pick.bars
        val finalStyle = if (cfg.style == AutoDj.Style.AUTO && bars <= 8 && !clash) AutoDj.Style.BASS_SWAP else style
        val start = (a.firstDownbeatMs + pick.out * barA).toLong().coerceAtLeast(0L)
        // A mix that would run a moment past the end gets that much shorter; the bar it starts on stays.
        val lengthMs = min((bars * barA).toLong(), max(1000L, durA - start - 100))
        val inStart = b.firstDownbeatMs + (pick.into * b.barMs).toLong()

        return AutoDj.Plan(
            fromId = curId, toId = nextId, fromIndex = fromIndex, toIndex = toIndex,
            outStartMs = start, lengthMs = lengthMs, inStartMs = inStart, speed = speed,
            style = finalStyle, bars = bars,
            beatMatched = matched, keyScore = key, analysed = true,
        )
    }

    private class Try(val cost: Float, val out: Int, val into: Int, val bars: Int)

    /** How loud lows, mids and highs are in each bar, compared with the full parts of the same song (1 = full). */
    class Bands(a: TrackAnalysis) {
        private val firstBin = a.firstDownbeatMs.toDouble() / a.durationMs.coerceAtLeast(1) * a.waveLow.size
        private val binsPerBar = a.barMs / a.durationMs.coerceAtLeast(1) * a.waveLow.size
        val bars = if (binsPerBar <= 0) 0 else ((a.waveLow.size - firstBin) / binsPerBar).toInt().coerceAtLeast(0)
        private val low = perBar(a.waveLow)
        private val mid = perBar(a.waveMid)
        private val high = perBar(a.waveHigh)

        private fun perBar(wave: ByteArray): FloatArray {
            val v = FloatArray(bars) { b ->
                val from = (firstBin + b * binsPerBar).toInt().coerceIn(0, wave.size)
                val to = (firstBin + (b + 1) * binsPerBar).toInt().coerceIn(from, wave.size)
                var s = 0f
                for (i in from until to) s += (wave[i].toInt() and 0xFF)
                if (to > from) s / (to - from) else 0f
            }
            if (v.isEmpty()) return v
            val full = v.sorted()[(v.size * 0.75).toInt().coerceAtMost(v.size - 1)].coerceAtLeast(1f)
            return FloatArray(v.size) { min(v[it] / full, 1.1f) }
        }

        fun low(bar: Int) = low.getOrElse(bar) { 0f }
        fun mid(bar: Int) = mid.getOrElse(bar) { 0f }
        fun high(bar: Int) = high.getOrElse(bar) { 0f }

        /** First bar from which the bass stays, or 0 when it is there at once (or never really). */
        fun arrival(): Int {
            for (b in 0 until min(bars / 2, 72)) if ((b until b + 4).all { low(it) > 0.72f }) return b
            return 0
        }
    }

    /** Lower is better: holes in the sound count most, then music that is skipped, then odd bar numbers. */
    private fun cost(
        a: Bands, b: Bands, out: Int, into: Int, bars: Int, curve: Array<Pair<Tone, Tone>>, cfg: AutoDj.Config,
        longest: Int, endBar: Double, arrival: Int,
    ): Float {
        fun gain(db: Float) = Math.pow(10.0, db / 20.0).toFloat()
        var holes = 0f
        // Also the four bars after the mix, when the new song is on its own.
        for (k in 0 until bars * 2 + 8) {
            val bar = k / 2
            val loud: Float
            if (k < curve.size) {
                val (ta, tb) = curve[k]
                val cutA = if (ta.highPassHz > 120f) 0.4f else 1f
                val low = max(a.low(out + bar) * ta.volume * gain(ta.lowDb) * cutA, b.low(into + bar) * tb.volume * gain(tb.lowDb))
                fun both(x: Float, y: Float) = min(1.1f, Math.hypot(x.toDouble(), y.toDouble()).toFloat())
                val mid = both(a.mid(out + bar) * ta.volume * gain(ta.midDb), b.mid(into + bar) * tb.volume * gain(tb.midDb))
                val high = both(a.high(out + bar) * ta.volume * gain(ta.highDb), b.high(into + bar) * tb.volume * gain(tb.highDb))
                loud = low * 0.45f + mid * 0.35f + high * 0.2f
            } else {
                loud = b.low(into + bar) * 0.45f + b.mid(into + bar) * 0.35f + b.high(into + bar) * 0.2f
            }
            val hole = max(0f, 0.85f - loud)
            holes += hole * hole / 2
        }
        val skipped = if (cfg.skipIntros) 0f else into * 0.03f
        val cutShort = max(0.0, endBar - out - bars).toFloat() * 0.035f
        val phrase = (if (out % 8 != 0) 0.25f else 0f) + (if (into % 8 != 0 && into != arrival - bars / 2) 0.25f else 0f)
        // The moment every DJ goes for: the new bass arrives just when it is handed over.
        val drop = if (arrival > 0 && into + bars / 2 == arrival) -0.4f else 0f
        val short = 0.22f * (Math.log(longest.toDouble() / bars) / Math.log(2.0)).toFloat()
        return holes * 1.6f + skipped + cutShort + phrase + drop + short
    }
}

/** The same mix, started at [startMs] instead: as many whole bars as there is room for. Null when it's too late. */
fun AutoDj.Plan.movedTo(startMs: Long, a: TrackAnalysis?, durationMs: Long): AutoDj.Plan? {
    val room = durationMs - 300 - startMs
    if (a == null || bars == 0) return if (room < 1000) null else copy(outStartMs = startMs, lengthMs = min(lengthMs, room))
    val fit = listOf(32, 16, 8, 4, 2).firstOrNull { it <= bars && it * a.barMs <= room } ?: return null
    val length = (fit * a.barMs).toLong()
    // The moment the next song's bass comes in stays the same.
    val sooner = ((lengthMs - length) * MixCurves.swapAt(style) * speed).toLong()
    return copy(outStartMs = startMs, lengthMs = length, bars = fit, inStartMs = inStartMs + sooner)
}

/**
 * Where the beats of a stretch of a song really fall, compared with its overall beat grid: read from
 * the kicks in the detailed waveform. Even a good grid is often 10–20 ms off at the end of a long song.
 */
class LocalGrid(private val early: Double, private val late: Double, private val fromMs: Long, private val toMs: Long) {
    fun shiftAt(ms: Long): Double {
        if (toMs <= fromMs) return early
        return early + (late - early) * ((ms - fromMs).toDouble() / (toMs - fromMs)).coerceIn(0.0, 1.0)
    }

    fun beatAt(a: TrackAnalysis, ms: Double): Double = (ms - shiftAt(ms.toLong()) - a.firstDownbeatMs) / a.beatMs

    companion object {
        val NONE = LocalGrid(0.0, 0.0, 0, 0)
        private const val REACH_MS = 50

        fun of(a: TrackAnalysis, wave: WaveData?, fromMs: Long, toMs: Long): LocalGrid {
            if (wave == null || wave.msPerBin > 12 || toMs - fromMs < 2000) return NONE
            val half = (fromMs + toMs) / 2
            val e = shift(a, wave, fromMs, half)
            val l = shift(a, wave, half, toMs)
            return when {
                e == null && l == null -> NONE
                e == null -> LocalGrid(l!!, l, 0, 0)
                l == null || abs(e - l) > 20 -> LocalGrid(e, e, 0, 0)
                else -> LocalGrid(e, l, fromMs + (toMs - fromMs) / 4, toMs - (toMs - fromMs) / 4)
            }
        }

        /** How many ms after the grid the kicks come in this stretch; null when there is no clear beat. */
        fun shift(a: TrackAnalysis, wave: WaveData, fromMs: Long, toMs: Long): Double? {
            val firstBeat = Math.ceil((max(fromMs, 0L) - a.firstDownbeatMs) / a.beatMs).toInt()
            val lastBeat = Math.floor((toMs - a.firstDownbeatMs) / a.beatMs).toInt()
            if (lastBeat - firstBeat < 7) return null
            fun low(i: Int) = if (i in 0 until wave.size) (wave.low[i].toInt() and 0xFF) / 255.0 else 0.0
            // The attack of a kick: how much the bass grows from one slice to the next, read between slices too.
            fun attack(ms: Double): Double {
                val at = ms / wave.msPerBin
                val i = Math.floor(at).toInt()
                fun rise(k: Int) = max(0.0, low(k) - low(k - 1))
                return rise(i) * (1 - (at - i)) + rise(i + 1) * (at - i)
            }
            val score = DoubleArray(REACH_MS + 1) { k ->
                val d = (k - REACH_MS / 2) * 2.0
                var s = 0.0
                for (n in firstBeat..lastBeat) s += attack(a.firstDownbeatMs + n * a.beatMs + d)
                s
            }
            var best = 0
            for (k in score.indices) if (score[k] > score[best]) best = k
            val mean = score.average()
            if (best == 0 || best == score.lastIndex || score[best] < mean * 1.6 || score[best] / (lastBeat - firstBeat + 1) < 0.04) return null
            // Centre of the top, which is finer than both the slices and the steps.
            var sum = 0.0; var weight = 0.0
            for (k in max(0, best - 5)..min(score.lastIndex, best + 5)) {
                val w = max(0.0, score[k] - score[best] * 0.5)
                sum += w * (k - REACH_MS / 2) * 2.0; weight += w
            }
            // A rise "into" slice i is centred on its start; the analyser's beats are the attack itself.
            return sum / weight
        }
    }
}
