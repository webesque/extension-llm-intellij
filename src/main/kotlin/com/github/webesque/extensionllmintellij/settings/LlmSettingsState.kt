package com.github.webesque.extensionllmintellij.settings

import com.github.webesque.extensionllmintellij.llm.LlmPromptStrings
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service

@Service(Service.Level.APP)
@State(
    name = "AlternativelyPromptSettings",
    storages = [Storage(value = "alternatively-prompt.xml", roamingType = RoamingType.DEFAULT)],
)
class LlmSettingsState : PersistentStateComponent<LlmSettingsState.Settings> {

    private var settings = Settings()

    override fun getState(): Settings = settings

    override fun loadState(state: Settings) {
        settings = state
    }

    class Settings {
        var baseUrl: String = ""
        var model: String = ""
        var automaticallyOpenAnswersWindow: Boolean = false
        var codeGenerationPrompt: String = ""
        var questionAnswerPrompt: String = ""
    }

    companion object {
        fun codeGenerationPrompt(settings: Settings): String =
            systemPromptWithAdditionalInstructions(
                basePrompt = LlmPromptStrings.DEFAULT_CODE_GENERATION_SYSTEM_PROMPT,
                additionalInstructions = settings.codeGenerationPrompt,
            )

        fun questionAnswerPrompt(settings: Settings): String =
            systemPromptWithAdditionalInstructions(
                basePrompt = LlmPromptStrings.DEFAULT_QUESTION_ANSWER_SYSTEM_PROMPT,
                additionalInstructions = settings.questionAnswerPrompt,
            )

        fun isProviderConfigured(settings: Settings): Boolean =
            settings.baseUrl.trim().isNotBlank()

        val instance: LlmSettingsState
            get() = service()

        private fun systemPromptWithAdditionalInstructions(
            basePrompt: String,
            additionalInstructions: String,
        ): String {
            val additions = additionalInstructions.trim()
            if (additions.isBlank()) {
                return basePrompt
            }

            return buildString {
                append(basePrompt.trimEnd())
                appendLine()
                appendLine()
                appendLine("Additional user instructions:")
                append(additions)
            }
        }
    }
}
