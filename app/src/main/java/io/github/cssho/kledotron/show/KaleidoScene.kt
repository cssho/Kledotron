package io.github.cssho.kledotron.show

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val FOLDS = 6
/** 鏡と鏡の間の角度。この中に描いたものが、全体に写る。 */
private const val WEDGE = (PI / FOLDS).toFloat()
private const val PETALS = 6
private const val PETAL_POINTS = 12
private const val RIM_BARS = 14
private const val RIM = 0.47f
private const val STARS = 9
private const val SPARKS = 5
private const val RIPPLE_POINTS = 10

/** 鏡に写って、中心のまわりに対称に広がる模様。 */
class KaleidoScene : Scene {
    private var centerX = 0f
    private var centerY = 0f
    private var zoom = 1f
    private var bump = 0f
    /** 模様全体の向き。環境が動くほど速く回る。 */
    private var rotation = 0f
    private var lastFlow = Float.NaN
    /** 環境の値で速まった分の回転。1 枚分回ると、同じ絵になる。 */
    private val sensed = Wander(TAU / FOLDS)

    private val foldCos = FloatArray(FOLDS)
    private val foldSin = FloatArray(FOLDS)
    private val rimValues = FloatArray(RIM_BARS)
    private val rimStirs = FloatArray(RIM_BARS)

    override fun draw(light: Light, state: ShowState, stage: Stage) {
        stage.trailSwirl = 1f
        stage.trailSpread = 0.2f
        look(state, stage)
        stars(light, stage)
        rim(light, stage)
        light.softness = 1f
        ripples(light, stage)
        light.softness = 0.7f * stage.texture.softness
        petals(light, state, stage)
        kicks(light, state, stage)
        notes(light, state, stage)
        light.softness = 0f
        basses(light, state, stage)
        snares(light, state, stage)
        hats(light, state, stage)
        sparks(light, stage)
        finger(light, stage)
    }

    private fun look(state: ShowState, stage: Stage) {
        bump = bumpOf(state, stage)
        centerX = stage.tiltSide * 0.2f
        centerY = 0.04f + stage.tiltForward * 0.24f
        val swell = if (stage.isMoving) 0.11f * bump else 0f
        val breath = 0.04f * stage.texture.calm * sin(stage.flow.angle(0.9f))
        zoom = (1f + swell + breath) * (1f - 0.35f * stage.near)
        val passed = if (lastFlow.isNaN()) 0f else (stage.flow.now - lastFlow).coerceIn(0f, 0.1f)
        lastFlow = stage.flow.now
        sensed.advance(passed * 0.4f * stage.environment, stage.share)
        rotation = stage.flow.angle(0.05f) + sensed.angle
        for (i in 0 until FOLDS) {
            val angle = i * TAU / FOLDS + rotation + stage.turn + PI.toFloat() / 2
            foldCos[i] = cos(angle)
            foldSin[i] = sin(angle)
        }
    }

    private fun stars(light: Light, stage: Stage) {
        for (i in 0 until STARS) {
            val depth = (scatter(i, 0.754878f) + stage.warp.cycles(0.03f)).mod(1f)
            val radius = 0.1f + depth * depth * 1.2f
            val tail = (radius - 0.02f * (stage.warpSpeed - 1f) * depth).coerceAtLeast(0.02f)
            val angle = scatter(i, 0.569840f) * WEDGE
            val strength = (0.1f + 0.5f * stage.environment) * depth
            fold(light, tail, angle, radius, angle, 0.0012f + 0.0016f * depth, Tint.Environment, strength * 0.2f, strength * 1.3f, 0.3f)
        }
    }

    /** 環境のソースが、外周の線になる。値で伸び、変わった瞬間に光る。 */
    private fun rim(light: Light, stage: Stage) {
        if (stage.senses == 0) return
        sensesInto(stage, rimValues, rimStirs)
        for (i in 0 until RIM_BARS) {
            val angle = (i + 0.5f) / RIM_BARS * WEDGE
            // 6 つの角がある形に沿わせる。
            val inner = RIM * cos(WEDGE / 2) / cos(angle - WEDGE / 2)
            val stir = rimStirs[i]
            val outer = inner + 0.012f + 0.15f * rimValues[i] + 0.18f * stir
            val strength = (0.2f + 0.6f * rimValues[i] + 1.1f * stir).coerceAtMost(1.6f)
            val tint = Tint.Environment.toward(Tint.White, 0.5f * stir.coerceAtMost(1f))
            fold(light, inner, angle, outer, angle, 0.0022f, tint, strength, strength * 0.3f, 0.5f)
        }
    }

