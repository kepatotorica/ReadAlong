package com.readalong.app.tts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PlaybackState(
    val isPlaying: Boolean = false,
    val sentenceIndex: Int = 0,
    val sentenceCount: Int = 0,
    val wordStart: Int = -1,
    val wordEnd: Int = -1,
    val error: String? = null,
)

/**
 * Plays one chapter's [SpeechScript] one sentence at a time and publishes the
 * current word range. The reader supplies the chapter and advances to the next
 * one through [onChapterFinished].
 */
class AudiobookPlayer {

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var script: SpeechScript? = null
    private var engine: SpeechEngine? = null
    private var voiceId: String? = null
    private var speed: Float = 1f
    private var generation = 0L

    var onSentenceChanged: ((Int) -> Unit)? = null
    var onChapterFinished: (() -> Unit)? = null

    fun attach(engine: SpeechEngine?) {
        if (this.engine === engine) return
        this.engine = engine
    }

    fun setVoice(id: String?) {
        if (voiceId == id) return
        voiceId = id
        if (_state.value.isPlaying) speakCurrent()
    }

    /** Gain for the speaking voice, 0..1; the sleep timer fades it down. */
    fun setVolume(level: Float) {
        engine?.setVolume(level.coerceIn(0f, 1f))
    }

    fun setSpeed(value: Float) {
        val clamped = value.coerceIn(0.5f, 2.5f)
        if (speed == clamped) return
        speed = clamped
        if (_state.value.isPlaying) speakCurrent()
    }

    /** Replaces the current chapter and optionally starts reading at [sentenceIndex]. */
    fun load(script: SpeechScript, sentenceIndex: Int = 0, autoPlay: Boolean = false) {
        generation++
        engine?.stop()
        this.script = script
        val index = sentenceIndex.coerceIn(0, (script.sentences.size - 1).coerceAtLeast(0))
        _state.value = PlaybackState(
            isPlaying = false,
            sentenceIndex = index,
            sentenceCount = script.sentences.size,
            wordStart = -1,
            wordEnd = -1,
            error = null,
        )
        if (autoPlay) speakCurrent()
    }

    fun play() {
        if (_state.value.isPlaying) return
        if (script?.sentences.isNullOrEmpty()) return
        speakCurrent()
    }

    fun pause() {
        generation++
        engine?.stop()
        _state.update { it.copy(isPlaying = false, wordStart = -1, wordEnd = -1) }
    }

    fun seekToSentence(index: Int, autoPlay: Boolean = _state.value.isPlaying) {
        val current = script ?: return
        if (current.sentences.isEmpty()) return
        generation++
        engine?.stop()
        val clamped = index.coerceIn(0, current.sentences.lastIndex)
        _state.update {
            it.copy(
                sentenceIndex = clamped,
                wordStart = -1,
                wordEnd = -1,
                error = null,
                isPlaying = false,
            )
        }
        onSentenceChanged?.invoke(clamped)
        if (autoPlay) speakCurrent()
    }

    fun next() = seekToSentence(_state.value.sentenceIndex + 1)

    fun previous() = seekToSentence(_state.value.sentenceIndex - 1)

    fun stop() {
        generation++
        engine?.stop()
        _state.update { it.copy(isPlaying = false, wordStart = -1, wordEnd = -1, error = null) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun release() {
        stop()
        engine = null
    }

    private fun speakCurrent() {
        val current = script ?: return
        if (current.sentences.isEmpty()) {
            _state.update { it.copy(isPlaying = false) }
            return
        }
        val index = _state.value.sentenceIndex.coerceIn(0, current.sentences.lastIndex)
        val sentence = current.sentences[index]
        val activeEngine = engine
        if (activeEngine == null) {
            _state.update {
                it.copy(isPlaying = false, error = "The reading voice is not ready yet.")
            }
            return
        }
        val currentGeneration = ++generation
        _state.update {
            it.copy(
                isPlaying = true,
                sentenceIndex = index,
                wordStart = -1,
                wordEnd = -1,
                error = null,
            )
        }
        onSentenceChanged?.invoke(index)

        activeEngine.speak(
            text = sentence.text,
            speed = speed,
            voiceId = voiceId,
            onRange = { start, end ->
                if (currentGeneration == generation) {
                    wordSpan(index, start, end)?.let { span ->
                        _state.update { it.copy(wordStart = span.first, wordEnd = span.second) }
                    }
                }
            },
            onDone = {
                if (currentGeneration == generation) advance()
            },
            onError = { message ->
                if (currentGeneration == generation) {
                    _state.update { it.copy(isPlaying = false, error = message) }
                }
            },
        )
    }

    /**
     * Maps an engine-reported character range onto whole words of
     * [sentenceIndex], returning null when it does not cover any of them.
     * Engines report per-character ranges or offsets past the sentence, so
     * trusting them directly paints stray letters; snapping to the script's
     * words keeps the highlight on something that is actually spoken.
     */
    private fun wordSpan(sentenceIndex: Int, start: Int, end: Int): Pair<Int, Int>? {
        val current = script ?: return null
        val sentence = current.sentences.getOrNull(sentenceIndex) ?: return null
        val words = current.wordsOf(sentenceIndex)
        if (words.isEmpty()) return null
        val from = start.coerceIn(0, sentence.text.length)
        val to = end.coerceIn(from, sentence.text.length)
        if (to <= from) return null
        val first = current.wordAt(sentence.start + from).coerceIn(words.first, words.last)
        val last = current.wordAt(sentence.start + to - 1).coerceIn(first, words.last)
        return current.words[first].start to current.words[last].end
    }

    private fun advance() {
        val current = script ?: return
        val next = _state.value.sentenceIndex + 1
        if (next < current.sentences.size) {
            seekToSentence(next, autoPlay = true)
        } else {
            _state.update { it.copy(isPlaying = false, wordStart = -1, wordEnd = -1) }
            onChapterFinished?.invoke()
        }
    }
}
