package com.readalong.app.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitIntoParagraphsTest {

    /**
     * The reading position a hand scroll saves is a character offset built from a
     * paragraph's [ParagraphText.start], so every start has to point at exactly
     * that paragraph inside the chapter text.
     */
    @Test
    fun paragraphStartsPointAtTheirOwnText() {
        val text = "First one.\n\nSecond one.\nStill second.\n\n\n\nThird one."

        val paragraphs = splitIntoParagraphs(text)

        assertEquals(listOf("First one.", "Second one.\nStill second.", "Third one."), paragraphs.map { it.text })
        paragraphs.forEach { paragraph ->
            assertEquals(paragraph.text, text.substring(paragraph.start, paragraph.start + paragraph.text.length))
        }
    }

    @Test
    fun blankChapterHasNoParagraphs() {
        assertTrue(splitIntoParagraphs("  \n\n ").isEmpty())
    }
}
