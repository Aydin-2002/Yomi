package app.yomi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import okio.Buffer
import tachiyomi.core.common.util.system.ImageUtil

@Composable
internal fun PrivateReader(library: PrivateLibrary, book: PrivateBook, url: String, back: () -> Unit) {
    val chapter = remember(book.id, url) { book.manga.chapters.single { it.url == url } }
    val local = remember { book.pages[url] }
    val prefs = LocalContext.current.appGraph.readerPreferences
    val mode = remember {
        val flags = book.manga.viewer_flags ?: book.manga.viewer
        val override = flags and ReadingMode.MASK
        ReadingMode.fromPreference(if (override == 0) prefs.defaultReadingMode.get() else override)
    }
    val strip = mode == ReadingMode.WEBTOON || mode == ReadingMode.CONTINUOUS_VERTICAL
    var pages by remember { mutableStateOf<List<Page>?>(null) }
    var error by remember { mutableStateOf(false) }
    var bars by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var failedSave by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        if (local == null) {
            error = false
            try {
                pages = withContext(Dispatchers.IO) { library.pageList(book, chapter) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            }
        }
    }
    val count = local?.size ?: pages?.size ?: 0
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (error) {
            Button(onClick = { retry++ }) { Text("Retry chapter") }
        } else if (count == 0) {
            CircularProgressIndicator()
        } else {
            val start = remember { chapter.lastPageRead.coerceIn(0L, count.toLong() - 1).toInt() }
            val list = rememberLazyListState(start)
            val pager = rememberPagerState(initialPage = start) { count }
            val current by remember {
                derivedStateOf {
                    if (!strip) {
                        pager.settledPage
                    } else if (!list.canScrollForward &&
                        list.layoutInfo.visibleItemsInfo.lastOrNull()?.index == count - 1
                    ) {
                        count - 1
                    } else {
                        list.firstVisibleItemIndex
                    }
                }
            }
            val loaded = remember { androidx.compose.runtime.mutableStateMapOf<Int, Boolean>() }
            LaunchedEffect(current, loaded[current]) {
                val index = current
                if (loaded[index] != true) return@LaunchedEffect
                delay(100)
                try {
                    withContext(Dispatchers.IO) {
                        library.edit { old ->
                            val saved = old.books.single { it.id == book.id }.manga.chapters.single { it.url == url }
                            saved.lastPageRead = index.toLong()
                            if (index == count - 1) saved.read = true
                            old
                        }
                    }
                    failedSave = false
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failedSave = true
                }
            }
            val page: @Composable (Int) -> Unit = { index ->
                PrivatePage(
                    strip,
                    prefs.doubleTapAnimSpeed.get(),
                    load = {
                        local?.let { library.local(it[index]) }
                            ?: library.fetch(book, checkNotNull(pages)[index])
                    },
                    ready = { loaded[index] = true },
                    toggle = { bars = !bars },
                )
            }
            when {
                strip -> LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(if (mode == ReadingMode.WEBTOON) 0.dp else 8.dp),
                ) { items(count) { page(it) } }
                mode == ReadingMode.VERTICAL -> VerticalPager(state = pager) { page(it) }
                else -> HorizontalPager(state = pager, reverseLayout = mode == ReadingMode.RIGHT_TO_LEFT) { page(it) }
            }
            if (bars || failedSave) {
                Text(
                    if (failedSave) "Progress could not be saved" else "${current + 1} / $count",
                    Modifier.align(Alignment.BottomCenter).background(Color.Black).padding(10.dp),
                    color = Color.White,
                )
            }
        }
        if (bars || error || count == 0) {
            Surface(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = back) { Icon(MaterialSymbols.AutoMirroredRounded.ArrowBack, "Back") }
                    Text(chapter.name, maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun PrivatePage(
    strip: Boolean,
    duration: Int,
    load: suspend () -> ByteArray,
    ready: () -> Unit,
    toggle: () -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    key(retry) {
        var data by remember { mutableStateOf<Buffer?>(null) }
        var error by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                data = withContext(Dispatchers.IO) { Buffer().write(load()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            }
        }
        val source = data
        val size = if (strip) Modifier.fillMaxWidth().heightIn(min = 120.dp) else Modifier.fillMaxSize()
        if (error || source == null) {
            Box(size, contentAlignment = Alignment.Center) {
                if (error) Button(onClick = { retry++ }) { Text("Retry page") } else CircularProgressIndicator()
            }
        } else {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { context ->
                    ReaderPageImageView(context, isWebtoon = strip).apply {
                        onViewClicked = toggle
                        onImageLoaded = ready
                        onImageLoadError = { error = true }
                        val config = ReaderPageImageView.Config(zoomDuration = duration)
                        val fit = SubsamplingScaleImageView.SCALE_TYPE_FIT_WIDTH
                        setImage(
                            source,
                            ImageUtil.isAnimatedAndSupported(source),
                            if (strip) config.copy(minimumScaleType = fit) else config,
                        )
                    }
                },
                modifier = size,
                onRelease = { it.recycle() },
            )
        }
    }
}
