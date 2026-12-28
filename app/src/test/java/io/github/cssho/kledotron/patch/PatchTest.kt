package io.github.cssho.kledotron.patch

import io.github.cssho.kledotron.play.Bgm
import io.github.cssho.kledotron.play.BgmOutput
import io.github.cssho.kledotron.play.BgmPlan
import io.github.cssho.kledotron.play.Join
import io.github.cssho.kledotron.play.Leave
import io.github.cssho.kledotron.show.Picture
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SourceRegistry の ID と同じもの。プリセットが使う ID の書き間違いを見つける。 */
private val SOURCES = setOf(
    "macro_1", "macro_2", "macro_3", "touch_x", "touch_y", "tilt_side", "tilt_forward", "shake", "spin",
    "light", "proximity", "pressure", "magnetic", "wifi_signal", "wifi_scan",
    "cpu", "thermal", "battery", "memory", "traffic", "load",
)
private val PRESET_FOLDER = File("src/main/assets/presets")
private val TILT = Route("tilt_side", Destination.PAD_BRIGHTNESS)

private class FakeFiles : PatchFiles {
    val user = mutableMapOf<String, String>()
    var isFull = false

    override fun readPreset(name: String) = File(PRESET_FOLDER, "$name.json").readText()

    override fun userFiles() = user.keys.toList()

    override fun readUser(name: String) = user[name]

    override fun writeUser(name: String, text: String): Boolean {
        if (!isFull) user[name] = text
        return !isFull
    }

    override fun deleteUser(name: String) {
        user.remove(name)
    }
}

private class FakeOutput : PatchOutput {
    val amounts = mutableMapOf<Route, Float>()
    var sound = ""
    var shownMacros = emptyList<Macro>()
    var soloPart: TimbrePart? = null

    override fun setSound(json: String): Boolean {
        if ("broken" in json) return false
        sound = json
        return true
    }

    override fun editSound(json: String) = setSound(json)

    override fun setAmount(route: Route, amount: Float) {
        if (amount == 0f) amounts.remove(route) else amounts[route] = amount
    }

    override fun setMacros(macros: List<Macro>) {
        shownMacros = macros
    }

    override fun setSolo(part: TimbrePart?) {
        soloPart = part
    }
}

private class FakeState(override var patch: String? = null, override var entryId: String? = null) : LastState {
    override var isModified = true
}

class PatchTest {
    private val files = FakeFiles()
    private val output = FakeOutput()
    private val state = FakeState()

    private fun holder() = PatchHolder(PatchLibrary(files, SOURCES), state, output, SOURCES)

    private fun assertOutputMatches(patch: Patch) {
        assertEquals(patch.connections, output.amounts)
        assertEquals(patch.sound, output.sound)
        assertEquals(patch.macros, output.shownMacros)
    }

    @Test
    fun everyPresetIsListedAndFullyUnderstood() {
        assertEquals(PatchLibrary.PRESETS.toSet(), PRESET_FOLDER.list()!!.map { it.removeSuffix(".json") }.toSet())
        for (file in PatchLibrary.PRESETS) {
            val text = files.readPreset(file)
            val patch = checkNotNull(patchFromJson(text, SOURCES)) { file }
            assertEquals(file, JSONObject(text).getJSONArray("connections").length(), patch.connections.size)
            assertEquals(file, 3, patch.macros.size)
            for (macro in 1..3) assertTrue("$file macro $macro", patch.countFrom("macro_$macro") > 0)
            assertEquals("$file uses proximity", 0, patch.countFrom("proximity"))
            assertEquals(file, patch, patchFromJson(patch.toJson(), SOURCES))
        }
    }

