package io.github.cssho.kledotron.ui

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 線の上を流れる光の粒。[GlowCanvas] の `isLayered` を付けた所だけで使える。
 *
 * @param offset 線の始点から最初の粒までの距離(px)。
 * @param isDark 光の粒の代わりに、線の切れ目を流す。
 */
class Flow(val offset: Float, val gap: Float, val strength: Float, val isDark: Boolean = false)

/** 発光する図形を描く。`strength` は明るさ(0〜1)、`halo` は光の広がりの倍率。 */
interface GlowScope {
    val scope: DrawScope

    fun line(
        a: Offset,
        b: Offset,
        color: Color,
        strength: Float,
        width: Dp = 1.5.dp,
        flow: Flow? = null,
        halo: Float = 1f,
    )

    /** 描く場所いっぱいの、角の丸い枠。 */
    fun frame(corner: Dp, color: Color, strength: Float, width: Dp, halo: Float = 1f)

    /** 角度は度。3 時の方向が 0 で、時計回り。 */
    fun arc(center: Offset, radius: Float, start: Float, sweep: Float, color: Color, strength: Float, width: Dp = 2.5.dp)

    fun dot(center: Offset, radius: Float, color: Color, strength: Float = 1f)

    /** 光らない部分を描く。 */
    fun plain(draw: DrawScope.() -> Unit)
}

/**
 * 発光する線を描く場所。発光の方式の切り替えは、このファイルの外では気にしなくてよい。
 *
 * Android 13 以降はシェーダーで、線からの距離を使って光らせる。Android 12 では、
 * 太い線をぼかして細い線の下に敷く。
 *
 * @param changes [draw] の中で読む、変化する値を読む。Android 12 で、ぼかしの結果を更新するのに使う。
 * @param blurStrength Android 12 のぼかしの明るさ(0〜1)。太い線が近くに集まる所では、光が強くなりすぎるので下げる。
 * @param isLayered Android 12 で、ぼかさずに薄い太線を重ねて光らせる。毎フレーム動く広い範囲では、ぼかしが間に合わない。
 */
@Composable
fun GlowCanvas(
    changes: () -> Unit,
    modifier: Modifier = Modifier,
    blurStrength: Float = 1f,
    isLayered: Boolean = false,
    draw: GlowScope.() -> Unit,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Spacer(modifier.drawBehind { ShaderGlow(this).draw() })
    } else if (isLayered) {
        Spacer(modifier.drawBehind { LayeredGlow(this).draw() })
    } else {
        Box(modifier) {
            val refresh = remember { BlurRefresh() }
            Spacer(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        changes()
                        val radius = BlurRadius.toPx() * BLUR_SCALE
                        renderEffect = BlurEffect(radius + refresh.next(), radius, TileMode.Decal)
                        alpha = blurStrength
                        scaleX = 1 / BLUR_SCALE
                        scaleY = 1 / BLUR_SCALE
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .drawBehind { scale(BLUR_SCALE, Offset.Zero) { StrokeGlow(this, isBlurred = true).draw() } },
            )
            Spacer(Modifier.fillMaxSize().drawBehind { StrokeGlow(this, isBlurred = false).draw() })
        }
    }
}

/** 半分の解像度でぼかして、描画を軽くする。 */
private const val BLUR_SCALE = 0.5f
private val BlurRadius = 5.dp

/** Android 12 は、ぼかしの設定が同じだと中身が変わっても前の結果を使い回す。見えない差を毎回付ける。 */
private class BlurRefresh {
    private var isOdd = false

    fun next(): Float {
        isOdd = !isOdd
        return if (isOdd) 0.001f else 0f
    }
}

private open class StrokeGlow(override val scope: DrawScope, private val isBlurred: Boolean) : GlowScope {
    private fun DrawScope.widthOf(width: Dp) = width.toPx() * if (isBlurred) 3.5f else 1f

    override fun line(a: Offset, b: Offset, color: Color, strength: Float, width: Dp, flow: Flow?, halo: Float) =
        with(scope) {
            drawLine(color, a, b, widthOf(width), StrokeCap.Round, alpha = strength, blendMode = BlendMode.Lighten)
        }

    override fun frame(corner: Dp, color: Color, strength: Float, width: Dp, halo: Float) = with(scope) {
        drawRoundRect(color, cornerRadius = CornerRadius(corner.toPx()), style = Stroke(widthOf(width)), alpha = strength)
    }

    override fun arc(center: Offset, radius: Float, start: Float, sweep: Float, color: Color, strength: Float, width: Dp) =
        with(scope) {
            val stroke = Stroke(widthOf(width), cap = StrokeCap.Round)
            val corner = center - Offset(radius, radius)
            drawArc(color, start, sweep, useCenter = false, corner, Size(radius * 2, radius * 2), strength, stroke)
        }

