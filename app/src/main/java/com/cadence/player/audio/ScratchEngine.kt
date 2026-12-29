package com.cadence.player.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The fast sound path for scratching. The normal players queue 100–220 ms of sound, which is far
 * too slow for a hand on a record, so while a platter is touched its deck is played from here: a
 * small low-latency output that runs for as long as the DJ screen is open.
 */
@OptIn(UnstableApi::class)
class ScratchEngine(context: Context, private val sessionId: Int) {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val rate = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 8000..192_000 } ?: 48000
    private val burst = (audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 256).coerceIn(64, 960)

    val voiceA = ScratchVoice(rate)
    val voiceB = ScratchVoice(rate)
    /** The same EQ, filter, echo and fader as the decks themselves have. */
    val fxA = DjFxProcessor()
    val fxB = DjFxProcessor()

    /** While a mix is recorded, scratches go into it from here. */
    @Volatile var recordTo: MixLane? = null

    /** How long sound takes from here to the speaker, in ms. */
    @Volatile var latencyMs = 40.0
        private set

    /** False when the output could not be opened or stopped working. */
    @Volatile var alive = true
        private set

    @Volatile private var running = true
    private val thread = Thread({ run() }, "scratch").apply { start() }

    fun close() {
        running = false
        runCatching { thread.join(500) }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val track = runCatching { open() }.getOrNull()
        if (track == null) {
            alive = false
            return
        }
        try {
            for (fx in listOf(fxA, fxB)) {
                fx.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
                fx.flush()
            }
            val mix = IntArray(burst * 2)
            val voice = ShortArray(burst * 2)
            val out = ShortArray(burst * 2)
            val bytes = ByteBuffer.allocateDirect(burst * 4).order(ByteOrder.nativeOrder())
            val stamp = AudioTimestamp()
            var written = 0L
            var underruns = 0
            var loops = 0
            track.play()
            while (running) {
                val now = System.nanoTime()
                mix.fill(0)
                for (deck in 0..1) {
                    val v = if (deck == 0) voiceA else voiceB
                    val fx = if (deck == 0) fxA else fxB
                    if (!v.render(voice, burst, now)) continue
                    bytes.clear()
                    bytes.asShortBuffer().put(voice)
                    fx.queueInput(bytes)
                    val o = fx.output.order(ByteOrder.nativeOrder()).asShortBuffer()
                    for (i in 0 until minOf(mix.size, o.remaining())) mix[i] += o.get(i).toInt()
                }
                for (i in mix.indices) out[i] = mix[i].coerceIn(-32768, 32767).toShort()
                val w = track.write(out, 0, out.size)
                if (w < 0) break
                recordTo?.let { lane ->
                    lane.stream.put(burst, rate, { out[it * 2] / 32768f }, { out[it * 2 + 1] / 32768f })
                    if (loops % 5 == 0) lane.log.add(System.nanoTime(), lane.stream.written - latencyMs * MIX_RATE / 1000)
                }
                written += w / 2
                if (++loops % 50 == 0) {
                    // Keep the queue as short as this phone manages without dropouts.
                    val u = track.underrunCount
                    if (u > underruns) {
                        underruns = u
                        track.setBufferSizeInFrames(track.bufferSizeInFrames + burst)
                    }
                    if (track.getTimestamp(stamp)) {
                        val ms = (written - stamp.framePosition) * 1000.0 / rate - (System.nanoTime() - stamp.nanoTime) / 1e6
                        if (ms in 1.0..500.0) latencyMs += (ms - latencyMs) * 0.3
                    }
                }
            }
        } catch (_: Exception) {
            // No fast output on this phone: the jog wheel falls back to nudging.
        } finally {
            alive = false
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun open(): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(maxOf(least, burst * 4 * 4))
            .apply { if (sessionId != 0) setSessionId(sessionId) }
            .build()
        check(track.state == AudioTrack.STATE_INITIALIZED)
        track.setBufferSizeInFrames(burst * 2)
        return track
    }
}
