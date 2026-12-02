package com.readalong.app.tts

import android.content.Context
import java.io.File
import java.util.Locale

data class SpeechVoiceSpec(
    val id: String,
    val label: String,
    val locale: String,
)

/**
 * A downloadable MediaPipe text-to-speech bundle. The files are LiteRT-LM
 * bundles from Hugging Face, the same catalog FreeChat uses for its neural
 * voices. The e-reader only needs TTS, so ASR entries are omitted.
 */
data class SpeechModelSpec(
    val id: String,
    val name: String,
    val description: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val supportsGpu: Boolean,
    val voices: List<SpeechVoiceSpec>,
    val passLocaleWithExplicitVoice: Boolean = false,
) {
    val defaultVoiceId: String? get() = voices.firstOrNull()?.id
}

object SpeechModelCatalog {

    private val POCKET_VOICE_LOCALES: Map<String, String> = mapOf(
        "alba" to "en-US",
        "marius" to "en-US",
        "javert" to "en-US",
        "jean" to "en-US",
        "fantine" to "en-US",
        "cosette" to "en-US",
        "eponine" to "en-US",
        "azelma" to "en-US",
        "estelle" to "fr-FR",
        "juergen" to "de-DE",
        "lola" to "es-ES",
        "rafael" to "pt-BR",
        "giovanni" to "it-IT",
        "daan" to "nl-NL",
    )

    private val PHONON_VOICES = listOf("freya", "claire", "lukas", "sofia", "lucas")

    /** Small English model, a good default for a first audiobook download. */
    val phonon = SpeechModelSpec(
        id = "phonon-31m",
        name = "Phonon 31M",
        description = "Compact English text-to-speech with five built-in voices.",
        fileName = "phonon_int8.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/phonon-31m-en/resolve/main/phonon_int8.litertlm",
        sizeBytes = 87_205_888L,
        supportsGpu = false,
        voices = PHONON_VOICES.map { voice ->
            SpeechVoiceSpec(id = voice, label = voiceName(voice), locale = "en-US")
        },
        passLocaleWithExplicitVoice = true,
    )

    val pocketTts = SpeechModelSpec(
        id = "pocket-tts-100m",
        name = "PocketTTS 100M",
        description = "PocketTTS 100M multilingual text-to-speech " +
            "(English, French, German, Spanish, Italian, Portuguese and Dutch).",
        fileName = "pocket_tts_int8.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/pocket-tts/resolve/main/pocket_tts_int8.litertlm",
        sizeBytes = 760_061_960L,
        supportsGpu = false,
        voices = POCKET_VOICE_LOCALES.map { (voice, locale) ->
            SpeechVoiceSpec(id = voice, label = "${voiceName(voice)} ($locale)", locale = locale)
        },
        passLocaleWithExplicitVoice = true,
    )

    val ttsModels: List<SpeechModelSpec> = listOf(phonon, pocketTts)

    fun ttsModel(id: String?): SpeechModelSpec? =
        id?.let { wanted -> ttsModels.firstOrNull { it.id == wanted } }

    fun fileFor(context: Context, spec: SpeechModelSpec): File = File(
        File(File(context.filesDir, "speech"), "tts"),
        spec.fileName,
    )

    private fun voiceName(raw: String): String =
        raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
}