    override fun dot(center: Offset, radius: Float, color: Color, strength: Float) =
        scope.drawCircle(color, if (isBlurred) radius * 1.5f else radius, center, strength)

    override fun plain(draw: DrawScope.() -> Unit) {
        if (!isBlurred) scope.draw()
    }
}

/** 線の下に、薄い太線を重ねて光に見せる。重い合成方法は使わない。 */
private class LayeredGlow(scope: DrawScope) : StrokeGlow(scope, isBlurred = false) {
    private fun haloWidth(i: Int, core: Float, halo: Float) = core * (1f + (HaloWidths[i] - 1f) * halo)

    override fun line(a: Offset, b: Offset, color: Color, strength: Float, width: Dp, flow: Flow?, halo: Float) =
        with(scope) {
            val core = width.toPx()
            for (i in HaloWidths.indices) {
                drawLine(color, a, b, haloWidth(i, core, halo), alpha = strength * HaloStrengths[i])
            }
            drawLine(color, a, b, core, StrokeCap.Round, alpha = strength)
            if (flow != null) drawFlow(a, b, color, core, flow)
        }

    private fun DrawScope.drawFlow(a: Offset, b: Offset, color: Color, core: Float, flow: Flow) {
        val length = (b - a).getDistance()
        if (length <= 0f) return
        val direction = (b - a) / length
        var at = flow.offset.mod(flow.gap)
        if (flow.isDark) {
            // 背景と同じ黒で切る。隣の線は切らない太さにする。
            val half = flow.gap * DARK_RATIO / 2
            at -= flow.gap
            while (at - half < length) {
                val from = (at - half).coerceIn(0f, length)
                val to = (at + half).coerceIn(0f, length)
                if (to > from) drawLine(Color.Black, a + direction * from, a + direction * to, core * 4f, alpha = 0.9f)
                at += flow.gap
            }
        } else {
            while (at < length) {
                val center = a + direction * at
                drawCircle(color, core * 3f, center, alpha = flow.strength * 0.25f)
                drawCircle(color, core * 1.3f, center, alpha = flow.strength)
                at += flow.gap
            }
        }
    }

    override fun frame(corner: Dp, color: Color, strength: Float, width: Dp, halo: Float) = with(scope) {
        val radius = CornerRadius(corner.toPx())
        val core = width.toPx()
        for (i in HaloWidths.indices) {
            val stroke = Stroke(haloWidth(i, core, halo))
            drawRoundRect(color, cornerRadius = radius, style = stroke, alpha = strength * HaloStrengths[i])
        }
        drawRoundRect(color, cornerRadius = radius, style = Stroke(core), alpha = strength)
    }
}

/** 線の切れ目が、間隔の中で占める割合。 */
private const val DARK_RATIO = 0.38f
private val HaloWidths = floatArrayOf(9f, 6f, 3.5f)
private val HaloStrengths = floatArrayOf(0.07f, 0.1f, 0.18f)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ShaderGlow(override val scope: DrawScope) : GlowScope {
    override fun line(a: Offset, b: Offset, color: Color, strength: Float, width: Dp, flow: Flow?, halo: Float) {
        val half = with(scope) { width.toPx() } / 2
        capsule(a, b, half, color, strength, flow, halo)
    }

    override fun frame(corner: Dp, color: Color, strength: Float, width: Dp, halo: Float) {
        val half = with(scope) { width.toPx() } / 2
        val haloPx = scope.haloPx() * halo
        val reach = half + haloPx * 6
        val size = scope.size
        with(Shaders.frame) {
            setFloatUniform("halfSize", size.width / 2, size.height / 2)
            setFloatUniform("corner", with(scope) { corner.toPx() })
            setFloatUniform("halfWidth", half)
            setFloatUniform("halo", haloPx)
            setFloatUniform("strength", strength)
            setColorUniform("color", color.toArgb())
        }
        fill(Shaders.frame, -reach, -reach, size.width + reach, size.height + reach)
    }

    override fun dot(center: Offset, radius: Float, color: Color, strength: Float) =
        capsule(center, center, radius, color, strength, flow = null, halo = 1f)

    private fun capsule(
        a: Offset,
        b: Offset,
        half: Float,
        color: Color,
        strength: Float,
        flow: Flow?,
        halo: Float,
    ) {
        val haloPx = scope.haloPx() * halo
        val reach = half + haloPx * 6
        with(Shaders.line) {
            setFloatUniform("a", a.x, a.y)
            setFloatUniform("b", b.x, b.y)
            setFloatUniform("halfWidth", half)
            setFloatUniform("halo", haloPx)
            setFloatUniform("strength", strength)
            setFloatUniform("flow", flow?.offset ?: 0f, flow?.gap ?: 1f, flow?.strength ?: 0f)
            setFloatUniform("isDark", if (flow?.isDark == true) 1f else 0f)
            setColorUniform("color", color.toArgb())
        }
        fill(Shaders.line, min(a.x, b.x) - reach, min(a.y, b.y) - reach, max(a.x, b.x) + reach, max(a.y, b.y) + reach)
    }

    override fun arc(
        center: Offset,
        radius: Float,
        start: Float,
        sweep: Float,
        color: Color,
        strength: Float,
        width: Dp,
    ) {
        val middle = (start + sweep / 2) * PI.toFloat() / 180
        val halfAngle = abs(sweep) / 2 * PI.toFloat() / 180
        val half = with(scope) { width.toPx() } / 2
        val reach = radius + half + scope.haloPx() * 6
        with(Shaders.arc) {
            setFloatUniform("center", center.x, center.y)
            setFloatUniform("radius", radius)
            setFloatUniform("middle", cos(middle), sin(middle))
            setFloatUniform("end", cos(halfAngle), sin(halfAngle))
            setFloatUniform("halfAngle", halfAngle)
            setFloatUniform("halfWidth", half)
            setFloatUniform("halo", scope.haloPx())
            setFloatUniform("strength", strength)
            setColorUniform("color", color.toArgb())
        }
        fill(Shaders.arc, center.x - reach, center.y - reach, center.x + reach, center.y + reach)
    }

    override fun plain(draw: DrawScope.() -> Unit) = scope.draw()

    private fun DrawScope.haloPx() = Halo.toPx()

    /** 設定した値は描いた時点で写し取られるので、シェーダーは 1 つを使い回せる。 */
    private fun fill(shader: RuntimeShader, left: Float, top: Float, right: Float, bottom: Float) {
        Shaders.paint.shader = shader
        scope.drawContext.canvas.nativeCanvas.drawRect(left, top, right, bottom, Shaders.paint)
    }
}

