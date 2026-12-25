// Modified for Yomi.
package app.yomi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.extension.util.ExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import mihon.app.di.appGraph
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal fun Context.online(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return false
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ==
        true
}

class BatchService : Service() {
    private val store by lazy { HealthStore.get(this) }
    private val manager by lazy { appGraph.extensionManager }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val domains = ConcurrentHashMap<String, Mutex>()
    private var work: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(CHANNEL, "Extension tasks", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun notification(b: Batch): Notification {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        val pending = intent?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mihon)
            .setContentTitle(if (b.mode == Mode.INSTALL) "Yomi • Installing" else "Yomi • Health Checker")
            .setContentText(if (b.paused) "Paused" else "${b.done} / ${b.total} • ${b.message}")
            .setContentIntent(pending).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(b.total, b.done, b.total == 0).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isCompleted == false) return START_NOT_STICKY
        val mode = Mode.valueOf(intent.getStringExtra("mode") ?: Mode.NEW.name)
        store.batch.value = Batch(busy = true, mode = mode, message = "Preparing")
        startForeground(ID, notification(store.batch.value))
        wakeLock = getSystemService(PowerManager::class.java)?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Yomi:ExtensionBatch",
        )?.apply { acquire(60 * 60 * 1000L) }
        work = scope.launch(start = CoroutineStart.LAZY) {
            val monitor = launch {
                while (isActive) {
                    if (!online()) {
                        store.batch.update { it.copy(offline = true, message = "Internet connection lost") }
                        this@BatchService.work?.cancel()
                        break
                    }
                    getSystemService(NotificationManager::class.java)?.notify(ID, notification(store.batch.value))
                    delay(1000)
                }
            }
            try {
                checkpoint()
                if (mode == Mode.INSTALL) {
                    install(intent.getIntExtra("limit", Int.MAX_VALUE))
                } else {
                    val selected = intent.getStringArrayListExtra("selected")?.toSet().orEmpty()
                    scan(mode, intent.getStringExtra("id"), intent.getBooleanExtra("remove", false), selected)
                }
                store.batch.update {
                    it.copy(
                        finished = true,
                        message = if (it.total ==
                            0
                        ) {
                            "Nothing eligible"
                        } else {
                            "Completed"
                        },
                    )
                }
            } catch (_: CancellationException) {
                store.batch.update { if (it.offline) it else it.copy(message = "Stopped • progress saved") }
            } catch (e: Exception) {
                store.batch.update { it.copy(message = "Task stopped • ${e.javaClass.simpleName}") }
            } finally {
                monitor.cancel()
                store.batch.update { it.copy(busy = false, paused = false, running = emptyMap()) }
                stopSelfResult(startId)
            }
        }
        work?.start()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        work?.cancel()
        stopSelf()
    }
    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun checkpoint() {
        currentCoroutineContext().ensureActive()
        val state = store.batch.first { !it.paused || it.offline || !it.busy }
        if (!state.busy) throw CancellationException()
        if (state.offline || !online()) {
            store.batch.update { it.copy(offline = true, message = "Internet connection lost") }
            throw CancellationException()
        }
    }

    private suspend fun install(limit: Int) {
        val installed = (manager.getLoadedExtensions() + manager.getNotLoadedExtensions()).map { it.pkgName }.toSet()
        val prefs = appGraph.sourcePreferences
        val languages = prefs.enabledLanguages.get()
        val warnings = prefs.enabledContentWarnings.get()
        val queue = appGraph.extensionStoreRepository.fetchExtensions()
            .filter {
                it.pkgName !in installed && it.contentWarning in warnings &&
                    it.sources.any { s -> s.lang in languages }
            }
            .groupBy { it.pkgName }.values.mapNotNull { options ->
                // Never choose between unrelated signing keys on behalf of the user.
                if (options.distinctBy { it.store.signingKey }.size > 1) null else options.maxBy { it.versionCode }
            }.filterNot(store::excluded).sortedBy { it.name.lowercase() }.take(limit)
        store.batch.update { it.copy(total = queue.size) }
        for (ext in queue) {
            checkpoint()
            store.batch.update { it.copy(message = ext.name) }
            val success = withTimeoutOrNull(120_000L) {
                manager.installBatchItem(ext).first { it.isCompleted() } == InstallStep.Installed
            } == true
            checkpoint()
            store.batch.update { b ->
                b.copy(
                    done = b.done + 1,
                    failedInstalls = if (success) b.failedInstalls else b.failedInstalls + ext.name,
                )
            }
        }
    }

    private suspend fun scan(
        mode: Mode,
        id: String?,
        remove: Boolean,
        selected: Set<String>,
    ) = coroutineScope {
        store.started()
        val prefs = appGraph.sourcePreferences
        val languages = prefs.enabledLanguages.get()
        val disabled = prefs.disabledSources.get()
        val queue = manager.getLoadedExtensions().filter { ext ->
            ext.pkgName !in store.locked.value && when (mode) {
                Mode.ONE -> ext.pkgName == id
                Mode.SELECTED -> ext.pkgName in selected
                Mode.NEW -> store.read(ext).status.let { it == Status.WAITING || it == Status.SKIP }
                Mode.FAILED -> store.read(ext).status == Status.FAIL
                Mode.CF -> store.read(ext).status == Status.CLOUDFLARE
                else -> true
            } && ext.sources.any { it.lang in languages && it.id.toString() !in disabled }
        }.sortedBy { it.name.lowercase() }
        val config = store.settings
        val names = queue.associate { it.pkgName to it.name }
        val run = store.history.begin(mode, queue.size)
        store.batch.update { it.copy(total = queue.size, queue = names) }
        val next = AtomicInteger()
        repeat(config.parallel.coerceIn(1, 5)) {
            launch {
                while (true) {
                    checkpoint()
                    val ext = queue.getOrNull(next.getAndIncrement()) ?: break
                    val key = ext.pkgName
                    val sources = active(ext)
                    val checks = mutableListOf<Check>()
                    for (source in sources) {
                        if (key in store.locked.value) break
                        if (source !is HttpSource) {
                            checks += Check(Status.SKIP, "No HTTP reader")
                            continue
                        }
                        val host = runCatching { Uri.parse(source.baseUrl).host?.lowercase() }.getOrNull() ?: "unknown"
                        val check = domains.computeIfAbsent(host) { Mutex() }.withLock {
                            if (key in store.locked.value) return@withLock Check(Status.SKIP, "Locked")
                            Probe(source, config, this@BatchService, ::checkpoint) { progress ->
                                store.batch.update {
                                    it.copy(
                                        message = ext.name,
                                        running =
                                        it.running + (key to progress),
                                    )
                                }
                            }.run()
                        }
                        checks += check
                        if (check.status == Status.PASS) break
                    }
                    checkpoint()
                    val verdict = checks.firstOrNull { it.status == Status.PASS }
                        ?: checks.firstOrNull { it.status == Status.CLOUDFLARE }
                        ?: checks.firstOrNull { it.status == Status.SKIP }
                        ?: checks.lastOrNull() ?: Check(Status.SKIP, "Locked or disabled")
                    val current = manager.getLoadedExtension(key)
                    var result = verdict.copy(trace = checks.joinToString("\n") { it.trace })
                    if (current == null || current.versionCode != ext.versionCode ||
                        current.signatures != ext.signatures ||
                        active(ext).map { it.id } != sources.map { it.id } || key in store.locked.value
                    ) {
                        result = Check(Status.SKIP, "Changed during check")
                    } else {
                        if (result.status == Status.FAIL) {
                            checkpoint()
                            result = when {
                                mode == Mode.ONE -> result.kept("Single check")
                                mode == Mode.SELECTED -> result.kept("Selected check")
                                !remove -> result.kept("Auto-remove off")
                                checks.isEmpty() || checks.size != sources.size ||
                                    checks.any { it.status != Status.FAIL || it.attempt < 3 } ->
                                    result.kept("Incomplete checks")
                                else -> removeIfSafe(ext, result)
                            }
                        }
                        if (key !in store.locked.value || result.status == Status.REMOVED) store.record(ext, result)
                    }
                    store.history.append(run, key, ext.name, result)
                    store.batch.update {
                        it.copy(
                            done = it.done + 1,
                            running = it.running - key,
                            results = it.results + (key to result.status),
                        )
                    }
                }
            }
        }
    }

    private fun Check.kept(reason: String) = copy(detail = "$detail • Kept: $reason")

    private fun removeIfSafe(ext: Extension.Loaded, result: Check): Check = synchronized(store) {
        val key = ext.pkgName
        if (ext.isShared || isPackageInstalled(key)) return result.kept("Shared install")
        if (key in store.locked.value) return result.kept("Locked")
        if (!store.batch.value.busy || store.batch.value.paused || !online()) return result.kept("Interrupted")
        if (ExtensionLoader.removeCheckedPrivate(this, ext)) {
            ExtensionInstallReceiver.notifyRemoved(this, key)
            result.copy(status = Status.REMOVED)
        } else {
            result.kept("Package changed or delete failed")
        }
    }

    companion object {
        const val CHANNEL = "yomi.tasks"
        const val ID = 7561
        internal fun start(
            context: Context,
            mode: Mode,
            remove: Boolean = false,
            id: String? = null,
            limit: Int = Int.MAX_VALUE,
            selected: Set<String> = emptySet(),
        ) {
            val store = HealthStore.get(context)
            if (store.batch.value.busy) return
            store.batch.value = Batch(busy = true, mode = mode, message = "Preparing")
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, BatchService::class.java)
                        .putExtra(
                            "mode",
                            mode.name,
                        ).putExtra("remove", remove).putExtra("id", id).putExtra("limit", limit)
                        .putStringArrayListExtra("selected", ArrayList(selected)),
                )
            } catch (_: Exception) {
                store.batch.value = Batch(message = "Unable to start • open Yomi and retry")
            }
        }
        fun stop(context: Context) {
            HealthStore.get(context).batch.update {
                it.copy(busy = false, paused = false, message = "Stopped • progress saved")
            }
            context.stopService(Intent(context, BatchService::class.java))
        }
    }
}