    @Test
    fun brokenDataIsRejectedAndUnknownItemsAreSkipped() {
        for (json in listOf("", "{", "[]", """{"version":2,"name":"a"}""", """{"sound":{},"connections":[]}""")) {
            assertNull(json, patchFromJson(json, SOURCES))
        }
        val json = """{"version":2,"name":"a","sound":{},"connections":[
            {"source":"tilt_side","destination":"pad_brightness","amount":3},
            {"source":"future","destination":"tempo","amount":0.5},
            {"source":"shake","destination":"future","amount":0.5}]}"""
        assertEquals(mapOf(TILT to 1f), patchFromJson(json, SOURCES)?.connections)
    }

    @Test
    fun connectionsCanBeAddedChangedAndRemoved() {
        val holder = holder()
        val before = holder.patch
        val spin = Route("spin", Destination.TEMPO)
        holder.connect(spin, 0.5f)
        holder.connect(spin, -3f)
        assertEquals(-1f, holder.patch.connections[spin])
        assertEquals(1, holder.patch.countFrom("spin", Section.GLOBAL))
        assertTrue(holder.isModified)
        assertOutputMatches(holder.patch)
        holder.disconnect(spin)
        assertEquals(before, holder.patch)
        assertFalse(holder.isModified)
        assertOutputMatches(before)
    }

    @Test
    fun switchingReplacesEverything() {
        val holder = holder()
        for (entry in holder.entries + holder.entries.first()) {
            assertTrue(holder.select(entry.id))
            assertEquals(entry.name, holder.patch.name)
            assertFalse(holder.isModified)
            assertOutputMatches(holder.patch)
        }
    }

    @Test
    fun lastStateSurvivesRestart() {
        val first = holder()
        first.select("preset:dawn")
        first.connect(TILT, -0.35f)
        first.setMacroPosition(1, 0.8f)
        first.saveLastState()
        val second = holder()
        assertEquals(first.patch, second.patch)
        assertEquals("preset:dawn", second.currentId)
        assertTrue(second.isModified)
        assertOutputMatches(first.patch)
    }

    @Test
    fun editedTheorySoundsTheSameAfterReloading() {
        val holder = holder()
        val untouched = holder.patch
        holder.editTheory { it.copy(root = 2, scale = ScaleType.MELODIC_MINOR, chords = listOf(ChordStep(4, 5, 2))) }
        holder.editTheory { it.with(Track.HAT, it.row(Track.HAT).withLength(Track.HAT, 13, it.row(Track.HAT))) }
        assertTrue(holder.isModified)
        val edited = output.sound
        assertEquals(edited, holder.patch.sound)

        // アプリを起動し直しても、名前を付けて保存して選び直しても、同じ音の設定が届く。
        assertEquals(edited, holder().also { assertTrue(it.isModified) }.patch.sound)
        assertEquals(edited, output.sound)
        assertTrue(holder.saveAs("mine"))
        assertFalse(holder.isModified)
        val id = checkNotNull(holder.currentId)
        assertTrue(holder.select(PatchLibrary.FIRST))
        assertEquals(untouched.sound, output.sound)
        assertTrue(holder.select(id))
        assertEquals(edited, output.sound)
    }

    @Test
    fun editedTimbreSoundsTheSameAfterReloading() {
        val holder = holder()
        val theory = holder.theory
        for (item in TimbreItem.entries) {
            val before = holder.timbre
            val value = if (item.scale.isStepped) item.min + 2 else item.valueAt(0.3f)
            holder.editTimbre(item, value)
            assertEquals(item.name, value, holder.timbre[item])
            assertTrue(TimbreItem.entries.all { it == item || holder.timbre[it] == before[it] })
        }
        assertEquals(theory, holder.theory)
        assertTrue(holder.isModified)
        holder.saveLastState()
        val edited = output.sound
        assertEquals(edited, holder().patch.sound)
        assertTrue(holder.saveAs("mine"))
        assertFalse(holder.isModified)
        val id = checkNotNull(holder.currentId)
        assertTrue(holder.select(PatchLibrary.FIRST))
        assertTrue(holder.select(id))
        assertEquals(edited, output.sound)
    }

