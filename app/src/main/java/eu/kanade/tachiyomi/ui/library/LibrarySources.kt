package eu.kanade.tachiyomi.ui.library

import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import tachiyomi.domain.source.model.StubSource

// Only labels for the grid, filters and search. Never expose a partial list to extension consumers.
internal class LibrarySources(
    private val saved: Map<Long, StubSource>?,
) {
    suspend fun label(id: Long, resolve: suspend (Long) -> Source): StubSource {
        if (saved == null) return StubSource.from(resolve(id))
        return saved[id] ?: StubSource(id = id, lang = "", name = "")
    }
}

internal fun librarySources(
    live: Flow<List<Source>>,
    cached: suspend () -> List<StubSource>,
): Flow<LibrarySources> {
    return live.map { LibrarySources(null) }
        .onStart {
            val labels = try {
                cached().associateBy { it.id }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            emit(LibrarySources(labels))
        }
}
