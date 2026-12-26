package io.github.cssho.kledotron.show

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAU = (2 * PI).toFloat()
private const val RING_POINTS = 144
private const val RING_RADIUS = 0.19f
private const val STARS = 130
private const val RAYS = 96
private const val CROWN_BARS = 72
private const val CROWN_RADIUS = 0.45f
private const val SPARKS = 48
private const val RIPPLE_POINTS = 20
private const val KICK_TRAIL = 0.22f
/** 一番傾けた時の、盤の角度(ラジアン)。 */
private const val MOST_TILT = 0.8f
private const val FRAME_SECONDS = 1f / 60

/** 中心の輪のまわりを、音の粒が回る。 */
class OrbitScene : Scene {
    private var centerX = 0f
    private var centerY = 0f
    private var zoom = 1f
    private var turn = 0f
    private var sideSin = 0f
    private var sideCos = 1f
    private var forwardSin = 0f
    private var forwardCos = 1f
    private var bump = 0f

    override fun draw(light: Light, state: ShowState, stage: Stage) {
        look(state, stage)
        stars(light, stage)
        currents(light, stage)
        crown(light, stage)
        light.softness = 1f
        ripples(light, stage)
        light.softness = 0.7f * stage.texture.softness
        rays(light, state, stage)
        kicks(light, state, stage)
        ring(light, state, stage)
        notes(light, state, stage)
        snares(light, state, stage)
        hats(light, state, stage)
        light.softness = 0f
        sparks(light, stage)
        finger(light, state, stage)
    }

    /** 端末の傾きで盤を立体的に傾け、手を近づけると引き寄せ、キックでわずかにふくらませる。 */
    private fun look(state: ShowState, stage: Stage) {
        bump = 0f
        state.each(Voice.KICK, stage.nanos, 0.6f) { strike, age -> bump += strike.velocity * exp(-age * 9f) }
        bump = bump.coerceAtMost(1f)
        centerX = stage.tiltSide * 0.08f
        centerY = 0.04f + stage.tiltForward * 0.07f
        zoom = (1f + if (stage.isMoving) 0.035f * bump else 0f) * (1f - 0.3f * stage.near)
        turn = stage.turn
        sideSin = sin(stage.tiltSide * MOST_TILT)
        sideCos = cos(stage.tiltSide * MOST_TILT)
        forwardSin = sin(stage.tiltForward * MOST_TILT)
        forwardCos = cos(stage.tiltForward * MOST_TILT)
    }

    /** 奥から手前へ流れる点。端末が忙しいほど速く、長い筋になる。 */
    private fun stars(light: Light, stage: Stage) {
        for (i in 0 until STARS) {
            val depth = (scatter(i, 0.754878f) + stage.warp * 0.03f).mod(1f)
            val angle = scatter(i, 0.569840f) * TAU
            val radius = 0.12f + depth * depth * 1.25f
            val strength = (0.1f + 0.5f * stage.environment) * depth
            val tail = (radius - 0.02f * (stage.warpSpeed - 1f) * depth).coerceAtLeast(0f)
            light.line(
                x(angle, tail), y(angle, tail), x(angle, radius), y(angle, radius),
                0.0012f + 0.0018f * depth, Tint.Environment, strength * 0.2f, strength * 1.3f, trail = 0.3f,
            )
        }
    }

    /** 外側を流れる弧。環境から来る信号を表す。 */
    private fun currents(light: Light, stage: Stage) {
        for (i in 0 until 5) {
            val radius = 0.62f + i * 0.085f
            val speed = (if (i % 2 == 0) 0.11f else -0.08f) * (1f + i * 0.2f)
            val start = stage.flow * speed + i * 1.9f
            val sweep = 0.5f + 1.3f * stage.environment
            val strength = 0.15f + 0.6f * stage.environment
            for (side in 0 until 2) {
                arc(light, radius, start + side * PI.toFloat(), sweep, 0.002f, Tint.Environment, strength, trail = 0.12f)
            }
        }
    }

