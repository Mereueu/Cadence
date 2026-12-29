package com.cadence.player.audio

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Detailed waveforms for the songs on the decks. They are made the first time a song is shown on a
 * deck (a second or two, with the coarse waveform on screen meanwhile) and then kept on disk. Only
 * the most recently used are kept, so a big library doesn't fill the phone.
 */
object WaveDetailStore {
    private const val ON_DISK = 200
    private const val IN_MEMORY = 6

    private lateinit var appContext: Context
    private lateinit var dir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val wanted = HashSet<Long>()

    private val _waves = MutableStateFlow<Map<Long, WaveData>>(emptyMap())
    val waves: StateFlow<Map<Long, WaveData>> = _waves.asStateFlow()

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        dir = File(appContext.filesDir, "waves")
    }

    /** Makes the detailed waveform of this song available in [waves] soon. */
    fun request(id: Long) {
        if (id <= 0 || !::appContext.isInitialized || id in _waves.value) return
        synchronized(lock) { if (!wanted.add(id)) return }
        scope.launch {
            try {
                load(id)
            } finally {
                synchronized(lock) { wanted -= id }
            }
        }
    }

    /** Called by the analyser with audio it has just decoded, so a new song isn't decoded twice. */
    internal fun offer(id: Long, decoded: TrackAnalyzer.Decoded) {
        val isWanted = synchronized(lock) { id in wanted }
        if (isWanted && id !in _waves.value) build(id, decoded)
    }

    private suspend fun load(id: Long) {
        val file = File(dir, "$id.wave")
        if (file.exists()) {
            val saved = runCatching { WaveData.fromBytes(file.readBytes()) }.getOrNull()
            if (saved != null) {
                file.setLastModified(System.currentTimeMillis())
                publish(id, saved)
                return
            }
        }
        // If the song still has to be analysed, that pass delivers the waveform as well.
        var waited = 0
        while (AnalysisManager.get(id) == null && !AnalysisManager.hasFailed(id) && waited < 60_000) {
            delay(200)
            waited += 200
        }
        if (id in _waves.value) return
        AnalysisManager.decodeLock.withLock {
            if (id in _waves.value) return
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            TrackAnalyzer.decode(appContext, uri) {}?.let { build(id, it) }
        }
    }

    private fun build(id: Long, decoded: TrackAnalyzer.Decoded) {
        val wave = WaveData.detailed(decoded.samples, decoded.sampleRate) ?: return
        publish(id, wave)
        runCatching {
            dir.mkdirs()
            File(dir, "$id.wave").writeBytes(wave.toBytes())
            val files = dir.listFiles() ?: return
            if (files.size > ON_DISK) files.sortedBy { it.lastModified() }.take(files.size - ON_DISK).forEach { it.delete() }
        }
    }

    private fun publish(id: Long, wave: WaveData) = _waves.update { old ->
        val kept = (old - id).entries.toList().takeLast(IN_MEMORY - 1)
        LinkedHashMap<Long, WaveData>().apply {
            kept.forEach { put(it.key, it.value) }
            put(id, wave)
        }
    }

    fun clear() {
        runCatching { dir.listFiles()?.forEach { it.delete() } }
        _waves.value = emptyMap()
    }
}
