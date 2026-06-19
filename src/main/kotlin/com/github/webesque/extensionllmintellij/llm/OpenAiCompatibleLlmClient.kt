package com.github.webesque.extensionllmintellij.llm

import com.github.webesque.extensionllmintellij.PluginBrand
import com.github.webesque.extensionllmintellij.settings.LlmCredentials
import com.github.webesque.extensionllmintellij.settings.LlmSettingsState
import com.github.webesque.extensionllmintellij.settings.ProviderBaseUrlValidation
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.charset.StandardCharsets
import java.nio.channels.UnresolvedAddressException
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

class OpenAiCompatibleLlmClient(
    private val httpClient: HttpClient = HttpClient
        .newBuilder()
        .connectTimeout(Duration.ofSeconds(20))
        .build(),
) : LlmClient {

    override fun streamCode(
        request: LlmGenerationRequest,
        indicator: ProgressIndicator,
        onChunk: (LlmStreamChunk) -> Unit,
    ): LlmStreamResult {
        val provider = providerConfiguration()

        return streamChat(
            provider = provider,
            systemPrompt = provider.codeGenerationPrompt,
            userPrompt = LlmPromptStrings.codeGenerationUserPrompt(request),
            projectLookupTools = request.projectLookupTools,
            indicator = indicator,
        ) { event ->
            if (
                event.content != null ||
                event.reasoning != null ||
                event.toolCallActivity != null ||
                event.userClarificationRequest != null
            ) {
                onChunk(
                    LlmStreamChunk(
                        content = event.content,
                        reasoning = event.reasoning,
                        toolCallActivity = event.toolCallActivity,
                        userClarificationRequest = event.userClarificationRequest,
                    ),
                )
            }
        }
    }

    override fun streamAnswer(
        request: LlmAnswerRequest,
        indicator: ProgressIndicator,
        onChunk: (LlmStreamChunk) -> Unit,
    ): LlmStreamResult {
        val provider = providerConfiguration()

        return streamChat(
            provider = provider,
            systemPrompt = provider.questionAnswerPrompt,
            userPrompt = LlmAnswerPromptFormatter.userPrompt(request),
            projectLookupTools = request.projectLookupTools,
            indicator = indicator,
        ) { event ->
            if (
                event.content != null ||
                event.reasoning != null ||
                event.toolCallActivity != null ||
                event.userClarificationRequest != null
            ) {
                onChunk(
                    LlmStreamChunk(
                        content = event.content,
                        reasoning = event.reasoning,
                        toolCallActivity = event.toolCallActivity,
                        userClarificationRequest = event.userClarificationRequest,
                    ),
                )
            }
        }
    }

    private fun providerConfiguration(): ProviderConfiguration {
        val state = LlmSettingsState.instance.state
        val baseUrl = ProviderBaseUrlValidation.normalizedBaseUrl(state.baseUrl)
        val model = state.model.trim()

        if (baseUrl.isBlank()) {
            throw LlmClientException("Configure an OpenAI-compatible base URL before using ${PluginBrand.NAME}.")
        }
        ProviderBaseUrlValidation.validationMessage(baseUrl)?.let { message ->
            throw LlmClientException(message)
        }

        return ProviderConfiguration(
            baseUrl = baseUrl,
            model = model,
            codeGenerationPrompt = LlmSettingsState.codeGenerationPrompt(state),
            questionAnswerPrompt = LlmSettingsState.questionAnswerPrompt(state),
            apiKey = LlmCredentials.getApiKey().orEmpty().trim(),
        )
    }

    private fun streamChat(
        provider: ProviderConfiguration,
        systemPrompt: String,
        userPrompt: String,
        projectLookupTools: ProjectLookupTools?,
        indicator: ProgressIndicator,
        chatTemplateThinkingEnabled: Boolean? = OpenAiChatRequestBodies.configuredChatTemplateThinkingEnabled(),
        onEvent: (OpenAiStreamEvent) -> Unit,
    ): LlmStreamResult {
        val includeProjectLookupTools = projectLookupTools != null
        val rawResponse = StringBuilder()
        val promptTranscript = StringBuilder()
        val lookupContextEntries = mutableListOf<ProjectLookupContextEntry>()
        var userClarificationCalls = 0
        var emptyStopAfterToolRetryUsed = false
        val activeSystemPrompt = systemPrompt

        repeat(MAX_TOOL_ROUNDS) { roundIndex ->
            val activeUserPrompt = userPromptWithProjectLookupContext(
                originalUserPrompt = userPrompt,
                lookupContextEntries = lookupContextEntries,
            )
            appendPromptTranscript(
                promptTranscript = promptTranscript,
                round = roundIndex + 1,
                systemPrompt = activeSystemPrompt,
                userPrompt = activeUserPrompt,
            )
            val messages = listOf(
                message("system", activeSystemPrompt),
                message("user", activeUserPrompt),
            )
            val toolCallAccumulator = OpenAiToolCallAccumulator()
            val contentStream = OpenAiContentStream(includeProjectLookupTools) { content ->
                onEvent(OpenAiStreamEvent(content = content))
            }
            val roundResult = streamChatRound(
                provider = provider,
                messages = messages,
                includeProjectLookupTools = includeProjectLookupTools,
                indicator = indicator,
                chatTemplateThinkingEnabled = chatTemplateThinkingEnabled,
            ) { event ->
                event.toolCallDeltas.forEach(toolCallAccumulator::append)
                event.reasoning?.let { onEvent(OpenAiStreamEvent(reasoning = it)) }
                event.content?.let(contentStream::append)
            }

            if (rawResponse.isNotEmpty() && roundResult.rawResponse.isNotBlank()) {
                rawResponse.append('\n')
            }
            rawResponse.append(roundResult.rawResponse)

            val toolCalls = toolCallAccumulator.toolCalls().ifEmpty {
                contentStream.toolCallsOrEmitRemaining()
            }
            if (toolCalls.isEmpty()) {
                if (
                    lookupContextEntries.isNotEmpty() &&
                    !contentStream.hasContent
                ) {
                    if (!emptyStopAfterToolRetryUsed) {
                        emptyStopAfterToolRetryUsed = true
                        lookupContextEntries +=
                            ProjectLookupContextEntry.system(LlmPromptStrings.PROJECT_LOOKUP_CONTINUATION_PROMPT)
                        return@repeat
                    }
                    throw LlmClientException("Model stopped after tool context without returning answer content.")
                }
                contentStream.emitRemaining()
                return LlmStreamResult(
                    rawResponse = rawResponse.toString().trimEnd(),
                    promptTranscript = promptTranscript.toString().trimEnd(),
                )
            }

            for (toolCall in toolCalls) {
                indicator.checkCanceled()
                val shouldAskUser = userClarificationCalls < MAX_USER_CLARIFICATION_CALLS
                if (isUserClarificationTool(toolCall.name) && shouldAskUser) {
                    userClarificationCalls++
                }
                onEvent(OpenAiStreamEvent(toolCallActivity = toolCallRequestedActivity(toolCall)))
                val toolResultContent = toolResult(
                    toolCall = toolCall,
                    projectLookupTools = projectLookupTools,
                    askUser = shouldAskUser,
                    indicator = indicator,
                    onEvent = onEvent,
                )
                onEvent(OpenAiStreamEvent(toolCallActivity = toolCallResultActivity(toolCall, toolResultContent)))
                lookupContextEntries += ProjectLookupContextEntry(
                    toolName = toolCall.name,
                    arguments = toolCall.arguments,
                    resultContent = toolResultContent,
                )
            }
        }

        throw LlmClientException("Model did not return final content after tool requests.")
    }

    private fun streamChatRound(
        provider: ProviderConfiguration,
        messages: List<JsonObject>,
        includeProjectLookupTools: Boolean,
        indicator: ProgressIndicator,
        chatTemplateThinkingEnabled: Boolean?,
        onEvent: (OpenAiStreamEvent) -> Unit,
    ): LlmStreamResult {
        val httpRequest = try {
            val builder = HttpRequest
                .newBuilder(endpointUri(provider.baseUrl))
                .timeout(Duration.ofSeconds(90))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        OpenAiChatRequestBodies.requestBody(
                            model = provider.model,
                            messages = messages,
                            includeProjectLookupTools = includeProjectLookupTools,
                            includeChatTemplateThinking = chatTemplateThinkingEnabled,
                        ),
                    ),
                )

            if (provider.apiKey.isNotBlank()) {
                builder.header("Authorization", "Bearer ${provider.apiKey}")
            }

            builder.build()
        } catch (exception: IllegalArgumentException) {
            throw LlmClientException("The configured provider base URL is not valid.", exception)
        }

        val response = sendRequestWithRetry(httpRequest, indicator)

        indicator.checkCanceled()

        if (response.statusCode() !in 200..299) {
            val responseBody = response.body().use {
                it.readAllBytes().toString(StandardCharsets.UTF_8)
            }
            throw LlmClientException(
                "Provider request failed (${response.statusCode()}): ${errorMessage(responseBody)}",
            )
        }

        val rawResponse = StringBuilder()
        val responseBody = response.body()
        closeBodyOnCancellation(responseBody, indicator).use {
            try {
                responseBody.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        indicator.checkCanceled()
                        rawResponse.append(line).append('\n')
                        val event = OpenAiStreamEventParser.parse(line) ?: continue

                        if (event.error != null) {
                            throw LlmClientException("Model stream failed: ${event.error}")
                        }
                        if (event.done) {
                            break
                        }

                        onEvent(event)
                    }
                }
            } catch (exception: IOException) {
                if (indicator.isCanceled) {
                    throw ProcessCanceledException()
                }
                throw LlmClientException("Model stream failed: ${exception.message}", exception)
            }
        }

        return LlmStreamResult(rawResponse = rawResponse.toString().trimEnd())
    }

    private fun sendRequestWithRetry(
        httpRequest: HttpRequest,
        indicator: ProgressIndicator,
    ): HttpResponse<InputStream> {
        var retryUsed = false
        while (true) {
            try {
                return sendRequest(httpRequest, indicator)
            } catch (exception: LlmClientException) {
                if (!retryUsed && LlmProviderErrorMessages.isProviderClosedBeforeHeaders(exception)) {
                    retryUsed = true
                    continue
                }
                throw exception
            }
        }
    }

    private fun sendRequest(
        httpRequest: HttpRequest,
        indicator: ProgressIndicator,
    ): HttpResponse<InputStream> {
        indicator.checkCanceled()

        val responseFuture = try {
            httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofInputStream())
        } catch (exception: Exception) {
            throw LlmClientException(LlmProviderErrorMessages.requestFailureMessage(exception), exception)
        }
        val response = awaitResponse(responseFuture, indicator)

        indicator.checkCanceled()

        return response
    }

    private fun awaitResponse(
        responseFuture: CompletableFuture<HttpResponse<InputStream>>,
        indicator: ProgressIndicator,
    ): HttpResponse<InputStream> {
        while (true) {
            try {
                indicator.checkCanceled()
            } catch (exception: ProcessCanceledException) {
                responseFuture.cancel(true)
                throw exception
            }

            try {
                return responseFuture.get(100, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                continue
            } catch (exception: InterruptedException) {
                responseFuture.cancel(true)
                Thread.currentThread().interrupt()
                throw LlmClientException("Provider request was interrupted.", exception)
            } catch (exception: ExecutionException) {
                val cause = exception.cause ?: exception
                if (cause is ProcessCanceledException) {
                    throw cause
                }
                throw LlmClientException(LlmProviderErrorMessages.requestFailureMessage(cause), cause)
            }
        }
    }

    private fun closeBodyOnCancellation(body: InputStream, indicator: ProgressIndicator): AutoCloseable {
        val running = AtomicBoolean(true)
        val watcher = Thread(
            {
                while (running.get()) {
                    if (indicator.isCanceled) {
                        try {
                            body.close()
                        } catch (_: IOException) {
                            // Closing is best-effort; the read loop handles cancellation.
                        }
                        return@Thread
                    }

                    try {
                        TimeUnit.MILLISECONDS.sleep(100)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                }
            },
            "${PluginBrand.NAME} stream cancellation watcher",
        ).apply {
            isDaemon = true
            start()
        }

        return AutoCloseable {
            running.set(false)
            watcher.interrupt()
        }
    }

    private fun endpointUri(baseUrl: String): URI {
        val endpoint = if (baseUrl.endsWith("/chat/completions")) {
            baseUrl
        } else {
            "$baseUrl/chat/completions"
        }

        return URI.create(endpoint)
    }

    private fun message(role: String, content: String): JsonObject =
        JsonObject().apply {
            addProperty("role", role)
            addProperty("content", content)
        }

    private fun appendPromptTranscript(
        promptTranscript: StringBuilder,
        round: Int,
        systemPrompt: String,
        userPrompt: String,
    ) {
        if (promptTranscript.isNotEmpty()) {
            promptTranscript.append("\n\n")
        }

        promptTranscript.append(
            LlmPromptStrings.promptTranscriptRound(
                round = round,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
            ),
        )
    }

    private fun userPromptWithProjectLookupContext(
        originalUserPrompt: String,
        lookupContextEntries: List<ProjectLookupContextEntry>,
    ): String {
        if (lookupContextEntries.isEmpty()) {
            return originalUserPrompt
        }

        val lookupContext = lookupContextEntries
            .mapIndexed { index, entry -> entry.toPromptText(index + 1) }
            .joinToString("\n\n")

        return LlmPromptStrings.projectLookupContextUserPrompt(
            lookupContext = lookupContext,
            originalUserPrompt = originalUserPrompt,
        )
    }

    private fun ProjectLookupContextEntry.toPromptText(index: Int): String {
        if (toolName == LOOKUP_CONTEXT_NOTE_TOOL_NAME) {
            return LlmPromptStrings.additionalProjectLookupInstruction(resultContent)
        }

        return when (toolName) {
            LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME -> readFileMatchingContextText(index, arguments, resultContent)
            LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME -> userClarificationContextText(index, arguments, resultContent)
            else -> LlmPromptStrings.genericProjectLookupResult(
                index = index,
                toolName = toolNameForDisplay(toolName),
                arguments = arguments,
                resultContent = resultContent,
            )
        }
    }

    private fun userClarificationContextText(index: Int, arguments: String, resultContent: String): String {
        val root = resultContent.jsonObjectOrNull()
        val requestedQuestion = AskUserClarificationToolArguments.parse(arguments)?.question
        val question = root?.get("question").stringOrNull()
            ?: requestedQuestion
            ?: LlmPromptStrings.UNKNOWN_VALUE
        val error = root?.get("error").stringOrNull()
        if (!error.isNullOrBlank()) {
            return LlmPromptStrings.genericProjectLookupResult(
                index = index,
                toolName = toolNameForDisplay(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME),
                arguments = arguments,
                resultContent = resultContent,
            )
        }

        val answer = root?.get("answer").stringOrNull().orEmpty()
        return LlmPromptStrings.genericProjectLookupResult(
            index = index,
            toolName = toolNameForDisplay(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME),
            arguments = arguments,
            resultContent = JsonObject().apply {
                addProperty("question", question)
                addProperty("answer", answer)
            }.toString(),
        )
    }

    private fun readFileMatchingContextText(index: Int, arguments: String, resultContent: String): String {
        val root = resultContent.jsonObjectOrNull()
        val requestedPath = ReadFileMatchingToolArguments.parse(arguments)?.path
        val path = root?.get("path").stringOrNull()
            ?: root?.get("file_path").stringOrNull()
            ?: requestedPath
            ?: LlmPromptStrings.UNKNOWN_VALUE
        val error = root?.get("error").stringOrNull()
        if (!error.isNullOrBlank()) {
            return LlmPromptStrings.readFileMatchingErrorResult(
                index = index,
                path = path,
                error = error,
            )
        }

        val fileContent = root?.get("content").stringOrNull() ?: resultContent
        return LlmPromptStrings.readFileMatchingLoadedFile(
            path = path,
            fileContent = fileContent,
            truncated = root?.get("truncated").booleanOrNull() == true,
        )
    }

    private fun toolCallRequestedActivity(toolCall: OpenAiToolCall): LlmToolCallActivity {
        val displayText = when (toolCall.name) {
            LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME -> {
                val arguments = AskUserClarificationToolArguments.parse(toolCall.arguments)
                if (arguments == null) {
                    "Clarifying question requested."
                } else {
                    "Clarifying question requested: ${arguments.question}"
                }
            }
            LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME -> {
                val arguments = ReadFileMatchingToolArguments.parse(toolCall.arguments)
                if (arguments == null) {
                    "Project file read requested."
                } else {
                    "Reading project file: ${arguments.path}"
                }
            }
            else -> "Tool call requested: ${toolNameForDisplay(toolCall.name)}"
        }
        val transcriptText = """
            Tool call: ${toolNameForDisplay(toolCall.name)}
            Arguments:
            ${toolCall.arguments.ifBlank { "{}" }}
        """.trimIndent()

        return LlmToolCallActivity(
            displayText = displayText,
            transcriptText = transcriptText,
        )
    }

    private fun toolCallResultActivity(toolCall: OpenAiToolCall, content: String): LlmToolCallActivity {
        val displayText = toolResultDisplayText(toolCall, content)
        val transcriptText = """
            Tool result: ${toolNameForDisplay(toolCall.name)}
            $displayText
            Content:
            $content
        """.trimIndent()

        return LlmToolCallActivity(
            displayText = displayText,
            transcriptText = transcriptText,
        )
    }

    private fun toolResultDisplayText(toolCall: OpenAiToolCall, content: String): String {
        val root = try {
            JsonParser.parseString(content).asJsonObject
        } catch (_: Exception) {
            null
        }
        val error = root?.get("error").stringOrNull()
        if (!error.isNullOrBlank()) {
            return when (toolCall.name) {
                LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME ->
                    "Clarifying question failed: $error"
                LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME -> {
                    val path = ReadFileMatchingToolArguments.parse(toolCall.arguments)?.path
                    if (path == null) {
                        "Project file read failed: $error"
                    } else {
                        "Project file read failed for $path: $error"
                    }
                }
                else -> "Tool call ${toolNameForDisplay(toolCall.name)} failed: $error"
            }
        }

        if (toolCall.name == LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME) {
            return "Clarifying question answered."
        }

        if (toolCall.name == LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME) {
            val path = root?.get("path").stringOrNull()
                ?: ReadFileMatchingToolArguments.parse(toolCall.arguments)?.path
            val truncated = root?.get("truncated").booleanOrNull() == true
            if (path != null) {
                val suffix = if (truncated) " (truncated)" else ""
                return "Project file read returned $path$suffix."
            }
        }

        return "Tool call ${toolNameForDisplay(toolCall.name)} returned a result."
    }

    private fun toolNameForDisplay(name: String): String =
        name.ifBlank { LlmPromptStrings.UNKNOWN_VALUE }

    private fun isProjectLookupTool(name: String): Boolean =
        name == LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME

    private fun isUserClarificationTool(name: String): Boolean =
        name == LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME

    private fun toolResult(
        toolCall: OpenAiToolCall,
        projectLookupTools: ProjectLookupTools?,
        askUser: Boolean,
        indicator: ProgressIndicator,
        onEvent: (OpenAiStreamEvent) -> Unit,
    ): String {
        if (isUserClarificationTool(toolCall.name)) {
            return userClarificationToolResult(toolCall, askUser, indicator, onEvent)
        }
        if (!isProjectLookupTool(toolCall.name)) {
            return toolErrorJson(LlmPromptStrings.unsupportedToolError(toolNameForDisplay(toolCall.name)))
        }
        if (projectLookupTools == null) {
            return toolErrorJson(LlmPromptStrings.PROJECT_LOOKUP_TOOLS_NOT_ENABLED_ERROR)
        }

        return try {
            when (toolCall.name) {
                LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME -> {
                    val arguments = ReadFileMatchingToolArguments.parse(toolCall.arguments)
                        ?: return toolErrorJson(LlmPromptStrings.READ_FILE_MATCHING_ARGUMENTS_ERROR)
                    projectLookupTools.getFile.getProjectFile(arguments.path, indicator)
                }
                else -> toolErrorJson(LlmPromptStrings.unsupportedToolError(toolNameForDisplay(toolCall.name)))
            }
        } catch (exception: ProcessCanceledException) {
            throw exception
        } catch (exception: Exception) {
            toolErrorJson(
                LlmPromptStrings.projectLookupFailedError(
                    exception.message ?: exception::class.java.simpleName,
                ),
            )
        }
    }

    private fun userClarificationToolResult(
        toolCall: OpenAiToolCall,
        askUser: Boolean,
        indicator: ProgressIndicator,
        onEvent: (OpenAiStreamEvent) -> Unit,
    ): String {
        if (!askUser) {
            return toolErrorJson(LlmPromptStrings.USER_CLARIFICATION_TOOL_LIMIT_REACHED_ERROR)
        }

        val arguments = AskUserClarificationToolArguments.parse(toolCall.arguments)
            ?: return toolErrorJson(LlmPromptStrings.ASK_USER_CLARIFICATION_ARGUMENTS_ERROR)
        val request = LlmUserClarificationRequest(arguments.question)
        onEvent(OpenAiStreamEvent(userClarificationRequest = request))
        val answer = awaitUserClarificationAnswer(request, indicator)

        return JsonObject().apply {
            addProperty("question", arguments.question)
            addProperty("answer", answer)
        }.toString()
    }

    private fun awaitUserClarificationAnswer(
        request: LlmUserClarificationRequest,
        indicator: ProgressIndicator,
    ): String {
        while (true) {
            try {
                indicator.checkCanceled()
            } catch (exception: ProcessCanceledException) {
                request.answer.cancel(true)
                throw exception
            }

            try {
                return request.answer.get(100, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                continue
            } catch (exception: InterruptedException) {
                request.answer.cancel(true)
                Thread.currentThread().interrupt()
                throw LlmClientException("User clarification was interrupted.", exception)
            } catch (exception: CancellationException) {
                throw ProcessCanceledException()
            } catch (exception: ExecutionException) {
                val cause = exception.cause ?: exception
                if (cause is ProcessCanceledException) {
                    throw cause
                }
                throw LlmClientException("User clarification failed: ${cause.message ?: cause::class.java.simpleName}", cause)
            }
        }
    }

    private fun toolErrorJson(message: String): String =
        JsonObject().apply {
            addProperty("error", message)
        }.toString()

    private fun errorMessage(responseBody: String): String =
        try {
            JsonParser
                .parseString(responseBody)
                .asJsonObject
                .getAsJsonObject("error")
                ?.get("message")
                ?.asString
                ?: responseBody.take(500)
        } catch (_: Exception) {
            responseBody.take(500)
        }

    private data class ProviderConfiguration(
        val baseUrl: String,
        val model: String,
        val codeGenerationPrompt: String,
        val questionAnswerPrompt: String,
        val apiKey: String,
    )

    private companion object {
        const val MAX_USER_CLARIFICATION_CALLS: Int = 3
        const val MAX_TOOL_ROUNDS: Int = 32
    }
}

private const val LOOKUP_CONTEXT_NOTE_TOOL_NAME: String = "__project_lookup_context_note"

private data class ProjectLookupContextEntry(
    val toolName: String,
    val arguments: String,
    val resultContent: String,
) {
    companion object {
        fun system(content: String): ProjectLookupContextEntry =
            ProjectLookupContextEntry(
                toolName = LOOKUP_CONTEXT_NOTE_TOOL_NAME,
                arguments = "",
                resultContent = content,
            )
    }
}

internal object OpenAiChatRequestBodies {
    const val USER_CLARIFICATION_TOOLS_ENABLED_PROPERTY: String =
        "alternativelyPrompt.userClarificationTools.enabled"
    const val CHAT_TEMPLATE_THINKING_ENABLED_PROPERTY: String =
        "alternativelyPrompt.chatTemplateThinking.enabled"

    fun requestBody(
        model: String,
        messages: List<JsonObject>,
        includeProjectLookupTools: Boolean,
        includeUserClarificationTool: Boolean = userClarificationToolsEnabled(),
        includeChatTemplateThinking: Boolean? = configuredChatTemplateThinkingEnabled(),
    ): String =
        JsonObject().apply {
            model.trim().takeIf { it.isNotBlank() }?.let { model ->
                addProperty("model", model)
            }
            add(
                "messages",
                JsonArray().apply {
                    messages.forEach { add(it) }
                },
            )
            val tools = JsonArray().apply {
                if (includeUserClarificationTool) {
                    add(askUserClarificationTool())
                }
                if (includeProjectLookupTools) {
                    add(readFileMatchingTool())
                }
            }
            if (tools.size() > 0) {
                add("tools", tools)
            }
            includeChatTemplateThinking?.let { enabled ->
                add(
                    "chat_template_kwargs",
                    JsonObject().apply {
                        addProperty("enable_thinking", enabled)
                    },
                )
            }
            addProperty("stream", true)
        }.toString()

    private fun userClarificationToolsEnabled(): Boolean =
        System.getProperty(USER_CLARIFICATION_TOOLS_ENABLED_PROPERTY)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.toBooleanStrictOrNull()
            ?: true

    fun configuredChatTemplateThinkingEnabled(): Boolean? =
        System.getProperty(CHAT_TEMPLATE_THINKING_ENABLED_PROPERTY)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.toBooleanStrictOrNull()

    private fun askUserClarificationTool(): JsonObject =
        JsonObject().apply {
            addProperty("type", "function")
            add(
                "function",
                JsonObject().apply {
                    addProperty("name", LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME)
                    addProperty(
                        "description",
                        LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_DESCRIPTION,
                    )
                    add("parameters", askUserClarificationParameters())
                },
            )
        }

    private fun askUserClarificationParameters(): JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "question",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                LlmPromptStrings.ASK_USER_CLARIFICATION_QUESTION_PARAMETER_DESCRIPTION,
                            )
                        },
                    )
                },
            )
            add(
                "required",
                JsonArray().apply {
                    add("question")
                },
            )
            addProperty("additionalProperties", false)
        }

    private fun readFileMatchingTool(): JsonObject =
        JsonObject().apply {
            addProperty("type", "function")
            add(
                "function",
                JsonObject().apply {
                    addProperty("name", LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME)
                    addProperty(
                        "description",
                        LlmPromptStrings.READ_FILE_MATCHING_TOOL_DESCRIPTION,
                    )
                    add("parameters", readFileMatchingParameters())
                },
            )
        }

    private fun readFileMatchingParameters(): JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "path",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                LlmPromptStrings.READ_FILE_MATCHING_PATH_PARAMETER_DESCRIPTION,
                            )
                        },
                    )
                },
            )
            add(
                "required",
                JsonArray().apply {
                    add("path")
                },
            )
            addProperty("additionalProperties", false)
        }
}

