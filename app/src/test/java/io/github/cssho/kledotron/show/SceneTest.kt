package io.github.cssho.kledotron.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECOND = 1_000_000_000L
private const val CAPACITY = 6000

class SceneTest {
    private val light = Light(CAPACITY)

    /** 音とソースを全部動かした、一番にぎやかな場面。 */
    private fun busyStage() = Stage().apply {
        flow.advance(40f)
        warp.advance(60f)
        warpSpeed = 8f
        senses = 11
        senseValues.fill(1f)
        senseStirs.fill(1f)
        environment = 1f
        tiltSide = 1f
        tiltForward = -1f
        shake = 1f
        touch = 1f
        touchX = 0.2f
        touchY = 0.3f
        rain = 1f
        rainForce = 1f
        texture = Texture(tail = 1f, softness = 1f)
        tint = Tint(1f, 0.2f, 0.7f)
        second = Tint(0.6f, 0.3f, 1f)
    }

    /** 1 秒に 8 個の粒と、4 拍の打楽器。 */
    private fun busyState() = ShowState().apply {
        echo = Echo(0.3f, 0.5f, 0.6f)
        for (note in listOf(48, 52, 55, 59)) onNote(0, note(0x90, note))
        for (i in 0 until 40) {
            val nanos = i * SECOND / 8
            onNote(nanos, note(0x91, 60 + i % 24))
            onNote(nanos, note(0x99, listOf(36, 42, 38, 42)[i % 4]))
        }
        for (i in 0..50) advance(i * SECOND / 10)
    }

    private fun note(status: Int, note: Int) = status or (note shl 8) or (110 shl 16)

    private fun draw(scene: Scene, state: ShowState, stage: Stage): FloatArray {
        light.clear()
        scene.draw(light, state, stage)
        return FloatArray(light.count * Light.FLOATS).also { light.flip().get(it) }
    }

    /** ループの録画の終わりは、始まりと同じ絵になる。 */
    @Test
    fun everyPictureReturnsAfterOneRound() {
        for (picture in Picture.entries) {
            for (length in listOf(5.05f, 20.87f)) {
                val scene = picture.open()
                val state = busyState()
                val stage = busyStage().apply {
                    nanos = 5 * SECOND
                    shake = 0f
                    share = 0f
                    texture = Texture(softness = 1f, calm = 0.6f)
                    flow.startLoop(length)
                    warp.startLoop(length)
                }
                val (start, end) = listOf(0.3f, 1.3f).map { progress ->
                    stage.flow.moveLoop(progress)
                    stage.warp.moveLoop(progress)
                    draw(scene, state, stage)
                }
                assertEquals("$picture $length", start.size, end.size)
                for (i in start.indices) assertEquals("$picture $length: $i", start[i], end[i], 0.003f)
            }
        }
    }

    @Test
    fun theBusiestMomentFitsAndIsFinite() {
        for (picture in Picture.entries) {
            val stage = busyStage().apply { nanos = 5 * SECOND }
            val values = draw(picture.open(), busyState(), stage)
            assertTrue("$picture ${light.count}", light.count in 500 until CAPACITY)
            assertTrue("$picture", values.all { it.isFinite() })
        }
    }

    @Test
    fun soundsAndTouchChangeEveryPicture() {
        for (picture in Picture.entries) {
            val quiet = draw(picture.open(), ShowState(), Stage())
            val touched = draw(picture.open(), ShowState(), Stage().apply { touch = 1f })
            val played = draw(picture.open(), busyState(), Stage().apply { nanos = 5 * SECOND })
            assertNotEquals("$picture", quiet.toList(), touched.toList())
            assertNotEquals("$picture", quiet.toList(), played.toList())
        }
    }

    /** 端末の設定で動きを切っている時は、音の光も含めて、線の場所が変わらない。 */
    @Test
    fun nothingMovesWhenMotionIsOff() {
        for (picture in Picture.entries) {
            val scene = picture.open()
            val state = ShowState().apply { for (n in listOf(36, 38, 42)) onNote(0, note(0x99, n)) }
            val places = listOf(SECOND / 20, SECOND / 10).map { time ->
                val values = draw(scene, state, Stage().apply { isMoving = false; nanos = time })
                values.toList().chunked(Light.FLOATS).map { it.take(4) }.toSet()
            }
            assertEquals("$picture", places[0], places[1])
        }
    }

    @Test
    fun picturesComeAround() = assertEquals(Picture.ORBIT, Picture.ORBIT.next.next.next)
}
