package com.cadence.player.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Records what comes out of the DJ decks: both songs with their effects, tempo and faders, and the
 * scratches. Not the microphone, and no other app. It writes a high-quality M4A file straight to
 * the phone's Music folder.
 */
class MixRecorder(private val context: Context, val name: String) {
    val laneA = MixLane()
    val laneB = MixLane()
    val scratch = MixLane()

    val startedNs = System.nanoTime()
    @Volatile private var stopNs = Long.MAX_VALUE
    /** Set when the recording had to end by itself, e.g. because the phone is full. */
    @Volatile var failed = false
        private set
    @Volatile var result: Uri? = null
        private set
    val lengthMs: Long get() = (minOf(System.nanoTime(), stopNs) - startedNs) / 1_000_000

    private val thread = Thread({ run() }, "mix-recorder").apply { start() }

    /** Ends the recording. The file is ready once [await] returns. */
    fun stop() {
        if (stopNs == Long.MAX_VALUE) stopNs = System.nanoTime()
    }

    /** Blocking; call away from the main thread. */
    fun await(): Uri? {
        thread.join(20_000)
        return result
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var target: Target? = null
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var frames = 0L
        try {
            target = open()
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, MIX_RATE, 2).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BLOCK * 4)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            val m = MediaMuxer(target.file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val info = MediaCodec.BufferInfo()
            var trackIndex = -1
            fun drain(end: Boolean) {
                while (true) {
                    val o = c.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (end) continue else return }
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        trackIndex = m.addTrack(c.outputFormat)
                        m.start()
                    } else if (o >= 0) {
                        val b = c.getOutputBuffer(o)
                        if (b != null && info.size > 0 && trackIndex >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) m.writeSampleData(trackIndex, b, info)
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }

            val mix = FloatArray(BLOCK * 2)
            while (true) {
                val at = startedNs + frames * 1_000_000_000L / MIX_RATE
                val finished = at >= stopNs
                // Stay a second behind, so everything about this moment is known.
                if (!finished && System.nanoTime() - at < BEHIND_NS) {
                    Thread.sleep(15)
                    continue
                }
                val i = c.dequeueInputBuffer(20_000)
                if (i < 0) { drain(false); continue }
                val pts = frames * 1_000_000L / MIX_RATE
                if (finished) {
                    c.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    drain(true)
                    break
                }
                mix.fill(0f)
                laneA.render(mix, BLOCK, at)
                laneB.render(mix, BLOCK, at)
                scratch.render(mix, BLOCK, at)
                val buf: ByteBuffer = c.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                buf.clear()
                for (s in mix) buf.putShort((softLimit(s) * 32767f).toInt().toShort())
                c.queueInputBuffer(i, 0, BLOCK * 4, pts, 0)
                frames += BLOCK
                drain(false)
            }
            m.stop()
            target.finish(frames * 1000 / MIX_RATE)
            result = target.uri
        } catch (e: Exception) {
            failed = true
            runCatching { target?.discard() }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.release() }
            runCatching { target?.file?.close() }
        }
    }

    private inner class Target(val uri: Uri, val file: ParcelFileDescriptor, val path: File?) {
        fun finish(durationMs: Long) {
            if (path == null) {
                context.contentResolver.update(
                    uri,
                    ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                        put(MediaStore.Audio.Media.DURATION, durationMs)
                    },
                    null, null,
                )
            } else {
                android.media.MediaScannerConnection.scanFile(context, arrayOf(path.path), null, null)
            }
        }

        fun discard() {
            if (path == null) context.contentResolver.delete(uri, null, null) else path.delete()
        }
    }

    private fun open(): Target {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.m4a")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Cadence mixes")
                put(MediaStore.Audio.Media.TITLE, name)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: error("no room")
            return Target(uri, context.contentResolver.openFileDescriptor(uri, "rw") ?: error("not writable"), null)
        }
        // Android 8 and 9: the app's own folder needs no permission and can still be shared from.
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Cadence mixes").apply { mkdirs() }
        val f = File(dir, "$name.m4a")
        val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
        return Target(Uri.fromFile(f), fd, f)
    }

    private companion object {
        const val BLOCK = 1024
        const val BEHIND_NS = 1_000_000_000L
    }
}