internal data class ReadFileMatchingToolArguments(
    val path: String,
) {
    companion object {
        fun parse(arguments: String): ReadFileMatchingToolArguments? {
            val root = try {
                JsonParser.parseString(arguments).asJsonObject
            } catch (_: Exception) {
                return null
            }
            val path = root.get("path").stringOrNull()
                ?: root.get("file_path").stringOrNull()
                ?: return null
            val normalizedPath = path.trim().takeIf { it.isNotBlank() }
                ?: return null

            return ReadFileMatchingToolArguments(normalizedPath)
        }
    }
}

internal data class AskUserClarificationToolArguments(
    val question: String,
) {
    companion object {
        fun parse(arguments: String): AskUserClarificationToolArguments? {
            val root = try {
                JsonParser.parseString(arguments).asJsonObject
            } catch (_: Exception) {
                return null
            }
            val question = root.get("question").stringOrNull()
                ?: root.get("prompt").stringOrNull()
                ?: return null
            val normalizedQuestion = question.trim().takeIf { it.isNotBlank() }
                ?: return null

            return AskUserClarificationToolArguments(normalizedQuestion)
        }
    }
}

object LlmProviderErrorMessages {

    const val UNREACHABLE_PROVIDER_MESSAGE =
        "The configured LLM provider is unreachable. Check the provider URL, network connection, and whether the server is running."
    const val CLOSED_BEFORE_HEADERS_MESSAGE =
        "The provider closed the connection before sending response headers. This can happen with stale streaming HTTP connections; the request was retried once."