    /** 中心から広がる花びら。鳴っている音の組み合わせで、開き方が変わる。 */
    private fun petals(light: Light, state: ShowState, stage: Stage) {
        val pace = 0.8f - 0.55f * stage.texture.calm
        val sway = stage.flow.angle(pace)
        val opening = stage.flow.angle(pace * 0.7f)
        val level = (0.12f + 0.88f * state.padLevel) * (1f + 0.35f * stage.padBrightness)
        val width = 0.0036f * thickness(stage) * (1f + 0.6f * stage.padBrightness)
        for (petal in 0 until PETALS) {
            // 半音 2 つずつをまとめて、1 枚の花びらにする。
            val sounding = min(state.chord[petal * 2] + state.chord[petal * 2 + 1], 1f)
            val length = 0.13f + 0.075f * petal + 0.08f * sounding * state.padLevel + 0.012f * sin(sway + petal * 1.3f)
            val spread = WEDGE * (0.35f + 0.55f * sounding + 0.1f * sin(opening + petal))
            // 1 枚おきに、花びらの向きを鏡の反対側にする。
            val axis = if (petal % 2 == 0) 0f else WEDGE
            val lean = if (petal % 2 == 0) 1f else -1f
            val color = stage.tint.toward(stage.second, petal / (PETALS - 1f))
            val tint = color.toward(Tint.White, 0.08f * sounding)
            val strength = level * (0.14f + 0.46f * sounding)
            var beforeRadius = 0.03f
            var beforeAngle = axis
            for (i in 1..PETAL_POINTS) {
                val t = i / PETAL_POINTS.toFloat()
                val radius = 0.03f + (length - 0.03f) * t
                val angle = axis + lean * spread * sin(t * PI.toFloat()) * (1f - 0.35f * t)
                fold(light, beforeRadius, beforeAngle, radius, angle, width, tint, strength, strength, 0.45f)
                beforeRadius = radius
                beforeAngle = angle
            }
        }
    }

    /** 対称に伸びる線。高い音ほど外側に出る。 */
    private fun notes(light: Light, state: ShowState, stage: Stage) {
        val life = lifeOf(stage)
        state.eachWithEchoes(Voice.ARPEGGIO, stage.nanos, life) { strike, age, strength ->
            val height = heightOf(strike)
            val moved = if (stage.isMoving) age else 0f
            val grown = if (stage.isMoving) 1f - exp(-age * 9f) else 1f
            val inner = 0.13f + 0.34f * height + moved * 0.05f
            val outer = inner + (0.05f + 0.1f * strike.velocity) * grown
            val start = strike.seed * WEDGE
            val end = start + (0.16f + 0.1f * moved) * if (strike.seed > 0.5f) -1f else 1f
            val flash = exp(-age * 9f)
            val fade = strength * (0.45f + 0.55f * strike.velocity) * (1f - age / life)
            val tint = stage.tint.toward(stage.second, height).toward(Tint.White, 0.25f + 0.6f * flash)
            val width = (0.002f + 0.002f * strength + 0.005f * flash) * (1f + 0.5f * stage.arpBrightness)
            fold(light, inner, start, outer, end, width, tint, fade * 0.35f, fade * (1.1f + 1.4f * flash), 0.7f)
        }
    }

    /** ベースの太い花びら。低い音ほど大きい。 */
    private fun basses(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.BASS, stage.nanos, 1f) { strike, age ->
            val strength = strike.velocity * exp(-age * 3.5f)
            val radius = 0.24f - (strike.note - LOWEST_BASS) * 0.0035f
            fold(light, radius, 0f, radius * 0.55f, WEDGE, 0.006f, stage.second, strength * 0.7f, strength * 0.7f, 0.3f)
        }

    /** 角のある輪が、外へ広がる。 */
    private fun kicks(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.KICK, stage.nanos, 1.1f) { strike, age ->
            val radius = if (stage.isMoving) 0.1f + 0.85f * (1f - exp(-age * 2.6f)) else 0.42f
            val strength = strike.velocity * exp(-age * 3.2f) * 1.1f
            fold(light, radius, 0f, radius * 0.8f, WEDGE, 0.0034f, stage.tint, strength, strength, 0.22f)
            fold(light, radius * 0.92f, 0f, radius * 0.7f, WEDGE, 0.0018f, stage.second, strength * 0.5f, strength * 0.5f, 0.22f)
        }

    /** 花びらの間の角に出る光。 */
    private fun snares(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.SNARE, stage.nanos, 0.6f) { strike, age ->
            val moved = if (stage.isMoving) age else 0f
            val strength = strike.velocity * exp(-age * 6f) * 1.2f
            val tint = stage.tint.toward(Tint.White, 0.6f)
            for (layer in 0 until 3) {
                val radius = 0.4f + layer * 0.05f + moved * (0.15f + 0.1f * layer)
                val share = strength * (1f - 0.28f * layer)
                fold(light, radius, WEDGE, radius - 0.05f, WEDGE - 0.2f, 0.0036f, tint, share, 0f, 0.8f)
            }
        }

