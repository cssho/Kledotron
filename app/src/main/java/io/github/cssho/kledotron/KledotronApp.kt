package io.github.cssho.kledotron

import android.app.Application
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.patch.AndroidPatchFiles
import io.github.cssho.kledotron.patch.LastState
import io.github.cssho.kledotron.patch.Macro
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.PatchLibrary
import io.github.cssho.kledotron.patch.PatchOutput
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Timbre
import io.github.cssho.kledotron.patch.TimbreItem
import io.github.cssho.kledotron.patch.TimbrePart
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.record.SoundRecording
import io.github.cssho.kledotron.source.SourceRegistry
import java.io.File

class KledotronApp : Application() {
    // 画面を離れても最後の値とパッチを保つように、アプリ全体で 1 つずつ持つ。
    val settings by lazy { Settings(getSharedPreferences("settings", MODE_PRIVATE)) }
    val sources by lazy {
        SourceRegistry(this, NativeEngine::setContributions, NativeEngine::setPadVoices, settings.unusedSources)
    }
    val sound by lazy { SoundRecording(this) }
    val midi by lazy { MidiOutput(this, settings) }
    val playback by lazy { Playback(this, settings, sources, midi, sound) }
    val patchHolder by lazy {
        val sourceIds = sources.all.map { it.id }
        PatchHolder(
            PatchLibrary(AndroidPatchFiles(assets, File(filesDir, "patches")), sourceIds.toSet()),
            PreferencesState(getSharedPreferences("patch", MODE_PRIVATE)),
            EngineOutput(sources, sourceIds),
            sourceIds.toSet(),
        )
    }

    override fun onCreate() {
        super.onCreate()
        NativeEngine.init(this)
    }
}

private class EngineOutput(private val sources: SourceRegistry, private val sourceIds: List<String>) : PatchOutput {
    override fun setSound(json: String) = NativeEngine.setSound(json, restarts = true).also { listenFor(json) }

    override fun editSound(json: String) = NativeEngine.setSound(json, restarts = false).also { listenFor(json) }

    private fun listenFor(json: String) = sources.useVoice(Timbre.from(json)[TimbreItem.VOCODER] > 0f)

    override fun setAmount(route: Route, amount: Float) =
        NativeEngine.setAmount(sourceIds.indexOf(route.sourceId), route.destination.ordinal, amount)

    override fun setSolo(part: TimbrePart?) = NativeEngine.setSolo(part?.ordinal ?: -1)

    override fun setMacros(macros: List<Macro>) = sources.macros.forEachIndexed { index, source ->
        val macro = macros.getOrNull(index)
        source.customName = macro?.name
        source.moveTo(macro?.position ?: 0.5f)
    }
}

private class PreferencesState(private val preferences: SharedPreferences) : LastState {
    override var patch: String?
        get() = preferences.getString("last_patch", null)
        set(value) = preferences.edit { putString("last_patch", value) }

    override var entryId: String?
        get() = preferences.getString("last_entry", null)
        set(value) = preferences.edit { putString("last_entry", value) }

    override var isModified: Boolean
        get() = preferences.getBoolean("last_modified", true)
        set(value) = preferences.edit { putBoolean("last_modified", value) }
}
