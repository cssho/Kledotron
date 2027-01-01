package io.github.cssho.kledotron.songs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeMemory(override var seenApp: Int = 0) : NewsMemory {
    override var songs: String? = null
    override var isUnseen = false
    override var toldSongs = emptySet<String>()
}

class NewsTest {
    private val memory = FakeMemory()

    private fun delivery(vararg ids: String, needsNewerApp: List<String> = emptyList()) = Delivery(
        ids.map { Arrival(FeedSong(it, 1, 3, it, FeedFile(it, "", ""), emptyList()), true) },
        needsNewerApp,
    )

    @Test
    fun aFreshInstallIsNotToldAnythingUntilTheNextStart() {
        val first = News(memory, 3, wasUpdated = false)
        first.add(delivery("one", needsNewerApp = listOf("Later")))
        assertFalse(first.isUnseen)
        val second = News(memory, 3, wasUpdated = false)
        assertFalse(second.isUnseen)
        second.add(delivery("two"))
        assertTrue(second.isUnseen)
        assertEquals(listOf("two"), second.songs.map { it.id })
    }

    @Test
    fun anUpdateFromAVersionWithoutNewsIsShownOnce() {
        val news = News(memory, 3, wasUpdated = true)
        assertTrue(news.isUnseen)
        news.see()
        assertFalse(News(memory, 3, wasUpdated = true).isUnseen)
        assertTrue(News(memory, 4, wasUpdated = true).isUnseen)
    }

    @Test
    fun arrivedSongsStayUnseenUntilShown() {
        memory.seenApp = 3
        News(memory, 3, wasUpdated = true).add(delivery("one"))
        val next = News(memory, 3, wasUpdated = true)
        assertTrue(next.isUnseen)
        assertEquals(listOf(NewsSong("one", isNew = true)), next.songs)
        next.add(delivery("two", "one"))
        assertEquals(listOf("two", "one"), next.songs.map { it.id })
        next.see()
        assertFalse(News(memory, 3, wasUpdated = true).isUnseen)
    }

    @Test
    fun aSongThatNeedsAnUpdateIsToldOnce() {
        memory.seenApp = 3
        val news = News(memory, 3, wasUpdated = true)
        news.add(delivery(needsNewerApp = listOf("Later")))
        assertTrue(news.isUnseen)
        news.see()
        val next = News(memory, 3, wasUpdated = true)
        next.add(delivery(needsNewerApp = listOf("Later")))
        assertFalse(next.isUnseen)
        assertEquals(listOf("Later"), next.needsNewerApp)
    }

    @Test
    fun aSongDeliveredEarlierIsNotListedAgainInTheRelease() {
        memory.seenApp = 3
        val news = News(memory, 3, wasUpdated = true)
        val release = RELEASES.last()
        assertEquals(release.songs, news.newSongsIn(release))
        news.add(delivery(*release.songs.toTypedArray()))
        assertEquals(emptyList<String>(), news.newSongsIn(release))
    }
}
