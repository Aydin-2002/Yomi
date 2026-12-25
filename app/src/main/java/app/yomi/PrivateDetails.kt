11:20:07.191 [main] INFO com.pinterest.ktlint.cli.internal.KtlintCommandLine -- Enable default patterns [**/*.kt, **/*.kts]
package app.yomi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.MangaChapterListItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.BookmarkAdd
import mihon.icons.materialsymbols.rounded.BookmarkRemove
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.RemoveDone
import tachiyomi.domain.library.service.LibraryPreferences
import eu.kanade.tachiyomi.data.download.model.Download as ChapterDownload

internal data class PrivateTask(val id: String, val url: String)

internal class PrivateQueue(private val context: android.content.Context) {
    companion object {
        private var instance: PrivateQueue? = null
        fun get(context: android.content.Context): PrivateQueue =
            instance ?: PrivateQueue(context.applicationContext).also { instance = it }
    }
    var revision by mutableIntStateOf(0)
    var tasks by mutableStateOf(emptyList<PrivateTask>())
    var paused by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var failed by mutableStateOf(emptySet<PrivateTask>())

    fun remove(task: PrivateTask) {
        tasks = tasks - task
        failed = failed - task
    }

    fun addAll(batch: List<PrivateTask>) {
        if (batch.isEmpty()) return
        val incoming = batch.toSet()
        add(batch.first())
        if (tasks.isEmpty()) {
            failed = failed + incoming
            return
        }
        failed = failed - incoming
        tasks = (tasks + incoming).distinct()
    }

    fun add(task: PrivateTask, first: Boolean = false) {
        failed = failed - task
        if (tasks.isEmpty()) {
            try {
                val intent = android.content.Intent(context, ShelfDownloadService::class.java)
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                failed = failed + task
                return
            }
        }
        if (first) {
            tasks = listOf(task) + (tasks - task)
            paused = false
        } else if (task !in tasks) {
            tasks = tasks + task
        }
    }

    suspend fun process(library: PrivateLibrary, task: PrivateTask) {
        progress = 0
        try {
            while (paused) {
                delay(200)
            }
            withContext(Dispatchers.IO) {
                val entry = library.snapshot().books.single { it.id == task.id && it.pending == null && !it.archived }
                val part = entry.manga.chapters.single { it.url == task.url }
                if (part.url !in entry.pages) {
                    library.download(entry, part) { value ->
                        withContext(Dispatchers.Main) {
                            progress = value
                            while (paused) {
                                delay(200)
                            }
                        }
                    }
                }
            }
            revision++
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = failed + task
        }
        tasks = tasks - task
    }
}