    fun requestFailureMessage(cause: Throwable): String =
        when {
            isNetworkUnreachable(cause) -> UNREACHABLE_PROVIDER_MESSAGE
            isProviderClosedBeforeHeaders(cause) -> CLOSED_BEFORE_HEADERS_MESSAGE
            else -> "Provider request failed: ${failureDetail(cause)}"
        }

    fun isProviderClosedBeforeHeaders(cause: Throwable): Boolean =
        causeChain(cause).any { error ->
            error.message?.contains(HEADER_PARSER_NO_BYTES, ignoreCase = true) == true
        }

    private fun isNetworkUnreachable(cause: Throwable): Boolean =
        causeChain(cause).any { error ->
            error is ConnectException ||
                error is HttpConnectTimeoutException ||
                error is HttpTimeoutException ||
                error is NoRouteToHostException ||
                error is SocketException ||
                error is SocketTimeoutException ||
                error is UnknownHostException ||
                error is UnresolvedAddressException
        }

    private fun causeChain(cause: Throwable): Sequence<Throwable> =
        generateSequence(cause) { it.cause }

    private fun failureDetail(cause: Throwable): String =
        cause.message
            ?.takeIf { it.isNotBlank() }
            ?: cause::class.java.simpleName

    private const val HEADER_PARSER_NO_BYTES = "HTTP/1.1 header parser received no bytes"
}

