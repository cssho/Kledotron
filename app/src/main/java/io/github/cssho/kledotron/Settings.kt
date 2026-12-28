package io.github.cssho.kledotron

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.cssho.kledotron.show.Picture
import io.github.cssho.kledotron.patch.Variation
import io.github.cssho.kledotron.play.Join
import org.json.JSONArray
import org.json.JSONObject

private const val OUTSIDE_CHORDS = "outside_chords"
private const val CONTINUES_AWAY = "continues_away"
private const val PICTURE = "picture"
private const val LANGUAGE = "language"
private const val REST_SECONDS = "rest_seconds"
private const val RETURNS_TOUCH = "returns_touch"
private const val HAS_SEEN_GUIDE = "has_seen_guide"
private const val HEARS_ROOM = "hears_room"
private const val MICROPHONE = "microphone"
private const val MIDI_DESTINATIONS = "midi_destinations"
private const val UNUSED_SOURCES = "unused_sources"
private const val ARRANGEMENTS = "arrangements"
private const val BGM_MINUTES = "bgm_minutes"
private const val BGM_SHUFFLES = "bgm_shuffles"
private const val BGM_VARIATION = "bgm_variation"
private const val BGM_SONGS = "bgm_songs"
private const val BGM_JOIN = "bgm_join"
private const val BGM_PICTURE = "bgm_picture"
private const val BGM_CAPTION = "bgm_caption"

/** BGM で曲を替える間隔(分)。0 は、替えない。 */
val BGM_MINUTE_CHOICES = listOf(1, 3, 5, 10, 15, 30, 60, 0)

/** 触らない時に絵だけにするまでの、選べる秒数。0 は、絵だけにしない。 */
val REST_CHOICES = listOf(5, 10, 30, 60, 0)

/** パッチには入れない、アプリの設定。 */
class Settings(private val preferences: SharedPreferences) {
    /** 進行の編集で、スケールの外のコードも選べるようにするか。 */
    var showsOutsideChords by mutableStateOf(preferences.getBoolean(OUTSIDE_CHORDS, false))
        private set

    /** 画面を離れても、演奏を続けるか。 */
    var continuesAway by mutableStateOf(preferences.getBoolean(CONTINUES_AWAY, true))
        private set

    /** 後ろで動く絵と、録画に使う絵。 */
    var picture by mutableStateOf(Picture.entries.firstOrNull { it.name == preferences.getString(PICTURE, null) } ?: Picture.ORBIT)
        private set

    /** 触らない時に絵だけにするまでの秒数。0 は、絵だけにしない。 */
    var restSeconds by mutableIntStateOf(preferences.getInt(REST_SECONDS, 10))
        private set

    /** 指を離したら、タッチを真ん中へ戻すか。 */
    var returnsTouch by mutableStateOf(preferences.getBoolean(RETURNS_TOUCH, false))
        private set

    /** 表示に使う言語。 */
    var language by mutableStateOf(Language.of(preferences.getString(LANGUAGE, null)))
        private set

    /** 初回の案内を見終えたか。 */
    var hasSeenGuide by mutableStateOf(preferences.getBoolean(HAS_SEEN_GUIDE, false))
        private set

    var bgmMinutes by mutableIntStateOf(preferences.getInt(BGM_MINUTES, 10))
        private set

    var bgmShuffles by mutableStateOf(preferences.getBoolean(BGM_SHUFFLES, true))
        private set

    /** BGM の間、どの曲にも使う時間変化。null なら、曲ごとの設定に従う。 */
    var bgmVariation by mutableStateOf(
        preferences.getString(BGM_VARIATION, Variation.SLIGHT.id).let { id -> Variation.entries.find { it.id == id } },
    )
        private set

    /** BGM の曲のつなぎ方。 */
    var bgmJoin by mutableStateOf(Join.entries.find { it.name == preferences.getString(BGM_JOIN, null) } ?: Join.FADE)
        private set

    fun joinBgmBy(join: Join) {
        bgmJoin = join
        preferences.edit { putString(BGM_JOIN, join.name) }
    }

    /** BGM の間の絵。null なら、曲と一緒に替える。 */
    var bgmPicture by mutableStateOf(Picture.entries.find { it.name == preferences.getString(BGM_PICTURE, null) })
        private set

    fun chooseBgmPicture(picture: Picture?) {
        bgmPicture = picture
        preferences.edit { putString(BGM_PICTURE, picture?.name.orEmpty()) }
    }

    /** BGM の絵に、アプリ名と曲名を重ねるか。 */
    var bgmCaption by mutableStateOf(preferences.getBoolean(BGM_CAPTION, true))
        private set

    fun captionBgm(shows: Boolean) {
        bgmCaption = shows
        preferences.edit { putBoolean(BGM_CAPTION, shows) }
    }

