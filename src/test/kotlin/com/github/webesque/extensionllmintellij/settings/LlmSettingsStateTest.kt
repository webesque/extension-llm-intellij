package com.github.webesque.extensionllmintellij.settings

import com.github.webesque.extensionllmintellij.llm.LlmPromptStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmSettingsStateTest {

    @Test
    fun `provider base url is blank by default`() {
        assertEquals("", LlmSettingsState.Settings().baseUrl)
    }

    @Test
    fun `model is blank by default`() {
        assertEquals("", LlmSettingsState.Settings().model)
    }

    @Test
    fun `prompt additions are blank by default`() {
        val settings = LlmSettingsState.Settings()

        assertEquals("", settings.codeGenerationPrompt)
        assertEquals("", settings.questionAnswerPrompt)
    }

    @Test
    fun `answers window does not automatically open by default`() {
        assertFalse(LlmSettingsState.Settings().automaticallyOpenAnswersWindow)
    }

    @Test
    fun `preserves automatically open answers window setting when loading state`() {
        val service = LlmSettingsState()
        val settings = LlmSettingsState.Settings().apply {
            automaticallyOpenAnswersWindow = true
        }

        service.loadState(settings)

        assertTrue(service.state.automaticallyOpenAnswersWindow)
    }

    @Test
    fun `provider is not configured without base url`() {
        val settings = LlmSettingsState.Settings().apply {
            baseUrl = "  "
        }

        assertEquals(false, LlmSettingsState.isProviderConfigured(settings))
    }

    @Test
    fun `provider is configured with base url`() {
        val settings = LlmSettingsState.Settings().apply {
            baseUrl = "http://localhost:11434/v1"
        }

        assertEquals(true, LlmSettingsState.isProviderConfigured(settings))
    }

    @Test
    fun `uses default for blank code generation prompt`() {
        val settings = LlmSettingsState.Settings().apply {
            codeGenerationPrompt = ""
        }

        assertEquals(LlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT, LlmSettingsState.codeGenerationPrompt(settings))
    }

    @Test
    fun `appends customized code generation instructions after base prompt`() {
        val settings = LlmSettingsState.Settings().apply {
            codeGenerationPrompt = "Use the project's local style."
        }

        val prompt = LlmSettingsState.codeGenerationPrompt(settings)

        assertTrue(prompt.startsWith(LlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT))
        assertTrue(prompt.endsWith("Use the project's local style."))
        assertTrue(prompt.contains("Additional user instructions:"))
    }

    @Test
    fun `uses line-based default for code generation`() {
        val settings = LlmSettingsState.Settings().apply {
            codeGenerationPrompt = ""
        }

        val prompt = LlmSettingsState.codeGenerationPrompt(settings)

        assertTrue(prompt.contains("IDE-selected insertion point"))
        assertTrue(prompt.contains("local code snippet"))
        assertTrue(prompt.contains("Return snippet-rooted code"))
        assertFalse(prompt.contains("closest code scope"))
    }

    @Test
    fun `uses current-file default for question answering`() {
        val settings = LlmSettingsState.Settings().apply {
            questionAnswerPrompt = ""
        }

        val prompt = LlmSettingsState.questionAnswerPrompt(settings)

        assertTrue(prompt.contains("one open file"))
        assertFalse(prompt.contains("project file lookup tools"))
        assertTrue(prompt.contains("project file lookup"))
        assertTrue(prompt.contains("Infer files from imports"))
    }

    @Test
    fun `appends customized question answering instructions after base prompt`() {
        val settings = LlmSettingsState.Settings().apply {
            questionAnswerPrompt = "Answer with short bullet points."
        }

        val prompt = LlmSettingsState.questionAnswerPrompt(settings)

        assertTrue(prompt.startsWith(LlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT))
        assertTrue(prompt.endsWith("Answer with short bullet points."))
        assertTrue(prompt.contains("Additional user instructions:"))
    }

    @Test
    fun `keeps blank prompt additions when loading state`() {
        val service = LlmSettingsState()
        val settings = LlmSettingsState.Settings().apply {
            codeGenerationPrompt = ""
            questionAnswerPrompt = ""
        }

        service.loadState(settings)

        assertEquals("", service.state.codeGenerationPrompt)
        assertEquals("", service.state.questionAnswerPrompt)
    }
}
