package app.yomi

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal class PrivateOptions {
    var query by mutableStateOf("")
    var sort by mutableStateOf(0)
    var reverse by mutableStateOf(false)
    var filters by mutableStateOf(emptyMap<String, Boolean>())
    var columns by mutableStateOf(0)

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
            ) && options.accepts(
            "Downloaded" to book.pages.isNotEmpty(),
            "Unread" to manga.chapters.any { !it.read },
            "Started" to manga.chapters.any { it.read || it.lastPageRead > 0 },
            "Completed" to (manga.status == 2),
            "Bookmarked" to manga.chapters.any { it.bookmark },
            "Tracked" to manga.tracking.isNotEmpty(),
            "Update failed" to book.failed,
        )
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

@Composable
internal fun PrivateControls(
    options: PrivateOptions,
    count: Int,
    chapters: Boolean,
    selectAll: () -> Unit,
) {
    var menu by remember { mutableStateOf("") }
    var search by remember { mutableStateOf(options.query.isNotEmpty()) }
    val sorts = if (chapters) {
        listOf("Chapter number", "Source order", "Upload date", "Fetch date", "Name")
    } else {
        listOf(
            "Title", "Last read", "Last update", "Unread", "Chapters", "Latest chapter",
            "Fetch date", "Date added", "Tracker score", "Random",
        )
    }
    val flags = if (chapters) {
        listOf("Downloaded", "Unread", "Bookmarked")
    } else {
        listOf("Downloaded", "Unread", "Started", "Completed", "Bookmarked", "Tracked", "Update failed")
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        TextButton(onClick = {
            search = !search
            if (!search) options.query = ""
        }) { Text(if (search) "Close search" else "Search") }
        TextButton(onClick = { menu = "Filter" }) { Text("Filter (${options.filters.size})") }
        TextButton(onClick = { menu = "Sort" }) { Text(sorts[options.sort]) }
        TextButton(onClick = { options.reverse = !options.reverse }) {
            Text(if ((options.sort == 0 || chapters) != options.reverse) "↑" else "↓")
        }
        if (!chapters) TextButton(onClick = { menu = "Display" }) { Text("Display") }
        TextButton(onClick = selectAll, enabled = count > 0) { Text("Select all ($count)") }
        DropdownMenu(expanded = menu.isNotEmpty(), onDismissRequest = { menu = "" }) {
            when (menu) {
                "Sort" -> sorts.forEachIndexed { index, label ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        options.sort = index
                        options.reverse = false
                        menu = ""
                    })
                }
                "Display" -> (0..6).forEach { size ->
                    val label = when (size) {
                        0 -> "Adaptive grid"
                        1 -> "List"
                        else -> "$size columns"
                    }
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        options.columns = size
                        menu = ""
                    })
                }
                else -> {
                    flags.forEach { flag ->
                        val state = options.filters[flag]
                        val prefix = when (state) {
                            true -> "Only"
                            false -> "Exclude"
                            null -> "Any"
                        }
                        DropdownMenuItem(text = { Text("$prefix · $flag") }, onClick = {
                            options.filters = if (state == false) {
                                options.filters - flag
                            } else {
                                options.filters + (flag to (state == null))
                            }
                        })
                    }
                    DropdownMenuItem(text = { Text("Clear filters") }, onClick = {
                        options.filters = emptyMap()
                        menu = ""
                    })
                }
            }
        }
    }
    if (search) {
        OutlinedTextField(
            value = options.query,
            onValueChange = { options.query = it },
            label = { Text(if (chapters) "Chapter or scanlator" else "Title, author or genre") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        )
    }
}
