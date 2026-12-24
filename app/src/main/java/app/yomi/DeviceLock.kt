package app.yomi

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal object DeviceLock {
    fun biometrics(context: Context) =
        context.getSharedPreferences("yomi.access", Context.MODE_PRIVATE).getBoolean("deviceBio", true)

    fun setBiometrics(context: Context, enabled: Boolean) {
        context.getSharedPreferences("yomi.access", Context.MODE_PRIVATE)
            .edit().putBoolean("deviceBio", enabled).apply()
        Access.revision.intValue++
    }

    fun supported(context: Context) =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    // Request just the system credential. Fingerprint is handled separately, never via a face-capable prompt.
    @Suppress("DEPRECATION")
    suspend fun confirm(activity: FragmentActivity): Boolean {
        if (!supported(activity) || activity.isFinishing || activity.isDestroyed) return false
        AuthenticatorUtil.isAuthenticating = true
        try {
            return suspendCancellableCoroutine { continuation ->
                fun finish(ok: Boolean) {
                    if (continuation.isActive) continuation.resume(ok)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val callback = object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            val credential = BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL
                            finish(result.authenticationType == credential)
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            finish(false)
                        }
                    }
                    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
                    val info = BiometricPrompt.PromptInfo.Builder()
                        .setTitle("Confirm device screen lock")
                        .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                        .build()
                    continuation.invokeOnCancellation { activity.runOnUiThread { prompt.cancelAuthentication() } }
                    prompt.authenticate(info)
                } else {
                    val intent = activity.getSystemService(KeyguardManager::class.java)
                        ?.createConfirmDeviceCredentialIntent("Yomi", null)
                    if (intent == null) {
                        finish(false)
                        return@suspendCancellableCoroutine
                    }
                    val key = "yomi-device-" + java.util.UUID.randomUUID()
                    lateinit var launcher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>
                    launcher = activity.activityResultRegistry.register(
                        key,
                        ActivityResultContracts.StartActivityForResult(),
                    ) { result ->
                        launcher.unregister()
                        finish(result.resultCode == Activity.RESULT_OK)
                    }
                    continuation.invokeOnCancellation { activity.runOnUiThread { launcher.unregister() } }
                    try {
                        launcher.launch(intent)
                    } catch (_: RuntimeException) {
                        launcher.unregister()
                        finish(false)
                    }
                }
            }
        } catch (_: IllegalStateException) {
            return false
        } finally {
            AuthenticatorUtil.isAuthenticating = false
        }
    }
}
