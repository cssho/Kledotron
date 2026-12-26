package io.github.cssho.kledotron

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

private const val OUTSIDE_CHORDS = "outside_chords"

/** パッチには入れない、アプリの設定。 */
class Settings(private val preferences: SharedPreferences) {
    /** 進行の編集で、スケールの外のコードも選べるようにするか。 */
    var showsOutsideChords by mutableStateOf(preferences.getBoolean(OUTSIDE_CHORDS, false))
        private set

    fun showOutsideChords(shows: Boolean) {
        showsOutsideChords = shows
        preferences.edit { putBoolean(OUTSIDE_CHORDS, shows) }
    }
}
