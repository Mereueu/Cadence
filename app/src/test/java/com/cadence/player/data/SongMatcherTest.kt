package com.cadence.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongMatcherTest {
    private fun song(id: Long, title: String, artist: String = "A", album: String = "B", folder: String = "Music", ms: Long = 200_000) = SongKey(id, title, artist, album, folder, ms)

    @Test
    fun findsASongUnderItsNewNumber() {
        assertEquals(77L, SongMatcher(listOf(song(77, "One"), song(78, "Two"))).find(song(5, "one ", ms = 200_400)))
    }

    @Test
    fun picksTheRightOneOfSeveralVersions() {
        val m = SongMatcher(listOf(song(1, "Hey", artist = "X"), song(2, "Hey", artist = "Y"), song(3, "Hey", artist = "Y", ms = 340_000)))
        assertEquals(2L, m.find(song(9, "Hey", artist = "Y")))
        assertEquals(3L, m.find(song(9, "Hey", artist = "Y", ms = 340_100)))
    }

    @Test
    fun stillFindsASongWhoseArtistWasCorrected() {
        assertEquals(1L, SongMatcher(listOf(song(1, "Hey", artist = "Right"))).find(song(9, "Hey", artist = "Wrng")))
    }

    @Test
    fun neverGuessesBetweenStrangers() {
        val m = SongMatcher(listOf(song(1, "Intro", "X", "P", "a"), song(2, "Intro", "Y", "Q", "b", 201_000)))
        assertNull(m.find(song(9, "Intro", "Z", "R", "c", 200_500)))
        assertNull(m.find(song(9, "Gone")))
        assertNull(m.find(song(9, "Intro", "X", "P", "a", 500_000)))
    }
}
