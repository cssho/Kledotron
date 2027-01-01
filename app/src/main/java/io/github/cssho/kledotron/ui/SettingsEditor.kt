package io.github.cssho.kledotron.ui

import android.util.Log
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import io.github.cssho.kledotron.Language
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.REST_CHOICES
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.FrameButton

/** 絵、演奏の続け方、センサー、MIDI と Cast の送り先。 */
@Composable
fun SettingsEditor(
    options: PictureOptions,
    sources: SourceRegistry,
    settings: Settings,
    midi: MidiOutput,
    playback: Playback,
    frame: LongState,
    onLanguage: (Language) -> Unit,
    onEnable: (Source) -> Unit,
    onNews: () -> Unit,
    onGuide: () -> Unit,
) {
    val links = LocalUriHandler.current
    val policyUrl = stringResource(R.string.privacy_policy_url)
    var showsLicenses by remember { mutableStateOf(false) }
    EditorSection(stringResource(R.string.settings_picture)) {
        PictureChoice(options)
    }
    EditorSection(stringResource(R.string.settings_controls)) {
        Picker(
            stringResource(R.string.settings_rest),
            settings.restSeconds,
            REST_CHOICES,
            { if (it == 0) stringResource(R.string.settings_rest_never) else stringResource(R.string.unit_seconds, it.toString()) },
            settings::restAfter,
            Modifier.fillMaxWidth(),
        )
        SwitchRow(stringResource(R.string.settings_return_touch), settings.returnsTouch, {
            settings.returnTouch(it)
            sources.returnTouch(it)
        })
    }
    PlaybackSection(settings.continuesAway, playback::setContinuesAway)
    SensorSection(sources, settings, frame, isWide = false, onEnable)
    MicrophonePicker()
    MidiSection(midi)
    CastSection()
    Picker(
        stringResource(R.string.settings_language),
        settings.language,
        Language.entries,
        // 読めない言語になっていても選び直せるように、それぞれの言語で書く。
        {
            when (it) {
                Language.SYSTEM -> stringResource(R.string.language_system)
                Language.JAPANESE -> "日本語"
                Language.ENGLISH -> "English"
            }
        },
        onLanguage,
        Modifier.fillMaxWidth(),
    )
    FrameButton(onNews, Modifier.fillMaxWidth()) { Text(stringResource(R.string.news_title)) }
    FrameButton(onGuide, Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_again)) }
    FrameButton({ links.openOrIgnore(policyUrl) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.privacy_policy)) }
    FrameButton({ showsLicenses = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.licenses)) }
    if (showsLicenses) LicenseDialog { showsLicenses = false }
}

/** ブラウザのない端末では、何もしない。 */
internal fun UriHandler.openOrIgnore(url: String) {
    try {
        openUri(url)
    } catch (error: IllegalArgumentException) {
        Log.w("Kledotron", "no app can open a link", error)
    }
}
