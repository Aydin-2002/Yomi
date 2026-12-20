package eu.kanade.tachiyomi.extension.util

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test

class ExtensionStartupTest {
    @Test
    fun favoritePackagesStartFirstWithoutChangingSourcePrecedence() {
        runBlocking {
            val started = mutableListOf<Int>()
            val input = listOf(1, 2, 3, 4)
            val actual = loadInPriorityOrder(input, 1, { it == 2 || it == 4 }) {
                started.add(it)
                it
            }
            started shouldBe listOf(2, 4, 1, 3)
            actual shouldBe input
        }
    }

    @Test
    fun aSuspendedLoadStillCountsAgainstTheLimit() {
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            var active = 0
            var peak = 0
            val result = withTimeout(3000L) {
                loadInPriorityOrder((1..1000).toList(), 3, { false }) {
                    active++
                    peak = maxOf(peak, active)
                    if (active == 3) gate.complete(Unit)
                    gate.await()
                    yield()
                    active--
                    it
                }
            }
            peak shouldBe 3
            result shouldBe (1..1000).toList()
        }
    }

    @Test
    fun emptyCatalogDoesNoWork() {
        runBlocking {
            val result = loadInPriorityOrder<Int, Int>(emptyList(), 2, { true }) { error("Unexpected load") }
            result.size shouldBe 0
        }
    }
}