data class OpenAiStreamEvent(
    val content: String? = null,
    val reasoning: String? = null,
    val toolCallActivity: LlmToolCallActivity? = null,
    val userClarificationRequest: LlmUserClarificationRequest? = null,
    val toolCallDeltas: List<OpenAiToolCallDelta> = emptyList(),
    val finishReason: String? = null,
    val done: Boolean = false,
    val error: String? = null,
)

data class OpenAiToolCallDelta(
    val index: Int,
    val id: String? = null,
    val type: String? = null,
    val functionName: String? = null,
    val functionArguments: String? = null,
)

data class OpenAiToolCall(
    val id: String,
    val type: String,
    val name: String,
    val arguments: String,
) {
    fun toJson(): JsonObject =
        JsonObject().apply {
            addProperty("id", id)
            addProperty("type", type)
            add(
                "function",
                JsonObject().apply {
                    addProperty("name", name)
                    addProperty("arguments", arguments)
                },
            )
        }
}

internal class OpenAiToolCallAccumulator {
    private val builders = sortedMapOf<Int, Builder>()

    fun append(delta: OpenAiToolCallDelta) {
        val builder = builders.getOrPut(delta.index) { Builder(delta.index) }
        delta.id?.let { builder.id = it }
        delta.type?.let { builder.type = it }
        delta.functionName?.let { builder.name = it }
        delta.functionArguments?.let { builder.arguments.append(it) }
    }

