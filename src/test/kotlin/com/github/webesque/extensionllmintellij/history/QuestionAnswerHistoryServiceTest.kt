package com.github.webesque.extensionllmintellij.history

import com.github.webesque.extensionllmintellij.ui.SelectionAnswerSourceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class QuestionAnswerHistoryServiceTest {

    @Test
    fun `stores completed question reasoning and answer`() {
        val service = QuestionAnswerHistoryService()
        val handle = service.startQuestion("Why does this return null?", sourceContext())

        handle.append(reasoning = "Checking branch conditions.", answer = null)
        handle.append(reasoning = null, answer = "It returns null when the input is blank.")
        handle.complete(hasAnswer = true)

        val entry = service.snapshot().single()
        assertEquals("Why does this return null?", entry.question)
        assertEquals("Checking branch conditions.", entry.reasoning)
        assertEquals("It returns null when the input is blank.", entry.answer)
        assertEquals("", entry.toolActivity)
        assertEquals(QuestionAnswerHistoryEntryKind.QUESTION, entry.kind)
        assertEquals(QuestionAnswerHistoryStatus.COMPLETE, entry.status)
        assertNotNull(entry.finishedAt)
    }

    @Test
    fun `stores completed code generation prompt and generated code`() {
        val service = QuestionAnswerHistoryService()
        val handle = service.startCodeGeneration("Generate a formatter.", sourceContext())

        handle.append(reasoning = "Checking local scope.", answer = null)
        handle.append(reasoning = null, answer = "fun format(): String = value.trim()")
        handle.complete(hasAnswer = true)

        val entry = service.snapshot().single()
        assertEquals("Generate a formatter.", entry.question)
        assertEquals("Checking local scope.", entry.reasoning)
        assertEquals("fun format(): String = value.trim()", entry.answer)
        assertEquals(QuestionAnswerHistoryEntryKind.CODE_GENERATION, entry.kind)
        assertEquals(QuestionAnswerHistoryStatus.COMPLETE, entry.status)
    }

    @Test
    fun `stores project lookup activity separately from reasoning and answer`() {
        val service = QuestionAnswerHistoryService()
        val handle = service.startQuestion("Where is this defined?", sourceContext())

        handle.append(
            reasoning = null,
            answer = null,
            toolActivity = "Tool call: read_file_matching\nArguments:\n{\"path\":\"src/ExampleService.php\"}",
        )
        handle.append(
            reasoning = null,
            answer = null,
            toolActivity = "Tool result: read_file_matching\nProject file read returned src/ExampleService.php.",
        )

        val entry = service.snapshot().single()
        assertEquals("", entry.reasoning)
        assertEquals("", entry.answer)
        assertEquals(
            "Tool call: read_file_matching\nArguments:\n{\"path\":\"src/ExampleService.php\"}\n\n" +
                "Tool result: read_file_matching\nProject file read returned src/ExampleService.php.",
            entry.toolActivity,
        )
    }

    @Test
    fun `stores prompt transcript separately from question and answer`() {
        val service = QuestionAnswerHistoryService()
        val handle = service.startQuestion("Where is this defined?", sourceContext())

        handle.setPromptTranscript("System prompt:\nUse project context.\n\nUser prompt:\nWhere is this defined?")

        val entry = service.snapshot().single()
        assertEquals(
            "System prompt:\nUse project context.\n\nUser prompt:\nWhere is this defined?",
            entry.promptTranscript,
        )
        assertEquals("", entry.reasoning)
        assertEquals("", entry.answer)
    }

    @Test
    fun `notifies listeners when entries change`() {
        val service = QuestionAnswerHistoryService()
        val events = mutableListOf<QuestionAnswerHistoryEvent>()
        service.addListener(QuestionAnswerHistoryListener { events += it })

        val handle = service.startQuestion("Why?", sourceContext())
        handle.append(reasoning = "Reading context.", answer = null)
        handle.complete(hasAnswer = false)

        val changedEntries = events
            .filterIsInstance<QuestionAnswerHistoryEvent.EntryChanged>()
            .map { it.entry }
        assertEquals(3, changedEntries.size)
        assertEquals(QuestionAnswerHistoryStatus.IN_PROGRESS, changedEntries[0].status)
        assertEquals("Reading context.", changedEntries[1].reasoning)
        assertEquals(QuestionAnswerHistoryStatus.EMPTY, changedEntries[2].status)
    }

    @Test
    fun `notifies listeners when history is cleared`() {
        val service = QuestionAnswerHistoryService()
        val events = mutableListOf<QuestionAnswerHistoryEvent>()
        service.addListener(QuestionAnswerHistoryListener { events += it })

        service.startQuestion("Why?", sourceContext())
        events.clear()

        service.clear()

        assertEquals(listOf(QuestionAnswerHistoryEvent.Cleared), events)
    }

    @Test
    fun `closed listener registration stops notifications`() {
        val service = QuestionAnswerHistoryService()
        val events = mutableListOf<QuestionAnswerHistoryEvent>()
        val registration = service.addListener(QuestionAnswerHistoryListener { events += it })

        registration.close()
        service.startQuestion("Why?", sourceContext())

        assertEquals(emptyList<QuestionAnswerHistoryEvent>(), events)
    }

    @Test
    fun `returns newest questions first`() {
        val service = QuestionAnswerHistoryService()

        service.startQuestion("First?", sourceContext()).complete(hasAnswer = false)
        service.startQuestion("Second?", sourceContext()).complete(hasAnswer = false)

        assertEquals(listOf("Second?", "First?"), service.snapshot().map { it.question })
    }

    @Test
    fun `records failed and canceled requests`() {
        val service = QuestionAnswerHistoryService()
        val failed = service.startQuestion("Failed?", sourceContext())
        val canceled = service.startQuestion("Canceled?", sourceContext())

        failed.fail("Provider failed.")
        canceled.cancel()

        val entries = service.snapshot().associateBy { it.question }
        assertEquals(QuestionAnswerHistoryStatus.FAILED, entries.getValue("Failed?").status)
        assertEquals("Provider failed.", entries.getValue("Failed?").errorMessage)
        assertEquals(QuestionAnswerHistoryStatus.CANCELED, entries.getValue("Canceled?").status)
    }

    private fun sourceContext(): SelectionAnswerSourceContext =
        SelectionAnswerSourceContext(
            promptSnippet = "Why?",
            filePath = "src/Sample.kt",
            lineNumber = 12,
        )
}
