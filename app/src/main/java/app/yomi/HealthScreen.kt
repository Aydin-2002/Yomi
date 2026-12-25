package app.yomi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.browse.components.ExtensionIcon
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import mihon.app.di.appGraph
import tachiyomi.presentation.core.util.collectAsState

@Composable private fun color(status: Status) = when (status) {
    Status.PASS -> Color(0xFF31B675)
    Status.FAIL -> Color(0xFFE85555)
    Status.RUNNING -> Color(0xFF408DF8)
    Status.CLOUDFLARE -> Color(0xFFED9228)
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
}

@Composable
internal fun Dot(status: Status) {
    Box(Modifier.size(9.dp).background(color(status), CircleShape))
}

@Composable private fun LockButton(id: String, locked: Boolean) {
    val store = HealthStore.get(LocalContext.current)
    IconButton(onClick = { store.toggle(id) }) {
        Icon(
            painterResource(if (locked) R.drawable.yomi_lock else R.drawable.yomi_unlock),
            if (locked) "Unlock extension" else "Lock extension",
            Modifier.size(20.dp),
        )
    }
}

@Composable internal fun HealthBadge(ext: Extension.Installed) {
    val store = HealthStore.get(LocalContext.current)
    val locks by store.locked.collectAsState()
    val running by remember(store, ext.pkgName) {
        val id = ext.pkgName
        store.batch.map { it.running[id]?.status }.distinctUntilChanged()
    }.collectAsState(initial = store.batch.value.running[ext.pkgName]?.status)
    val rev by store.revision.collectAsState()
    val check = remember(ext.pkgName, ext.versionCode, ext.signatures, rev) { store.read(ext) }
    val locked = ext.pkgName in locks
    if (!locked) Dot(running ?: check.status)
    LockButton(ext.pkgName, locked)
}

private data class Entry(
    val id: String,
    val name: String,
    val ext: Extension.Installed?,
    val check: Check,
    val locked: Boolean,
)

private enum class Filter(val label: String) {
    ALL("All"),
    PASS("Passed"),
    FAIL("Failed"),
    CF("Cloudflare"),
    NEW("Unchecked"),
    LOCKED("Locked"),
    REMOVED("Removed"),
    ;

    fun includes(e: Entry): Boolean = when (this) {
        ALL -> true
        LOCKED -> e.locked
        NEW -> !e.locked && (e.check.status == Status.WAITING || e.check.status == Status.SKIP)
        PASS -> e.check.status == Status.PASS
        FAIL -> e.check.status == Status.FAIL
        CF -> e.check.status == Status.CLOUDFLARE
        REMOVED -> e.check.status == Status.REMOVED
    }
}

@Composable private fun entryList(store: HealthStore, b: Batch): List<Entry> {
    val context = LocalContext.current
    val manager = context.appGraph.extensionManager
    val loaded by manager.loadedExtensionsFlow.collectAsState(initial = emptyList())
    val missing by manager.notLoadedExtensionsFlow.collectAsState(initial = emptyList())
    val locks by store.locked.collectAsState()
    val rev by store.revision.collectAsState()
    val installed = remember(loaded, missing) {
        (loaded + missing).associateBy { it.pkgName }.values.sortedBy { it.name.lowercase() }
    }
    val prefs = context.appGraph.sourcePreferences
    val enabled by prefs.enabledLanguages.collectAsState()
    val disabled by prefs.disabledSources.collectAsState()
    val inactive = remember(installed, enabled, disabled) {
        installed.filterIsInstance<Extension.Loaded>()
            .filterNot { ext -> ext.sources.any { it.lang in enabled && it.id.toString() !in disabled } }
            .mapTo(hashSetOf()) { it.pkgName }
    }
    val base = remember(installed, inactive, rev, locks) {
        installed.map { ext ->
            val saved = when {
                ext is Extension.NotLoaded -> Check(
                    Status.SKIP,
                    if (ext.reason is Extension.NotLoaded.Reason.Untrusted) {
                        "Trust required"
                    } else {
                        "Not loaded"
                    },
                )
                ext.pkgName in inactive -> Check(Status.SKIP, "No active sources")
                else -> store.read(ext)
            }
            Entry(ext.pkgName, ext.name, ext, saved, ext.pkgName in locks)
        }
    }
    val byId = remember(base) { base.associateBy { it.id } }
    return remember(base, b.queue, b.running, b.results, b.busy, b.finished, b.mode) {
        if (b.mode == Mode.INSTALL) return@remember base
        if (b.queue.isEmpty()) return@remember if (b.busy || b.finished) emptyList() else base
        val pending = Check()
        val removed = Check(Status.REMOVED)
        b.queue.map { (id, name) ->
            val entry = byId[id]
            val check = b.running[id] ?: when (val status = b.results[id]) {
                null -> pending
                Status.REMOVED -> removed
                else -> entry?.check?.takeIf { it.status == status } ?: Check(status)
            }
            Entry(id, name, entry?.ext, check, entry?.locked == true)
        }
    }
}