/** 光が弱まる速さ。この距離で約 4 割になる。 */
private val Halo = 2.5.dp

/** 描画はすべて画面のスレッドで行うので、共有してよい。 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Shaders {
    val paint = Paint().apply { blendMode = android.graphics.BlendMode.LIGHTEN }

    private const val COMMON = """
        uniform float halfWidth;
        uniform float halo;
        uniform float strength;
        layout(color) uniform half4 color;
        float glow(float dist) {
            float outside = max(dist - halfWidth, 0.0);
            float core = clamp(halfWidth - dist + 0.5, 0.0, 1.0);
            // 線のすぐ外の強い光と、広く薄い光を重ねる。
            float light = core + 0.55 * exp(-outside / halo) + 0.3 * exp(-outside / (halo * 3.0));
            return min(light, 1.0) * smoothstep(halo * 6.0, halo * 3.0, outside);
        }
    """

    val line = RuntimeShader(
        COMMON + """
        uniform float2 a;
        uniform float2 b;
        uniform float3 flow; // 最初の粒までの距離、間隔、粒の明るさ
        uniform float isDark; // 1 なら、粒の代わりに切れ目を流す
        half4 main(float2 p) {
            float len = length(b - a);
            float2 direction = len > 0.0 ? (b - a) / len : float2(1.0, 0.0);
            float along = dot(p - a, direction);
            float dist = length(p - a - direction * clamp(along, 0.0, len));
            float toDot = mod(along - flow.x, flow.y);
            toDot = min(toDot, flow.y - toDot);
            float light = glow(dist) * strength;
            if (isDark > 0.5) {
                float cut = flow.y * $DARK_RATIO / 2.0;
                float gap = 1.0 - smoothstep(cut * 0.7, cut * 1.3, toDot);
                // 広がった光まで切ると、はしごのように見える。芯の近くだけを切る。
                float near = 1.0 - smoothstep(halfWidth + halo * 0.4, halfWidth + halo * 1.4, dist);
                return color * half(min(light, 1.0) * (1.0 - 0.95 * gap * near));
            }
            float size = halfWidth * 3.0;
            float dots = flow.z * exp(-(toDot * toDot + dist * dist) / (size * size));
            return color * half(min(light + dots, 1.0));
        }
        """,
    )

    val frame = RuntimeShader(
        COMMON + """
        uniform float2 halfSize;
        uniform float corner;
        half4 main(float2 p) {
            float2 q = abs(p - halfSize) - halfSize + corner;
            float dist = abs(length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner);
            return color * half(glow(dist) * strength);
        }
        """,
    )

    val arc = RuntimeShader(
        COMMON + """
        uniform float2 center;
        uniform float radius;
        uniform float2 middle;
        uniform float2 end;
        uniform float halfAngle;
        half4 main(float2 p) {
            float2 q = p - center;
            float2 local = float2(dot(q, middle), abs(dot(q, float2(-middle.y, middle.x))));
            float dist = atan(local.y, local.x) < halfAngle ? abs(length(q) - radius) : length(local - end * radius);
            return color * half(glow(dist) * strength);
        }
        """,
    )
}
