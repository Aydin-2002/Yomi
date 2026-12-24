// Modified for Yomi.
package app.yomi

import android.content.Context
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mihon.app.di.appGraph
import org.json.JSONObject

internal enum class Status(val label: String) {
    WAITING("Waiting"),
    RUNNING("Checking"),
    PASS("Pass"),
    FAIL("Failed"),
    CLOUDFLARE("Cloudflare"),
    SKIP("Skipped"),
    REMOVED("Removed"),
}

internal data class Check(
    val status: Status = Status.WAITING,
    val detail: String = "",
    val attempt: Int = 0,
    val source: Long? = null,
    val trace: String = "",
)

internal enum class Mode(val label: String) {
    ALL("Check all"),
    NEW("Check unchecked"),
    FAILED("Recheck failed"),
    CF("Recheck Cloudflare"),
    ONE("Retry"),
    SELECTED("Check selected"),
    INSTALL("Install all"),
}

internal data class Settings(
    val parallel: Int = 3,
    val stage: Int = 15,
    val image: Int = 30,
    val delay: Int = 5,
)

internal data class Batch(
    val busy: Boolean = false,
    val paused: Boolean = false,
    val mode: Mode = Mode.ALL,
    val total: Int = 0,
    val done: Int = 0,
    val message: String = "",
    val offline: Boolean = false,
    val finished: Boolean = false,
    val running: Map<String, Check> = emptyMap(),
    val queue: Map<String, String> = emptyMap(),
    val results: Map<String, Status> = emptyMap(),
    val failedInstalls: List<String> = emptyList(),
)

internal fun Context.active(ext: Extension.Loaded): List<Source> {
    val prefs = appGraph.sourcePreferences
    val enabled = prefs.enabledLanguages.get()
    val disabled = prefs.disabledSources.get()
    return ext.sources.filter { it.lang in enabled && it.id.toString() !in disabled }
        .distinctBy { it.id }
        .sortedBy {
            when (it.lang) {
                "all" -> 0
                "en" -> 1
                else -> 2
            }
        }
}

// Persist final results only. Interrupted checks never become failed checks.
internal class HealthStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("yomi.health.v1", Context.MODE_PRIVATE)
    val history = CheckHistory(context)
    val revision = MutableStateFlow(0L)
    val batch = MutableStateFlow(Batch())
    val locked = MutableStateFlow(prefs.getStringSet("locks", emptySet()).orEmpty().toSet())
    val hasRun get() = prefs.getBoolean("started", false)
    val settings get() = Settings(
        prefs.getInt("parallel", 3),
        prefs.getInt("stage", 15),
        prefs.getInt("image", 30),
        prefs.getInt("delay", 5),
    )

    fun configure(s: Settings) {
        prefs.edit().putInt("parallel", s.parallel).putInt("stage", s.stage)
            .putInt("image", s.image).putInt("delay", s.delay).apply()
    }

    @Synchronized fun toggle(id: String) {
        val old = locked.value
        val next = if (id in old) old - id else old + id
        prefs.edit().putStringSet("locks", next).apply()
        locked.value = next
    }

    fun started() = prefs.edit().putBoolean("started", true).apply()

    fun excluded(ext: Extension.Available): Boolean =
        prefs.getLong("removed.${ext.pkgName}.${ext.store.signingKey}", -1) >= ext.versionCode

    private fun key(ext: Extension.Installed) = "check.${ext.pkgName}"
    private fun stamp(ext: Extension.Installed) = "${ext.versionCode}:${ext.signatures.sorted().joinToString()}"

    private data class Cached(val version: Long, val signatures: List<String>, val result: Check)

    private val cache = mutableMapOf<String, Cached>()

    @Synchronized fun read(ext: Extension.Installed): Check {
        val cached = cache[ext.pkgName]
        if (cached != null && cached.version == ext.versionCode && cached.signatures == ext.signatures) {
            return cached.result
        }
        return readFromDisk(ext).also { cache[ext.pkgName] = Cached(ext.versionCode, ext.signatures, it) }
    }

    private fun readFromDisk(ext: Extension.Installed): Check {
        val json = prefs.getString(key(ext), null) ?: return Check()
        return runCatching {
            val obj = JSONObject(json)
            if (obj.getString("stamp") != stamp(ext)) return Check()
            Check(
                Status.valueOf(obj.getString("status")),
                obj.getString("detail"),
                obj.getInt("attempt"),
                obj.optString("source").toLongOrNull(),
                obj.optString("trace"),
            )
        }.getOrDefault(Check())
    }

    fun removed(): Map<String, String> = prefs.all.entries.filter { it.key.startsWith("gone.") }
        .associate { it.key.removePrefix("gone.") to it.value.toString() }

    fun record(ext: Extension.Installed, check: Check) {
        val edit = prefs.edit()
        if (check.status == Status.REMOVED) {
            for (sign in ext.signatures) edit.putLong("removed.${ext.pkgName}.$sign", ext.versionCode)
            edit.putString("gone.${ext.pkgName}", ext.name).remove(key(ext))
        } else {
            val json = JSONObject().put("stamp", stamp(ext)).put("status", check.status.name)
                .put("detail", check.detail).put("attempt", check.attempt)
                .put("source", check.source?.toString()).put("trace", check.trace)
            edit.putString(key(ext), json.toString()).remove("gone.${ext.pkgName}")
        }
        kotlin.check(edit.commit()) { "Could not save result" }
        synchronized(this) {
            if (check.status == Status.REMOVED) {
                cache.remove(ext.pkgName)
            } else {
                cache[ext.pkgName] = Cached(ext.versionCode, ext.signatures, check)
            }
        }
        revision.update { it + 1 }
    }

    companion object {
        @Volatile private var instance: HealthStore? = null
        fun get(context: Context): HealthStore = instance ?: synchronized(this) {
            instance ?: HealthStore(context.applicationContext).also { instance = it }
        }
    }
}
