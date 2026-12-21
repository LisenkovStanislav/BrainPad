package com.brainpad.feature.settings.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainpad.core.model.AppColorPalette
import com.brainpad.core.model.AppThemeMode
import com.brainpad.feature.settings.R

private object SettingsDimens {
    val xs = 4.dp
    val m = 8.dp
    val xl = 12.dp
    val screenPadding = 16.dp
    val sectionSpacing = 24.dp
    val touchTargetMin = 48.dp
    val bottomFloatingBarPadding = 92.dp
    val cardShape = RoundedCornerShape(16.dp)
}

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    SettingsScreen(
        themeMode = settings.themeMode,
        colorPalette = settings.colorPalette,
        onThemeModeChange = viewModel::onThemeModeChange,
        onColorPaletteChange = viewModel::onColorPaletteChange
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    themeMode: AppThemeMode,
    colorPalette: AppColorPalette,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onColorPaletteChange: (AppColorPalette) -> Unit
) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets.statusBars.only(WindowInsetsSides.Top),
                title = {
                    Text(
                        text = stringResource(R.string.feature_settings_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SettingsDimens.screenPadding,
                    end = SettingsDimens.screenPadding,
                    top = SettingsDimens.screenPadding,
                    bottom = innerPadding.calculateBottomPadding() + SettingsDimens.bottomFloatingBarPadding
                ),
            verticalArrangement = Arrangement.spacedBy(SettingsDimens.sectionSpacing)
        ) {
            SettingsSectionCard(title = stringResource(R.string.feature_settings_theme_section)) {
                SettingsRadioOption(
                    text = stringResource(R.string.feature_theme_system),
                    selected = themeMode == AppThemeMode.SYSTEM,
                    onClick = { onThemeModeChange(AppThemeMode.SYSTEM) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRadioOption(
                    text = stringResource(R.string.feature_theme_light),
                    selected = themeMode == AppThemeMode.LIGHT,
                    onClick = { onThemeModeChange(AppThemeMode.LIGHT) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRadioOption(
                    text = stringResource(R.string.feature_theme_dark),
                    selected = themeMode == AppThemeMode.DARK,
                    onClick = { onThemeModeChange(AppThemeMode.DARK) }
                )
            }

            SettingsSectionCard(title = stringResource(R.string.feature_settings_palette_section)) {
                SettingsRadioOption(
                    text = stringResource(R.string.feature_palette_dynamic),
                    selected = colorPalette == AppColorPalette.DYNAMIC,
                    onClick = { onColorPaletteChange(AppColorPalette.DYNAMIC) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRadioOption(
                    text = stringResource(R.string.feature_palette_default),
                    selected = colorPalette == AppColorPalette.DEFAULT,
                    onClick = { onColorPaletteChange(AppColorPalette.DEFAULT) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRadioOption(
                    text = stringResource(R.string.feature_palette_monochrome),
                    selected = colorPalette == AppColorPalette.MONOCHROME,
                    onClick = { onColorPaletteChange(AppColorPalette.MONOCHROME) }
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(SettingsDimens.m)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(horizontal = SettingsDimens.xs)
                .semantics { heading() }
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = SettingsDimens.cardShape,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Column(modifier = Modifier.selectableGroup()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsRadioOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = SettingsDimens.touchTargetMin)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton
            )
            .padding(horizontal = SettingsDimens.screenPadding, vertical = SettingsDimens.xl),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SettingsDimens.xl)
    ) {
        RadioButton(
            selected = selected,
            onClick = null
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}