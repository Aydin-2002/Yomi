package app.yomi

import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun LockSettings(prefs: SecurityPreferences) {
    val activity = LocalContext.current as AppCompatActivity
    val scope = rememberCoroutineScope()
    val device by prefs.useAuthenticator.collectAsState()
    val revision = Access.revision.intValue
    val custom = remember(revision) { Access.enabled(activity) }
    val fingerprint = remember(revision) { Access.fingerprint(activity) }
    val supported = DeviceLock.supported(activity)
    val enabled = device || custom

    fun confirm(next: () -> Unit) {
        scope.launch {
            if (DeviceLock.confirm(activity) && !activity.isFinishing && !activity.isDestroyed) next()
        }
    }

    Column {
        SwitchPreferenceWidget(
            title = "Require unlock",
            subtitle = "Protect Yomi when you open the app.",
            checked = enabled,
        ) { turnOn ->
            when {
                custom -> Access.show(activity, LockAction.DISABLE)
                turnOn && !supported -> Access.show(activity, LockAction.SET)
                else -> confirm { prefs.useAuthenticator.set(turnOn) }
            }
        }
        if (enabled) {
            SwitchPreferenceWidget(
                title = "Use device screen lock",
                subtitle = if (supported) {
                    "Turn off to choose a separate PIN, pattern or password."
                } else {
                    "Set a device screen lock in Android first."
                },
                checked = !custom,
            ) { useDevice ->
                if (supported && useDevice) {
                    Access.show(activity, LockAction.DEVICE)
                } else if (supported) {
                    confirm { Access.show(activity, LockAction.SET) }
                }
            }
        }
        if (device && !custom) {
            SwitchPreferenceWidget(
                title = "Use biometrics",
                subtitle = "Allow biometric methods enabled on this device.",
                checked = DeviceLock.biometrics(activity),
            ) { enabled ->
                confirm { DeviceLock.setBiometrics(activity, enabled) }
            }
        }
        if (custom) {
            TextPreferenceWidget(
                title = "Change custom lock",
                onPreferenceClick = { Access.show(activity, LockAction.SET) },
            )
            SwitchPreferenceWidget(
                title = "Use biometrics",
                subtitle = if (Fingerprints.available(activity)) {
                    "Requires your custom lock after restart and every 24 hours."
                } else {
                    "No supported biometrics enrolled."
                },
                checked = fingerprint,
            ) {
                if (fingerprint || Fingerprints.available(activity)) {
                    Access.show(activity, LockAction.FINGERPRINT)
                }
            }
        }
    }
}
