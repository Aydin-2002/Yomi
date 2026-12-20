package app.yomi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.model.Extension
import kotlinx.coroutines.flow.update
import mihon.app.di.appGraph

internal data class Tools(val button: @Composable () -> Unit, val menu: List<AppBar.AppBarAction>)

@Composable
internal fun extensionTools(nav: Navigator): Tools {
    val context = LocalContext.current
    val store = HealthStore.get(context)
    val batch by store.batch.collectAsState()
    var dialog by remember { mutableStateOf("") }
    val graph = context.appGraph
    fun open(action: String) {
        if (store.batch.value.busy || store.batch.value.offline) {
            nav.push(HealthScreen())
        } else {
            dialog = action
        }
    }
    fun close() {
        dialog = ""
    }
    when (dialog) {
        "check" -> StartDialog(store, ::close) { mode, remove ->
            close()
            BatchService.start(context, mode, remove)
            nav.push(HealthScreen())
        }
        "settings" -> SettingsDialog(store, ::close)
        "install" -> {
            var limit by remember { mutableIntStateOf(100) }
            AlertDialog(
                onDismissRequest = ::close,
                title = { Text("Install All") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            "Private installs in Yomi only. Uses enabled languages and content filters. Previously removed versions are skipped.",
                        )
                        for (n in listOf(50, 100, 200, 500, Int.MAX_VALUE)) {
                            Choice(if (n == Int.MAX_VALUE) "All remaining" else "Next $n", limit == n) { limit = n }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        close()
                        BatchService.start(context, Mode.INSTALL, limit = limit)
                        nav.push(HealthScreen())
                    }) { Text("Install") }
                },
                dismissButton = { Cancel(::close) },
            )
        }
        "trust" -> {
            val notLoaded by graph.extensionManager.notLoadedExtensionsFlow.collectAsState(initial = emptyList())
            val pending = notLoaded.filter { it.reason is Extension.NotLoaded.Reason.Untrusted }
            AlertDialog(
                onDismissRequest = ::close,
                title = { Text("Trust All (${pending.size})") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            if (pending.isEmpty()) {
                                "No extensions are waiting for trust."
                            } else {
                                "These extensions can run code in Yomi. Only trust publishers you recognize."
                            },
                        )
                        pending.forEach {
                            Text("${it.name} • ${it.versionName}", Modifier.padding(top = 12.dp))
                            Text(it.signatures.lastOrNull().orEmpty(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = pending.isNotEmpty(), onClick = {
                        graph.trustExtension.trustBatch(pending)
                        close()
                    }) { Text("Trust All") }
                },
                dismissButton = { Cancel(::close) },
            )
        }
    }
    return Tools(
        button = {
            IconButton(onClick = { open("check") }) {
                Icon(painterResource(R.drawable.yomi_pulse), "Health Checker")
            }
        },
        menu = listOf(
            AppBar.OverflowAction(if (batch.busy) "View progress" else "Install All") { open("install") },
            AppBar.OverflowAction("Trust All") { open("trust") },
            AppBar.OverflowAction("Health results") {
                store.batch.update { if (it.busy || it.offline) it else Batch() }
                nav.push(HealthScreen())
            },
            AppBar.OverflowAction("Health settings") { dialog = "settings" },
        ),
    )
}

@Composable
internal fun Cancel(close: () -> Unit) {
    TextButton(onClick = close) { Text("Cancel") }
}

@Composable
private fun Choice(text: String, selected: Boolean, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Text(text, Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun StartDialog(store: HealthStore, close: () -> Unit, start: (Mode, Boolean) -> Unit) {
    val first = remember { !store.hasRun }
    var mode by remember { mutableStateOf(if (first) Mode.ALL else Mode.NEW) }
    var remove by remember { mutableStateOf(false) }
    val locks by store.locked.collectAsState()
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Extension Health Check") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Checks enabled sources through a sample page. Locked extensions are skipped (${locks.size} locked).",
                )
                if (!first) {
                    for (m in listOf(Mode.NEW, Mode.ALL, Mode.FAILED, Mode.CF)) {
                        Choice(m.label, mode == m) { mode = m }
                    }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(value = remove, role = androidx.compose.ui.semantics.Role.Checkbox) { remove = it }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(remove, onCheckedChange = null)
                    Text("Automatically uninstall failed extensions", Modifier.padding(start = 12.dp))
                }
                if (remove) {
                    Text(
                        "Private installs only, including library sources. Three failures per active source, " +
                            "including TLS errors. Cloudflare challenges are kept.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { start(mode, remove) }) { Text("Start") } },
        dismissButton = { Cancel(close) },
    )
}

@Composable
internal fun SettingsDialog(store: HealthStore, close: () -> Unit) {
    val navigator = LocalNavigator.currentOrThrow
    var s by remember { mutableStateOf(store.settings) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Health settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = {
                    close()
                    navigator.push(HistoryScreen())
                }) { Text("History") }
                NumberRow("Concurrent sources", s.parallel, 1..5, 1) { s = s.copy(parallel = it) }
                NumberRow("Step timeout (s)", s.stage, 5..60, 5) { s = s.copy(stage = it) }
                NumberRow("Image timeout (s)", s.image, 10..120, 5) { s = s.copy(image = it) }
                NumberRow("Retry delay (s)", s.delay, 1..30, 1) { s = s.copy(delay = it) }
                Text("Applies to the next check.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                store.configure(s)
                close()
            }) { Text("Save") }
        },
        dismissButton = { Cancel(close) },
    )
}

@Composable
private fun NumberRow(title: String, value: Int, range: IntRange, step: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = { change(value - step) }, enabled = value - step in range) { Text("−") }
        Text(value.toString())
        IconButton(onClick = { change(value + step) }, enabled = value + step in range) { Text("+") }
    }
}
