package eu.kanade.tachiyomi.extension.util

import android.content.Context
import eu.kanade.tachiyomi.extension.model.Extension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.repository.MangaRepository
import java.util.concurrent.atomic.AtomicInteger

// This index only affects scheduling. Never use it to authorize or resolve an extension.
internal class ExtensionStartup(private val context: Context) {
    private val index by lazy { context.getSharedPreferences("yomi.source_packages", Context.MODE_PRIVATE) }

    suspend fun priorities(repository: MangaRepository): Set<String> {
        return try {
            val packages = index.all
            if (packages.isEmpty()) return emptySet()
            repository.getFavoriteSourceIds().mapNotNullTo(hashSetOf()) { packages[it.toString()] as? String }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun rememberPackages(extensions: Collection<Extension.Loaded>) {
        val packages = buildMap {
            for (extension in extensions) {
                for (source in extension.sources) put(source.id.toString(), extension.pkgName)
            }
        }
        val previous = index.all
        if (previous == packages) return
        val edit = index.edit()
        for (key in previous.keys) {
            if (key !in packages) edit.remove(key)
        }
        for ((key, name) in packages) {
            if (previous[key] != name) edit.putString(key, name)
        }
        edit.apply()
    }
}

// Limit both running and suspended loads. Preserve the discovery order for duplicate source IDs.
internal suspend fun <T, R : Any> loadInPriorityOrder(
    items: List<T>,
    parallelism: Int,
    priority: (T) -> Boolean,
    load: suspend (T) -> R,
): List<R> {
    require(parallelism > 0)
    if (items.isEmpty()) return emptyList()
    val (first, rest) = items.indices.partition { priority(items[it]) }
    val order = first + rest
    val next = AtomicInteger()
    val results = MutableList<R?>(items.size) { null }
    coroutineScope {
        repeat(minOf(parallelism, items.size)) {
            launch {
                while (true) {
                    ensureActive()
                    val index = order.getOrNull(next.getAndIncrement()) ?: break
                    results[index] = load(items[index])
                }
            }
        }
    }
    return results.requireNoNulls()
}
