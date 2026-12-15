package com.openleaf.reader.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import uniffi.openleaf_core.ReaderTheme

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B4332),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD8F3DC),
    onPrimaryContainer = Color(0xFF081C15),
    secondary = Color(0xFFB5651D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFE5CC),
    onSecondaryContainer = Color(0xFF432100),
    background = Color(0xFFFAF6EE),
    onBackground = Color(0xFF1F1B16),
    surface = Color(0xFFFFFBF4),
    onSurface = Color(0xFF1F1B16),
    surfaceVariant = Color(0xFFEEE6D8),
    onSurfaceVariant = Color(0xFF52493F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF74C69D),
    onPrimary = Color(0xFF081C15),
    primaryContainer = Color(0xFF1B4332),
    onPrimaryContainer = Color(0xFFD8F3DC),
    secondary = Color(0xFFE09F67),
    onSecondary = Color(0xFF3E1F00),
    background = Color(0xFF121311),
    onBackground = Color(0xFFEAE6DF),
    surface = Color(0xFF1A1B18),
    onSurface = Color(0xFFEAE6DF),
    surfaceVariant = Color(0xFF282A25),
    onSurfaceVariant = Color(0xFFB9B3A9),
)

data class ReaderPalette(
    val background: Color,
    val text: Color,
    val secondaryText: Color,
    val chromeBackground: Color,
    val accent: Color,
    val quoteBackground: Color,
)

fun readerPalette(theme: ReaderTheme): ReaderPalette = when (theme) {
    ReaderTheme.LIGHT -> ReaderPalette(
        background = Color(0xFFFFFFFF),
        text = Color(0xFF1A1A1A),
        secondaryText = Color(0xFF666666),
        chromeBackground = Color(0xFFF5F5F5),
        accent = Color(0xFF1B4332),
        quoteBackground = Color(0xFFF0F4F1),
    )
    ReaderTheme.SEPIA -> ReaderPalette(
        background = Color(0xFFF4ECD8),
        text = Color(0xFF3B2F21),
        secondaryText = Color(0xFF73624D),
        chromeBackground = Color(0xFFEBE0C7),
        accent = Color(0xFF8C4A19),
        quoteBackground = Color(0xFFEAE0CA),
    )
    ReaderTheme.DARK -> ReaderPalette(
        background = Color(0xFF1E1E1E),
        text = Color(0xFFDADADA),
        secondaryText = Color(0xFF9A9A9A),
        chromeBackground = Color(0xFF272727),
        accent = Color(0xFF74C69D),
        quoteBackground = Color(0xFF282B29),
    )
    ReaderTheme.AMOLED -> ReaderPalette(
        background = Color(0xFF000000),
        text = Color(0xFFD4D4D4),
        secondaryText = Color(0xFF888888),
        chromeBackground = Color(0xFF111111),
        accent = Color(0xFF74C69D),
        quoteBackground = Color(0xFF141715),
    )
}

@Composable
fun OpenLeafTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
