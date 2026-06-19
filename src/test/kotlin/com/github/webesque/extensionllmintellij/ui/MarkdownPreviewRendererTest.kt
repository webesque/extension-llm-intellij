package com.github.webesque.extensionllmintellij.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownPreviewRendererTest {

    @Test
    fun `renders common markdown constructs`() {
        val html = MarkdownPreviewRenderer.toHtml(
            """
            ## Result

            - Uses `value`
            - Keeps **important** text

            ```kotlin
            if (value < 1) return
            ```
            """.trimIndent(),
        )

        assertTrue(html.contains("<h2>Result</h2>"))
        assertTrue(html.contains("<li>Uses <code>value</code></li>"))
        assertTrue(html.contains("<strong>important</strong>"))
        assertTrue(html.contains("if (value &lt; 1) return"))
    }
}
