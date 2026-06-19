package com.github.webesque.extensionllmintellij.llm

object Gemma4LlmPromptStrings : LlmPromptStringSet by GenericLlmPromptStrings {
    override val DEFAULT_CODE_GENERATION_SYSTEM_PROMPT: String =
        GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT

    override val DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT: String =
        GenericLlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT
}
