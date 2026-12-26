package io.github.cssho.kledotron.record

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FADE = 100
private const val AFTER = 60

class LoopJointTest {
    /** [end] までの音を、ばらばらの長さで渡し、書かれた分をつなげる。左右には、違う音を入れる。 */
    private fun record(joint: LoopJoint, end: Int, sound: (Int) -> Int): List<Pair<Int, Int>> {
        val written = mutableListOf<Pair<Int, Int>>()
        var at = 0
        while (at < end) {
            val count = minOf(37, end - at)
            val block = ShortArray(count * 2) { sound(at + it / 2).let { s -> if (it % 2 == 0) s else -s / 2 }.toShort() }
            val dropped = joint.pass(block, 0, count, at.toLong(), end.toLong())
            for (i in dropped until count) written += block[i * 2].toInt() to block[i * 2 + 1].toInt()
            at += count
        }
        return written
    }

    @Test
    fun theEndRunsIntoTheBeginning() {
        // 1 周と割り切れない波。何もしなければ、継ぎ目に大きな段差ができる。
        val sound = { i: Int -> (10_000 * sin(i * 2 * PI / 173)).toInt() }
        val end = FADE + 1000
        val written = record(LoopJoint(FADE, AFTER, 0, 2), end, sound)
        assertEquals(1000, written.size)
        assertEquals(sound(FADE), written.first().first)
        val largestStep = 10_000 * 2 * PI / 173
        assertTrue(abs(sound(end - 1) - sound(FADE)) > largestStep * 3)
        assertTrue(abs(written.last().first - written.first().first) <= largestStep * 1.1)
        assertTrue(abs(written.last().second - written.first().second) <= largestStep * 1.1)
    }

    @Test
    fun theTailRepeatsTheBeginningAndTheMiddleIsUntouched() {
        val joint = LoopJoint(FADE, AFTER, 0, 2)
        val written = record(joint, FADE + 500) { it }
        assertEquals((FADE until FADE + 400).toList(), written.take(400).map { it.first })
        assertArrayEquals(IntArray(AFTER) { FADE + it }, IntArray(AFTER) { joint.tail[it * 2].toInt() })
    }

    @Test
    fun theLeadComesFromJustBeforeTheBeginning() {
        val written = record(LoopJoint(FADE, AFTER, 40, 2), FADE + 500) { it }
        assertEquals((FADE - 40 until FADE + 400).toList(), written.take(440).map { it.first })
    }
}