    fun toolCalls(): List<OpenAiToolCall> =
        builders.values.map { it.build() }

    private class Builder(private val index: Int) {
        var id: String = "tool_call_$index"
        var type: String = "function"
        var name: String = ""
        val arguments: StringBuilder = StringBuilder()

        fun build(): OpenAiToolCall =
            OpenAiToolCall(
                id = id,
                type = type.ifBlank { "function" },
                name = name,
                arguments = arguments.toString(),
            )
    }
}

internal class OpenAiContentStream(
    private val includeProjectLookupTools: Boolean,
    private val onContent: (String) -> Unit,
) {
    private val bufferedContent = mutableListOf<String>()
    private var streamingContent = false
    var hasContent: Boolean = false
        private set

    fun append(content: String) {
        if (content.isEmpty()) {
            return
        }

        hasContent = true
        if (streamingContent || !includeProjectLookupTools) {
            streamingContent = true
            onContent(content)
            return
        }

        bufferedContent += content
        if (!OpenAiTextToolCallParser.couldBeToolCallPrefix(bufferedContentText())) {
            streamingContent = true
            emitRemaining()
        }
    }

    fun toolCallsOrEmitRemaining(): List<OpenAiToolCall> {
        if (!streamingContent) {
            val toolCalls = OpenAiTextToolCallParser.parse(
                content = bufferedContentText(),
                includeProjectLookupTools = includeProjectLookupTools,
            )
            if (toolCalls.isNotEmpty()) {
                bufferedContent.clear()
                return toolCalls
            }
        }

        emitRemaining()
        return emptyList()
    }

    fun emitRemaining() {
        if (bufferedContent.isEmpty()) {
            return
        }

        bufferedContent.forEach(onContent)
        bufferedContent.clear()
    }

    private fun bufferedContentText(): String =
        bufferedContent.joinToString("")
}

