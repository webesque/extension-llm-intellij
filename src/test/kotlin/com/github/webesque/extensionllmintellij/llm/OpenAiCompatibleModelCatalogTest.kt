package com.github.webesque.extensionllmintellij.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Authenticator
import java.net.CookieHandler
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession

class OpenAiCompatibleModelCatalogTest {

    @Test
    fun `models endpoint appends to provider base url`() {
        assertEquals(
            "http://provider.test/v1/models",
            OpenAiCompatibleModelCatalog.modelsEndpointUri(" http://provider.test/v1/ ")?.toString(),
        )
    }

    @Test
    fun `models endpoint maps chat completions url to sibling models endpoint`() {
        assertEquals(
            "http://provider.test/v1/models",
            OpenAiCompatibleModelCatalog.modelsEndpointUri("http://provider.test/v1/chat/completions")?.toString(),
        )
    }

    @Test
    fun `models response parser reads openai model ids`() {
        val modelIds = OpenAiModelsResponseParser.modelIds(
            """
                {
                  "object": "list",
                  "data": [
                    {"id": "qwen3-coder"},
                    {"id": "gpt-4.1-mini"},
                    {"id": "qwen3-coder"}
                  ]
                }
            """.trimIndent(),
        )

        assertEquals(listOf("gpt-4.1-mini", "qwen3-coder"), modelIds)
    }

    @Test
    fun `catalog sends bearer token when api key is configured`() {
        val httpClient = StaticHttpClient(
            statusCode = 200,
            body = """{"data":[{"id":"test-model"}]}""",
        )

        val modelIds = OpenAiCompatibleModelCatalog(httpClient)
            .modelIds(baseUrl = "http://provider.test/v1", apiKey = " test-key ")

        assertEquals(listOf("test-model"), modelIds)
        assertEquals("http://provider.test/v1/models", httpClient.lastRequest?.uri().toString())
        assertEquals("Bearer test-key", httpClient.lastRequest?.headers()?.firstValue("Authorization")?.orElse(null))
    }

    @Test
    fun `catalog returns empty list when models endpoint is unavailable`() {
        val httpClient = StaticHttpClient(
            statusCode = 404,
            body = """{"error":{"message":"not found"}}""",
        )

        val modelIds = OpenAiCompatibleModelCatalog(httpClient)
            .modelIds(baseUrl = "http://provider.test/v1", apiKey = "")

        assertTrue(modelIds.isEmpty())
        assertEquals("http://provider.test/v1/models", httpClient.lastRequest?.uri().toString())
    }
}

private class StaticHttpClient(
    private val statusCode: Int,
    private val body: String,
) : HttpClient() {

    var lastRequest: HttpRequest? = null

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any?> send(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
    ): HttpResponse<T> {
        lastRequest = request
        return StaticHttpResponse(request, statusCode, body) as HttpResponse<T>
    }

    override fun <T : Any?> sendAsync(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
    ): CompletableFuture<HttpResponse<T>> =
        CompletableFuture.completedFuture(send(request, responseBodyHandler))

    override fun <T : Any?> sendAsync(
        request: HttpRequest,
        responseBodyHandler: HttpResponse.BodyHandler<T>,
        pushPromiseHandler: HttpResponse.PushPromiseHandler<T>?,
    ): CompletableFuture<HttpResponse<T>> =
        CompletableFuture.completedFuture(send(request, responseBodyHandler))

    override fun cookieHandler(): Optional<CookieHandler> = Optional.empty()

    override fun connectTimeout(): Optional<Duration> = Optional.empty()

    override fun followRedirects(): Redirect = Redirect.NEVER

    override fun proxy(): Optional<ProxySelector> = Optional.empty()

    override fun sslContext(): SSLContext = SSLContext.getDefault()

    override fun sslParameters(): SSLParameters = SSLParameters()

    override fun authenticator(): Optional<Authenticator> = Optional.empty()

    override fun version(): Version = Version.HTTP_1_1

    override fun executor(): Optional<Executor> = Optional.empty()
}

private class StaticHttpResponse<T>(
    private val request: HttpRequest,
    private val statusCode: Int,
    private val body: T,
) : HttpResponse<T> {

    override fun statusCode(): Int = statusCode

    override fun request(): HttpRequest = request

    override fun previousResponse(): Optional<HttpResponse<T>> = Optional.empty()

    override fun headers(): HttpHeaders = HttpHeaders.of(emptyMap()) { _, _ -> true }

    override fun body(): T = body

    override fun sslSession(): Optional<SSLSession> = Optional.empty()

    override fun uri(): URI = request.uri()

    override fun version(): HttpClient.Version = HttpClient.Version.HTTP_1_1
}
