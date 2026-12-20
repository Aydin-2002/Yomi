package app.yomi

import android.content.Context
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A read-only sample: no Reader activity, local chapter cache, library sync or history writes. */
internal class Probe(
    private val source: HttpSource,
    private val settings: Settings,
    private val context: Context,
    private val checkpoint: suspend () -> Unit,
    private val report: (Check) -> Unit,
) {
    private val trace = mutableListOf<String>()
    private var step = "Catalog"
    private var attempt = 0

    private fun result(status: Status, message: String) =
        Check(status, message, attempt, source.id, trace.joinToString("\n"))

    private suspend fun <T : Any> stage(label: String, seconds: Int = settings.stage, block: suspend () -> T): T {
        checkpoint()
        step = label
        report(result(Status.RUNNING, label))
        val value = withTimeoutOrNull(seconds * 1000L) { block() } ?: throw IOException("Timed out")
        trace += "$label • OK"
        return value
    }

    private fun Exception.problem(): String {
        val chain = generateSequence<Throwable>(this) { it.cause }.take(8).toList()
        val message = chain.joinToString(" ") { it.message.orEmpty() }
        val http = chain.filterIsInstance<HttpException>().firstOrNull()?.code
        return when {
            chain.any { it is eu.kanade.tachiyomi.network.interceptor.CloudflareBypassException } ||
                message.contains("cloudflare", true) -> "Cloudflare"
            http == 429 || message.contains("HTTP error 429") -> "Rate limited"
            http == 401 ||
                Regex(
                    "login required|log in to|sign in to|authentication required|payment required|subscription required",
                    RegexOption.IGNORE_CASE,
                ).containsMatchIn(message) || http == 402 -> "Login or payment required"
            chain.any { it is javax.net.ssl.SSLHandshakeException || it is java.security.cert.CertificateException } ||
                message.contains("chain validation failed", true) -> "TLS certificate error"
            http != null -> "HTTP $http"
            this is SampleError -> this.message.orEmpty()
            this is java.net.SocketTimeoutException || message.contains("Timed out") -> "Timeout"
            this is java.net.UnknownHostException -> "Host unavailable"
            else -> "Load error"
        }
    }

    suspend fun run(): Check {
        var failure = "No readable sample"
        var cloudflare = false
        for (number in 1..3) {
            attempt = number
            trace += "Attempt $attempt • ${source.lang}"
            try {
                val titles = try {
                    stage("Popular") { source.getPopularManga(1).mangas.ifEmpty { throw SampleError("Empty catalog") } }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val issue = e.problem()
                    if (issue == "Cloudflare") cloudflare = true
                    if (!source.supportsLatest || issue == "Rate limited") throw e
                    trace += "Popular • $issue"
                    stage("Latest") { source.getLatestUpdates(1).mangas.ifEmpty { throw SampleError("Empty catalog") } }
                }
                val manga = titles[(attempt - 1).mod(titles.size)]
                val update = stage("Details & chapters") {
                    source.getMangaUpdate(manga, emptyList(), true, true).also {
                        if (it.manga.title.isBlank() && manga.title.isBlank()) throw SampleError("No manga details")
                        if (it.chapters.isEmpty()) throw SampleError("No chapters")
                    }
                }
                val early = update.chapters.filter {
                    it.chapter_number in 1f..10f ||
                        Regex("""(?i)^(?:ch(?:apter)?\.?\s*)?0*(?:10|[1-9])\b""").containsMatchIn(it.name)
                }.ifEmpty { update.chapters.takeLast(10) }
                val chapter = early[(attempt - 1).mod(early.size)]
                val page = stage("Pages") {
                    source.getPageList(chapter).firstOrNull() ?: throw SampleError("No pages")
                }
                stage("Image", settings.image) { decode(page) }
                return result(Status.PASS, "Image decoded")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                checkpoint()
                if (e is UnsupportedImage) return result(Status.SKIP, "Image too large")
                val reason = e.problem()
                failure = "$step • $reason"
                trace += failure
                if (reason == "Cloudflare") return result(Status.CLOUDFLARE, failure)
                if (reason == "Rate limited") {
                    report(result(Status.RUNNING, "Rate limited • cooling down"))
                    delay(30_000)
                    return result(Status.SKIP, failure)
                }
                if (attempt < 3) {
                    report(result(Status.RUNNING, "$failure • retrying"))
                    delay(settings.delay * 1000L)
                }
            }
        }
        return if (cloudflare) {
            result(Status.CLOUDFLARE, "Cloudflare")
        } else {
            result(Status.FAIL, failure)
        }
    }

    private suspend fun decode(page: Page) {
        if (page.imageUrl.isNullOrBlank()) page.imageUrl = source.getImageUrl(page)
        if (page.imageUrl.isNullOrBlank()) throw SampleError("Missing image URL")
        val file = File.createTempFile("yomi-page-", ".tmp", context.cacheDir)
        try {
            source.getImage(page).use { response ->
                if (response.header("cf-mitigated") == "challenge") throw SampleError("Cloudflare")
                runInterruptible {
                    val stream = response.body.source()
                    stream.timeout().deadline(settings.image.toLong(), TimeUnit.SECONDS)
                    file.outputStream().use { out ->
                        val buffer = ByteArray(32768)
                        var size = 0L
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            size += count
                            if (size > 64L * 1024 * 1024) throw UnsupportedImage()
                            out.write(buffer, 0, count)
                        }
                    }
                }
            }
            file.source().buffer().use { data ->
                val request = ImageRequest.Builder(context).data(data)
                    .size(1200, 1600)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .build()
                val decoded = context.imageLoader.execute(request)
                if (decoded !is SuccessResult || decoded.image.width < 2 || decoded.image.height < 2) {
                    throw SampleError("Cannot decode image")
                }
            }
        } finally {
            file.delete()
        }
    }
    private class SampleError(message: String) : IOException(message)
    private class UnsupportedImage : IOException()
}
