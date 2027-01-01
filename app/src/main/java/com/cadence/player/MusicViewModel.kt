package com.cadence.player

import com.cadence.player.playback.RadioBridge
import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cadence.player.data.AppStore
import com.cadence.player.data.Library
import com.cadence.player.data.MediaRepository
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.cadence.player.data.PlayerConnection
import com.cadence.player.data.RadioRepository
import com.cadence.player.data.RadioSource
import com.cadence.player.data.RadioStation
import com.cadence.player.data.Playlist
import com.cadence.player.data.Settings
import com.cadence.player.data.Song
import com.cadence.player.data.SongSort
import com.cadence.player.audio.AnalysisManager
import com.cadence.player.modes.ListeningMode
import com.cadence.player.modes.ModeEngine
import com.cadence.player.audio.Camelot
import com.cadence.player.audio.TrackAnalysis
import com.cadence.player.playback.ArtworkLoader
import com.cadence.player.playback.AutoDj
import com.cadence.player.playback.MixOrder
import com.cadence.player.playback.MixPlanner
import com.cadence.player.playback.MixShape
import com.cadence.player.playback.AudioEffects
import com.cadence.player.playback.PlaybackNotices
import com.cadence.player.playback.SleepTimer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** Songs in the order found for them, with what happens between each two. */
data class AutoMix(
    val songs: List<Song>,
    val steps: List<AutoDj.Plan>,
    val keys: List<String>,
    val tempos: List<Float>,
    val shape: MixShape,
    /** The opening song the person asked for. */
    val first: Long?,
    val lengthMs: Long,
    val leftOut: List<Song>,
)

enum class QueueOrder(val label: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
    DURATION("Duration"),
    REVERSE("Reverse order"),
    RANDOM("Shuffle once"),
    HARMONIC("Harmonic (DJ)"),
}

class MusicViewModel(app: Application) : AndroidViewModel(app) {

    val player = PlayerConnection(app, viewModelScope)

    private val _library = MutableStateFlow(Library())
    val library: StateFlow<Library> = _library.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _hasLoadedOnce = MutableStateFlow(false)
    val hasLoadedOnce: StateFlow<Boolean> = _hasLoadedOnce.asStateFlow()

    val settings: StateFlow<Settings> = AppStore.settings
    val playlists: StateFlow<List<Playlist>> = AppStore.playlists
    val favorites: StateFlow<List<Long>> = AppStore.favorites
    val recent: StateFlow<List<Long>> = AppStore.recent
    val playCounts: StateFlow<Map<Long, Int>> = AppStore.playCounts
    val eq = AudioEffects.state
    val sleepTimerEndsAt = SleepTimer.endsAt

