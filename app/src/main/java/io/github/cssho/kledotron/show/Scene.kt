package io.github.cssho.kledotron.show

/** 絵を描くのに使う、音以外の値。 */
class Stage {
    /** この場面を描く時刻(System.nanoTime と同じ時計)。 */
    var nanos = 0L
    /** 流れる動きに使う時刻(秒)。端末の設定で動きを切っている間は進まない。 */
    var flow = 0f
    /** 小節の中での位置(0 以上 16 未満)。 */
    var bar = 0f
    /** 環境のソースが動いている強さ(0〜1)。 */
    var environment = 0f
    /** 端末の傾き(-1〜+1)。 */
    var tiltSide = 0f
    var tiltForward = 0f
    var touchX = 0f
    var touchY = 0f
    /** 指が触れている強さ(0〜1)。離すとゆっくり消える。 */
    var touch = 0f
    /** 演奏の色。パッチごとに違う。 */
    var tint = Tint.White
    /** [tint] から少しずらした色。高い音や奥の光に使う。 */
    var second = Tint.White
    /** 音の光が動くか。動かない時は、その場で明るさだけが変わる。 */
    var isMoving = true
}

/** ショー画面の絵。 */
fun interface Scene {
    fun draw(light: Light, state: ShowState, stage: Stage)
}
