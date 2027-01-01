package com.cadence.player.playback

import android.content.Context
import android.net.Uri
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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import com.cadence.player.audio.DjFxProcessor
import com.cadence.player.audio.LiveAudio
import com.cadence.player.audio.DeckChain
import com.cadence.player.audio.LoopingAudioSink
import com.cadence.player.audio.OutputTap

/** The two decks share the same setup: DJ effects, then a tap feeding the visualizer. */
object Decks {
    @Volatile var fxA = DjFxProcessor()
        private set
    @Volatile var fxB = DjFxProcessor()
        private set
    /** Sample-accurate loop engines, set when each deck's player is built. */
    /** Copies of each deck's final sound for recording a mix. */
    @Volatile var tapA = OutputTap()
        private set
    @Volatile var tapB = OutputTap()
        private set
    @Volatile var loopA: LoopingAudioSink? = null
    @Volatile var loopB: LoopingAudioSink? = null

    /** Deck B's player has become deck A's and the other way round; everything that belongs to them moves along. */
    fun swap() {
        fxA = fxB.also { fxB = fxA }
        tapA = tapB.also { tapB = tapA }
        loopA = loopB.also { loopB = loopA }
        LiveAudio.swap()
    }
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
            .setMediaSourceFactory(DefaultMediaSourceFactory(context, ExactMp3(context)))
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

/**
 * Seeking in MP3 files is a guess by default, up to some tenths of a second off. Beat-matching needs the real
 * place, so songs on the phone are indexed while they are read. Very long files and streams are left as they were.
 */
@OptIn(UnstableApi::class)
private class ExactMp3(private val context: Context) : ExtractorsFactory {
    private val plain = DefaultExtractorsFactory()
    private val exact = DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)

    override fun createExtractors(): Array<Extractor> = plain.createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: MutableMap<String, MutableList<String>>): Array<Extractor> {
        val small = (uri.scheme == "content" || uri.scheme == "file") && runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length in 1..MAX_BYTES } == true
        }.getOrDefault(false)
        return (if (small) exact else plain).createExtractors(uri, responseHeaders)
    }

    private companion object {
        const val MAX_BYTES = 40L * 1024 * 1024
    }
}
