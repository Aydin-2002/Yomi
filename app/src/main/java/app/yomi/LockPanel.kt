package app.yomi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private enum class Step { CURRENT, CHOOSE, NEW, REPEAT }

@Composable
internal fun LockPanel(
    action: LockAction,
    existing: LockKind?,
    activity: androidx.fragment.app.FragmentActivity,
    pinLength: Int,
    cancel: () -> Unit,
    scanSuccess: () -> Unit,
    verifyCurrent: suspend (String) -> String?,
    submit: suspend (String, LockKind, String) -> String?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val setup = action == LockAction.SET || action == LockAction.RECOVERY
    val recovery = action == LockAction.RECOVERY
    val unlock = action == LockAction.UNLOCK
    val start = if (existing == null && setup) Step.CHOOSE else Step.CURRENT
    var step by remember { mutableStateOf(start) }
    val old = ""
    var value by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(existing ?: LockKind.PIN) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val active = if (step == Step.CURRENT) existing ?: LockKind.PASSWORD else kind
    val minimum = when (active) {
        LockKind.PIN -> 6
        LockKind.PATTERN -> 4
        LockKind.PASSWORD -> if (recovery) 8 else 6
    }
    val scan = remember { unlock && Access.canScan(context) && Fingerprints.available(context) }
    var attempt by remember { mutableStateOf(0) }
    var hint by remember { mutableStateOf("Use biometrics or enter your Yomi lock.") }
    val auto = unlock && (active == LockKind.PATTERN || (active == LockKind.PIN && pinLength > 0))
    if (scan && !busy) {
        DisposableEffect(attempt) {
            val stop = Fingerprints.listen(activity, scanSuccess) { hint = it }
            onDispose { stop() }
        }
    }

    fun next() {
        if (busy || (step != Step.CHOOSE && value.isEmpty())) return
        error = ""
        when {
            step == Step.CURRENT && setup -> {
                busy = true
                scope.launch {
                    val issue = verifyCurrent(value)
                    value = ""
                    busy = false
                    if (issue == null) step = Step.CHOOSE else error = issue
                }
            }
            step == Step.CHOOSE -> step = Step.NEW
            step == Step.NEW -> {
                first = value
                value = ""
                step = Step.REPEAT
            }
            step == Step.REPEAT && value != first -> {
                first = ""
                value = ""
                error = "Entries did not match. Try again."
                step = Step.NEW
            }
            else -> {
                busy = true
                scope.launch {
                    val message = submit(if (setup) old else value, kind, value)
                    if (message != null) {
                        busy = false
                        error = message
                        first = ""
                        value = ""
                        step = if (setup) Step.CHOOSE else start
                    }
                }
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                Modifier.widthIn(max = 400.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val align = if (active == LockKind.PATTERN && step != Step.CHOOSE) {
                    TextAlign.Center
                } else {
                    TextAlign.Start
                }
                Text(
                    if (recovery) "Private library master lock" else "Yomi app lock",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = align,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    when (step) {
                        Step.CHOOSE -> "Choose a lock"
                        Step.CURRENT -> if (recovery) {
                            "Current private master ${active.label}"
                        } else {
                            "Enter your ${active.label}"
                        }
                        Step.NEW -> "Set your ${active.label}"
                        Step.REPEAT -> "Confirm your ${active.label}"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = align,
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (scan) {
                    Text(hint)
                    TextButton(onClick = { attempt++ }, enabled = !busy) { Text("Use biometrics") }
                }
                if (step == Step.CHOOSE) {
                    for (item in LockKind.entries) {
                        Row(
                            Modifier.fillMaxWidth().selectable(kind == item) { kind = item }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = item == kind, onClick = null)
                            Text(item.label, Modifier.padding(start = 16.dp))
                        }
                    }
                } else {
                    if (step == Step.NEW) {
                        Text(
                            when (active) {
                                LockKind.PATTERN -> "Connect at least four dots."
                                LockKind.PIN -> "Use at least six digits."
                                LockKind.PASSWORD -> "Use at least $minimum characters."
                            },
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = align,
                        )
                    }
                    key(step) {
                        if (active == LockKind.PATTERN) {
                            androidx.compose.foundation.layout.Box(
                                Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                PatternPad(value, busy, { if (auto) next() }) { value = it }
                            }
                        } else {
                            val pin = active == LockKind.PIN
                            OutlinedTextField(
                                value = value,
                                onValueChange = { input ->
                                    if (!pin || input.all { it in '0'..'9' }) {
                                        value = input
                                        if (auto && input.length == pinLength) next()
                                    }
                                },
                                label = { Text(active.label) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                enabled = !busy,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                    onDone = {
                                        if (!auto && (step != Step.NEW || value.trim().length >= minimum)) next()
                                    },
                                ),
                                keyboardOptions = KeyboardOptions(
                                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                                    keyboardType = if (pin) KeyboardType.NumberPassword else KeyboardType.Password,
                                ),
                            )
                        }
                    }
                }
                if (busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = cancel, enabled = !busy) { Text(if (unlock) "Exit" else "Cancel") }
                    if (!auto) {
                        Button(
                            onClick = ::next,
                            enabled = !busy && when (step) {
                                Step.CHOOSE -> true
                                Step.NEW -> value.trim().length >= minimum
                                else -> value.isNotEmpty()
                            },
                        ) {
                            Text(
                                when {
                                    busy -> "Checking…"
                                    unlock -> "Unlock"
                                    step == Step.REPEAT -> "Save"
                                    !setup -> "Confirm"
                                    else -> "Next"
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
