package io.github.cssho.kledotron.patch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PatchTest {
    private val tiltToBrightness = Route("tilt_side", Destination.BRIGHTNESS)
    private val known = setOf("tilt_side", "touch_x", "touch_y", "shake")

    @Test
    fun connectChangeAndDisconnect() {
        val connected = Patch().with(tiltToBrightness, 0.5f).with(Route("tilt_side", Destination.TEMPO), 0.2f)
        assertEquals(2, connected.countFrom("tilt_side"))
        // 同じ組をもう一度つなぐと、増えずに量が変わる。
        val changed = connected.with(tiltToBrightness, -3f)
        assertEquals(2, changed.countFrom("tilt_side"))
        assertEquals(-1f, changed.connections[tiltToBrightness])
        assertEquals(1, changed.without(tiltToBrightness).countFrom("tilt_side"))
    }

    @Test
    fun savedPatchComesBackUnchanged() {
        for (patch in listOf(Patch(), Patch.INITIAL, Patch.INITIAL.with(tiltToBrightness, -0.35f))) {
            assertEquals(patch, patchFromJson(patch.toJson(), known))
        }
    }

    @Test
    fun unknownItemsAreSkipped() {
        val json = """{"version":1,"connections":[
            {"source":"tilt_side","destination":"brightness","amount":0.5},
            {"source":"future","destination":"pitch","amount":0.5},
            {"source":"shake","destination":"future","amount":0.5}]}"""
        assertEquals(Patch(mapOf(tiltToBrightness to 0.5f)), patchFromJson(json, known))
    }

    @Test
    fun brokenDataIsRejected() {
        for (json in listOf("", "{", "[]", """{"connections":[{"source":"shake"}]}""")) {
            assertNull(json, patchFromJson(json, known))
        }
    }
}