    /** BGM で流す曲の ID。null なら、内蔵の全曲。 */
    var bgmSongs: Set<String>? by mutableStateOf(preferences.getStringSet(BGM_SONGS, null)?.toSet())
        private set

    fun changeBgmEvery(minutes: Int) {
        bgmMinutes = minutes
        preferences.edit { putInt(BGM_MINUTES, minutes) }
    }

    fun shuffleBgm(shuffles: Boolean) {
        bgmShuffles = shuffles
        preferences.edit { putBoolean(BGM_SHUFFLES, shuffles) }
    }

    fun varyBgm(variation: Variation?) {
        bgmVariation = variation
        preferences.edit { putString(BGM_VARIATION, variation?.id.orEmpty()) }
    }

    fun chooseBgmSongs(songs: Set<String>) {
        bgmSongs = songs
        preferences.edit { putStringSet(BGM_SONGS, songs) }
    }

    /** 音を送る MIDI 機器の名前。外した機器も覚えておき、つなぎ直した時にまた送る。 */
    var midiDestinations: Set<String> = preferences.getStringSet(MIDI_DESTINATIONS, null).orEmpty().toSet()
        private set

    /** 使わないソースの ID。センサーの有無や反応は端末で違うので、パッチには入れない。 */
    var unusedSources: Set<String> = preferences.getStringSet(UNUSED_SOURCES, null).orEmpty().toSet()
        private set

    /** 曲ごとに決めた、センサーの並び。決めていない曲は入っていない。 */
    var arrangements: Map<String, List<String>> by mutableStateOf(arrangementsOf(preferences.getString(ARRANGEMENTS, null)))
        private set

    /** 「まわりの音」を有効にしたか。ソース用のスレッドからも読む。 */
    @Volatile
    var hearsRoom = preferences.getBoolean(HEARS_ROOM, false)
        private set

    fun hearRoom() {
        hearsRoom = true
        preferences.edit { putBoolean(HEARS_ROOM, true) }
    }

    /** 使うマイクの名前。空なら、Android に任せる。 */
    var microphone by mutableStateOf(preferences.getString(MICROPHONE, null).orEmpty())
        private set

    fun useMicrophone(key: String) {
        microphone = key
        preferences.edit { putString(MICROPHONE, key) }
    }

    fun setSourceUsed(id: String, isUsed: Boolean) {
        unusedSources = if (isUsed) unusedSources - id else unusedSources + id
        preferences.edit { putStringSet(UNUSED_SOURCES, unusedSources) }
    }

    /** @param order null なら、決めていないことにする。 */
    fun arrange(song: String, order: List<String>?) {
        arrangements = if (order != null) arrangements + (song to order) else arrangements - song
        val json = JSONObject(arrangements.mapValues { JSONArray(it.value) })
        preferences.edit { putString(ARRANGEMENTS, json.toString()) }
    }

    /** 別の名前で保存した時に、並びも引き継ぐ。 */
    fun copyArrangement(from: String, to: String) {
        arrangements[from]?.let { arrange(to, it) }
    }

    fun setMidiOn(name: String, isOn: Boolean) {
        midiDestinations = if (isOn) midiDestinations + name else midiDestinations - name
        preferences.edit { putStringSet(MIDI_DESTINATIONS, midiDestinations) }
    }

    fun choosePicture(next: Picture) {
        picture = next
        preferences.edit { putString(PICTURE, next.name) }
    }

    fun restAfter(seconds: Int) {
        restSeconds = seconds
        preferences.edit { putInt(REST_SECONDS, seconds) }
    }

    fun returnTouch(returns: Boolean) {
        returnsTouch = returns
        preferences.edit { putBoolean(RETURNS_TOUCH, returns) }
    }

    fun chooseLanguage(next: Language) {
        language = next
        preferences.edit { putString(LANGUAGE, next.tag) }
    }

    fun seeGuide(hasSeen: Boolean) {
        hasSeenGuide = hasSeen
        preferences.edit { putBoolean(HAS_SEEN_GUIDE, hasSeen) }
    }

    fun continueAway(continues: Boolean) {
        continuesAway = continues
        preferences.edit { putBoolean(CONTINUES_AWAY, continues) }
    }

    fun showOutsideChords(shows: Boolean) {
        showsOutsideChords = shows
        preferences.edit { putBoolean(OUTSIDE_CHORDS, shows) }
    }
}

private fun arrangementsOf(saved: String?): Map<String, List<String>> {
    val json = JSONObject(saved ?: return emptyMap())
    return json.keys().asSequence().associateWith { song -> json.getJSONArray(song).let { ids -> List(ids.length(), ids::getString) } }
}