    private fun hats(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.HAT, stage.nanos, 0.35f) { strike, age ->
            val strength = strike.velocity * exp(-age * 11f) * 1.2f
            for (i in 0 until 2) {
                val angle = (strike.seed + scatter(i, 0.754878f)).mod(1f) * WEDGE
                val radius = 0.22f + 0.45f * (strike.seed * 7f + scatter(i, 0.618034f)).mod(1f)
                fold(light, radius, angle, radius + 0.012f, angle, 0.0016f, Tint.White, strength * 0.4f, strength, 0.5f)
            }
        }

    /** 雨の音があるパッチで、対称に浮かんで消える淡い輪。写る数だけ増えるので、もとは少しだけ描く。 */
    private fun ripples(light: Light, stage: Stage) = drops(stage) { place, other, age, strength ->
        if (other < 0.2f) {
            val away = 0.18f + 0.55f * other * 5f
            val across = cos(place * WEDGE) * away
            val up = sin(place * WEDGE) * away
            val radius = 0.01f + 0.08f * sqrt(age)
            val tint = stage.tint.toward(stage.second, place).toward(Tint.White, 0.25f)
            var beforeRadius = 0f
            var beforeAngle = 0f
            for (i in 0..RIPPLE_POINTS) {
                val angle = i * TAU / RIPPLE_POINTS
                val x = across + cos(angle) * radius
                val y = up + sin(angle) * radius
                val nowRadius = hypot(x, y)
                val nowAngle = atan2(y, x)
                if (i > 0) fold(light, beforeRadius, beforeAngle, nowRadius, nowAngle, 0.004f, tint, strength * 0.4f, strength * 0.4f, 0.25f)
                beforeRadius = nowRadius
                beforeAngle = nowAngle
            }
        }
    }

    private fun sparks(light: Light, stage: Stage) {
        if (stage.shake < 0.05f) return
        for (i in 0 until SPARKS) {
            val phase = (stage.flow.cycles(1.5f) + scatter(i, 0.754878f)).mod(1f)
            val radius = 0.1f + (0.3f + 0.45f * scatter(i, 0.618034f)) * phase
            val angle = scatter(i, 0.569840f) * WEDGE
            val strength = stage.shake * (1f - phase) * 1.3f
            fold(light, radius, angle, radius + 0.03f, angle + 0.05f, 0.0024f, Tint.User, strength * 0.3f, strength, 1f)
        }
    }

    /** 指の光と、鏡に写った指の光。 */
    private fun finger(light: Light, stage: Stage) {
        if (stage.touch <= 0f) return
        touchLight(light, stage)
        // 画面の位置を、模様の上の位置に戻す。中心のずれは半径で変わるので、近づけていく。
        var x = stage.touchX - centerX
        var y = stage.touchY - centerY
        repeat(4) {
            val shift = shiftAt(hypot(x, y))
            x = stage.touchX - centerX * shift
            y = stage.touchY - 0.04f - (centerY - 0.04f) * shift
        }
        val radius = hypot(x, y) / zoom
        val angle = atan2(y, x) - (rotation + stage.turn + PI.toFloat() / 2)
        val inner = radius * 0.55f
        fold(light, radius, angle, radius, angle, 0.011f, Tint.User, stage.touch * 1.3f, stage.touch * 1.3f, 1f)
        fold(light, inner, angle * 0.5f, radius, angle, 0.0028f, Tint.User, stage.touch * 0.2f, stage.touch * 1.2f, 0.8f)
    }

    /** 中心ほど大きくずれ、外周は動かない。傾けると、奥をのぞき込むように見える。 */
    private fun shiftAt(radius: Float) = 1f - min(radius, 1f)

    /** 模様の 1 本の線を、すべての鏡に写す。角度は、鏡の 1 枚を 0 とする。 */
    private fun fold(
        light: Light,
        radius: Float,
        angle: Float,
        endRadius: Float,
        endAngle: Float,
        width: Float,
        tint: Tint,
        strength: Float,
        endStrength: Float,
        trail: Float,
    ) {
        val ax = cos(angle) * radius * zoom
        val ay = sin(angle) * radius * zoom
        val bx = cos(endAngle) * endRadius * zoom
        val by = sin(endAngle) * endRadius * zoom
        val shift = shiftAt(radius * zoom)
        val endShift = shiftAt(endRadius * zoom)
        val fromX = centerX * shift
        val fromY = 0.04f + (centerY - 0.04f) * shift
        val toX = centerX * endShift
        val toY = 0.04f + (centerY - 0.04f) * endShift
        for (i in 0 until FOLDS) {
            val c = foldCos[i]
            val s = foldSin[i]
            for (side in -1..1 step 2) {
                light.line(
                    fromX + ax * c - side * ay * s, fromY + ax * s + side * ay * c,
                    toX + bx * c - side * by * s, toY + bx * s + side * by * c,
                    width, tint, strength, endStrength, trail,
                )
            }
        }
    }
}
