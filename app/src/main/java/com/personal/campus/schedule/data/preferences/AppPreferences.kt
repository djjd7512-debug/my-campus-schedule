package com.personal.campus.schedule.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.personal.campus.schedule.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.scheduleDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showNonCurrentWeek: Boolean = false
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = intPreferencesKey("theme_mode")
        val SHOW_NON_CURRENT_WEEK = booleanPreferencesKey("show_non_current_week")
    }

    val settingsFlow: Flow<UserSettings> = context.scheduleDataStore.data.map { prefs ->
        val modeOrdinal = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.ordinal
        val mode = ThemeMode.entries.getOrElse(modeOrdinal) { ThemeMode.SYSTEM }
        UserSettings(
            themeMode = mode,
            showNonCurrentWeek = prefs[Keys.SHOW_NON_CURRENT_WEEK] ?: false
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.scheduleDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.ordinal
        }
    }

    suspend fun setShowNonCurrentWeek(enabled: Boolean) {
        context.scheduleDataStore.edit { prefs ->
            prefs[Keys.SHOW_NON_CURRENT_WEEK] = enabled
        }
    }
}
