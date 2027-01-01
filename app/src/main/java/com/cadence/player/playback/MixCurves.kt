package com.cadence.player.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Where the mixer stands for one deck at one moment: fader, three EQ bands in dB, two filters and the echo. */
data class Tone(
    val volume: Float = 1f,
    val lowDb: Float = 0f,
    val midDb: Float = 0f,
    val highDb: Float = 0f,
    val highPassHz: Float = 0f,
    val lowPassHz: Float = 20_000f,
    val echoWet: Float = 0f,
    val dry: Float = 1f,
)

/**
 * The hand movements of a transition, as pure functions of how far it is (0..1). Only one deck has the
 * bass at any time; it changes hands in one beat, on the bar in the middle of the mix. The highs and mids
 * of the incoming song open up slowly while those of the outgoing one go down.
 */
object MixCurves {
    /** The bass is "out" here: inaudible under the other deck's bass. */
    const val BASS_OUT = -36f

    fun smooth(from: Float, to: Float, x: Float): Float {
        if (to <= from) return if (x >= to) 1f else 0f
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Where in the mix the bass changes hands. */
    fun swapAt(style: AutoDj.Style): Float = when (style) {
        AutoDj.Style.ECHO -> 0.5f
        AutoDj.Style.CUT -> 1f
        else -> 0.5f
    }

    /**
     * [x] is the position in the mix, [beats] its length in beats, [clash] true when the keys don't go
     * together, so the melodies should overlap less. Returns the outgoing and the incoming deck.
     */
    fun at(style: AutoDj.Style, x: Float, beats: Int, clash: Boolean = false): Pair<Tone, Tone> {
        val p = x.coerceIn(0f, 1f)
        val beat = 1f / beats.coerceAtLeast(4)
        // Finished exactly on the bar: the new bass is there for its first kick.
        val swap = smooth(0.5f - beat, 0.5f, p)
        return when (style) {
            AutoDj.Style.AUTO, AutoDj.Style.BLEND -> {
                // With clashing keys, the incoming melody waits until the outgoing one is nearly gone.
                val midsIn = if (clash) smooth(0.42f, 0.66f, p) else smooth(0.15f, 0.55f, p)
                val midsOut = if (clash) smooth(0.34f, 0.58f, p) else smooth(0.45f, 0.88f, p)
                val out = Tone(
                    volume = fall(0.68f, 1f, p),
                    lowDb = mix(0f, BASS_OUT, swap),
                    midDb = mix(0f, if (clash) -20f else -13f, midsOut),
                    highDb = mix(0f, -20f, smooth(0.34f, 0.82f, p)),
                    highPassHz = if (p < 0.7f) 0f else 20f * 20f.pow((p - 0.7f) / 0.3f),
                )
                val into = Tone(
                    volume = rise(0f, 0.26f, p),
                    lowDb = mix(BASS_OUT, 0f, swap),
                    midDb = mix(if (clash) -20f else -11f, 0f, midsIn),
                    highDb = mix(-16f, 0f, smooth(0.08f, 0.48f, p)),
                )
                out to into
            }
            AutoDj.Style.BASS_SWAP -> Tone(
                volume = fall(0.62f, 1f, p),
                lowDb = mix(0f, BASS_OUT, swap),
                midDb = mix(0f, if (clash) -20f else -9f, smooth(0.5f, 0.75f, p)),
                highDb = mix(0f, -14f, smooth(0.5f, 0.8f, p)),
            ) to Tone(
                volume = rise(0f, 0.18f, p),
                lowDb = mix(BASS_OUT, 0f, swap),
                midDb = mix(if (clash) -20f else -6f, 0f, smooth(0.25f, 0.5f, p)),
                highDb = mix(-9f, 0f, smooth(0.05f, 0.35f, p)),
            )
            AutoDj.Style.FILTER -> Tone(
                volume = fall(0.75f, 1f, p),
                lowDb = mix(0f, BASS_OUT, swap),
                highPassHz = if (p < 0.08f) 0f else 20f * 150f.pow((p - 0.08f) / 0.92f),
            ) to Tone(
                volume = rise(0f, 0.2f, p),
                lowDb = mix(BASS_OUT, 0f, swap),
                lowPassHz = if (p > 0.9f) 20_000f else 350f * 57f.pow(p / 0.9f),
            )
            // For songs whose beats can't be lined up: one leaves in an echo, the other starts on the bar.
            AutoDj.Style.ECHO -> Tone(
                volume = 1f - smooth(0.9f, 1f, p),
                lowDb = mix(0f, BASS_OUT, smooth(0.2f, 0.5f, p)),
                highDb = mix(0f, -10f, smooth(0.5f, 0.9f, p)),
                highPassHz = if (p < 0.1f) 0f else 20f * 30f.pow(smooth(0.1f, 0.6f, p)),
                echoWet = if (p < 0.35f || p > 0.52f) 0f else 0.75f,
                dry = 1f - smooth(0.5f - beat / 2, 0.5f, p),
            ) to Tone(volume = if (p < 0.5f - beat / 2) 0f else smooth(0.5f - beat / 2, 0.5f, p))
            AutoDj.Style.CUT -> Tone(volume = 1f - p) to Tone(volume = p)
        }
    }

    /** Equal-power fades: no dip in loudness where both decks are halfway. */
    private fun rise(from: Float, to: Float, x: Float): Float = sin(((x - from) / (to - from)).coerceIn(0f, 1f) * PI / 2).toFloat()
    private fun fall(from: Float, to: Float, x: Float): Float = cos(((x - from) / (to - from)).coerceIn(0f, 1f) * PI / 2).toFloat()
}
