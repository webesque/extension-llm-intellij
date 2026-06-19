package com.github.webesque.extensionllmintellij.llm

object Qwen36LlmPromptStrings : LlmPromptStringSet by GenericLlmPromptStrings {
    override val DEFAULT_CODE_GENERATION_SYSTEM_PROMPT: String =
        GenericLlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT

    override val DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT: String =
        GenericLlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT

    override fun readFileMatchingLoadedFile(path: String, fileContent: String, truncated: Boolean): String {
        val base = GenericLlmPromptStrings.readFileMatchingLoadedFile(
            path = path,
            fileContent = fileContent,
            truncated = truncated,
        )
        val identifiers = exactSourceIdentifiers(fileContent)
        if (identifiers.isEmpty()) {
            return base
        }

        return """
            $base

            Exact source identifier allow-list loaded from $path:
            ${identifiers.joinToString("\n") { "- ${it.kind}: ${it.token}" }}
            Copy these tokens exactly when used in final code. Function call tokens already include the required opening parenthesis. Do not call an unlisted similar project-owned function name from this file.
        """.trimIndent()
    }

    private fun exactSourceIdentifiers(fileContent: String): List<SourceIdentifier> {
        val identifiers = mutableListOf<SourceIdentifier>()
        Regex("""\bfun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
            .findAll(fileContent)
            .forEach { identifiers += SourceIdentifier("function call token", "${it.groupValues[1]}(") }
        Regex("""\bconst\s+val\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
            .findAll(fileContent)
            .forEach { identifiers += SourceIdentifier("constant", it.groupValues[1]) }
        Regex("""\b(?:object|class|interface)\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
            .findAll(fileContent)
            .forEach { identifiers += SourceIdentifier("type", it.groupValues[1]) }
        Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*[:=]""")
            .findAll(fileContent)
            .forEach { identifiers += SourceIdentifier("value", it.groupValues[1]) }

        return identifiers.distinct().take(16)
    }

    private data class SourceIdentifier(
        val kind: String,
        val token: String,
    )
}
