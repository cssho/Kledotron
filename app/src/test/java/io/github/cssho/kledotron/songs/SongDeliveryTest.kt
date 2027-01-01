package io.github.cssho.kledotron.songs

import io.github.cssho.kledotron.patch.PatchFiles
import io.github.cssho.kledotron.patch.PatchLibrary
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val APP = 3

class SongDeliveryTest {
    private val folder: File = Files.createTempDirectory("songs").toFile()
    private val store = SongStore(folder)
    private val server = mutableMapOf<String, ByteArray>()
    private val listed = JSONArray()
    private val library = PatchLibrary(
        object : PatchFiles {
            override fun readPreset(name: String) = File("src/main/assets/presets/$name.json").readText()
            override fun receivedSongs() = store.names()
            override fun readReceived(name: String) = store.read(name)
            override fun userFiles() = emptyList<String>()
            override fun readUser(name: String): String? = null
            override fun writeUser(name: String, text: String) = false
            override fun deleteUser(name: String) = Unit
        },
        emptySet(),
    )

    @After
    fun clean() {
        folder.deleteRecursively()
    }

    private fun song(revision: Int, minApp: Int = APP, name: String = "新曲") =
        """{"version":2,"revision":$revision,"min_app":$minApp,"english":{"$name":"New $revision"},"name":"$name","sound":{},"connections":[]}"""

    private fun publish(id: String, revision: Int, minApp: Int = APP, text: String = song(revision, minApp), samples: Map<String, ByteArray> = emptyMap()) {
        server["$id-$revision.json"] = text.encodeToByteArray()
        for ((name, bytes) in samples) server["samples/$name.wav"] = bytes
        listed.put(
            JSONObject().put("id", id).put("revision", revision).put("min_app", minApp).put("title", "Title $revision")
                .put("sha256", sha256(text.encodeToByteArray()))
                .put("samples", JSONArray(samples.map { (name, bytes) -> JSONObject().put("name", name).put("sha256", sha256(bytes)) })),
        )
        server["index.json"] = JSONObject().put("format", 1).put("songs", listed).toString().encodeToByteArray()
    }

    private fun refresh(accepts: (String) -> Boolean = { true }) = SongDelivery(
        store,
        APP,
        { path, _ -> server[path] ?: throw IOException("HTTP 404") },
        library::revisionOf,
        accepts,
        { _, _ -> },
    ).refresh()

    private fun wav(): ByteArray = File("src/main/assets/samples").listFiles()!!.first { it.extension == "wav" }.readBytes()

    @Test
    fun aNewSongJoinsTheListAndArrivesOnlyOnce() {
        publish("fresh", 1)
        val arrival = refresh()!!.arrivals.single()
        assertTrue(arrival.isNew)
        assertEquals("fresh", library.entries().last().id.removePrefix("preset:"))
        assertEquals("新曲", library.load("preset:fresh")?.name)
        assertEquals(emptyList<Arrival>(), refresh()!!.arrivals)
    }

    @Test
    fun aRevisedBuiltInSongReplacesTheBundledOne() {
        publish("neon", 2, text = song(2, name = "直した曲"))
        assertFalse(refresh()!!.arrivals.single().isNew)
        assertEquals("直した曲", library.load("preset:neon")?.name)
        assertEquals(1, library.entries().count { it.id == "preset:neon" })
    }

    @Test
    fun theBundledSongIsKeptWhenItIsAsNew() {
        publish("neon", 1)
        assertEquals(emptyList<Arrival>(), refresh()!!.arrivals)
    }

    @Test
    fun anOlderAppGetsTheNewestVersionItCanPlay() {
        publish("fresh", 1)
        publish("fresh", 2, minApp = APP + 1)
        publish("later", 1, minApp = APP + 1)
        val delivery = refresh()!!
        assertEquals(1, delivery.arrivals.single().song.revision)
        assertEquals(listOf("Title 1"), delivery.needsNewerApp)
        assertNull(store.read("later"))
    }

    @Test
    fun noConnectionOrABrokenListChangesNothing() {
        assertNull(refresh())
        for (text in listOf("", "<html>", """{"format":2,"songs":[]}""", """{"format":1,"songs":[{"id":"../x","revision":1,"min_app":1,"title":"a","sha256":""}]}""")) {
            server["index.json"] = text.encodeToByteArray()
            assertNull(text, refresh())
        }
        assertEquals(emptyList<String>(), store.names())
    }

    @Test
    fun oneDamagedSongDoesNotStopTheOthersAndIsTriedAgain() {
        publish("cut", 1)
        publish("unplayable", 1, text = song(1, name = "鳴らない"))
        publish("good", 1)
        val whole = server.getValue("cut-1.json")
        server["cut-1.json"] = whole.copyOf(whole.size / 2)
        assertEquals(listOf("good"), refresh { "鳴らない" !in it }!!.arrivals.map { it.song.id })
        server["cut-1.json"] = whole
        assertEquals(listOf("cut"), refresh { "鳴らない" !in it }!!.arrivals.map { it.song.id })
    }

    @Test
    fun aSongIsNotListedUntilItsSoundsArrive() {
        val sound = wav()
        publish("fresh", 1, samples = mapOf("bell" to sound))
        server.remove("samples/bell.wav")
        assertEquals(emptyList<Arrival>(), refresh()!!.arrivals)
        assertEquals(emptyList<String>(), store.names())
        server["samples/bell.wav"] = sound
        assertEquals(1, refresh()!!.arrivals.size)
        assertArrayEquals(sound, store.readSample("bell"))
    }

    @Test
    fun aFileThatIsNotASoundIsRefused() {
        publish("fresh", 1, samples = mapOf("bell" to "hello".encodeToByteArray()))
        assertEquals(emptyList<Arrival>(), refresh()!!.arrivals)
        assertNull(store.readSample("bell"))
    }

    @Test
    fun namesCannotLeaveTheFolder() {
        for (name in listOf("../neon", "a/b", "", ".", "A", "a.json")) assertFalse(name, isSafeName(name))
        assertTrue(isSafeName("back_alley-2"))
    }
}
