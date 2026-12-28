package io.github.cssho.kledotron

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * アプリの表示に使う言語。
 *
 * @param tag 端末に合わせる時は空。
 */
enum class Language(val tag: String) {
    SYSTEM(""),
    JAPANESE("ja"),
    ENGLISH("en"),
    ;

    companion object {
        /** 地域まで付いた形("ja-JP" など)も受け取る。知らない言語なら、端末に合わせる。 */
        fun of(tag: String?) = entries.firstOrNull { it != SYSTEM && it.tag == tag?.substringBefore('-') } ?: SYSTEM
    }
}

/** Android 13 からは、端末の設定の「アプリの言語」と同じものを読み書きする。 */
private val followsSystemSetting = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/** 端末の設定で変えられていたら、[settings] に写す。 */
fun Context.syncLanguage(settings: Settings) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    settings.chooseLanguage(Language.of(getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags().substringBefore(',')))
}

/** 言語を変えて、画面を描き直す。 */
fun Activity.changeLanguage(settings: Settings, language: Language) {
    if (language == settings.language) return
    settings.chooseLanguage(language)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag)
    } else {
        recreate()
    }
}

/** 選んだ言語だけを上書きする設定。上書きが要らない時は null。 */
fun languageOverride(language: Language): Configuration? {
    if (followsSystemSetting || language == Language.SYSTEM) return null
    return Configuration().apply {
        // 初期値の 1 のままだと、端末の文字の大きさまで上書きしてしまう。
        fontScale = 0f
        setLocale(Locale.forLanguageTag(language.tag))
    }
}

/** 画面の外(通知など)で文言を読む時に使う。 */
fun Context.inLanguage(language: Language): Context = languageOverride(language)?.let(::createConfigurationContext) ?: this