internal class HealthScreen : Screen() {
    @Composable override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val store = HealthStore.get(context)
        val b by store.batch.collectAsState()
        val rows = entryList(store, b)
        var filter by remember(b.mode, b.queue) { mutableStateOf(Filter.ALL) }
        var selection by remember { mutableStateOf<String?>(null) }
        var dialog by remember { mutableStateOf("") }
        val visible = remember(rows, filter) { if (filter == Filter.ALL) rows else rows.filter(filter::includes) }
        Scaffold(topBar = {
            AppBar(
                title = "Health Checker",
                navigateUp = { nav.pop() },
                actions = {
                    TextButton(onClick = { nav.push(HistoryScreen()) }) { Text("History") }
                    TextButton(onClick = { dialog = "settings" }) { Text("Settings") }
                },
            )
        }, bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (b.mode == Mode.INSTALL && b.busy) {
                                "Installing"
                            } else if (b.paused) {
                                "Paused"
                            } else if (b.busy) {
                                "Checking"
                            } else {
                                "Progress"
                            },
                            Modifier.weight(1f),
                        )
                        Text("${b.done} / ${b.total}", style = MaterialTheme.typography.labelLarge)
                    }
                    LinearProgressIndicator(
                        progress = { b.done.toFloat() / b.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                    if (b.message.isNotBlank()) {
                        Text(
                            b.message,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(summary(b), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        if (b.busy) {
                            TextButton(onClick = { store.batch.update { it.copy(paused = !it.paused) } }) {
                                Text(if (b.paused) "Resume" else "Pause")
                            }
                            TextButton(onClick = { BatchService.stop(context) }) { Text("Stop") }
                        } else {
                            Button(onClick = { dialog = "start" }) { Text("Check") }
                        }
                    }
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Filter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        "Extension (${visible.size})",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text("Status    •    Attempt", style = MaterialTheme.typography.labelMedium)
                }
                HorizontalDivider()
                if (visible.isEmpty()) Text("No matching extensions", Modifier.padding(24.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(visible, key = { it.id }) { row ->
                        HealthRow(row) { selection = row.id }
                    }
                }
            }
        }

        if (b.offline) {
            fun dismiss() {
                store.batch.update { it.copy(offline = false, message = "Progress saved") }
            }
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Internet connection lost") },
                text = {
                    Text(
                        "${b.done} completed. Finished results are saved. Unfinished checks can be resumed with Check unchecked.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        dismiss()
                        nav.pop()
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        dismiss()
                        nav.pop()
                    }) { Text("Close") }
                },
            )
        } else if (b.finished && !b.busy) {
            fun dismiss() {
                store.batch.update { it.copy(finished = false) }
            }
            AlertDialog(
                onDismissRequest = ::dismiss,
                title = {
                    Text(
                        if (b.total ==
                            0
                        ) {
                            "Nothing eligible"
                        } else {
                            "Completed"
                        },
                    )
                },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(summary(b))
                        b.failedInstalls.forEach { Text(it) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        dismiss()
                        nav.pop()
                    }) { Text("OK") }
                },
                dismissButton = { TextButton(onClick = ::dismiss) { Text("View results") } },
            )
        } else if (dialog == "start") {
            StartDialog(store, { dialog = "" }) { mode, remove ->
                dialog = ""
                filter = Filter.ALL
                BatchService.start(context, mode, remove)
            }
        } else if (dialog == "settings") {
            SettingsDialog(store) { dialog = "" }
        } else {
            rows.find { it.id == selection }?.let { row ->
                Details(row, b.busy, nav) { selection = null }
            }
        }
    }
}

private fun summary(b: Batch): String {
    if (b.mode == Mode.INSTALL) return "Installed ${b.done - b.failedInstalls.size} • Failed ${b.failedInstalls.size}"
    val count = b.results.values.groupingBy { it }.eachCount()
    return listOf(Status.PASS, Status.FAIL, Status.CLOUDFLARE, Status.REMOVED, Status.SKIP)
        .joinToString("  ") { "${it.label} ${count[it] ?: 0}" }
}

@Composable private fun HealthRow(row: Entry, open: () -> Unit) {
    val c = row.check
    val removed = c.status == Status.REMOVED
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(start = 16.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)
            .heightIn(min = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (row.ext != null) {
            ExtensionIcon(row.ext, Modifier.size(34.dp))
        } else {
            Spacer(Modifier.size(34.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                row.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = if (removed) {
                    MaterialTheme.colorScheme.onSurface.copy(
                        alpha = 0.42f,
                    )
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                textDecoration = if (removed) TextDecoration.LineThrough else TextDecoration.None,
            )
            if (!row.locked && !removed && c.detail.isNotBlank()) {
                Text(
                    c.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!removed && !row.locked) {
            Dot(c.status)
            Text(c.status.label, style = MaterialTheme.typography.labelMedium)
            Text(if (c.attempt == 0) "—" else "${c.attempt}/3", style = MaterialTheme.typography.labelSmall)
        }
        if (!removed) LockButton(row.id, row.locked)
    }
}

@Composable private fun Details(row: Entry, busy: Boolean, nav: Navigator, close: () -> Unit) {
    val context = LocalContext.current
    val source = (row.ext as? Extension.Loaded)?.let { ext ->
        val active = context.active(ext)
        active.find { it.id == row.check.source } ?: active.firstOrNull()
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(row.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (row.locked) "Locked" else row.check.status.label)
                Text(row.check.detail)
                if (row.check.trace.isNotBlank()) {
                    Text(row.check.trace, style = MaterialTheme.typography.bodyMedium)
                }
                if (source != null) {
                    TextButton(onClick = {
                        close()
                        nav.push(BrowseSourceScreen(source.id, null))
                    }) { Text("Open source") }
                    TextButton(enabled = !row.locked && !busy, onClick = {
                        close()
                        BatchService.start(context, Mode.ONE, id = row.id)
                    }) { Text("Retry") }
                }
                if (row.ext != null) {
                    TextButton(onClick = { HealthStore.get(context).toggle(row.id) }) {
                        Text(if (row.locked) "Unlock" else "Lock")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}
