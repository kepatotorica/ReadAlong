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
}