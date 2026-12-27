package io.github.cssho.kledotron.show

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val COLUMNS = 44
/** 地形を描く横幅の半分。傾けても端が見えない広さにする。 */
private const val SPAN = 0.74f
private const val ROWS = 40
private const val ROW_STEP = 0.2f
/** 大地が 1 秒に手前へ流れる距離。 */
private const val TRAVEL = 0.3f
/** 起伏を作る 4 つの波の、奥行き方向の細かさ。最後の 1 つは、振った時の震え。 */
private val PITCHES = floatArrayOf(0.9f, 1.7f, 0.4f, 7f)
private const val NEAREST = 0.75f
private const val FARTHEST = NEAREST + ROWS * ROW_STEP
private const val PERSPECTIVE = 1.05f
private const val CURTAIN = 72
private const val STARS = 70
private const val SPARKS = 40
private const val MOST_WAVES = 6
private const val RIPPLE_POINTS = 22

/** うねる等高線の大地と、その上の空。大地は環境、空の光の帯はパッド、奥へ走る柱はアルペジオ。 */
class HorizonScene : Scene {
    private var level = 0f
    private var camera = 0f
    private var rollSin = 0f
    private var rollCos = 1f

    private val hills = FloatArray(COLUMNS + 1)
    private val stirs = FloatArray(COLUMNS + 1)
    /** 列ごとの、手前の線で隠れる高さ。描き終わると稜線になる。 */
    private val skyline = FloatArray(COLUMNS + 1)
    private val travels = FloatArray(PITCHES.size)
    private val waveAt = FloatArray(MOST_WAVES)
    private val waveStrength = FloatArray(MOST_WAVES)
    private var waves = 0

    override fun draw(light: Light, state: ShowState, stage: Stage) {
        // 遠近のある絵なので、残像は回さない。
        stage.trailSwirl = 0f
        stage.trailSpread = 0.05f
        level = 0.06f + stage.tiltForward * 0.16f
        camera = 0.78f * (1f - 0.5f * stage.near)
        rollSin = sin(stage.tiltSide * 0.35f)
        rollCos = cos(stage.tiltSide * 0.35f)
        sensesInto(stage, hills, stirs)
        stars(light, stage)
        light.softness = 1f
        curtain(light, state, stage)
        light.softness = 0f
        ground(light, state, stage)
        light.softness = 1f
        ripples(light, stage)
        light.softness = 0.7f * stage.texture.softness
        pillars(light, state, stage)
        light.softness = 0f
        basses(light, state, stage)
        snares(light, state, stage)
        hats(light, state, stage)
        sparks(light, stage)
        finger(light, stage)
    }

    /** 消える点から広がる星。端末が忙しいほど速く、長い筋になる。 */
    private fun stars(light: Light, stage: Stage) {
        for (i in 0 until STARS) {
            val depth = (scatter(i, 0.754878f) + stage.warp.cycles(0.025f)).mod(1f)
            val angle = (0.04f + 0.92f * scatter(i, 0.569840f)) * TAU / 2
            val radius = 0.12f + depth * depth * 1.2f
            val tail = (radius - 0.02f * (stage.warpSpeed - 1f) * depth).coerceAtLeast(0.05f)
            val strength = (0.1f + 0.5f * stage.environment) * depth
            put(
                light, cos(angle) * tail, level + sin(angle) * tail, cos(angle) * radius, level + sin(angle) * radius,
                0.0012f + 0.0016f * depth, Tint.Environment, strength * 0.2f, strength * 1.3f, 0.3f,
            )
        }
    }

