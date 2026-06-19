package com.github.webesque.extensionllmintellij.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmAnswerPromptFormatterTest {

    @Test
    fun `formats selected text question request without code insertion instructions`() {
        val prompt = LlmAnswerPromptFormatter.userPrompt(
            LlmAnswerRequest(
                question = "Why can this return null?",
                targetDescription = "Selected text/code",
                targetText = "return values.firstOrNull()",
                fileText = "fun first(values: List<String>) = values.firstOrNull()",
                filePath = "src/Example.kt",
            ),
        )

        assertTrue(prompt.contains("User question:\nWhy can this return null?"))
        assertTrue(prompt.contains("Project-relative file path:\nsrc/Example.kt"))
        assertTrue(prompt.contains("Open file content:\nfun first(values: List<String>) = values.firstOrNull()"))
        assertTrue(prompt.contains("Question target:\nSelected text/code"))
        assertTrue(prompt.contains("Target text/code:\nreturn values.firstOrNull()"))
        assertFalse(prompt.contains("code scope"))
        assertFalse(prompt.contains("Generate code for the insertion target"))
    }

    @Test
    fun `does not duplicate full file when entire file is the question target`() {
        val fileText = "fun first(values: List<String>) = values.firstOrNull()"
        val prompt = LlmAnswerPromptFormatter.userPrompt(
            LlmAnswerRequest(
                question = "Explain this file.",
                targetDescription = "Entire file",
                targetText = fileText,
                fileText = fileText,
                filePath = "src/Example.kt",
            ),
        )

        assertTrue(prompt.contains("Question target:\nEntire file"))
        assertTrue(prompt.contains("Target text/code:\n(same as current open file content above)"))
    }

    @Test
    fun `does not embed lookup tool instructions or schema in user prompt`() {
        val prompt = LlmAnswerPromptFormatter.userPrompt(
            LlmAnswerRequest(
                question = "Where is this template defined?",
                targetDescription = "Selected text/code",
                targetText = "render(\"account/index.html.twig\")",
                fileText = "render(\"account/index.html.twig\")",
                filePath = "src/Controller/AccountController.php",
                projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }),
            ),
        )

        assertFalse(prompt.contains("Project lookup note:"))
        assertFalse(prompt.contains("Available tools"))
        assertFalse(prompt.contains("\"type\":\"function\""))
        assertFalse(prompt.contains("read_file_matching"))
    }
}
