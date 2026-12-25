11:18:32.008 [main] INFO com.pinterest.ktlint.cli.internal.KtlintCommandLine -- Enable default patterns [**/*.kt, **/*.kts]
package app.yomi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.presentation.reader.appbars.ReaderAppBars
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.DisabledNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.EdgeNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.KindlishNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.LNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.RightAndLeftNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import okio.Buffer
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun PrivateReader(
    library: PrivateLibrary,
    book: PrivateBook,
    url: String,
    back: () -> Unit,
    jump: (String) -> Unit,
) {
    val chapter = remember(book.id, url) { book.manga.chapters.single { it.url == url } }
    val local = remember { book.pages[url] }
    val prefs = LocalContext.current.appGraph.readerPreferences
    val scope = rememberCoroutineScope()
    var flags by remember { mutableIntStateOf(book.manga.viewer_flags ?: book.manga.viewer) }
    var shortcut by remember { mutableIntStateOf(0) }
    var bookmarked by remember { mutableStateOf(chapter.bookmark) }
    var settings by remember { mutableStateOf(false) }
    val defaultMode by prefs.defaultReadingMode.collectAsState()
    val mode = ReadingMode.fromPreference((flags and ReadingMode.MASK).takeIf { it != 0 } ?: defaultMode)
    val showNumber by prefs.showPageNumber.collectAsState()
    val gray by prefs.grayscale.collectAsState()
    val invert by prefs.invertedColors.collectAsState()
    val padding by prefs.webtoonSidePadding.collectAsState()
    val scale by prefs.imageScaleType.collectAsState()
    val zoom by prefs.zoomStart.collectAsState()
    val duration by prefs.doubleTapAnimSpeed.collectAsState()
    val landscape by prefs.landscapeZoom.collectAsState()
    val theme by prefs.readerTheme.collectAsState()
    val ordered = remember(book.id) { book.manga.chapters.sortedBy { it.chapterNumber } }
    val position = remember(ordered, url) { ordered.indexOfFirst { it.url == url } }
    val strip = mode == ReadingMode.WEBTOON || mode == ReadingMode.CONTINUOUS_VERTICAL
    val crop by (if (strip) prefs.cropBordersWebtoon else prefs.cropBorders).collectAsState()
    val config = ReaderPageImageView.Config(
        zoomDuration = duration,
        cropBorders = crop,
        landscapeZoom = !strip && landscape,
        minimumScaleType = if (strip) SubsamplingScaleImageView.SCALE_TYPE_FIT_WIDTH else scale,
        zoomStartPosition = when (zoom) {
            2 -> ReaderPageImageView.ZoomStartPosition.LEFT
            3 -> ReaderPageImageView.ZoomStartPosition.RIGHT
            4 -> ReaderPageImageView.ZoomStartPosition.CENTER
            else -> if (mode == ReadingMode.RIGHT_TO_LEFT) {
                ReaderPageImageView.ZoomStartPosition.RIGHT
            } else {
                ReaderPageImageView.ZoomStartPosition.LEFT
            }
        },
    )
    var pages by remember { mutableStateOf<List<Page>?>(null) }
    var error by remember { mutableStateOf(false) }
    var bars by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var failedSave by remember { mutableStateOf(false) }
    if (settings) {
        PrivateSettings(book, flags, shortcut, prefs, { flags = it }, { settings = false })
    }
    var persisted by remember { mutableIntStateOf(flags) }
    LaunchedEffect(flags) {
        val requested = flags
        if (requested != persisted) {
            try {
                withContext(Dispatchers.IO) {
                    library.edit { old ->
                        old.books.single { it.id == book.id }.manga.viewer_flags = requested
                        old
                    }
                }
                persisted = requested
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failedSave = true
            }
        }
    }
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
    val split by (if (strip) prefs.dualPageSplitWebtoon else prefs.dualPageSplitPaged).collectAsState()
    val reverse by (if (strip) prefs.dualPageInvertWebtoon else prefs.dualPageInvertPaged).collectAsState()
    val rotate by (if (strip) prefs.dualPageRotateToFitWebtoon else prefs.dualPageRotateToFit).collectAsState()
    val flip by (if (strip) prefs.dualPageRotateToFitInvertWebtoon else prefs.dualPageRotateToFitInvert)
        .collectAsState()
    val nav by (if (strip) prefs.navigationModeWebtoon else prefs.navigationModePager).collectAsState()
    val inversion by (if (strip) prefs.webtoonNavInverted else prefs.pagerNavInverted).collectAsState()
    val byVolume by prefs.readWithVolumeKeys.collectAsState()
    val volumeReverse by prefs.readWithVolumeKeysInverted.collectAsState()
    val transition by prefs.pageTransitions.collectAsState()
    val navigator = remember(nav, mode, inversion) {
        when (nav) {
            1 -> LNavigation()
            2 -> KindlishNavigation()
            3 -> EdgeNavigation()
            4 -> RightAndLeftNavigation()
            5 -> DisabledNavigation()
            else -> if (strip || mode == ReadingMode.VERTICAL) LNavigation() else RightAndLeftNavigation()
        }.apply { invertMode = inversion }
    }
    val rawCount = local?.size ?: pages?.size ?: 0
    var wide by remember(split, rotate, mode) { mutableStateOf(emptySet<Int>()) }
    val slices = remember(rawCount, wide) {
        buildList {
            repeat(rawCount) { page ->
                add(page to false)
                if (page in wide) add(page to true)
            }
        }
    }
    val count = slices.size
    val pageKey: (Int) -> Int = remember(slices) {
        { index: Int ->
            val (page, secondHalf) = slices[index]
            page * 2 + if (secondHalf) 1 else 0
        }
    }
    val background = when (theme) {
        0 -> Color.White
        2 -> Color.DarkGray
        else -> Color.Black
    }
    Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
        if (error) {
            Button(onClick = { retry++ }) { Text("Retry chapter") }
        } else if (count == 0) {
            CircularProgressIndicator()
        } else {
            val start = remember { chapter.lastPageRead.coerceIn(0L, count.toLong() - 1).toInt() }
            val list = rememberLazyListState(start)
            val pager = rememberPagerState(initialPage = start) { count }
            var anchor by remember { mutableIntStateOf(start) }
            val current by remember(strip, count) {
                derivedStateOf {
                    if (!strip) {
                        pager.settledPage.coerceIn(0, count - 1)
                    } else if (!list.canScrollForward &&
                        list.layoutInfo.visibleItemsInfo.lastOrNull()?.index == count - 1
                    ) {
                        count - 1
                    } else {
                        list.firstVisibleItemIndex.coerceIn(0, count - 1)
                    }
                }
            }
            LaunchedEffect(strip) {
                val target = anchor.coerceIn(0, count - 1)
                if (strip) list.scrollToItem(target) else pager.scrollToPage(target)
            }
            val loaded = remember { androidx.compose.runtime.mutableStateMapOf<Pair<Int, Boolean>, Boolean>() }
            val slice = slices.getOrNull(current) ?: slices.last()
            LaunchedEffect(slice, loaded[slice], strip) {
                val index = slice.first
                if (loaded[slice] != true) return@LaunchedEffect
                delay(80)
                anchor = current
                try {
                    withContext(Dispatchers.IO) {
                        library.edit { old ->
                            val manga = old.books.single { it.id == book.id }.manga
                            val saved = manga.chapters.single { it.url == url }
                            val history = manga.history.firstOrNull { it.url == url }
                            val now = System.currentTimeMillis()
                            manga.history = manga.history.filterNot { it.url == url } +
                                (history?.copy(lastRead = now) ?: BackupHistory(url, now))
                            saved.lastPageRead = index.toLong()
                            if (current == count - 1) saved.read = true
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
            val focus = remember { FocusRequester() }
            LaunchedEffect(settings) { if (!settings) focus.requestFocus() }
            var point by remember { mutableStateOf(android.graphics.PointF(0.5f, 0.5f)) }
            fun advance(delta: Int) {
                scope.launch {
                    val next = current + delta
                    if (strip) {
                        val distance = list.layoutInfo.viewportSize.height * 0.85f * delta
                        if (list.scrollBy(distance) != 0f) return@launch
                    } else if (next in slices.indices) {
                        if (transition) pager.animateScrollToPage(next) else pager.scrollToPage(next)
                        return@launch
                    }
                    ordered.getOrNull(position + delta)?.let { jump(it.url) }
                }
            }
            val page: @Composable (Int) -> Unit = { display ->
                val pair = slices.getOrNull(display) ?: slices.last()
                val index = pair.first
                key(pair, split, rotate, flip, reverse, mode) {
                    PrivatePage(
                        strip,
                        config,
                        load = {
                            val bytes = local?.let { library.local(it[index]) }
                                ?: library.fetch(book, checkNotNull(pages)[index])
                            val data = Buffer().write(bytes)
                            if ((split || rotate) && ImageUtil.isWideImage(data)) {
                                if (rotate) {
                                    Buffer().apply {
                                        writeAll(ImageUtil.rotateImage(data, if (flip) -90f else 90f))
                                    }
                                } else {
                                    withContext(Dispatchers.Main) { wide = wide + index }
                                    val right = (mode != ReadingMode.LEFT_TO_RIGHT) xor pair.second xor reverse
                                    val side = if (right) ImageUtil.Side.RIGHT else ImageUtil.Side.LEFT
                                    Buffer().apply { writeAll(ImageUtil.splitInHalf(data, side)) }
                                }
                            } else {
                                data
                            }
                        },
                        ready = { loaded[pair] = true },
                        toggle = {
                            val direction = if (mode == ReadingMode.RIGHT_TO_LEFT) -1 else 1
                            when (navigator.getAction(point)) {
                                NavigationRegion.MENU -> bars = !bars
                                NavigationRegion.NEXT -> advance(1)
                                NavigationRegion.PREV -> advance(-1)
                                NavigationRegion.LEFT -> advance(-direction)
                                NavigationRegion.RIGHT -> advance(direction)
                            }
                        },
                    )
                }
            }
            val paint = remember(gray, invert) {
                val matrix = android.graphics.ColorMatrix()
                if (gray) matrix.setSaturation(0f)
                if (invert) {
                    matrix.postConcat(
                        android.graphics.ColorMatrix(
                            floatArrayOf(
                                -1f, 0f, 0f, 0f, 255f,
                                0f, -1f, 0f, 0f, 255f,
                                0f, 0f, -1f, 0f, 255f,
                                0f, 0f, 0f, 1f, 0f,
                            ),
                        ),
                    )
                }
                android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(matrix) }
            }
            Box(
                Modifier.fillMaxWidth(if (strip) 1f - padding.coerceIn(0, 25) / 50f else 1f)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { key ->
                        val event = key.nativeKeyEvent
                        val step = when (event.keyCode) {
                            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> 1
                            android.view.KeyEvent.KEYCODE_VOLUME_UP -> -1
                            else -> 0
                        }
                        if (!byVolume || step == 0) return@onPreviewKeyEvent false
                        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                            advance(if (volumeReverse) -step else step)
                        }
                        true
                    }
                    .focusable()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val tap = awaitFirstDown(requireUnconsumed = false).position
                            point = android.graphics.PointF(tap.x / size.width, tap.y / size.height)
                        }
                    }
                    .drawWithContent {
                        if (gray || invert) {
                            drawIntoCanvas {
                                val layer = it.nativeCanvas.saveLayer(null, paint)
                                drawContent()
                                it.nativeCanvas.restoreToCount(layer)
                            }
                        } else {
                            drawContent()
                        }
                    },
            ) {
                when {
                    strip -> LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(if (mode == ReadingMode.WEBTOON) 0.dp else 8.dp),
                    ) { items(count, key = pageKey) { page(it) } }
                    mode == ReadingMode.VERTICAL -> VerticalPager(
                        state = pager,
                        key = pageKey,
                    ) { page(it) }
                    else -> HorizontalPager(
                        state = pager,
                        reverseLayout = mode == ReadingMode.RIGHT_TO_LEFT,
                        key = pageKey,
                    ) { page(it) }
                }
            }
            PrivateDisplay(prefs, flags)
            val vertical by prefs.verticalNavigator.collectAsState()
            val left by prefs.verticalNavigatorOnLeft.collectAsState()
            val height by prefs.verticalNavigatorHeight.collectAsState()
            val navigatorType = when {
                mode in vertical && left -> ChapterNavigatorType.VERTICAL_LEFT
                mode in vertical -> ChapterNavigatorType.VERTICAL_RIGHT
                mode == ReadingMode.RIGHT_TO_LEFT -> ChapterNavigatorType.HORIZONTAL_RTL
                else -> ChapterNavigatorType.HORIZONTAL_LTR
            }
            ReaderAppBars(
                visible = bars,
                mangaTitle = book.manga.title, chapterTitle = chapter.name, navigateUp = back, onClickTopAppBar = {
                    bars =
                        false
                },
                bookmarked = bookmarked, onToggleBookmarked = {
                    val next = !bookmarked
                    bookmarked = next
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                library.edit { old ->
                                    val entry = old.books.single { it.id == book.id }
                                    entry.manga.chapters.single { it.url == url }.bookmark = next
                                    old
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            bookmarked = !next
                            failedSave = true
                        }
                    }
                },
                onOpenInWebView = null, onOpenInBrowser = null, onShare = null,
                chapterNavigatorType = navigatorType, verticalNavigatorHeight = height / 100f,
                onNextChapter = { ordered.getOrNull(position + 1)?.let { jump(it.url) } },
                enabledNext = position < ordered.lastIndex,
                onPreviousChapter = { ordered.getOrNull(position - 1)?.let { jump(it.url) } },
                enabledPrevious = position > 0,
                currentPage = current + 1, totalPages = count,
                onPageIndexChange = { index ->
                    scope.launch { if (strip) list.scrollToItem(index) else pager.scrollToPage(index) }
                },
                onPageIndexChangeFinished = {},
                readingMode = ReadingMode.fromPreference(flags and ReadingMode.MASK),
                onClickReadingMode = {
                    shortcut = 1
                    settings = true
                },
                orientation = ReaderOrientation.fromPreference(flags and ReaderOrientation.MASK),
                onClickOrientation = {
                    shortcut = 2
                    settings = true
                },
                cropEnabled = crop,
                onClickCropBorder = { (if (strip) prefs.cropBordersWebtoon else prefs.cropBorders).set(!crop) },
                onClickSettings = {
                    shortcut = 0
                    settings = true
                },
            )
            if ((!bars && showNumber) || failedSave) {
                Text(
                    if (failedSave) "Progress could not be saved" else "${current + 1} / $count",
                    Modifier.align(Alignment.BottomCenter).background(Color.Black).padding(10.dp),
                    color = Color.White,
                )
            }
        }
        if (error || count == 0) {
            Surface(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = back) { Icon(MaterialSymbols.AutoMirroredRounded.ArrowBack, "Back") }
                    Text(chapter.name, Modifier.weight(1f), maxLines = 2)
                    TextButton(onClick = {
                        shortcut = 0
                        settings = true
                    }) { Text("Settings") }
                }
            }
        }
    }
}

@Composable
private fun PrivatePage(
    strip: Boolean,
    config: ReaderPageImageView.Config,
    load: suspend () -> Buffer,
    ready: () -> Unit,
    toggle: () -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    val tap by rememberUpdatedState(toggle)
    key(retry, config) {
        var data by remember { mutableStateOf<Buffer?>(null) }
        var error by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                data = withContext(Dispatchers.IO) { load() }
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
                        onViewClicked = { tap() }
                        onImageLoaded = ready
                        onImageLoadError = { error = true }
                        setImage(
                            source,
                            ImageUtil.isAnimatedAndSupported(source),
                            config,
                        )
                    }
                },
                modifier = size,
                onRelease = { it.recycle() },
            )
        }
    }
}
