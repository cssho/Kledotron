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

    private external fun status(): Int

    val currentStatus: EngineStatus
        get() = EngineStatus.entries[status()]
}
