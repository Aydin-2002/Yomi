package app.yomi

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun ChapterLimits(close: () -> Unit) {
    val graph = LocalContext.current.appGraph
    val sources by produceState<List<HttpSource>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            graph.sourceManager.getOnlineSources().distinctBy { it.id }.sortedBy { it.name.lowercase() }
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Chapters per source") },
        text = {
            Column {
                Text("Use more than one only if the source allows it. Pause and resume to apply.")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(sources, key = { it.id }) { source ->
                        val pref = remember(source.id) { graph.downloadPreferences.chapterLimit(source.id) }
                        val stored by pref.collectAsState()
                        val count = stored.coerceIn(1, 5)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(source.name + " (" + source.lang + ")", Modifier.weight(1f))
                            TextButton(onClick = { pref.set(count - 1) }, enabled = count > 1) { Text("−") }
                            Text(count.toString())
                            TextButton(onClick = { pref.set(count + 1) }, enabled = count < 5) { Text("+") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}
