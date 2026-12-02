package com.readalong.app.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readalong.app.data.SpeechPreferences
import com.readalong.app.tts.PlatformSpeechEngine
import com.readalong.app.tts.SpeechModelCatalog
import com.readalong.app.tts.SpeechModelDownloadState
import com.readalong.app.tts.SpeechModelDownloadStatus
import com.readalong.app.tts.SpeechModelRepository
import com.readalong.app.tts.SpeechModelSpec
import com.readalong.app.tts.VoiceOption
import java.util.Locale

/**
 * Engine, voice, and speed controls shared by the reader's voice sheet and the
 * settings screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsSection(
    preferences: SpeechPreferences,
    speechModels: SpeechModelRepository,
    onSelectModel: (String?) -> Unit,
    onSelectSystemVoice: (String?) -> Unit,
    onSelectNeuralVoice: (String?) -> Unit,
    onSpeedChange: (Float) -> Unit,
) {
    val states by speechModels.states.collectAsStateWithLifecycle()
    val spec = SpeechModelCatalog.ttsModel(preferences.modelId)
    val systemVoices = rememberSystemVoices(enabled = spec == null)
    val availableVoices: List<VoiceOption> = if (spec == null) {
        systemVoices
    } else {
        spec.voices.map { VoiceOption(id = it.id, label = it.label, locale = it.locale) }
    }
    val activeVoice = if (spec == null) preferences.systemVoice else preferences.neuralVoice

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Voice engine", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = spec == null,
                onClick = { onSelectModel(null) },
                label = { Text("System") },
            )
            SpeechModelCatalog.ttsModels.forEach { model ->
                FilterChip(
                    selected = spec?.id == model.id,
                    onClick = { onSelectModel(model.id) },
                    label = { Text(model.name) },
                )
            }
        }
        Text(
            text = if (spec == null) {
                "Uses the text-to-speech engine and voices installed in Android settings."
            } else {
                "${spec.description} Neural voices run entirely on this device."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (spec != null) {
            ModelDownloadControl(
                spec = spec,
                state = states[spec.id] ?: SpeechModelDownloadState(totalBytes = spec.sizeBytes),
                repository = speechModels,
            )
        }

        Text(
            text = if (spec == null) {
                if (availableVoices.isEmpty()) "Loading system voices…"
                else "Voice"
            } else {
                "Voice"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = activeVoice == null,
                onClick = {
                    if (spec == null) onSelectSystemVoice(null) else onSelectNeuralVoice(null)
                },
                label = { Text("Default") },
            )
            availableVoices.take(if (spec == null) 40 else 20).forEach { voice ->
                FilterChip(
                    selected = activeVoice == voice.id,
                    onClick = {
                        if (spec == null) onSelectSystemVoice(voice.id)
                        else onSelectNeuralVoice(voice.id)
                    },
                    label = { Text(voice.label) },
                )
            }
        }

        var speed by remember(preferences.speed) { mutableFloatStateOf(preferences.speed) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Reading speed",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.US, "%.1f×", speed),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = speed,
            onValueChange = { speed = it },
            onValueChangeFinished = { onSpeedChange(speed) },
            valueRange = 0.5f..2.5f,
            steps = 19,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ModelDownloadControl(
    spec: SpeechModelSpec,
    state: SpeechModelDownloadState,
    repository: SpeechModelRepository,
) {
    when (state.status) {
        SpeechModelDownloadStatus.INSTALLED -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Installed · ${formatBytes(state.totalBytes)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { repository.delete(spec) }) { Text("Delete") }
        }

        SpeechModelDownloadStatus.DOWNLOADING -> Column {
            LinearProgressIndicator(
                progress = { state.fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatBytes(state.downloadedBytes)} of " +
                        "${formatBytes(state.totalBytes)} · " +
                        "${(state.fraction * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { repository.cancelDownload(spec) }) { Text("Cancel") }
            }
        }

        SpeechModelDownloadStatus.FAILED -> Column {
            Text(
                text = state.errorMessage ?: "Download failed. Try again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { repository.download(spec) }) { Text("Try again") }
        }

        SpeechModelDownloadStatus.NOT_INSTALLED -> Button(
            onClick = { repository.download(spec) },
        ) {
            Text("Download (${formatBytes(spec.sizeBytes)})")
        }
    }
}

/** Loads the device's engine voices without creating a long-lived engine. */
@Composable
private fun rememberSystemVoices(enabled: Boolean): List<VoiceOption> {
    val context = LocalContext.current
    val voices by produceState(initialValue = emptyList<VoiceOption>(), enabled) {
        if (!enabled) {
            value = emptyList()
            return@produceState
        }
        val engine = PlatformSpeechEngine(context)
        try {
            if (engine.prepare() == null) value = engine.voices()
        } finally {
            engine.release()
        }
    }
    return voices
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    else -> String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
}
