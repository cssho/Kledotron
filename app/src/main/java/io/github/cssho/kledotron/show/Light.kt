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

    /** この後に足す線の、縁のにじみ(0〜1)。 */
    var softness = 0f

    fun clear() {
        count = 0
        softness = 0f
    }

    /**
     * @param width 太さの半分。
     * @param strength 始まりの明るさ。[endStrength] は終わりの明るさ。
     * @param trail 残像の濃さ(0〜1)。広い範囲を動く線は、薄くしないと面に見える。
     */
    fun line(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        width: Float,
        tint: Tint,
        strength: Float,
        endStrength: Float = strength,
        trail: Float = 1f,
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
        values[at++] = softness
        values[at++] = tint.red
        values[at++] = tint.green
        values[at++] = tint.blue
        values[at] = trail
        count++
    }

    fun dot(x: Float, y: Float, radius: Float, tint: Tint, strength: Float) = line(x, y, x, y, radius, tint, strength)

    fun flip(): FloatBuffer = buffer.apply {
        clear()
        put(values, 0, count * FLOATS)
        flip()
    }

    companion object {
        const val FLOATS = 12
        private const val FAINT = 0.004f
    }
}
