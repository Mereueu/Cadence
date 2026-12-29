package com.cadence.player.lyrics

import android.content.Context
import android.net.Uri
import com.cadence.player.data.Song
import com.cadence.player.tags.TagIo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class LyricsSource(val label: String) {
    OWN("Added by you"), FILE("From the song file"), ONLINE("From lrclib.net")
}

data class FoundLyrics(val lyrics: Lyrics, val source: LyricsSource)

sealed interface OnlineResult {
    data class Found(val lyrics: FoundLyrics) : OnlineResult
    data object Instrumental : OnlineResult
    data object None : OnlineResult
    data object NoConnection : OnlineResult
}

/**
 * Finds a song's words: first what the user added, then what is stored in the file or next to it,
 * then (only if the user allowed it) the free lyrics library lrclib.net.
 */
object LyricsStore {
    private const val PREFS = "lyrics"
    private val _online = MutableStateFlow(false)
    /** Whether Cadence may look words up online by itself. Off until the user turns it on. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    fun init(context: Context) {
        _online.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("online", false)
    }

    fun setOnline(context: Context, on: Boolean) {
        _online.value = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("online", on).apply()
    }

    private fun own(context: Context, id: Long) = File(File(context.filesDir, "lyrics").apply { mkdirs() }, "$id.lrc")
    private fun fetched(context: Context, id: Long) = File(File(context.filesDir, "lyrics").apply { mkdirs() }, "$id.online")

    suspend fun find(context: Context, song: Song): FoundLyrics? = withContext(Dispatchers.IO) {
        fun of(text: String?, source: LyricsSource) = text?.let { Lrc.parse(it) }?.let { FoundLyrics(it, source) }
        of(own(context, song.id).takeIf { it.exists() }?.readText(), LyricsSource.OWN)
            ?: of(beside(context, song), LyricsSource.FILE)
            ?: of(TagIo.lyrics(context, song), LyricsSource.FILE)
            ?: of(fetched(context, song.id).takeIf { it.exists() }?.readText(), LyricsSource.ONLINE)
    }

    /** "Song.lrc" in the same folder as "Song.mp3". Newer Android versions may not let us read it. */
    private fun beside(context: Context, song: Song): String? = runCatching {
        val path = TagIo.pathOf(context, song.id) ?: return null
        File(path.substringBeforeLast('.') + ".lrc").takeIf { it.canRead() && it.length() < 1_000_000 }?.readText()
    }.getOrNull()

    /** Asks lrclib.net. Only the title, artist, album and length of the song are sent. */
    suspend fun lookUp(context: Context, song: Song): OnlineResult = withContext(Dispatchers.IO) {
        fun q(s: String) = URLEncoder.encode(s, "UTF-8")
        val query = buildString {
            append("track_name=${q(song.title)}&artist_name=${q(song.artist)}")
            if (!song.album.startsWith("Unknown")) append("&album_name=${q(song.album)}")
            append("&duration=${(song.duration + 500) / 1000}")
        }
        try {
            val c = URL("https://lrclib.net/api/get?$query").openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "Cadence (https://github.com/Mereueu/Cadence)")
            try {
                when (c.responseCode) {
                    200 -> {
                        val o = JSONObject(c.inputStream.bufferedReader().readText())
                        if (o.optBoolean("instrumental")) return@withContext OnlineResult.Instrumental
                        val text = listOf("syncedLyrics", "plainLyrics").firstNotNullOfOrNull { k -> if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() } }
                        val parsed = text?.let { Lrc.parse(it) } ?: return@withContext OnlineResult.None
                        fetched(context, song.id).writeText(text)
                        OnlineResult.Found(FoundLyrics(parsed, LyricsSource.ONLINE))
                    }
                    404 -> OnlineResult.None
                    else -> OnlineResult.NoConnection
                }
            } finally {
                c.disconnect()
            }
        } catch (_: java.io.IOException) {
            OnlineResult.NoConnection
        } catch (_: org.json.JSONException) {
            OnlineResult.None
        }
    }

    /** Uses a lyrics file the user picked. Returns null when there are no words in it. */
    suspend fun import(context: Context, song: Song, uri: Uri): FoundLyrics? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { i -> i.readNBytesCompat(1_000_000) } ?: return@withContext null
            save(context, song, decode(bytes))
        }.getOrNull()
    }

    suspend fun save(context: Context, song: Song, text: String): FoundLyrics? = withContext(Dispatchers.IO) {
        val l = Lrc.parse(text) ?: return@withContext null
        own(context, song.id).writeText(text)
        FoundLyrics(l, LyricsSource.OWN)
    }

    suspend fun remove(context: Context, song: Song) = withContext(Dispatchers.IO) {
        own(context, song.id).delete()
        fetched(context, song.id).delete()
        Unit
    }

    /** Lyrics the user added, by song, for the backup. */
    fun allOwn(context: Context): Map<Long, String> =
        File(context.filesDir, "lyrics").listFiles { f -> f.name.endsWith(".lrc") }.orEmpty()
            .mapNotNull { f -> f.name.removeSuffix(".lrc").toLongOrNull()?.let { it to f.readText() } }.toMap()

    fun restoreOwn(context: Context, id: Long, text: String) = own(context, id).writeText(text)

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val b = ByteArray(16_384)
        while (out.size() < max) { val n = read(b); if (n < 0) break; out.write(b, 0, n) }
        return out.toByteArray()
    }

    /** Lyrics files are usually UTF-8; older ones often use the Windows alphabet. */
    private fun decode(b: ByteArray): String {
        if (b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, Charsets.UTF_16LE)
        if (b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, Charsets.UTF_16BE)
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        return runCatching { utf8.decode(java.nio.ByteBuffer.wrap(b)).toString() }.getOrElse { String(b, charset("windows-1252")) }
    }
}
