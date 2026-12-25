package app.yomi
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mihon.app.di.appGraph
import mihon.feature.migration.list.search.SmartSourceSearchEngine
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.MoreVert
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.util.concurrent.atomic.AtomicInteger

private data class Destination(val source: HttpSource, val item: SManga, val latest: Float? = null)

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

private suspend fun Destination.inspect(): Destination = withContext(Dispatchers.IO) {
    try {
        withTimeoutOrNull(12000L) {
            val data = source.getMangaUpdate(item, emptyList(), true, true)
            copy(latest = data.chapters.maxOfOrNull { it.chapter_number }?.takeIf { it >= 0 })
        } ?: this@inspect
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        this@inspect
    }
}

private fun PrivateBook.latest() = manga.chapters.maxOfOrNull { it.chapterNumber }?.takeIf { it >= 0 }
private fun Float?.label() = this?.toString()?.removeSuffix(".0") ?: "?"

private class Plan {
    var progress by mutableStateOf(true)
    var categories by mutableStateOf(true)
    var custom by mutableStateOf(true)
    var delete by mutableStateOf(false)
    var words by mutableStateOf("")
    var matched by mutableStateOf(false)
    var newer by mutableStateOf(false)
    var advanced by mutableStateOf(false)
    var highest by mutableStateOf(false)
}

private suspend fun suggest(book: PrivateBook, sources: List<HttpSource>, plan: Plan): Destination? = coroutineScope {
    val matcher = SmartSourceSearchEngine(null)
    val title = book.manga.title
    val term = (title + " " + plan.words).trim()
    val rankTitle = matcher.titleScorer(title)
    val fallback = if (plan.advanced) title.split(" ").take(3).joinToString(" ") else null
    var best: Destination? = null
    var score = 0.65
    for (group in sources.filterNot { it.id == book.manga.source }.chunked(3)) {
        val hits = group.map { host ->
            async {
                val results = search(host, term).ifEmpty {
                    if (fallback != null && fallback != term) search(host, fallback) else emptyList()
                }
                results.asSequence().map { it to rankTitle(it.item.title) }.maxByOrNull { it.second }
            }
        }
        for (request in hits) {
            val (hit, rank) = request.await() ?: continue
            if (rank < 0.65) continue
            if (plan.highest) {
                val candidate = hit.inspect()
                if (best == null || (candidate.latest ?: -1f) > (best?.latest ?: -1f)) best = candidate
            } else if (rank >= 0.85) {
                hits.forEach { it.cancel() }
                return@coroutineScope hit
            } else if (rank > score) {
                best = hit
                score = rank
            }
        }
    }
    best
}

@Composable
private fun Choice(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable {
            change(!value)
        }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(value, null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun Sources(
    initial: List<HttpSource>,
    next: (List<HttpSource>) -> Unit,
) {
    var ordered by remember(initial) { mutableStateOf(initial) }
    var excluded by remember { mutableStateOf(emptySet<Long>()) }
    val list = rememberLazyListState()
    val state = rememberReorderableLazyListState(list, PaddingValues(0.dp)) { from, to ->
        val items = ordered.toMutableList()
        items.add(to.index, items.removeAt(from.index))
        ordered = items
    }
    Column {
        Row {
            TextButton(onClick = { excluded = emptySet() }) { Text("Select all") }
            TextButton(onClick = { excluded = ordered.map { it.id }.toSet() }) { Text("Clear") }
        }
        LazyColumn(Modifier.weight(1f), state = list) {
            items(ordered, key = { it.id }) { host ->
                ReorderableItem(state, host.id) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(host.id !in excluded, {
                            excluded = if (it) excluded - host.id else excluded + host.id
                        })
                        Text(host.name, Modifier.weight(1f))
                        Text(host.lang.uppercase())
                        Icon(MaterialSymbols.Rounded.DragHandle, "Reorder", Modifier.draggableHandle().padding(16.dp))
                    }
                }
            }
        }
        Button(
            onClick = { next(ordered.filterNot { it.id in excluded }) },
            enabled = ordered.size > excluded.size,
            modifier = Modifier.align(Alignment.End),
        ) { Text("Continue") }
    }
}

