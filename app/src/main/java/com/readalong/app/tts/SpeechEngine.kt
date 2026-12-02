package com.readalong.app.tts

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class VoiceOption(
    val id: String,
    val label: String,
    val locale: String,
)

/**
 * One sentence at a time synthesis with character-range callbacks. Both the
 * system engine and the on-device neural models implement the same surface, so
 * karaoke highlighting does not care which backend produced the audio.
 */
interface SpeechEngine {
    val engineLabel: String
    fun voices(): List<VoiceOption>

    /** Returns null when ready, or a user-facing error message. */
    suspend fun prepare(): String?

    fun speak(
        text: String,
        speed: Float,
        voiceId: String?,
        onRange: (start: Int, end: Int) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    )

    /** Sets the playback gain, 0 (silent) to 1 (full), so audio can fade out. */
    fun setVolume(level: Float)

    fun stop()
    fun release()
}

/**
 * The device's installed text-to-speech engine. Most engines report
 * `onRangeStart`, which gives exact word timings; for engines that do not, a
 * length-proportional fallback timer keeps the highlight moving.
 */
class PlatformSpeechEngine(context: Context) : SpeechEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var tts: TextToSpeech? = null
    private var initialized = false
    private var ready = false
    private var initError: String? = null
    private val initResult = CompletableDeferred<Boolean>()

    private var generation = 0L
    private var activeUtteranceId: String? = null

    @Volatile
    private var volume = 1f
    private var activeRequest: ActiveRequest? = null
    private var fallbackJob: Job? = null

    @Volatile
    private var cachedVoices: List<VoiceOption> = emptyList()

    override val engineLabel: String
        get() = "System voice"

    private data class ActiveRequest(
        val text: String,
        val speed: Float,
        val onRange: (Int, Int) -> Unit,
        val onDone: () -> Unit,
        val onError: (String) -> Unit,
    )

    init {
        val engine = TextToSpeech(appContext) { status -> onInitialized(status) }
        tts = engine
    }

    private fun onInitialized(status: Int) {
        val engine = tts
        if (engine == null) {
            mainHandler.post { onInitialized(status) }
            return
        }
        if (status == TextToSpeech.SUCCESS) {
            runCatching { engine.setOnUtteranceProgressListener(progressListener) }
            val languageResult = runCatching { engine.setLanguage(Locale.getDefault()) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            ready = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                languageResult != TextToSpeech.LANG_NOT_SUPPORTED
            if (!ready) {
                initError = "No voice is installed for " +
                    Locale.getDefault().getDisplayName(Locale.getDefault()) +
                    ". Download voice data in the system text-to-speech settings."
            } else {
                initError = null
                cachedVoices = readVoices(engine)
            }
        } else {
            ready = false
            initError = "The system text-to-speech engine could not start. Enable one in " +
                "the system settings."
        }
        initialized = true
        initResult.complete(ready)
    }

    override fun voices(): List<VoiceOption> = cachedVoices

    override suspend fun prepare(): String? {
        if (initialized) return if (ready) null else initError
        val result = withTimeoutOrNull(12_000) { initResult.await() }
        return when {
            result == true -> null
            result == false -> initError ?: "The system text-to-speech engine is unavailable."
            else -> "The system text-to-speech engine did not start in time."
        }
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            if (utteranceId != activeUtteranceId) return
            startFallbackHighlight()
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            if (utteranceId != activeUtteranceId) return
            cancelFallbackHighlight()
            activeRequest?.onRange(start, end)
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId != activeUtteranceId) return
            cancelFallbackHighlight()
            val request = activeRequest
            activeRequest = null
            activeUtteranceId = null
            request?.onDone()
        }

        // A late error for an utterance we already replaced must not tear down
        // the sentence that is speaking now.
        override fun onError(utteranceId: String?) {
            if (utteranceId != activeUtteranceId) return
            failCurrent()
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (utteranceId != activeUtteranceId) return
            failCurrent()
        }
    }

    private fun failCurrent() {
        val request = activeRequest ?: return
        cancelFallbackHighlight()
        activeRequest = null
        activeUtteranceId = null
        request.onError(
            "Speech playback failed. Try another voice in the system text-to-speech settings.",
        )
    }

    override fun speak(
        text: String,
        speed: Float,
        voiceId: String?,
        onRange: (Int, Int) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val engine = tts
        if (engine == null || !ready) {
            onError("Text to speech is not ready yet.")
            return
        }
        cancelFallbackHighlight()
        activeRequest = null
        val id = "readalong-${++generation}"
        activeUtteranceId = id
        val request = ActiveRequest(text, speed, onRange, onDone, onError)
        activeRequest = request

        runCatching { engine.setSpeechRate(speed.coerceIn(0.5f, 2.5f)) }
        if (voiceId != null) {
            val voice = cachedVoices.firstOrNull { it.id == voiceId }
            if (voice != null) {
                runCatching {
                    engine.voices?.firstOrNull { it.name == voice.id }?.let(engine::setVoice)
                }
            }
        }
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume)
        }
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        if (result != TextToSpeech.SUCCESS) {
            activeRequest = null
            activeUtteranceId = null
            onError("Could not start speech playback.")
            return
        }
        // Some engines never call onStart; the timer is harmless if ranges arrive.
        startFallbackHighlight(request)
    }

    private fun startFallbackHighlight() {
        activeRequest?.let(::startFallbackHighlight)
    }

    private fun startFallbackHighlight(request: ActiveRequest) {
        cancelFallbackHighlight()
        fallbackJob = scope.launch {
            delay(700)
            val words = wordRanges(request.text)
            for (range in words) {
                if (activeRequest !== request) return@launch
                val start = range.first
                val end = range.last + 1
                request.onRange(start, end)
                val length = (end - start).coerceIn(1, 20)
                delay(((45 + length * 52) / request.speed.coerceAtLeast(0.5f)).toLong())
            }
        }
    }

    private fun cancelFallbackHighlight() {
        fallbackJob?.cancel()
        fallbackJob = null
    }

    private fun wordRanges(text: String): List<IntRange> {
        val result = ArrayList<IntRange>()
        var index = 0
        while (index < text.length) {
            if (text[index].isLetterOrDigit()) {
                val start = index
                index++
                while (index < text.length &&
                    (text[index].isLetterOrDigit() || text[index] == '\'' ||
                        text[index] == '\u2019' || text[index] == '-')
                ) {
                    index++
                }
                result += start until index
            } else {
                index++
            }
        }
        return result
    }

    private fun readVoices(engine: TextToSpeech): List<VoiceOption> {
        val available = runCatching { engine.voices?.toList().orEmpty() }
            .getOrDefault(emptyList())
        val usable = available
            .filterNot { voice ->
                voice.quality < Voice.QUALITY_NORMAL ||
                    voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true ||
                    voice.name.endsWith("-language", ignoreCase = true)
            }
            .ifEmpty { available }
        val counters = mutableMapOf<String, Int>()
        return usable
            .sortedWith(compareByDescending<Voice> { it.locale.language == Locale.getDefault().language }
                .thenByDescending { it.quality }
                .thenBy { it.name })
            .map { voice ->
                val localeName = voice.locale.getDisplayName(Locale.getDefault())
                    .takeIf { it.isNotBlank() } ?: voice.locale.toString()
                val number = (counters[localeName] ?: 0) + 1
                counters[localeName] = number
                VoiceOption(
                    id = voice.name,
                    label = "$localeName $number",
                    locale = voice.locale.toLanguageTag(),
                )
            }
            .take(80)
    }

    override fun setVolume(level: Float) {
        // The system engine takes gain per utterance, so a sentence that is
        // already speaking keeps its level until the player moves on.
        volume = level.coerceIn(0f, 1f)
    }

    override fun stop() {
        generation++
        activeUtteranceId = null
        activeRequest = null
        cancelFallbackHighlight()
        runCatching { tts?.stop() }
    }

    override fun release() {
        stop()
        val engine = tts
        tts = null
        ready = false
        cachedVoices = emptyList()
        if (engine != null) {
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
        }
        scope.cancel()
    }
}
