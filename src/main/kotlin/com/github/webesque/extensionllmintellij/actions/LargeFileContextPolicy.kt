package com.github.webesque.extensionllmintellij.actions

object LargeFileContextPolicy {
    const val WARNING_THRESHOLD_CHARS: Int = 200 * 1024

    fun requiresWarning(textLength: Int): Boolean =
        textLength > WARNING_THRESHOLD_CHARS

    fun shouldStartGeneration(textLength: Int, warningConfirmed: Boolean): Boolean =
        !requiresWarning(textLength) || warningConfirmed

    fun warningMessage(textLength: Int): String =
        "This file is about ${approximateKilobytes(textLength)} KB. $PLUGIN_NAME will send request-specific editor context " +
            "to the configured provider: insertion prompts send content through the cursor line, while replacement and question requests " +
            "may send the current open file content. The request also includes project-relative file path, selected target, " +
            "and your prompt or question. The request may be slower or use more tokens. Continue?"

    private fun approximateKilobytes(textLength: Int): Int =
        (textLength.coerceAtLeast(0) + 1023) / 1024
}
