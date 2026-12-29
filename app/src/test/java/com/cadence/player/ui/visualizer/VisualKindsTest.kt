package com.cadence.player.ui.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VisualKindsTest {
    private val milk = List(390) { "Preset $it" }
    private val names = listOf("Mine · party.gif") + List(15) { "Fosfora · $it" } + milk

    @Test
    fun picksTheAskedKind() {
        assertEquals(15, ofKind(names, VisualKind.Fosfora).size)
        assertEquals(390, ofKind(names, VisualKind.MilkDrop).size)
        assertEquals(milk, ofKind(milk, VisualKind.Mine))
        assertTrue(ofKind(milk, VisualKind.Mine, strict = true).isEmpty())
    }

    @Test
    fun everyKindGetsATurn() {
        val r = Random(1)
        val got = List(700) { pickVisual(names, null, r)!! }
        assertTrue(got.count { it.startsWith("Fosfora") } in 150..250)
        assertTrue(got.count { it.startsWith("Preset") } in 240..360)
    }

    @Test
    fun neverTheSameAgain() {
        repeat(50) { assertTrue(pickVisual(names, "Mine · party.gif") != "Mine · party.gif") }
        assertNull(pickVisual(listOf("a"), "a"))
        assertNull(pickVisual(emptyList(), null))
    }
}
