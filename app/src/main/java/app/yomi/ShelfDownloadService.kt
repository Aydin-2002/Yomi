package app.yomi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationCompat
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import mihon.app.di.appGraph

class ShelfDownloadService : Service() {
    private val scope = MainScope()
    private var running = false
    private var lastStart = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val queue = PrivateQueue.get(this)
        val channel = "yomi.background.files"
        try {
            getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
                NotificationChannel(channel, "Background transfers", NotificationManager.IMPORTANCE_LOW),
            )
            val notice = NotificationCompat.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_mihon)
                .setContentTitle("Yomi")
                .setContentText("Download queue active")
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOngoing(true).setOnlyAlertOnce(true).build()
            startForeground(7562, notice)
        } catch (_: Exception) {
            queue.failed = queue.failed + queue.tasks
            queue.tasks = emptyList()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            scope.launch {
                snapshotFlow { queue.tasks.firstOrNull() }.collectLatest { task ->
                    if (task == null) {
                        if (queue.tasks.isEmpty()) stopSelfResult(lastStart)
                    } else {
                        queue.process(applicationContext.appGraph.privateLibrary, task)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }
    override fun onDestroy() {
        scope.cancel()
        val queue = PrivateQueue.get(this)
        if (queue.tasks.isNotEmpty()) {
            queue.failed = queue.failed + queue.tasks
            queue.tasks = emptyList()
        }
        super.onDestroy()
    }
}
