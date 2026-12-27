package io.github.cssho.kledotron.play

/**
 * どの出来事で、鳴らし、止め、戻すかを決める。
 *
 * @param continuesAway 画面を離れても続ける設定か。
 */
class PlaybackRules(private val continuesAway: () -> Boolean) {
    /** ユーザーが鳴らしたいかどうか。自分で止めたら、画面に戻っても自動では鳴らさない。 */
    var wantsSound = false
        private set

    /** 電話などの間だけ、止めている。 */
    var isInterrupted = false
        private set

    var isVisible = false
        private set

    val plays get() = wantsSound && !isInterrupted && (isVisible || continuesAway())

    /** センサーを読む間。止めていても、画面では値を見せる。 */
    val reads get() = isVisible || plays

    fun play() {
        wantsSound = true
        isInterrupted = false
    }

    fun stop() {
        wantsSound = false
        isInterrupted = false
    }

    fun show() {
        isVisible = true
    }

    fun leave() {
        isVisible = false
    }

    fun interrupt() {
        if (wantsSound) isInterrupted = true
    }

    fun endInterruption() {
        isInterrupted = false
    }

    /**
     * ほかのアプリが音楽などを鳴らし始めた。
     *
     * @param plays 続けるか。そのアプリへ MIDI を送っているかもしれない間と、別の機器で鳴らしている間。
     */
    fun yieldToOther(plays: Boolean) {
        if (plays) isInterrupted = false else stop()
    }

    /** イヤホンが外れた。見ていない間に、急にスピーカーから鳴らさない。 */
    fun losePhones() {
        if (!isVisible) stop()
    }
}
