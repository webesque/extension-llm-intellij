package com.github.webesque.extensionllmintellij.llm

import com.github.webesque.extensionllmintellij.settings.LlmSettingsState
import com.google.gson.JsonParser
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Authenticator
import java.net.CookieHandler
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession

class OpenAiUserClarificationToolTest : BasePlatformTestCase() {

    fun testUserClarificationToolPausesForAnswerAndContinuesWithAnswerContext() {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val httpClient = ScriptedHttpClient(
            listOf(
                """
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_clarify","type":"function","function":{"name":"${LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME}","arguments":"{\"question\":\"Which naming convention should this follow?\"}"}}]},"finish_reason":null}]}

                data: [DONE]
                """.trimIndent(),
                """
                data: {"choices":[{"delta":{"content":"Use snake_case."},"finish_reason":null}]}

                data: [DONE]
                """.trimIndent(),
            ),
        )
        val client = OpenAiCompatibleLlmClient(httpClient)
        val answerText = StringBuilder()
        var clarificationQuestion: String? = null

        try {
            settings.loadState(
                previousSettings.copySettings().apply {
                    baseUrl = "http://example.test/v1"
                    model = "test-model"
                },
            )

            client.streamAnswer(
                request = LlmAnswerRequest(
                    question = "Implement the missing formatter.",
                    targetDescription = "Current file",
                    targetText = "class Formatter",
                    fileText = "class Formatter",
                    filePath = "src/Formatter.kt",
                    projectLookupTools = null,
                ),
                indicator = EmptyProgressIndicator(),
            ) { chunk ->
                chunk.userClarificationRequest?.let { request ->
                    clarificationQuestion = request.question
                    request.answer.complete("Use snake_case.")
                }
                chunk.content?.let(answerText::append)
            }

            assertEquals("Which naming convention should this follow?", clarificationQuestion)
            assertEquals("Use snake_case.", answerText.toString())
            assertEquals(2, httpClient.requestBodies.size)

            val firstBody = JsonParser.parseString(httpClient.requestBodies[0]).asJsonObject
            val firstTools = firstBody.getAsJsonArray("tools")
            assertTrue(firstTools.hasToolNamed(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME))
            assertFalse(firstTools.hasToolNamed(LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME))

            val secondBody = JsonParser.parseString(httpClient.requestBodies[1]).asJsonObject
            val secondUserPrompt = secondBody
                .getAsJsonArray("messages")[1]
                .asJsonObject
                .get("content")
                .asString
            assertTrue(secondUserPrompt.contains(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME))
            assertTrue(secondUserPrompt.contains("Which naming convention should this follow?"))
            assertTrue(secondUserPrompt.contains("Use snake_case."))
        } finally {
            settings.loadState(previousSettings)
        }
    }

    fun testUserClarificationToolSupportsMultipleQuestionRounds() {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val httpClient = ScriptedHttpClient(
            listOf(
                clarificationToolResponse(
                    id = "call_style",
                    question = "Which style should this use?",
                ),
                clarificationToolResponse(
                    id = "call_limit",
                    question = "What maximum item count should it enforce?",
                ),
                """
                data: {"choices":[{"delta":{"content":"Use compact style with a maximum of 12 items."},"finish_reason":null}]}

                data: [DONE]
                """.trimIndent(),
            ),
        )
        val client = OpenAiCompatibleLlmClient(httpClient)
        val answerText = StringBuilder()
        val clarificationQuestions = mutableListOf<String>()

        try {
            settings.loadState(
                previousSettings.copySettings().apply {
                    baseUrl = "http://example.test/v1"
                    model = "test-model"
                },
            )

            client.streamAnswer(
                request = LlmAnswerRequest(
                    question = "Implement the missing formatter.",
                    targetDescription = "Current file",
                    targetText = "class Formatter",
                    fileText = "class Formatter",
                    filePath = "src/Formatter.kt",
                    projectLookupTools = null,
                ),
                indicator = EmptyProgressIndicator(),
            ) { chunk ->
                chunk.userClarificationRequest?.let { request ->
                    clarificationQuestions += request.question
                    request.answer.complete(
                        when (request.question) {
                            "Which style should this use?" -> "Use compact style."
                            "What maximum item count should it enforce?" -> "Use 12 items."
                            else -> error("Unexpected clarification question: ${request.question}")
                        },
                    )
                }
                chunk.content?.let(answerText::append)
            }

            assertEquals(
                listOf(
                    "Which style should this use?",
                    "What maximum item count should it enforce?",
                ),
                clarificationQuestions,
            )
            assertEquals("Use compact style with a maximum of 12 items.", answerText.toString())
            assertEquals(3, httpClient.requestBodies.size)

            val thirdBody = JsonParser.parseString(httpClient.requestBodies[2]).asJsonObject
            val thirdUserPrompt = thirdBody
                .getAsJsonArray("messages")[1]
                .asJsonObject
                .get("content")
                .asString
            assertTrue(thirdUserPrompt.contains("Which style should this use?"))
            assertTrue(thirdUserPrompt.contains("Use compact style."))
            assertTrue(thirdUserPrompt.contains("What maximum item count should it enforce?"))
            assertTrue(thirdUserPrompt.contains("Use 12 items."))
        } finally {
            settings.loadState(previousSettings)
        }
    }

