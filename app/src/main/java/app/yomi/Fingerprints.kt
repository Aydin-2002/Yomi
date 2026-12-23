@file:Suppress("DEPRECATION")

package app.yomi

import android.content.Context
import android.os.CancellationSignal
import androidx.core.hardware.fingerprint.FingerprintManagerCompat

// Generic biometric prompts may also accept a face. Keep the password path available on every device.
internal object Fingerprints {
    fun available(context: Context): Boolean = runCatching {
        val sensor = FingerprintManagerCompat.from(context)
        sensor.isHardwareDetected && sensor.hasEnrolledFingerprints()
    }.getOrDefault(false)

    fun listen(context: Context, success: () -> Unit, hint: (String) -> Unit): () -> Unit {
        val signal = CancellationSignal()
        val callback = object : FingerprintManagerCompat.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: FingerprintManagerCompat.AuthenticationResult) {
                if (!signal.isCanceled) success()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (!signal.isCanceled) hint("Fingerprint unavailable. Use your lock instead.")
            }

            override fun onAuthenticationFailed() {
                if (!signal.isCanceled) hint("Fingerprint not recognized. Try again.")
            }
        }
        try {
            FingerprintManagerCompat.from(context).authenticate(null, 0, signal, callback, null)
        } catch (_: Exception) {
            hint("Fingerprint unavailable. Use your lock instead.")
        }
        return { signal.cancel() }
    }
}
