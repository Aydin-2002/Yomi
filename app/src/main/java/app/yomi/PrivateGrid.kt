11:20:10.240 [main] INFO com.pinterest.ktlint.cli.internal.KtlintCommandLine -- Enable default patterns [**/*.kt, **/*.kts]
package app.yomi

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.presentation.library.components.DownloadsBadge
import eu.kanade.presentation.library.components.LanguageBadge
import eu.kanade.presentation.library.components.MangaComfortableGridItemContent
import eu.kanade.presentation.library.components.MangaCompactGridItem
import eu.kanade.presentation.library.components.MangaCompactGridItemContent
import eu.kanade.presentation.library.components.MangaListItemContent
import eu.kanade.presentation.library.components.UnreadBadge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.CollectionsBookmark
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.presentation.core.components.Badge
import tachiyomi.presentation.core.components.material.PullRefresh

internal data class PublicShelf(val books: List<LibraryManga>, val categories: List<Category>)

@Composable
internal fun PrivateCover(library: PrivateLibrary, book: PrivateBook, modifier: Modifier) {
    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, book.id, book.manga.source) {
        value = withContext(Dispatchers.IO) {
            try {
                val data = library.cover(book)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
                options.inSampleSize = 1
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 768) {
                    options.inSampleSize *= 2
                }
                options.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
    Box(
        modifier.aspectRatio(2f / 3).clip(MaterialTheme.shapes.extraSmall)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image == null) {
            Icon(MaterialSymbols.Rounded.CollectionsBookmark, null)
        } else {
            Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun PrivateLibraryItem(
    library: PrivateLibrary,
    book: PrivateBook,
    options: PrivateOptions,
    selected: Boolean,
    picking: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onResume: () -> Unit,
) {
    val unread = remember(book.manga.chapters) { book.manga.chapters.count { !it.read }.toLong() }
    val overlays = options.overlays
    val resume = onResume.takeIf {
        !picking && book.pending == null && unread > 0 && "Continue reading button" in overlays
    }
    val cover: @Composable (Modifier) -> Unit = { modifier ->
        // Keep private covers out of the ordinary image loader and its disk cache.
        PrivateCover(library, book, if (options.mode == 3) modifier.size(40.dp) else modifier)
    }
    val counters: @Composable RowScope.() -> Unit = {
        when {
            book.pending != null -> Badge(text = "Retry move")
            book.failed -> Badge(text = "Update failed")
            else -> {
                if ("Downloaded chapters" in overlays) DownloadsBadge(book.pages.size)
                if ("Unread chapters" in overlays) UnreadBadge(unread)
            }
        }
    }
    val language: @Composable RowScope.() -> Unit = {
        LanguageBadge(
            isLocal = book.manga.source == 0L && "Local source" in overlays,
            sourceLanguage = if ("Language" in overlays) book.language else "",
        )
    }
    when (options.mode) {
        1 -> MangaComfortableGridItemContent(
            cover = cover,
            title = book.manga.title,
            onClick = onClick,
            onLongClick = onLongClick,
            isSelected = selected,
            coverBadgeStart = counters,
            coverBadgeEnd = language,
            onClickContinueReading = resume,
        )
        3 -> MangaListItemContent(
            cover = cover,
            title = book.manga.title,
            onClick = onClick,
            onLongClick = onLongClick,
            isSelected = selected,
            badge = {
                counters()
                language()
            },
            onClickContinueReading = resume,
        )
        else -> MangaCompactGridItemContent(
            cover = cover,
            title = book.manga.title.takeIf { options.mode == 0 },
            onClick = onClick,
            onLongClick = onLongClick,
            isSelected = selected,
            coverBadgeStart = counters,
            coverBadgeEnd = language,
            onClickContinueReading = resume,
        )
    }
}

@Composable
internal fun PrivateGrid(
    library: PrivateLibrary,
    shelf: Shelf,
    public: PublicShelf?,
    group: String?,
    choose: (String?) -> Unit,
    selection: Set<String>,
    toggle: (String) -> Unit,
    open: (String) -> Unit,
    resume: (PrivateBook) -> Unit,
    refresh: () -> Unit,
    updating: Boolean,
    options: PrivateOptions,
    selectAll: (Set<String>) -> Unit,
) {
    var category by remember(public) { mutableStateOf<Long?>(null) }
    val activeGroup = shelf.category(group)
    val books = remember(shelf, activeGroup, options.query, options.filters, options.sort, options.reverse) {
        shelf.visible(activeGroup, options)
    }
    val regular = remember(public, category) {
        val id = category
        public?.books.orEmpty().filter {
            id == null || id in it.categories || (id == 0L && it.categories.isEmpty())
        }
    }
    if (public != null ||
        "Show category tabs" in options.overlays
    ) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            @Composable
            fun tab(name: String, active: Boolean, click: () -> Unit) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(onClick = click) {
                        val colors = MaterialTheme.colorScheme
                        Text(
                            if (public == null &&
                                "Show number of items" !in options.overlays
                            ) {
                                name.substringBeforeLast(" (")
                            } else {
                                name
                            },
                            color = if (active) colors.primary else colors.onSurface,
                        )
                    }
                    if (active) HorizontalDivider(Modifier.width(48.dp), 3.dp, MaterialTheme.colorScheme.primary)
                }
            }
            if (public != null) {
                tab("All", category == null) { category = null }
                public.categories.forEach { item ->
                    tab(if (item.isSystemCategory) "Default" else item.name, category == item.id) { category = item.id }
                }
            } else {
                val counts = remember(shelf.books) {
                    val countsByGroup = mutableMapOf<String?, Int>()
                    for (book in shelf.books) {
                        if (book.archived) continue
                        if (book.groups.isEmpty()) countsByGroup[null] = (countsByGroup[null] ?: 0) + 1
                        for (group in book.groups) countsByGroup[group] = (countsByGroup[group] ?: 0) + 1
                    }
                    countsByGroup
                }
                val defaults = counts[null] ?: 0
                if (defaults > 0) tab("Default ($defaults)", activeGroup == null) { choose(null) }
                shelf.groups.forEach { item ->
                    tab("$item (${counts[item] ?: 0})", activeGroup == item) { choose(item) }
                }
            }
        }
    }
    val count = if (public == null) books.size else regular.size
    if (public == null) PrivateControls(options)
    if (selection.isNotEmpty()) {
        val ids = if (public == null) books.map { it.id }.toSet() else regular.map { it.id.toString() }.toSet()
        Row {
            TextButton(onClick = { selectAll(selection + ids) }) { Text("Select all") }
            TextButton(onClick = { selectAll((selection - ids) + (ids - selection)) }) { Text("Invert") }
        }
    }
    PullRefresh(
        refreshing = updating,
        enabled = public == null && selection.isEmpty() && !updating,
        onRefresh = refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        key(group, category, public != null) {
            LazyVerticalGrid(
                columns = if (public != null || options.columns == 0) {
                    GridCells.Adaptive(104.dp)
                } else {
                    GridCells.Fixed(if (options.mode == 3) 1 else options.columns)
                },
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridVerticalSpacer),
                horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
            ) {
                items(count, key = { if (public == null) books[it].id else regular[it].id.toString() }) { i ->
                    if (public != null) {
                        val manga = regular[i].manga
                        val id = manga.id.toString()
                        MangaCompactGridItem(
                            title = manga.title,
                            isSelected = id in selection,
                            coverData = MangaCover(
                                mangaId = manga.id,
                                sourceId = manga.source,
                                isMangaFavorite = true,
                                url = manga.thumbnailUrl,
                                lastModified = manga.coverLastModified,
                            ),
                            coverAlpha = 1f,
                            coverBadgeStart = {},
                            onClick = { toggle(id) },
                            onLongClick = { toggle(id) },
                        )
                    } else {
                        val book = books[i]
                        PrivateLibraryItem(
                            library = library,
                            book = book,
                            options = options,
                            selected = book.id in selection,
                            picking = selection.isNotEmpty(),
                            onClick = { if (selection.isEmpty()) open(book.id) else toggle(book.id) },
                            onLongClick = { toggle(book.id) },
                            onResume = { resume(book) },
                        )
                    }
                }
            }
        }
        if (count == 0) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No titles here") }
    }
}
