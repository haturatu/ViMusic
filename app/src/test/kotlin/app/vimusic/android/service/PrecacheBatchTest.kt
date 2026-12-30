package app.vimusic.android.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrecacheBatchTest {
    private val batch = PrecacheBatch()

    @Test
    fun ignoresUnrelatedRequestsAndCountsEachSongOnce() {
        assertEquals(listOf("a", "b"), batch.enqueue(listOf("a", "a", "b")))
        batch.finish("automatic", true)
        batch.finish("a", true)
        batch.finish("a", false)
        assertEquals(listOf("c"), batch.enqueue(listOf("a", "b", "c")))
        assertEquals(PrecacheProgress(3, 1, 0), batch.progress.value)
        batch.finish("b", false)
        batch.finish("c", true)
        assertEquals(PrecacheProgress(3, 2, 1), batch.progress.value)
        val result = requireNotNull(batch.progress.value)
        batch.dismissResult(result)
        assertNull(batch.progress.value)
    }

    @Test
    fun previousCompletionCannotDismissNextBatch() {
        batch.enqueue(listOf("a"))
        batch.finish("a", true)
        val old = requireNotNull(batch.progress.value)
        batch.enqueue(listOf("a"))
        batch.dismissResult(old)
        assertEquals(PrecacheProgress(1, 0, 0), batch.progress.value)
    }

    @Test
    fun emptyAndCancelledBatchesStayHidden() {
        batch.enqueue(emptyList())
        assertNull(batch.progress.value)
        batch.enqueue(listOf("a"))
        batch.clear()
        batch.finish("a", true)
        assertNull(batch.progress.value)
    }
}