    /** 環境のソース 1 つずつが、輪を囲む山になる。値で伸び、変わった瞬間に外へ光を放つ。左右は対称。 */
    private fun crown(light: Light, stage: Stage) {
        if (stage.senses == 0) return
        val width = PI.toFloat() / stage.senses
        for (i in 0 until CROWN_BARS) {
            val place = (i + 0.5f) / CROWN_BARS * PI.toFloat()
            var height = 0f
            var stir = 0f
            for (s in 0 until stage.senses) {
                val away = (place - (s + 0.5f) * width) / (width * 0.42f)
                val share = exp(-away * away)
                height += stage.senseValues[s] * share
                stir += stage.senseStirs[s] * share
            }
            val ripple = 0.75f + 0.25f * sin(stage.flow * 2.2f + i * 0.9f)
            val outer = CROWN_RADIUS + 0.012f + (0.13f * height + 0.16f * stir) * ripple
            val strength = (0.22f + 0.6f * height + 1.1f * stir).coerceAtMost(1.6f)
            val tint = Tint.Environment.toward(Tint.White, 0.5f * stir.coerceAtMost(1f))
            for (side in -1..1 step 2) {
                val angle = PI.toFloat() / 2 + side * place
                light.line(
                    x(angle, CROWN_RADIUS), y(angle, CROWN_RADIUS), x(angle, outer), y(angle, outer),
                    0.0024f, tint, strength, strength * 0.35f, trail = 0.5f,
                )
            }
        }
    }

    /** 雨の音があるパッチで、盤のあちこちに浮かんで消える淡い輪。 */
    private fun ripples(light: Light, stage: Stage) = drops(stage) { place, other, age, strength ->
        val angle = place * TAU
        val away = 0.25f + 0.6f * other
        val across = cos(angle + turn) * away
        val up = sin(angle + turn) * away
        val radius = 0.01f + (0.09f + 0.07f * scatter((place * 97).toInt(), 0.618034f)) * sqrt(age)
        val tint = stage.tint.toward(stage.second, other).toward(Tint.White, 0.25f)
        var beforeX = 0f
        var beforeY = 0f
        for (i in 0..RIPPLE_POINTS) {
            val around = i * TAU / RIPPLE_POINTS
            val nowX = xAt(across + cos(around) * radius, up + sin(around) * radius)
            val nowY = yAt(across + cos(around) * radius, up + sin(around) * radius)
            if (i > 0) light.line(beforeX, beforeY, nowX, nowY, 0.0045f, tint, strength * 0.42f, trail = 0.25f)
            beforeX = nowX
            beforeY = nowY
        }
    }

    /** 輪から外へ伸びる光線。和音の形に合わせて長さが変わり、キックで伸びる。 */
    private fun rays(light: Light, state: ShowState, stage: Stage) {
        val level = state.padLevel * (0.8f + 0.4f * stage.padBrightness) + 0.5f * bump
        if (level <= 0.01f) return
        val slow = state.root / 12f * TAU + stage.flow * 0.07f
        for (i in 0 until RAYS) {
            val angle = i * TAU / RAYS
            var swell = 0f
            for (interval in 3 until 12) swell += state.chord[interval] * cos(angle * interval + stage.flow * 0.5f)
            val length = (0.1f + 0.05f * swell + 0.1f * bump) * (0.6f + 0.8f * scatter(i, 0.618034f)) * level
            val inner = RING_RADIUS * 1.12f
            light.line(
                x(angle + slow, inner), y(angle + slow, inner), x(angle + slow, inner + length), y(angle + slow, inner + length),
                0.0027f * thickness(stage), stage.tint.toward(stage.second, scatter(i, 0.754878f)), 0.55f * level, 0f, trail = 0.6f,
            )
        }
    }

    /** 端末を振ると、輪から指の色の火花が飛び散る。 */
    private fun sparks(light: Light, stage: Stage) {
        if (stage.shake < 0.05f) return
        for (i in 0 until SPARKS) {
            val phase = (stage.flow * 1.5f + scatter(i, 0.754878f)).mod(1f)
            val angle = scatter(i, 0.569840f) * TAU + phase * 0.5f
            val radius = RING_RADIUS + (0.25f + 0.45f * scatter(i, 0.618034f)) * phase
            val strength = stage.shake * (1f - phase) * 1.3f
            light.line(
                x(angle, radius), y(angle, radius), x(angle, radius + 0.03f), y(angle, radius + 0.03f),
                0.0024f, Tint.User, strength * 0.3f, strength,
            )
        }
    }

