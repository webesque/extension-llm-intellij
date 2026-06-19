package com.github.webesque.extensionllmintellij.llm

import com.github.webesque.extensionllmintellij.lookup.ProjectFileLookupService
import com.github.webesque.extensionllmintellij.settings.LlmProjectSettingsState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project

@Service(Service.Level.PROJECT)
class LlmGenerationService(private val project: Project) {

    private val client: LlmClient = OpenAiCompatibleLlmClient()

    fun streamCode(
        prompt: String,
        fileText: String,
        filePath: String?,
        insertionTarget: String,
        indicator: ProgressIndicator,
        prefixContext: String,
        onChunk: (LlmStreamChunk) -> Unit,
    ): LlmStreamResult =
        client.streamCode(
            LlmGenerationRequest(
                prompt = prompt,
                fileText = fileText,
                filePath = filePath,
                prefixContext = prefixContext,
                insertionTarget = insertionTarget,
                projectLookupTools = projectLookupTools(),
            ),
            indicator,
            onChunk,
        )

    fun streamAnswer(
        question: String,
        targetDescription: String,
        targetText: String,
        fileText: String,
        filePath: String?,
        indicator: ProgressIndicator,
        onChunk: (LlmStreamChunk) -> Unit,
    ): LlmStreamResult =
        client.streamAnswer(
            LlmAnswerRequest(
                question = question,
                targetDescription = targetDescription,
                targetText = targetText,
                fileText = fileText,
                filePath = filePath,
                projectLookupTools = projectLookupTools(),
            ),
            indicator,
            onChunk,
        )

    private fun projectLookupTools(): ProjectLookupTools? {
        if (!project.service<LlmProjectSettingsState>().state.projectFileLookupEnabled) {
            return null
        }

        val lookupService = project.service<ProjectFileLookupService>()
        return ProjectLookupTools(
            getFile = GetProjectFileTool { path, indicator ->
                lookupService.getFileForModel(path, indicator)
            },
        )
    }
}
