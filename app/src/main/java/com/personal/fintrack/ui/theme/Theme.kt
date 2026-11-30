package com.personal.fintrack.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.personal.fintrack.data.ThemeMode

private val Dark = darkColorScheme(
    primary = Color(0xFF5EEAD4),
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF134E4A),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFF93C5FD),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF0F1115),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF1F232B),
    onSurfaceVariant = Color(0xFF9CA3AF),
    surfaceContainerLowest = Color(0xFF0B0D10),
    surfaceContainerLow = Color(0xFF151820),
    surfaceContainer = Color(0xFF181B22),
    surfaceContainerHigh = Color(0xFF1F232B),
    surfaceContainerHighest = Color(0xFF262B34),
    outline = Color(0xFF374151),
    outlineVariant = Color(0xFF262B34),
    error = Color(0xFFF87171),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF1D4ED8),
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFF8FAFC),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5F9),
    surfaceContainer = Color(0xFFEEF2F6),
    surfaceContainerHigh = Color(0xFFE7ECF1),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
)

/** Semantic money colours that aren't part of Material's scheme. */
@Immutable
data class MoneyColors(val income: Color, val spend: Color, val neutral: Color, val warning: Color)

val LocalMoneyColors = staticCompositionLocalOf {
    MoneyColors(Color(0xFF4ADE80), Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFFFBBF24))
}

@Composable
fun FinTrackTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val scheme = if (dark) Dark else Light
    val money = if (dark) {
        MoneyColors(Color(0xFF4ADE80), scheme.onSurface, Color(0xFF9CA3AF), Color(0xFFFBBF24))
    } else {
        MoneyColors(Color(0xFF15803D), scheme.onSurface, Color(0xFF6B7280), Color(0xFFB45309))
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalMoneyColors provides money) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
