package com.cadence.player.ui.glow

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.cadence.player.R
import com.cadence.player.playback.ArtRequest
import com.cadence.player.playback.ArtworkLoader
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colours and type of the Afterglow look. */
object Glow {
    val Night = Color(0xFF0B1120)
    val Peach = Color(0xFFFFB08F)
    val Soft = Color(0xFFD5DEEA)
    val Quiet = Color(0xFFA9B6CA)
    /** Translucent panel on top of the glow. */
    val Panel = Color.White.copy(alpha = 0.11f)
    val Bar = Color(0xFF243451)

    @OptIn(ExperimentalTextApi::class)
    private fun family(res: Int, vararg weights: Int) = FontFamily(
        weights.map { w -> Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) }
    )

    val Heading = family(R.font.bricolage, 600, 700)
    val Body = family(R.font.figtree, 400, 500, 600, 700)

    val typography = Typography(
        displaySmall = TextStyle(fontFamily = Heading, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 38.sp, letterSpacing = (-0.7).sp),
        headlineMedium = TextStyle(fontFamily = Heading, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp),
        headlineSmall = TextStyle(fontFamily = Heading, fontWeight = FontWeight.Bold, fontSize = 25.sp, lineHeight = 30.sp, letterSpacing = (-0.4).sp),
        titleLarge = TextStyle(fontFamily = Heading, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp),
        titleMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp),
        titleSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp),
        labelLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp),
        labelSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    )
}

/**
 * The album cover as a soft glow. The cover is shrunk to a few dozen pixels and blurred once,
 * then stretched over the screen, so it costs next to nothing and works on every Android version.
 */
@Composable
fun GlowBackdrop(art: ArtRequest?, scrim: Brush, modifier: Modifier = Modifier, strength: Float = 1f) {
    val context = LocalContext.current.applicationContext
    val glow by produceState<ImageBitmap?>(null, art) {
        value = if (art == null) null else withContext(Dispatchers.Default) {
            runCatching { ArtworkLoader.load(context, art, 300)?.let { soften(it) } }.getOrNull()
        }
    }
    val accent = MaterialTheme.colorScheme.primary
    Crossfade(glow, modifier, tween(900), label = "glow") { image ->
        Canvas(Modifier.fillMaxSize()) {
            if (image != null) {
                // Cover the screen, a little larger than it so the edges never show.
                val side = (max(size.width, size.height) * 1.15f).toInt()
                drawImage(
                    image,
                    dstOffset = IntOffset(((size.width - side) / 2).toInt(), ((size.height - side) / 2 - size.height * 0.08f).toInt()),
                    dstSize = IntSize(side, side),
                    alpha = strength,
                    filterQuality = FilterQuality.High,
                )
            } else {
                drawRect(Brush.radialGradient(listOf(accent.copy(alpha = 0.34f * strength), Color.Transparent), Offset(size.width * 0.8f, 0f), size.width * 1.1f))
                drawRect(Brush.radialGradient(listOf(Color(0xFF2F7F8C).copy(alpha = 0.45f * strength), Color.Transparent), Offset(0f, size.height * 0.45f), size.width * 1.1f))
            }
            drawRect(scrim)
        }
    }
}

private const val N = 48

private fun soften(source: Bitmap): ImageBitmap = softenCover(source).asImageBitmap()

/** The cover as a soft blur of its colours, a few dozen pixels wide. */
internal fun softenCover(source: Bitmap): Bitmap {
    val small = Bitmap.createScaledBitmap(source, N, N, true).copy(Bitmap.Config.ARGB_8888, true)
    val px = IntArray(N * N)
    small.getPixels(px, 0, N, 0, 0, N, N)
    val rgb = Array(3) { c -> FloatArray(N * N) { ((px[it] shr (16 - 8 * c)) and 0xFF) / 255f } }
    repeat(3) { for (c in 0..2) rgb[c] = blur(blur(rgb[c], 1), N) }
    for (i in px.indices) {
        var r = rgb[0][i]; var g = rgb[1][i]; var b = rgb[2][i]
        val grey = 0.3f * r + 0.59f * g + 0.11f * b
        // Livelier colours, but never so bright that white text gets hard to read.
        val keep = if (grey > 0.5f) 0.5f / grey else 1f
        r = ((grey + (r - grey) * 1.35f) * keep).coerceIn(0f, 1f)
        g = ((grey + (g - grey) * 1.35f) * keep).coerceIn(0f, 1f)
        b = ((grey + (b - grey) * 1.35f) * keep).coerceIn(0f, 1f)
        px[i] = (0xFF shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()
    }
    small.setPixels(px, 0, N, 0, 0, N, N)
    return small
}

/** One box-blur pass along rows ([step] 1) or columns ([step] N). */
private fun blur(v: FloatArray, step: Int): FloatArray {
    val radius = 5
    val out = FloatArray(v.size)
    for (line in 0 until N) {
        val base = if (step == 1) line * N else line
        for (i in 0 until N) {
            var sum = 0f
            for (k in -radius..radius) sum += v[base + (i + k).coerceIn(0, N - 1) * step]
            out[base + i * step] = sum / (2 * radius + 1)
        }
    }
    return out
}
