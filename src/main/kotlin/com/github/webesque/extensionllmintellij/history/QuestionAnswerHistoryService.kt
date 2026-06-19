package com.github.webesque.extensionllmintellij.history

import com.github.webesque.extensionllmintellij.ui.SelectionAnswerSourceContext
import com.intellij.openapi.components.Service
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Service(Service.Level.PROJECT)
class QuestionAnswerHistoryService {

    private val lock = ReentrantLock()
    private val entries = LinkedHashMap<Long, MutableQuestionAnswerHistoryEntry>()
    private val listeners = CopyOnWriteArrayList<QuestionAnswerHistoryListener>()
    private var nextId = 1L

    fun startQuestion(
        question: String,
        sourceContext: SelectionAnswerSourceContext,
    ): QuestionAnswerHistoryHandle =
        startEntry(
            prompt = question,
            sourceContext = sourceContext,
            kind = QuestionAnswerHistoryEntryKind.QUESTION,
        )

    fun startCodeGeneration(
        prompt: String,
        sourceContext: SelectionAnswerSourceContext,
    ): QuestionAnswerHistoryHandle =
        startEntry(
            prompt = prompt,
            sourceContext = sourceContext,
            kind = QuestionAnswerHistoryEntryKind.CODE_GENERATION,
        )

    private fun startEntry(
        prompt: String,
        sourceContext: SelectionAnswerSourceContext,
        kind: QuestionAnswerHistoryEntryKind,
    ): QuestionAnswerHistoryHandle {
        val (handle, event) = lock.withLock {
            val id = nextId++
            entries[id] = MutableQuestionAnswerHistoryEntry(
                id = id,
                question = prompt,
                sourceContext = sourceContext,
                kind = kind,
                startedAt = Instant.now(),
            )
            val removedEntryIds = trimHistory()
            val entry = entries.getValue(id).snapshot()
            QuestionAnswerHistoryHandle(this, id) to
                QuestionAnswerHistoryEvent.EntryChanged(entry, removedEntryIds)
        }
        notifyListeners(event)
        return handle
    }

    fun snapshot(): List<QuestionAnswerHistoryEntry> =
        lock.withLock {
            entries.values
                .map { it.snapshot() }
                .asReversed()
        }

    fun clear() {
        val event = lock.withLock {
            if (entries.isEmpty()) {
                null
            } else {
                entries.clear()
                QuestionAnswerHistoryEvent.Cleared
            }
        }
        event?.let(::notifyListeners)
    }

    fun addListener(listener: QuestionAnswerHistoryListener): AutoCloseable {
        listeners += listener
        return AutoCloseable {
            listeners -= listener
        }
    }

    private fun append(id: Long, reasoning: String?, answer: String?, toolActivity: String?) {
        if (reasoning.isNullOrEmpty() && answer.isNullOrEmpty() && toolActivity.isNullOrBlank()) {
            return
        }

        val event = lock.withLock {
            val entry = entries[id] ?: return
            reasoning?.let { entry.reasoning.append(it) }
            answer?.let { entry.answer.append(it) }
            toolActivity?.let { entry.toolActivity.appendToolActivity(it) }
            QuestionAnswerHistoryEvent.EntryChanged(entry.snapshot())
        }
        notifyListeners(event)
    }

    private fun setPromptTranscript(id: Long, promptTranscript: String) {
        if (promptTranscript.isBlank()) {
            return
        }

        val event = lock.withLock {
            val entry = entries[id] ?: return
            entry.promptTranscript = promptTranscript
            QuestionAnswerHistoryEvent.EntryChanged(entry.snapshot())
        }
        notifyListeners(event)
    }

    private fun complete(id: Long, hasAnswer: Boolean) {
        val event = lock.withLock {
            val entry = entries[id] ?: return
            entry.status = if (hasAnswer) {
                QuestionAnswerHistoryStatus.COMPLETE
            } else {
                QuestionAnswerHistoryStatus.EMPTY
            }
            entry.finishedAt = Instant.now()
            QuestionAnswerHistoryEvent.EntryChanged(entry.snapshot())
        }
        notifyListeners(event)
    }

    private fun fail(id: Long, message: String) {
        val event = lock.withLock {
            val entry = entries[id] ?: return
            entry.status = QuestionAnswerHistoryStatus.FAILED
            entry.errorMessage = message
            entry.finishedAt = Instant.now()
            QuestionAnswerHistoryEvent.EntryChanged(entry.snapshot())
        }
        notifyListeners(event)
    }

