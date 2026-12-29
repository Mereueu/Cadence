package com.cadence.player.audio

import android.content.ContentUris
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The whole song of a deck, decoded, so a scratch can reach any point of it at once in both
 * directions. It lives in a temporary file mapped into memory (about 10 MB per minute), not in the
 * app's own memory, and disappears by itself when the deck gets another song.
 */
class PcmCache(private val context: Context) {

    private class Track(override val sampleRate: Int, private val data: ShortBuffer, val capacity: Long) : PcmSource {
        @Volatile override var frames = 0L
        override fun sample(frame: Long, channel: Int): Float = data.get((frame * 2).toInt() + channel) / 32768f
        fun put(frame: Long, left: Short, right: Short) {
            data.put((frame * 2).toInt(), left)
            data.put((frame * 2).toInt() + 1, right)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var songId: Long? = null
    @Volatile private var track: Track? = null

    /** Starts decoding [id] (or drops the current song when null). */
    fun request(id: Long?) {
        if (id == songId) return
        songId = id
        job?.cancel()
        track = null
        if (id == null) return
        job = scope.launch { runCatching { decode(id) { isActive } } }
    }

    /** The song, if it can be scratched around [positionMs]. */
    fun at(id: Long?, positionMs: Long): PcmSource? {
        val t = track ?: return null
        if (id == null || id != songId) return null
        return t.takeIf { it.frames > (positionMs + 500) * it.sampleRate / 1000 || job?.isCompleted == true }
    }

    fun clear() = request(null)

    private fun allocate(rate: Int, durationUs: Long): Track? {
        val seconds = durationUs / 1_000_000 + 2
        if (durationUs <= 0 || seconds > MAX_SECONDS) return null
        val frames = seconds * rate
        val bytes = frames * 4
        val dir = File(context.cacheDir, "decks").apply { mkdirs() }
        if (dir.usableSpace < bytes + 200_000_000L) return null
        val file = File.createTempFile("deck", ".pcm", dir)
        try {
            RandomAccessFile(file, "rw").use { f ->
                f.setLength(bytes)
                val map = f.channel.map(FileChannel.MapMode.READ_WRITE, 0, bytes).order(ByteOrder.nativeOrder())
                return Track(rate, map.asShortBuffer(), frames)
            }
        } finally {
            // The mapping stays valid; the space is given back once nothing uses it any more.
            file.delete()
        }
    }

    private fun decode(id: Long, wanted: () -> Boolean) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id), null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME) ?: return)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var out: Track? = null
            var n = 0L
            while (wanted()) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (size < 0) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                if (o < 0) continue
                val buf = c.getOutputBuffer(o)
                if (buf != null && info.size > 0) {
                    val t = out ?: (allocate(rate, durationUs) ?: return).also {
                        out = it
                        // Where the first sample belongs, so positions match the player's.
                        n = (info.presentationTimeUs * rate / 1_000_000).coerceIn(0L, it.capacity)
                    }
                    if (!wanted()) return
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    buf.order(ByteOrder.nativeOrder())
                    val second = if (channels > 1) 1 else 0
                    if (float) {
                        val b = buf.asFloatBuffer()
                        val count = minOf((b.remaining() / channels).toLong(), t.capacity - n).toInt()
                        fun s(v: Float) = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                        for (f in 0 until count) t.put(n + f, s(b.get(f * channels)), s(b.get(f * channels + second)))
                        n += count
                    } else {
                        val b = buf.asShortBuffer()
                        val count = minOf((b.remaining() / channels).toLong(), t.capacity - n).toInt()
                        for (f in 0 until count) t.put(n + f, b.get(f * channels), b.get(f * channels + second))
                        n += count
                    }
                    t.frames = n
                    if (track !== t && wanted()) track = t
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private companion object {
        /** Longer recordings (whole mixes) are played as usual but can't be scratched. */
        const val MAX_SECONDS = 20 * 60L
    }
}
