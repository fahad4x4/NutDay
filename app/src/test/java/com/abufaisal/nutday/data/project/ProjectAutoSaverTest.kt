package com.abufaisal.nutday.data.project

import com.abufaisal.nutday.domain.model.Overlay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectAutoSaverTest {

    @Test
    fun saveException_doesNotStopLaterSaves() = runBlocking {
        val saver = FakeSaver()
        val autoSaver = ProjectAutoSaver(saver)

        autoSaver.enqueue(1L, emptyList())
        withTimeout(5_000) { saver.firstAttempted.await() }

        autoSaver.enqueue(2L, emptyList())
        withTimeout(5_000) { saver.secondSaved.await() }

        assertEquals(listOf(2L), saver.savedIds)
    }

    private class FakeSaver : OverlaySaver {
        private var first = true
        val savedIds = mutableListOf<Long>()
        val firstAttempted = CompletableDeferred<Unit>()
        val secondSaved = CompletableDeferred<Unit>()

        override suspend fun saveOverlays(id: Long, overlays: List<Overlay>): Boolean {
            if (first) {
                first = false
                firstAttempted.complete(Unit)
                throw IllegalStateException("boom")
            }
            savedIds += id
            secondSaved.complete(Unit)
            return true
        }
    }
}