    private fun cancel(id: Long) {
        val event = lock.withLock {
            val entry = entries[id] ?: return
            entry.status = QuestionAnswerHistoryStatus.CANCELED
            entry.finishedAt = Instant.now()
            QuestionAnswerHistoryEvent.EntryChanged(entry.snapshot())
        }
        notifyListeners(event)
    }

    private fun trimHistory(): Set<Long> {
        val removedEntryIds = mutableSetOf<Long>()
        while (entries.size > MAX_HISTORY_ENTRIES) {
            val oldestId = entries.keys.firstOrNull() ?: return removedEntryIds
            entries.remove(oldestId)
            removedEntryIds += oldestId
        }
        return removedEntryIds
    }

    private fun notifyListeners(event: QuestionAnswerHistoryEvent) {
        listeners.forEach { listener ->
            listener.historyChanged(event)
        }
    }

    private data class MutableQuestionAnswerHistoryEntry(
        val id: Long,
        val question: String,
        val sourceContext: SelectionAnswerSourceContext,
        val kind: QuestionAnswerHistoryEntryKind,
        val startedAt: Instant,
        val reasoning: StringBuilder = StringBuilder(),
        val answer: StringBuilder = StringBuilder(),
        val toolActivity: StringBuilder = StringBuilder(),
        var promptTranscript: String = "",
        var status: QuestionAnswerHistoryStatus = QuestionAnswerHistoryStatus.IN_PROGRESS,
        var finishedAt: Instant? = null,
        var errorMessage: String? = null,
    ) {
        fun snapshot(): QuestionAnswerHistoryEntry =
            QuestionAnswerHistoryEntry(
                id = id,
                question = question,
                reasoning = reasoning.toString(),
                answer = answer.toString(),
                toolActivity = toolActivity.toString(),
                promptTranscript = promptTranscript,
                sourceContext = sourceContext,
                kind = kind,
                status = status,
                startedAt = startedAt,
                finishedAt = finishedAt,
                errorMessage = errorMessage,
            )
    }

    private companion object {
        const val MAX_HISTORY_ENTRIES = 100

        fun StringBuilder.appendToolActivity(text: String) {
            val normalizedText = text.trim()
            if (normalizedText.isBlank()) {
                return
            }
            if (isNotEmpty()) {
                append("\n\n")
            }
            append(normalizedText)
        }
    }

    class QuestionAnswerHistoryHandle internal constructor(
        private val service: QuestionAnswerHistoryService,
        val id: Long,
    ) {
        fun append(reasoning: String?, answer: String?, toolActivity: String? = null) {
            service.append(id, reasoning, answer, toolActivity)
        }

        fun setPromptTranscript(promptTranscript: String) {
            service.setPromptTranscript(id, promptTranscript)
        }

        fun complete(hasAnswer: Boolean) {
            service.complete(id, hasAnswer)
        }

        fun fail(message: String) {
            service.fail(id, message)
        }

        fun cancel() {
            service.cancel(id)
        }
    }
}

fun interface QuestionAnswerHistoryListener {
    fun historyChanged(event: QuestionAnswerHistoryEvent)
}

sealed interface QuestionAnswerHistoryEvent {
    data class EntryChanged(
        val entry: QuestionAnswerHistoryEntry,
        val removedEntryIds: Set<Long> = emptySet(),
    ) : QuestionAnswerHistoryEvent

    data object Cleared : QuestionAnswerHistoryEvent
}

data class QuestionAnswerHistoryEntry(
    val id: Long,
    val question: String,
    val reasoning: String,
    val answer: String,
    val toolActivity: String,
    val promptTranscript: String,
    val sourceContext: SelectionAnswerSourceContext,
    val kind: QuestionAnswerHistoryEntryKind,
    val status: QuestionAnswerHistoryStatus,
    val startedAt: Instant,
    val finishedAt: Instant?,
    val errorMessage: String? = null,
)

enum class QuestionAnswerHistoryEntryKind(val displayText: String) {
    QUESTION("Question"),
    CODE_GENERATION("Code generation"),
}

enum class QuestionAnswerHistoryStatus(val displayText: String) {
    IN_PROGRESS("In progress"),
    COMPLETE("Complete"),
    EMPTY("No answer"),
    CANCELED("Canceled"),
    FAILED("Failed"),
}
