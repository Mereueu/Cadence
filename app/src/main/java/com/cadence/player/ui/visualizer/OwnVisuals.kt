package com.cadence.player.ui.visualizer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** GIFs, pictures and short videos the person added as visuals. They are copied into the app, so the originals can go. */
object OwnVisuals {
    private const val MAX_BYTES = 60L * 1024 * 1024
    private val VIDEO = setOf("mp4", "webm")
    private val PICTURE = setOf("gif", "png", "jpg", "jpeg", "webp")

    private fun dir(context: Context) = File(context.filesDir, "visuals").apply { mkdirs() }

    fun json(context: Context): String {
        val out = JSONArray()
        dir(context).listFiles().orEmpty().filter { it.extension in VIDEO || it.extension in PICTURE }.sortedBy { it.name.lowercase() }.forEach {
            out.put(JSONObject().put("name", it.name).put("url", Uri.fromFile(it).toString()).put("video", it.extension in VIDEO))
        }
        return out.toString()
    }

    /** Copies one file in and gives back its name, or null if it can't be shown. */
    fun add(context: Context, uri: Uri): String? = runCatching {
        val resolver = context.contentResolver
        val shown = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
        val byType = when (resolver.getType(uri)) {
            "image/gif" -> "gif"
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            else -> null
        }
        val ext = byType ?: shown.substringAfterLast('.', "").lowercase().takeIf { it in VIDEO || it in PICTURE } ?: return null
        val base = shown.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(40).ifEmpty { "Visual" }
        var file = File(dir(context), "$base.$ext")
        var n = 2
        while (file.exists()) file = File(dir(context), "$base ${n++}.$ext")
        val part = File(dir(context), "adding.part")
        var total = 0L
        val fits = resolver.openInputStream(uri)?.use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val got = input.read(buf)
                    if (got < 0) break
                    total += got
                    if (total > MAX_BYTES) return@use false
                    out.write(buf, 0, got)
                }
                true
            }
        } ?: false
        if (!fits || total == 0L || !part.renameTo(file)) {
            part.delete()
            return null
        }
        file.name
    }.getOrNull()

    fun remove(context: Context, name: String) {
        File(dir(context), File(name).name).delete()
    }
}