    /** 空に揺れる光の帯。和音の形で波打つ。 */
    private fun curtain(light: Light, state: ShowState, stage: Stage) {
        val calm = stage.texture.calm
        val pace = 0.75f - 0.55f * calm
        val sway = stage.flow.angle(pace) + stage.turn
        val curl = stage.flow.angle(pace * 1.3f) + stage.turn * 1.3f
        val pleat = stage.flow.angle(pace * 2f) + stage.turn * 2f
        val strength = state.padLevel * (0.75f + 0.4f * stage.padBrightness)
        val bump = bumpOf(state, stage)
        for (layer in 0 until 3) {
            val tint = stage.tint.toward(stage.second, layer / 2f)
            var beforeX = 0f
            var beforeY = 0f
            for (i in 0..CURTAIN) {
                val across = (i * 2f / CURTAIN - 1f) * SPAN
                var swell = 0f
                for (interval in 3 until 12) swell += state.chord[interval] * sin(across * interval * 1.1f + sway + layer * 1.7f)
                val y = level + 0.3f + layer * 0.13f + swell * 0.045f + 0.02f * sin(across * 5f - curl)
                val fold = 0.55f + 0.45f * sin(across * 23f + swell * 3f + pleat + layer)
                val length = (0.16f + 0.16f * fold + 0.1f * bump) * (0.7f + 0.3f * state.padLevel)
                put(light, across, y, across + 0.02f * swell, y + length, 0.0075f, tint, strength * (0.12f + 0.4f * fold), 0f, 0.4f)
                if (i > 0) {
                    val edge = tint.toward(Tint.White, 0.35f)
                    put(light, beforeX, beforeY, across, y, 0.0034f * thickness(stage), edge, strength * 0.9f, strength * 0.9f, 0.5f)
                }
                beforeX = across
                beforeY = y
            }
        }
    }

    /** 手前から順に描き、手前の線より低い所を隠すと、線だけで起伏に見える。 */
    private fun ground(light: Light, state: ShowState, stage: Stage) {
        findWaves(state, stage)
        skyline.fill(-9f)
        val passed = stage.warp.cycles(TRAVEL / ROW_STEP)
        val start = floor(passed) + 1
        for ((i, pitch) in PITCHES.withIndex()) travels[i] = stage.warp.angle(TRAVEL * pitch)
        for (row in 0 until ROWS) row(light, stage, (start + row - passed) * ROW_STEP)
    }

    /** キックごとに、手前から奥へ走る波。 */
    private fun findWaves(state: ShowState, stage: Stage) {
        waves = 0
        state.each(Voice.KICK, stage.nanos, 1.3f) { strike, age ->
            if (waves < MOST_WAVES) {
                waveAt[waves] = if (stage.isMoving) NEAREST + age * 6f else 2f
                waveStrength[waves++] = strike.velocity * exp(-age * 1.8f)
            }
        }
    }

    /** @param ahead 一番手前からの距離。 */
    private fun row(light: Light, stage: Stage, ahead: Float) {
        val z = NEAREST + ahead
        val (first, second, third, fine) = FloatArray(PITCHES.size) { ahead * PITCHES[it] + travels[it] }
        var wave = 0f
        for (i in 0 until waves) {
            val away = (z - waveAt[i]) / 0.4f
            wave += waveStrength[i] * exp(-away * away)
        }
        val far = (z - NEAREST) / (FARTHEST - NEAREST)
        val shown = min(far * 14f, 1f) * (1f - 0.75f * far)
        val rough = 0.09f + 0.035f * z
        val rise = 0.034f * z * ((z - 1.5f) / 3f).coerceIn(0f, 1f)
        val glow = wave.coerceAtMost(1f)
        val lift = if (stage.isMoving) wave * 0.13f else 0f
        val base = Tint.Environment.toward(stage.tint, 0.85f * glow)
        val width = 0.0015f + 0.002f * glow
        var beforeX = 0f
        var beforeY = 0f
        var before = 0f
        for (i in 0..COLUMNS) {
            val x = (i * 2f / COLUMNS - 1f) * SPAN
            val place = x * z
            val shape = sin(place * 1.1f + first + stage.turn) * 0.5f +
                sin(place * 2.3f - second) * 0.3f + sin(place * 0.5f + third) * 0.6f
            val height = shape * rough * (0.3f + min(abs(place) * 0.5f, 1f)) + (hills[i] + stirs[i]) * rise +
                lift + 0.05f * stage.shake * sin(place * 19f + fine + stage.flow.angle(40f))
            var y = level + (height - camera) / z * PERSPECTIVE
            val touch = nearnessToTouch(stage, x, y)
            y += touch * 0.2f
            val isSeen = y >= skyline[i]
            if (isSeen) skyline[i] = y
            val strength = if (isSeen) shown * (0.3f + 0.35f * hills[i] + 1.2f * stirs[i] + 0.9f * glow + touch) else 0f
            if (i > 0 && (strength > 0f || before > 0f)) {
                val tint = if (touch > 0.03f) base.toward(Tint.User, touch) else base
                put(light, beforeX, beforeY, x, y, width, tint, before, strength, 0.25f)
            }
            beforeX = x
            beforeY = y
            before = strength
        }
    }

