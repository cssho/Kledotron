package io.github.cssho.kledotron.patch

import org.junit.Assert.assertEquals
import org.junit.Test

class ModulationTest {
    private val patch = Patch(
        name = "",
        sound = "",
        connections = mapOf(
            Route("a", Destination.PAD_PITCH) to 0.5f,
            Route("a", Destination.PAD_VOLUME) to -0.8f,
            Route("b", Destination.PAD_VOLUME) to 0.8f,
            Route("b", Destination.TEMPO) to 1f,
        ),
    )

    @Test
    fun aLinkShowsItsLargestMovement() {
        // 量がマイナスの送り先は、ソースと逆に動く。
        assertEquals(0.4f, patch.linkMovement("a", Section.PAD, -0.5f), 1e-6f)
        assertEquals(-0.8f, patch.linkMovement("a", Section.PAD, 1f), 1e-6f)
        assertEquals(0f, patch.linkMovement("a", Section.GLOBAL, 1f), 0f)
    }

    @Test
    fun opposingSourcesCancelLikeTheyDoInTheSound() {
        assertEquals(0.5f, patch.sectionLevel(Section.PAD) { 1f }, 1e-6f)
        assertEquals(1f, patch.sectionLevel(Section.GLOBAL) { 1f }, 0f)
        assertEquals(0f, patch.sectionLevel(Section.DRUMS) { 1f }, 0f)
    }
}
