package io.github.warleysr.dechainer.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Root backdrop for screens. In Liquid Glass mode, paints a restrained, calm atmospheric depth
 * canvas so translucent glass panels visibly catch light and contrast without hurting readability.
 * In standard themes, paints the solid theme background.
 */
@Composable
fun DechainerBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val style = LocalDechainerThemeStyle.current
    val colorScheme = MaterialTheme.colorScheme

    CompositionLocalProvider(LocalContentColor provides colorScheme.onBackground) {
        if (!style.isLiquidGlass) {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(colorScheme.background),
                content = content
            )
            return@CompositionLocalProvider
        }

        val isDark = style.isDark
        val baseTop = if (isDark) Color(0xFF071121) else Color(0xFFC7DEF5)
        val baseMid = if (isDark) Color(0xFF0B182C) else Color(0xFFDCEBF8)
        val baseBottom = if (isDark) Color(0xFF07101C) else Color(0xFFCDE4EC)
        val orbPrimary = if (isDark) Color(0xFF1E6BC9).copy(alpha = 0.56f) else Color(0xFF549CEB).copy(alpha = 0.50f)
        val orbSecondary = if (isDark) Color(0xFF108094).copy(alpha = 0.48f) else Color(0xFF47C1D4).copy(alpha = 0.44f)
        val orbTertiary = if (isDark) Color(0xFF4B47B0).copy(alpha = 0.42f) else Color(0xFF888CEB).copy(alpha = 0.38f)
        val orbHighlight = if (isDark) Color(0xFF2B5B99).copy(alpha = 0.30f) else Color(0xFFFFFFFF).copy(alpha = 0.55f)

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(baseTop, baseMid, baseBottom)))
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orbPrimary, Color.Transparent),
                            center = Offset(w * 0.14f, h * 0.14f),
                            radius = w * 0.85f
                        ),
                        radius = w * 0.85f,
                        center = Offset(w * 0.14f, h * 0.14f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orbSecondary, Color.Transparent),
                            center = Offset(w * 0.88f, h * 0.40f),
                            radius = w * 0.82f
                        ),
                        radius = w * 0.82f,
                        center = Offset(w * 0.88f, h * 0.40f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orbTertiary, Color.Transparent),
                            center = Offset(w * 0.24f, h * 0.82f),
                            radius = w * 0.84f
                        ),
                        radius = w * 0.84f,
                        center = Offset(w * 0.24f, h * 0.82f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orbHighlight, Color.Transparent),
                            center = Offset(w * 0.78f, h * 0.12f),
                            radius = w * 0.65f
                        ),
                        radius = w * 0.65f,
                        center = Offset(w * 0.78f, h * 0.12f)
                    )
                },
            content = content
        )
    }
}

/**
 * Primary grouped surface used throughout the app (inspired by Morphe Manager's grouped M3 cards).
 * Automatically adapts to Liquid Glass with translucent frosting and specular edge lighting.
 */
@Composable
fun DechainerCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    containerColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val style = LocalDechainerThemeStyle.current
    val colorScheme = MaterialTheme.colorScheme
    val resolvedContentColor = if (containerColor != null) {
        colorScheme.contentColorFor(containerColor).takeOrElse { colorScheme.onSurface }
    } else {
        colorScheme.onSurface
    }

    if (style.isLiquidGlass) {
        val fill = containerColor ?: if (style.isDark) {
            Color(0xFF16263D).copy(alpha = 0.36f)
        } else {
            Color.White.copy(alpha = 0.36f)
        }
        val topSheen = if (style.isDark) {
            Color.White.copy(alpha = 0.14f)
        } else {
            Color.White.copy(alpha = 0.45f)
        }
        val borderBrush = if (style.isDark) {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.34f),
                    Color.White.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.18f)
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.92f),
                    Color.White.copy(alpha = 0.38f),
                    Color.White.copy(alpha = 0.60f)
                )
            )
        }

        Box(
            modifier = modifier
                .clip(shape)
                .background(fill)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(topSheen, Color.Transparent),
                        endY = 160f
                    )
                )
                .border(BorderStroke(1.2.dp, borderBrush), shape)
        ) {
            CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
                Column(content = content)
            }
        }
    } else {
        val fill = containerColor ?: colorScheme.surfaceContainerLow
        val borderColor = if (style.pureBlack) {
            colorScheme.outlineVariant.copy(alpha = 0.55f)
        } else {
            colorScheme.outlineVariant.copy(alpha = 0.35f)
        }
        Surface(
            modifier = modifier,
            shape = shape,
            color = fill,
            contentColor = resolvedContentColor,
            border = BorderStroke(1.dp, borderColor)
        ) {
            Column(content = content)
        }
    }
}

/**
 * Translucent chrome container for TopAppBar / NavigationBar when Liquid Glass is active.
 */
@Composable
fun glassBarColor(): Color {
    val style = LocalDechainerThemeStyle.current
    return if (style.isLiquidGlass) {
        if (style.isDark) Color(0xFF0E1B2E).copy(alpha = 0.44f)
        else Color.White.copy(alpha = 0.36f)
    } else {
        MaterialTheme.colorScheme.surface
    }
}

@Composable
fun glassNavBarColor(): Color {
    val style = LocalDechainerThemeStyle.current
    return if (style.isLiquidGlass) {
        if (style.isDark) Color(0xFF0E1B2E).copy(alpha = 0.48f)
        else Color.White.copy(alpha = 0.40f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
}

@Composable
fun SettingsSectionHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
    )
}

@Composable
fun SettingsGroupDivider() {
    val style = LocalDechainerThemeStyle.current
    val dividerColor = if (style.isLiquidGlass) {
        if (style.isDark) Color.White.copy(alpha = 0.08f)
        else Color(0xFF1E3A5F).copy(alpha = 0.08f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = 68.dp, end = 16.dp),
        thickness = 1.dp,
        color = dividerColor
    )
}

@Composable
fun SettingsGroupItem(
    icon: ImageVector,
    headline: @Composable () -> Unit,
    supportingText: String? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    iconContainerColor: Color? = null,
    onClick: (() -> Unit)? = null
) {
    val style = LocalDechainerThemeStyle.current
    val badgeBg = iconContainerColor ?: if (style.isLiquidGlass) {
        if (style.isDark) Color.White.copy(alpha = 0.10f)
        else MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            headline()
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailingContent != null) {
            Spacer(modifier = Modifier.width(12.dp))
            trailingContent()
        }
    }
}

@Composable
fun SettingsItemTitle(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 2
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
