package com.cadence.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Things the playback service wants to tell the person, shown by whichever screen is open. */
@OptIn(UnstableApi::class)
object PlaybackNotices {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun post(message: String) {
        _messages.tryEmit(message)
    }

    /** Why a song on the phone can't be played, in plain words. */
    fun reason(errorCode: Int): String = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "the file is missing"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Cadence isn't allowed to open it"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "the file is damaged"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "this phone doesn't support its format"
        else -> "the file couldn't be opened"
    }
}
