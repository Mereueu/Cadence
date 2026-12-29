package com.cadence.player.audio

import android.media.AudioTimestamp
import android.media.AudioTrack
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The last step before a deck's sound goes to the phone's output: after effects, tempo and key.
 * Normally it only counts; while a mix is being recorded it also keeps a copy, together with which
 * part of it is being heard at any moment.
 */
@OptIn(UnstableApi::class)
class OutputTap : BaseAudioProcessor() {

    /** The sink this tap sits in, to ask how far its output has got. */
    @Volatile var sink: DefaultAudioSink? = null
    @Volatile private var lane: MixLane? = null

    private var rate = 44100
    private var channels = 2
    private var counted: AudioTrack? = null
    /** Frames handed to the current output since it was opened. */
    @Volatile private var sinceOpen = 0L
    private val lock = Any()

    fun start(target: MixLane) = synchronized(lock) { lane = target }
    fun stop() = synchronized(lock) { lane = null }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun onFlush() {
        if (inputAudioFormat.channelCount > 0) {
            rate = inputAudioFormat.sampleRate
            channels = inputAudioFormat.channelCount
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        synchronized(lock) {
            val track = trackOf(sink)
            if (track !== counted) {
                counted = track
                sinceOpen = 0L
            }
            val frames = bytes / (2 * channels)
            lane?.let { l ->
                val s = inputBuffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
                val second = if (channels > 1) 1 else 0
                val ch = channels
                l.stream.put(frames, rate, { s.get(it * ch) / 32768f }, { s.get(it * ch + second) / 32768f })
            }
            sinceOpen += frames
        }
        replaceOutputBuffer(bytes).put(inputBuffer).flip()
    }

    private val stamp = AudioTimestamp()
    private var delay = 0.0

    /** Notes what is being heard right now. Call every few hundredths of a second while recording. */
    fun note() {
        synchronized(lock) {
            val l = lane ?: return
            val track = counted
            val now = System.nanoTime()
            if (track == null || track !== trackOf(sink)) {
                l.log.add(now, l.stream.written.toDouble(), playing = false)
                return
            }
            val playing: Boolean
            val heard: Double
            try {
                playing = track.playState == AudioTrack.PLAYSTATE_PLAYING
                val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                val age = if (track.getTimestamp(stamp)) now - stamp.nanoTime else Long.MAX_VALUE
                if (playing && stamp.framePosition > 0 && age in 0..500_000_000L) {
                    val exact = stamp.framePosition + age * (rate / 1e9)
                    delay = (head - exact).coerceIn(0.0, rate.toDouble())
                    heard = exact
                } else {
                    // Just started or paused: go by the output's own counter and the delay seen before.
                    heard = (head - delay).coerceAtLeast(0.0)
                }
            } catch (_: IllegalStateException) {
                l.log.add(now, l.stream.written.toDouble(), playing = false)
                return
            }
            val behind = (sinceOpen - heard) * MIX_RATE / rate
            l.log.add(now, l.stream.written - behind, playing && heard > 0 && heard < sinceOpen)
        }
    }

    companion object {
        /** Media3 1.4.1 has no public way to its output; the field is kept by name in proguard-rules.pro. */
        private val trackField = runCatching { DefaultAudioSink::class.java.getDeclaredField("audioTrack").apply { isAccessible = true } }.getOrNull()
        val available: Boolean get() = trackField != null
        private fun trackOf(sink: DefaultAudioSink?): AudioTrack? = if (sink == null) null else runCatching { trackField?.get(sink) as? AudioTrack }.getOrNull()
    }
}

/** Media3's normal chain (own effects, then tempo and key) with the tap at the very end. */
@OptIn(UnstableApi::class)
class DeckChain(vararg effects: AudioProcessor, tap: OutputTap) : AudioProcessorChain {
    private val sonic = SonicAudioProcessor()
    private val all: Array<AudioProcessor> = arrayOf(*effects, sonic, tap)

    override fun getAudioProcessors(): Array<AudioProcessor> = all

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        sonic.setSpeed(playbackParameters.speed)
        sonic.setPitch(playbackParameters.pitch)
        return playbackParameters
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false
    override fun getMediaDuration(playoutDuration: Long): Long = if (sonic.isActive) sonic.getMediaDuration(playoutDuration) else playoutDuration
    override fun getSkippedOutputFrameCount(): Long = 0L
}