    @Test
    fun returningEveryTimbreValueLeavesNoChange() {
        for (preset in PatchLibrary(files, SOURCES).entries()) {
            val holder = holder().also { it.select(preset.id) }
            val untouched = output.sound
            for (item in TimbreItem.entries) {
                holder.editTimbre(item, item.max)
                holder.editTimbre(item, item.min)
                assertEquals(item.name, holder.savedTimbre[item] != item.min, holder.isModified)
                holder.editTimbre(item, holder.savedTimbre[item])
                assertFalse(item.name, holder.isModified)
            }
            assertEquals(untouched, output.sound)
        }
    }

    @Test
    fun soloEndsWithThePatch() {
        val holder = holder()
        holder.soloOnly(TimbrePart.DRUMS)
        assertEquals(TimbrePart.DRUMS, output.soloPart)
        holder.select(PatchLibrary.FIRST)
        assertEquals(null, output.soloPart)
        assertEquals(null, holder.solo)
    }

    @Test
    fun untouchedPresetFollowsAppUpdates() {
        val first = holder()
        first.setMacroPosition(2, 0.9f)
        first.saveLastState()
        // 前の版のアプリが残した、今とは違う中身のプリセット。
        state.patch = first.patch.copy(sound = """{"tempo":61}""", connections = emptyMap()).toJson()
        val second = holder()
        assertEquals(first.patch, second.patch)
        assertFalse(second.isModified)
        assertOutputMatches(first.patch)
    }

    @Test
    fun turningAMacroIsNotAnUnsavedChange() {
        val holder = holder()
        holder.setMacroPosition(0, 1f)
        assertFalse(holder.isModified)
        assertEquals(1f, holder.patch.macros[0].position)
    }

    @Test
    fun savingRenamingAndDeleting() {
        val holder = holder()
        assertFalse(holder.canOverwrite)
        assertFalse(holder.overwrite())
        holder.connect(TILT, 0.9f)
        assertTrue(holder.saveAs("わたしの曲"))
        val id = checkNotNull(holder.currentId)
        assertFalse(holder.isModified)
        assertTrue(holder.canOverwrite)
        assertEquals("わたしの曲", holder.entries.last().name)

        holder.connect(TILT, 0.1f)
        assertTrue(holder.overwrite())
        assertTrue(holder.rename(id, "新しい名前"))
        holder.select(PatchLibrary.FIRST)
        assertTrue(holder.select(id))
        assertEquals("新しい名前", holder.patch.name)
        assertEquals(0.1f, holder.patch.connections[TILT])

        val playing = holder.patch
        holder.delete(id)
        assertEquals(playing, holder.patch)
        assertTrue(holder.isModified)
        assertFalse(holder.canOverwrite)
        assertTrue(holder.entries.all { it.isPreset })
        assertFalse(holder.select(id))
        assertTrue(holder().isModified)
    }

    @Test
    fun failedSaveKeepsTheChangeUnsaved() {
        val holder = holder()
        holder.connect(TILT, 0.9f)
        files.isFull = true
        assertFalse(holder.saveAs("a"))
        assertTrue(holder.isModified)
        assertEquals(PatchLibrary.FIRST, holder.currentId)
    }

    @Test
    fun brokenLastStateFallsBackToTheFirstPreset() {
        val brokenSound = """{"version":2,"name":"a","sound":{"broken":1},"connections":[]}"""
        for (json in listOf("{", "", brokenSound)) {
            state.patch = json
            val holder = holder()
            assertEquals("ネオン", holder.patch.name)
            assertFalse(holder.isModified)
            assertOutputMatches(holder.patch)
        }
    }

    private fun version1(vararg items: String) = """{"version":1,"connections":[${items.joinToString()}]}"""

