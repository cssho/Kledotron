package io.github.cssho.kledotron.play

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BgmQueueTest {
    private val songs = listOf("a", "b", "c", "d")

    @Test
    fun inOrderItGoesAroundAndStartsAtTheTopFromAnUnlistedSong() {
        val queue = BgmQueue()
        assertEquals("c", queue.next(songs, "b", shuffles = false))
        assertEquals("a", queue.next(songs, "d", shuffles = false))
        assertEquals("a", queue.next(songs, "other", shuffles = false))
    }

    @Test
    fun shufflingPlaysEverySongBeforeRepeatingAny() {
        repeat(50) { seed ->
            val queue = BgmQueue(Random(seed))
            queue.start("a")
            var current = "a"
            val first = listOf(current) + List(3) { queue.next(songs, current, shuffles = true)!!.also { current = it } }
            assertEquals(songs.toSet(), first.toSet())
            assertNotEquals(current, queue.next(songs, current, shuffles = true))
        }
    }

    @Test
    fun oneOrNoSongIsFine() {
        for (shuffles in listOf(true, false)) {
            val queue = BgmQueue()
            queue.start("a")
            assertEquals("a", queue.next(listOf("a"), "a", shuffles))
            assertNull(queue.next(emptyList(), "a", shuffles))
        }
    }
}
