package com.readalong.app.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class AudiobookPlayerTest {

    /** Captures the gain the player asks its engine to apply. */
    private class RecordingEngine : SpeechEngine {
        var volume: Float? = null

        override val engineLabel: String = "test"

        override fun voices(): List<VoiceOption> = emptyList()

        override suspend fun prepare(): String? = null

        override fun speak(
            text: String,
            speed: Float,
            voiceId: String?,
            onRange: (start: Int, end: Int) -> Unit,
            onDone: () -> Unit,
            onError: (String) -> Unit,
        ) = Unit

        override fun setVolume(level: Float) {
            volume = level
        }

        override fun stop() = Unit

        override fun release() = Unit
    }

    /** Keeps the range callback of the latest utterance so a test can drive it. */
    private class CallbackEngine : SpeechEngine {
        var onRange: ((Int, Int) -> Unit)? = null

        override val engineLabel: String = "test"

        override fun voices(): List<VoiceOption> = emptyList()

        override suspend fun prepare(): String? = null

        override fun speak(
            text: String,
            speed: Float,
            voiceId: String?,
            onRange: (start: Int, end: Int) -> Unit,
            onDone: () -> Unit,
            onError: (String) -> Unit,
        ) {
            this.onRange = onRange
        }

        override fun setVolume(level: Float) = Unit

        override fun stop() = Unit

        override fun release() = Unit
    }

    @Test
    fun volumeReachesTheAttachedEngine() {
        val engine = RecordingEngine()
        val player = AudiobookPlayer()
        player.attach(engine)

        player.setVolume(0.4f)

        assertEquals(0.4f, engine.volume ?: -1f, 0.0001f)
    }

    @Test
    fun volumeIsClampedToTheAudibleRange() {
        val engine = RecordingEngine()
        val player = AudiobookPlayer()
        player.attach(engine)

        player.setVolume(2.5f)

        assertEquals(1f, engine.volume ?: -1f, 0.0001f)
    }

    @Test
    fun characterLevelRangesHighlightTheWholeWord() {
        val engine = CallbackEngine()
        val player = AudiobookPlayer()
        player.attach(engine)
        player.load(SpeechScript.build("Hello world again."), autoPlay = true)

        // Some engines report one letter at a time.
        engine.onRange?.invoke(1, 2)

        assertEquals(0, player.state.value.wordStart)
        assertEquals(5, player.state.value.wordEnd)
    }

    @Test
    fun reversedAndEmptyRangesAreIgnored() {
        val engine = CallbackEngine()
        val player = AudiobookPlayer()
        player.attach(engine)
        player.load(SpeechScript.build("Hello world again."), autoPlay = true)

        engine.onRange?.invoke(4, 1)
        engine.onRange?.invoke(3, 3)

        assertEquals(-1, player.state.value.wordStart)
        assertEquals(-1, player.state.value.wordEnd)
    }

    @Test
    fun rangesPastTheSentenceStayInsideItsWords() {
        val engine = CallbackEngine()
        val player = AudiobookPlayer()
        player.attach(engine)
        val script = SpeechScript.build("Hello world again. Second sentence here.")
        player.load(script, autoPlay = true)
        val sentence = script.sentences[0]

        engine.onRange?.invoke(-40, 4_000)

        assertEquals(sentence.start, player.state.value.wordStart)
        assertEquals(script.words.last { it.end <= sentence.end }.end, player.state.value.wordEnd)
    }

    @Test
    fun rangesFromThePreviousSentenceAreDropped() {
        val engine = CallbackEngine()
        val player = AudiobookPlayer()
        player.attach(engine)
        player.load(SpeechScript.build("Hello world again. Second sentence here."), autoPlay = true)
        val staleRange = engine.onRange

        player.next()
        assertEquals(-1, player.state.value.wordStart)

        // A callback that was already in flight for the previous sentence.
        staleRange?.invoke(0, 5)

        assertEquals(-1, player.state.value.wordStart)
        assertEquals(-1, player.state.value.wordEnd)
    }
}