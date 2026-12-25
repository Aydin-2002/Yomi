11:20:04.498 [main] INFO com.pinterest.ktlint.cli.internal.KtlintCommandLine -- Enable default patterns [**/*.kt, **/*.kts]
package app.yomi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun PrivateBook.resumeChapter(): String? {
    val chapters = manga.chapters
    val unread = chapters.asSequence().filterNot { it.read }
    return unread.filter { it.lastPageRead > 0 }.minByOrNull { it.chapterNumber }?.url
        ?: unread.minByOrNull { it.chapterNumber }?.url
        ?: chapters.minByOrNull { it.chapterNumber }?.url
}

internal class PrivateOptions {
    var query by mutableStateOf("")
    var sort by mutableStateOf(0)
    var reverse by mutableStateOf(false)
    var filters by mutableStateOf(emptyMap<String, Boolean>())
    var columns by mutableStateOf(2)
    var mode by mutableStateOf(1)
    var sheet by mutableStateOf(false)
    var search by mutableStateOf(false)
    var number by mutableStateOf(false)
    var scanlator by mutableStateOf<String?>(null)
    var overlays by mutableStateOf(
        setOf("Unread chapters", "Downloaded chapters", "Continue reading button", "Show category tabs"),
    )

    fun accepts(vararg flags: Pair<String, Boolean>) =
        flags.all { (key, value) -> filters[key]?.let { it == value } ?: true }
}

internal fun Shelf.category(requested: String?): String? = when {
    requested != null && requested in groups -> requested
    books.any { !it.archived && it.groups.isEmpty() } -> null
    else -> groups.firstOrNull()
}

internal fun PrivateBook.belongsTo(group: String?) =
    !archived && if (group == null) groups.isEmpty() else group in groups