    fun testAnswerContentStreamsBeforeResponseCompletes() {
        assertContentStreamsBeforeDone { client, indicator, onChunk ->
            client.streamAnswer(
                request = LlmAnswerRequest(
                    question = "Explain the formatter.",
                    targetDescription = "Current file",
                    targetText = "class Formatter",
                    fileText = "class Formatter",
                    filePath = "src/Formatter.kt",
                    projectLookupTools = null,
                ),
                indicator = indicator,
                onChunk = onChunk,
            )
        }
    }

    fun testGeneratedCodeStreamsBeforeResponseCompletes() {
        assertContentStreamsBeforeDone { client, indicator, onChunk ->
            client.streamCode(
                request = LlmGenerationRequest(
                    prompt = "Add the formatter body.",
                    fileText = "class Formatter",
                    filePath = "src/Formatter.kt",
                    prefixContext = "class Formatter",
                    insertionTarget = "inside class Formatter",
                    projectLookupTools = null,
                ),
                indicator = indicator,
                onChunk = onChunk,
            )
        }
    }

    fun testGeneratedCodeLeavesThinkingAndSamplingToProviderByDefault() {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val propertyName = OpenAiChatRequestBodies.CHAT_TEMPLATE_THINKING_ENABLED_PROPERTY
        val previousPropertyValue = System.getProperty(propertyName)
        val httpClient = ScriptedHttpClient(
            listOf(
                """
                data: {"choices":[{"delta":{"content":"generated()"},"finish_reason":null}]}

                data: [DONE]
                """.trimIndent(),
            ),
        )
        val client = OpenAiCompatibleLlmClient(httpClient)

        try {
            System.clearProperty(propertyName)
            settings.loadState(
                previousSettings.copySettings().apply {
                    baseUrl = "http://example.test/v1"
                    model = "test-model"
                },
            )

            client.streamCode(
                request = LlmGenerationRequest(
                    prompt = "Generate a call.",
                    fileText = "fun run() {}",
                    filePath = "src/Sample.kt",
                    prefixContext = "fun run() {}",
                    insertionTarget = "inside run",
                    projectLookupTools = null,
                ),
                indicator = EmptyProgressIndicator(),
            ) {
            }

            val body = JsonParser.parseString(httpClient.requestBodies.single()).asJsonObject
            assertFalse(body.has("chat_template_kwargs"))
            assertFalse(body.has("thinking_budget_tokens"))
            assertFalse(body.has("temperature"))
        } finally {
            if (previousPropertyValue == null) {
                System.clearProperty(propertyName)
            } else {
                System.setProperty(propertyName, previousPropertyValue)
            }
            settings.loadState(previousSettings)
        }
    }

