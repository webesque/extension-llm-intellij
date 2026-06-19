package com.github.webesque.extensionllmintellij.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlternativelyPromptGenerationQueueCoreTest {

    @Test
    fun `starts first job immediately and reports busy for same key`() {
        val queue = AlternativelyPromptGenerationQueueCore<String, String>()

        val first = queue.submitOrBusy("file.kt", "first")

        assertTrue(first is AlternativelyPromptGenerationQueueSubmission.StartNow)
        assertEquals(AlternativelyPromptGenerationQueueSubmission.Busy, queue.submitOrBusy("file.kt", "second"))
    }

    @Test
    fun `allows different keys to run concurrently`() {
        val queue = AlternativelyPromptGenerationQueueCore<String, String>()

        val first = queue.submitOrBusy("first.kt", "first")
        val second = queue.submitOrBusy("second.kt", "second")

        assertTrue(first is AlternativelyPromptGenerationQueueSubmission.StartNow)
        assertTrue(second is AlternativelyPromptGenerationQueueSubmission.StartNow)
    }

    @Test
    fun `releases active job and starts queued jobs fifo`() {
        val queue = AlternativelyPromptGenerationQueueCore<String, String>()
        val first = queue.submitOrBusy("file.kt", "first") as AlternativelyPromptGenerationQueueSubmission.StartNow

        assertEquals(AlternativelyPromptGenerationQueueSubmission.Queued, queue.queueOrStart("file.kt", "second"))
        assertEquals(AlternativelyPromptGenerationQueueSubmission.Queued, queue.queueOrStart("file.kt", "third"))

        val second = queue.release(first.permit)
        assertEquals("second", second?.job)
        assertEquals(AlternativelyPromptGenerationQueueSubmission.Busy, queue.submitOrBusy("file.kt", "fourth"))

        val third = queue.release(second!!.permit)
        assertEquals("third", third?.job)

        assertNull(queue.release(third!!.permit))
        assertTrue(queue.submitOrBusy("file.kt", "fourth") is AlternativelyPromptGenerationQueueSubmission.StartNow)
    }

    @Test
    fun `ignores stale permit release`() {
        val queue = AlternativelyPromptGenerationQueueCore<String, String>()
        val first = queue.submitOrBusy("file.kt", "first") as AlternativelyPromptGenerationQueueSubmission.StartNow
        queue.queueOrStart("file.kt", "second")
        val second = queue.release(first.permit)

        assertNull(queue.release(first.permit))
        assertEquals(AlternativelyPromptGenerationQueueSubmission.Busy, queue.submitOrBusy("file.kt", "third"))
        assertNull(queue.release(second!!.permit))
    }
}
