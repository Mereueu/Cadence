package com.cadence.player.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Sample-accurate DJ loops, done between the decoder and the audio output.
 *
 * Looping by seeking the player flushes the audio output, which leaves an audible gap on every
 * repeat and lets the deck drift behind a deck it is synced to. This sink instead keeps the last
 * few seconds of decoded audio and, when a loop is active, replays the loop region from that
 * history frame by frame. The audio output never stops, so a loop that is an exact number of beats
 * long stays locked to the other deck for as long as it runs.
 *
 * - Without slip, the decoder simply waits while the loop plays; leaving the loop continues
 *   seamlessly from the current point in the loop (exactly like a CDJ).
 * - With slip (and for loop rolls) the decoder keeps running underneath, and leaving the loop
 *   jumps to where the track would have been.
 *
 * The output gets its own continuous timeline, and the position reported to the player is mapped
 * back to the real place in the song, so the waveform, cues and lock screen all show where the
 * music really is, including inside a loop.
 *
 * When the DJ decks are closed and no loop is active the sink is a plain pass-through.
 */
@OptIn(UnstableApi::class)
class LoopingAudioSink(delegate: AudioSink) : ForwardingAudioSink(delegate) {

    // ------------------------------------------------------------------ commands (main thread)

    private sealed interface Cmd
    private class SetLoop(val startUs: Long, val lengthUs: Long, val slip: Boolean, val resize: Boolean) : Cmd
    private class Exit(val slip: Boolean) : Cmd
    private class Shift(val deltaUs: Long) : Cmd
    private class Record(val on: Boolean) : Cmd

    private val commands = ConcurrentLinkedQueue<Cmd>()

    /** Starts (or resizes) a loop at [startMs] in the song, [lengthMs] long. */
    fun setLoop(startMs: Long, lengthMs: Double, slip: Boolean, resize: Boolean) {
        commands.add(SetLoop(startMs * 1000, (lengthMs * 1000).roundToLong().coerceAtLeast(1), slip, resize))
    }

    /** Leaves the loop: with [slip] jump to where the track would be, otherwise play on from here. */
    fun exitLoop(slip: Boolean) {
        commands.add(Exit(slip))
    }

    /** Moves an active loop (and the playhead with it) by [deltaMs]; used to line up beats while looping. */
    fun shiftLoop(deltaMs: Double) {
        commands.add(Shift((deltaMs * 1000).roundToLong()))
    }

    /** Keeps recent audio so loops can start on a beat that has already played. On while the DJ decks are open. */
    fun setRecording(on: Boolean) {
        commands.add(Record(on))
    }

    // ------------------------------------------------------------------ published (read on main thread)

    @Volatile var loopActive = false
        private set
    @Volatile var loopStartMs = -1L
        private set
    @Volatile var loopEndMs = -1L
        private set
    /** Longest loop the history can hold, in ms (0 until audio has started). */
    @Volatile var capacityMs = 0L
        private set

    // ------------------------------------------------------------------ playback-thread state

    private var listener: AudioSink.Listener? = null
    private var streamOffsetUs = 0L

    private var pcm16 = false
    private var sampleRate = 44100
    private var channels = 2
    private var bytesPerFrame = 4

    private var recording = false
    private var ring = ShortArray(0)
    private var capFrames = 0L
    /** History holds frames [histStart, histEnd), indexed by renderer time. */
    private var histStart = 0L
    private var histEnd = 0L

    // The decoder buffer currently being handled.
    private var cur: ByteBuffer? = null
    private var curBase = 0
    private var bufStart = 0L
    private var bufEnd = 0L
    /** Frames of the current decoder buffer before this index have been used up. */
    private var consume = 0L
    private var newBuffer = true
    private var bufferPassThrough = false

    private var generic = false
    private var anchored = false
    /** Song frame that will be output next. */
    private var outFrame = 0L
    /** Continuous output timeline (what the real audio output is told), in frames. */
    private var vFrame = 0L

    private var loopStart = -1L
    private var loopEnd = -1L
    private var slip = false

    private var xfadeLeft = 0
    private var xfadeLen = 120
    private var xfadeOld = 0L
    private val lastOut = ShortArray(8)
    private val held = ShortArray(8)

