package app.yomi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mihon.app.di.appGraph
import mihon.feature.migration.list.search.SmartSourceSearchEngine
import java.util.concurrent.atomic.AtomicInteger

private data class Destination(val source: HttpSource, val item: SManga)

private suspend fun search(source: HttpSource, query: String): List<Destination> = withContext(Dispatchers.IO) {
    try {
        withTimeoutOrNull(8_000L) {
            source.getSearchManga(1, query, source.getFilterList()).mangas.map { Destination(source, it) }
        }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}

// Use the ordinary matcher without creating an ordinary manga or writing search history.
private suspend fun suggest(book: PrivateBook, sources: List<HttpSource>): Destination? = coroutineScope {
    val matcher = SmartSourceSearchEngine(null)
    val title = book.manga.title
    val pool = sources.filterNot { it.id == book.manga.source }
    val replies = Channel<List<Destination>>(3)
    val next = AtomicInteger()
    val workers = List(minOf(3, pool.size)) {
        launch {
            while (true) {
                val source = pool.getOrNull(next.getAndIncrement()) ?: break
                replies.send(search(source, title))
            }
        }
    }
    var score = 0.65
    var best: Destination? = null
    try {
        withTimeoutOrNull(15_000L) {
            for (i in pool.indices) {
                for (choice in replies.receive()) {
                    val rank = matcher.titleScore(title, choice.item.title)
                    if (rank >= score) {
                        best = choice
                        score = rank
                    }
                }
                if (score >= 0.85) break
            }
        }
    } finally {
        workers.forEach { it.cancel() }
        replies.cancel()
    }
    best
}

@Composable
internal fun PrivateMigration(
    library: PrivateLibrary,
    books: List<PrivateBook>,
    close: () -> Unit,
) {
    val graph = LocalContext.current.appGraph
    val choices = remember { mutableStateMapOf<String, Destination>() }
    val statuses = remember { mutableStateMapOf<String, String>() }
    var sources by remember { mutableStateOf(emptyList<HttpSource>()) }
    var manual by remember { mutableStateOf<PrivateBook?>(null) }
    var source by remember { mutableStateOf<HttpSource?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Destination>()) }
    var applying by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(emptySet<String>()) }
    var searching by remember { mutableStateOf(false) }
    val busy = applying.isNotEmpty()
    val current = manual

    fun back() {
        when {
            busy -> return
            source != null -> source = null
            manual != null -> manual = null
            else -> close()
        }
    }
    BackHandler { back() }
    LaunchedEffect(Unit) {
        val prefs = graph.sourcePreferences
        val languages = prefs.enabledLanguages.get()
        val excluded = prefs.disabledSources.get()
        val pins = prefs.pinnedSources.get()
        sources = graph.sourceManager.getOnlineSources()
            .filter { it.lang in languages && it.id.toString() !in excluded }
            .sortedWith(compareBy<HttpSource> { it.id.toString() !in pins }.thenBy { it.name.lowercase() })
        for (book in books) {
            if (book.id in choices) continue
            statuses[book.id] = "Searching…"
            val pick = withContext(Dispatchers.Default) { suggest(book, sources) }
            if (book.id !in choices) {
                if (pick != null) choices[book.id] = pick
                statuses[book.id] = if (pick == null) "No match" else ""
            }
        }
    }
    LaunchedEffect(source, query) {
        results = emptyList()
        val selected = source ?: return@LaunchedEffect
        searching = true
        kotlinx.coroutines.delay(350)
        if (query.isNotBlank()) results = search(selected, query.trim())
        searching = false
    }
    LaunchedEffect(applying) {
        if (applying.isEmpty()) return@LaunchedEffect
        for (id in applying) {
            val choice = choices[id] ?: continue
            statuses[id] = "Migrating…"
            try {
                withContext(Dispatchers.IO) {
                    val target = choice.source.id to choice.item
                    val original = library.snapshot().books.single { it.id == id }
                    val moved = library.refresh(original, target)
                    library.edit { old ->
                        val before = books.single { it.id == id }
                        val active = old.books.single { it.id == id }
                        check(active.manga.source == before.manga.source && active.manga.url == before.manga.url)
                        check(active.pages == before.pages && active.pending == null)
                        check(old.books.none { it.manga.source == target.first && it.manga.url == target.second.url })
                        old.replace(moved)
                    }
                }
                statuses[id] = "Migrated"
            } catch (e: CancellationException) {
                throw e
            } catch (e: MoveIssue) {
                statuses[id] = e.detail
            } catch (_: Exception) {
                statuses[id] = "Could not migrate. Check destination and chapter numbers."
            }
        }
        applying = emptySet()
    }
    if (confirm.isNotEmpty()) {
        PrivatePrompt(
            "Migrate ${confirm.size} titles?",
            "Only selected matches will be moved. Check the destination for each title.",
            "Migrate",
            { confirm = emptySet() },
        ) {
            applying = confirm
            confirm = emptySet()
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row {
            TextButton(onClick = ::back, enabled = !busy) { Text("Back") }
            if (current == null) {
                val ready = choices.keys.filter { statuses[it] != "Migrated" }.toSet()
                TextButton(onClick = { confirm = ready }, enabled = !busy && ready.isNotEmpty()) {
                    Text("Migrate all (${ready.size})")
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (current != null) {
            Text(current.manga.title)
            if (source == null) {
                LazyColumn {
                    items(sources, key = { it.id }) { host ->
                        TextButton(onClick = {
                            query = current.manga.title
                            source = host
                        }) { Text("${host.name} (${host.lang})") }
                    }
                }
            } else {
                OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true)
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!searching && results.isEmpty()) Text("No results")
                LazyColumn {
                    items(results) { result ->
                        TextButton(onClick = {
                            choices[current.id] = result
                            statuses[current.id] = ""
                            manual = null
                            source = null
                        }) { Text(result.item.title) }
                    }
                }
            }
        } else {
            LazyColumn {
                items(books, key = { it.id }) { book ->
                    val choice = choices[book.id]
                    val status = statuses[book.id] ?: "Waiting"
                    Text(book.manga.title, style = MaterialTheme.typography.titleMedium)
                    if (choice != null) Text("${choice.source.name} · ${choice.item.title}")
                    if (status.isNotEmpty()) Text(status)
                    if (status != "Migrated") {
                        Row {
                            TextButton(onClick = { manual = book }, enabled = !busy) { Text("Manual search") }
                            if (choice != null) {
                                TextButton(onClick = { confirm = setOf(book.id) }, enabled = !busy) { Text("Migrate") }
                            }
                        }
                    }
                }
            }
        }
    }
}
