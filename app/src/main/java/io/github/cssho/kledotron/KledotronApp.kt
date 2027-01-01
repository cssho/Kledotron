package io.github.cssho.kledotron

import android.app.Application
import android.os.SystemClock
import android.util.Log
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.cssho.kledotron.audio.Microphones
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.cast.Caster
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
import io.github.cssho.kledotron.patch.patchFromJson
import io.github.cssho.kledotron.patch.samplesOf
import io.github.cssho.kledotron.play.Bgm
import io.github.cssho.kledotron.play.BgmOutput
import io.github.cssho.kledotron.play.Join
import io.github.cssho.kledotron.play.Leave
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.record.SoundRecording
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.songs.News
import io.github.cssho.kledotron.songs.NewsPreferences
import io.github.cssho.kledotron.songs.SongDelivery
import io.github.cssho.kledotron.songs.SongStore
import io.github.cssho.kledotron.songs.fetchFrom
import io.github.cssho.kledotron.source.SourceRegistry
import java.io.File
import java.util.concurrent.Executors

/** 開いたままの時に、続けて確かめない間隔。 */
private const val REFRESH_MILLIS = 60 * 60 * 1000L

class KledotronApp : Application() {
    // 画面を離れても最後の値とパッチを保つように、アプリ全体で 1 つずつ持つ。
    val settings by lazy { Settings(getSharedPreferences("settings", MODE_PRIVATE)) }
    val sources by lazy {
        SourceRegistry(
            this,
            NativeEngine::setContributions,
            NativeEngine::setPadVoices,
            settings.unusedSources,
            settings::hearsRoom,
        ).also { it.returnTouch(settings.returnsTouch) }
    }
    val sound by lazy { SoundRecording(this) }
    val midi by lazy { MidiOutput(this, settings) }
    val playback by lazy { Playback(this, settings, sources, midi, sound, caster, bgm) }
    val bgm by lazy { Bgm(patchHolder, EngineBgm) }
    private val worker = Executors.newSingleThreadExecutor()
    private val songs by lazy { SongStore(File(filesDir, "songs")) }
    val samples by lazy { SampleStore(assets, File(filesDir, "samples"), worker, songs::readSample) }
    val studio by lazy { SampleStudio(this, samples, worker, playback, patchHolder, microphones) { inLanguage(settings.language) } }
    val microphones by lazy { Microphones(this, settings) }
    val caster by lazy { Caster(this, worker) }
    val patchHolder by lazy {
        val sourceIds = sources.all.map { it.id }
        PatchHolder(
            PatchLibrary(AndroidPatchFiles(assets, File(filesDir, "patches"), songs), sourceIds.toSet()),
            PreferencesState(getSharedPreferences("patch", MODE_PRIVATE)),
            EngineOutput(sources, sourceIds, samples),
            sourceIds.toSet(),
        ).also { holder ->
            holder.usedSamples()?.let(samples::sweep)
            holder.onCopied = settings::copyArrangement
        }
    }

    val news by lazy {
        val info = packageManager.getPackageInfo(packageName, 0)
        News(
            NewsPreferences(getSharedPreferences("news", MODE_PRIVATE)),
            BuildConfig.VERSION_CODE,
            info.lastUpdateTime > info.firstInstallTime,
        )
    }

    /** 曲の受け取りは遅いことがあるので、サンプルの読み込みを待たせないように分ける。 */
    private val courier = Executors.newSingleThreadExecutor()
    private val delivery by lazy {
        val sourceIds = sources.all.map { it.id }.toSet()
        SongDelivery(
            songs,
            BuildConfig.VERSION_CODE,
            fetchFrom(BuildConfig.SONGS_URL),
            held = { patchHolder.infoOf(it)?.revision ?: 0 },
            accepts = { json -> patchFromJson(json, sourceIds)?.let { NativeEngine.canPlay(it.sound) } ?: false },
            onSkip = { what, error -> Log.i("Kledotron", "song delivery skipped $what: ${error.message}") },
        )
    }
    private var lastRefresh: Long? = null

    /** 新しい曲がないか、裏で確かめる。画面のスレッドから呼ぶ。 */
    fun refreshSongs() {
        val now = SystemClock.elapsedRealtime()
        if (lastRefresh?.let { now - it < REFRESH_MILLIS } == true) return
        lastRefresh = now
        val delivery = delivery
        val news = news
        courier.execute {
            val result = delivery.refresh()
            mainExecutor.execute {
                // 取れなかった時は、次に画面を開いた時にまた試す。
                if (result == null) lastRefresh = null else {
                    if (result.arrivals.isNotEmpty()) patchHolder.refreshEntries()
                    news.add(result)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        NativeEngine.init(this)
        // 演奏より先に、使うマイクを伝える。
        microphones
    }
}

private object EngineBgm : BgmOutput {
    override fun leave(how: Leave) = NativeEngine.setLeave(how.ordinal)

    override fun joinBy(join: Join) = NativeEngine.setJoin(join.ordinal)

    override fun hasLeft() = NativeEngine.hasLeft()

    override fun useVariation(level: Int?) = NativeEngine.setVariation(level ?: -1)
}

private class EngineOutput(
    private val sources: SourceRegistry,
    private val sourceIds: List<String>,
    private val samples: SampleStore,
) : PatchOutput {
    override fun setSound(json: String) = send(json, restarts = true)

    override fun editSound(json: String) = send(json, restarts = false)

    private fun send(json: String, restarts: Boolean): Boolean {
        val isRead = NativeEngine.setSound(json, restarts)
        if (isRead) {
            samples.prepare(samplesOf(json).mapNotNull { it?.name })
            sources.useVoice(Timbre.from(json)[TimbreItem.VOCODER] > 0f)
        }
        return isRead
    }

    override fun setAmount(route: Route, amount: Float) =
        NativeEngine.setAmount(sourceIds.indexOf(route.sourceId), route.destination.ordinal, amount)

    override fun setSolo(part: TimbrePart?) = NativeEngine.setSolo(part?.soloIndex ?: -1)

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
