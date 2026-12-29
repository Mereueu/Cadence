package com.cadence.player.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** One song in a recorded mix and when it came in. */
data class MixTrack(val atMs: Long, val title: String, val artist: String)

data class Mix(val uri: Uri, val name: String, val createdAt: Long, val durationMs: Long, val tracks: List<MixTrack>) {
    /** The MediaStore id, or null for mixes kept in the app's own folder (Android 8 and 9). */
    val songId: Long? get() = if (uri.scheme == "content") uri.lastPathSegment?.toLongOrNull() else null

    /** The track list as text, ready to post with the mix. */
    fun trackList(): String = tracks.joinToString("\n") { "${clock(it.atMs)}  ${it.artist} - ${it.title}" }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}

/** The mixes recorded on the DJ decks. The sound is in the Music folder; the track lists are here. */
object MixStore {
    private var prefs: SharedPreferences? = null
    private val _mixes = MutableStateFlow<List<Mix>>(emptyList())
    val mixes: StateFlow<List<Mix>> = _mixes.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences("mixes", Context.MODE_PRIVATE)
        prefs = p
        _mixes.value = runCatching {
            val a = JSONArray(p.getString("mixes", "[]"))
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                val t = o.getJSONArray("tracks")
                Mix(
                    Uri.parse(o.getString("uri")), o.getString("name"), o.getLong("at"), o.getLong("ms"),
                    List(t.length()) { k -> t.getJSONObject(k).let { MixTrack(it.getLong("at"), it.getString("title"), it.getString("artist")) } },
                )
            }
        }.getOrDefault(emptyList())
    }

    fun add(mix: Mix) {
        _mixes.update { listOf(mix) + it }
        save()
    }

    /** Takes the mix off the list. Returns false when the file itself could not be deleted. */
    fun delete(context: Context, mix: Mix): Boolean {
        val gone = runCatching {
            if (mix.uri.scheme == "file") File(mix.uri.path!!).let { !it.exists() || it.delete() } else context.contentResolver.delete(mix.uri, null, null) >= 0
        }.getOrDefault(false)
        if (gone) {
            _mixes.update { it - mix }
            save()
        }
        return gone
    }

    private fun save() {
        val a = JSONArray(_mixes.value.map { m ->
            JSONObject().put("uri", m.uri.toString()).put("name", m.name).put("at", m.createdAt).put("ms", m.durationMs)
                .put("tracks", JSONArray(m.tracks.map { JSONObject().put("at", it.atMs).put("title", it.title).put("artist", it.artist) }))
        })
        prefs?.edit()?.putString("mixes", a.toString())?.apply()
    }
}
