package eu.kanade.tachiyomi.ui.library

import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.model.StubSource

class LibrarySourcesTest {
    private val saved = StubSource(7L, "en", "Cached")
    private val updated = StubSource(7L, "fr", "Updated")

    @Test
    fun firstRenderDoesNotWaitForExtensions() {
        runBlocking {
            val slow = flow<List<Source>> { awaitCancellation() }
            val initial = withTimeout(2000L) { librarySources(slow) { listOf(saved) }.first() }
            initial.label(7L) { error("Live lookup during startup") } shouldBe saved
            initial.label(8L) { error("Unknown ID must not block") }.lang shouldBe ""
        }
    }

    @Test
    fun replaceCachedLabelsAndHandleSourceRemoval() {
        runBlocking {
            val live = flowOf<List<Source>>(listOf(updated), emptyList())
            val states = librarySources(live) { listOf(saved) }.toList()
            states.size shouldBe 3
            states[0].label(7L) { error("Early lookup") } shouldBe saved
            states[1].label(7L) { updated } shouldBe updated
            states[2].label(7L) { saved } shouldBe saved
        }
    }

    @Test
    fun aMissingCacheDoesNotPreventLiveResolution() {
        runBlocking {
            val states = librarySources(flowOf(listOf(updated))) { error("Cache unavailable") }.toList()
            states.first().label(7L) { error("Early lookup") }.name shouldBe ""
            states.last().label(7L) { updated } shouldBe updated
        }
    }
}
