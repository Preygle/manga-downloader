package com.preygle.mangabinder.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ReaderMode(val label: String) {
    VERTICAL("Vertical scroll"),
    PAGED_LTR("Pages, left to right"),
    PAGED_RTL("Pages, right to left"),
}

data class AppSettings(
    val language: String = "en",
    val dataSaver: Boolean = false,
    val showSuggestive: Boolean = true,
    val showErotica: Boolean = false,
    val readerMode: ReaderMode = ReaderMode.VERTICAL,
    val volumeKeys: Boolean = true,
    val completeOnly: Boolean = true,
) {
    val filters: Filters
        get() = Filters(
            language = language,
            contentRatings = buildList {
                add("safe")
                if (showSuggestive) add("suggestive")
                if (showErotica) add("erotica")
            },
            completeOnly = completeOnly,
        )
}

/** Chapter languages offered in settings (MangaDex language codes). */
val LANGUAGES = listOf(
    "en" to "English", "es-la" to "Spanish (Latin America)", "es" to "Spanish", "pt-br" to "Portuguese (Brazil)",
    "fr" to "French", "de" to "German", "it" to "Italian", "ru" to "Russian", "id" to "Indonesian",
    "vi" to "Vietnamese", "tr" to "Turkish", "ar" to "Arabic", "ja" to "Japanese",
)

private val Context.dataStore by preferencesDataStore("settings")

class SettingsStore(private val context: Context) {
    private object Keys {
        val language = stringPreferencesKey("language")
        val dataSaver = booleanPreferencesKey("data_saver")
        val suggestive = booleanPreferencesKey("show_suggestive")
        val erotica = booleanPreferencesKey("show_erotica")
        val readerMode = stringPreferencesKey("reader_mode")
        val volumeKeys = booleanPreferencesKey("volume_keys")
        val completeOnly = booleanPreferencesKey("complete_only")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val new = transform(prefs.toSettings())
            prefs[Keys.language] = new.language
            prefs[Keys.dataSaver] = new.dataSaver
            prefs[Keys.suggestive] = new.showSuggestive
            prefs[Keys.erotica] = new.showErotica
            prefs[Keys.readerMode] = new.readerMode.name
            prefs[Keys.volumeKeys] = new.volumeKeys
            prefs[Keys.completeOnly] = new.completeOnly
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val defaults = AppSettings()
        return AppSettings(
            language = this[Keys.language] ?: defaults.language,
            dataSaver = this[Keys.dataSaver] ?: defaults.dataSaver,
            showSuggestive = this[Keys.suggestive] ?: defaults.showSuggestive,
            showErotica = this[Keys.erotica] ?: defaults.showErotica,
            readerMode = this[Keys.readerMode]?.let { runCatching { ReaderMode.valueOf(it) }.getOrNull() }
                ?: defaults.readerMode,
            volumeKeys = this[Keys.volumeKeys] ?: defaults.volumeKeys,
            completeOnly = this[Keys.completeOnly] ?: defaults.completeOnly,
        )
    }
}