    fun testProjectLookupToolHasNoPerChatCallLimit() {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val lookupPaths = mutableListOf<String>()
        val httpClient = ScriptedHttpClient(
            (1..9).map { index ->
                projectLookupToolResponse(
                    id = "call_lookup_$index",
                    path = "src/File$index.kt",
                )
            } + """
                data: {"choices":[{"delta":{"content":"done"},"finish_reason":null}]}

                data: [DONE]
                """.trimIndent(),
        )
        val client = OpenAiCompatibleLlmClient(httpClient)
        val answerText = StringBuilder()

        try {
            settings.loadState(
                previousSettings.copySettings().apply {
                    baseUrl = "http://example.test/v1"
                    model = "test-model"
                },
            )

            client.streamAnswer(
                request = LlmAnswerRequest(
                    question = "Read all referenced files.",
                    targetDescription = "Current file",
                    targetText = "class Formatter",
                    fileText = "class Formatter",
                    filePath = "src/Formatter.kt",
                    projectLookupTools = ProjectLookupTools(
                        GetProjectFileTool { path, _ ->
                            lookupPaths += path
                            """{"path":"$path","content":"loaded"}"""
                        },
                    ),
                ),
                indicator = EmptyProgressIndicator(),
            ) { chunk ->
                chunk.content?.let(answerText::append)
            }

            assertEquals("done", answerText.toString())
            assertEquals((1..9).map { "src/File$it.kt" }, lookupPaths)
            assertFalse(httpClient.requestBodies.joinToString("\n").contains("Project lookup tool limit reached"))
        } finally {
            settings.loadState(previousSettings)
        }
    }

    private fun assertContentStreamsBeforeDone(
        stream: (
            client: OpenAiCompatibleLlmClient,
            indicator: EmptyProgressIndicator,
            onChunk: (LlmStreamChunk) -> Unit,
        ) -> LlmStreamResult,
    ) {
        val settings = LlmSettingsState.instance
        val previousSettings = settings.state.copySettings()
        val sawFirstContent = AtomicBoolean(false)
        val sawFirstContentBeforeDone = AtomicBoolean(false)
        val httpClient = ScriptedHttpClient(
            streams = listOf {
                ObservableSegmentInputStream(
                    segments = listOf(
                        """data: {"choices":[{"delta":{"content":"first"},"finish_reason":null}]}""" + "\n\n",
                        """data: {"choices":[{"delta":{"content":" second"},"finish_reason":null}]}""" + "\n\n",
                        "data: [DONE]\n\n",
                    ),
                ) { segmentIndex ->
                    if (segmentIndex == 2) {
                        sawFirstContentBeforeDone.set(sawFirstContent.get())
                    }
                }
            },
        )
        val client = OpenAiCompatibleLlmClient(httpClient)
        val streamedContent = StringBuilder()

        try {
            settings.loadState(
                previousSettings.copySettings().apply {
                    baseUrl = "http://example.test/v1"
                    model = "test-model"
                },
            )

            stream(client, EmptyProgressIndicator()) { chunk ->
                chunk.content?.let { content ->
                    if (content == "first") {
                        sawFirstContent.set(true)
                    }
                    streamedContent.append(content)
                }
            }

            assertEquals("first second", streamedContent.toString())
            assertTrue(
                "Expected first content chunk to be delivered before the stream reader consumed [DONE].",
                sawFirstContentBeforeDone.get(),
            )
        } finally {
            settings.loadState(previousSettings)
        }
    }

    private fun clarificationToolResponse(id: String, question: String): String =
        """
        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","type":"function","function":{"name":"${LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME}","arguments":"{\"question\":\"$question\"}"}}]},"finish_reason":null}]}

        data: [DONE]
        """.trimIndent()

    private fun projectLookupToolResponse(id: String, path: String): String =
        """
        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","type":"function","function":{"name":"${LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME}","arguments":"{\"path\":\"$path\"}"}}]},"finish_reason":null}]}

        data: [DONE]
        """.trimIndent()

    private fun LlmSettingsState.Settings.copySettings(): LlmSettingsState.Settings =
        LlmSettingsState.Settings().also { copy ->
            copy.baseUrl = baseUrl
            copy.model = model
            copy.automaticallyOpenAnswersWindow = automaticallyOpenAnswersWindow
            copy.codeGenerationPrompt = codeGenerationPrompt
            copy.questionAnswerPrompt = questionAnswerPrompt
        }

    private fun com.google.gson.JsonArray.hasToolNamed(name: String): Boolean =
        map { it.asJsonObject }
            .any { it.getAsJsonObject("function").get("name").asString == name }
}

