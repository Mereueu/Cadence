package com.cadence.player.tags

import android.content.ContentUris
import android.content.Context
import android.graphics.BitmapFactory
import android.provider.MediaStore
import com.cadence.player.data.Song
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger
import org.jaudiotagger.audio.AudioFile
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.AndroidArtwork

/** What can be changed about a song. A null cover means "leave the cover as it is". */
data class SongTags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val genre: String = "",
    val year: String = "",
    val track: String = "",
)

/** A cover for any file type. (The library's Android version can't measure a picture by itself, which FLAC and OGG need.) */
private class Jpeg(data: ByteArray) : AndroidArtwork() {
    init {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        binaryData = data
        mimeType = "image/jpeg"
        description = ""
        pictureType = 3 // front cover
        width = o.outWidth
        height = o.outHeight
    }

    override fun setImageFromData(): Boolean = true
}

/** Reads and writes the information stored inside music files. All of it blocks: use a background thread. */
object TagIo {
    private val writable = setOf("mp3", "m4a", "mp4", "flac", "ogg", "oga", "wav", "aif", "aiff")

    init {
        TagOptionSingleton.getInstance().isAndroid = true
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
    }

    /** Where the file is, if Android tells us. */
    @Suppress("DEPRECATION")
    fun pathOf(context: Context, id: Long): String? = runCatching {
        context.contentResolver.query(uri(id), arrayOf(MediaStore.Audio.Media.DATA), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    private fun uri(id: Long) = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    private fun extension(context: Context, song: Song): String {
        val fromName = pathOf(context, song.id)?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (fromName.isNotEmpty()) return fromName
        return when (song.mimeType) {
            "audio/mpeg" -> "mp3"; "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"; "audio/flac", "audio/x-flac" -> "flac"
            "audio/ogg" -> "ogg"; "audio/x-wav", "audio/wav" -> "wav"; else -> ""
        }
    }

    fun canWrite(context: Context, song: Song): Boolean = extension(context, song) in writable

    /** Runs [block] with a private copy of the song, or the song itself when it may be read directly. */
    private fun <T> withFile(context: Context, song: Song, copy: Boolean, block: (File) -> T): T {
        val direct = pathOf(context, song.id)?.let(::File)
        if (!copy && direct != null && direct.canRead()) return block(direct)
        val tmp = File.createTempFile("tag", "." + extension(context, song), context.cacheDir)
        try {
            (context.contentResolver.openInputStream(uri(song.id)) ?: error("can't be opened")).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            return block(tmp)
        } finally {
            tmp.delete()
        }
    }

    private fun Tag.text(key: FieldKey): String = runCatching { getFirst(key) }.getOrNull().orEmpty().trim()

    /** The words stored inside the file, if any. */
    fun lyrics(context: Context, song: Song): String? = runCatching {
        withFile(context, song, copy = false) { AudioFileIO.read(it).tag?.text(FieldKey.LYRICS) }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun read(context: Context, song: Song): SongTags? = runCatching {
        withFile(context, song, copy = false) { f ->
            val t = AudioFileIO.read(f).tag ?: return@withFile SongTags()
            SongTags(
                t.text(FieldKey.TITLE), t.text(FieldKey.ARTIST), t.text(FieldKey.ALBUM), t.text(FieldKey.ALBUM_ARTIST),
                t.text(FieldKey.GENRE), t.text(FieldKey.YEAR), t.text(FieldKey.TRACK),
            )
        }
    }.getOrNull()

    private fun Tag.put(key: FieldKey, value: String) {
        val v = value.trim()
        if (v.isEmpty()) runCatching { deleteField(key) } else if (text(key) != v) setField(key, v)
    }

    /**
     * Writes [tags] (and [cover], a JPEG) into the song. The change is made on a copy, the copy is
     * read back and checked, and only then does it replace the original. If replacing it goes wrong,
     * the original is put back.
     */
    fun write(context: Context, song: Song, tags: SongTags, cover: ByteArray?) {
        withFile(context, song, copy = true) { work ->
            val before = AudioFileIO.read(work)
            val length = before.audioHeader.trackLength
            val original = File.createTempFile("original", ".bak", context.cacheDir)
            try {
                work.copyTo(original, overwrite = true)
                val tag = before.tagOrCreateAndSetDefault
                tag.put(FieldKey.TITLE, tags.title)
                tag.put(FieldKey.ARTIST, tags.artist)
                tag.put(FieldKey.ALBUM, tags.album)
                tag.put(FieldKey.ALBUM_ARTIST, tags.albumArtist)
                tag.put(FieldKey.GENRE, tags.genre)
                tag.put(FieldKey.YEAR, tags.year)
                tag.put(FieldKey.TRACK, tags.track)
                if (cover != null) {
                    runCatching { tag.deleteArtworkField() }
                    tag.setField(Jpeg(cover))
                }
                before.commit()
                check(work, tags, length, cover != null)
                replace(context, song, work, original)
            } finally {
                original.delete()
            }
        }
    }

    private fun check(f: File, tags: SongTags, length: Int, cover: Boolean) {
        val after: AudioFile = AudioFileIO.read(f)
        val t = after.tag ?: error("the new information wasn't saved")
        check(t.text(FieldKey.TITLE) == tags.title.trim() && t.text(FieldKey.ARTIST) == tags.artist.trim()) { "the new information wasn't saved" }
        check(kotlin.math.abs(after.audioHeader.trackLength - length) <= 1) { "the music itself would have changed" }
        check(!cover || t.firstArtwork != null) { "the cover wasn't saved" }
    }

    private fun replace(context: Context, song: Song, new: File, original: File) {
        fun put(f: File) {
            val fd = context.contentResolver.openFileDescriptor(uri(song.id), "rwt") ?: error("can't be written")
            fd.use { d ->
                java.io.FileOutputStream(d.fileDescriptor).use { out ->
                    f.inputStream().use { it.copyTo(out) }
                    out.flush()
                    d.fileDescriptor.sync()
                }
            }
        }
        try {
            put(new)
            val size = context.contentResolver.openFileDescriptor(uri(song.id), "r")?.use { it.statSize }
            check(size == new.length()) { "the file came out incomplete" }
        } catch (e: SecurityException) {
            throw e // nothing was written yet
        } catch (e: Exception) {
            put(original)
            throw e
        }
    }
}