internal object OpenAiTextToolCallParser {
    private val readFileMatchingCallPattern: Regex =
        Regex("""read_file_matching\s*\(\s*path\s*=\s*(['"])(.*?)\1\s*\)""")

    fun parse(content: String, includeProjectLookupTools: Boolean): List<OpenAiToolCall> {
        if (!includeProjectLookupTools) {
            return emptyList()
        }

        val lines = content.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (lines.isEmpty()) {
            return emptyList()
        }

        return lines.mapIndexed { index, line ->
            val match = readFileMatchingCallPattern.matchEntire(line) ?: return emptyList()
            OpenAiToolCall(
                id = "textual_tool_call_$index",
                type = "function",
                name = LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME,
                arguments = JsonObject().apply {
                    addProperty("path", match.groupValues[2])
                }.toString(),
            )
        }
    }

    fun couldBeToolCallPrefix(content: String): Boolean {
        val trimmedContent = content.trimStart()
        if (trimmedContent.isEmpty()) {
            return true
        }

        val contentEndsWithLineBreak = trimmedContent.endsWith('\n') || trimmedContent.endsWith('\r')
        val lines = trimmedContent.lines()
        for ((index, rawLine) in lines.withIndex()) {
            val line = rawLine.trim()
            if (line.isBlank()) {
                continue
            }

            val isPartialLastLine = index == lines.lastIndex && !contentEndsWithLineBreak
            if (isPartialLastLine) {
                return couldBeReadFileMatchingCallPrefix(line)
            }
            if (!readFileMatchingCallPattern.matches(line)) {
                return false
            }
        }

        return true
    }

