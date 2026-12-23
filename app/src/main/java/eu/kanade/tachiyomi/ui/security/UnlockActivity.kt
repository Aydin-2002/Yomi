package eu.kanade.tachiyomi.ui.security

import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import app.yomi.DeviceLock
import app.yomi.Fingerprints
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegate
import kotlinx.coroutines.launch

class UnlockActivity : BaseActivity() {
    private var started = false
    private var prompt: AlertDialog? = null
    private var stop: (() -> Unit)? = null

    override fun onPostResume() {
        super.onPostResume()
        if (started) return
        started = true
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!Fingerprints.available(this)) {
            credential()
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Unlock Yomi")
            .setMessage("Touch the fingerprint sensor or use your device screen lock.")
            .setPositiveButton("Use screen lock") { _, _ ->
                stop?.invoke()
                credential()
            }
            .setNegativeButton("Exit") { _, _ -> finishAffinity() }
            .setOnCancelListener { finishAffinity() }
            .show()
        prompt = dialog
        stop = Fingerprints.listen(
            this,
            success = {
                if (dialog.isShowing && dialog.window?.decorView?.hasWindowFocus() == true) {
                    dialog.dismiss()
                    unlock()
                }
            },
            hint = { dialog.setMessage(it) },
        )
    }

    private fun credential() {
        lifecycleScope.launch {
            if (DeviceLock.confirm(this@UnlockActivity)) unlock() else finishAffinity()
        }
    }

    private fun unlock() {
        SecureActivityDelegate.unlock()
        finish()
    }

    override fun onStop() {
        stop?.invoke()
        if (prompt?.isShowing == true) {
            prompt?.dismiss()
            started = false
        }
        super.onStop()
    }
}
