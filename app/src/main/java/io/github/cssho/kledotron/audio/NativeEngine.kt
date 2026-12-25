package io.github.cssho.kledotron.audio

import android.content.Context

/** 並びは Rust 側の `Status` の値と一致させる。 */
enum class EngineStatus { STOPPED, PLAYING, ERROR }

/** Rust の音声エンジン(rust/engine-android)への入口。どの関数も呼び出し元を待たせない。 */
object NativeEngine {
    init {
        System.loadLibrary("kledotron")
    }

    /** プロセスごとに 1 回だけ、ほかの関数より先に呼ぶ。 */
    external fun init(applicationContext: Context)

    external fun start()

    external fun stop()

    /** 起動してから音が途切れた回数。 */
    external fun xrunCount(): Int

    /** 全ソースの寄与(-1〜+1)を、[SourceRegistry][io.github.cssho.kledotron.source.SourceRegistry] の並び順で渡す。 */
    external fun setContributions(values: FloatArray)

    /** 接続の量(-1〜+1)。0 で切れる。[destination] は `Destination` の並び順。 */
    external fun setAmount(source: Int, destination: Int, amount: Float)

    private external fun status(): Int

    val currentStatus: EngineStatus
        get() = EngineStatus.entries[status()]
}
