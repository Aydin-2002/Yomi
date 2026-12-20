package app.yomi

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.domain.manga.model.Manga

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
    var shelf by remember { mutableStateOf(Shelf()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var chapter by remember { mutableStateOf<String?>(null) }
    var group by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var publicBooks by remember { mutableStateOf<List<Manga>?>(null) }
    var moving by remember { mutableStateOf<Manga?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var targets by remember { mutableStateOf<List<Pair<Long, String>>?>(null) }
    var matches by remember { mutableStateOf<List<Pair<Long, SManga>>?>(null) }
    val book = shelf.books.find { it.id == selected }

    fun run(action: suspend () -> Shelf) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                shelf = withContext(Dispatchers.IO) { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Could not finish. Check source, downloads and storage. Reopen to check pending moves."
            } finally {
                busy = false
            }
        }
    }

    fun back() {
        when {
            moving != null -> moving = null
            restoring -> restoring = false
            chapter != null -> chapter = null
            matches != null -> matches = null
            targets != null -> targets = null
            publicBooks != null -> publicBooks = null
            selected != null -> selected = null
            else -> close()
        }
        error = ""
    }

    LaunchedEffect(library) { run { library.load() } }
    androidx.activity.compose.BackHandler { back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = ::back) { Text("Back") }
            TextButton(onClick = close) { Text("Lock") }
            if (busy) CircularProgressIndicator()
        }
        if (error.isNotEmpty()) Text(error)
        if (busy) return@Column
        val chosen = moving
        when {
            chosen != null -> {
                Text("Move “${chosen.title}” and its downloads into encrypted app storage?")
                Text("Uninstalling Yomi deletes private data. Earlier backups are unchanged.")
                TextButton(onClick = {
                    moving = null
                    publicBooks = null
                    run { library.hide(chosen) }
                }) { Text("Move to private") }
            }
            publicBooks != null -> LazyColumn {
                items(publicBooks.orEmpty(), key = { it.id }) { manga ->
                    TextButton(onClick = { moving = manga }) { Text(manga.title) }
                }
            }
            book == null -> {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        run {
                            val list = graph.getFavorites.await().sortedBy { it.title.lowercase() }
                            withContext(Dispatchers.Main) { publicBooks = list }
                            shelf
                        }
                    }) { Text("Move from library") }
                    TextButton(onClick = {
                        run {
                            library.edit { old ->
                                old.copy(
                                    books = old.books.map {
                                        if (it.pending != null) return@map it
                                        try {
                                            library.refresh(it)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            it.copy(failed = true)
                                        }
                                    },
                                )
                            }
                        }
                    }) { Text("Update private library") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { group = null }) { Text(if (group == null) "• All" else "All") }
                    shelf.groups.forEach { item ->
                        TextButton(onClick = { group = item }) { Text(if (group == item) "• $item" else item) }
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Category name") }, singleLine = true)
                Row {
                    fun change(old: String?, new: String?) {
                        if (new != null && (new.isBlank() || new in shelf.groups)) return
                        name = ""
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
                    TextButton(onClick = { change(null, name.trim()) }) { Text("Create") }
                    if (group != null) {
                        TextButton(onClick = { change(group, name.trim()) }) { Text("Rename") }
                        TextButton(onClick = { change(group, null) }) { Text("Delete category") }
                    }
                }
                LazyColumn {
                    items(
                        shelf.books.filter {
                            val active = group
                            active == null || active in it.groups
                        }.sortedBy { it.manga.title },
                    ) { item ->
                        TextButton(onClick = { selected = item.id }) {
                            Text(
                                item.manga.title + when {
                                    item.pending != null -> " • Move incomplete"
                                    item.failed -> " • Update failed"
                                    else -> ""
                                },
                            )
                        }
                    }
                }
            }
            book.pending != null -> {
                Text("Move incomplete. The ordinary copy may still be visible.")
                Text("Stop downloads and library updates before retrying.")
                TextButton(onClick = { run { library.retryMove(book.id) } }) { Text("Retry move") }
            }
            restoring -> {
                Text("Move back? Downloads become visible immediately, even if interrupted. Activity will be public.")
                TextButton(onClick = {
                    restoring = false
                    selected = null
                    run { library.restore(book.id) }
                }) { Text("Move to regular library") }
            }
            chapter != null -> PrivateReader(library, book, checkNotNull(chapter))
            matches != null -> LazyColumn {
                item { Text("Choose the replacement title. Reading progress will be matched by chapter number.") }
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
                            shelf
                        }
                    }) { Text(target.second) }
                }
            }
            else -> {
                Text(book.manga.title)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { restoring = true }) { Text("Move back") }
                    TextButton(onClick = {
                        run {
                            val list = graph.sourceManager.getOnlineSources().map {
                                it.id to "${it.name} (${it.lang})"
                            }
                            withContext(Dispatchers.Main) { targets = list }
                            shelf
                        }
                    }) { Text("Migrate") }
                    shelf.groups.forEach { item ->
                        TextButton(onClick = {
                            run {
                                library.edit { old ->
                                    val entry = old.books.single { it.id == book.id }
                                    val groups = if (item in entry.groups) entry.groups - item else entry.groups + item
                                    old.replace(entry.copy(groups = groups))
                                }
                            }
                        }) { Text(if (item in book.groups) "✓ $item" else item) }
                    }
                }
                LazyColumn {
                    items(book.manga.chapters) { part ->
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(onClick = { chapter = part.url }, modifier = Modifier.weight(1f)) {
                                Text(if (part.read) "✓ ${part.name}" else part.name)
                            }
                            if (part.url in book.pages) {
                                Text("Offline")
                            } else {
                                TextButton(onClick = {
                                    run {
                                        library.edit { old ->
                                            val entry = old.books.single { it.id == book.id }
                                            old.replace(library.download(entry, part))
                                        }
                                    }
                                }) { Text("Download") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivateReader(library: PrivateLibrary, book: PrivateBook, url: String) {
    val chapter = book.manga.chapters.single { it.url == url }
    val local = book.pages[url]
    var remote by remember { mutableStateOf<List<Page>>(emptyList()) }
    var index by remember { mutableStateOf(chapter.lastPageRead.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) }
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val count = local?.size ?: remote.size
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(index) {
        ready = false
        val current = index
        bitmap = null
        failed = false
        try {
            if (local == null && remote.isEmpty()) {
                remote = withContext(Dispatchers.IO) { library.pageList(book, chapter) }
            }
            val total = local?.size ?: remote.size
            if (index >= total) {
                index = 0
                return@LaunchedEffect
            }
            bitmap = withContext(Dispatchers.IO) {
                val data = if (local != null) library.local(local[index]) else library.fetch(book, remote[index])
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
                while (options.outWidth / options.inSampleSize.coerceAtLeast(1) > 2048 ||
                    options.outHeight / options.inSampleSize.coerceAtLeast(1) > 8192
                ) {
                    options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                }
                options.inJustDecodeBounds = false
                checkNotNull(BitmapFactory.decodeByteArray(data, 0, data.size, options))
            }
            withContext(Dispatchers.IO) {
                library.edit { old ->
                    val saved = old.books.single { it.id == book.id }.manga.chapters.single { it.url == url }
                    saved.lastPageRead = current.toLong()
                    if (current == total - 1) saved.read = true
                    old
                }
            }
            chapter.lastPageRead = index.toLong()
            if (current == total - 1) chapter.read = true
            ready = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row {
            TextButton(onClick = { index-- }, enabled = (ready || failed) && index > 0) { Text("Previous") }
            Text("${index + 1} / $count")
            TextButton(onClick = { index++ }, enabled = (ready || failed) && index + 1 < count) { Text("Next") }
        }
        if (failed) Text("Could not load or save this page.")
        androidx.compose.runtime.key(index) {
            val scroll = rememberScrollState()
            bitmap?.let { page ->
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Image(
                        page.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                    )
                }
            }
        }
    }
}
