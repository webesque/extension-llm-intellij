package com.github.webesque.extensionllmintellij.llm

object GptOssLlmPromptStrings : LlmPromptStringSet by GenericLlmPromptStrings {
    override val DEFAULT_CODE_GENERATION_SYSTEM_PROMPT: String =
        GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT

    override val DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT: String =
        GenericLlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT

    override fun readFileMatchingErrorResult(index: Int, path: String, error: String): String =
        """
        Project lookup result $index from $READ_FILE_MATCHING_TOOL_NAME:
        Path: $path
        Error: $error
        Treat this as a completed lookup attempt. Do not repeat the same path or symbol guess unless a concrete new path is visible; continue from visible and loaded context, or ask clarification if required user choices are missing.
        """.trimIndent()
}
