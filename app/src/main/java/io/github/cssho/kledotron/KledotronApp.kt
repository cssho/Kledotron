package io.github.cssho.kledotron

import android.app.Application
import io.github.cssho.kledotron.audio.NativeEngine

class KledotronApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NativeEngine.init(this)
    }
}
