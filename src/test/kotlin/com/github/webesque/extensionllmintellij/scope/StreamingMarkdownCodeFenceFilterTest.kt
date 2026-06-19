package com.github.webesque.extensionllmintellij.scope

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingMarkdownCodeFenceFilterTest {

    @Test
    fun `strips streamed markdown code fence`() {
        val filter = StreamingMarkdownCodeFenceFilter()
        val output = buildString {
            append(filter.append("```kot"))
            append(filter.append("lin\nfun main() {"))
            append(filter.append("\nprintln(value)"))
            append(filter.append("\n```"))
            append(filter.finish())
        }

        assertEquals("fun main() {\nprintln(value)\n", output)
    }

    @Test
    fun `passes unfenced streamed code through`() {
        val filter = StreamingMarkdownCodeFenceFilter()
        val output = filter.append("val ") + filter.append("value = 1") + filter.finish()

        assertEquals("val value = 1", output)
    }

    @Test
    fun `strips complete fenced response at finish`() {
        val filter = StreamingMarkdownCodeFenceFilter()
        val output = filter.append("```python\nprint(value)\n```\n") + filter.finish()

        assertEquals("print(value)\n", output)
    }
}
