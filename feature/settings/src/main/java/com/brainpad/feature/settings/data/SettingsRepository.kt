package com.brainpad.feature.settings.data

import com.brainpad.core.model.AppColorPalette
import com.brainpad.core.model.AppThemeMode
import com.brainpad.core.model.StoredSettings
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settingsFlow: Flow<StoredSettings>
    suspend fun getSettingsSnapshot(): StoredSettings
    suspend fun saveThemeMode(mode: AppThemeMode)
    suspend fun saveColorPalette(palette: AppColorPalette)
    suspend fun saveSortOrder(isAscending: Boolean)
    suspend fun saveLastSyncTimestamp(timestampMillis: Long)
}