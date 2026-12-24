// Modified for Yomi.
package app.yomi

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.util.ExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph

private enum class ExtensionSelectionStep { PICK, ACTION, REMOVE, LOCKED, RUNNING }

private data class Removal(
    val entries: List<Extension.Installed>,
    val approvedLocks: Set<String>,
    val skipped: Int = 0,
)

private enum class RemovalOutcome { REMOVED, SYSTEM, SKIPPED }

private suspend fun removeNext(
    context: Context,
    store: HealthStore,
    target: Extension.Installed,
    approvedLocks: Set<String>,
): RemovalOutcome = withContext(Dispatchers.IO) {
    val key = target.pkgName
    try {
        val manager = context.appGraph.extensionManager
        val current = manager.getLoadedExtension(key)
            ?: manager.getNotLoadedExtensions().find { it.pkgName == key }
        if (current == null || current.versionCode != target.versionCode ||
            current.signatures != target.signatures || current.isShared != target.isShared
        ) {
            return@withContext RemovalOutcome.SKIPPED
        }
        synchronized(store) {
            when {
                store.batch.value.busy -> RemovalOutcome.SKIPPED
                key in store.locked.value && key !in approvedLocks -> RemovalOutcome.SKIPPED
                current.isShared && context.isPackageInstalled(key) -> RemovalOutcome.SYSTEM
                current.isShared || context.isPackageInstalled(key) -> RemovalOutcome.SKIPPED
                ExtensionLoader.removeCheckedPrivate(context, current) -> {
                    ExtensionInstallReceiver.notifyRemoved(context, key)
                    RemovalOutcome.REMOVED
                }
                else -> RemovalOutcome.SKIPPED
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        RemovalOutcome.SKIPPED
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun BoxScope.ExtensionSelection(
    selected: List<Extension.Installed>,
    contentPadding: PaddingValues,
    clear: () -> Unit,
    showResults: () -> Unit,
) {
    val context = LocalContext.current
    val store = HealthStore.get(context)
    val locks by store.locked.collectAsState()
    val batch by store.batch.collectAsState()
    var step by remember { mutableStateOf(ExtensionSelectionStep.PICK) }
    var pending by remember { mutableStateOf<Removal?>(null) }
    val locked = selected.filter { it.pkgName in locks }
    val eligible = remember(selected, locks, step) {
        if (step != ExtensionSelectionStep.ACTION) return@remember emptySet<String>()
        selected.filterIsInstance<Extension.Loaded>().filter {
            it.pkgName !in locks && context.active(it).isNotEmpty()
        }.map { it.pkgName }.toSet()
    }

    fun begin(includeLocked: Boolean) {
        val approvals = if (includeLocked) locked.map { it.pkgName }.toSet() else emptySet()
        val entries = if (includeLocked) selected else selected.filterNot { it.pkgName in locks }
        if (entries.isEmpty()) {
            step = ExtensionSelectionStep.PICK
            return
        }
        pending = Removal(entries, approvals, selected.size - entries.size)
        step = ExtensionSelectionStep.RUNNING
    }

    fun advance(skipped: Boolean) {
        val current = pending ?: return
        pending = current.copy(
            entries = current.entries.drop(1),
            skipped = current.skipped + if (skipped) 1 else 0,
        )
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        advance(result.resultCode != android.app.Activity.RESULT_OK)
    }

    LaunchedEffect(pending) {
        val queue = pending ?: return@LaunchedEffect
        val target = queue.entries.firstOrNull()
        if (target == null) {
            val message = if (queue.skipped == 0) "Removal complete" else "Skipped or canceled: ${queue.skipped}"
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            clear()
            return@LaunchedEffect
        }
        when (removeNext(context, store, target, queue.approvedLocks)) {
            RemovalOutcome.REMOVED -> advance(false)
            RemovalOutcome.SKIPPED -> advance(true)
            RemovalOutcome.SYSTEM -> {
                val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.fromParts("package", target.pkgName, null))
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                try {
                    launcher.launch(intent)
                } catch (_: Exception) {
                    advance(true)
                }
            }
        }
    }

    if (step == ExtensionSelectionStep.PICK) {
        ExtendedFloatingActionButton(
            onClick = { step = ExtensionSelectionStep.ACTION },
            modifier = Modifier.align(Alignment.BottomEnd).padding(contentPadding).padding(16.dp),
        ) { Text("Continue (${selected.size})") }
        return
    }

    val reviewLocks = step == ExtensionSelectionStep.LOCKED
    val running = step == ExtensionSelectionStep.RUNNING
    val rows = if (reviewLocks) locked else selected
    fun dismiss() {
        if (!running) step = ExtensionSelectionStep.PICK
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = {
            Text(
                when (step) {
                    ExtensionSelectionStep.LOCKED -> "Also remove ${locked.size} locked extensions?"
                    ExtensionSelectionStep.REMOVE -> "Remove ${selected.size} selected extensions?"
                    ExtensionSelectionStep.RUNNING -> "Removing extensions"
                    else -> "${selected.size} selected"
                },
            )
        },
        text = {
            Column {
                when {
                    running -> Text("Remaining: ${pending?.entries?.size ?: 0}")
                    batch.busy -> Text("Wait for the current extension task to finish.")
                    reviewLocks -> Text("Only the locked extensions listed here need extra approval.")
                    step == ExtensionSelectionStep.REMOVE -> {
                        Text("Private installs will be removed. Android may ask about shared installs.")
                        if (locked.isNotEmpty()) Text("Locked extensions require a separate confirmation.")
                    }
                    else -> Text("Health Check skips locked or inactive items and never removes anything.")
                }
                if (!running) {
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(rows, key = { it.pkgName }) { ext ->
                            val suffix = if (ext.pkgName in locks) " · Locked" else ""
                            Text(ext.name + suffix, Modifier.padding(vertical = 6.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (step) {
                ExtensionSelectionStep.ACTION -> Column {
                    TextButton(
                        enabled = !batch.busy && eligible.isNotEmpty(),
                        onClick = {
                            BatchService.start(context, Mode.SELECTED, selected = eligible)
                            clear()
                            showResults()
                        },
                    ) { Text("Health Check (${eligible.size})") }
                    TextButton(enabled = !batch.busy, onClick = { step = ExtensionSelectionStep.REMOVE }) {
                        Text("Remove (${selected.size})")
                    }
                }
                ExtensionSelectionStep.REMOVE -> TextButton(enabled = !batch.busy, onClick = {
                    if (locked.isEmpty()) begin(false) else step = ExtensionSelectionStep.LOCKED
                }) { Text(if (locked.isEmpty()) "Remove" else "Continue") }
                ExtensionSelectionStep.LOCKED -> Column {
                    TextButton(enabled = !batch.busy, onClick = { begin(true) }) { Text("Include locked") }
                    if (locked.size < selected.size) {
                        TextButton(enabled = !batch.busy, onClick = { begin(false) }) { Text("Skip locked") }
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (running) {
                TextButton(onClick = clear) { Text("Stop") }
            } else {
                TextButton(onClick = ::dismiss) { Text("Cancel") }
            }
        },
    )
}
