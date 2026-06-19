package com.github.webesque.extensionllmintellij.llm

import com.intellij.openapi.progress.ProgressIndicator
import java.util.concurrent.CompletableFuture

data class LlmGenerationRequest(
    val prompt: String,
    val fileText: String,
    val filePath: String?,
    val prefixContext: String,
    val insertionTarget: String,
    val projectLookupTools: ProjectLookupTools? = null,
)

data class LlmAnswerRequest(
    val question: String,
    val targetDescription: String,
    val targetText: String,
    val fileText: String,
    val filePath: String?,
    val projectLookupTools: ProjectLookupTools? = null,
) {
    constructor(
        question: String,
        targetDescription: String,
        targetText: String,
        fileText: String,
        filePath: String?,
    ) : this(
        question = question,
        targetDescription = targetDescription,
        targetText = targetText,
        fileText = fileText,
        filePath = filePath,
        projectLookupTools = null,
    )
}

data class ProjectLookupTools(
    val getFile: GetProjectFileTool,
)

fun interface GetProjectFileTool {
    fun getProjectFile(path: String, indicator: ProgressIndicator): String
}

data class LlmStreamChunk(
    val content: String? = null,
    val reasoning: String? = null,
    val toolCallActivity: LlmToolCallActivity? = null,
    val userClarificationRequest: LlmUserClarificationRequest? = null,
)

data class LlmToolCallActivity(
    val displayText: String,
    val transcriptText: String = displayText,
)

data class LlmUserClarificationRequest(
    val question: String,
    val answer: CompletableFuture<String> = CompletableFuture(),
)

interface LlmClient {
    fun streamCode(
        request: LlmGenerationRequest,
        indicator: ProgressIndicator,
        onChunk: (LlmStreamChunk) -> Unit,
    ): LlmStreamResult

    fun streamAnswer(
        request: LlmAnswerRequest,
        indicator: ProgressIndicator,
        onChunk: (LlmStreamChunk) -> Unit,
    ): LlmStreamResult
}

data class LlmStreamResult(
    val rawResponse: String,
    val promptTranscript: String = "",
)

class LlmClientException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

object LlmAnswerPromptFormatter {

    fun userPrompt(request: LlmAnswerRequest): String =
        LlmPromptStrings.questionAnswerUserPrompt(request)
}
