package io.github.cssho.kledotron

import android.app.Application
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.SourceRegistry

class KledotronApp : Application() {
    // 画面を離れても最後の値と接続を保つように、アプリ全体で 1 つずつ持つ。
    val sources by lazy { SourceRegistry(this, NativeEngine::setContributions) }
    val patchHolder by lazy {
        PatchHolder(
            getSharedPreferences("patch", MODE_PRIVATE),
            sources.all.map { it.id },
            NativeEngine::setAmount,
        )
    }

    override fun onCreate() {
        super.onCreate()
        NativeEngine.init(this)
    }
}
