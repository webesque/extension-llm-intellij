package com.github.webesque.extensionllmintellij.actions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeFileContextPolicyTest {

    @Test
    fun `does not warn at threshold`() {
        assertFalse(LargeFileContextPolicy.requiresWarning(LargeFileContextPolicy.WARNING_THRESHOLD_CHARS))
    }

    @Test
    fun `warns above threshold`() {
        assertTrue(LargeFileContextPolicy.requiresWarning(LargeFileContextPolicy.WARNING_THRESHOLD_CHARS + 1))
    }

    @Test
    fun `starts small file generation without confirmation`() {
        assertTrue(LargeFileContextPolicy.shouldStartGeneration(LargeFileContextPolicy.WARNING_THRESHOLD_CHARS, false))
    }

    @Test
    fun `does not start large file generation when warning is canceled`() {
        assertFalse(LargeFileContextPolicy.shouldStartGeneration(LargeFileContextPolicy.WARNING_THRESHOLD_CHARS + 1, false))
    }

    @Test
    fun `starts large file generation when warning is confirmed`() {
        assertTrue(LargeFileContextPolicy.shouldStartGeneration(LargeFileContextPolicy.WARNING_THRESHOLD_CHARS + 1, true))
    }

    @Test
    fun `warning mentions request context and configured provider`() {
        val message = LargeFileContextPolicy.warningMessage(LargeFileContextPolicy.WARNING_THRESHOLD_CHARS + 1)

        assertTrue(message.contains("request-specific editor context"))
        assertTrue(message.contains("content through the cursor line"))
        assertTrue(message.contains("current open file content"))
        assertTrue(message.contains("project-relative file path"))
        assertTrue(message.contains("configured provider"))
    }
}