    /** 指に近いほど 1 に近い。 */
    private fun nearnessToTouch(stage: Stage, x: Float, y: Float): Float {
        if (stage.touch <= 0f) return 0f
        val across = (rolledX(x, y) - stage.touchX) / 0.17f
        val up = (rolledY(x, y) - stage.touchY) / 0.2f
        return stage.touch * exp(-across * across - up * up)
    }

    /** 雨の音があるパッチで、大地のあちこちに浮かんで消える淡い輪。 */
    private fun ripples(light: Light, stage: Stage) = drops(stage) { place, other, age, strength ->
        val z = 1.5f + 3.5f * place
        val center = (other * 2f - 1f) * 0.6f * z
        val radius = 0.02f + 0.2f * sqrt(age)
        val tint = stage.tint.toward(stage.second, other).toward(Tint.White, 0.25f)
        var beforeX = 0f
        var beforeY = 0f
        for (i in 0..RIPPLE_POINTS) {
            val angle = i * TAU / RIPPLE_POINTS
            val deep = (z + sin(angle) * radius).coerceAtLeast(0.5f)
            val x = (center + cos(angle) * radius) / deep
            val y = groundAt(deep)
            if (i > 0) put(light, beforeX, beforeY, x, y, 0.004f, tint, strength * 0.6f, strength * 0.6f, 0.25f)
            beforeX = x
            beforeY = y
        }
    }

    /** 手前で立ち上がり、奥へ走る光の柱。高い音ほど高い。 */
    private fun pillars(light: Light, state: ShowState, stage: Stage) {
        val life = lifeOf(stage)
        state.eachWithEchoes(Voice.ARPEGGIO, stage.nanos, life) { strike, age, strength ->
            val height = heightOf(strike)
            val z = if (stage.isMoving) 1.15f + 6f * (1f - exp(-age * 0.8f)) else 1.6f
            val x = (strike.seed * 2f - 1f) * 0.52f * (0.35f + 0.65f / z) * 1.15f
            val foot = groundAt(z)
            val rise = if (stage.isMoving) 1f - exp(-age * 18f) else 1f
            val top = foot + (0.3f + 0.95f * height) / z * PERSPECTIVE * rise
            val flash = exp(-age * 9f)
            val fade = strength * (0.45f + 0.55f * strike.velocity) * (1f - age / life)
            val color = stage.tint.toward(stage.second, height)
            val tint = color.toward(Tint.White, 0.25f + 0.6f * flash)
            val width = (0.0022f + 0.0045f / z * strength + 0.006f * flash) * (1f + 0.5f * stage.arpBrightness)
            put(light, x, foot, x, top, width, tint, fade * (0.55f + 1.2f * flash), fade * (0.9f + 1.4f * flash), 0.3f)
            put(light, x, top, x, top, width * 1.7f, tint, fade * 1.6f, fade * 1.6f, 0.7f)
            // 足元の映り込み。
            put(light, x, foot, x, foot - (top - foot) * 0.35f, width, color, fade * 0.35f, 0f, 0.2f)
        }
    }

