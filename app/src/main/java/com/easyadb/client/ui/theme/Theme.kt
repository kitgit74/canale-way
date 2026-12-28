package com.easyadb.client.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

enum class AppThemeMode(val code: String) {
    DARK("dark"),
    PAPYRUS("papyrus");

    companion object {
        fun fromCode(code: String?): AppThemeMode =
            entries.firstOrNull { it.code == code } ?: DARK
    }
}

private val PapyrusColors = lightColorScheme(
    primary = Color(0xFFB4692D),
    onPrimary = Color(0xFFFFFBF2),
    background = Color(0xFFF3EAD5),
    surface = Color(0xFFFAF4E6),
    onBackground = Color(0xFF352A1D),
    onSurface = Color(0xFF352A1D),
    surfaceVariant = Color(0xFFE3D5B8),
    onSurfaceVariant = Color(0xFF705F47),
    error = Color(0xFFB9382C),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color.White,
    background = Color(0xFF0F1115),
    surface = Color(0xFF171B24),
    onBackground = Color(0xFFF3F4F6),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF252B38),
    onSurfaceVariant = Color(0xFF9CA3AF),
    error = Color(0xFFF87171),
)

@Composable
fun EasyAdbTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (themeMode == AppThemeMode.PAPYRUS) PapyrusColors else DarkColors,
        content = content
    )
}
