package io.github.cssho.kledotron.show

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** 画面の高さの半分を 1 とした、横幅の半分。 */
const val HALF_WIDTH = 9f / 16f

/** 光の色。明るさは 1 を超えてもよく、超えた分は白く飛ぶ。 */
class Tint(val red: Float, val green: Float, val blue: Float) {
    fun toward(other: Tint, amount: Float) = Tint(
        red + (other.red - red) * amount,
        green + (other.green - green) * amount,
        blue + (other.blue - blue) * amount,
    )

    companion object {
        val White = Tint(1f, 1f, 1f)
        /** 環境から来る信号。 */
        val Environment = Tint(0f, 0.78f, 1f)
        /** ユーザーの指。 */
        val User = Tint(1f, 0.42f, 0f)
    }
}

/**
 * 1 フレーム分の光る線をためる。位置は、画面の中心が 0、上が +1、右が +[HALF_WIDTH]。
 *
 * 点は、始まりと終わりが同じ線として足す。
 */
class Light(private val capacity: Int) {
    private val values = FloatArray(capacity * FLOATS)
    val buffer: FloatBuffer =
        ByteBuffer.allocateDirect(values.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()
    var count = 0
        private set

    fun clear() {
        count = 0
    }

    /** [strength] と [endStrength] は、始まりと終わりの明るさ。[width] は太さの半分。 */
    fun line(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        width: Float,
        tint: Tint,
        strength: Float,
        endStrength: Float = strength,
    ) {
        if (count == capacity || strength < FAINT && endStrength < FAINT) return
        var at = count * FLOATS
        values[at++] = ax
        values[at++] = ay
        values[at++] = bx
        values[at++] = by
        values[at++] = width
        values[at++] = strength
        values[at++] = endStrength
        values[at++] = tint.red
        values[at++] = tint.green
        values[at] = tint.blue
        count++
    }

    fun dot(x: Float, y: Float, radius: Float, tint: Tint, strength: Float) = line(x, y, x, y, radius, tint, strength)

    fun flip(): FloatBuffer = buffer.apply {
        clear()
        put(values, 0, count * FLOATS)
        flip()
    }

    companion object {
        const val FLOATS = 10
        private const val FAINT = 0.004f
    }
}
