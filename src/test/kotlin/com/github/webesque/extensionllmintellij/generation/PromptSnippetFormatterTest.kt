package com.github.webesque.extensionllmintellij.generation

import org.junit.Assert.assertEquals
import org.junit.Test

class PromptSnippetFormatterTest {

    @Test
    fun `normalizes whitespace`() {
        assertEquals(
            "explain this selected code",
            PromptSnippetFormatter.snippet(" explain\nthis\tselected   code "),
        )
    }

    @Test
    fun `truncates long prompt`() {
        assertEquals(
            "replace...",
            PromptSnippetFormatter.snippet("replace this long selected code", maxLength = 10),
        )
    }
}
