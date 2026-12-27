package io.github.cssho.kledotron.show

import androidx.annotation.StringRes
import io.github.cssho.kledotron.R

/** 絵を描くのに使う、音以外の値。 */
class Stage {
    /** この場面を描く時刻(System.nanoTime と同じ時計)。 */
    var nanos = 0L
    /** 流れる動き。端末の設定で動きを切っている間は進まない。 */
    val flow = Flow()
    /** センサーなどの効き。ループの録画の両端でだけ、1 より小さくなる。 */
    var share = 1f
    /** 小節の中での位置(0 以上 16 未満)。 */
    var bar = 0f

    /** 使える環境のソースの、今の値(0〜1)と、値が変わったばかりの勢い(0〜1)。先頭の [senses] 個だけを使う。 */
    val senseValues = FloatArray(MOST_SENSES)
    val senseStirs = FloatArray(MOST_SENSES)
    var senses = 0
    /** 環境のソースが動いている強さ(0〜1)。 */
    var environment = 0f
    /** まわりの明るさ(0〜1)。 */
    var ambientLight = 0f
    /** 手などが近づいている強さ(0〜1)。 */
    var near = 0f
    /** 奥から流れてくる点の進み。端末が忙しいほど速く進む。[warpSpeed] は今の速さ(1 が普段)。 */
    val warp = Flow()
    var warpSpeed = 1f

    /** 端末の傾き(-1〜+1)。 */
    var tiltSide = 0f
    var tiltForward = 0f
    /** 端末を振った強さ(0〜1)。止めるとゆっくり消える。 */
    var shake = 0f
    /** 端末を回した強さ(0〜1)と、それで絵が回った角度。 */
    var spin = 0f
    var turn = 0f
    var touchX = 0f
    var touchY = 0f
    /** 指が触れている強さ(0〜1)。離すとゆっくり消える。 */
    var touch = 0f

    /** 接続を通して、音がどれだけ動かされているか(-1〜+1)。 */
    var padBrightness = 0f
    var arpBrightness = 0f
    var reverb = 0f
    /** 雨の波紋の量(0〜1)と、雨足の強まり(-1〜+1)。 */
    var rain = 0f
    var rainForce = 0f

    /** 音色から決まる質感。 */
    var texture = Texture()

    /** 残像を回す強さ(0〜1)と、1 秒あたりに広げる割合。絵の側が決める。 */
    var trailSwirl = 1f
    var trailSpread = 0f

    /** 演奏の色。パッチごとに違う。 */
    var tint = Tint.White
    /** [tint] から少しずらした色。高い音や奥の光に使う。 */
    var second = Tint.White
    /** 音の光が動くか。動かない時は、その場で明るさだけが変わる。 */
    var isMoving = true

    companion object {
        const val MOST_SENSES = 16
    }
}

/** 選べる絵。 */
enum class Picture(@param:StringRes val label: Int, val open: () -> Scene) {
    ORBIT(R.string.show_orbit, ::OrbitScene),
    HORIZON(R.string.show_horizon, ::HorizonScene),
    KALEIDO(R.string.show_kaleido, ::KaleidoScene),
    ;

    val next get() = entries[(ordinal + 1) % entries.size]
}

/** ショー画面の絵。 */
fun interface Scene {
    fun draw(light: Light, state: ShowState, stage: Stage)
}