internal fun Shelf.visible(group: String?, options: PrivateOptions): List<PrivateBook> {
    val term = options.query.trim()
    val shown = books.filter { book ->
        val manga = book.manga
        book.belongsTo(group) && (
            manga.title.contains(term, true) || manga.author.orEmpty().contains(term, true) ||
                manga.artist.orEmpty().contains(term, true) || manga.genre.any { it.contains(term, true) }
            ) && options.filters.all { (key, enabled) ->
            val matches = when (key) {
                "Downloaded" -> book.pages.isNotEmpty()
                "Unread" -> manga.chapters.any { !it.read }
                "Started" -> manga.chapters.any { it.read || it.lastPageRead > 0 }
                "Completed" -> manga.status == 2
                "Bookmarked" -> manga.chapters.any { it.bookmark }
                "Tracked" -> manga.tracking.isNotEmpty()
                "Update failed" -> book.failed
                else -> return@all true
            }
            enabled == matches
        }
    }.sortedBy { it.manga.title.lowercase() }
    val sorted = when (options.sort) {
        1 -> shown.sortedByDescending { it.manga.history.maxOfOrNull { item -> item.lastRead } }
        2 -> shown.sortedByDescending { it.lastUpdate }
        3 -> shown.sortedByDescending { it.manga.chapters.count { part -> !part.read } }
        4 -> shown.sortedByDescending { it.manga.chapters.size }
        5 -> shown.sortedByDescending { it.manga.chapters.maxOfOrNull { part -> part.dateUpload } }
        6 -> shown.sortedByDescending { it.manga.chapters.maxOfOrNull { part -> part.dateFetch } }
        7 -> shown.sortedByDescending { it.manga.dateAdded }
        8 -> shown.sortedByDescending {
            it.manga.tracking.map { track -> track.score }.average().takeIf { a -> !a.isNaN() }
        }
        9 -> shown.sortedBy { it.id }
        else -> shown
    }
    return if (options.reverse) sorted.asReversed() else sorted
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PrivateControls(
    options: PrivateOptions,
    chapters: Boolean = false,
    scanlators: List<String> = emptyList(),
) {
    if (options.search) {
        OutlinedTextField(
            options.query,
            { options.query = it },
            label = { Text(if (chapters) "Chapter or scanlator" else "Title, author or genre") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            trailingIcon = {
                TextButton(onClick = {
                    options.query = ""
                    options.search = false
                }) { Text("Close") }
            },
        )
    }
    if (!options.sheet) return
    var tab by remember { mutableStateOf(0) }
    val labels = listOf("Filter", "Sort", "Display")
    val sorts = if (chapters) {
        listOf("By chapter number", "By source", "By upload date", "By fetch date", "Alphabetically")
    } else {
        listOf(
            "Alphabetically", "Last read", "Last update check", "Unread count", "Total chapters",
            "Latest chapter", "Chapter fetch date", "Date added", "Tracker score", "Random",
        )
    }
    val flags = if (chapters) {
        listOf("Downloaded", "Unread", "Bookmarked")
    } else {
        listOf("Downloaded", "Unread", "Started", "Bookmarked", "Completed", "Update failed")
    }
    ModalBottomSheet(onDismissRequest = { options.sheet = false }) {
        TabRow(selectedTabIndex = tab) {
            labels.forEachIndexed { i, label ->
                Tab(selected = i == tab, onClick = { tab = i }, text = { Text(label) })
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            when (tab) {
                0 -> {
                    for (flag in flags) {
                        val state = options.filters[flag]
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                options.filters =
                                    if (state ==
                                        false
                                    ) {
                                        options.filters - flag
                                    } else {
                                        options.filters + (flag to (state == null))
                                    }
                            }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.TriStateCheckbox(
                                state = when (state) {
                                    true -> androidx.compose.ui.state.ToggleableState.On
                                    false -> androidx.compose.ui.state.ToggleableState.Indeterminate
                                    null -> androidx.compose.ui.state.ToggleableState.Off
                                },
                                onClick = null,
                            )
                            Text(flag, Modifier.padding(start = 16.dp))
                        }
                    }
                    if (chapters && scanlators.isNotEmpty()) {
                        Text("Scanlator")
                        scanlators.forEach { name ->
                            FilterChip(selected = options.scanlator == name, onClick = {
                                options.scanlator = if (options.scanlator == name) null else name
                            }, label = { Text(name) })
                        }
                    }
                }
                1 -> {
                    val indices = if (chapters) listOf(1, 0, 2, 4) else listOf(0, 4, 1, 2, 3, 5, 6, 7, 9)
                    for (i in indices) {
                        val arrow = when {
                            i != options.sort -> "     "
                            (i == 0 || chapters) != options.reverse -> "↑   "
                            else -> "↓   "
                        }
                        Text(
                            arrow + sorts[i],
                            Modifier.fillMaxWidth().clickable {
                                options.reverse = i == options.sort && !options.reverse
                                options.sort = i
                            }.padding(12.dp),
                        )
                    }
                }
                else -> if (chapters) {
                    listOf("Source title", "Chapter number").forEachIndexed { i, name ->
                        Row(Modifier.fillMaxWidth().clickable { options.number = i == 1 }.padding(12.dp)) {
                            androidx.compose.material3.RadioButton(
                                selected = options.number == (i == 1),
                                onClick = null,
                            )
                            Text(name, Modifier.padding(start = 16.dp))
                        }
                    }
                } else {
                    Text("Display mode")
                    listOf("Compact grid", "Comfortable grid", "Cover-only grid", "List").chunked(2).forEachIndexed {
                            row,
                            names,
                        ->
                        Row {
                            names.forEachIndexed { col, name ->
                                val i = row * 2 + col
                                FilterChip(selected = options.mode == i, onClick = {
                                    options.mode = i
                                }, label = { Text(name) }, modifier = Modifier.padding(end = 8.dp))
                            }
                        }
                    }
                    if (options.mode != 3) {
                        Text("Items per row    ${options.columns}")
                        Slider(value = options.columns.toFloat(), onValueChange = {
                            options.columns = it.toInt()
                        }, valueRange = 1f..10f, steps = 8)
                    }
                    val fields = listOf(
                        "Downloaded chapters",
                        "Unread chapters",
                        "Local source",
                        "Language",
                        "Continue reading button",
                        "Show category tabs",
                        "Show number of items",
                    )
                    fields.forEachIndexed { i, label ->
                        if (i == 0 || i == 5) Text(if (i == 0) "Overlay" else "Tabs")
                        val checked = label in options.overlays
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                options.overlays = if (checked) options.overlays - label else options.overlays + label
                            }.padding(12.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text(label, Modifier.padding(start = 16.dp))
                        }
                    }
                }
            }
        }
    }
}
