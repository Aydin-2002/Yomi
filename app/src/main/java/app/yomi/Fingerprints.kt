@file:Suppress("DEPRECATION")

package app.yomi

import android.content.Context
import android.hardware.fingerprint.FingerprintManager
import android.os.CancellationSignal

// Generic biometric prompts may also accept a face. Keep the password path available on every device.
internal object Fingerprints {
    fun available(context: Context): Boolean = runCatching {
        val sensor = context.getSystemService(FingerprintManager::class.java)
        sensor != null && sensor.isHardwareDetected && sensor.hasEnrolledFingerprints()
    }.getOrDefault(false)

    fun listen(context: Context, success: () -> Unit, hint: (String) -> Unit): () -> Unit {
        val signal = CancellationSignal()
        val callback = object : FingerprintManager.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult?) {
                if (!signal.isCanceled && result != null) success()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                if (!signal.isCanceled) hint("Fingerprint unavailable. Use your lock instead.")
            }

            override fun onAuthenticationFailed() {
                if (!signal.isCanceled) hint("Fingerprint not recognized. Try again.")
            }
        }
        try {
            checkNotNull(context.getSystemService(FingerprintManager::class.java))
                .authenticate(null, signal, 0, callback, null)
        } catch (_: Exception) {
            hint("Fingerprint unavailable. Use your lock instead.")
        }
        return { signal.cancel() }
    }
}
