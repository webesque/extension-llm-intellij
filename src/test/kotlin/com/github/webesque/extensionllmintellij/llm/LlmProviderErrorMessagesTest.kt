package com.github.webesque.extensionllmintellij.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

class LlmProviderErrorMessagesTest {

    @Test
    fun `uses unreachable message for network connection failures with null message`() {
        assertEquals(
            LlmProviderErrorMessages.UNREACHABLE_PROVIDER_MESSAGE,
            LlmProviderErrorMessages.requestFailureMessage(ConnectException()),
        )
    }

    @Test
    fun `does not render null for request failures without messages`() {
        val message = LlmProviderErrorMessages.requestFailureMessage(RuntimeException())

        assertTrue(message.startsWith("Provider request failed: "))
        assertFalse(message.endsWith("null"))
    }

    @Test
    fun `uses connection closed message for empty response header failures`() {
        assertEquals(
            LlmProviderErrorMessages.CLOSED_BEFORE_HEADERS_MESSAGE,
            LlmProviderErrorMessages.requestFailureMessage(
                IOException("HTTP/1.1 header parser received no bytes"),
            ),
        )
    }
}
