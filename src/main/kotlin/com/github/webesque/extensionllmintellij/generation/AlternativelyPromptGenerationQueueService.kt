package com.github.webesque.extensionllmintellij.generation

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.Project
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Service(Service.Level.PROJECT)
class AlternativelyPromptGenerationQueueService(
    private val project: Project,
) {
    private val queue = AlternativelyPromptGenerationQueueCore<DocumentGenerationKey, GenerationJob>()

    internal fun submitOrBusy(document: Document, job: GenerationJob): GenerationQueueSubmission =
        handleSubmission(queue.submitOrBusy(DocumentGenerationKey(document), job))

    internal fun queueOrStart(document: Document, job: GenerationJob): GenerationQueueSubmission =
        handleSubmission(queue.queueOrStart(DocumentGenerationKey(document), job))

    internal fun release(permit: AlternativelyPromptGenerationQueuePermit) {
        val next = queue.release(permit.corePermit) ?: return
        start(next.permit, next.job)
    }

    private fun handleSubmission(
        submission: AlternativelyPromptGenerationQueueSubmission<DocumentGenerationKey, GenerationJob>,
    ): GenerationQueueSubmission =
        when (submission) {
            is AlternativelyPromptGenerationQueueSubmission.StartNow -> {
                start(submission.permit, submission.job)
                GenerationQueueSubmission.Started
            }
            AlternativelyPromptGenerationQueueSubmission.Busy -> GenerationQueueSubmission.Busy
            AlternativelyPromptGenerationQueueSubmission.Queued -> GenerationQueueSubmission.Queued
        }

    private fun start(
        corePermit: AlternativelyPromptGenerationQueueCore.Permit<DocumentGenerationKey>,
        job: GenerationJob,
    ) {
        ApplicationManager.getApplication().invokeLater(
            {
                val permit = AlternativelyPromptGenerationQueuePermit(this, corePermit)
                if (project.isDisposed) {
                    permit.release()
                    return@invokeLater
                }

                try {
                    job(permit)
                } catch (throwable: Throwable) {
                    permit.release()
                    throw throwable
                }
            },
            ModalityState.defaultModalityState(),
        )
    }
}

internal typealias GenerationJob = (AlternativelyPromptGenerationQueuePermit) -> Unit

internal sealed class GenerationQueueSubmission {
    data object Started : GenerationQueueSubmission()
    data object Busy : GenerationQueueSubmission()
    data object Queued : GenerationQueueSubmission()
}

internal class AlternativelyPromptGenerationQueuePermit internal constructor(
    private val service: AlternativelyPromptGenerationQueueService,
    internal val corePermit: AlternativelyPromptGenerationQueueCore.Permit<DocumentGenerationKey>,
) {
    private val released = AtomicBoolean(false)

    fun release() {
        if (released.compareAndSet(false, true)) {
            service.release(this)
        }
    }
}

internal class DocumentGenerationKey(
    private val document: Document,
) {
    override fun equals(other: Any?): Boolean =
        other is DocumentGenerationKey && document === other.document

    override fun hashCode(): Int =
        System.identityHashCode(document)
}

internal class AlternativelyPromptGenerationQueueCore<K : Any, J> {
    private val lock = ReentrantLock()
    private val active = HashMap<K, ActiveGeneration<J>>()
    private var nextRunId = 1L

    fun isActive(key: K): Boolean =
        lock.withLock {
            active.containsKey(key)
        }

    fun submitOrBusy(key: K, job: J): AlternativelyPromptGenerationQueueSubmission<K, J> =
        lock.withLock {
            if (active.containsKey(key)) {
                AlternativelyPromptGenerationQueueSubmission.Busy
            } else {
                startNow(key, job)
            }
        }

    fun queueOrStart(key: K, job: J): AlternativelyPromptGenerationQueueSubmission<K, J> =
        lock.withLock {
            val generation = active[key]
            if (generation == null) {
                startNow(key, job)
            } else {
                generation.queued.add(job)
                AlternativelyPromptGenerationQueueSubmission.Queued
            }
        }

    fun release(permit: Permit<K>): QueuedStart<K, J>? =
        lock.withLock {
            val generation = active[permit.key] ?: return@withLock null
            if (generation.runId != permit.runId) {
                return@withLock null
            }

            val nextJob = generation.queued.pollFirst()
            if (nextJob == null) {
                active.remove(permit.key)
                null
            } else {
                val nextPermit = Permit(permit.key, nextRunId++)
                generation.runId = nextPermit.runId
                QueuedStart(nextPermit, nextJob)
            }
        }

    private fun startNow(key: K, job: J): AlternativelyPromptGenerationQueueSubmission.StartNow<K, J> {
        val permit = Permit(key, nextRunId++)
        active[key] = ActiveGeneration(permit.runId)
        return AlternativelyPromptGenerationQueueSubmission.StartNow(permit, job)
    }

    data class Permit<K : Any>(
        val key: K,
        val runId: Long,
    )

    data class QueuedStart<K : Any, J>(
        val permit: Permit<K>,
        val job: J,
    )

    private data class ActiveGeneration<J>(
        var runId: Long,
        val queued: ArrayDeque<J> = ArrayDeque(),
    )
}

internal sealed class AlternativelyPromptGenerationQueueSubmission<out K : Any, out J> {
    data class StartNow<K : Any, J>(
        val permit: AlternativelyPromptGenerationQueueCore.Permit<K>,
        val job: J,
    ) : AlternativelyPromptGenerationQueueSubmission<K, J>()

    data object Busy : AlternativelyPromptGenerationQueueSubmission<Nothing, Nothing>()
    data object Queued : AlternativelyPromptGenerationQueueSubmission<Nothing, Nothing>()
}
