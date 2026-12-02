package com.readalong.app

import com.readalong.app.tts.SpeechScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechScriptTest {

    @Test
    fun wordOffsetsPointAtTheOriginalText() {
        val text = "Hello, world! This is a test.\n\nA new paragraph ends here."
        val script = SpeechScript.build(text)

        assertEquals(3, script.sentences.size)
        assertTrue(script.words.isNotEmpty())
        for (word in script.words) {
            assertEquals(word.text, text.substring(word.start, word.end))
        }
        assertEquals("Hello", script.words.first().text)
    }

    @Test
    fun abbreviationsDoNotEndSentences() {
        val script = SpeechScript.build("Mr. Smith paid 3.50 dollars. Dr. Jones left.")

        assertEquals(2, script.sentences.size)
        assertEquals("Mr. Smith paid 3.50 dollars.", script.sentences[0].text)
    }

    @Test
    fun sentenceLookupClampsToTheChapter() {
        val script = SpeechScript.build("One. Two. Three.")

        assertEquals(0, script.sentenceAt(0))
        assertEquals(1, script.sentenceAt(5))
        assertEquals(2, script.sentenceAt(10_000))
    }

    @Test
    fun longSentencesAreSplitForResponsiveHighlighting() {
        val long = (1..120).joinToString(" ") { "word$it" } + "."
        val script = SpeechScript.build(long)

        assertTrue(script.sentences.size > 1)
        for (sentence in script.sentences) {
            assertTrue(sentence.text.length <= 300)
            assertTrue(sentence.text.isNotBlank())
        }
        assertEquals(120, script.words.size)
    }

    @Test
    fun wordLookupReturnsTheWordUnderTheCursor() {
        val text = "Alpha beta gamma."
        val script = SpeechScript.build(text)
        val beta = script.words[1]

        assertEquals(1, script.wordAt(beta.start))
        assertEquals(1, script.wordAt(beta.end - 1))
    }

    @Test
    fun newParagraphAlwaysStartsANewSentence() {
        val text = "No final punctuation here\n\nBut this is separate."
        val script = SpeechScript.build(text)

        assertEquals(2, script.sentences.size)
        assertTrue(script.sentences[1].text.startsWith("But"))
    }
}
