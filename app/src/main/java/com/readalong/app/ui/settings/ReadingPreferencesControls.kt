package com.readalong.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.readalong.app.data.ReaderFont
import com.readalong.app.data.ReaderTheme
import com.readalong.app.data.ReadingPreferences
import com.readalong.app.ui.theme.ReaderPaletteTheme
import com.readalong.app.ui.theme.readerPalette
import com.readalong.app.ui.theme.readerTextStyle
import kotlin.math.roundToInt

private fun readerThemeLabel(theme: ReaderTheme): String = when (theme) {
    ReaderTheme.PAPER -> "Paper"
    ReaderTheme.SEPIA -> "Sepia"
    ReaderTheme.NIGHT -> "Night"
    ReaderTheme.SLATE -> "Slate"
}

/**
 * A miniature reading page in the selected paper theme, so the page colours, the
 * text style and the reading highlight can be judged without opening a book.
 */
@Composable
private fun ReadingThemePreview(
    theme: ReaderTheme,
    fontSizeSp: Int,
    lineHeight: Float,
    font: ReaderFont,
) {
    val palette = readerPalette(theme)
    ReaderPaletteTheme(palette) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Preview · ${readerThemeLabel(theme)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Text(
                    text = sampleParagraph(palette.accent),
                    style = readerTextStyle(fontSizeSp, lineHeight, font),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

/** Sample book text with the same sentence and word highlight the reader draws. */
private fun sampleParagraph(accent: Color) = buildAnnotatedString {
    append("The lamp was still burning as she turned ")
    withStyle(SpanStyle(background = accent.copy(alpha = 0.11f))) {
        append("the ")
        withStyle(SpanStyle(background = accent.copy(alpha = 0.30f), fontWeight = FontWeight.Medium)) {
            append("last")
        }
        append(" page")
    }
    append(" of the book.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadingPreferencesControls(
    preferences: ReadingPreferences,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Float) -> Unit,
    onFont: (ReaderFont) -> Unit,
    onTheme: (ReaderTheme) -> Unit,
    onKeepScreenOn: (Boolean) -> Unit,
    onFollowReading: (Boolean) -> Unit,
) {
    var fontSize by remember(preferences.fontSizeSp) {
        mutableIntStateOf(preferences.fontSizeSp)
    }
    var lineHeight by remember(preferences.lineHeight) {
        mutableFloatStateOf(preferences.lineHeight)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Text size",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${fontSize}sp",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = fontSize.toFloat(),
            onValueChange = { fontSize = it.roundToInt().coerceIn(13, 34) },
            onValueChangeFinished = { onFontSize(fontSize) },
            valueRange = 13f..34f,
            steps = 20,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Line spacing",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(java.util.Locale.US, "%.2f×", lineHeight),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = lineHeight,
            onValueChange = { lineHeight = it },
            onValueChangeFinished = { onLineHeight(lineHeight) },
            valueRange = 1.15f..2.2f,
            modifier = Modifier.fillMaxWidth(),
        )

        Text("Typeface", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = preferences.font == ReaderFont.SERIF,
                onClick = { onFont(ReaderFont.SERIF) },
                label = { Text("Serif") },
            )
            FilterChip(
                selected = preferences.font == ReaderFont.SANS,
                onClick = { onFont(ReaderFont.SANS) },
                label = { Text("Sans") },
            )
        }

        Text("Page theme", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderTheme.entries.forEach { theme ->
                FilterChip(
                    selected = preferences.theme == theme,
                    onClick = { onTheme(theme) },
                    label = { Text(readerThemeLabel(theme)) },
                )
            }
        }
        ReadingThemePreview(
            theme = preferences.theme,
            fontSizeSp = fontSize,
            lineHeight = lineHeight,
            font = preferences.font,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Keep the screen on", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "While this book is open.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = preferences.keepScreenOn,
                onCheckedChange = onKeepScreenOn,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Follow the reading", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "Keep the spoken sentence centred. Scrolling by hand pauses this " +
                        "for 10 seconds.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = preferences.followReading,
                onCheckedChange = onFollowReading,
            )
        }
    }
}
