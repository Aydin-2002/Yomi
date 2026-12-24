package app.yomi

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

internal object Fingerprints {
    private const val METHODS = BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(METHODS) == BiometricManager.BIOMETRIC_SUCCESS

    // Never allow a device credential in place of the separate Yomi secret.
    fun listen(activity: FragmentActivity, success: () -> Unit, hint: (String) -> Unit): () -> Unit {
        var active = true
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (active && result.authenticationType == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC) {
                    success()
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (active) hint("Use your Yomi lock or retry biometrics.")
            }
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Yomi")
            .setAllowedAuthenticators(METHODS)
            .setNegativeButtonText("Use Yomi lock")
            .setConfirmationRequired(false)
            .build()
        prompt.authenticate(info)
        return {
            active = false
            prompt.cancelAuthentication()
        }
    }
}
