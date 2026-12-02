package com.readalong.app.ui.voice

import android.content.Context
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
import androidx.compose.runtime.DisposableEffect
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
import com.readalong.app.tts.NeuralSpeechEngine
import com.readalong.app.tts.PlatformSpeechEngine
import com.readalong.app.tts.SpeechEngine
import com.readalong.app.tts.SpeechModelCatalog
import com.readalong.app.tts.SpeechModelDownloadState
import com.readalong.app.tts.SpeechModelDownloadStatus
import com.readalong.app.tts.SpeechModelRepository
import com.readalong.app.tts.SpeechModelSpec
import com.readalong.app.tts.VoiceOption
import com.readalong.app.ui.theme.ReaderPalette
import com.readalong.app.ui.theme.ReaderPaletteTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

private const val SAMPLE_SENTENCE = "Here is how this voice sounds when it reads to you."

/**
 * Engine, voice, and speed controls shared by the reader's voice sheet and the
 * settings screen, painted in the reading theme the reader was opened with.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsSection(
    preferences: SpeechPreferences,
    speechModels: SpeechModelRepository,
    palette: ReaderPalette,
    onSelectModel: (String?) -> Unit,
    onSelectSystemVoice: (String?) -> Unit,
    onSelectNeuralVoice: (String?) -> Unit,
    onSpeedChange: (Float) -> Unit,
    /** Runs before a sample speaks, so a reading voice can get out of the way. */
    onSampleStart: () -> Unit = {},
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
    val sampler = rememberVoiceSampler()

    fun previewVoice(modelId: String?, voiceId: String?) {
        // A model that is not on the device cannot speak yet.
        if (modelId != null && states[modelId]?.status != SpeechModelDownloadStatus.INSTALLED) return
        onSampleStart()
        sampler.sample(modelId, voiceId, preferences.speed)
    }

    ReaderPaletteTheme(palette) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Voice engine", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = spec == null,
                    onClick = {
                        onSelectModel(null)
                        previewVoice(null, preferences.systemVoice)
                    },
                    label = { Text("System") },
                )
                SpeechModelCatalog.ttsModels.forEach { model ->
                    FilterChip(
                        selected = spec?.id == model.id,
                        onClick = {
                            onSelectModel(model.id)
                            previewVoice(model.id, preferences.neuralVoice)
                        },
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
                    state = states[spec.id]
                        ?: SpeechModelDownloadState(totalBytes = spec.sizeBytes),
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
                        previewVoice(spec?.id, null)
                    },
                    label = { Text("Default") },
                )
                availableVoices.take(if (spec == null) 40 else 20).forEach { voice ->
                    FilterChip(
                        selected = activeVoice == voice.id,
                        onClick = {
                            if (spec == null) onSelectSystemVoice(voice.id)
                            else onSelectNeuralVoice(voice.id)
                            previewVoice(spec?.id, voice.id)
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
}

/** Keeps one preview engine for the open picker and silences it on dispose. */
@Composable
private fun rememberVoiceSampler(): VoiceSampler {
    val context = LocalContext.current
    val sampler = remember { VoiceSampler(context) }
    DisposableEffect(sampler) { onDispose { sampler.release() } }
    return sampler
}

/**
 * Speaks a short sample with the chosen voice. The engine is built here rather
 * than borrowed from the reader, so previews never disturb a playing book; a new
 * sample stops the previous one and an engine switch releases the old engine.
 */
private class VoiceSampler(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: SpeechEngine? = null
    private var engineModelId: String? = null
    private var pending: Job? = null

    fun sample(modelId: String?, voiceId: String?, speed: Float) {
        pending?.cancel()
        val current = engine
        current?.stop()
        if (current != null && engineModelId == modelId) {
            current.speak(SAMPLE_SENTENCE, speed, voiceId, { _, _ -> }, {}, {})
            return
        }
        pending = scope.launch {
            val created = when (modelId) {
                null -> PlatformSpeechEngine(appContext)
                else -> SpeechModelCatalog.ttsModel(modelId)
                    ?.let { spec -> NeuralSpeechEngine(appContext, spec) }
                    ?: return@launch
            }
            try {
                val error = created.prepare()
                // Cancelled by a newer click, or by leaving the picker.
                if (error != null || !isActive) return@launch
                engine?.release()
                engine = created
                engineModelId = modelId
                created.speak(SAMPLE_SENTENCE, speed, voiceId, { _, _ -> }, {}, {})
            } finally {
                // Only the adopted engine outlives this job.
                if (engine !== created) created.release()
            }
        }
    }

    fun release() {
        pending?.cancel()
        pending = null
        engine?.release()
        engine = null
        engineModelId = null
        scope.cancel()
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
