package com.github.webesque.extensionllmintellij.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectionPromptExtractorTest {

    @Test
    fun `extracts trimmed selected prompt`() {
        val prompt = SelectionPromptExtractor.extract(
            listOf(SelectionPromptCandidate("  add logging here  ", 42, 62)),
        )

        assertEquals(SelectionPrompt("add logging here", 42, 42, 62), prompt)
    }

    @Test
    fun `combines multiple caret selections`() {
        val prompt = SelectionPromptExtractor.extract(
            listOf(
                SelectionPromptCandidate("first prompt", 30, 42),
                SelectionPromptCandidate("second prompt", 10, 23),
            ),
        )

        assertEquals(
            SelectionPrompt("first prompt\n\nsecond prompt", 10, 10, 42, selectionCount = 2),
            prompt,
        )
    }

    @Test
    fun `ignores blank selections`() {
        val prompt = SelectionPromptExtractor.extract(
            listOf(
                SelectionPromptCandidate("   ", 10, 13),
                SelectionPromptCandidate(null, 20, 20),
            ),
        )

        assertNull(prompt)
    }
}
