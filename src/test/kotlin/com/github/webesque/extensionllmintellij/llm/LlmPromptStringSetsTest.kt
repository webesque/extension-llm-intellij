package com.github.webesque.extensionllmintellij.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmPromptStringSetsTest {

    @Test
    fun `generic prompt distills model-specific project lookup and insertion constraints`() {
        val codePrompt = GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT
        val answerPrompt = GenericLlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT
        val continuationPrompt = GenericLlmPromptStrings.projectLookupContextUserPrompt(
            lookupContext = "Project file loaded by read_file_matching:\nPath: src/Foo.kt",
            originalUserPrompt = "Use Foo.VALUE.",
        )
        val recoveryPrompt = GenericLlmPromptStrings.PROJECT_LOOKUP_CONTINUATION_PROMPT
        val generationPrompt = GenericLlmPromptStrings.codeGenerationUserPrompt(
            generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" })),
        )

        assertTrue(codePrompt.contains("Return only the local code snippet"))
        assertTrue(codePrompt.contains("Return snippet-rooted code; preserve relative indentation inside the snippet."))
        assertTrue(codePrompt.contains("If project file lookup is available"))
        assertTrue(codePrompt.contains("missing project-owned facts that directly affect the snippet"))
        assertTrue(codePrompt.contains("Do not reread already-loaded files."))
        assertTrue(codePrompt.contains("Ask the user concise clarifications"))
        assertTrue(codePrompt.contains("stop using tools and return code only"))
        assertTrue(codePrompt.contains("Carry requested behavior in code"))
        assertTrue(codePrompt.contains("Preserve requested timing"))
        assertTrue(answerPrompt.contains("Use visible context first."))
        assertTrue(answerPrompt.contains("credential helpers"))
        assertTrue(answerPrompt.contains("Do not reread already-loaded files."))
        assertTrue(answerPrompt.contains("Preserve the requested answer format, exact identifiers, and literal values."))
        assertTrue(continuationPrompt.contains("Continue the original request using the gathered context above."))
        assertTrue(recoveryPrompt.contains("You stopped after project lookup without final content."))
        assertTrue(generationPrompt.contains("Context quality gate"))
        assertTrue(generationPrompt.contains("<insertion_point>"))
    }

    @Test
    fun `model prompts use generic code generation insertion target`() {
        val targetLine = "    // insert"
        val closestScopeText = """
            fun run() {
                // insert
                after()
            }
        """.trimIndent()
        val genericPrompt = GenericLlmPromptStrings.codeGenerationInsertionTarget(targetLine, closestScopeText)

        assertEquals(genericPrompt, Gemma4LlmPromptStrings.codeGenerationInsertionTarget(targetLine, closestScopeText))
        assertEquals(genericPrompt, GptOssLlmPromptStrings.codeGenerationInsertionTarget(targetLine, closestScopeText))
        assertEquals(genericPrompt, Qwen36LlmPromptStrings.codeGenerationInsertionTarget(targetLine, closestScopeText))
    }

    @Test
    fun `model prompts use generic read file matching tool description`() {
        assertEquals(GenericLlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION, Gemma4LlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION)
        assertEquals(GenericLlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION, GptOssLlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION)
        assertEquals(GenericLlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION, Qwen36LlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION)
    }

    @Test
    fun `gemma4 prompt uses generic project lookup context continuation`() {
        val prompt = Gemma4LlmPromptStrings.projectLookupContextUserPrompt(
            lookupContext = "loaded context",
            originalUserPrompt = "generate code",
        )

        assertEquals(GenericLlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION, Gemma4LlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION)
        assertEquals(GenericLlmPromptStrings.questionAnswerUserPrompt(answerRequest()), Gemma4LlmPromptStrings.questionAnswerUserPrompt(answerRequest()))
        assertEquals(GenericLlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))), Gemma4LlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))))
        assertEquals(GenericLlmPromptStrings.projectLookupContextUserPrompt("loaded context", "generate code"), prompt)
    }

    @Test
    fun `gpt oss prompt uses generic project lookup context continuation`() {
        val systemPrompt = GptOssLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT
        val continuationPrompt = GptOssLlmPromptStrings.projectLookupContextUserPrompt(
            lookupContext = "Project file loaded by read_file_matching:\nPath: src/Foo.kt",
            originalUserPrompt = "Use Foo.VALUE.",
        )

        assertEquals(GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT, systemPrompt)
        assertEquals(GenericLlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION, GptOssLlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION)
        assertEquals(GenericLlmPromptStrings.questionAnswerUserPrompt(answerRequest()), GptOssLlmPromptStrings.questionAnswerUserPrompt(answerRequest()))
        assertEquals(GenericLlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))), GptOssLlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))))
        assertEquals(GenericLlmPromptStrings.PROJECT_LOOKUP_CONTINUATION_PROMPT, GptOssLlmPromptStrings.PROJECT_LOOKUP_CONTINUATION_PROMPT)
        assertEquals(
            GenericLlmPromptStrings.projectLookupContextUserPrompt(
                lookupContext = "Project file loaded by read_file_matching:\nPath: src/Foo.kt",
                originalUserPrompt = "Use Foo.VALUE.",
            ),
            continuationPrompt,
        )
    }

    @Test
    fun `qwen36 prompt uses generic project lookup context continuation`() {
        val codePrompt = Qwen36LlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT
        val answerPrompt = Qwen36LlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT
        val continuationPrompt = Qwen36LlmPromptStrings.projectLookupContextUserPrompt(
            lookupContext = "Project file loaded by read_file_matching:\nPath: src/Foo.kt",
            originalUserPrompt = "Use Foo.VALUE.",
        )

        assertEquals(GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT, codePrompt)
        assertEquals(GenericLlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT, answerPrompt)
        assertEquals(GenericLlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION, Qwen36LlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION)
        assertEquals(GenericLlmPromptStrings.questionAnswerUserPrompt(answerRequest()), Qwen36LlmPromptStrings.questionAnswerUserPrompt(answerRequest()))
        assertEquals(GenericLlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))), Qwen36LlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))))
        assertFalse(Qwen36LlmPromptStrings.codeGenerationUserPrompt(generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" }))).contains("/no_think"))
        assertEquals(GenericLlmPromptStrings.PROJECT_LOOKUP_CONTINUATION_PROMPT, Qwen36LlmPromptStrings.PROJECT_LOOKUP_CONTINUATION_PROMPT)
        assertEquals(
            GenericLlmPromptStrings.projectLookupContextUserPrompt(
                lookupContext = "Project file loaded by read_file_matching:\nPath: src/Foo.kt",
                originalUserPrompt = "Use Foo.VALUE.",
            ),
            continuationPrompt,
        )
    }

    @Test
    fun `generation request prompts only instruct project reads when lookup is enabled`() {
        val disabledGenerationPrompt = GenericLlmPromptStrings.codeGenerationUserPrompt(generationRequest())
        val enabledGenerationPrompt = GenericLlmPromptStrings.codeGenerationUserPrompt(
            generationRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" })),
        )
        val disabledAnswerPrompt = GenericLlmPromptStrings.questionAnswerUserPrompt(answerRequest())
        val enabledAnswerPrompt = GenericLlmPromptStrings.questionAnswerUserPrompt(
            answerRequest(projectLookupTools = ProjectLookupTools(GetProjectFileTool { _, _ -> "{}" })),
        )

        assertFalse(disabledGenerationPrompt.contains("read_file_matching"))
        assertFalse(disabledGenerationPrompt.contains("<project_lookup_guidance>"))
        assertTrue(enabledGenerationPrompt.contains("<project_lookup_guidance>"))
        assertTrue(enabledGenerationPrompt.contains("Context quality gate"))
        assertEquals(disabledAnswerPrompt, enabledAnswerPrompt)
        assertFalse(enabledAnswerPrompt.contains("read_file_matching"))
    }

    @Test
    fun `generation prompt uses supplied prefix context when cursor line text is duplicated`() {
        val fileText = """
            fun first() {
                // insert
                firstOnly()
            }

            fun second() {
                beforeTarget()
                // insert
                afterTarget()
            }
        """.trimIndent()
        val prefixContext = fileText.substringBefore("    afterTarget()").trimEnd()
        val prompt = GenericLlmPromptStrings.codeGenerationUserPrompt(
            LlmGenerationRequest(
                prompt = "Insert code.",
                fileText = fileText,
                filePath = "src/Duplicate.kt",
                prefixContext = prefixContext,
                insertionTarget = GenericLlmPromptStrings.codeGenerationInsertionTarget(
                    targetLine = "    // insert",
                    closestScopeText = null,
                ),
            ),
        )
        val prefixSection = prompt
            .substringAfter("<prefix_context_ending_at_cursor_line>")
            .substringBefore("</prefix_context_ending_at_cursor_line>")

        assertTrue(prefixSection.contains("beforeTarget()"))
        assertTrue(prefixSection.contains("// insert"))
        assertFalse(prefixSection.contains("afterTarget()"))
    }

    @Test
    fun `prompt strings avoid language-specific implementation hints`() {
        val combinedPromptText = listOf(
            GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT,
            Gemma4LlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT,
            GptOssLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT,
            Qwen36LlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT,
        ).joinToString("\n")

        listOf("PHP", "generator", "yield", "iterator", "precompute").forEach { forbidden ->
            assertFalse("Prompt should not contain language-specific implementation hint: $forbidden", combinedPromptText.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun `model e2e active profile can select qwen36 at runtime`() {
        val previousProfile = System.getProperty(ModelE2eProfiles.ACTIVE_PROFILE_PROPERTY)
        try {
            System.setProperty(ModelE2eProfiles.ACTIVE_PROFILE_PROPERTY, "qwen36")

            assertEquals(ModelE2eProfiles.QWEN36, ModelE2eProfiles.active())
        } finally {
            if (previousProfile == null) {
                System.clearProperty(ModelE2eProfiles.ACTIVE_PROFILE_PROPERTY)
            } else {
                System.setProperty(ModelE2eProfiles.ACTIVE_PROFILE_PROPERTY, previousProfile)
            }
        }
    }

    private fun generationRequest(projectLookupTools: ProjectLookupTools? = null): LlmGenerationRequest =
        LlmGenerationRequest(
            prompt = "Use Foo.VALUE.",
            fileText = """
                package example

                import com.example.Foo

                fun run() {
                    // insert
                }
            """.trimIndent(),
            filePath = "src/Run.kt",
            prefixContext = """
                package example

                import com.example.Foo

                fun run() {
                    // insert
            """.trimIndent(),
            insertionTarget = GenericLlmPromptStrings.codeGenerationInsertionTarget(
                targetLine = "    // insert",
                closestScopeText = """
                    fun run() {
                        // insert
                    }
                """.trimIndent(),
            ),
            projectLookupTools = projectLookupTools,
        )

    private fun answerRequest(projectLookupTools: ProjectLookupTools? = null): LlmAnswerRequest =
        LlmAnswerRequest(
            question = "How does Foo work?",
            targetDescription = "Selected code",
            targetText = "Foo.run()",
            fileText = """
                import com.example.Foo

                fun call() = Foo.run()
            """.trimIndent(),
            filePath = "src/Run.kt",
            projectLookupTools = projectLookupTools,
        )
}
