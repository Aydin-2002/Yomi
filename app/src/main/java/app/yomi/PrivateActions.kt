package app.yomi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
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
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.CollectionsBookmark
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.MoreVert
import tachiyomi.domain.category.model.Category

internal const val PRIVATE_HOME = "Library"
internal const val PRIVATE_MORE = "More"
internal const val PRIVATE_CATEGORIES = "Categories"
internal const val PRIVATE_QUEUE = "Download queue"
internal const val IMPORT = "Move from library"
internal const val REMOVE = "Remove"
internal const val ASSIGN = "Set categories"

@Composable
internal fun PrivateBottom(screen: String, go: (String) -> Unit) {
    NavigationBar {
        NavigationBarItem(
            selected = screen == PRIVATE_HOME,
            onClick = { go(PRIVATE_HOME) },
            icon = { Icon(MaterialSymbols.Rounded.CollectionsBookmark, null) },
            label = { Text(PRIVATE_HOME) },
        )
        NavigationBarItem(
            selected = screen == PRIVATE_MORE,
            onClick = { go(PRIVATE_MORE) },
            icon = { Icon(MaterialSymbols.Rounded.MoreVert, null) },
            label = { Text(PRIVATE_MORE) },
        )
    }
}

@Composable
internal fun PrivateMore(go: (String) -> Unit) {
    ListItem(
        headlineContent = { Text(PRIVATE_QUEUE) },
        leadingContent = { Icon(MaterialSymbols.Rounded.Download, null) },
        modifier = Modifier.clickable { go(PRIVATE_QUEUE) },
    )
    ListItem(
        headlineContent = { Text(PRIVATE_CATEGORIES) },
        leadingContent = { Icon(MaterialSymbols.Rounded.Folder, null) },
        modifier = Modifier.clickable { go(PRIVATE_CATEGORIES) },
    )
}

@Composable
internal fun PrivateCategories(
    groups: List<String>,
    back: () -> Unit,
    reorder: (List<String>) -> Unit,
    change: (String?, String?) -> Unit,
) {
    var old by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<String?>(null) }
    val entries = remember(groups) { groups.mapIndexed { i, g -> Category(i + 1L, g, i.toLong(), 0L) } }
    val ordered = remember(groups) { groups.toMutableList() }
    eu.kanade.presentation.category.CategoryScreen(
        state = eu.kanade.tachiyomi.ui.category.CategoryScreenState.Success(entries),
        onClickCreate = {
            old = null
            name = ""
            editing = true
        },
        onClickRename = {
            old = it.name
            name = it.name
            editing = true
        },
        onClickDelete = { remove = it.name },
        onChangeOrder = { item, index ->
            ordered.remove(item.name)
            ordered.add(index, item.name)
            reorder(ordered.toList())
        },
        navigateUp = back,
    )
    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(if (old == null) "Add category" else "Rename category") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Category name") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && name.trim() !in groups, onClick = {
                    editing = false
                    change(old, name.trim())
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
    remove?.let { group ->
        PrivatePrompt("Delete category?", "Titles in $group will be kept.", "Delete", { remove = null }) {
            remove = null
            old = null
            name = ""
            change(group, null)
        }
    }
}

@Composable
internal fun PrivatePrompt(title: String, message: String, confirm: String, cancel: () -> Unit, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = action) { Text(confirm) } },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
    )
}

@Composable
private fun Option(label: String, checked: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun PrivateRemove(count: Int, cancel: () -> Unit, apply: (Boolean, Boolean, Boolean) -> Unit) {
    var restore by remember { mutableStateOf(false) }
    var titles by remember { mutableStateOf(false) }
    var chapters by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Selected titles ($count)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Option("Remove from private library", titles) {
                    titles = !titles
                    restore = false
                }
                Option("Delete downloaded chapters", chapters) {
                    chapters = !chapters
                    restore = false
                }
                Option("Move back to regular library", restore) {
                    restore = !restore
                    chapters = false
                    titles = false
                }
                Text(
                    when {
                        restore -> "Downloads and reading activity will be public, even if a move is interrupted."
                        titles && chapters -> "Permanently delete titles, progress and downloads."
                        titles -> "Titles with downloads remain in Download queue. Others lose reading progress."
                        chapters -> "Only downloaded chapters will be deleted."
                        else -> ""
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = titles || chapters || restore,
                onClick = { apply(restore, titles, chapters) },
            ) { Text(if (restore) "Move back" else "Remove") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
    )
}

@Composable
internal fun PrivateAssign(
    groups: List<String>,
    cancel: () -> Unit,
    importing: Boolean = false,
    initial: List<Set<String>> = emptyList(),
    edit: () -> Unit,
    apply: (Set<String>, Set<String>) -> Unit,
) {
    var add by remember { mutableStateOf(emptySet<String>()) }
    var remove by remember { mutableStateOf(emptySet<String>()) }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(ASSIGN) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (importing) {
                    Text("Select categories or leave them empty for Default.")
                } else if (groups.isEmpty()) {
                    Text("Create a category in More first.")
                }
                groups.forEach { group ->
                    val count = initial.count { group in it }
                    val checked = group in add || (group !in remove && count > 0 && count == initial.size)
                    val partial = group !in add && group !in remove && count > 0 && count < initial.size
                    val state = when {
                        partial -> androidx.compose.ui.state.ToggleableState.Indeterminate
                        checked -> androidx.compose.ui.state.ToggleableState.On
                        else -> androidx.compose.ui.state.ToggleableState.Off
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            if (checked) {
                                add = add - group
                                remove = remove + group
                            } else {
                                remove = remove - group
                                add = add + group
                            }
                        }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.TriStateCheckbox(state = state, onClick = null)
                        Text(group, Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { apply(add, remove) }) { Text("OK") } },
        dismissButton = {
            Row {
                TextButton(onClick = edit) { Text("Edit") }
                TextButton(onClick = cancel) { Text("Cancel") }
            }
        },
    )
}
