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
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

internal fun validSequence(value: String): Boolean {
    if (value.length != 5) return false
    var mask = 0
    for (tab in value) {
        if (tab !in '1'..'5') return false
        mask = mask or (1 shl (tab - '1'))
    }
    return mask == 31
}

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

    fun resetRequired(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean("privateV2", false)) {
            val previous =
                p.contains(PATTERN) || p.contains(RECOVERY) ||
                    java.io.File(context.noBackupFilesDir, "private-v1/index").exists()
            p.edit().remove(PATTERN).remove("length").remove(RECOVERY)
                .remove("$RECOVERY.kind").remove("$RECOVERY.salt").remove("$RECOVERY.pinLength")
                .putBoolean("reEnroll", previous).putBoolean("privateV2", true).apply()
        }
        return p.getBoolean("reEnroll", false)
    }

    fun tap(context: Context, index: Int): Boolean {
        if (resetRequired(context)) return false
        val store = prefs(context)
        val token = store.getString(PATTERN, null) ?: return false
        if (enabled(context) && !authenticated) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastTap > 10000) taps = ""
        lastTap = now
        val length = store.getInt("length", 0)
        if (length != 5) return false
        taps = (taps + index).takeLast(length)
        if (!validSequence(taps)) return false
        val match = runCatching { VaultCrypto.matches(PATTERN, token, taps.toByteArray()) }.getOrDefault(false)
        if (match) taps = ""
        return match
    }

    private fun derive(value: String, salt: ByteArray): ByteArray {
        val chars = value.toCharArray()
        val spec = PBEKeySpec(chars, salt, 600_000, 256)
        chars.fill('\u0000')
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
        val derived = derive(value, salt)
        return try {
            VaultCrypto.matches(key, token, derived)
        } finally {
            derived.fill(0)
        }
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
        val initial = p.getString(key, null)
        val pinLength = p.getInt("$key.pinLength", 0)
        val current = if (initial != null) {
            LockKind.entries.find { it.name == p.getString("$key.kind", null) } ?: LockKind.PASSWORD
        } else {
            null
        }
        if (current != null) {
            activity.lifecycleScope.launch(Dispatchers.IO) {
                runCatching { VaultCrypto.prepareAccess() }
            }
        }
        val dialog = ComponentDialog(activity, android.R.style.Theme_Material_NoActionBar)
        if (unlock) dialog.window?.setWindowAnimations(0)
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
                if (!unlock) revision.intValue++
            } else {
                android.widget.Toast.makeText(
                    activity,
                    "Private library access enabled",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
            taps = ""
            dialog.dismiss()
            done()
        }
        var verified = current == null
        fun checkInput(input: String) = runCatching { verify(activity, key, input) }.getOrNull()
        fun verificationError(ok: Boolean?): String? {
            if (ok != true) {
                waitUntil = SystemClock.elapsedRealtime() + 2000L
                return if (ok == false) "Incorrect ${current?.label}. Try again." else "Verification failed. Try again."
            }
            return null
        }
        val view = ComposeView(activity)
        dialog.setContentView(view)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        view.setComposeContent {
            LockPanel(
                action = action,
                existing = current,
                activity = activity,
                pinLength = pinLength,
                cancel = { if (unlock) activity.finishAffinity() else dialog.dismiss() },
                scanSuccess = {
                    val started = androidx.lifecycle.Lifecycle.State.STARTED
                    if (unlock && canScan(activity) && activity.lifecycle.currentState.isAtLeast(started)) complete()
                },
                verifyCurrent = { input ->
                    if (SystemClock.elapsedRealtime() < waitUntil) {
                        "Please wait a moment."
                    } else {
                        val ok = withContext(Dispatchers.Default) { checkInput(input) }
                        verificationError(ok).also { verified = it == null }
                    }
                },
                submit = submit@{ old, kind, value ->
                    if (SystemClock.elapsedRealtime() < waitUntil) {
                        "Please wait a moment."
                    } else {
                        val needsCheck = !verified || unlock
                        val saveLength = unlock && current == LockKind.PIN && pinLength != old.length
                        val recordWindow = unlock && fingerprint(activity)
                        var ok: Boolean? = true
                        val update = withContext(Dispatchers.Default) {
                            if (needsCheck) {
                                ok = checkInput(old)
                                if (ok != true) return@withContext null
                            }
                            runCatching {
                                if (p.getString(key, null) != initial) return@runCatching null
                                val edit = p.edit()
                                when (action) {
                                    LockAction.UNLOCK -> {
                                        if (saveLength) edit.putInt("$key.pinLength", old.length)
                                        if (recordWindow) {
                                            edit.putLong("verified", SystemClock.elapsedRealtime())
                                            edit.putInt("boot", boot(activity))
                                        }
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
                                            require(validSequence(pattern))
                                            edit.putBoolean("reEnroll", false)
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
                        verificationError(ok)?.let { return@submit it }
                        if (SystemClock.elapsedRealtime() < waitUntil) return@submit "Please wait a moment."
                        if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) {
                            null
                        } else if (update != null && p.getString(key, null) == initial &&
                            (action != LockAction.DEVICE || DeviceLock.supported(activity))
                        ) {
                            // Keep the old gate until the new one is active. Never commit a dismissed dialog.
                            if (action == LockAction.DEVICE) {
                                activity.appGraph.securityPreferences.useAuthenticator.set(true)
                            }
                            if (!unlock || recordWindow || saveLength) update.apply()
                            if (action == LockAction.SET || action == LockAction.DISABLE) {
                                activity.appGraph.securityPreferences.useAuthenticator.set(false)
                            }
                            complete()
                            null
                        } else {
                            waitUntil = SystemClock.elapsedRealtime() + 2000L
                            "Could not update lock settings. Reopen and try again."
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
