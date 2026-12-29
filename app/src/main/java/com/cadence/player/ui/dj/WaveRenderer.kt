package com.cadence.player.ui.dj

import android.graphics.Paint
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.cadence.player.audio.WaveData
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Colours of a scrolling waveform, from the bass in the middle to the treble outside. */
data class WaveColors(val low: Color, val mid: Color, val high: Color, val background: Color)

/**
 * Draws a scrolling waveform every frame. Each band is sent to the graphics chip as one batch, and
 * when zoomed out neighbouring slices are merged, so detail never costs smoothness.
 */
@Stable
class WaveRenderer {
    private var lowPts = FloatArray(0)
    private var midPts = FloatArray(0)
    private var highPts = FloatArray(0)
    private val paint = Paint().apply {
        isAntiAlias = true
        strokeCap = Paint.Cap.BUTT
        style = Paint.Style.STROKE
    }

    fun draw(scope: DrawScope, wave: WaveData, centerMs: Double, windowMs: Double, colors: WaveColors) = with(scope) {
        val w = size.width
        val mid = size.height / 2f
        val pxPerMs = w / windowMs
        val startMs = centerMs - windowMs / 2
        val stride = strideFor(wave.msPerBin * pxPerMs, 2.4.dp.toPx().toDouble())
        val barMs = wave.msPerBin * stride
        // Bars are counted from the start of the song, so they never flicker while scrolling.
        val first = max(0, floor(startMs / barMs).toInt())
        val last = minOf((wave.size - 1) / stride, ceil((startMs + windowMs) / barMs).toInt())
        val count = last - first + 1
        if (count > 0) {
            if (lowPts.size < count * 4) {
                lowPts = FloatArray(count * 4)
                midPts = FloatArray(count * 4)
                highPts = FloatArray(count * 4)
            }
            var o = 0
            for (g in first..last) {
                var peak = 0; var lo = 0; var md = 0; var hi = 0
                for (i in g * stride until minOf(wave.size, (g + 1) * stride)) {
                    peak = max(peak, wave.peak[i].toInt() and 0xFF)
                    lo = max(lo, wave.low[i].toInt() and 0xFF)
                    md = max(md, wave.mid[i].toInt() and 0xFF)
                    hi = max(hi, wave.high[i].toInt() and 0xFF)
                }
                val x = (((g + 0.5) * barMs - startMs) * pxPerMs).toFloat()
                val amp = peak / 255f * (mid - 2f)
                val total = (lo + md + hi).coerceAtLeast(1).toFloat()
                val lowH = amp * lo / total
                val midH = lowH + amp * md / total
                put(lowPts, o, x, mid, lowH)
                put(midPts, o, x, mid, midH)
                put(highPts, o, x, mid, amp)
                o += 4
            }
            paint.strokeWidth = (barMs * pxPerMs * 0.74).toFloat()
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                paint.color = colors.high.toArgb(); c.drawLines(highPts, 0, o, paint)
                paint.color = colors.mid.toArgb(); c.drawLines(midPts, 0, o, paint)
                paint.color = colors.low.toArgb(); c.drawLines(lowPts, 0, o, paint)
            }
        }
        // The part already played is dimmed.
        drawRect(colors.background.copy(alpha = 0.55f), Offset.Zero, Size(w / 2f, size.height))
    }

    private fun put(pts: FloatArray, o: Int, x: Float, mid: Float, h: Float) {
        pts[o] = x; pts[o + 1] = mid - h; pts[o + 2] = x; pts[o + 3] = mid + h
    }

    companion object {
        /** How many slices to merge so bars are at least [minPx] apart: a power of two, so zooming is steady. */
        fun strideFor(binPx: Double, minPx: Double): Int {
            var stride = 1
            while (binPx * stride < minPx && stride < 1024) stride *= 2
            return stride
        }
    }
}
