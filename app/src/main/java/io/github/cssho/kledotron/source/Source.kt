package io.github.cssho.kledotron.source

import android.os.Handler
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Availability { WAITING, ACTIVE, NEEDS_PERMISSION, UNAVAILABLE }

/** 値がどこから来るか。画面で色を分けるのに使う。 */
enum class Origin { ENVIRONMENT, USER }

/**
 * 変調ソース。最新の生の値だけを持ち、0〜1 への正規化は [SourceRegistry] の周期で行う。
 *
 * [start]、[stop]、[tick] はソース用のスレッドから呼ばれる。
 */
abstract class Source(
    /** 接続の保存に使う。公開した後は変えない。 */
    val id: String,
    @param:StringRes val label: Int,
    val origin: Origin,
    private val normalizer: Normalizer,
    /** 静止位置が真ん中のソースか。そうでなければ 0 が静止位置。 */
    private val restsAtCenter: Boolean = false,
) {
    @Volatile
    protected var raw = Float.NaN

    /** 0〜1 の値。取れない間は最後の値を保つ。 */
    @Volatile
    var value = normalizer.value
        private set

    var availability by mutableStateOf(Availability.WAITING)
        protected set

    /** 音をどれだけ動かすか(-1〜+1)。静止位置で 0 になる。取れないソースも 0。 */
    val contribution: Float
        get() = if (availability == Availability.ACTIVE) contributionOf(value, restsAtCenter) else 0f

    /** パッチが付けた名前。なければ [label] を使う。 */
    open val customName: String? get() = null

    abstract fun start(handler: Handler)

    abstract fun stop()

    open fun tick(seconds: Float) {
        if (availability == Availability.ACTIVE) value = normalizer.update(raw, seconds)
    }

    /** 新しい生の値を受け取る。null は「取れなかった」。 */
    protected fun report(newRaw: Float?) {
        if (newRaw == null || !newRaw.isFinite()) {
            availability = Availability.UNAVAILABLE
        } else {
            raw = newRaw
            availability = Availability.ACTIVE
        }
    }
}
