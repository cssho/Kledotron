package io.github.cssho.kledotron.patch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimbreTest {
    /** Rust 側の表と食い違うと、画面の値と実際の音が合わなくなる。 */
    @Test
    fun itemsMatchTheEngine() {
        val source = File("../rust/engine-core/src/patch.rs").readText()
        val names = mapOf(
            "PadSound" to "pad",
            "ArpSound" to "arp",
            "DrumSound" to "drums",
            "BassSound" to "bass",
            "SampleSound" to "samples",
            "Effects" to "effects",
        )
        val number = """(-?[\d._]+)"""
        val engine = Regex("""sound!\((\w+) \{(.*?)\n}\);""", RegexOption.DOT_MATCHES_ALL).findAll(source)
            .flatMap { block ->
            Regex("""^ {4}(\w+): $number, $number, $number;""", RegexOption.MULTILINE).findAll(block.groupValues[2]).map {
                val (id, default, min, max) = it.destructured
                listOf(names.getValue(block.groupValues[1]), id) + listOf(default, min, max).map { n -> n.replace("_", "").toFloat() }
            }
        }.toSet()
        // サンプルの 2 つは、同じ項目を持つ。
        assertEquals(TimbreItem.entries.count { it.part != TimbrePart.SAMPLE_2 }, engine.size)
        assertEquals(engine, TimbreItem.entries.map { listOf(it.part.id, it.id, it.default, it.min, it.max) }.toSet())
    }

    @Test
    fun sliderPositionsAndValuesAgree() {
        for (item in TimbreItem.entries) {
            val (low, high) = if (item.scale == TimbreScale.RESONANCE) item.max to item.min else item.min to item.max
            assertEquals(item.name, low, item.valueAt(0f), 0f)
            assertEquals(item.name, high, item.valueAt(1f), 0f)
            for (step in 0..20) {
                val position = step / 20f
                assertEquals(item.name, position, item.positionOf(item.valueAt(position)), 0.01f)
            }
            assertTrue(item.positionOf(item.default) in 0f..1f)
        }
    }
}