    private var pending: ByteBuffer? = null
    private var pendingUs = 0L
    private var outBuf: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)

    // Output timeline → song position: piecewise segments (v, m), sorted by v.
    private val segV = LongArray(SEGMENTS)
    private val segM = LongArray(SEGMENTS)
    private var segHead = 0
    private var segCount = 0
    private var lastReportedUs = Long.MIN_VALUE

    // ------------------------------------------------------------------ sink overrides

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
        super.setListener(listener)
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val wasPcm16 = pcm16
        pcm16 = MimeTypes.AUDIO_RAW == inputFormat.sampleMimeType && inputFormat.pcmEncoding == C.ENCODING_PCM_16BIT &&
            inputFormat.channelCount in 1..8
        val formatChanged = inputFormat.sampleRate != sampleRate || inputFormat.channelCount != channels
        if (pcm16) {
            sampleRate = inputFormat.sampleRate
            channels = inputFormat.channelCount
            bytesPerFrame = 2 * channels
            xfadeLen = (sampleRate / 400).coerceAtLeast(16)
            if (outBuf.capacity() != CHUNK * bytesPerFrame) {
                outBuf = ByteBuffer.allocateDirect(CHUNK * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
            }
            if (formatChanged) {
                // History in the old layout is useless; reallocate for the new one if still needed.
                ring = ShortArray(0)
                capFrames = 0L
                capacityMs = 0L
            }
            if (ring.isEmpty()) allocateRing()
        }
        // A new song: its history and any loop no longer apply.
        histStart = 0L
        histEnd = 0L
        clearLoopState()
        if (!pcm16 && wasPcm16) {
            // Unusual format: fall back to plain pass-through.
            generic = false
        }
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        applyCommands()
        if (!pcm16) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)

        if (newBuffer) {
            if (!buffer.hasRemaining()) return true
            // Pass through untouched whenever nothing DJ-related is going on.
            val wantGeneric = recording || loopStart >= 0 || !isIdentity()
            if (!wantGeneric) {
                generic = false
                anchored = false
                clearSegments()
                bufferPassThrough = true
            } else {
                bufferPassThrough = false
                acceptDecoderBuffer(buffer, presentationTimeUs)
            }
            newBuffer = false
        }

        if (bufferPassThrough) {
            val done = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            if (done) newBuffer = true
            return done
        }

        while (true) {
            val p = pending
            if (p != null) {
                if (!super.handleBuffer(p, pendingUs, 1)) return false
                pending = null
            }
            if (consume >= bufEnd) {
                releaseDecoderBuffer()
                newBuffer = true
                return true
            }
            applyCommands()
            generateChunk()
            if (pending == null) return false
        }
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val v = super.getCurrentPositionUs(sourceEnded)
        if (v == AudioSink.CURRENT_POSITION_NOT_SET || !generic || segCount == 0) {
            if (v != AudioSink.CURRENT_POSITION_NOT_SET) lastReportedUs = v
            return v
        }
        val vf = usToFrame(v)
        // Find the last segment that starts at or before vf, dropping older ones.
        while (segCount > 1 && segV[(segHead + 1) % SEGMENTS] <= vf) {
            segHead = (segHead + 1) % SEGMENTS
            segCount--
        }
        val m = segM[segHead] + (vf - segV[segHead]).coerceAtLeast(0L)
        val mUs = frameToUs(m)
        if (lastReportedUs != Long.MIN_VALUE && mUs < lastReportedUs - 2_000) {
            // The playhead went back (a loop wrapped): let the player's clock follow it.
            listener?.onPositionDiscontinuity()
        }
        lastReportedUs = mUs
        return mUs
    }

    override fun flush() {
        super.flush()
        resetStream()
    }

    override fun reset() {
        super.reset()
        resetStream()
        clearLoopState()
    }

    // ------------------------------------------------------------------ core

    private fun resetStream() {
        pending = null
        cur = null
        newBuffer = true
        bufferPassThrough = false
        anchored = false
        xfadeLeft = 0
        histStart = 0L
        histEnd = 0L
        clearSegments()
        lastReportedUs = Long.MIN_VALUE
        maybeReleaseRing()
    }

    private fun clearLoopState() {
        loopStart = -1L
        loopEnd = -1L
        publish()
    }

    /** True when the output plays the song exactly in step with the decoder (no loop offset). */
    private fun isIdentity(): Boolean = !anchored || (vFrame == outFrame && outFrame == consume && loopStart < 0)

    private fun acceptDecoderBuffer(buffer: ByteBuffer, presentationTimeUs: Long) {
        val frames = buffer.remaining() / bytesPerFrame
        var start = usToFrame(presentationTimeUs)
        if (!anchored || !generic) {
            generic = true
            anchored = true
            outFrame = start
            consume = start
            vFrame = start
            histStart = start
            histEnd = start
            clearSegments()
            addSegment(vFrame, outFrame)
        } else {
            val expected = bufEnd
            if (abs(start - expected) <= 2) {
                start = expected
            } else {
                // The decoder jumped (new stream or a correction): restart history there.
                val live = outFrame == consume
                histStart = start
                histEnd = start
                if (live || loopStart < 0) {
                    if (!live) startCrossfade(outFrame)
                    outFrame = start
                    addSegment(vFrame, outFrame)
                } else {
                    clearLoopState()
                    startCrossfade(outFrame)
                    outFrame = start
                    addSegment(vFrame, outFrame)
                }
                consume = start
            }
        }
        cur = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        curBase = buffer.position()
        bufStart = start
        bufEnd = start + frames
        if (consume < bufStart) consume = bufStart
    }

    /** Moves the finished decoder buffer into history (only the part a slip loop may still need). */
    private fun releaseDecoderBuffer() {
        val b = cur ?: return
        if (recording && capFrames > 0) {
            val loopingWithSlip = loopStart >= 0 && slip && outFrame != consume
            val recordEnd = if (loopingWithSlip) minOf(bufEnd, maxOf(bufStart, loopEnd)) else bufEnd
            if (recordEnd > bufStart) {
                if (bufStart != histEnd) {
                    histStart = bufStart
                    histEnd = bufStart
                }
                var f = bufStart
                while (f < recordEnd) {
                    val src = curBase + ((f - bufStart) * bytesPerFrame).toInt()
                    val dst = ((f % capFrames) * channels).toInt()
                    for (c in 0 until channels) ring[dst + c] = b.getShort(src + c * 2)
                    f++
                }
                histEnd = recordEnd
                if (histEnd - histStart > capFrames) histStart = histEnd - capFrames
            }
        }
        cur = null
    }

    private fun available(f: Long): Boolean {
        if (cur != null && f >= bufStart && f < bufEnd) return true
        return capFrames > 0 && f >= histStart && f < histEnd && f >= histEnd - capFrames
    }

    private fun sample(f: Long, c: Int): Short {
        val b = cur
        if (b != null && f >= bufStart && f < bufEnd) {
            return b.getShort(curBase + ((f - bufStart) * bytesPerFrame).toInt() + c * 2)
        }
        return ring[((f % capFrames) * channels).toInt() + c]
    }

    private fun startCrossfade(oldFrame: Long) {
        xfadeOld = oldFrame
        xfadeLeft = xfadeLen
        for (c in 0 until channels) held[c] = lastOut[c]
    }

    private fun jump(target: Long) {
        if (target == outFrame) return
        startCrossfade(outFrame)
        outFrame = target
        addSegment(vFrame, outFrame)
    }

    /** Produces up to [CHUNK] output frames into [pending]. */
    private fun generateChunk() {
        val buf = outBuf
        buf.clear()
        val chunkStartV = vFrame
        var n = 0
        while (n < CHUNK) {
            // Loop end reached: go back to the start (sample-accurate).
            if (loopStart >= 0 && outFrame == loopEnd) {
                if (available(loopStart)) {
                    jump(loopStart)
                } else {
                    // The start is no longer in history (e.g. right after a seek): move the loop on by
                    // one length so it stays the same number of beats, and loop from here instead.
                    val len = loopEnd - loopStart
                    loopStart += len
                    loopEnd += len
                    publish()
                }
            }
            val live = outFrame == consume
            if (live) {
                if (consume >= bufEnd) break
                consume++
            } else {
                if (!available(outFrame)) {
                    // History ran out: rejoin the live track.
                    jump(consume)
                    continue
                }
                if (loopStart >= 0 && slip) {
                    // Slip: the track keeps running underneath at the same rate.
                    if (consume >= bufEnd) break
                    consume++
                }
            }
            if (xfadeLeft > 0) {
                val w = xfadeLeft.toFloat() / xfadeLen
                val oldOk = available(xfadeOld)
                for (c in 0 until channels) {
                    val newS = sample(outFrame, c).toFloat()
                    val oldS = if (oldOk) sample(xfadeOld, c).toFloat() else held[c].toFloat()
                    val s = (newS * (1f - w) + oldS * w).toInt().coerceIn(-32768, 32767).toShort()
                    buf.putShort(s)
                    lastOut[c] = s
                }
                xfadeLeft--
                xfadeOld++
            } else {
                for (c in 0 until channels) {
                    val s = sample(outFrame, c)
                    buf.putShort(s)
                    lastOut[c] = s
                }
            }
            outFrame++
            vFrame++
            n++
        }
        if (n == 0) {
            pending = null
            return
        }
        buf.flip()
        pending = buf
        pendingUs = frameToUs(chunkStartV)
    }

    private fun applyCommands() {
        while (true) {
            val cmd = commands.poll() ?: break
            when (cmd) {
                is Record -> {
                    recording = cmd.on
                    if (cmd.on) {
                        if (pcm16 && ring.isEmpty()) allocateRing()
                    } else {
                        maybeReleaseRing()
                    }
                }
                is SetLoop -> if (pcm16) {
                    val maxLen = if (capFrames > 0) (capFrames - sampleRate / 2).coerceAtLeast(16L) else Long.MAX_VALUE
                    val len = (cmd.lengthUs * sampleRate / 1_000_000L).coerceIn(16L, maxLen)
                    val start = if (cmd.resize && loopStart >= 0) loopStart else usToFrame(cmd.startUs + streamOffsetUs)
                    loopStart = start
                    loopEnd = start + len
                    slip = cmd.slip
                    // Already past the new end (a shorter loop, or a very short roll): wrap now, in phase.
                    if (anchored && outFrame >= loopEnd && outFrame - loopEnd < len + sampleRate / 2) {
                        val target = loopStart + (outFrame - loopStart) % len
                        if (available(target)) jump(target)
                    }
                    publish()
                }
                is Exit -> {
                    if (loopStart >= 0) {
                        loopStart = -1L
                        loopEnd = -1L
                        // With slip, jump to where the track would be; without, play on from the history.
                        if (cmd.slip && anchored && outFrame != consume) jump(consume)
                        publish()
                    }
                }
                is Shift -> if (loopStart >= 0 && anchored) {
                    val d = cmd.deltaUs * sampleRate / 1_000_000L
                    val target = outFrame + d
                    if (d != 0L && available(target) && target <= consume) {
                        loopStart += d
                        loopEnd += d
                        jump(target)
                        publish()
                    }
                }
            }
        }
    }

    private fun publish() {
        loopActive = loopStart >= 0
        loopStartMs = if (loopStart >= 0) (frameToUs(loopStart) - streamOffsetUs) / 1000 else -1L
        loopEndMs = if (loopEnd >= 0) (frameToUs(loopEnd) - streamOffsetUs) / 1000 else -1L
    }

    private fun allocateRing() {
        if (!recording && loopStart < 0) return
        val maxFrames = (MAX_HISTORY_SAMPLES / channels).toLong()
        capFrames = minOf(sampleRate.toLong() * HISTORY_SECONDS, maxFrames)
        ring = ShortArray((capFrames * channels).toInt())
        capacityMs = capFrames * 1000 / sampleRate
        histStart = 0L
        histEnd = 0L
    }

    private fun maybeReleaseRing() {
        // Free the memory once the decks are closed and nothing still plays from history.
        if (!recording && loopStart < 0 && (!anchored || outFrame == consume)) {
            ring = ShortArray(0)
            capFrames = 0L
            capacityMs = 0L
            histStart = 0L
            histEnd = 0L
        }
    }

    private fun addSegment(v: Long, m: Long) {
        if (segCount > 0) {
            val last = (segHead + segCount - 1) % SEGMENTS
            if (segM[last] + (v - segV[last]) == m) return
            if (segV[last] == v) {
                segM[last] = m
                return
            }
        }
        if (segCount == SEGMENTS) {
            segHead = (segHead + 1) % SEGMENTS
            segCount--
        }
        val i = (segHead + segCount) % SEGMENTS
        segV[i] = v
        segM[i] = m
        segCount++
    }

    private fun clearSegments() {
        segHead = 0
        segCount = 0
    }

    private fun usToFrame(us: Long): Long = Math.floorDiv(us * sampleRate, 1_000_000L)
    private fun frameToUs(frame: Long): Long = Math.floorDiv(frame * 1_000_000L, sampleRate.toLong())

    private companion object {
        const val CHUNK = 1024
        const val SEGMENTS = 256
        const val HISTORY_SECONDS = 30L
        /** About 5.8 MB of 16-bit samples per deck. */
        const val MAX_HISTORY_SAMPLES = 2_880_000
    }
}
