package io.github.cssho.kledotron.show

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val TAU = (2 * PI).toFloat()
private const val RING_POINTS = 144
private const val RING_RADIUS = 0.19f
private const val STARS = 70
private const val KICK_TRAIL = 0.22f
private const val FRAME_SECONDS = 1f / 60

/** 中心の輪のまわりを、音の粒が回る。 */
class OrbitScene : Scene {
    private var centerX = 0f
    private var centerY = 0f

    override fun draw(light: Light, state: ShowState, stage: Stage) {
        centerX = stage.tiltSide * 0.06f
        centerY = 0.04f + stage.tiltForward * 0.05f
        stars(light, stage)
        currents(light, stage)
        kicks(light, state, stage)
        ring(light, state, stage)
        notes(light, state, stage)
        snares(light, state, stage)
        hats(light, state, stage)
        finger(light, state, stage)
    }

    /** 奥から手前へ、ゆっくり流れる点。環境が動くほど速く、明るい。 */
    private fun stars(light: Light, stage: Stage) {
        for (i in 0 until STARS) {
            val depth = (scatter(i, 0.754878f) + stage.flow * 0.03f).mod(1f)
            val angle = scatter(i, 0.569840f) * TAU
            val radius = 0.12f + depth * depth * 1.25f
            val strength = (0.1f + 0.5f * stage.environment) * depth
            light.dot(x(angle, radius), y(angle, radius), 0.0012f + 0.0016f * depth, Tint.Environment, strength)
        }
    }

    /** 外側を流れる弧。環境から来る信号を表す。 */
    private fun currents(light: Light, stage: Stage) {
        for (i in 0 until 5) {
            val radius = 0.62f + i * 0.085f
            val speed = (if (i % 2 == 0) 0.11f else -0.08f) * (1f + i * 0.2f)
            val start = stage.flow * speed + i * 1.9f
            val sweep = 0.5f + 1.3f * stage.environment
            arc(light, radius, start, sweep, 0.0016f, Tint.Environment, 0.12f + 0.5f * stage.environment)
            arc(light, radius, start + PI.toFloat(), sweep, 0.0016f, Tint.Environment, 0.12f + 0.5f * stage.environment)
        }
    }

    /** 和音の形をした輪。山の数が、一番低い音からの音程になる。 */
    private fun ring(light: Light, state: ShowState, stage: Stage) {
        var bump = 0f
        state.each(Voice.KICK, stage.nanos, 0.6f) { strike, age -> bump += strike.velocity * exp(-age * 9f) }
        val base = RING_RADIUS * (1f + 0.14f * bump.coerceAtMost(1f))
        val level = 0.12f + 0.88f * state.padLevel
        for (layer in 0 until 4) {
            val swing = stage.flow * 0.5f + layer * 0.5f
            val scale = 1f + (layer - 1) * 0.13f
            val turn = state.root / 12f * TAU + stage.flow * (0.12f - 0.05f * layer)
            val strength = level * if (layer == 1) 0.95f else 0.3f
            val tint = if (layer == 1) stage.tint.toward(Tint.White, 0.35f) else stage.tint.toward(stage.second, layer / 3f)
            var beforeX = 0f
            var beforeY = 0f
            for (i in 0..RING_POINTS) {
                val angle = i * TAU / RING_POINTS
                var swell = 0f
                for (interval in 3 until 12) {
                    swell += state.chord[interval] * cos(angle * interval + swing)
                }
                val radius = base * scale * (1f + swell * 0.075f * (0.4f + 0.6f * state.padLevel))
                val nowX = x(angle + turn, radius)
                val nowY = y(angle + turn, radius)
                if (i > 0) light.line(beforeX, beforeY, nowX, nowY, 0.0022f, tint, strength)
                beforeX = nowX
                beforeY = nowY
            }
        }
    }

    /** 鳴ったステップの向きに飛び出し、高い音ほど外側を回る。 */
    private fun notes(light: Light, state: ShowState, stage: Stage) =
        state.eachWithEchoes(Voice.ARPEGGIO, stage.nanos, 2.2f) { strike, age, strength ->
            val height = heightOf(strike)
            // 前のコマの位置とつないで、速く動いても点に分かれないようにする。
            val radius = radiusOf(height, age, stage)
            val angle = angleOf(strike, height, age, stage)
            val before = (age - FRAME_SECONDS).coerceAtLeast(0f)
            val fromRadius = radiusOf(height, before, stage)
            val fromAngle = angleOf(strike, height, before, stage)
            val fade = strength * (0.45f + 0.55f * strike.velocity) * (1f - age / 2.2f)
            val flash = exp(-age * 10f)
            val color = stage.tint.toward(stage.second, height)
            val tint = color.toward(Tint.White, 0.25f + 0.6f * flash)
            light.line(
                x(fromAngle, fromRadius), y(fromAngle, fromRadius), x(angle, radius), y(angle, radius),
                0.0022f + 0.0026f * strength + 0.006f * flash, tint, fade * (0.9f + 1.6f * flash),
            )
            // 飛び出した跡。
            if (age < 0.4f) {
                val spoke = fade * exp(-age * 9f)
                light.line(
                    x(angle, RING_RADIUS), y(angle, RING_RADIUS), x(angle, radius), y(angle, radius),
                    0.0016f, color, spoke * 0.2f, spoke * 1.2f,
                )
            }
        }

