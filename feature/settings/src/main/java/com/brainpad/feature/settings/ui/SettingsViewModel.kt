package com.brainpad.feature.settings.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.brainpad.core.model.AppColorPalette
import com.brainpad.core.model.AppThemeMode
import com.brainpad.core.model.StoredSettings
import com.brainpad.feature.settings.data.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val settings: StateFlow<StoredSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StoredSettings()
    )

    fun onThemeModeChange(mode: AppThemeMode) {
        viewModelScope.launch {
            settingsRepository.saveThemeMode(mode)
        }
    }

    fun onColorPaletteChange(palette: AppColorPalette) {
        viewModelScope.launch {
            settingsRepository.saveColorPalette(palette)
        }
    }
}