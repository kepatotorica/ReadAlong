package com.readalong.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readalong.app.data.ReadingPreferences
import com.readalong.app.data.SettingsRepository
import com.readalong.app.data.SpeechPreferences
import com.readalong.app.tts.SpeechModelRepository
import com.readalong.app.ui.theme.ReaderPaletteTheme
import com.readalong.app.ui.theme.readerPalette
import com.readalong.app.ui.voice.VoiceSettingsSection
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: SettingsRepository,
    speechModels: SpeechModelRepository,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val reading by settings.readingPreferences
        .collectAsStateWithLifecycle(initialValue = ReadingPreferences())
    val speech by settings.speechPreferences
        .collectAsStateWithLifecycle(initialValue = SpeechPreferences())
    // Voice controls take the reading theme, so the picker looks the same here as
    // it does in the reader.
    val palette = readerPalette(reading.theme)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsCard(title = "Reading") {
                ReadingPreferencesControls(
                    preferences = reading,
                    onFontSize = { value -> scope.launch { settings.setFontSize(value) } },
                    onLineHeight = { value -> scope.launch { settings.setLineHeight(value) } },
                    onFont = { value -> scope.launch { settings.setFont(value) } },
                    onTheme = { value -> scope.launch { settings.setReaderTheme(value) } },
                    onKeepScreenOn = { value -> scope.launch { settings.setKeepScreenOn(value) } },
                    onFollowReading = { value -> scope.launch { settings.setFollowReading(value) } },
                )
            }

            ReaderPaletteTheme(palette) {
                SettingsCard(title = "Audiobook voice") {
                    VoiceSettingsSection(
                        preferences = speech,
                        speechModels = speechModels,
                        palette = palette,
                        onSelectModel = { id -> scope.launch { settings.setSpeechModel(id) } },
                        onSelectSystemVoice = { id -> scope.launch { settings.setSystemVoice(id) } },
                        onSelectNeuralVoice = { id -> scope.launch { settings.setNeuralVoice(id) } },
                        onSpeedChange = { value -> scope.launch { settings.setSpeechSpeed(value) } },
                    )
                }
            }

            SettingsCard(title = "About") {
                Text(
                    text = "ReadAlong opens EPUB, PDF, DOCX, ODT, FB2, RTF, HTML, Markdown " +
                        "and plain text books. Everything — including text-to-speech — runs " +
                        "on this device; no book leaves it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Audiobook mode reads one sentence at a time and highlights each " +
                        "word as it is spoken. Tap any sentence to start from there.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
