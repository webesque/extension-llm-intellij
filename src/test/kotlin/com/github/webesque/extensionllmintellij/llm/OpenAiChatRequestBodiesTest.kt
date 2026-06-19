package com.github.webesque.extensionllmintellij.llm

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiChatRequestBodiesTest {

    @Test
    fun `includes user clarification tool when project file lookup is disabled`() {
        val body = JsonParser.parseString(
            OpenAiChatRequestBodies.requestBody(
                model = "test-model",
                messages = listOf(message("user", "hello")),
                includeProjectLookupTools = false,
            ),
        ).asJsonObject

        val tools = body.getAsJsonArray("tools")
        assertEquals(1, tools.size())
        assertFalse(body.has("tool_choice"))

        val clarificationTool = tools.toolByName(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME)
        val clarificationFunction = clarificationTool.getAsJsonObject("function")
        val clarificationParameters = clarificationFunction.getAsJsonObject("parameters")
        val description = clarificationFunction.get("description").asString

        assertEquals("function", clarificationTool.get("type").asString)
        assertEquals(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME, clarificationFunction.get("name").asString)
        assertTrue(description.contains("Ask the IDE user"))
        assertTrue(description.contains("instead of guessing"))
        assertTrue(clarificationParameters.getAsJsonArray("required").containsString("question"))
        assertEquals(false, clarificationParameters.get("additionalProperties").asBoolean)
        assertFalse(tools.hasToolNamed(LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME))
    }

    @Test
    fun `includes read file matching tool when project file lookup is enabled`() {
        val body = JsonParser.parseString(
            OpenAiChatRequestBodies.requestBody(
                model = "test-model",
                messages = listOf(message("user", "hello")),
                includeProjectLookupTools = true,
            ),
        ).asJsonObject

        val tools = body.getAsJsonArray("tools")
        assertEquals(2, tools.size())
        assertFalse(body.has("tool_choice"))

        val fileTool = tools.toolByName(LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME)
        val fileFunction = fileTool.getAsJsonObject("function")
        val fileParameters = fileFunction.getAsJsonObject("parameters")
        val description = fileFunction.get("description").asString
        val messages = body.getAsJsonArray("messages")

        assertEquals("function", fileTool.get("type").asString)
        assertEquals(LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME, fileFunction.get("name").asString)
        assertTrue(description.contains("Read one project text file"))
        assertTrue(description.contains("retry with the best concrete path"))
        assertTrue(description.contains("inferred symbol path"))
        assertTrue(fileParameters.getAsJsonArray("required").containsString("path"))
        assertEquals(false, fileParameters.get("additionalProperties").asBoolean)
        assertEquals("hello", messages[0].asJsonObject.get("content").asString)
    }

    @Test
    fun `can disable user clarification tool`() {
        val body = JsonParser.parseString(
            OpenAiChatRequestBodies.requestBody(
                model = "test-model",
                messages = listOf(message("user", "hello")),
                includeProjectLookupTools = true,
                includeUserClarificationTool = false,
            ),
        ).asJsonObject

        val tools = body.getAsJsonArray("tools")
        assertEquals(1, tools.size())
        assertFalse(tools.hasToolNamed(LlmPromptStrings.ASK_USER_CLARIFICATION_TOOL_NAME))
        assertTrue(tools.hasToolNamed(LlmPromptStrings.READ_FILE_MATCHING_TOOL_NAME))
    }

    @Test
    fun `omits tools array when all tools are disabled`() {
        val body = JsonParser.parseString(
            OpenAiChatRequestBodies.requestBody(
                model = "test-model",
                messages = listOf(message("user", "hello")),
                includeProjectLookupTools = false,
                includeUserClarificationTool = false,
            ),
        ).asJsonObject

        assertFalse(body.has("tools"))
    }

    @Test
    fun `omits model when model is blank`() {
        val body = JsonParser.parseString(
            OpenAiChatRequestBodies.requestBody(
                model = "  ",
                messages = listOf(message("user", "hello")),
                includeProjectLookupTools = false,
                includeUserClarificationTool = false,
            ),
        ).asJsonObject

        assertFalse(body.has("model"))
    }

    @Test
    fun `can disable chat template thinking`() {
        val body = JsonParser.parseString(
            OpenAiChatRequestBodies.requestBody(
                model = "test-model",
                messages = listOf(message("user", "hello")),
                includeProjectLookupTools = true,
                includeChatTemplateThinking = false,
            ),
        ).asJsonObject

        val chatTemplateKwargs = body.getAsJsonObject("chat_template_kwargs")
        assertEquals(false, chatTemplateKwargs.get("enable_thinking").asBoolean)
        assertFalse(body.has("thinking_budget_tokens"))
        assertFalse(body.has("temperature"))
    }

    @Test
    fun `parses read file matching arguments`() {
        val arguments = ReadFileMatchingToolArguments.parse(
            """{"path":"src/main/kotlin/Sample.kt"}""",
        )

        assertEquals("src/main/kotlin/Sample.kt", arguments?.path)
    }

    @Test
    fun `parses ask user clarification arguments`() {
        val arguments = AskUserClarificationToolArguments.parse(
            """{"question":"Which naming convention should this follow?"}""",
        )

        assertEquals("Which naming convention should this follow?", arguments?.question)
    }

    private fun message(role: String, content: String): JsonObject =
        JsonObject().apply {
            addProperty("role", role)
            addProperty("content", content)
        }

    private fun com.google.gson.JsonArray.containsString(value: String): Boolean =
        any { it.asString == value }

    private fun com.google.gson.JsonArray.toolByName(name: String): JsonObject =
        map { it.asJsonObject }
            .first { it.getAsJsonObject("function").get("name").asString == name }

    private fun com.google.gson.JsonArray.hasToolNamed(name: String): Boolean =
        map { it.asJsonObject }
            .any { it.getAsJsonObject("function").get("name").asString == name }
}
