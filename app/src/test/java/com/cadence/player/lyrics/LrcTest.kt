package com.cadence.player.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcTest {
    @Test
    fun readsTimesInEveryUsualForm() {
        val l = Lrc.parse("[ar:Somebody]\n[00:05.50]First line\n[00:07:25] Second\n[1:02]Third\n[00:09.123]Between")!!
        assertEquals(listOf(5500L, 7250L, 9123L, 62_000L), l.lines.map { it.atMs })
        assertEquals("First line", l.lines[0].text)
        assertEquals("Second", l.lines[1].text)
        assertTrue(l.synced)
    }

    @Test
    fun aRepeatedLineAppearsAtEachOfItsTimes() {
        val l = Lrc.parse("[00:10.00][00:30.00]Again\n[00:20.00]Once")!!
        assertEquals(listOf("Again", "Once", "Again"), l.lines.map { it.text })
    }

    @Test
    fun theOffsetMovesEveryLine() {
        assertEquals(9_750L, Lrc.parse("[offset:+250]\n[00:10.00]Line")!!.lines[0].atMs)
        assertEquals(10_500L, Lrc.parse("[offset:-500]\n[00:10.00]Line")!!.lines[0].atMs)
    }

    @Test
    fun wordTimesAreLeftOut() {
        assertEquals("Two words", Lrc.parse("[00:01.00]<00:01.00> Two <00:01.50> words")!!.lines[0].text)
    }

    @Test
    fun plainTextStaysPlain() {
        val l = Lrc.parse("\n\nOne\n\n[Chorus]\nTwo\n\n")!!
        assertEquals(listOf("One", "", "[Chorus]", "Two"), l.lines.map { it.text })
        assertTrue(!l.synced)
        assertNull(Lrc.parse("  \n "))
    }

    @Test
    fun findsTheLineBeingSung() {
        val l = Lrc.parse("[00:01.00]a\n[00:02.00]b\n[00:03.00]c")!!
        assertEquals(listOf(-1, 0, 0, 1, 2, 2), listOf(500L, 1000L, 1999L, 2000L, 3000L, 99_000L).map { l.lineAt(it) })
    }

    @Test
    fun survivesSaving() {
        val l = Lrc.parse("[00:01.20]a\n[12:34.56]b")!!
        assertEquals(l, Lrc.parse(Lrc.write(l)))
    }
}
