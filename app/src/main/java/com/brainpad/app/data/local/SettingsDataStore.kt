package com.brainpad.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.brainpad.app.model.AppColorPalette
import com.brainpad.app.model.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

val Context.brainPadDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "brainpad_settings"
)

data class StoredSettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val colorPalette: AppColorPalette = AppColorPalette.DYNAMIC,
    val isAscendingSort: Boolean = false,
    val lastSyncTimestamp: Long? = null
)

interface SettingsStorage {
    val settingsFlow: Flow<StoredSettings>
    suspend fun getSettingsSnapshot(): StoredSettings
    suspend fun saveThemeMode(mode: AppThemeMode)
    suspend fun saveColorPalette(palette: AppColorPalette)
    suspend fun saveSortOrder(isAscending: Boolean)
    suspend fun saveLastSyncTimestamp(timestampMillis: Long)
}

class PreferencesSettingsStorage(
    private val dataStore: DataStore<Preferences>
) : SettingsStorage {

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_COLOR_PALETTE = stringPreferencesKey("color_palette")
        private val KEY_SORT_ASC = booleanPreferencesKey("sort_ascending")
        private val KEY_LAST_SYNC = longPreferencesKey("last_sync_timestamp")
    }

    override val settingsFlow: Flow<StoredSettings> = dataStore.data.map { prefs ->
        val theme = prefs[KEY_THEME_MODE]
            ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.SYSTEM
        val palette = prefs[KEY_COLOR_PALETTE]
            ?.let { runCatching { AppColorPalette.valueOf(it) }.getOrNull() }
            ?: AppColorPalette.DYNAMIC
        val sortAsc = prefs[KEY_SORT_ASC] ?: false
        val lastSync = prefs[KEY_LAST_SYNC]
        StoredSettings(
            themeMode = theme,
            colorPalette = palette,
            isAscendingSort = sortAsc,
            lastSyncTimestamp = lastSync
        )
    }

    override suspend fun getSettingsSnapshot(): StoredSettings = settingsFlow.first()

    override suspend fun saveThemeMode(mode: AppThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    override suspend fun saveColorPalette(palette: AppColorPalette) {
        dataStore.edit { prefs ->
            prefs[KEY_COLOR_PALETTE] = palette.name
        }
    }

    override suspend fun saveSortOrder(isAscending: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SORT_ASC] = isAscending
        }
    }

    override suspend fun saveLastSyncTimestamp(timestampMillis: Long) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC] = timestampMillis
        }
    }
}

class InMemorySettingsStorage(
    initial: StoredSettings = StoredSettings()
) : SettingsStorage {
    private val state = MutableStateFlow(initial)
    override val settingsFlow: Flow<StoredSettings> = state

    override suspend fun getSettingsSnapshot(): StoredSettings = state.value

    override suspend fun saveThemeMode(mode: AppThemeMode) {
        state.value = state.value.copy(themeMode = mode)
    }

    override suspend fun saveColorPalette(palette: AppColorPalette) {
        state.value = state.value.copy(colorPalette = palette)
    }

    override suspend fun saveSortOrder(isAscending: Boolean) {
        state.value = state.value.copy(isAscendingSort = isAscending)
    }

    override suspend fun saveLastSyncTimestamp(timestampMillis: Long) {
        state.value = state.value.copy(lastSyncTimestamp = timestampMillis)
    }
}