package io.github.cssho.kledotron.ui

import io.github.cssho.kledotron.patch.TimbreItem
import io.github.cssho.kledotron.patch.TimbrePart
import org.junit.Assert.assertEquals
import org.junit.Test

class TimbreGroupTest {
    /** 項目を足した時に、どの枠にも入れ忘れない。 */
    @Test
    fun everyItemBelongsToOneGroup() {
        for (part in TimbrePart.entries - TimbrePart.DRUMS - TimbrePart.EFFECTS) {
            val grouped = TimbreGroup.entries.flatMap { it.itemsOf(part) }
            // 逆再生はボタンで、使う範囲は波形で決める。
            val all = TimbreItem.entries.filter { it.part == part && it.id !in setOf("reverse", "start", "end") }
            assertEquals(part.name, all.sorted(), grouped.sorted())
        }
    }
}