    private fun couldBeReadFileMatchingCallPrefix(line: String): Boolean {
        val toolName = LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME
        if (toolName.startsWith(line)) {
            return true
        }
        if (!line.startsWith(toolName)) {
            return false
        }

        var remainder = line.removePrefix(toolName).trimStart()
        if (remainder.isEmpty()) {
            return true
        }
        if (!remainder.startsWith("(")) {
            return false
        }

        remainder = remainder.drop(1).trimStart()
        val pathParameter = "path"
        if (pathParameter.startsWith(remainder)) {
            return true
        }
        if (!remainder.startsWith(pathParameter)) {
            return false
        }

        remainder = remainder.drop(pathParameter.length).trimStart()
        if (remainder.isEmpty()) {
            return true
        }
        if (!remainder.startsWith("=")) {
            return false
        }

        remainder = remainder.drop(1).trimStart()
        if (remainder.isEmpty()) {
            return true
        }

        val quote = remainder.first()
        if (quote != '\'' && quote != '"') {
            return false
        }

        val afterOpeningQuote = remainder.drop(1)
        val closingQuoteIndex = afterOpeningQuote.indexOf(quote)
        if (closingQuoteIndex < 0) {
            return true
        }

        val afterClosingQuote = afterOpeningQuote.drop(closingQuoteIndex + 1).trimStart()
        if (afterClosingQuote.isEmpty()) {
            return true
        }

        return ")".startsWith(afterClosingQuote)
    }
}

