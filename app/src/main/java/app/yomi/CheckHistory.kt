// Modified for Yomi.
package app.yomi

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

internal data class CheckRun(val id: Long, val time: Long, val mode: Mode, val total: Int, val done: Int)
internal data class Outcome(val pkg: String, val name: String, val status: Status, val detail: String)

// Each finished item is durable even if Android stops the service halfway through a check.
internal class CheckHistory(context: Context) : SQLiteOpenHelper(context, "yomi-checks.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE runs(id INTEGER PRIMARY KEY, started INTEGER, mode TEXT, total INTEGER)")
        db.execSQL(
            "CREATE TABLE outcomes(run INTEGER, pkg TEXT, name TEXT, status TEXT, detail TEXT, PRIMARY KEY(run, pkg))",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun begin(mode: Mode, total: Int): Long {
        val values = ContentValues().apply {
            put("started", System.currentTimeMillis())
            put("mode", mode.name)
            put("total", total)
        }
        return writableDatabase.insertOrThrow("runs", null, values)
    }

    fun append(run: Long, pkg: String, name: String, result: Check) {
        val values = ContentValues().apply {
            put("run", run)
            put("pkg", pkg)
            put("name", name)
            put("status", result.status.name)
            put("detail", result.detail)
        }
        writableDatabase.insertOrThrow("outcomes", null, values)
    }

    fun runs(): List<CheckRun> = readableDatabase.rawQuery(
        "SELECT id, started, mode, total, (SELECT count(*) FROM outcomes WHERE run = runs.id) " +
            "FROM runs ORDER BY id DESC",
        null,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(
                    CheckRun(
                        cursor.getLong(0),
                        cursor.getLong(1),
                        Mode.valueOf(cursor.getString(2)),
                        cursor.getInt(3),
                        cursor.getInt(4),
                    ),
                )
            }
        }
    }

    fun results(run: Long): List<Outcome> = readableDatabase.rawQuery(
        "SELECT pkg, name, status, detail FROM outcomes WHERE run = ? ORDER BY name COLLATE NOCASE",
        arrayOf(run.toString()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(
                    Outcome(
                        cursor.getString(0),
                        cursor.getString(1),
                        Status.valueOf(cursor.getString(2)),
                        cursor.getString(3),
                    ),
                )
            }
        }
    }
}

private fun dateLabel(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(time))

internal class HistoryScreen : Screen() {
    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val store = HealthStore.get(LocalContext.current)
        val batch by store.batch.collectAsState()
        val runs by produceState<List<CheckRun>?>(null, batch.done, batch.busy, batch.total) {
            value = withContext(Dispatchers.IO) { store.history.runs() }
        }
        Scaffold(topBar = { AppBar(title = "Health history", navigateUp = { nav.pop() }) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                if (runs?.isEmpty() == true) item { Text("No checks yet", Modifier.padding(24.dp)) }
                items(runs.orEmpty(), key = { it.id }) { run ->
                    Column(
                        Modifier.fillMaxWidth().clickable { nav.push(RunScreen(run.id, run.time)) }.padding(16.dp),
                    ) {
                        Text(dateLabel(run.time), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${run.mode.label}  •  ${run.done} / ${run.total}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

private data class RunScreen(val id: Long, val time: Long) : Screen() {
    @Composable
    override fun Content() {
        val nav = LocalNavigator.currentOrThrow
        val store = HealthStore.get(LocalContext.current)
        val batch by store.batch.collectAsState()
        val rows by produceState<List<Outcome>>(emptyList(), id, batch.done, batch.busy) {
            value = withContext(Dispatchers.IO) { store.history.results(id) }
        }
        var filter by remember { mutableStateOf<Status?>(null) }
        val counts = remember(rows) { rows.groupingBy { it.status }.eachCount() }
        Scaffold(topBar = { AppBar(title = dateLabel(time), navigateUp = { nav.pop() }) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(filter == null, { filter = null }, { Text("All (${rows.size})") })
                    for (status in listOf(Status.PASS, Status.FAIL, Status.REMOVED, Status.CLOUDFLARE, Status.SKIP)) {
                        FilterChip(
                            selected = filter == status,
                            onClick = { filter = status },
                            label = { Text("${status.label} (${counts[status] ?: 0})") },
                        )
                    }
                }
                LazyColumn {
                    items(rows.filter { filter == null || filter == it.status }, key = { it.pkg }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val removed = row.status == Status.REMOVED
                            Column(Modifier.weight(1f)) {
                                Text(
                                    row.name,
                                    textDecoration = if (removed) TextDecoration.LineThrough else TextDecoration.None,
                                    color = if (removed) {
                                        MaterialTheme.colorScheme.outline
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                if (row.detail.isNotBlank()) {
                                    Text(
                                        row.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            if (!removed) Dot(row.status)
                            Text(row.status.label, style = MaterialTheme.typography.labelMedium)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
