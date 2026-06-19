package com.github.webesque.extensionllmintellij.generation

object PromptSnippetFormatter {
    private const val DEFAULT_MAX_LENGTH = 96
    private val whitespace = Regex("\\s+")

    fun snippet(prompt: String, maxLength: Int = DEFAULT_MAX_LENGTH): String {
        require(maxLength >= 4) { "maxLength must be at least 4" }

        val normalized = prompt.trim().replace(whitespace, " ")
        if (normalized.length <= maxLength) {
            return normalized
        }

        return normalized.take(maxLength - 3).trimEnd() + "..."
    }
}
