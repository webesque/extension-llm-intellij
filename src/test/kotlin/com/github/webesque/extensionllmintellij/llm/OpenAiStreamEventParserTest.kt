package com.github.webesque.extensionllmintellij.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiStreamEventParserTest {

    @Test
    fun `parses content delta from server sent event`() {
        val event = OpenAiStreamEventParser.parse(
            """data: {"choices":[{"delta":{"content":"println(value)"}}]}""",
        )

        assertEquals("println(value)", event?.content)
    }

    @Test
    fun `parses reasoning content delta from server sent event`() {
        val event = OpenAiStreamEventParser.parse(
            """data: {"choices":[{"delta":{"reasoning_content":"Checking the selected branch."}}]}""",
        )

        assertEquals("Checking the selected branch.", event?.reasoning)
    }

    @Test
    fun `parses reasoning delta from server sent event`() {
        val event = OpenAiStreamEventParser.parse(
            """data: {"choices":[{"delta":{"reasoning":"Inspecting the loop condition."}}]}""",
        )

        assertEquals("Inspecting the loop condition.", event?.reasoning)
    }

    @Test
    fun `parses mixed reasoning and answer content`() {
        val event = OpenAiStreamEventParser.parse(
            """data: {"choices":[{"delta":{"reasoning_content":"Reading selection.","content":"It validates input."}}]}""",
        )

        assertEquals("Reading selection.", event?.reasoning)
        assertEquals("It validates input.", event?.content)
    }

    @Test
    fun `parses streamed tool call delta`() {
        val event = OpenAiStreamEventParser.parse(
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"read_file_matching","arguments":"{\"path\":\"src/Example.php\"}"}}]},"finish_reason":null}]}""",
        )

        val toolCall = event?.toolCallDeltas?.single()
        assertEquals(0, toolCall?.index)
        assertEquals("call_1", toolCall?.id)
        assertEquals("function", toolCall?.type)
        assertEquals("read_file_matching", toolCall?.functionName)
        assertEquals("""{"path":"src/Example.php"}""", toolCall?.functionArguments)
    }

    @Test
    fun `accumulates streamed tool call arguments`() {
        val accumulator = OpenAiToolCallAccumulator()

        accumulator.append(
            OpenAiToolCallDelta(
                index = 0,
                id = "call_1",
                type = "function",
                functionName = "read_file_matching",
                functionArguments = """{"path":""",
            ),
        )
        accumulator.append(
            OpenAiToolCallDelta(
                index = 0,
                functionArguments = """"src/Example.php"}""",
            ),
        )

        val toolCall = accumulator.toolCalls().single()
        assertEquals("call_1", toolCall.id)
        assertEquals("read_file_matching", toolCall.name)
        assertEquals("""{"path":"src/Example.php"}""", toolCall.arguments)
    }

    @Test
    fun `parses content-only read file matching calls`() {
        val toolCalls = OpenAiTextToolCallParser.parse(
            content = """
                read_file_matching(path="src/main/kotlin/com/example/A.kt")
                read_file_matching(path='src/main/kotlin/com/example/B.kt')
            """.trimIndent(),
            includeProjectLookupTools = true,
        )

        assertEquals(2, toolCalls.size)
        assertEquals("read_file_matching", toolCalls[0].name)
        assertEquals("""{"path":"src/main/kotlin/com/example/A.kt"}""", toolCalls[0].arguments)
        assertEquals("""{"path":"src/main/kotlin/com/example/B.kt"}""", toolCalls[1].arguments)
    }

    @Test
    fun `content stream buffers split textual tool call until round completion`() {
        val emittedContent = mutableListOf<String>()
        val stream = OpenAiContentStream(includeProjectLookupTools = true) {
            emittedContent += it
        }

        stream.append("read_file")
        stream.append("""_matching(path="src/main/kotlin/com/example/A.kt")""")
        val toolCalls = stream.toolCallsOrEmitRemaining()

        assertTrue(emittedContent.isEmpty())
        assertEquals(1, toolCalls.size)
        assertEquals("read_file_matching", toolCalls[0].name)
        assertEquals("""{"path":"src/main/kotlin/com/example/A.kt"}""", toolCalls[0].arguments)
    }

    @Test
    fun `content stream emits ordinary content once it cannot be a textual tool call`() {
        val emittedContent = mutableListOf<String>()
        val stream = OpenAiContentStream(includeProjectLookupTools = true) {
            emittedContent += it
        }

        stream.append("return")
        stream.append(" value")
        val toolCalls = stream.toolCallsOrEmitRemaining()

        assertTrue(toolCalls.isEmpty())
        assertEquals(listOf("return", " value"), emittedContent)
    }

    @Test
    fun `ignores mixed content and textual tool call output`() {
        val toolCalls = OpenAiTextToolCallParser.parse(
            content = """
                val path = "src/main/kotlin/com/example/A.kt"
                read_file_matching(path=path)
            """.trimIndent(),
            includeProjectLookupTools = true,
        )

        assertTrue(toolCalls.isEmpty())
    }

    @Test
    fun `parses done event`() {
        val event = OpenAiStreamEventParser.parse("data: [DONE]")

        assertTrue(event?.done == true)
    }

    @Test
    fun `ignores non data server sent event lines`() {
        assertNull(OpenAiStreamEventParser.parse("event: completion"))
    }
}
