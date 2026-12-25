package io.github.cssho.kledotron

import android.app.Application
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.source.SourceRegistry

class KledotronApp : Application() {
    /** 画面を離れても最後の値を保つように、アプリ全体で 1 つだけ持つ。 */
    val sources by lazy { SourceRegistry(this) }

    override fun onCreate() {
        super.onCreate()
        NativeEngine.init(this)
    }
}
