package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.AppThemePreset
import io.github.warleysr.dechainer.data.ThemeMode
import io.github.warleysr.dechainer.data.ThemeSettings
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.SettingsGroupItem
import io.github.warleysr.dechainer.ui.theme.SettingsItemTitle
import io.github.warleysr.dechainer.ui.theme.SettingsSectionHeader
import io.github.warleysr.dechainer.ui.theme.resolveColorScheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen() {
    val context = LocalContext.current
    val config by ThemeSettings.config.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (config.mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val dynamicSupported = ThemeSettings.isDynamicColorSupported()
    val materialYouEnabled = config.preset == AppThemePreset.MATERIAL_YOU

    val customThemes = listOf(
        AppThemePreset.LIQUID_GLASS,
        AppThemePreset.DEFAULT,
        AppThemePreset.SLATE,
        AppThemePreset.TERRACOTTA
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SettingsSectionHeader(
                title = stringResource(R.string.theme_mode_section),
                modifier = Modifier.padding(horizontal = 0.dp)
            )
            DechainerCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val modes = listOf(
                        Triple(ThemeMode.SYSTEM, R.string.theme_mode_system, Icons.Outlined.SettingsBrightness),
                        Triple(ThemeMode.LIGHT, R.string.theme_mode_light, Icons.Outlined.LightMode),
                        Triple(ThemeMode.DARK, R.string.theme_mode_dark, Icons.Outlined.DarkMode)
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        modes.forEachIndexed { index, (mode, labelRes, icon) ->
                            SegmentedButton(
                                selected = config.mode == mode,
                                onClick = { ThemeSettings.setMode(context, mode) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                                icon = {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        if (dynamicSupported) {
            item {
                SettingsSectionHeader(
                    title = stringResource(R.string.theme_material_you_section),
                    modifier = Modifier.padding(horizontal = 0.dp)
                )
                DechainerCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsGroupItem(
                        icon = Icons.Outlined.AutoAwesome,
                        headline = { SettingsItemTitle(stringResource(R.string.theme_material_you)) },
                        supportingText = stringResource(R.string.theme_material_you_desc),
                        trailingContent = {
                            Switch(
                                checked = materialYouEnabled,
                                onCheckedChange = { enabled ->
                                    ThemeSettings.setPreset(
                                        context,
                                        if (enabled) AppThemePreset.MATERIAL_YOU else AppThemePreset.DEFAULT
                                    )
                                }
                            )
                        },
                        onClick = {
                            ThemeSettings.setPreset(
                                context,
                                if (!materialYouEnabled) AppThemePreset.MATERIAL_YOU else AppThemePreset.DEFAULT
                            )
                        }
                    )
                }
            }
        }

        item {
            SettingsSectionHeader(
                title = stringResource(R.string.theme_custom_section),
                modifier = Modifier.padding(horizontal = 0.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                customThemes.chunked(2).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            ThemePresetTile(
                                preset = preset,
                                selected = config.preset == preset,
                                isDark = isDark,
                                onClick = { ThemeSettings.setPreset(context, preset) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowPresets.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        item {
            SettingsSectionHeader(
                title = stringResource(R.string.theme_display_section),
                modifier = Modifier.padding(horizontal = 0.dp)
            )
            val pureBlackAvailable = config.preset != AppThemePreset.LIQUID_GLASS
            DechainerCard(modifier = Modifier.fillMaxWidth()) {
                SettingsGroupItem(
                    icon = Icons.Outlined.Contrast,
                    headline = { SettingsItemTitle(stringResource(R.string.theme_pure_black)) },
                    supportingText = stringResource(
                        if (pureBlackAvailable) R.string.theme_pure_black_desc
                        else R.string.theme_pure_black_glass_note
                    ),
                    trailingContent = {
                        Switch(
                            checked = config.pureBlack && pureBlackAvailable,
                            enabled = pureBlackAvailable,
                            onCheckedChange = { ThemeSettings.setPureBlack(context, it) }
                        )
                    },
                    onClick = if (pureBlackAvailable) {
                        { ThemeSettings.setPureBlack(context, !config.pureBlack) }
                    } else null
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ThemePresetTile(
    preset: AppThemePreset,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val previewScheme = resolveColorScheme(preset = preset, darkTheme = isDark, pureBlack = false)
    val shape = RoundedCornerShape(20.dp)
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    val borderWidth = if (selected) 2.dp else 1.dp

    DechainerCard(
        modifier = modifier
            .clip(shape)
            .border(BorderStroke(borderWidth, borderColor), shape)
            .clickable(onClick = onClick),
        shape = shape
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Tactile miniature preview of the theme's surface + accent + card language
            ThemePreviewThumbnail(
                preset = preset,
                isDark = isDark,
                background = previewScheme.background,
                surface = previewScheme.surfaceContainerLow,
                primary = previewScheme.primary,
                secondary = previewScheme.secondaryContainer,
                selected = selected
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(presetTitleRes(preset)),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(presetDescRes(preset)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ThemePreviewThumbnail(
    preset: AppThemePreset,
    isDark: Boolean,
    background: Color,
    surface: Color,
    primary: Color,
    secondary: Color,
    selected: Boolean
) {
    val thumbShape = RoundedCornerShape(14.dp)
    val isGlass = preset == AppThemePreset.LIQUID_GLASS

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(thumbShape)
            .then(
                if (isGlass) {
                    val colors = if (isDark) {
                        listOf(Color(0xFF102442), Color(0xFF0A1424), Color(0xFF133845))
                    } else {
                        listOf(Color(0xFFD0E4FA), Color(0xFFEAF2FC), Color(0xFFCDE9EE))
                    }
                    Modifier.background(Brush.linearGradient(colors))
                } else {
                    Modifier.background(background)
                }
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                shape = thumbShape
            )
            .padding(10.dp)
    ) {
        // Miniature card inside the preview
        val miniCardShape = RoundedCornerShape(10.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .align(Alignment.BottomStart)
                .clip(miniCardShape)
                .background(
                    if (isGlass) {
                        if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.68f)
                    } else {
                        surface
                    }
                )
                .then(
                    if (isGlass) {
                        Modifier.border(
                            1.dp,
                            Color.White.copy(alpha = if (isDark) 0.30f else 0.85f),
                            miniCardShape
                        )
                    } else Modifier
                )
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(primary)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(secondary)
                )
            }
        }

        // Top-left accent bar
        Box(
            modifier = Modifier
                .width(34.dp)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(primary.copy(alpha = 0.85f))
                .align(Alignment.TopStart)
        )

        if (selected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .align(Alignment.TopEnd),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

private fun presetTitleRes(preset: AppThemePreset): Int = when (preset) {
    AppThemePreset.LIQUID_GLASS -> R.string.theme_preset_liquid_glass
    AppThemePreset.DEFAULT -> R.string.theme_preset_default
    AppThemePreset.SLATE -> R.string.theme_preset_slate
    AppThemePreset.TERRACOTTA -> R.string.theme_preset_terracotta
    AppThemePreset.MATERIAL_YOU -> R.string.theme_material_you
}

private fun presetDescRes(preset: AppThemePreset): Int = when (preset) {
    AppThemePreset.LIQUID_GLASS -> R.string.theme_preset_liquid_glass_desc
    AppThemePreset.DEFAULT -> R.string.theme_preset_default_desc
    AppThemePreset.SLATE -> R.string.theme_preset_slate_desc
    AppThemePreset.TERRACOTTA -> R.string.theme_preset_terracotta_desc
    AppThemePreset.MATERIAL_YOU -> R.string.theme_material_you_desc
}
