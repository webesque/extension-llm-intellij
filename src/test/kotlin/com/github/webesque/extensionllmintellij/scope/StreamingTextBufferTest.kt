package com.github.webesque.extensionllmintellij.scope

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingTextBufferTest {

    @Test
    fun `coalesces small chunks until final flush`() {
        val buffer = StreamingTextBuffer(maxBufferedChars = 16, flushIntervalMillis = 1_000) { 0 }

        assertEquals("", buffer.append("pri"))
        assertEquals("", buffer.append("nt"))
        assertEquals("print", buffer.flush())
    }

    @Test
    fun `flushes when chunk contains a line break`() {
        val buffer = StreamingTextBuffer(maxBufferedChars = 64, flushIntervalMillis = 1_000) { 0 }

        assertEquals("", buffer.append("println"))
        assertEquals("println(value)\n", buffer.append("(value)\n"))
    }

    @Test
    fun `flushes when buffered text reaches threshold`() {
        val buffer = StreamingTextBuffer(maxBufferedChars = 5, flushIntervalMillis = 1_000) { 0 }

        assertEquals("", buffer.append("ab"))
        assertEquals("abcde", buffer.append("cde"))
    }

    @Test
    fun `flushes when enough time passed since previous flush`() {
        var now = 0L
        val buffer = StreamingTextBuffer(maxBufferedChars = 64, flushIntervalMillis = 100) { now }

        assertEquals("", buffer.append("a"))
        now = 100
        assertEquals("ab", buffer.append("b"))
    }

    @Test
    fun `drops buffered and future text after dispose`() {
        val buffer = StreamingTextBuffer(maxBufferedChars = 64, flushIntervalMillis = 1_000) { 0 }

        assertEquals("", buffer.append("partial"))
        buffer.dispose()

        assertEquals("", buffer.append(" ignored"))
        assertEquals("", buffer.flush())
    }
}
