package com.readalong.app.ui.reader

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.readalong.app.data.Book
import com.readalong.app.data.BookContent
import com.readalong.app.data.LibraryStore
import com.readalong.app.data.ReadingPreferences
import com.readalong.app.data.SettingsRepository
import com.readalong.app.data.SpeechPreferences
import com.readalong.app.playback.PlaybackRegistry
import com.readalong.app.playback.PlaybackService
import com.readalong.app.tts.AudiobookPlayer
import com.readalong.app.tts.NeuralSpeechEngine
import com.readalong.app.tts.PlatformSpeechEngine
import com.readalong.app.tts.PlaybackState
import com.readalong.app.tts.SpeechEngine
import com.readalong.app.tts.SpeechModelCatalog
import com.readalong.app.tts.SpeechModelRepository
import com.readalong.app.tts.SpeechScript
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns one open book: extracted content, the current chapter, its karaoke script,
 * the speech engine and saved reading position.
 */
class ReaderController(
    private val context: Context,
    val book: Book,
    private val store: LibraryStore,
    private val settings: SettingsRepository,
    private val speechModels: SpeechModelRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player = AudiobookPlayer()

    private var engine: SpeechEngine? = null
    private var engineKey: String? = null
    private var backgroundPlaybackRequested = false

    var content by mutableStateOf<BookContent?>(null)
        private set
    var isLoading by mutableStateOf(true)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var chapterIndex by mutableStateOf(0)
        private set
    var script by mutableStateOf<SpeechScript?>(null)
        private set
    var readingPreferences by mutableStateOf(ReadingPreferences())
        private set
    var speechPreferences by mutableStateOf(SpeechPreferences())
        private set
    var isPreparingVoice by mutableStateOf(false)
        private set
    var voiceError by mutableStateOf<String?>(null)
        private set
    /** Set when the reader should stop speaking by itself; null when off. */
    var sleepTimer by mutableStateOf<SleepTimer?>(null)
        private set
    var sleepRemainingSeconds by mutableStateOf(0)
        private set

    private var sleepJob: Job? = null

    val playback: StateFlow<PlaybackState> = player.state

    val chapters
        get() = content?.chapters.orEmpty()

    init {
        // One session at a time: opening another book releases the old one.
        PlaybackRegistry.register(this)?.let { replaced ->
            replaced.stopPlayback()
            replaced.close()
        }

        player.onSentenceChanged = { sentence -> saveProgress(sentence) }
        player.onChapterFinished = { advanceChapter() }

        // Speaking outlives the reader screen, so hand playback to the
        // foreground service only once audio has actually started.
        player.state
            .onEach { state ->
                if (state.isPlaying) {
                    if (!backgroundPlaybackRequested) {
                        backgroundPlaybackRequested = true
                        PlaybackService.start(context)
                    }
                } else {
                    backgroundPlaybackRequested = false
                }
            }
            .launchIn(scope)

        settings.readingPreferences
            .onEach { readingPreferences = it }
            .launchIn(scope)

        settings.speechPreferences
            .onEach { preferences ->
                speechPreferences = preferences
                player.setSpeed(preferences.speed)
                player.setVoice(currentVoice(preferences))
                if (engine != null && engineKey != (preferences.modelId ?: SYSTEM_ENGINE)) {
                    releaseEngine()
                }
            }
            .launchIn(scope)

        scope.launch { load() }
    }

    private suspend fun load() {
        isLoading = true
        loadError = null
        try {
            val loaded = store.contentFor(book)
            content = loaded
            if (loaded.chapters.isEmpty()) {
                loadError = "This book has no chapters."
                return
            }
            val saved = runCatching { settings.progressFor(book.id) }.getOrNull()
            val chapter = (saved?.chapter ?: 0).coerceIn(0, loaded.chapters.lastIndex)
            chapterIndex = chapter
            val built = SpeechScript.build(loaded.chapters[chapter].text)
            script = built
            player.load(built, (saved?.sentence ?: 0).coerceAtLeast(0), autoPlay = false)
        } catch (error: Exception) {
            loadError = error.message ?: "This book could not be opened."
        } finally {
            isLoading = false
        }
    }

    fun openChapter(index: Int, autoPlay: Boolean = false, sentence: Int = 0) {
        val list = chapters
        if (list.isEmpty()) return
        val clamped = index.coerceIn(0, list.lastIndex)
        chapterIndex = clamped
        val built = SpeechScript.build(list[clamped].text)
        script = built
        player.load(built, sentence, autoPlay)
        saveProgress(sentence)
    }

    fun nextChapter() {
        openChapter(chapterIndex + 1, autoPlay = playback.value.isPlaying)
    }

    fun previousChapter() {
        openChapter(chapterIndex - 1, autoPlay = playback.value.isPlaying)
    }

    fun togglePlayback() {
        if (playback.value.isPlaying) {
            player.pause()
            saveProgress(playback.value.sentenceIndex)
            return
        }
        if (isPreparingVoice) return
        scope.launch {
            isPreparingVoice = true
            val error = ensureEngine()
            isPreparingVoice = false
            if (error != null) {
                voiceError = error
                return@launch
            }
            voiceError = null
            player.play()
        }
    }

    /** Resumes only when paused, so a "play" command never stops playback. */
    fun resumeIfPaused() {
        if (!playback.value.isPlaying) togglePlayback()
    }

    /** Pauses only when playing, so a "pause" command never starts playback. */
    fun pauseIfPlaying() {
        if (!playback.value.isPlaying) return
        player.pause()
        saveProgress(playback.value.sentenceIndex)
    }

    fun skipToNextSentence() {
        player.next()
        saveProgress(player.state.value.sentenceIndex)
    }

    fun skipToPreviousSentence() {
        player.previous()
        saveProgress(player.state.value.sentenceIndex)
    }

    fun seekToChar(charOffset: Int) {
        val current = script ?: return
        if (current.sentences.isEmpty()) return
        val sentence = current.sentenceAt(charOffset)
        player.seekToSentence(sentence, autoPlay = playback.value.isPlaying)
        saveProgress(sentence)
    }

    fun stopPlayback() {
        player.stop()
    }

    /**
     * Stops speaking after [minutes] of wall-clock time, replacing any timer that
     * is already running. The voice fades out over the last [FADE_OUT_MILLIS] so
     * the pause does not cut a sentence off mid-word, and the session is paused
     * rather than released so the next morning can carry on from the same
     * sentence.
     */
    fun startSleepTimer(minutes: Int) {
        val duration = minutes.coerceIn(1, 240)
        sleepJob?.cancel()
        val endsAt = System.currentTimeMillis() + duration * 60_000L
        sleepTimer = SleepTimer(endsAt = endsAt, durationMinutes = duration)
        sleepRemainingSeconds = duration * 60
        player.setVolume(1f)
        sleepJob = scope.launch {
            while (true) {
                val remaining = endsAt - System.currentTimeMillis()
                if (remaining <= 0L) break
                sleepRemainingSeconds = ((remaining + 999L) / 1000L).toInt()
                if (remaining <= FADE_OUT_MILLIS) {
                    player.setVolume(remaining.toFloat() / FADE_OUT_MILLIS)
                }
                delay(1_000L)
            }
            sleepTimer = null
            sleepRemainingSeconds = 0
            sleepJob = null
            player.pause()
            player.setVolume(1f)
            saveProgress(playback.value.sentenceIndex)
        }
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        sleepTimer = null
        sleepRemainingSeconds = 0
        player.setVolume(1f)
    }

    fun dismissSpeechError() {
        voiceError = null
        player.clearError()
    }

    private suspend fun ensureEngine(): String? {
        val preferences = speechPreferences
        val key = preferences.modelId ?: SYSTEM_ENGINE
        if (engine != null && engineKey == key) {
            player.attach(engine)
            return null
        }
        releaseEngine()

        val created: SpeechEngine = if (preferences.modelId == null) {
            PlatformSpeechEngine(context)
        } else {
            val spec = SpeechModelCatalog.ttsModel(preferences.modelId)
                ?: return "That voice model is no longer available."
            if (!speechModels.isInstalled(spec)) {
                return "Download ${spec.name} in the voice settings first."
            }
            NeuralSpeechEngine(context, spec)
        }

        val error = created.prepare()
        if (error != null) {
            created.release()
            return error
        }
        engine = created
        engineKey = key
        player.attach(created)
        player.setVoice(currentVoice(preferences))
        player.setSpeed(preferences.speed)
        return null
    }

    private fun currentVoice(preferences: SpeechPreferences): String? =
        if (preferences.modelId == null) preferences.systemVoice else preferences.neuralVoice

    private fun releaseEngine() {
        player.pause()
        player.attach(null)
        engine?.release()
        engine = null
        engineKey = null
    }

    private fun saveProgress(sentence: Int) {
        val chapter = chapterIndex
        scope.launch {
            // Leaving the reader right after moving the place (a hand scroll or a
            // tap on a sentence) must not drop the save, so the write outlives the
            // session scope that close() cancels.
            withContext(NonCancellable) {
                runCatching { settings.saveProgress(book.id, chapter, sentence) }
            }
        }
    }

    private fun advanceChapter() {
        if (chapterIndex + 1 < chapters.size) {
            openChapter(chapterIndex + 1, autoPlay = true)
        } else {
            player.stop()
            saveProgress(playback.value.sentenceIndex)
        }
    }

    fun close() {
        player.release()
        engine?.release()
        engine = null
        PlaybackRegistry.clear(this)
        scope.cancel()
    }

    private companion object {
        const val SYSTEM_ENGINE = "system"

        /** How long before the deadline the voice starts fading out. */
        const val FADE_OUT_MILLIS = 30_000L
    }
}

/** The sleep timer pauses playback once [endsAt] (epoch millis) is reached. */
data class SleepTimer(
    val endsAt: Long,
    val durationMinutes: Int,
)
