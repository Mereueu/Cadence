package com.cadence.player.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import com.cadence.player.lyrics.LyricsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything the user has made in Cadence, in one file: playlists, favorites, history, hot cues,
 * own lyrics, the look, the equalizer and settings. Songs themselves are not in it, and neither is
 * the DI.fm listen key, because it works like a password.
 */
object Backup {
    data class Summary(val playlists: Int, val songsFound: Int, val songsMissing: Int)

    /** Settings that go along, by file. An empty list means every entry of that file. */
    private val prefFiles = mapOf(
        "cadence_store" to listOf("accent", "min_duration", "song_sort", "tint_now_playing"),
        "ui_config" to listOf("config"),
        "audio_effects" to emptyList(),
        "auto_dj" to emptyList(),
        "milkdrop" to emptyList(),
        "lyrics" to listOf("online"),
    )

    private fun Context.prefs(name: String): SharedPreferences = getSharedPreferences(name, Context.MODE_PRIVATE)

    fun suggestedName(): String = "Cadence backup ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.json"

    suspend fun save(context: Context, library: Library, to: Uri) = withContext(Dispatchers.IO) {
        val playlists = AppStore.playlists.value
        val favorites = AppStore.favorites.value
        val recent = AppStore.recent.value
        val counts = AppStore.playCounts.value
        val cues = context.prefs("manual_dj").all.filterKeys { it.startsWith("cues_") }
            .mapNotNull { (k, v) -> k.removePrefix("cues_").toLongOrNull()?.let { id -> (v as? String)?.let { id to it } } }.toMap()
        val lyrics = LyricsStore.allOwn(context)

        val used = playlists.flatMap { it.songIds } + favorites + recent + counts.keys + cues.keys + lyrics.keys
        val songs = JSONObject()
        used.distinct().mapNotNull { library.byId[it] }.forEach { s ->
            songs.put(s.id.toString(), JSONObject().put("title", s.title).put("artist", s.artist).put("album", s.album).put("folder", s.folder).put("ms", s.duration))
        }
        val settings = JSONObject()
        prefFiles.forEach { (file, keys) ->
            val all = JSONObject()
            context.prefs(file).all.filterKeys { keys.isEmpty() || it in keys }.forEach { (k, v) ->
                val type = when (v) { is String -> "s"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Boolean -> "b"; else -> null }
                if (type != null) all.put(k, JSONObject().put("t", type).put("v", if (v is Float) v.toDouble() else v))
            }
            settings.put(file, all)
        }
        fun <T> map(m: Map<Long, T>) = JSONObject().apply { m.forEach { (k, v) -> put(k.toString(), v) } }
        val root = JSONObject()
            .put("app", "Cadence").put("version", 1).put("createdAt", System.currentTimeMillis())
            .put("songs", songs)
            .put("playlists", JSONArray(playlists.map { JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt).put("songs", JSONArray(it.songIds)) }))
            .put("favorites", JSONArray(favorites)).put("recent", JSONArray(recent)).put("counts", map(counts))
            .put("cues", map(cues)).put("lyrics", map(lyrics)).put("settings", settings)
        val out = context.contentResolver.openOutputStream(to, "wt") ?: error("That place can't be written to")
        out.use { it.write(root.toString(1).toByteArray()) }
    }

    /**
     * Reads a backup into the app. Playlists and favorites are added to what is there; settings are
     * replaced. The app has to start again afterwards ([restart]).
     */
    suspend fun restore(context: Context, library: Library, from: Uri): Summary = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(from)?.use { it.bufferedReader().readText() } ?: error("The file can't be opened")
        val root = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optString("app") == "Cadence" } ?: error("That isn't a Cadence backup")
        if (root.optInt("version") > 1) error("This backup was made by a newer Cadence. Update the app first")

        val matcher = SongMatcher(library.songs.map { SongKey(it.id, it.title, it.artist, it.album, it.folder, it.duration) })
        val now = HashMap<Long, Long>()
        var missing = 0
        val songs = root.optJSONObject("songs") ?: JSONObject()
        songs.keys().forEach { k ->
            val o = songs.getJSONObject(k)
            val id = k.toLongOrNull() ?: return@forEach
            val found = matcher.find(SongKey(id, o.optString("title"), o.optString("artist"), o.optString("album"), o.optString("folder"), o.optLong("ms")))
            if (found != null) now[id] = found else missing++
        }
        fun ids(a: JSONArray?): List<Long> = if (a == null) emptyList() else List(a.length()) { a.optLong(it) }.mapNotNull { now[it] }.distinct()
        fun byId(name: String): JSONObject = root.optJSONObject(name) ?: JSONObject()

        val lists = root.optJSONArray("playlists") ?: JSONArray()
        val restored = List(lists.length()) { i ->
            val o = lists.getJSONObject(i)
            Playlist(o.getString("id"), o.getString("name"), ids(o.optJSONArray("songs")), o.optLong("createdAt"))
        }
        val playlists = AppStore.playlists.value.filter { p -> restored.none { it.id == p.id } } + restored
        val favorites = (ids(root.optJSONArray("favorites")) + AppStore.favorites.value).distinct()
        val recent = (AppStore.recent.value + ids(root.optJSONArray("recent"))).distinct().take(200)
        val counts = HashMap(AppStore.playCounts.value)
        val oldCounts = byId("counts")
        oldCounts.keys().forEach { k -> now[k.toLongOrNull()]?.let { counts[it] = maxOf(counts[it] ?: 0, oldCounts.optInt(k)) } }

        val store = context.prefs("cadence_store").edit()
        store.putString("playlists", JSONArray(playlists.map { JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt).put("songs", JSONArray(it.songIds)) }).toString())
        store.putString("favorites", JSONArray(favorites).toString())
        store.putString("recent", JSONArray(recent).toString())
        store.putString("play_counts", JSONObject().apply { counts.forEach { (k, v) -> put(k.toString(), v) } }.toString())
        store.commit()

        val dj = context.prefs("manual_dj").edit()
        val cues = byId("cues")
        cues.keys().forEach { k -> now[k.toLongOrNull()]?.let { dj.putString("cues_$it", cues.optString(k)) } }
        dj.commit()
        val lyrics = byId("lyrics")
        lyrics.keys().forEach { k -> now[k.toLongOrNull()]?.let { LyricsStore.restoreOwn(context, it, lyrics.optString(k)) } }

        val settings = byId("settings")
        prefFiles.forEach { (file, keys) ->
            val all = settings.optJSONObject(file) ?: return@forEach
            val e = context.prefs(file).edit()
            all.keys().forEach { k ->
                if (keys.isNotEmpty() && k !in keys) return@forEach
                val o = all.optJSONObject(k) ?: return@forEach
                when (o.optString("t")) {
                    "s" -> e.putString(k, o.optString("v"))
                    "i" -> e.putInt(k, o.optInt("v"))
                    "l" -> e.putLong(k, o.optLong("v"))
                    "f" -> e.putFloat(k, o.optDouble("v").toFloat())
                    "b" -> e.putBoolean(k, o.optBoolean("v"))
                }
            }
            e.commit()
        }
        Summary(restored.size, now.size, missing)
    }

    /** Starts the app afresh, so every part of it reads the restored settings. */
    fun restart(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
        context.startActivity(Intent.makeRestartActivityTask(launch))
        Runtime.getRuntime().exit(0)
    }
}
