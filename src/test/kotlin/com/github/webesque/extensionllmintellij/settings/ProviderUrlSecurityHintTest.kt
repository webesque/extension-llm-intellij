package com.github.webesque.extensionllmintellij.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderUrlSecurityHintTest {

    @Test
    fun `warns for plain http provider urls`() {
        assertTrue(ProviderUrlSecurityHint.isPlainHttpUrl("http://localhost:11434/v1"))
        assertTrue(ProviderUrlSecurityHint.isPlainHttpUrl("  HTTP://provider.test/v1"))
    }

    @Test
    fun `does not warn for https provider urls`() {
        assertFalse(ProviderUrlSecurityHint.isPlainHttpUrl("https://api.openai.com/v1"))
    }

    @Test
    fun `does not warn for blank or malformed urls`() {
        assertFalse(ProviderUrlSecurityHint.isPlainHttpUrl(""))
        assertFalse(ProviderUrlSecurityHint.isPlainHttpUrl("localhost:11434/v1"))
    }

    @Test
    fun `accepts provider urls that end at v1 api root`() {
        assertNull(ProviderBaseUrlValidation.validationMessage(""))
        assertNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com/v1"))
        assertNull(ProviderBaseUrlValidation.validationMessage("http://localhost:11434/v1/"))
        assertNull(ProviderBaseUrlValidation.validationMessage("http://provider.test/api/v1"))
    }

    @Test
    fun `normalizes provider url whitespace and trailing slash`() {
        assertEquals(
            "http://localhost:11434/v1",
            ProviderBaseUrlValidation.normalizedBaseUrl(" http://localhost:11434/v1/ "),
        )
    }

    @Test
    fun `rejects provider urls that include endpoint paths`() {
        assertNotNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com/v1/chat/completions"))
        assertNotNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com/v1/models"))
    }

    @Test
    fun `rejects provider urls that do not end in v1`() {
        assertNotNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com"))
        assertNotNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com/v2"))
        assertNotNull(ProviderBaseUrlValidation.validationMessage("localhost:11434/v1"))
    }

    @Test
    fun `rejects provider urls with query or fragment suffixes`() {
        assertNotNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com/v1?timeout=30"))
        assertNotNull(ProviderBaseUrlValidation.validationMessage("https://api.openai.com/v1#models"))
    }
}
