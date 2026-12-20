package app.yomi

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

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

    fun gate(activity: AppCompatActivity, success: () -> Unit): Dialog? {
        if (authenticated || !enabled(activity)) return null
        return prompt(activity, privateMode = false, unlocking = true) {
            authenticated = true
            success()
        }
    }

    fun configure(activity: AppCompatActivity, privateMode: Boolean, pattern: String = "") {
        prompt(activity, privateMode, false, pattern) {
            if (privateMode) {
                android.widget.Toast.makeText(activity, "Tab sequence saved", android.widget.Toast.LENGTH_SHORT).show()
            }
            if (!privateMode) {
                authenticated = enabled(activity)
                if (authenticated) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            taps = ""
        }
    }

    private fun prompt(
        activity: AppCompatActivity,
        privateMode: Boolean,
        unlocking: Boolean,
        pattern: String = "",
        success: () -> Unit,
    ): Dialog {
        val key = if (privateMode) RECOVERY else PIN
        val existing = prefs(activity).contains(key)
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.setCancelable(!unlocking)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.rgb(20, 20, 22)))
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(48, 48, 48, 48)
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        fun label(message: String) = TextView(activity).apply {
            text = message
            setTextColor(Color.WHITE)
            panel.addView(this)
        }
        fun field(title: String) = EditText(activity).apply {
            hint = title
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            isSaveEnabled = false
            panel.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        label(if (privateMode) "Private library" else "Yomi app lock")
        val current = if (existing) {
            field(
                if (privateMode) "Current recovery password" else "Current PIN or password",
            )
        } else {
            null
        }
        val next = if (unlocking) {
            null
        } else {
            field(
                if (privateMode) "New recovery password (8+ characters)" else "New PIN or password (6+ characters)",
            )
        }
        val repeat = if (unlocking) null else field("Confirm new password")
        if (privateMode) label("Keep your recovery password safe. It is required to change your tab sequence.")
        if (!unlocking && existing && !privateMode) label("Leave both new fields empty to remove the app lock.")
        val status = label("")
        fun button(title: String, action: Button.() -> Unit) {
            val button = Button(activity).apply { text = title }
            button.setOnClickListener { button.action() }
            panel.addView(button)
        }
        button(if (unlocking) "Unlock" else "Save") {
            val old = current?.text?.toString().orEmpty()
            val password = next?.text?.toString().orEmpty()
            val removing = !privateMode && existing && password.isEmpty()
            if (!unlocking && (
                    password != repeat?.text.toString() ||
                        (!removing && password.trim().length < (if (privateMode) 8 else 6)) ||
                        (privateMode && !pattern.matches(Regex("[1-5]{4,16}")))
                    )
            ) {
                status.text = "Check password length, confirmation and tab sequence."
                return@button
            }
            if (android.os.SystemClock.elapsedRealtime() < waitUntil) {
                status.text = "Please wait a moment."
                return@button
            }
            isEnabled = false
            status.text = "Checking…"
            activity.lifecycleScope.launch {
                val ok = runCatching {
                    withContext(Dispatchers.Default) {
                        if (existing && !verify(activity, key, old)) return@withContext false
                        if (unlocking) return@withContext true
                        val edit = prefs(activity).edit()
                        if (removing) {
                            edit.remove(key).remove("$key.salt")
                        } else {
                            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                            edit.putString(
                                "$key.salt",
                                android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP),
                            )
                            edit.putString(key, VaultCrypto.token(key, derive(password, salt)))
                            if (privateMode) {
                                edit.putString(PATTERN, VaultCrypto.token(PATTERN, pattern.toByteArray()))
                                edit.putInt("length", pattern.length)
                            }
                        }
                        edit.commit()
                    }
                }.getOrDefault(false)
                if (!dialog.isShowing || activity.isFinishing) return@launch
                if (ok) {
                    dialog.dismiss()
                    success()
                } else {
                    waitUntil = android.os.SystemClock.elapsedRealtime() + 2000L
                    current?.text?.clear()
                    status.text = "Could not verify or save. Try again."
                    isEnabled = true
                }
            }
        }
        button(if (unlocking) "Exit" else "Cancel") {
            if (unlocking) activity.finishAffinity() else dialog.dismiss()
        }
        dialog.setContentView(android.widget.ScrollView(activity).apply { addView(panel) })
        val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(observer)
        dialog.setOnDismissListener { activity.lifecycle.removeObserver(observer) }
        dialog.show()
        return dialog
    }
}
