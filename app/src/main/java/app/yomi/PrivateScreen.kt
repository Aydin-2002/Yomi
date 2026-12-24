package app.yomi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.MoreVert

@Composable
internal fun PrivateScreen(close: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                Access.background()
                close()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Surface(Modifier.fillMaxSize()) {
            PrivateContents(close)
        }
    }
}

@Composable
private fun PrivateContents(close: () -> Unit) {
    val graph = LocalContext.current.appGraph
    val library = remember { graph.privateLibrary }
    val scope = rememberCoroutineScope()
    val queue = remember { PrivateQueue() }
    var shelf by remember { mutableStateOf(Shelf()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var chapter by remember { mutableStateOf<String?>(null) }
    val views = remember { mutableMapOf<String?, PrivateOptions>() }
    var group by remember { mutableStateOf<String?>(null) }
    var screen by remember { mutableStateOf(PRIVATE_HOME) }
    var dialog by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    var public by remember { mutableStateOf<PublicShelf?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var refreshId by remember { mutableIntStateOf(0) }
    var targets by remember { mutableStateOf<List<Pair<Long, String>>?>(null) }
    var matches by remember { mutableStateOf<List<Pair<Long, SManga>>?>(null) }
    val book = shelf.books.find { it.id == selected }

    fun reload() {
        refreshId++
    }

    LaunchedEffect(refreshId) {
        try {
            shelf = withContext(Dispatchers.IO) { if (refreshId == 0) library.load() else library.snapshot() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Could not read the private library. Keep app data and try again."
        }
    }
    queue.Process(library, shelf, ::reload)

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: MoveIssue) {
                error = e.detail
            } catch (_: java.io.IOException) {
                error = "Could not read or write files. Check storage and retry the pending move."
            } catch (_: Exception) {
                error = "Could not finish. Check sources, storage and pending moves. Completed moves are kept."
            } finally {
                reload()
                busy = false
            }
        }
    }

    fun back() {
        when {
            busy -> return
            selection.isNotEmpty() -> selection = emptySet()
            chapter != null -> {
                chapter = null
                reload()
            }
            matches != null -> matches = null
            targets != null -> targets = null
            public != null -> public = null
            selected != null -> selected = null
            screen == PRIVATE_QUEUE || screen == PRIVATE_CATEGORIES -> screen = PRIVATE_MORE
            screen != PRIVATE_HOME -> screen = PRIVATE_HOME
            else -> close()
        }
        error = ""
    }

    fun guard(ids: Set<String>, action: () -> Unit) {
        if (queue.tasks.any { it.id in ids }) {
            error = "Finish or cancel downloads for these titles first."
        } else if (shelf.books.any { it.id in ids && it.pending != null }) {
            error = "Finish pending moves first."
        } else {
            action()
        }
    }

    BackHandler { back() }
    val part = chapter
    if (book != null && part != null) {
        PrivateReader(library, book, part, ::back)
        return
    }

    when (dialog) {
        IMPORT -> PrivatePrompt(
            "Move ${selection.size} to private?",
            "Titles and downloads move into encrypted app storage. Uninstalling deletes private data. " +
                "Earlier backups are unchanged.",
            "Move",
            { dialog = "" },
        ) { dialog = "Choose categories" }
        "Choose categories" -> PrivateAssign(shelf.groups, { dialog = "" }, importing = true) { groups, _ ->
            val chosen = public?.books.orEmpty().filter { it.id.toString() in selection }
            selection = emptySet()
            public = null
            group = groups.firstOrNull()
            dialog = ""
            run {
                for (entry in chosen) {
                    currentCoroutineContext().ensureActive()
                    library.hide(entry.manga, groups)
                }
            }
        }
        REMOVE -> PrivateRemove(selection.size, { dialog = "" }) { restore, titles, chapters ->
            val ids = selection
            dialog = ""
            selection = emptySet()
            run {
                if (restore) {
                    for (id in ids) {
                        currentCoroutineContext().ensureActive()
                        library.restore(id)
                    }
                } else {
                    library.edit { old ->
                        old.copy(
                            books = old.books.mapNotNull {
                                when {
                                    it.id !in ids || it.pending != null -> it
                                    titles && (chapters || it.pages.isEmpty()) -> null
                                    titles -> it.copy(archived = true)
                                    else -> it.copy(pages = emptyMap(), archives = emptySet(), info = emptyMap())
                                }
                            },
                        )
                    }
                }
            }
        }
        ASSIGN -> PrivateAssign(shelf.groups, { dialog = "" }) { plus, minus ->
            val ids = selection
            selection = emptySet()
            dialog = ""
            run {
                library.edit { old ->
                    old.copy(
                        books = old.books.map {
                            if (it.id in ids) it.copy(groups = (it.groups + plus) - minus) else it
                        },
                    )
                }
            }
        }
    }
    val top = public == null && book == null && selection.isEmpty() &&
        (screen == PRIVATE_HOME || screen == PRIVATE_MORE)
    val title = when {
        selection.isNotEmpty() -> selection.size.toString()
        public != null -> IMPORT
        matches != null || targets != null -> "Migrate"
        book != null -> book.manga.title
        else -> screen
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 60.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::back) { Icon(MaterialSymbols.AutoMirroredRounded.ArrowBack, "Back") }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
            when {
                selection.isNotEmpty() && public != null -> {
                    TextButton(onClick = { dialog = IMPORT }) { Text("Move") }
                }
                selection.isNotEmpty() -> {
                    IconButton(onClick = { dialog = ASSIGN }) { Icon(MaterialSymbols.Rounded.Folder, ASSIGN) }
                    IconButton(onClick = { guard(selection) { dialog = REMOVE } }) {
                        Icon(MaterialSymbols.Rounded.Delete, REMOVE)
                    }
                }
                book != null && book.pending == null && targets == null -> Box {
                    IconButton(onClick = { menu = true }) { Icon(MaterialSymbols.Rounded.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Migrate") },
                            onClick = {
                                menu = false
                                guard(setOf(book.id)) {
                                    run {
                                        val list = graph.sourceManager.getOnlineSources().map {
                                            it.id to "${it.name} (${it.lang})"
                                        }.sortedBy { it.second.lowercase() }
                                        withContext(Dispatchers.Main) { targets = list }
                                    }
                                }
                            },
                        )
                    }
                }
                top && screen == PRIVATE_HOME -> {
                    IconButton(onClick = {
                        run {
                            val list = library.ordinary().distinctBy { it.id }.sortedBy { it.manga.title.lowercase() }
                            val categories = graph.getCategories.await()
                            withContext(Dispatchers.Main) { public = PublicShelf(list, categories) }
                        }
                    }) { Icon(MaterialSymbols.Rounded.Add, IMPORT) }
                }
            }
            if (top) TextButton(onClick = close) { Text("Lock") }
        }
        if (error.isNotEmpty()) Text(error, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.weight(1f).fillMaxWidth()) {
            when {
                busy && (!top || screen != PRIVATE_HOME) -> Unit
                book == null && screen == PRIVATE_MORE -> PrivateMore { screen = it }
                book == null && screen == PRIVATE_QUEUE -> QueueList(queue, shelf) { id ->
                    run {
                        library.edit { old ->
                            old.replace(old.books.single { it.id == id }.copy(archived = false))
                        }
                    }
                }
                book == null && screen == PRIVATE_CATEGORIES -> PrivateCategories(shelf.groups) { old, new ->
                    group = null
                    run {
                        library.edit { current ->
                            current.copy(
                                groups = current.groups.filterNot { it == old } + listOfNotNull(new),
                                books = current.books.map {
                                    if (old == null || old !in it.groups) {
                                        it
                                    } else {
                                        it.copy(groups = (it.groups - old) + listOfNotNull(new))
                                    }
                                },
                            )
                        }
                    }
                }

                book == null -> PrivateGrid(
                    library, shelf, public, group,
                    choose = { if (!busy) group = it },
                    selection = selection,
                    toggle = {
                        if (!busy) selection = if (it in selection) selection - it else selection + it
                    },
                    open = { if (!busy) selected = it },
                    refresh = {
                        val active = shelf.category(group)
                        run {
                            val entries = library.snapshot().books.filter {
                                it.pending == null && it.belongsTo(active)
                            }
                            for (entry in entries) {
                                currentCoroutineContext().ensureActive()
                                val refreshed = try {
                                    library.refresh(entry)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                                library.edit { old ->
                                    val current = old.books.single { it.id == entry.id }
                                    val updated = if (refreshed == null ||
                                        !refreshed.manga.chapters.map { it.url }.containsAll(current.pages.keys)
                                    ) {
                                        current.copy(failed = true)
                                    } else {
                                        refreshed.copy(pages = current.pages)
                                    }
                                    old.replace(updated)
                                }
                            }
                        }
                    },
                    updating = busy,
                    options = views.getOrPut(shelf.category(group)) { PrivateOptions() },
                    selectAll = { if (!busy) selection = it },
                )
                book.pending != null -> {
                    Text("Move incomplete. The ordinary copy may still be visible.", Modifier.padding(16.dp))
                    TextButton(onClick = { run { library.retryMove(book.id) } }) { Text("Retry move") }
                }
                matches != null -> LazyColumn {
                    item {
                        Text(
                            if (matches.isNullOrEmpty()) {
                                "No matches"
                            } else {
                                "Choose a replacement. Progress is matched by chapter number."
                            },
                            Modifier.padding(16.dp),
                        )
                    }
                    items(matches.orEmpty()) { match ->
                        TextButton(onClick = {
                            matches = null
                            targets = null
                            run {
                                library.edit { old ->
                                    check(
                                        old.books.none {
                                            it.manga.source == match.first && it.manga.url == match.second.url
                                        },
                                    )
                                    old.replace(library.refresh(old.books.single { it.id == book.id }, match))
                                }
                            }
                        }) { Text(match.second.title) }
                    }
                }
                targets != null -> LazyColumn {
                    items(targets.orEmpty()) { target ->
                        TextButton(onClick = {
                            run {
                                val source = checkNotNull(graph.sourceManager.get(target.first))
                                val results = source.getSearchManga(1, book.manga.title, source.getFilterList())
                                withContext(Dispatchers.Main) { matches = results.mangas.map { target.first to it } }
                            }
                        }) { Text(target.second) }
                    }
                }
                else -> PrivateDetails(
                    library,
                    book,
                    queue,
                    read = { chapter = it },
                    change = { urls, action ->
                        run {
                            library.edit { old ->
                                val current = old.books.single { it.id == book.id }
                                if (action == "Delete") {
                                    old.replace(
                                        current.copy(
                                            pages = current.pages - urls,
                                            info = current.info - urls,
                                            archives = current.archives - urls,
                                        ),
                                    )
                                } else {
                                    current.manga.chapters.filter { it.url in urls }.forEach { part ->
                                        when (action) {
                                            "Read" -> part.read = true
                                            "Unread" -> {
                                                part.read = false
                                                part.lastPageRead = 0
                                            }
                                            "Bookmark" -> part.bookmark = true
                                            "Unbookmark" -> part.bookmark = false
                                        }
                                    }
                                    old
                                }
                            }
                        }
                    },
                )
            }
        }
        if (top) PrivateBottom(screen) { if (!busy) screen = it }
    }
}