    /** All songs in the user's chosen sort order. */
    val sortedSongs: StateFlow<List<Song>> = combine(library, settings) { lib, s -> sort(lib.songs, s.songSort) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Songs opened from other apps ("Open with Cadence") that are not part of the library. */
    private val externalSongs = MutableStateFlow<Map<Long, Song>>(emptyMap())

    val currentSong: StateFlow<Song?> = combine(library, player.state, externalSongs) { lib, st, ext ->
        st.currentId?.let { lib.byId[it] ?: ext[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Plays an audio file handed to us by a file manager or another app. */
    fun playExternal(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            // A MediaStore link to a song we already know: play it from the library.
            val known = if (uri.authority == MediaStore.AUTHORITY) {
                uri.lastPathSegment?.toLongOrNull()?.let { library.value.byId[it] }
            } else {
                null
            }
            val song = known ?: MediaRepository.songFromUri(app, uri) ?: return@launch
            if (known == null) externalSongs.value = externalSongs.value + (song.id to song)
            play(listOf(song), 0, "Opened file")
        }
    }

    private var observer: ContentObserver? = null
    private var reloadJob: Job? = null
    private var restored = false

    init {
        player.connect()
        viewModelScope.launch { player.state.collect { keepQueueFull(it) } }
        // Re-scan when the minimum track length setting changes.
        viewModelScope.launch {
            settings.map { it.minDurationSec }.distinctUntilChanged().drop(1).collect {
                if (_hasLoadedOnce.value) refreshLibrary()
            }
        }
    }

    /** Called once storage permission is granted. */
    fun onPermissionGranted() {
        if (observer == null) {
            observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) = scheduleReload()
            }.also {
                getApplication<Application>().contentResolver.registerContentObserver(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, it
                )
            }
        }
        if (!_hasLoadedOnce.value) refreshLibrary()
    }

    private fun scheduleReload() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            delay(1500)
            refreshLibrary(clearArtCache = false)
        }
    }

    fun refreshLibrary(clearArtCache: Boolean = true) {
        viewModelScope.launch {
            _loading.value = true
            if (clearArtCache) ArtworkLoader.clearMissingCache()
            val lib = runCatching {
                MediaRepository.load(getApplication<Application>(), settings.value.minDurationSec)
            }.getOrDefault(_library.value)
            _library.value = lib
            _loading.value = false
            _hasLoadedOnce.value = true
            restoreQueueOnce(lib)
        }
    }

    /**
     * Writes new song info into the file and brings the library up to date. Returns null when it
     * worked, otherwise what went wrong, in plain words.
     */
    suspend fun saveTags(song: Song, tags: com.cadence.player.tags.SongTags, cover: ByteArray?): String? {
        val app = getApplication<Application>()
        // A file can't be replaced safely while it is being played: stop, and carry on afterwards.
        val resume = if (player.state.value.currentId == song.id) player.pauseForEdit() else null
        val problem = withContext(Dispatchers.IO) {
            runCatching { com.cadence.player.tags.TagIo.write(app, song, tags, cover) }.exceptionOrNull()
        }
        if (problem == null) {
            if (cover != null) ArtworkLoader.coverChanged(app, song)
            withContext(Dispatchers.IO) {
                val path = com.cadence.player.tags.TagIo.pathOf(app, song.id)
                if (path != null) kotlinx.coroutines.withTimeoutOrNull(8000) {
                    kotlinx.coroutines.suspendCancellableCoroutine { done ->
                        android.media.MediaScannerConnection.scanFile(app, arrayOf(path), null) { _, _ -> if (done.isActive) done.resumeWith(Result.success(Unit)) }
                    }
                }
            }
            val lib = runCatching { MediaRepository.load(app, settings.value.minDurationSec) }.getOrNull()
            if (lib != null) {
                _library.value = lib
                lib.byId[song.id]?.let { player.replaceEverywhere(it.toMediaItem()) }
            }
        }
        resume?.invoke()
        return when (problem) {
            null -> null
            is SecurityException -> "Android didn't allow changing this file"
            is org.jaudiotagger.audio.exceptions.CannotReadException, is org.jaudiotagger.audio.exceptions.InvalidAudioFrameException -> "this file has an unusual format"
            else -> problem.message?.replaceFirstChar { it.lowercase() } ?: "something went wrong"
        }
    }

    /** Plays a mix recorded on the decks. */
    fun playMix(mix: com.cadence.player.data.Mix) {
        val known = mix.songId?.let { library.value.byId[it] }
        if (known != null) play(listOf(known), 0, "My mixes") else playExternal(mix.uri)
    }

    private fun restoreQueueOnce(lib: Library) {
        if (restored) return
        restored = true
        val saved = AppStore.savedQueue() ?: return
        if (!player.isEmpty) return
        val items = saved.ids.mapNotNull { lib.byId[it]?.toMediaItem() }
        if (items.isEmpty()) return
        // Keep the saved index pointing at the same song even if some files were removed.
        val savedSongId = saved.ids.getOrNull(saved.index)
        val index = items.indexOfFirst { it.mediaId == savedSongId?.toString() }
        player.restore(items, if (index >= 0) index else 0, if (index >= 0) saved.positionMs else 0L)
    }

    fun songsFor(ids: List<Long>): List<Song> {
        val map = library.value.byId
        return ids.mapNotNull { map[it] }
    }

    fun mostPlayed(limit: Int = 50): List<Song> {
        val map = library.value.byId
        return playCounts.value.entries
            .sortedByDescending { it.value }
            .mapNotNull { map[it.key] }
            .take(limit)
    }

    fun recentlyAdded(limit: Int = 50): List<Song> =
        library.value.songs.sortedByDescending { it.dateAdded }.take(limit)

    // ---- Playback ----

    private val _queueSource = MutableStateFlow("")
    /** Label for where the current queue came from, shown on the Now Playing screen. */
    val queueSource: StateFlow<String> = _queueSource.asStateFlow()

    fun play(songs: List<Song>, index: Int = 0, source: String) {
        _queueSource.value = source
        player.play(songs, index)
    }

    /** Any song we can show, including files opened from other apps. */
    fun songById(id: Long): Song? = library.value.byId[id] ?: externalSongs.value[id]

    /** Songs of the current queue in their stored order. */
    fun queueSongs(): List<Song> =
        player.state.value.queue.sortedBy { it.index }.mapNotNull { songById(it.songId) }

    /** Re-orders the whole queue without interrupting the song that is playing. */
    fun sortQueue(order: QueueOrder) {
        val st = player.state.value
        val songs = queueSongs()
        if (songs.size < 2) return
        val currentId = st.currentId
        val sorted = when (order) {
            QueueOrder.TITLE -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            QueueOrder.ARTIST -> songs.sortedWith(compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.artist }.thenBy { it.album }.thenBy { it.track })
            QueueOrder.ALBUM -> songs.sortedWith(compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.album }.thenBy { it.track })
            QueueOrder.DURATION -> songs.sortedBy { it.duration }
            QueueOrder.REVERSE -> songs.reversed()
            QueueOrder.RANDOM -> songs.shuffled()
            QueueOrder.HARMONIC -> harmonicOrder(songs, currentId)
        }
        val index = sorted.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        player.play(
            sorted,
            index,
            shuffle = false,
            startPositionMs = player.currentPositionMs,
            playWhenReady = st.isPlaying,
        )
    }

    // ---- Listening modes ----

    val mode: StateFlow<ListeningMode?> = ModeEngine.mode
    private var lastExtend = 0L

    /** One tap: changes queue, interface and playback behaviour together. Tapping the active mode leaves it. */
    fun toggleMode(m: ListeningMode) {
        if (ModeEngine.mode.value == m) {
            exitMode()
            return
        }
        val queue = ModeEngine.activate(m, library.value.songs, playCounts.value, favorites.value)
        if (queue.isNotEmpty()) play(queue, 0, "${m.label} mode")
    }

    fun exitMode() = ModeEngine.deactivate()

    /** Party, Walk, Gym and Drive never run dry: more fitting songs are appended near the end. */
    private fun keepQueueFull(st: com.cadence.player.data.PlayerState) {
        val m = ModeEngine.mode.value ?: return
        if (!ModeEngine.keepsQueueFull(m) || st.isRadio || !st.hasMedia) return
        val pos = st.queue.indexOfFirst { it.index == st.currentIndex }
        if (pos < 0 || st.queue.size - pos - 1 >= 4) return
        val now = System.currentTimeMillis()
        if (now - lastExtend < 15_000) return
        lastExtend = now
        val exclude = st.queue.map { it.songId }.toSet()
        val more = ModeEngine.buildQueue(m, library.value.songs, playCounts.value, favorites.value, exclude, 20)
        if (more.isNotEmpty()) player.addToQueue(more)
    }

    // ---- DJ & analysis ----

    val dj: StateFlow<AutoDj.State> = AutoDj.state

    /** Auto DJ for screens: without the running position, and with progress in steps the eye can see. */
    val djForScreens: StateFlow<AutoDj.State> = AutoDj.state
        .map { it.copy(deckBPositionMs = 0L, progress = Math.round(it.progress * 200) / 200f) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AutoDj.state.value)
    val analyses: StateFlow<Map<Long, TrackAnalysis>> = AnalysisManager.results
    val analysisWorking: StateFlow<Pair<Long, Float>?> = AnalysisManager.working
    val analysisPending: StateFlow<Int> = AnalysisManager.pending

    fun requestAnalysis(vararg ids: Long) = AnalysisManager.requestUrgent(*ids)
    fun analyseLibrary() = AnalysisManager.requestBackground(library.value.songs.map { it.id })

    /**
     * Greedy harmonic ordering: starting from the current song, always pick the remaining song
     * with the best key compatibility and closest tempo. Unanalysed songs keep their order at the end.
     */
    private fun harmonicOrder(songs: List<Song>, currentId: Long?): List<Song> {
        AnalysisManager.requestBackground(songs.map { it.id })
        val analysed = songs.filter { AnalysisManager.get(it.id) != null }.toMutableList()
        val rest = songs.filter { AnalysisManager.get(it.id) == null }
        val start = songs.firstOrNull { it.id == currentId } ?: analysed.firstOrNull() ?: return songs
        val result = mutableListOf(start)
        analysed.remove(start)
        var last = AnalysisManager.get(start.id)
        while (analysed.isNotEmpty()) {
            val from = last
            val nextSong = if (from == null) {
                analysed.first()
            } else {
                analysed.maxByOrNull { s ->
                    val a = AnalysisManager.get(s.id)!!
                    val key = Camelot.compatibility(from.keyIndex, a.keyIndex)
                    val tempo = 1f - (kotlin.math.abs(Camelot.tempoRatio(a.bpm, from.bpm) - 1f) / 0.08f).coerceIn(0f, 1f)
                    val energy = 1f - kotlin.math.abs(a.energy - from.energy)
                    key * 0.55f + tempo * 0.35f + energy * 0.1f
                }!!
            }
            result += nextSong
            analysed.remove(nextSong)
            last = AnalysisManager.get(nextSong.id)
        }
        return result + rest.filter { it.id != start.id }
    }

    // ---- Auto mix: a set of chosen songs in the best order ----

    private val _autoMixPicks = MutableStateFlow<List<Long>>(emptyList())
    val autoMixPicks: StateFlow<List<Long>> = _autoMixPicks.asStateFlow()
    private val _autoMix = MutableStateFlow<AutoMix?>(null)
    val autoMix: StateFlow<AutoMix?> = _autoMix.asStateFlow()
    /** Songs listened to, of how many; null when nothing is being made. */
    private val _autoMixProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val autoMixProgress: StateFlow<Pair<Int, Int>?> = _autoMixProgress.asStateFlow()
    private var autoMixJob: Job? = null

    /** False when not all of them fit. */
    fun pickForMix(ids: List<Long>, on: Boolean): Boolean {
        val now = _autoMixPicks.value
        if (!on) {
            val gone = ids.toHashSet()
            _autoMixPicks.value = now.filter { it !in gone }
            return true
        }
        val all = (now + ids).distinct()
        _autoMixPicks.value = all.take(MAX_MIX)
        return all.size <= MAX_MIX
    }

    fun makeAutoMix() {
        val songs = _autoMixPicks.value.mapNotNull { library.value.byId[it] }
        if (songs.size < 2) return
        autoMixJob?.cancel()
        autoMixJob = viewModelScope.launch {
            _autoMixProgress.value = 0 to songs.size
            try {
                val ids = songs.map { it.id }
                AnalysisManager.requestUrgent(*ids.toLongArray())
                while (true) {
                    val ready = ids.count { AnalysisManager.get(it) != null || AnalysisManager.hasFailed(it) }
                    _autoMixProgress.value = ready to songs.size
                    if (ready == songs.size) break
                    delay(200)
                }
                arrangeAutoMix(songs, MixShape.BUILD, null)
            } finally {
                _autoMixProgress.value = null
            }
        }
    }

    private suspend fun arrangeAutoMix(songs: List<Song>, shape: MixShape, first: Long?) {
        val config = AutoDj.state.value.config.copy(enabled = true, beatMatch = true)
        val made = withContext(Dispatchers.Default) {
            val (usable, failed) = songs.partition { AnalysisManager.get(it.id) != null }
            if (usable.size < 2) return@withContext null
            val heard = usable.map { AnalysisManager.get(it.id)!! }
            val order = MixOrder.order(heard, shape, usable.indexOfFirst { it.id == first }.takeIf { it >= 0 }, config.maxTempoPct / 100f)
            val set = order.map { heard[it] }
            val steps = set.zipWithNext().mapIndexed { i, (a, b) -> MixPlanner.plan(a, b, a.songId, b.songId, i, i + 1, a.durationMs, config) }
            val length = set.indices.sumOf { i ->
                val enters = steps.getOrNull(i - 1)?.inStartMs ?: 0L
                (steps.getOrNull(i)?.outStartMs ?: set[i].durationMs) - enters
            }
            AutoMix(order.map { usable[it] }, steps, set.map { it.camelot }, set.map { it.bpm }, shape, first, length, failed + _autoMix.value?.leftOut.orEmpty())
        }
        if (made == null) PlaybackNotices.post("These songs can't be read, so there is nothing to mix") else _autoMix.value = made
    }

    fun reshapeAutoMix(shape: MixShape, first: Long?) = rearrange { it.songs to (shape to first) }

    fun dropFromAutoMix(id: Long) {
        _autoMixPicks.value = _autoMixPicks.value - id
        rearrange { m -> m.songs.filter { it.id != id } to (m.shape to m.first.takeIf { it != id }) }
    }

    private fun rearrange(change: (AutoMix) -> Pair<List<Song>, Pair<MixShape, Long?>>) {
        val (songs, how) = change(_autoMix.value ?: return)
        autoMixJob?.cancel()
        autoMixJob = viewModelScope.launch { arrangeAutoMix(songs, how.first, how.second) }
    }

    fun cancelAutoMix() {
        autoMixJob?.cancel()
        _autoMixProgress.value = null
    }

    fun closeAutoMix() {
        autoMixJob?.cancel()
        _autoMix.value = null
    }

    /** Plays the songs in this order, mixed by Auto DJ. */
    fun playAutoMix() {
        val m = _autoMix.value ?: return
        exitMode()
        AutoDj.updateConfig { it.copy(enabled = true, beatMatch = true) }
        player.repeatOff()
        play(m.songs, 0, "Auto mix")
    }

    fun saveQueueAsPlaylist(name: String): Playlist = AppStore.createPlaylist(name, queueSongs().map { it.id })

    // ---- Radio ----

    private val knownStations = MutableStateFlow<Map<String, RadioStation>>(emptyMap())
    private var radioList: List<RadioStation> = emptyList()

    private val _radioMessages = MutableStateFlow<String?>(null)
    /** One-off messages about radio (errors, missing key). Consumed with [consumeRadioMessage]. */
    val radioMessages: StateFlow<String?> = _radioMessages.asStateFlow()
    fun consumeRadioMessage() { _radioMessages.value = null }

    private val _radioLoading = MutableStateFlow<String?>(null)
    /** Id of the station currently being tuned in, for a spinner. */
    val radioLoading: StateFlow<String?> = _radioLoading.asStateFlow()

    val currentRadio: StateFlow<RadioStation?> = combine(player.state, knownStations) { st, map ->
        st.mediaId?.let { map[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun playRadio(station: RadioStation, list: List<RadioStation> = listOf(station)) {
        radioList = list
        RadioBridge.stations = list // lets other apps change station through the media session
        knownStations.value = knownStations.value + list.associateBy { it.mediaId }
        viewModelScope.launch {
            _radioLoading.value = station.id
            try {
                val url = RadioRepository.resolveStream(station, settings.value.diListenKey)
                val item = RadioBridge.mediaItem(station, url)
                _queueSource.value = "${station.source.label} radio"
                player.playItems(listOf(item))
            } catch (e: Exception) {
                _radioMessages.value = if (station.source == RadioSource.DIFM && settings.value.diListenKey.isBlank()) {
                    "Add your DI.fm listen key to play DI.fm channels"
                } else {
                    "Couldn't tune in to ${station.name}: ${e.message ?: "network error"}"
                }
            } finally {
                _radioLoading.value = null
            }
        }
    }

    /** Moves to the previous/next station of the list the current one was started from. */
    fun stepRadio(delta: Int) {
        val current = currentRadio.value ?: return
        val list = radioList.ifEmpty { return }
        val i = list.indexOfFirst { it.id == current.id }
        if (i < 0) return
        playRadio(list[(i + delta).mod(list.size)], list)
    }

    fun shuffle(songs: List<Song>, source: String) {
        _queueSource.value = source
        player.shuffleAll(songs)
    }

    // ---- Favourites & playlists ----

    fun toggleFavorite(id: Long) = AppStore.toggleFavorite(id)
    fun createPlaylist(name: String, songs: List<Long> = emptyList()) = AppStore.createPlaylist(name, songs)
    fun renamePlaylist(id: String, name: String) = AppStore.renamePlaylist(id, name)
    fun deletePlaylist(id: String) = AppStore.deletePlaylist(id)
    fun addToPlaylist(id: String, songs: List<Long>) = AppStore.addToPlaylist(id, songs)
    fun removeFromPlaylist(id: String, index: Int) = AppStore.removeFromPlaylist(id, index)
    fun moveInPlaylist(id: String, from: Int, to: Int) = AppStore.moveInPlaylist(id, from, to)

    fun updateSettings(transform: (Settings) -> Settings) = AppStore.updateSettings(transform)
    fun clearHistory() = AppStore.clearHistory()

    fun startSleepTimer(minutes: Int) = SleepTimer.start(minutes)
    fun cancelSleepTimer() = SleepTimer.cancel()

    override fun onCleared() {
        observer?.let { getApplication<Application>().contentResolver.unregisterContentObserver(it) }
        player.release()
        super.onCleared()
    }

    companion object {
        /** Most songs in one auto mix. */
        const val MAX_MIX = 200

        fun sort(songs: List<Song>, sort: SongSort): List<Song> = when (sort) {
            SongSort.TITLE -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            SongSort.ARTIST -> songs.sortedWith(
                compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.artist }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.album }
                    .thenBy { it.track }
            )
            SongSort.ALBUM -> songs.sortedWith(
                compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.album }.thenBy { it.track }
            )
            SongSort.RECENT -> songs.sortedByDescending { it.dateAdded }
            SongSort.DURATION -> songs.sortedByDescending { it.duration }
        }
    }
}