    private fun kicks(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.KICK, stage.nanos, 1.1f) { strike, age ->
            val radius = if (stage.isMoving) RING_RADIUS + 0.75f * (1f - exp(-age * 2.6f)) else 0.42f
            val strength = strike.velocity * exp(-age * 3.6f) * 0.8f
            circle(light, radius, 0.0026f, stage.tint, strength, KICK_TRAIL)
            circle(light, radius * 0.95f, 0.0016f, stage.second, strength * 0.4f, KICK_TRAIL)
        }

    private fun snares(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.SNARE, stage.nanos, 0.6f) { strike, age ->
            val moved = if (stage.isMoving) age else 0f
            val start = strike.seed * TAU + moved * 2f
            val strength = strike.velocity * exp(-age * 6f)
            val tint = stage.tint.toward(Tint.White, 0.6f)
            for (side in 0 until 2) {
                arc(light, 0.56f + moved * 0.12f, start + side * TAU / 2, 0.9f + moved, 0.003f, tint, strength)
            }
        }

    private fun hats(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.HAT, stage.nanos, 0.35f) { strike, age ->
            val moved = if (stage.isMoving) age else 0f
            val strength = strike.velocity * exp(-age * 11f) * 0.9f
            for (i in 0 until 4) {
                val angle = (strike.seed + scatter(i, 0.754878f)) * TAU
                val inner = 0.33f + 0.2f * scatter(i, strike.seed) + moved * 0.25f
                light.line(
                    x(angle, inner), y(angle, inner), x(angle, inner + 0.018f), y(angle, inner + 0.018f),
                    0.0014f, Tint.White, strength * 0.3f, strength,
                )
            }
        }

    /** 指の光。近くの音の粒を、線で引き寄せる。 */
    private fun finger(light: Light, state: ShowState, stage: Stage) {
        if (stage.touch <= 0f) return
        light.dot(stage.touchX, stage.touchY, 0.013f, Tint.User, stage.touch * 1.3f)
        for (i in 0 until 3) {
            val angle = stage.flow * 1.5f + i * TAU / 3
            val radius = 0.045f
            light.line(
                stage.touchX + cos(angle) * radius, stage.touchY + sin(angle) * radius,
                stage.touchX + cos(angle + 1.2f) * radius, stage.touchY + sin(angle + 1.2f) * radius,
                0.0018f, Tint.User, stage.touch * 0.7f,
            )
        }
        state.each(Voice.ARPEGGIO, stage.nanos, 0.5f) { strike, age ->
            val height = heightOf(strike)
            val radius = radiusOf(height, age, stage)
            val angle = angleOf(strike, height, age, stage)
            val strength = stage.touch * (1f - age / 0.5f) * 0.6f
            light.line(stage.touchX, stage.touchY, x(angle, radius), y(angle, radius), 0.0014f, Tint.User, strength, strength * 0.1f)
        }
    }

    /** 音の高さを 0〜1 にする。 */
    private fun heightOf(strike: Strike) = ((strike.note - 45) / 48f).coerceIn(0f, 1f)

    private fun radiusOf(height: Float, age: Float, stage: Stage): Float {
        val out = if (stage.isMoving) 1f - exp(-age * 14f) else 1f
        return RING_RADIUS + (0.08f + 0.25f * height) * out
    }

    /** 同じ高さの音が続いても重ならないように、音ごとに違う向きへ出す。高い音ほどゆっくり回る。 */
    private fun angleOf(strike: Strike, height: Float, age: Float, stage: Stage) =
        strike.seed * TAU - if (stage.isMoving) age * (0.95f - 0.45f * height) else 0f

    private fun circle(light: Light, radius: Float, width: Float, tint: Tint, strength: Float, trail: Float) =
        polyline(light, radius, 0f, TAU, 96, width, tint, strength, isTapered = false, trail)

    /** 両端が薄れる弧。 */
    private fun arc(light: Light, radius: Float, start: Float, sweep: Float, width: Float, tint: Tint, strength: Float) =
        polyline(light, radius, start, sweep, 20, width, tint, strength, isTapered = true)

    private fun polyline(
        light: Light,
        radius: Float,
        start: Float,
        sweep: Float,
        points: Int,
        width: Float,
        tint: Tint,
        strength: Float,
        isTapered: Boolean,
        trail: Float = 1f,
    ) {
        fun strengthAt(i: Int) = if (isTapered) strength * sin(PI.toFloat() * i / points) else strength
        for (i in 0 until points) {
            val a = start + sweep * i / points
            val b = start + sweep * (i + 1) / points
            light.line(x(a, radius), y(a, radius), x(b, radius), y(b, radius), width, tint, strengthAt(i), strengthAt(i + 1), trail)
        }
    }

    private fun x(angle: Float, radius: Float) = centerX + cos(angle) * radius

    private fun y(angle: Float, radius: Float) = centerY + sin(angle) * radius
}

/** [index] ごとに、0〜1 にむらなく散らばる値。 */
fun scatter(index: Int, step: Float) = (0.5f + index * step).mod(1f)
