package app.yomi

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.feature.migration.config.MigrationConfigScreen
import tachiyomi.domain.manga.model.Manga

internal const val BATCH_LIMIT = 50
internal val LocalSelection = staticCompositionLocalOf<Map<Long, Manga>> { emptyMap() }

internal object ManualUpdates {
    private val pending = MutableStateFlow<List<Long>>(emptyList())

    fun finish(ids: List<Long>) {
        pending.value = ids.distinct()
    }

    @Composable
    fun Observe() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        LaunchedEffect(navigator) {
            pending.collectLatest { ids ->
                if (ids.isEmpty()) return@collectLatest
                val favorites = withContext(Dispatchers.IO) {
                    context.appGraph.getFavorites.await().mapTo(hashSetOf()) { it.id }
                }
                val current = ids.filter { it in favorites }
                if (current.isNotEmpty()) navigator.push(UpdateErrors(current))
                pending.compareAndSet(ids, emptyList())
            }
        }
    }
}

private data class UpdateErrors(val ids: List<Long>) : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        var entries by remember { mutableStateOf<List<Pair<Manga, String>>>(emptyList()) }
        LaunchedEffect(ids) {
            entries = withContext(Dispatchers.IO) {
                val graph = context.appGraph
                val selected = ids.toHashSet()
                val books = graph.getFavorites.await().filter { it.id in selected }
                val names = books.map { it.source }.distinct().associateWith {
                    graph.sourceManager.getOrStub(it).name
                }
                books.sortedBy { it.title.lowercase() }.map { it to names.getValue(it.source) }
            }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { navigator.pop() }) { Text("Back") }
                Text("Update errors (${entries.size})", Modifier.weight(1f))
                TextButton(
                    enabled = entries.isNotEmpty(),
                    onClick = { navigator.push(MigrationConfigScreen(entries.map { it.first.id })) },
                ) { Text("Migrate all") }
            }
            LazyColumn {
                items(entries, key = { it.first.id }) { (manga, source) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MangaCover.Book(
                            data = tachiyomi.domain.manga.model.MangaCover(
                                mangaId = manga.id,
                                sourceId = manga.source,
                                isMangaFavorite = true,
                                url = manga.thumbnailUrl,
                                lastModified = manga.coverLastModified,
                            ),
                            modifier = Modifier.width(42.dp),
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(manga.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                source,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { navigator.push(MigrationConfigScreen(listOf(manga.id))) }) {
                            Text("Migrate")
                        }
                    }
                }
            }
        }
    }
}
