package com.github.webesque.extensionllmintellij.llm

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

internal class OpenAiCompatibleModelCatalog(
    private val httpClient: HttpClient = HttpClient
        .newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build(),
) {

    fun modelIds(baseUrl: String, apiKey: String): List<String> {
        val endpoint = modelsEndpointUri(baseUrl) ?: return emptyList()
        val request = try {
            HttpRequest
                .newBuilder(endpoint)
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .apply {
                    val normalizedApiKey = apiKey.trim()
                    if (normalizedApiKey.isNotBlank()) {
                        header("Authorization", "Bearer $normalizedApiKey")
                    }
                }
                .build()
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }

        val response = try {
            httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            return emptyList()
        } catch (_: IOException) {
            return emptyList()
        } catch (_: RuntimeException) {
            return emptyList()
        }

        if (response.statusCode() !in 200..299) {
            return emptyList()
        }

        return OpenAiModelsResponseParser.modelIds(response.body())
    }

    companion object {
        private const val CHAT_COMPLETIONS_PATH = "/chat/completions"
        private const val MODELS_PATH = "/models"

        fun modelsEndpointUri(baseUrl: String): URI? {
            val normalizedBaseUrl = baseUrl.trim().trimEnd('/')
            if (normalizedBaseUrl.isBlank()) {
                return null
            }

            val endpoint = when {
                normalizedBaseUrl.endsWith(MODELS_PATH, ignoreCase = true) ->
                    normalizedBaseUrl
                normalizedBaseUrl.endsWith(CHAT_COMPLETIONS_PATH, ignoreCase = true) ->
                    normalizedBaseUrl.dropLast(CHAT_COMPLETIONS_PATH.length) + MODELS_PATH
                else ->
                    "$normalizedBaseUrl$MODELS_PATH"
            }

            return try {
                URI.create(endpoint)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

internal object OpenAiModelsResponseParser {

    fun modelIds(responseBody: String): List<String> {
        val root = try {
            JsonParser.parseString(responseBody).asJsonObject
        } catch (_: Exception) {
            return emptyList()
        }

        val models = root.arrayOrNull("data") ?: root.arrayOrNull("models") ?: return emptyList()
        return models
            .mapNotNull(::modelId)
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun modelId(element: JsonElement): String? =
        when {
            element.isJsonPrimitive && element.asJsonPrimitive.isString ->
                element.asString
            element.isJsonObject -> {
                val model = element.asJsonObject
                model.get("id").stringOrNull()
                    ?: model.get("name").stringOrNull()
                    ?: model.get("model").stringOrNull()
            }
            else -> null
        }

    private fun JsonObject.arrayOrNull(name: String) =
        get(name)?.takeIf(JsonElement::isJsonArray)?.asJsonArray

    private fun JsonElement?.stringOrNull(): String? =
        try {
            this?.takeIf(JsonElement::isJsonPrimitive)?.asString
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
}