    /** ベースの光。手前の大地に、太い線で伸びる。低い音ほど手前。 */
    private fun basses(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.BASS, stage.nanos, 1f) { strike, age ->
            val strength = strike.velocity * exp(-age * 3.5f)
            val y = level - 0.3f + (strike.note - LOWEST_BASS) * 0.006f
            for (side in -1..1 step 2) put(light, 0f, y, side * 0.5f, y, 0.008f, stage.second, strength * 0.8f, 0f, 0.6f)
        }

    /** 地平線を横に走る光。 */
    private fun snares(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.SNARE, stage.nanos, 0.6f) { strike, age ->
            val reach = if (stage.isMoving) 0.15f + 0.65f * (1f - exp(-age * 9f)) else 0.5f
            val strength = strike.velocity * exp(-age * 6f) * 1.2f
            val tint = stage.tint.toward(Tint.White, 0.6f)
            for (layer in 0 until 3) {
                val y = level - layer * layer * 0.035f
                val share = strength * (1f - 0.28f * layer)
                for (side in -1..1 step 2) put(light, 0f, y, side * reach, y, 0.0036f, tint, share, 0f, 0.6f)
            }
        }

    /** 稜線のきらめき。 */
    private fun hats(light: Light, state: ShowState, stage: Stage) =
        state.each(Voice.HAT, stage.nanos, 0.35f) { strike, age ->
            val strength = strike.velocity * exp(-age * 11f) * 1.4f
            for (i in 0 until 7) {
                val column = ((strike.seed + scatter(i, 0.754878f)).mod(1f) * COLUMNS).toInt()
                val x = (column * 2f / COLUMNS - 1f) * SPAN
                val y = skyline[column] + 0.012f
                put(light, x, y, x, y + 0.02f, 0.0016f, Tint.White, strength, strength * 0.2f, 0.4f)
            }
        }

    /** 端末を振ると、大地から指の色の火花が上がる。 */
    private fun sparks(light: Light, stage: Stage) {
        if (stage.shake < 0.05f) return
        for (i in 0 until SPARKS) {
            val phase = (stage.flow.cycles(1.3f) + scatter(i, 0.754878f)).mod(1f)
            val x = (scatter(i, 0.569840f) * 2f - 1f) * HALF_WIDTH
            val y = level - 0.1f - 0.5f * scatter(i, 0.618034f) + phase * (0.4f + 0.5f * scatter(i, 0.754878f))
            val strength = stage.shake * (1f - phase) * 1.3f
            put(light, x, y, x, y + 0.03f, 0.0024f, Tint.User, strength * 0.3f, strength, 1f)
        }
    }

    /** 指の光と、大地から指へ伸びる線。 */
    private fun finger(light: Light, stage: Stage) {
        if (stage.touch <= 0f) return
        touchLight(light, stage)
        if (stage.touchY < level) return
        for (i in -2..2) {
            val strength = stage.touch * (0.6f - 0.15f * abs(i))
            light.line(
                stage.touchX, stage.touchY, stage.touchX + i * 0.05f, level - 0.06f,
                0.0014f, Tint.User, strength, strength * 0.15f,
            )
        }
    }

    /** 奥行き [z] の、起伏のない地面が見える高さ。 */
    private fun groundAt(z: Float) = level - camera / z * PERSPECTIVE

    private fun rolledX(x: Float, y: Float) = x * rollCos - (y - level) * rollSin

    private fun rolledY(x: Float, y: Float) = level + x * rollSin + (y - level) * rollCos

    private fun put(
        light: Light,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        width: Float,
        tint: Tint,
        strength: Float,
        endStrength: Float,
        trail: Float,
    ) = light.line(rolledX(ax, ay), rolledY(ax, ay), rolledX(bx, by), rolledY(bx, by), width, tint, strength, endStrength, trail)
}
