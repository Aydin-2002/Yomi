package app.yomi

import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.MangaBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.isRunning
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import mihon.core.common.extensions.toByteArray
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

@Serializable
internal data class PrivateBook(
    val id: String,
    val manga: BackupManga,
    val originalCategories: List<BackupCategory>,
    val groups: Set<String> = emptySet(),
    val pages: Map<String, List<String>> = emptyMap(),
    val customCover: String? = null,
    val pending: Long? = null,
    val failed: Boolean = false,
    val cover: String? = null,
    val archived: Boolean = false,
)

@Serializable
internal data class Shelf(
    val groups: List<String> = emptyList(),
    val books: List<PrivateBook> = emptyList(),
) {
    fun replace(book: PrivateBook) = copy(books = books.filterNot { it.id == book.id } + book)
}

@Inject
class PrivateLibrary(
    private val context: Context,
    private val repository: MangaRepository,
    private val creator: MangaBackupCreator,
    private val categories: CategoriesBackupCreator,
    private val restorer: MangaRestorer,
    private val downloads: DownloadManager,
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val covers: CoverCache,
    private val sources: SourceManager,
) {
    private val dir = File(context.noBackupFilesDir, "private-v1")
    private val index = File(dir, "index")
    private val json = Json { ignoreUnknownKeys = true }

    internal suspend fun load(): Shelf = writer.withLock {
        val shelf = read()
        val live = shelf.books.flatMap {
            it.pages.values.flatten() + listOfNotNull(it.customCover, it.cover)
        }.toHashSet()
        if (index.isFile) dir.listFiles()?.filter { it.name.length == 36 && it.name !in live }?.forEach { it.delete() }
        shelf
    }

    internal suspend fun snapshot(): Shelf = writer.withLock { read() }

    private fun read(): Shelf {
        if (!index.exists() && !File(dir, "index.bak").exists()) return Shelf()
        return json.decodeFromString<Shelf>(VaultCrypto.read(index).decodeToString())
    }

    private fun save(shelf: Shelf) {
        check(dir.isDirectory || dir.mkdirs())
        val data = json.encodeToString(shelf).toByteArray()
        VaultCrypto.write(index, data)
        check(VaultCrypto.read(index).contentEquals(data))
    }

    internal suspend fun edit(change: suspend (Shelf) -> Shelf): Shelf = writer.withLock {
        val updated = change(read())
        save(updated)
        updated
    }

    private suspend fun source(id: Long) = sources.get(id) as? HttpSource ?: error("Source unavailable")

    private fun store(data: ByteArray): String {
        check(dir.isDirectory || dir.mkdirs())
        val file = File(dir, UUID.randomUUID().toString())
        VaultCrypto.write(file, data)
        check(VaultCrypto.read(file).contentEquals(data))
        return file.name
    }

    private fun InputStream.pageBytes(): ByteArray {
        val buffer = ByteArray(32768)
        val output = ByteArrayOutputStream()
        while (true) {
            val size = read(buffer)
            if (size < 0) break
            require(output.size() + size <= 32 * 1024 * 1024)
            output.write(buffer, 0, size)
        }
        check(output.size() > 0)
        return output.toByteArray()
    }

    private fun importPages(folder: UniFile, expected: List<String>? = null): List<String> {
        val pages = mutableListOf<Pair<String, String>>()
        fun add(name: String, input: InputStream) {
            if (name.equals("ComicInfo.xml", true) || name == ".nomedia") return
            check(name.substringAfterLast('.').lowercase() in imageTypes)
            val bytes = input.pageBytes()
            pages.add(name to if (expected == null) store(bytes) else digest(bytes))
        }
        if (folder.isFile) {
            check(folder.name.orEmpty().endsWith(".cbz", true))
            ZipInputStream(folder.openInputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) add(entry.name, zip)
                    zip.closeEntry()
                }
            }
        } else {
            for (file in checkNotNull(folder.listFiles())) {
                check(file.isFile)
                file.openInputStream().use { add(checkNotNull(file.name), it) }
            }
        }
        check(pages.isNotEmpty())
        val sorted = pages.sortedBy { it.first }.map { it.second }
        if (expected != null) check(expected.map { digest(local(it)) } == sorted)
        return sorted
    }

    private fun digest(bytes: ByteArray): String = android.util.Base64.encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes),
        android.util.Base64.NO_WRAP,
    )

    internal suspend fun hide(manga: Manga): Shelf = writer.withLock {
        val shelf = read()
        require(manga.favorite && shelf.books.none { it.manga.url == manga.url && it.manga.source == manga.source })
        val source = source(manga.source)
        checkIdle(manga)
        val backup = creator(listOf(manga), BackupOptions()).single()
        val folder = provider.findMangaDir(manga.title, source) // Only recognized chapter entries are eligible.
        val entries = if (folder != null) {
            checkNotNull(folder.listFiles()).filterNot { it.name == ".nomedia" }
        } else {
            emptyList()
        }
        check(entries.isNotEmpty() || downloads.getDownloadCount(manga) == 0)
        val pages = mutableMapOf<String, List<String>>()
        for (entry in entries) {
            currentCoroutineContext().ensureActive()
            val chapter = backup.chapters.single {
                entry.name in provider.getValidChapterDirNames(it.name, it.scanlator, it.url)
            }
            check(chapter.url !in pages)
            pages[chapter.url] = importPages(entry)
        }
        val cover = covers.getCustomCoverFile(manga.id).takeIf {
            it.isFile
        }?.inputStream()?.use { store(it.pageBytes()) }
        val book = PrivateBook(
            UUID.randomUUID().toString(),
            backup,
            categories(),
            pages = pages,
            customCover = cover,
            cover = if (cover == null) {
                covers.getCoverFile(manga.thumbnailUrl)?.takeIf { it.isFile }?.inputStream()?.use {
                    store(it.pageBytes())
                }
            } else {
                null
            },
            pending = manga.id,
        )
        checkIdle(manga)
        val staged = shelf.replace(book)
        save(staged)
        finishMove(staged, book, manga)
    }

    private suspend fun checkIdle(manga: Manga) {
        check(!context.workManager.isRunning("LibraryUpdate"))
        check(!context.workManager.isRunning("BackupCreator"))
        check(!context.workManager.isRunning("BackupCreator:manual"))
        check(!eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker.isRunning(context.workManager))
        check(downloads.queueState.value.none { it.manga.id == manga.id })
        check(repository.getMangaById(manga.id) == manga)
        val name = provider.getMangaDirName(manga.title)
        check(
            repository.getFavorites().none {
                it.id != manga.id && it.source == manga.source && provider.getMangaDirName(it.title) == name
            },
        )
    }

    internal suspend fun retryMove(id: String): Shelf = writer.withLock {
        val shelf = read()
        val book = shelf.books.single { it.id == id && it.pending != null }
        val manga = repository.getMangaByUrlAndSourceId(book.manga.url, book.manga.source)
        if (manga == null) {
            return@withLock shelf.replace(book.copy(pending = null)).also(::save)
        }
        check(manga.id == book.pending && manga.title == book.manga.title)
        finishMove(shelf, book, manga)
    }

    private suspend fun finishMove(shelf: Shelf, book: PrivateBook, manga: Manga): Shelf {
        checkIdle(manga)
        val source = source(manga.source)
        val current = creator(listOf(manga), BackupOptions()).single()
        check(json.encodeToString(current) == json.encodeToString(book.manga))
        val root = provider.findMangaDir(manga.title, source)
        if (root != null) {
            for (entry in checkNotNull(root.listFiles())) {
                if (entry.name != ".nomedia") {
                    val chapter = book.manga.chapters.single {
                        entry.name in provider.getValidChapterDirNames(it.name, it.scanlator, it.url)
                    }
                    importPages(entry, checkNotNull(book.pages[chapter.url]))
                }
                check(entry.delete())
            }
            check(checkNotNull(root.listFiles()).isEmpty() && root.delete())
        }
        checkIdle(manga)
        cache.removeManga(manga)
        covers.deleteFromCache(manga, deleteCustomCover = true)
        check(!covers.getCustomCoverFile(manga.id).exists())
        check(covers.getCoverFile(manga.thumbnailUrl)?.exists() != true)
        val notifications = checkNotNull(context.getSystemService(android.app.NotificationManager::class.java))
        val summary = eu.kanade.tachiyomi.data.notification.Notifications.ID_NEW_CHAPTERS
        val notices = notifications.activeNotifications
        val hasChild = notices.any { it.id == manga.id.hashCode() }
        notices.filter { notice ->
            val extras = notice.notification.extras
            val prefix = manga.title.take(12)
            val named = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.contains(prefix) == true ||
                extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.contains(prefix) == true
            notice.id == manga.id.hashCode() || (notice.id == summary && (hasChild || named))
        }.forEach { notifications.cancel(it.tag, it.id) }
        repository.removeTransferredFavorite(manga)
        check(repository.getMangaByUrlAndSourceId(manga.url, manga.source) == null)
        return shelf.replace(book.copy(pending = null)).also(::save)
    }

    internal suspend fun restore(id: String): Shelf = writer.withLock {
        val shelf = read()
        val book = shelf.books.single { it.id == id }
        val manga = book.manga
        val source = source(manga.source)
        val folderName = provider.getMangaDirName(manga.title)
        check(
            repository.getFavorites().none {
                it.source == manga.source && it.url != manga.url && provider.getMangaDirName(it.title) == folderName
            },
        )
        for ((url, pages) in book.pages) {
            val chapter = manga.chapters.single { it.url == url }
            val root = provider.getMangaDir(manga.title, source).getOrThrow()
            val name = provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
            val folder = root.findFile(name) ?: checkNotNull(root.createDirectory(name))
            pages.forEachIndexed { index, key ->
                currentCoroutineContext().ensureActive()
                val data = VaultCrypto.read(File(dir, key))
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, options)
                val ext = options.outMimeType?.substringAfter('/')?.takeIf { it in imageTypes } ?: "jpg"
                val filename = (index + 1).toString().padStart(6, '0') + "." + ext
                val dest = folder.findFile(filename) ?: checkNotNull(folder.createFile(filename)).also {
                    it.openOutputStream().use { out -> out.write(data) }
                }
                check(dest.openInputStream().use { it.pageBytes() }.contentEquals(data))
            }
        }
        restorer.restore(listOf(manga), book.originalCategories)
        val restored = checkNotNull(repository.getMangaByUrlAndSourceId(manga.url, manga.source))
        check(restored.favorite)
        book.customCover?.let { covers.setCustomCoverToCache(restored, local(it).inputStream()) }
        cache.invalidateCache()
        val confirmed = creator(listOf(restored), BackupOptions()).single().chapters.associateBy { it.url }
        check(
            manga.chapters.all { chapter ->
                val saved = confirmed[chapter.url]
                saved != null && (!chapter.read || saved.read) &&
                    (saved.read || saved.lastPageRead >= chapter.lastPageRead)
            },
        )
        val updated = shelf.copy(books = shelf.books.filterNot { it.id == id })
        save(updated)
        (book.pages.values.flatten() + listOfNotNull(book.customCover, book.cover)).forEach { File(dir, it).delete() }
        updated
    }

    internal suspend fun refresh(book: PrivateBook, target: Pair<Long, SManga>? = null): PrivateBook {
        val manga = book.manga
        val id = target?.first ?: manga.source
        val item = target?.second ?: manga.getMangaImpl().toSManga()
        val result = source(id).getMangaUpdate(item, emptyList(), true, true)
        val old = manga.chapters.associateBy { it.url }
        val progressByNumber = if (target == null) {
            emptyMap()
        } else {
            manga.chapters.filter { it.chapterNumber >= 0 }.groupBy { it.chapterNumber }
        }
        val entries = result.chapters.distinctBy { it.url }.mapIndexed { i, chapter ->
            val same = if (target == null) {
                old[chapter.url]
            } else {
                progressByNumber[chapter.chapter_number]?.singleOrNull()
            }
            BackupChapter(
                url = chapter.url, name = chapter.name, scanlator = chapter.scanlator,
                read = same?.read == true, bookmark = same?.bookmark == true,
                lastPageRead = same?.lastPageRead ?: 0L, dateFetch = same?.dateFetch ?: System.currentTimeMillis(),
                dateUpload = chapter.date_upload, chapterNumber = chapter.chapter_number,
                sourceOrder = i.toLong(), memo = chapter.memo.toByteArray(),
            )
        }
        require(entries.isNotEmpty())
        val chaptersByNumber = if (target == null) emptyMap() else entries.groupBy { it.chapterNumber }
        val downloadsByUrl = if (target == null) {
            book.pages
        } else {
            book.pages.mapKeys { (url, _) ->
                val previous = old.getValue(url)
                require(previous.chapterNumber >= 0)
                check(progressByNumber[previous.chapterNumber]?.size == 1)
                chaptersByNumber.getValue(previous.chapterNumber).single().url
            }
        }
        check(downloadsByUrl.size == book.pages.size)
        if (target != null) {
            manga.source = id
            manga.url = item.url
            manga.title = item.title
            manga.thumbnailUrl = result.manga.thumbnail_url
            manga.history = manga.history.mapNotNull { history ->
                val number = old[history.url]?.chapterNumber ?: return@mapNotNull null
                val replacement = chaptersByNumber[number]?.singleOrNull() ?: return@mapNotNull null
                history.copy(url = replacement.url)
            }
        }
        manga.memo = result.manga.memo.toByteArray()
        val retained = if (target == null) {
            old.filterValues { it.url in book.pages || it.read || it.bookmark || it.lastPageRead > 0 }
        } else {
            emptyMap()
        }
        val urls = entries.mapTo(hashSetOf()) { it.url }
        manga.chapters = entries + retained.filterKeys { it !in urls }.values
        return book.copy(
            failed = false,
            pages = downloadsByUrl,
            cover = if (target == null) book.cover else null,
        )
    }

    internal suspend fun pageList(book: PrivateBook, chapter: BackupChapter): List<Page> =
        source(book.manga.source).getPageList(chapter.toChapterImpl().toSChapter()).also { check(it.isNotEmpty()) }

    internal suspend fun fetch(book: PrivateBook, page: Page): ByteArray {
        val source = source(book.manga.source)
        if (page.imageUrl.isNullOrBlank()) page.imageUrl = source.getImageUrl(page)
        return source.getImage(page).use { response ->
            check(response.isSuccessful)
            response.body.byteStream().pageBytes()
        }
    }

    internal fun local(key: String) = VaultCrypto.read(File(dir, key))

    internal suspend fun ordinary() = repository.getLibraryManga()

    internal suspend fun cover(book: PrivateBook): ByteArray {
        (book.customCover ?: book.cover)?.let { return local(it) }
        val host = source(book.manga.source)
        val request = okhttp3.Request.Builder()
            .url(checkNotNull(book.manga.thumbnailUrl))
            .headers(host.headers)
            .cacheControl(okhttp3.CacheControl.Builder().noStore().build())
            .build()
        return host.client.newCall(request).execute().use {
            check(it.isSuccessful)
            it.body.byteStream().pageBytes()
        }
    }

    internal suspend fun download(
        book: PrivateBook,
        chapter: BackupChapter,
        progress: suspend (Int) -> Unit,
    ): Shelf {
        require(chapter.url !in book.pages)
        val pages = pageList(book, chapter)
        val keys = pages.mapIndexed { index, page ->
            progress(index * 100 / pages.size)
            currentCoroutineContext().ensureActive()
            store(fetch(book, page))
        }
        currentCoroutineContext().ensureActive()
        return edit { shelf ->
            val entry = shelf.books.single { it.id == book.id && !it.archived && it.pending == null }
            check(entry.manga.source == book.manga.source && entry.manga.url == book.manga.url)
            check(entry.manga.chapters.any { it.url == chapter.url })
            shelf.replace(entry.copy(pages = entry.pages + (chapter.url to keys)))
        }
    }

    companion object {
        private val writer = Mutex()
        private val imageTypes = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "heic", "bmp", "jxl")
    }
}