@Composable
private fun Configure(plan: Plan, next: () -> Unit) {
    LazyColumn {
        item {
            Text("Data to migrate", style = MaterialTheme.typography.titleLarge)
            Choice("Chapters", plan.progress) { plan.progress = it }
            Choice("Categories", plan.categories) { plan.categories = it }
            Choice("Custom cover", plan.custom) { plan.custom = it }
            Choice("Delete original downloads after moving", plan.delete) { plan.delete = it }
            OutlinedTextField(plan.words, { plan.words = it }, label = { Text("Additional keywords (optional)") })
            Choice("Hide entries without a match", plan.matched) { plan.matched = it }
            Choice("Hide entries without newer chapters", plan.newer) { plan.newer = it }
            Text(
                "The next options can slow searches and trigger source restrictions.",
                color = MaterialTheme.colorScheme.error,
            )
            Choice("Advanced search mode", plan.advanced) { plan.advanced = it }
            Choice("Match based on chapter number", plan.highest) { plan.highest = it }
            Button(onClick = next, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
        }
    }
}

@Composable
private fun Target(library: PrivateLibrary, choice: Destination) {
    val entry = remember(choice) {
        val item = choice.item
        PrivateBook(
            "${choice.source.id}:${item.url}",
            BackupManga(choice.source.id, item.url, title = item.title, thumbnailUrl = item.thumbnail_url),
            emptyList(),
        )
    }
    PrivateCover(library, entry, Modifier.fillMaxWidth())
    Text(choice.item.title, maxLines = 2)
}

@Composable
private fun Manual(
    library: PrivateLibrary,
    book: PrivateBook,
    sources: List<HttpSource>,
    choose: (Destination) -> Unit,
) {
    var query by remember { mutableStateOf(book.manga.title) }
    var only by remember { mutableStateOf(false) }
    val results = remember(query) { mutableStateMapOf<Long, List<Destination>>() }
    LaunchedEffect(query) {
        if (query.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        val next = AtomicInteger()
        repeat(minOf(sources.size, 3)) {
            launch {
                while (true) {
                    val host = sources.getOrNull(next.getAndIncrement()) ?: break
                    results[host.id] = search(host, query.trim())
                }
            }
        }
    }
    OutlinedTextField(query, {
        query = it
    }, singleLine = true, label = { Text("Search manually") }, modifier = Modifier.fillMaxWidth())
    Choice("Has results", only) { only = it }
    if (results.size < sources.size && query.isNotBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyColumn {
        items(sources.filter { !only || !results[it.id].isNullOrEmpty() }, key = { it.id }) { host ->
            Text(
                "${host.name} · ${host.lang}",
                Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            val itemsForSource = results[host.id]
            when {
                itemsForSource == null -> Text("Searching…")
                itemsForSource.isEmpty() -> Text("No results found")
                else -> LazyRow {
                    items(itemsForSource) { candidate ->
                        Column(Modifier.width(112.dp).clickable { choose(candidate) }.padding(4.dp)) {
                            Target(library, candidate)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PrivateMigration(
    library: PrivateLibrary,
    books: List<PrivateBook>,
    single: Boolean,
    close: () -> Unit,
) {
    val graph = LocalContext.current.appGraph
    val plan = remember { Plan() }
    val latestById = remember(books) { books.associate { it.id to it.latest() } }
    val choices = remember { mutableStateMapOf<String, Destination>() }
    val statuses = remember { mutableStateMapOf<String, String>() }
    val ignored = remember { mutableStateMapOf<String, Boolean>() }
    var available by remember { mutableStateOf(emptyList<HttpSource>()) }
    var sources by remember { mutableStateOf(emptyList<HttpSource>()) }
    var stage by remember { mutableStateOf(0) }
    var manual by remember { mutableStateOf<PrivateBook?>(null) }
    var applying by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(emptySet<String>()) }
    var copyOnly by remember { mutableStateOf(false) }
    val busy = applying.isNotEmpty()
    fun back() {
        when {
            busy -> return
            manual != null -> {
                manual = null
                if (single && choices.isEmpty()) stage = 0
            }
            stage == 1 -> stage = 0
            else -> close()
        }
    }
    BackHandler { back() }
    LaunchedEffect(Unit) {
        val prefs = graph.sourcePreferences
        val languages = prefs.enabledLanguages.get()
        val excluded = prefs.disabledSources.get()
        val pins = prefs.pinnedSources.get()
        available = graph.sourceManager.getOnlineSources()
            .filter { it.lang in languages && it.id.toString() !in excluded }
            .sortedWith(compareBy<HttpSource> { it.id.toString() !in pins }.thenBy { it.name.lowercase() })
    }
    LaunchedEffect(stage) {
        if (stage != 2 || single) return@LaunchedEffect
        for (book in books) {
            val id = book.id
            if (id in choices || id in ignored) continue
            statuses[id] = "Searching…"
            val pick = withContext(Dispatchers.Default) {
                val result = if (plan.highest || plan.advanced) {
                    suggest(book, sources, plan)
                } else {
                    withTimeoutOrNull(15000L) { suggest(book, sources, plan) }
                }
                if (plan.newer && result?.latest == null) result?.inspect() else result
            }
            if (id !in choices && id !in ignored) {
                if (pick != null) choices[id] = pick
                statuses[id] = if (pick == null) "No match" else ""
            }
        }
    }
    LaunchedEffect(applying) {
        if (!busy) return@LaunchedEffect
        for (id in applying) {
            val choice = choices[id] ?: continue
            statuses[id] = "Migrating…"
            try {
                withContext(Dispatchers.IO) {
                    val target = choice.source.id to choice.item
                    val original = library.snapshot().books.single { it.id == id }
                    val seed = if (copyOnly || plan.delete) {
                        original.copy(
                            pages = emptyMap(),
                            info = emptyMap(),
                            archives = emptySet(),
                        )
                    } else {
                        original
                    }
                    if (!plan.progress) {
                        seed.manga.history = emptyList()
                        seed.manga.chapters.forEach {
                            it.read = false
                            it.bookmark = false
                            it.lastPageRead = 0L
                        }
                    }
                    val result = library.refresh(seed, target)
                    val moved = result.copy(
                        groups = if (plan.categories) result.groups else emptySet(),
                        customCover = if (plan.custom) result.customCover else null,
                    )
                    library.edit { old ->
                        val before = books.single { it.id == id }
                        val active = old.books.single { it.id == id }
                        check(active.manga.source == before.manga.source && active.manga.url == before.manga.url)
                        check(active.pages == before.pages && active.pending == null)
                        check(old.books.none { it.manga.source == target.first && it.manga.url == target.second.url })
                        old.replace(if (copyOnly) library.copyDestination(moved) else moved)
                    }
                }
                statuses[id] = if (copyOnly) "Copied" else "Migrated"
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (
                e: MoveIssue,
            ) {
                statuses[id] = e.detail
            } catch (
                _: Exception,
            ) {
                statuses[id] = "Could not transfer. Check the destination and chapter numbers."
            }
        }
        applying = emptySet()
    }
    if (confirm.isNotEmpty()) {
        val verb = if (copyOnly) "Copy" else "Migrate"
        val warning = when {
            copyOnly -> "The original and its downloads will stay in this library."
            plan.delete -> "Original downloads will be removed after successful migration."
            else -> "Check the selected destinations before moving."
        }
        PrivatePrompt("$verb ${confirm.size} titles?", warning, verb, { confirm = emptySet() }) {
            applying = confirm
            confirm = emptySet()
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val current = manual
        val shown = books.filter {
            val pick = choices[it.id]
            it.id !in ignored && (!plan.matched || pick != null) &&
                (!plan.newer || (pick?.latest ?: -1f) > (latestById[it.id] ?: -1f))
        }
        val completed = setOf("Migrated", "Copied")
        val ready = shown.asSequence().map { it.id }.filter { it in choices && statuses[it] !in completed }.toSet()
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::back, enabled = !busy) { Text("Back") }
            if (current == null && stage == 2) {
                Text("Migration (${choices.size}/${books.size})", Modifier.weight(1f))
                TextButton(onClick = {
                    copyOnly = true
                    confirm = ready
                }, enabled = !busy && ready.isNotEmpty()) { Text("Copy all") }
                TextButton(onClick = {
                    copyOnly = false
                    confirm = ready
                }, enabled = !busy && ready.isNotEmpty()) { Text("Migrate all") }
            }
        }
        if (busy || (stage == 2 && current == null && statuses.values.any { it == "Searching…" })) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (stage == 2 && current == null && shown.isEmpty()) {
            TextButton(onClick = {
                plan.matched = false
                plan.newer = false
                ignored.clear()
            }) { Text("Show all titles") }
        }
        when {
            stage == 0 -> Sources(available) { picked ->
                sources = picked
                stage = if (single) 2 else 1
                if (single) manual = books.single()
            }
            stage == 1 -> Configure(plan) { stage = 2 }
            current != null -> Manual(library, current, sources) { result ->
                choices[current.id] = result
                statuses[current.id] = ""
                manual = null
            }
            else -> LazyColumn {
                items(shown, key = { it.id }) { book ->
                    val id = book.id
                    val pick = choices[id]
                    val status = statuses[id] ?: "Waiting"
                    val host by androidx.compose.runtime.produceState("", id) {
                        value = graph.sourceManager.getOrStub(book.manga.source).name
                    }
                    LaunchedEffect(pick) {
                        if (pick != null && pick.latest == null) {
                            val inspected = pick.inspect()
                            if (choices[id] == pick && inspected.latest != null) choices[id] = inspected
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            PrivateCover(library, book, Modifier.fillMaxWidth())
                            Text(book.manga.title, maxLines = 2)
                            Text(host)
                            Text("Latest: ${latestById[id].label()}")
                        }
                        Text(" → ")
                        Column(Modifier.weight(1f)) {
                            if (pick != null) {
                                Target(library, pick)
                                Text(pick.source.name)
                                Text("Latest: ${pick.latest.label()}")
                            }
                            if (status.isNotBlank()) Text(status)
                        }
                        if (status !in completed) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }, enabled = !busy) {
                                    Icon(MaterialSymbols.Rounded.MoreVert, "Actions")
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Search manually") }, onClick = {
                                        menu = false
                                        manual = book
                                    })
                                    DropdownMenuItem(text = { Text("Don't migrate") }, onClick = {
                                        menu = false
                                        ignored[id] = true
                                        choices.remove(id)
                                    })
                                    if (pick != null) {
                                        DropdownMenuItem(text = { Text("Migrate now") }, onClick = {
                                            menu = false
                                            copyOnly = false
                                            confirm = setOf(id)
                                        })
                                        DropdownMenuItem(text = { Text("Copy now") }, onClick = {
                                            menu = false
                                            copyOnly = true
                                            confirm = setOf(id)
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
