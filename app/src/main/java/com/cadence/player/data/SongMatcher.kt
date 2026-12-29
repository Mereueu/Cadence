package com.cadence.player.data

import kotlin.math.abs

/** What a backup remembers about a song. Android's own song numbers change with the phone or a reinstall. */
data class SongKey(val id: Long, val title: String, val artist: String, val album: String, val folder: String, val durationMs: Long)

/** Finds the songs of a backup in the library that is on the phone now. */
class SongMatcher(library: List<SongKey>) {
    private val byTitle = library.groupBy { norm(it.title) }

    /** The number this song has now, or null when it isn't on the phone. */
    fun find(old: SongKey): Long? {
        val same = byTitle[norm(old.title)].orEmpty().filter { abs(it.durationMs - old.durationMs) <= CLOSE_MS }
        return same.maxByOrNull { score(it, old) }?.takeIf { same.size == 1 || score(it, old) > 0 }?.id
    }

    private fun score(a: SongKey, b: SongKey): Int {
        var s = 0
        if (norm(a.artist) == norm(b.artist)) s += 4
        if (norm(a.album) == norm(b.album)) s += 2
        if (a.folder.trimEnd('/') == b.folder.trimEnd('/')) s += 2
        if (abs(a.durationMs - b.durationMs) < 50) s += 1
        return s
    }

    private fun norm(s: String) = s.trim().lowercase()

    private companion object { const val CLOSE_MS = 2000L }
}