@Composable
internal fun PrivateDetails(
    library: PrivateLibrary,
    book: PrivateBook,
    queue: PrivateQueue,
    options: PrivateOptions,
    read: (String) -> Unit,
    change: (Set<String>, String) -> Unit,
) {
    var selected by remember { mutableStateOf(emptySet<String>()) }
    fun toggle(url: String) {
        selected = if (url in selected) selected - url else selected + url
    }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    val graph = LocalContext.current.appGraph
    val host by androidx.compose.runtime.produceState("", book.manga.source) {
        value = graph.sourceManager.getOrStub(book.manga.source).name
    }
    val parts = remember(book, options.query, options.filters, options.sort, options.reverse, options.scanlator) {
        val term = options.query.trim()
        val filtered = book.manga.chapters.filter {
            (options.scanlator == null || it.scanlator == options.scanlator) &&
                (it.name.contains(term, true) || it.scanlator.orEmpty().contains(term, true)) && options.accepts(
                    "Downloaded" to (it.url in book.pages),
                    "Unread" to !it.read,
                    "Bookmarked" to it.bookmark,
                )
        }
        val ordered = when (options.sort) {
            1 -> filtered.sortedBy { it.sourceOrder }
            2 -> filtered.sortedBy { it.dateUpload }
            3 -> filtered.sortedBy { it.dateFetch }
            4 -> filtered.sortedBy { it.name.lowercase() }
            else -> filtered.sortedBy { it.chapterNumber }
        }
        if (options.reverse) ordered.asReversed() else ordered
    }
    var deleting by remember { mutableStateOf(emptySet<String>()) }
    if (deleting.isNotEmpty()) {
        PrivatePrompt(
            "Delete downloads?",
            "Remove ${deleting.size} downloads?",
            "Delete",
            { deleting = emptySet() },
        ) {
            change(deleting, "Delete")
            deleting = emptySet()
            selected = emptySet()
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selected.isNotEmpty()) {
                val ids = parts.map { it.url }.toSet()
                Row {
                    TextButton(onClick = { selected = emptySet() }) { Text("×  ${selected.size}") }
                    TextButton(onClick = { selected = ids }) { Text("Select all") }
                    TextButton(onClick = { selected = ids - selected }) { Text("Invert") }
                }
            }
            val scanlators = remember(book.manga.chapters) {
                book.manga.chapters.mapNotNull { it.scanlator }.distinct()
            }
            PrivateControls(options, true, scanlators)
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 84.dp)) {
                item {
                    Box {
                        PrivateCover(library, book, Modifier.fillMaxWidth().height(190.dp).alpha(0.2f).blur(18.dp))
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PrivateCover(library, book, Modifier.width(110.dp))
                            Column {
                                Text(book.manga.title, style = MaterialTheme.typography.titleLarge)
                                book.manga.author?.let { Text(it) }
                                Text(host)
                                Text("♥  In library", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Column(Modifier.padding(12.dp)) {
                        var expanded by remember { mutableStateOf(false) }
                        book.manga.description?.let { description ->
                            Text(
                                description,
                                maxLines = if (expanded) Int.MAX_VALUE else 3,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Less" else "More") }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            book.manga.genre.forEach { Text(it, Modifier.padding(8.dp)) }
                        }
                        Text("${parts.size} chapters", style = MaterialTheme.typography.titleMedium)
                        val gaps = remember(book.manga.chapters) {
                            val numbers = book.manga.chapters.asSequence()
                                .map { it.chapterNumber.toInt() }.filter { it > 0 }.toSet()
                            if (numbers.isEmpty()) 0 else numbers.max() - numbers.min() + 1 - numbers.size
                        }
                        if (gaps > 0) {
                            Text("$gaps missing chapters", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                items(parts, key = { it.url }) { part ->
                    val task = PrivateTask(book.id, part.url)
                    val readProgress = part.lastPageRead.takeIf { !part.read && it > 0 }?.let { "Page ${it + 1}" }
                    MangaChapterListItem(
                        title = if (options.number && part.chapterNumber >= 0) {
                            "Chapter ${part.chapterNumber.toString().removeSuffix(".0")}"
                        } else {
                            part.name
                        },
                        date = part.dateUpload.takeIf { it > 0 }?.let {
                            java.text.DateFormat.getDateInstance().format(java.util.Date(it))
                        },
                        readProgress = readProgress,
                        scanlator = part.scanlator,
                        read = part.read,
                        bookmark = part.bookmark,
                        selected = part.url in selected,
                        downloadIndicatorEnabled = true,
                        downloadStateProvider = {
                            when {
                                part.url in book.pages -> ChapterDownload.State.DOWNLOADED
                                task == queue.tasks.firstOrNull() && !queue.paused -> ChapterDownload.State.DOWNLOADING
                                task in queue.tasks -> ChapterDownload.State.QUEUE
                                task in queue.failed -> ChapterDownload.State.ERROR
                                else -> ChapterDownload.State.NOT_DOWNLOADED
                            }
                        },
                        downloadProgressProvider = { if (task == queue.tasks.firstOrNull()) queue.progress else 0 },
                        chapterSwipeStartAction = LibraryPreferences.ChapterSwipeAction.ToggleBookmark,
                        chapterSwipeEndAction = LibraryPreferences.ChapterSwipeAction.ToggleRead,
                        onLongClick = { toggle(part.url) },
                        onClick = { if (selected.isEmpty()) read(part.url) else toggle(part.url) },
                        onDownloadClick = {
                            when (it) {
                                ChapterDownloadAction.DELETE -> deleting = setOf(part.url)
                                ChapterDownloadAction.CANCEL -> queue.remove(task)
                                ChapterDownloadAction.START_NOW -> queue.add(task, true)
                                else -> queue.add(task)
                            }
                        },
                        onChapterSwipe = { action ->
                            val label = if (action == LibraryPreferences.ChapterSwipeAction.ToggleRead) {
                                if (part.read) "Unread" else "Read"
                            } else {
                                if (part.bookmark) "Unbookmark" else "Bookmark"
                            }
                            if (selected.isEmpty()) change(setOf(part.url), label)
                        },
                    )
                }
            }
        }
        if (selected.isNotEmpty()) {
            androidx.compose.material3.BottomAppBar(Modifier.align(Alignment.BottomCenter)) {
                val actions = listOf(
                    "Bookmark" to MaterialSymbols.Rounded.BookmarkAdd,
                    "Unbookmark" to MaterialSymbols.Rounded.BookmarkRemove,
                    "Read" to MaterialSymbols.Rounded.Check,
                    "Unread" to MaterialSymbols.Rounded.RemoveDone,
                    "Download" to MaterialSymbols.Rounded.Download,
                    "Delete" to MaterialSymbols.Rounded.Delete,
                )
                for ((action, icon) in actions) {
                    IconButton(onClick = {
                        when (action) {
                            "Download" -> queue.addAll((selected - book.pages.keys).map { PrivateTask(book.id, it) })
                            "Delete" -> deleting = selected.intersect(book.pages.keys)
                            else -> change(selected, action)
                        }
                        selected = emptySet()
                    }) { Icon(icon, action) }
                }
            }
        }
        val next = remember(book.manga.chapters) { book.resumeChapter() }
        if (next != null && selected.isEmpty()) {
            ExtendedFloatingActionButton(onClick = {
                read(next)
            }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
                Text(if (book.manga.chapters.any { it.read || it.lastPageRead > 0 }) "▶   Resume" else "▶   Start")
            }
        }
    }
}

@Composable
internal fun QueueList(queue: PrivateQueue, shelf: Shelf, recover: (String) -> Unit) {
    if (queue.tasks.isEmpty() && queue.failed.isEmpty() && shelf.books.none { it.archived }) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("(╬ಠ益ಠ)", style = MaterialTheme.typography.displaySmall)
                Text("No downloads", Modifier.padding(12.dp))
            }
        }
        return
    }
    LazyColumn {
        item {
            if (queue.tasks.isNotEmpty()) {
                TextButton(onClick = { queue.paused = !queue.paused }) {
                    Text(if (queue.paused) "Resume" else "Pause")
                }
            } else if (queue.failed.isEmpty()) {
                Text("Queue is empty", Modifier.padding(16.dp))
            }
        }
        items(queue.tasks + queue.failed) { task ->
            val book = shelf.books.find { it.id == task.id } ?: return@items
            val chapter = book.manga.chapters.find { it.url == task.url } ?: return@items
            ListItem(
                headlineContent = { Text(book.manga.title) },
                supportingContent = {
                    Text(chapter.name)
                    if (task == queue.tasks.firstOrNull()) {
                        LinearProgressIndicator(progress = { queue.progress / 100f })
                    }
                },
                trailingContent = {
                    Row {
                        if (task in queue.failed) TextButton(onClick = { queue.add(task) }) { Text("Retry") }
                        IconButton(onClick = { queue.remove(task) }) { Icon(MaterialSymbols.Rounded.Close, "Cancel") }
                    }
                },
            )
        }
        items(shelf.books.filter { it.archived }) { book ->
            ListItem(
                headlineContent = { Text(book.manga.title) },
                supportingContent = { Text("Offline only · ${book.pages.size} chapters") },
                trailingContent = { TextButton(onClick = { recover(book.id) }) { Text("Restore") } },
            )
        }
    }
}
