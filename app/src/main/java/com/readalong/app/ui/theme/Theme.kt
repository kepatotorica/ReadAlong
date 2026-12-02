package com.readalong.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.readalong.app.data.ReaderFont
import com.readalong.app.data.ReaderTheme

private val LightColors = lightColorScheme(
    primary = Color(0xFF2E5E4E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD5E8DF),
    onPrimaryContainer = Color(0xFF0E2A21),
    secondary = Color(0xFF8A6A3B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2E3C8),
    onSecondaryContainer = Color(0xFF2C1F0C),
    background = Color(0xFFFBF9F4),
    onBackground = Color(0xFF23201B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF23201B),
    surfaceVariant = Color(0xFFF0EBE1),
    onSurfaceVariant = Color(0xFF5D574E),
    surfaceContainer = Color(0xFFF5F1E8),
    surfaceContainerHigh = Color(0xFFEDE7DC),
    outline = Color(0xFF8C8578),
    outlineVariant = Color(0xFFDCD5C8),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD3BC),
    onPrimary = Color(0xFF0B2F25),
    primaryContainer = Color(0xFF22483C),
    onPrimaryContainer = Color(0xFFCBEDE1),
    secondary = Color(0xFFE7C891),
    onSecondary = Color(0xFF3B2B10),
    background = Color(0xFF141210),
    onBackground = Color(0xFFEDE7DC),
    surface = Color(0xFF1D1A17),
    onSurface = Color(0xFFEDE7DC),
    surfaceVariant = Color(0xFF2A2621),
    onSurfaceVariant = Color(0xFFC4BCAF),
    surfaceContainer = Color(0xFF221F1B),
    surfaceContainerHigh = Color(0xFF2C2823),
    outline = Color(0xFF938C80),
    outlineVariant = Color(0xFF443F38),
    error = Color(0xFFFFB4AB),
)

private val AppTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium),
    )
}

@Composable
fun ReadAlongTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}

/** The paper colours used by the reading surface, independent of the app chrome theme. */
data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val mutedText: Color,
    val accent: Color,
)

fun readerPalette(theme: ReaderTheme): ReaderPalette = when (theme) {
    ReaderTheme.PAPER -> ReaderPalette(
        background = Color(0xFFFBF8F1),
        surface = Color(0xFFFFFFFF),
        text = Color(0xFF23201B),
        mutedText = Color(0xFF6E675D),
        accent = Color(0xFF2E5E4E),
    )

    ReaderTheme.SEPIA -> ReaderPalette(
        background = Color(0xFFF4E8D0),
        surface = Color(0xFFF8EFDC),
        text = Color(0xFF463726),
        mutedText = Color(0xFF7A674D),
        accent = Color(0xFF8A5A2B),
    )

    ReaderTheme.NIGHT -> ReaderPalette(
        background = Color(0xFF0F0F0F),
        surface = Color(0xFF181818),
        text = Color(0xFFC9C4BA),
        mutedText = Color(0xFF8C867C),
        accent = Color(0xFF8FD3BC),
    )

    ReaderTheme.SLATE -> ReaderPalette(
        background = Color(0xFF1C2126),
        surface = Color(0xFF242A30),
        text = Color(0xFFD5DBE1),
        mutedText = Color(0xFF98A2AC),
        accent = Color(0xFF8FC1F0),
    )
}

/**
 * Recolours Material components in [content] with the reading paper palette, so
 * controls that sit on the reading surface (the voice sheet, the audiobook card
 * in settings) match the theme the reader was opened with.
 */
@Composable
fun ReaderPaletteTheme(palette: ReaderPalette, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val accentTint = palette.accent.copy(alpha = 0.16f)
    val mutedTint = palette.mutedText.copy(alpha = 0.28f)
    MaterialTheme(
        colorScheme = base.copy(
            primary = palette.accent,
            onPrimary = palette.surface,
            primaryContainer = accentTint,
            onPrimaryContainer = palette.accent,
            secondary = palette.accent,
            onSecondary = palette.surface,
            secondaryContainer = accentTint,
            onSecondaryContainer = palette.accent,
            background = palette.background,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = mutedTint,
            onSurfaceVariant = palette.mutedText,
            surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surface,
            surfaceContainerHighest = mutedTint,
            outline = palette.mutedText,
            outlineVariant = palette.mutedText.copy(alpha = 0.35f),
        ),
        typography = MaterialTheme.typography,
        content = content,
    )
}

fun readerFontFamily(font: ReaderFont): FontFamily = when (font) {
    ReaderFont.SERIF -> FontFamily.Serif
    ReaderFont.SANS -> FontFamily.SansSerif
}

fun readerTextStyle(
    fontSizeSp: Int,
    lineHeightMultiplier: Float,
    font: ReaderFont,
): TextStyle = TextStyle(
    fontFamily = readerFontFamily(font),
    fontSize = fontSizeSp.sp,
    lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
    letterSpacing = 0.15.sp,
)
