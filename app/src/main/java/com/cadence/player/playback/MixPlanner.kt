package com.cadence.player.playback

import com.cadence.player.audio.Camelot
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.audio.WaveData
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Decides where two songs go together, for how long and how. Pure functions, covered by unit tests. */
object MixPlanner {

    /** The last moment of [a] worth mixing out of: a fade-out or silence at the end is left alone. */
    fun usefulEndMs(a: TrackAnalysis, durationMs: Long): Long {
        val peaks = a.wavePeak
        val last = peaks.indexOfLast { (it.toInt() and 0xFF) >= 38 }
        if (last < peaks.size / 2) return durationMs - 300
        return min(durationMs - 300, (last + 1L) * a.durationMs / peaks.size)
    }

    private fun barsBetween(a: TrackAnalysis, from: Long, to: Long): Int = ((to - from) / a.barMs + 0.2).toInt()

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
        val outro = if (a.outroStartMs < end - barA * 3.5) barsBetween(a, a.outroStartMs, end) else 0
        val intro = if (b.introEndMs > 0) ((b.introEndMs - b.firstDownbeatMs) / b.barMs).roundToInt() else 0

        // Two full songs on top of each other get crowded: the less room they leave, the shorter the mix.
        var bars = cfg.maxBars
        if (outro < 8 && intro < 8) bars = min(bars, 8)
        else bars = min(bars, max(8, max(outro, intro)))
        if (key < 0.5f) bars = min(bars, 16)
        bars = listOf(32, 16, 8, 4).firstOrNull { it <= bars } ?: 4

        val style = when {
            cfg.style == AutoDj.Style.CUT -> AutoDj.Style.CUT
            // Two beats that can't be lined up must not be heard together, whatever the chosen style.
            !matched && cfg.beatMatch -> AutoDj.Style.ECHO
            cfg.style != AutoDj.Style.AUTO -> cfg.style
            !matched -> AutoDj.Style.BLEND
            bars <= 4 -> AutoDj.Style.BASS_SWAP
            bars == 8 && outro < 4 && intro < 4 && key >= 0.5f -> AutoDj.Style.BASS_SWAP
            else -> AutoDj.Style.BLEND
        }
        if (style == AutoDj.Style.ECHO) bars = 4
        var lengthMs = if (style == AutoDj.Style.CUT) a.beatMs.toLong() else (bars * barA).toLong()

        // Out: from the start of the outro if that gives enough room, and always on a phrase.
        val latest = end - lengthMs
        var start = when {
            style == AutoDj.Style.CUT || style == AutoDj.Style.ECHO -> if (outro >= 8) a.outroStartMs else latest
            outro > 0 -> a.outroStartMs
            else -> latest
        }
        start = a.snapToPhrase(min(start, latest) + (barA / 4).toLong(), if (bars >= 8) 8 else 4)
        while (start > latest + barA / 4) start -= (barA * 4).toLong()
        // A phrase boundary long before the end would cut the song short: then a 4-bar boundary has to do.
        if (latest - start > barA * 8 && outro < 4) start = a.snapToPhrase(latest + (barA / 4).toLong(), 4)
        start = start.coerceAtLeast(0L)
        // A mix that would run a moment past the end gets that much shorter; the bar it starts on stays.
        lengthMs = min(lengthMs, max(1000L, durA - start - 100))

        // In: the incoming song's groove starts either when the bass changes hands or when the mix is over.
        val swapBars = bars / 2
        val first = b.firstDownbeatMs
        val wantBar: Int = when {
            style == AutoDj.Style.CUT || style == AutoDj.Style.ECHO -> if (cfg.skipIntros) intro else 0
            cfg.skipIntros && intro > 0 -> intro - swapBars
            intro >= bars -> intro - bars
            intro >= swapBars -> intro - swapBars
            else -> 0
        }
        var inStart = first + (max(wantBar, 0) * b.barMs).toLong()
        // With an echo the next song comes in halfway, on its first beat.
        if (style == AutoDj.Style.ECHO) inStart -= (lengthMs * MixCurves.swapAt(style) * speed).toLong()

        return AutoDj.Plan(
            fromId = curId, toId = nextId, fromIndex = fromIndex, toIndex = toIndex,
            outStartMs = start, lengthMs = lengthMs, inStartMs = inStart, speed = speed,
            style = style, bars = if (style == AutoDj.Style.CUT) 0 else bars,
            beatMatched = matched, keyScore = key, analysed = true,
        )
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
