package app.yomi

import androidx.activity.compose.BackHandler
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun PatternSetup(pattern: String) {
    val activity = LocalContext.current as AppCompatActivity
    val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
    DisposableEffect(activity) {
        val added = activity.window.attributes.flags and flag == 0
        if (added) activity.window.addFlags(flag)
        onDispose { if (added) activity.window.clearFlags(flag) }
    }
    BackHandler { Access.recording.value = null }
    var reveal by remember { mutableStateOf(false) }
    LaunchedEffect(pattern) {
        reveal = pattern.isNotEmpty()
        delay(700)
        reveal = false
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        ) {
            Text("Private library access", style = MaterialTheme.typography.titleLarge)
            Text(
                "Tap all five tabs once each, in your preferred order. " +
                    "Repeat that order later to open your private library.",
            )
            val label = listOf("Library", "Updates", "History", "Browse", "More")
            val show = reveal && pattern.isNotEmpty()
            val suffix = if (show) " " + label[pattern.last().digitToInt() - 1] else ""
            Text("•".repeat(if (show) pattern.length - 1 else pattern.length) + suffix)
            Row {
                TextButton(onClick = { Access.recording.value = null }) { Text("Cancel") }
                TextButton(onClick = { Access.recording.value = pattern.dropLast(1) }) { Text("Undo") }
                Button(
                    onClick = {
                        Access.recording.value = null
                        Access.configure(activity, true, pattern)
                    },
                    enabled = validSequence(pattern),
                ) { Text("Confirm") }
            }
        }
    }
}
