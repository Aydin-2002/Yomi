package app.yomi

import android.app.Dialog
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal enum class LockKind(val label: String) {
    PIN("PIN"),
    PATTERN("Pattern"),
    PASSWORD("Password"),
}

internal enum class LockAction { UNLOCK, SET, RECOVERY, DISABLE, DEVICE, FINGERPRINT }

internal object Access {
    private const val PIN = "entry"
    private const val RECOVERY = "recovery"
    private const val PATTERN = "tabs"
    val recording = androidx.compose.runtime.mutableStateOf<String?>(null)
    private var taps = ""
    private var lastTap = 0L
    private var authenticated = false
    private var waitUntil = 0L

    private fun prefs(context: Context) = context.getSharedPreferences("yomi.access", Context.MODE_PRIVATE)

    fun background() {
        authenticated = false
        recording.value = null
        taps = ""
    }

    fun enabled(context: Context) = prefs(context).contains(PIN)

    fun tap(context: Context, index: Int): Boolean {
        val store = prefs(context)
        val token = store.getString(PATTERN, null) ?: return false
        if (enabled(context) && !authenticated) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastTap > 10000) taps = ""
        lastTap = now
        val length = store.getInt("length", 0)
        if (length !in 4..16) return false
        taps = (taps + index).takeLast(length)
        if (taps.length != length) return false
        val match = runCatching { VaultCrypto.matches(PATTERN, token, taps.toByteArray()) }.getOrDefault(false)
        if (match) taps = ""
        return match
    }

    private fun derive(value: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(value.toCharArray(), salt, 600_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun verify(context: Context, key: String, value: String): Boolean {
        val prefs = prefs(context)
        val token = prefs.getString(key, null) ?: return false
        val salt = android.util.Base64.decode(prefs.getString("$key.salt", ""), android.util.Base64.NO_WRAP)
        return VaultCrypto.matches(key, token, derive(value, salt))
    }

    val revision = mutableIntStateOf(0)

    fun fingerprint(context: Context) = prefs(context).getBoolean("finger", false)

    private fun boot(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun canScan(context: Context): Boolean {
        val p = prefs(context)
        return enabled(context) && fingerprint(context) && validWindow(
            p.getInt("boot", -1),
            boot(context),
            p.getLong("verified", -1L),
            SystemClock.elapsedRealtime(),
        )
    }

    fun gate(activity: AppCompatActivity, success: () -> Unit): Dialog? {
        if (authenticated || !enabled(activity)) return null
        return show(activity, LockAction.UNLOCK, done = success)
    }

    fun configure(activity: AppCompatActivity, privateMode: Boolean, pattern: String = "") {
        show(activity, if (privateMode) LockAction.RECOVERY else LockAction.SET, pattern)
    }

    fun show(
        activity: AppCompatActivity,
        action: LockAction,
        pattern: String = "",
        done: () -> Unit = {},
    ): Dialog {
        val unlock = action == LockAction.UNLOCK
        val key = if (action == LockAction.RECOVERY) RECOVERY else PIN
        val p = prefs(activity)
        val current = if (p.contains(key)) {
            LockKind.entries.find { it.name == p.getString("$key.kind", null) } ?: LockKind.PASSWORD
        } else {
            null
        }
        val dialog = ComponentDialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.setCancelable(!unlock)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(observer)
        dialog.setOnDismissListener { activity.lifecycle.removeObserver(observer) }
        fun complete() {
            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return
            if (action != LockAction.RECOVERY) {
                authenticated = enabled(activity)
                if (authenticated) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                revision.intValue++
            } else {
                android.widget.Toast.makeText(activity, "Tab sequence saved", android.widget.Toast.LENGTH_SHORT).show()
            }
            taps = ""
            dialog.dismiss()
            done()
        }
        val view = ComposeView(activity)
        dialog.setContentView(view)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        view.setComposeContent {
            LockPanel(
                action = action,
                existing = current,
                activity = activity,
                pinLength = p.getInt("$key.pinLength", 0),
                cancel = { if (unlock) activity.finishAffinity() else dialog.dismiss() },
                scanSuccess = {
                    val started = androidx.lifecycle.Lifecycle.State.STARTED
                    if (unlock && canScan(activity) && activity.lifecycle.currentState.isAtLeast(started)) complete()
                },
                submit = { old, kind, value ->
                    if (SystemClock.elapsedRealtime() < waitUntil) {
                        "Please wait a moment."
                    } else {
                        val update = withContext(Dispatchers.Default) {
                            runCatching {
                                if (current != null && !verify(activity, key, old)) return@runCatching null
                                val edit = p.edit()
                                when (action) {
                                    LockAction.UNLOCK -> {
                                        if (current == LockKind.PIN) edit.putInt("$key.pinLength", old.length)
                                        edit.putLong("verified", SystemClock.elapsedRealtime())
                                        edit.putInt("boot", boot(activity))
                                    }
                                    LockAction.DISABLE, LockAction.DEVICE -> {
                                        edit.remove(PIN).remove("$PIN.salt").remove("$PIN.kind")
                                        edit.remove("verified").remove("boot").remove("finger")
                                        edit.remove("$key.pinLength")
                                    }
                                    LockAction.FINGERPRINT -> {
                                        edit.putBoolean("finger", !fingerprint(activity))
                                        edit.remove("verified").remove("boot")
                                    }
                                    LockAction.SET, LockAction.RECOVERY -> {
                                        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                                        val encoded = android.util.Base64.encodeToString(
                                            salt,
                                            android.util.Base64.NO_WRAP,
                                        )
                                        edit.putString("$key.salt", encoded)
                                        edit.putString("$key.kind", kind.name)
                                        edit.putInt("$key.pinLength", if (kind == LockKind.PIN) value.length else 0)
                                        edit.putString(key, VaultCrypto.token(key, derive(value, salt)))
                                        if (key == RECOVERY) {
                                            require(pattern.matches(Regex("[1-5]{4,16}")))
                                            edit.putString(PATTERN, VaultCrypto.token(PATTERN, pattern.toByteArray()))
                                            edit.putInt("length", pattern.length)
                                        } else {
                                            edit.remove("verified").remove("boot")
                                        }
                                    }
                                }
                                edit
                            }.getOrNull()
                        }
                        if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) {
                            null
                        } else if (update != null && (action != LockAction.DEVICE || DeviceLock.supported(activity))) {
                            // Keep the old gate until the new one is active. Never commit a dismissed dialog.
                            val device = activity.appGraph.securityPreferences.useAuthenticator
                            if (action == LockAction.DEVICE) device.set(true)
                            update.apply()
                            if (action == LockAction.SET || action == LockAction.DISABLE) device.set(false)
                            complete()
                            null
                        } else {
                            waitUntil = SystemClock.elapsedRealtime() + 2000L
                            "Could not verify or save. Try again."
                        }
                    }
                },
            )
        }
        dialog.show()
        return dialog
    }
}

internal fun validWindow(savedBoot: Int, boot: Int, verified: Long, now: Long): Boolean =
    savedBoot >= 0 && savedBoot == boot && verified >= 0L && now >= verified &&
        now - verified < 86_400_000L