    /** 和音の形をした輪。山の数が、一番低い音からの音程になる。 */
    private fun ring(light: Light, state: ShowState, stage: Stage) {
        // ゆるやかな曲ほど、大きくゆっくり息をする。
        val calm = stage.texture.calm
        val breath = 0.07f * calm * sin(stage.flow * 0.9f)
        val base = RING_RADIUS * (1f + 0.14f * bump + breath)
        val speed = 0.9f - 0.65f * calm
        val level = (0.12f + 0.88f * state.padLevel) * (1f + 0.4f * stage.padBrightness)
        val width = 0.0042f * thickness(stage) * (1f + 0.6f * stage.padBrightness)
        for (layer in 0 until 4) {
            val swing = stage.flow * speed + layer * 0.5f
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
                val tremble = 0.07f * stage.shake * sin(angle * 17 + stage.flow * 40f)
                val radius = base * scale * (1f + swell * 0.085f * (0.4f + 0.6f * state.padLevel) + tremble)
                val nowX = x(angle + turn, radius)
                val nowY = y(angle + turn, radius)
                if (i > 0) light.line(beforeX, beforeY, nowX, nowY, width, tint, strength)
                beforeX = nowX
                beforeY = nowY
            }
        }
    }

    /** 鳴ったステップの向きに飛び出し、高い音ほど外側を回る。 */
    private fun notes(light: Light, state: ShowState, stage: Stage) =
        state.eachWithEchoes(Voice.ARPEGGIO, stage.nanos, lifeOf(stage)) { strike, age, strength ->
            val height = heightOf(strike)
            // 前のコマの位置とつないで、速く動いても点に分かれないようにする。
            val radius = radiusOf(height, age, stage)
            val angle = angleOf(strike, height, age, stage)
            val before = (age - FRAME_SECONDS).coerceAtLeast(0f)
            val fromRadius = radiusOf(height, before, stage)
            val fromAngle = angleOf(strike, height, before, stage)
            val fade = strength * (0.45f + 0.55f * strike.velocity) * (1f - age / lifeOf(stage))
            val flash = exp(-age * 10f)
            val color = stage.tint.toward(stage.second, height)
            val tint = color.toward(Tint.White, 0.25f + 0.6f * flash)
            light.line(
                x(fromAngle, fromRadius), y(fromAngle, fromRadius), x(angle, radius), y(angle, radius),
                (0.0026f + 0.0034f * strength + 0.008f * flash) * (1f + 0.5f * stage.arpBrightness) * (0.8f + 0.5f * stage.texture.softness),
                tint, fade * (1.1f + 1.8f * flash),
            )
            // 鳴った所から散る火花。くり返しの薄い音には付けず、柔らかい音ほど弱くする。
            if (age < 0.45f && strength > 0.6f) burst(light, angle, radius, age, strike.seed, color, fade * (1f - 0.8f * stage.texture.softness), stage)
            // 飛び出した跡。
            if (age < 0.4f) {
                val spoke = fade * exp(-age * 9f)
                light.line(
                    x(angle, RING_RADIUS), y(angle, RING_RADIUS), x(angle, radius), y(angle, radius),
                    0.0016f, color, spoke * 0.2f, spoke * 1.2f,
                )
            }
        }

    private fun burst(
        light: Light,
        angle: Float,
        radius: Float,
        age: Float,
        seed: Float,
        tint: Tint,
        strength: Float,
        stage: Stage,
    ) {
        val out = if (stage.isMoving) 0.12f * (1f - exp(-age * 8f)) else 0.04f
        val fromX = x(angle, radius)
        val fromY = y(angle, radius)
        for (i in 0 until 7) {
            val way = (i + seed) * TAU / 7
            val reach = out * (0.5f + 0.5f * scatter(i, 0.754878f))
            light.dot(fromX + cos(way) * reach, fromY + sin(way) * reach, 0.0022f, tint, strength * exp(-age * 7f) * 1.5f)
        }
    }

    private fun kicks(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.KICK, stage.nanos, 1.1f) { strike, age ->
            val radius = if (stage.isMoving) RING_RADIUS + 0.75f * (1f - exp(-age * 2.6f)) else 0.42f
            val strength = strike.velocity * exp(-age * 3.2f) * 1.1f
            circle(light, radius, 0.0036f, stage.tint, strength, KICK_TRAIL)
            circle(light, radius * 0.95f, 0.0016f, stage.second, strength * 0.4f, KICK_TRAIL)
        }

    private fun snares(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.SNARE, stage.nanos, 0.6f) { strike, age ->
            val moved = if (stage.isMoving) age else 0f
            val start = strike.seed * TAU + moved * 2f
            val strength = strike.velocity * exp(-age * 6f)
            val tint = stage.tint.toward(Tint.White, 0.6f)
            for (side in 0 until 2) {
                for (layer in 0 until 3) {
                    val radius = 0.5f + layer * 0.035f + moved * (0.12f + 0.1f * layer)
                    arc(light, radius, start + side * TAU / 2 - layer * 0.12f, 1f + moved, 0.0034f, tint, strength * (1f - 0.28f * layer))
                }
            }
        }

    private fun hats(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.HAT, stage.nanos, 0.35f) { strike, age ->
            val moved = if (stage.isMoving) age else 0f
            val strength = strike.velocity * exp(-age * 11f) * 1.2f
            for (i in 0 until 8) {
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

    /** 粒が残る長さ(秒)。 */
    private fun lifeOf(stage: Stage) = 0.7f + 2.5f * stage.texture.tail

    /** 線の太さの割合。明るいパッドほど太い。 */
    private fun thickness(stage: Stage) = 0.45f + 0.65f * stage.texture.weight

    /** 音の高さを 0〜1 にする。 */
    private fun heightOf(strike: Strike) = ((strike.note - 45) / 48f).coerceIn(0f, 1f)

    private fun radiusOf(height: Float, age: Float, stage: Stage): Float {
        val out = if (stage.isMoving) 1f - exp(-age * 14f) else 1f
        return RING_RADIUS + (0.08f + 0.25f * height) * out
    }

    /** 同じ高さの音が続いても重ならないように、音ごとに違う向きへ出す。高い音ほどゆっくり回る。 */
    private fun angleOf(strike: Strike, height: Float, age: Float, stage: Stage) =
        strike.seed * TAU - if (stage.isMoving) age * (0.95f - 0.45f * height) * (1.3f - 0.6f * stage.texture.calm) else 0f

    private fun circle(light: Light, radius: Float, width: Float, tint: Tint, strength: Float, trail: Float) =
        polyline(light, radius, 0f, TAU, 96, width, tint, strength, isTapered = false, trail)

    /** 両端が薄れる弧。 */
    private fun arc(
        light: Light,
        radius: Float,
        start: Float,
        sweep: Float,
        width: Float,
        tint: Tint,
        strength: Float,
        trail: Float = 1f,
    ) = polyline(light, radius, start, sweep, 20, width, tint, strength, isTapered = true, trail)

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

    private fun x(angle: Float, radius: Float) = xAt(cos(angle + turn) * radius, sin(angle + turn) * radius)

    private fun y(angle: Float, radius: Float) = yAt(cos(angle + turn) * radius, sin(angle + turn) * radius)

    /** 盤の上の位置([across]、[up])が、画面で見える位置。 */
    private fun xAt(across: Float, up: Float) = centerX + across * zoom * sideCos * nearness(across * zoom, up * zoom)

    private fun yAt(across: Float, up: Float) = centerY + up * zoom * forwardCos * nearness(across * zoom, up * zoom)

    /** 傾けた盤の、手前にある所を大きく、奥にある所を小さくする。 */
    private fun nearness(across: Float, up: Float) =
        1f / (1f + 0.8f * (across * sideSin + up * forwardSin)).coerceAtLeast(0.4f)
}

/** [index] ごとに、0〜1 にむらなく散らばる値。 */
fun scatter(index: Int, step: Float) = (0.5f + index * step).mod(1f)