private class ScriptedHttpClient(
    responses: List<String> = emptyList(),
    streams: List<() -> InputStream> = responses.map { responseText ->
        { ByteArrayInputStream(responseText.toByteArray(StandardCharsets.UTF_8)) }
    },
) : HttpClient() {
    private val streams = java.util.ArrayDeque(streams)
    val requestBodies: MutableList<String> = mutableListOf()

    override fun cookieHandler(): Optional<CookieHandler> = Optional.empty()

    override fun connectTimeout(): Optional<Duration> = Optional.empty()

    override fun followRedirects(): Redirect = Redirect.NEVER

    override fun proxy(): Optional<ProxySelector> = Optional.empty()

    override fun sslContext(): SSLContext = SSLContext.getDefault()

    override fun sslParameters(): SSLParameters = SSLParameters()

    override fun authenticator(): Optional<Authenticator> = Optional.empty()

    override fun version(): Version = Version.HTTP_1_1

    override fun executor(): Optional<Executor> = Optional.empty()

    override fun <T : Any?> send(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
    ): HttpResponse<T> {
        throw UnsupportedOperationException("Synchronous requests are not used by this test.")
    }

    override fun <T : Any?> sendAsync(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
    ): CompletableFuture<HttpResponse<T>> {
        requestBodies += request.bodyText()
        val body = streams.removeFirst().invoke()
        @Suppress("UNCHECKED_CAST")
        return CompletableFuture.completedFuture(ScriptedHttpResponse(request, body as T))
    }

    override fun <T : Any?> sendAsync(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
        pushPromiseHandler: HttpResponse.PushPromiseHandler<T>,
    ): CompletableFuture<HttpResponse<T>> =
        sendAsync(request, responseBodyHandler)
}

private class ScriptedHttpResponse<T>(
    private val request: HttpRequest,
    private val body: T,
) : HttpResponse<T> {
    override fun statusCode(): Int = 200

    override fun request(): HttpRequest = request

    override fun previousResponse(): Optional<HttpResponse<T>> = Optional.empty()

    override fun headers(): HttpHeaders = HttpHeaders.of(emptyMap()) { _, _ -> true }

    override fun body(): T = body

    override fun sslSession(): Optional<SSLSession> = Optional.empty()

    override fun uri(): URI = request.uri()

    override fun version(): HttpClient.Version = HttpClient.Version.HTTP_1_1
}

private class ObservableSegmentInputStream(
    private val segments: List<String>,
    private val beforeSegment: (Int) -> Unit,
) : InputStream() {
    private var segmentIndex = 0
    private var currentSegment = ByteArray(0)
    private var offset = 0

    override fun read(): Int {
        val singleByte = ByteArray(1)
        val read = read(singleByte, 0, 1)
        return if (read == -1) -1 else singleByte[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, off: Int, len: Int): Int {
        if (len == 0) {
            return 0
        }
        if (!ensureSegment()) {
            return -1
        }

        val byteCount = minOf(len, currentSegment.size - offset)
        System.arraycopy(currentSegment, offset, buffer, off, byteCount)
        offset += byteCount
        return byteCount
    }

    private fun ensureSegment(): Boolean {
        while (offset >= currentSegment.size) {
            if (segmentIndex >= segments.size) {
                return false
            }

            beforeSegment(segmentIndex)
            currentSegment = segments[segmentIndex].toByteArray(StandardCharsets.UTF_8)
            offset = 0
            segmentIndex++
        }

        return true
    }
}

private fun HttpRequest.bodyText(): String {
    val publisher = bodyPublisher().orElseThrow()
    val subscriber = BodyTextSubscriber()
    publisher.subscribe(subscriber)
    return subscriber.result.get(5, TimeUnit.SECONDS)
}

private class BodyTextSubscriber : Flow.Subscriber<ByteBuffer> {
    private val bytes = ByteArrayOutputStream()
    val result: CompletableFuture<String> = CompletableFuture()

    override fun onSubscribe(subscription: Flow.Subscription) {
        subscription.request(Long.MAX_VALUE)
    }

    override fun onNext(item: ByteBuffer) {
        val chunk = ByteArray(item.remaining())
        item.get(chunk)
        bytes.write(chunk)
    }

    override fun onError(throwable: Throwable) {
        result.completeExceptionally(throwable)
    }

    override fun onComplete() {
        result.complete(bytes.toString(StandardCharsets.UTF_8.name()))
    }
}