object OpenAiStreamEventParser {

    fun parse(line: String): OpenAiStreamEvent? {
        val trimmedLine = line.trim()
        if (!trimmedLine.startsWith("data:")) {
            return null
        }

        val payload = trimmedLine.removePrefix("data:").trim()
        if (payload.isBlank()) {
            return null
        }
        if (payload == "[DONE]") {
            return OpenAiStreamEvent(done = true)
        }

        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (exception: Exception) {
            throw LlmClientException("Model stream event was not valid JSON.", exception)
        }

        val error = root.getAsJsonObject("error")?.get("message")?.stringOrNull()
        if (error != null) {
            return OpenAiStreamEvent(error = error)
        }

        val choices = root.getAsJsonArray("choices") ?: return null
        if (choices.size() == 0) {
            return null
        }

        val choice = choices[0].asJsonObject
        val finishReason = choice.get("finish_reason").stringOrNull()
        val delta = choice.getAsJsonObject("delta") ?: return OpenAiStreamEvent(finishReason = finishReason)
        return OpenAiStreamEvent(
            content = delta.get("content").stringOrNull(),
            reasoning = delta.get("reasoning_content").stringOrNull()
                ?: delta.get("reasoning").stringOrNull(),
            toolCallDeltas = toolCallDeltas(delta.getAsJsonArray("tool_calls")),
            finishReason = finishReason,
        )
    }

    private fun toolCallDeltas(toolCalls: JsonArray?): List<OpenAiToolCallDelta> {
        if (toolCalls == null || toolCalls.size() == 0) {
            return emptyList()
        }

        return toolCalls.mapIndexedNotNull { position, element ->
            val toolCall = element.asJsonObject ?: return@mapIndexedNotNull null
            val function = toolCall.getAsJsonObject("function")
            OpenAiToolCallDelta(
                index = toolCall.get("index").intOrNull() ?: position,
                id = toolCall.get("id").stringOrNull(),
                type = toolCall.get("type").stringOrNull(),
                functionName = function?.get("name").stringOrNull(),
                functionArguments = function?.get("arguments").stringOrNull(),
            )
        }
    }
}

private fun JsonElement?.stringOrNull(): String? =
    if (this == null || isJsonNull || !isJsonPrimitive || !asJsonPrimitive.isString) null else asString

private fun JsonElement?.intOrNull(): Int? =
    try {
        if (this == null || isJsonNull || !isJsonPrimitive || !asJsonPrimitive.isNumber) null else asInt
    } catch (_: NumberFormatException) {
        null
    }

private fun JsonElement?.booleanOrNull(): Boolean? =
    if (this == null || isJsonNull || !isJsonPrimitive || !asJsonPrimitive.isBoolean) null else asBoolean

private fun String.jsonObjectOrNull(): JsonObject? =
    try {
        JsonParser.parseString(this).asJsonObject
    } catch (_: Exception) {
        null
    }
