package br.com.lembrahora.util

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

val Context.themeDataStore by preferencesDataStore("theme")

class ThemePreferences(private val context: Context) {
    companion object {
        val MODE = stringPreferencesKey("mode")
        val ACCENT = intPreferencesKey("accent")
        val AMOLED = booleanPreferencesKey("amoled")
        val DYNAMIC = booleanPreferencesKey("dynamic")
        val CUSTOM_COLOR = intPreferencesKey("custom_color")
    }
    val theme = context.themeDataStore.data.map {
        ThemeDto(
            mode = it[MODE] ?: "SYSTEM",
            accent = it[ACCENT] ?: 0,
            amoled = it[AMOLED] ?: false,
            dynamic = it[DYNAMIC] ?: true,
            customColor = it[CUSTOM_COLOR]
        )
    }

    suspend fun save(theme: ThemeDto) {
        context.themeDataStore.edit {
            it[MODE] = theme.mode
            it[ACCENT] = theme.accent
            it[AMOLED] = theme.amoled
            it[DYNAMIC] = theme.dynamic
            if (theme.customColor == null) it.remove(CUSTOM_COLOR) else it[CUSTOM_COLOR] = theme.customColor
        }
    }
}
