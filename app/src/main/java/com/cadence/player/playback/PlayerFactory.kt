package com.cadence.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.cadence.player.audio.DjFxProcessor
import com.cadence.player.audio.LiveAudio
import com.cadence.player.audio.DeckChain
import com.cadence.player.audio.LoopingAudioSink
import com.cadence.player.audio.OutputTap

/** The two decks share the same setup: DJ effects, then a tap feeding the visualizer. */
object Decks {
    val fxA = DjFxProcessor()
    val fxB = DjFxProcessor()
    /** Sample-accurate loop engines, set when each deck's player is built. */
    /** Copies of each deck's final sound for recording a mix. */
    val tapA = OutputTap()
    val tapB = OutputTap()
    @Volatile var loopA: LoopingAudioSink? = null
    @Volatile var loopB: LoopingAudioSink? = null
}

@OptIn(UnstableApi::class)
object PlayerFactory {

    /** Builds a player for deck A (main, owns audio focus) or deck B (the incoming track during a mix). */
    fun create(context: Context, deckB: Boolean): ExoPlayer {
        val fx = if (deckB) Decks.fxB else Decks.fxA
        val tap = if (deckB) LiveAudio.deckB else LiveAudio.deckA
        val output = if (deckB) Decks.tapB else Decks.tapA
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = LoopingAudioSink(DefaultAudioSink.Builder(context)
                .setAudioProcessorChain(DeckChain(fx, TeeAudioProcessor(tap), tap = output))
                // Smaller output buffer so faders, EQ and pads respond faster (default is 250–750 ms).
                .setAudioTrackBufferSizeProvider(
                    DefaultAudioTrackBufferSizeProvider.Builder()
                        .setMinPcmBufferDurationUs(100_000)
                        .setMaxPcmBufferDurationUs(220_000)
                        .build()
                )
                .build()
                .also { output.sink = it }
            ).also { if (deckB) Decks.loopB = it else Decks.loopA = it }
        }
        return ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ !deckB,
            )
            .setHandleAudioBecomingNoisy(!deckB)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }
}