    @Test
    fun version1ConnectionsAreInherited() {
        val initial = arrayOf(
            """{"source":"touch_x","destination":"pitch","amount":1}""",
            """{"source":"touch_y","destination":"brightness","amount":1}""",
            """{"source":"shake","destination":"density","amount":1}""",
        )
        state.patch = version1(*initial, """{"source":"tilt_side","destination":"brightness","amount":0.5}""")
        val holder = holder()
        assertEquals(4, holder.patch.connections.size)
        assertEquals(0.5f, holder.patch.connections[Route("tilt_side", Destination.ARP_BRIGHTNESS)])
        assertTrue(holder.isModified)
        assertNotNull(patchFromJson(state.patch!!, SOURCES))

        // 何も変えていなかった人には、新しいプリセットをそのまま聴かせる。
        state.patch = version1(*initial)
        assertFalse(holder().isModified)
    }

    private class FakeBgm : BgmOutput {
        val asked = mutableListOf<Leave>()
        var isSilent = false
        var level: Int? = null
        var join: Join? = null

        override fun leave(how: Leave) {
            asked += how
        }

        override fun joinBy(join: Join) {
            this.join = join
        }

        override fun hasLeft() = isSilent

        override fun useVariation(level: Int?) {
            this.level = level
        }
    }

    @Test
    fun bgmChangesTheSongOnlyAfterItHasLeftAndGivesTheEditedSongBack() {
        val holder = holder()
        holder.connect(TILT, 0.123f)
        val edited = holder.patch
        val songs = holder.entries.take(3).map { it.id }
        val home = holder.currentId
        val sound = FakeBgm()
        val bgm = Bgm(holder, sound)
        bgm.start(BgmPlan(songs, minutes = 1, shuffles = false, variation = 1, join = Join.ECHO, picture = Picture.HORIZON, changesPicture = true))
        assertEquals(1, sound.level)
        assertEquals(Join.ECHO, sound.join)
        // 始める前の曲を消してから、次の曲を頭で始める。
        assertEquals(listOf(Leave.PASS), sound.asked)
        val first = songs[(songs.indexOf(home) + 1) % 3]
        assertEquals(first, holder.currentId)
        val stored = state.patch

        sound.asked.clear()
        bgm.tick(59_000)
        assertEquals(emptyList<Leave>(), sound.asked)
        bgm.tick(1_000)
        assertEquals(listOf(Leave.AT_LAP_END), sound.asked)
        bgm.tick(5_000)
        assertEquals(first, holder.currentId)
        assertEquals(Picture.HORIZON, bgm.picture)
        sound.isSilent = true
        bgm.tick(200)
        assertEquals(songs[(songs.indexOf(home) + 2) % 3], holder.currentId)
        assertEquals(Leave.STAY, sound.asked.last())
        assertFalse(bgm.picture == Picture.HORIZON)
        assertEquals(60_000, bgm.remainingMillis)
        assertOutputMatches(holder.patch)

        // 途中でアプリが終わっても、編集中の曲が残っている。
        assertEquals(stored, state.patch)
        assertEquals(home, state.entryId)

        bgm.stop()
        assertEquals(Leave.PASS, sound.asked.last())
        assertNull(sound.level)
        assertEquals(home, holder.currentId)
        assertEquals(edited, holder.patch)
        assertTrue(holder.isModified)
        assertOutputMatches(edited)
    }

    @Test
    fun bgmCanSkipWhileStoppedAndStaysWithOneSong() {
        val holder = holder()
        val songs = holder.entries.map { it.id }
        val sound = FakeBgm()
        val bgm = Bgm(holder, sound)
        bgm.start(BgmPlan(songs, minutes = 0, shuffles = true, variation = null))
        val first = holder.currentId
        bgm.tick(10_000_000)
        assertFalse(bgm.isChanging)
        bgm.skip(isSounding = false)
        assertFalse(first == holder.currentId)
        bgm.stop()
        assertEquals(first, holder.currentId)

        bgm.start(BgmPlan(listOf(songs[2]), minutes = 1, shuffles = true, variation = null, picture = Picture.KALEIDO))
        assertEquals(songs[2], holder.currentId)
        bgm.tick(60_000)
        assertFalse(bgm.isChanging)
        assertEquals(Picture.KALEIDO, bgm.picture)
        assertEquals(60_000, bgm.remainingMillis)
    }
}
