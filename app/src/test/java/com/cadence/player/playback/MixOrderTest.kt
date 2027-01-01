package com.cadence.player.playback

import com.cadence.player.audio.TrackAnalysis
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun t(id: Int, bpm: Float, key: Int, loud: Float): TrackAnalysis {
    val none = ByteArray(0)
    return TrackAnalysis(id.toLong(), 200_000, bpm, 0, key, 1f, 0, 200_000, emptyList(), 0.5f, 0.5f, none, none, none, none, FloatArray(0), loud)
}

class MixOrderTest {
    private val r = Random(7)
    private val bag = List(24) { t(it, 118f + r.nextInt(14), r.nextInt(24), 0.05f + r.nextFloat() * 0.15f) }

    private fun steps(o: List<Int>, songs: List<TrackAnalysis>) = o.zipWithNext { a, b -> MixOrder.cost(songs[a], songs[b]) }.average()

    @Test
    fun everySongIsInTheMixOnce() {
        for (s in MixShape.entries) assertEquals(bag.indices.toList(), MixOrder.order(bag, s).sorted())
        assertEquals(listOf(0), MixOrder.order(bag.take(1), MixShape.BUILD))
        assertEquals(listOf(0, 1), MixOrder.order(bag.take(2), MixShape.BUILD).sorted())
    }

    @Test
    fun theChosenOpenerStaysFirst() {
        for (s in MixShape.entries) assertEquals(9, MixOrder.order(bag, s, first = 9).first())
    }

    @Test
    fun neighboursFitMuchBetterThanByChance() {
        val chance = List(50) { steps(bag.indices.shuffled(r), bag) }.average()
        for (s in MixShape.entries) {
            val got = steps(MixOrder.order(bag, s), bag)
            assertTrue("$s: $got against $chance", got < chance * 0.62)
        }
    }

    @Test
    fun energyFollowsTheShape() {
        val e = MixOrder.energies(bag)
        fun half(o: List<Int>) = o.take(12).map { e[it] }.average() to o.drop(12).map { e[it] }.average()
        val up = half(MixOrder.order(bag, MixShape.BUILD))
        val down = half(MixOrder.order(bag, MixShape.COOL))
        assertTrue("$up", up.second > up.first + 0.15)
        assertTrue("$down", down.first > down.second + 0.15)
    }

    @Test
    fun slowAndFastSongsAreNotMixedUp() {
        val two = List(6) { t(it, 90f + it, 0, 0.1f) } + List(6) { t(10 + it, 126f + it, 0, 0.1f) }
        val o = MixOrder.order(two.shuffled(Random(3)), MixShape.STEADY)
        val order = two.shuffled(Random(3)).let { s -> o.map { s[it].bpm > 110 } }
        assertEquals(1, order.zipWithNext().count { it.first != it.second })
    }

    @Test
    fun aHundredSongsTakeLittleTime() {
        val many = List(100) { t(it, 100f + r.nextInt(40), r.nextInt(24), r.nextFloat()) }
        val t0 = System.nanoTime()
        MixOrder.order(many, MixShape.BUILD)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("100 songs: $ms ms")
        assertTrue("took $ms ms", ms < 20_000)
    }
}
