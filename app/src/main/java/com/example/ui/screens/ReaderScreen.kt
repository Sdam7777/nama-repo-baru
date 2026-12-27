package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Dimension
import coil.size.Precision
import coil.size.Size
import java.io.File
import com.example.R
import com.example.data.local.EyeCareFilter
import com.example.data.local.ReaderMode
import com.example.ui.components.QuickChapterSwitcherSheet
import com.example.ui.components.QuickLocalComicSwitcherSheet
import com.example.ui.components.ReaderHudOverlay
import com.example.ui.viewmodel.NextManhwaTarget
import com.example.ui.viewmodel.ReaderPageModel
import com.example.ui.viewmodel.ReaderViewModel
import com.example.util.Formatters
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    volumeKeyChannel: kotlinx.coroutines.flow.SharedFlow<Int>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()

    var hudVisible by remember { mutableStateOf(false) }
    var showChapterSheet by remember { mutableStateOf(false) }
    var autoScrolling by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var zoomOffset by remember { mutableStateOf(Offset.Zero) }
    val activeItemKey = if (state.isLocalComic) state.localComic?.comicId else state.chapter?.chapterId
    var autoJumpCancelledForChapter by remember(activeItemKey) { mutableStateOf(false) }
    val currentZoomScale by rememberUpdatedState(zoomScale)
    val currentZoomOffset by rememberUpdatedState(zoomOffset)

    LaunchedEffect(activeItemKey) {
        zoomScale = 1f
        zoomOffset = Offset.Zero
    }

    // Keep screen awake, manage reader brightness & orientation lock
    DisposableEffect(prefs.readerBrightness, prefs.lockRotation) {
        val window = activity?.window
        val originalBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = window.attributes
            lp.screenBrightness = if (prefs.readerBrightness < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                prefs.readerBrightness.coerceIn(0.05f, 1f)
            }
            window.attributes = lp
        }
        activity?.requestedOrientation = if (prefs.lockRotation) {
            ActivityInfo.SCREEN_ORIENTATION_LOCKED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        onDispose {
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val lp = window.attributes
                lp.screenBrightness = originalBrightness
                window.attributes = lp
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Immersive full-bleed mode: hide system bars while reading, restore when HUD opens or exiting
    DisposableEffect(hudVisible) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hudVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, w.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    if (showChapterSheet) {
        if (state.isLocalComic) {
            QuickLocalComicSwitcherSheet(
                comics = state.localComicsList,
                currentComicId = state.localComic?.comicId,
                onSelectComic = { comicId ->
                    autoScrolling = false
                    viewModel.loadLocalComic(comicId)
                },
                onDismiss = { showChapterSheet = false }
            )
        } else {
            QuickChapterSwitcherSheet(
                title = state.mangaTitle,
                chapters = state.availableChapters,
                currentChapterId = state.chapter?.chapterId,
                onSelectChapter = { chId ->
                    autoScrolling = false
                    viewModel.loadChapter(chId)
                },
                onDismiss = { showChapterSheet = false }
            )
        }
    }

    BackHandler {
        if (hudVisible) {
            hudVisible = false
        } else {
            onBack()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val density = LocalDensity.current
        val isLowRam = remember(context) {
            (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
                ?.isLowRamDevice == true
        }
        val maxDecodeWidthPx = if (isLowRam) 1080 else 1440
        val containerWidthPx = with(density) { maxWidth.roundToPx() }.coerceIn(360, maxDecodeWidthPx)
        val containerHeightPx = with(density) { maxHeight.roundToPx() }.coerceAtLeast(480)
        val sidePadDp = maxWidth * prefs.readerMargin.fraction
        val contentWidthPx = with(density) { (maxWidth - sidePadDp * 2).roundToPx() }.coerceIn(320, maxDecodeWidthPx)

        fun applyDoubleTapZoom(tap: Offset) {
            autoScrolling = false
            if (currentZoomScale > 1.05f) {
                zoomScale = 1f
                zoomOffset = Offset.Zero
            } else {
                val targetScale = 2.2f
                val center = Offset(containerWidthPx / 2f, containerHeightPx / 2f)
                zoomScale = targetScale
                zoomOffset = clampReaderZoomOffset(
                    offset = (center - tap) * (targetScale - 1f),
                    scale = targetScale,
                    widthPx = containerWidthPx.toFloat(),
                    heightPx = containerHeightPx.toFloat()
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(containerWidthPx, containerHeightPx) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var isPinching = false
                        do {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                isPinching = true
                                autoScrolling = false
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val newScale = (currentZoomScale * zoomChange).coerceIn(1f, 3.5f)
                                val newOffset = if (newScale > 1.02f) {
                                    clampReaderZoomOffset(
                                        offset = currentZoomOffset + panChange,
                                        scale = newScale,
                                        widthPx = containerWidthPx.toFloat(),
                                        heightPx = containerHeightPx.toFloat()
                                    )
                                } else {
                                    Offset.Zero
                                }
                                zoomScale = newScale
                                zoomOffset = newOffset
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (pressedCount == 1 && !isPinching && currentZoomScale > 1.04f) {
                                val panChange = event.calculatePan()
                                if (panChange != Offset.Zero) {
                                    zoomOffset = clampReaderZoomOffset(
                                        offset = currentZoomOffset + panChange,
                                        scale = currentZoomScale,
                                        widthPx = containerWidthPx.toFloat(),
                                        heightPx = containerHeightPx.toFloat()
                                    )
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                        if (currentZoomScale <= 1.02f) {
                            zoomScale = 1f
                            zoomOffset = Offset.Zero
                        }
                    }
                }
        ) {
            when {
                state.isLoading -> {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                state.error != null || state.pages.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = state.error ?: "Halaman tidak ditemukan.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        if (state.nextManhwa != null) {
                            Button(onClick = { viewModel.loadNextManhwa() }) {
                                Text("Loncat ke ${state.nextManhwa!!.mangaTitle.take(24)}")
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                        OutlinedButton(onClick = onBack) {
                            Text("Kembali ke Detail")
                        }
                    }
                }

                else -> {
                    val pages = state.pages
                    val initialPage = (if (state.isLocalComic) state.localComic?.lastReadPage else state.chapter?.lastReadPage)
                        ?.coerceIn(0, (pages.size - 1).coerceAtLeast(0)) ?: 0
                    val initialOffset = (if (state.isLocalComic) state.localComic?.lastReadScrollOffset else state.chapter?.lastReadScrollOffset) ?: 0
                    val readerSubtitle = if (state.isLocalComic) {
                        "Arsip ZIP • ${pages.size} Halaman"
                    } else {
                        "Chapter ${Formatters.formatChapterNumber(state.chapter?.chapterNumber ?: 0.0)}"
                    }

                    if (prefs.readerMode == ReaderMode.WEBTOON) {
                        val listState = rememberLazyListState(
                            initialFirstVisibleItemIndex = initialPage,
                            initialFirstVisibleItemScrollOffset = initialOffset
                        )

                        val currentPageIndex by remember {
                            derivedStateOf {
                                listState.firstVisibleItemIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                            }
                        }

                        val atChapterEnd by remember {
                            derivedStateOf {
                                val lastItem = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                                lastItem != null && lastItem.key == "chapter_footer"
                            }
                        }

                        // Butter-smooth frame-synced Auto-Scroll (60/120Hz via withFrameNanos)
                        LaunchedEffect(autoScrolling, prefs.autoScrollSpeed, atChapterEnd, activeItemKey) {
                            if (!autoScrolling || atChapterEnd) return@LaunchedEffect
                            var lastFrame = withFrameNanos { it }
                            while (autoScrolling && !atChapterEnd) {
                                val now = withFrameNanos { it }
                                val dtSec = ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
                                lastFrame = now
                                val delta = prefs.autoScrollSpeed * dtSec
                                listState.scrollBy(delta)
                            }
                        }

                        // Balanced RAM-only prefetch (3 ahead + 1 behind) with matching downsampled cache keys
                        LaunchedEffect(currentPageIndex, contentWidthPx, activeItemKey) {
                            val imageLoader = context.imageLoader
                            val memCache = imageLoader.memoryCache
                            val indices = listOf(1, 2, 3, -1)
                            for (offset in indices) {
                                val p = pages.getOrNull(currentPageIndex + offset) ?: continue
                                val f = p.file ?: continue
                                val cacheKey = readerPageCacheKey(f, contentWidthPx)
                                if (memCache?.get(MemoryCache.Key(cacheKey)) != null) continue
                                imageLoader.enqueue(
                                    buildReaderImageRequest(context, f, contentWidthPx)
                                )
                            }
                        }

                        // Auto-save reading progress (debounced to keep scrolling silky smooth)
                        LaunchedEffect(listState, activeItemKey) {
                            snapshotFlow {
                                val idx = listState.firstVisibleItemIndex
                                val offset = listState.firstVisibleItemScrollOffset
                                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: idx
                                val total = pages.size.coerceAtLeast(1)
                                val pct = ((lastVisible + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                Triple(idx, offset, pct)
                            }
                                .distinctUntilChanged()
                                .debounce(450L)
                                .collect { (idx, offset, pct) ->
                                    viewModel.saveProgress(idx, offset, pct)
                                }
                        }

                        // Volume key scrolling
                        LaunchedEffect(volumeKeyChannel, prefs.volumeKeyNav) {
                            if (!prefs.volumeKeyNav) return@LaunchedEffect
                            volumeKeyChannel.collect { direction ->
                                autoScrolling = false
                                val target = (listState.firstVisibleItemIndex + direction)
                                    .coerceIn(0, pages.size)
                                listState.animateScrollToItem(target)
                            }
                        }

                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = sidePadDp),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(prefs.tapZonesEnabled, containerWidthPx, containerHeightPx) {
                                    detectTapGestures(
                                        onDoubleTap = { tap -> applyDoubleTapZoom(tap) },
                                        onTap = { tap ->
                                            if (autoScrolling) {
                                                autoScrolling = false
                                                return@detectTapGestures
                                            }
                                            if (!prefs.tapZonesEnabled || currentZoomScale > 1.05f) {
                                                hudVisible = !hudVisible
                                                return@detectTapGestures
                                            }
                                            val frac = tap.x / containerWidthPx.toFloat()
                                            when {
                                                frac < 0.28f -> scope.launch {
                                                    listState.animateScrollToItem(
                                                        (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
                                                    )
                                                }
                                                frac > 0.72f -> scope.launch {
                                                    listState.animateScrollToItem(
                                                        (listState.firstVisibleItemIndex + 1).coerceAtMost(pages.size)
                                                    )
                                                }
                                                else -> hudVisible = !hudVisible
                                            }
                                        }
                                    )
                                }
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = zoomOffset.x
                                    translationY = zoomOffset.y
                                }
                        ) {
                            itemsIndexed(
                                items = pages,
                                key = { _, p -> "${activeItemKey}_${p.index}" },
                                contentType = { _, _ -> "webtoon_page" }
                            ) { _, page ->
                                WebtoonPageItem(
                                    page = page,
                                    targetWidthPx = contentWidthPx,
                                    onRetryPage = { viewModel.retryPage(page.index) }
                                )
                            }

                            item(key = "chapter_footer", contentType = "footer") {
                                ChapterTransitionFooter(
                                    isLocalComic = state.isLocalComic,
                                    chapterNumber = state.chapter?.chapterNumber ?: 0.0,
                                    hasPrev = state.prevChapterId != null,
                                    hasNext = state.nextChapterId != null,
                                    nextManhwa = state.nextManhwa,
                                    autoAdvanceActive = atChapterEnd && !autoJumpCancelledForChapter && (
                                        (state.nextChapterId != null && prefs.autoNextChapter) ||
                                            (state.nextChapterId == null && state.nextManhwa != null && prefs.autoNextManhwa)
                                        ),
                                    onCancelAutoAdvance = { autoJumpCancelledForChapter = true },
                                    onPrev = {
                                        autoScrolling = false
                                        state.prevChapterId?.let { viewModel.loadChapter(it) }
                                    },
                                    onNext = {
                                        autoScrolling = false
                                        state.nextChapterId?.let { viewModel.loadChapter(it) }
                                    },
                                    onNextManhwa = {
                                        autoScrolling = false
                                        viewModel.loadNextManhwa()
                                    },
                                    onBack = onBack
                                )
                            }
                        }

                        if (!hudVisible) {
                            MinimalProgressChrome(
                                progress = (currentPageIndex + 1f) / pages.size.coerceAtLeast(1),
                                label = "${currentPageIndex + 1}/${pages.size}",
                                autoScrolling = autoScrolling,
                                onStopAutoScroll = { autoScrolling = false }
                            )
                        }

                        ReaderHudOverlay(
                            visible = hudVisible,
                            title = state.mangaTitle,
                            subtitle = readerSubtitle,
                            currentPage = currentPageIndex,
                            totalPages = pages.size,
                            readerMode = prefs.readerMode,
                            brightness = prefs.readerBrightness,
                            lockRotation = prefs.lockRotation,
                            autoNextChapter = prefs.autoNextChapter,
                            autoNextManhwa = prefs.autoNextManhwa,
                            eyeCareFilter = prefs.eyeCareFilter,
                            readerMargin = prefs.readerMargin,
                            autoScrolling = autoScrolling,
                            autoScrollSpeed = prefs.autoScrollSpeed,
                            tapZonesEnabled = prefs.tapZonesEnabled,
                            onBack = onBack,
                            onOpenChapterSheet = { showChapterSheet = true },
                            onJumpTop = {
                                autoScrolling = false
                                scope.launch { listState.scrollToItem(0) }
                            },
                            onSeekPage = { target ->
                                autoScrolling = false
                                scope.launch { listState.scrollToItem(target) }
                            },
                            onChangeMode = {
                                autoScrolling = false
                                viewModel.setReaderMode(it)
                            },
                            onChangeBrightness = viewModel::setBrightness,
                            onToggleLockRotation = { viewModel.setLockRotation(!prefs.lockRotation) },
                            onToggleAutoNextChapter = { viewModel.setAutoNextChapter(!prefs.autoNextChapter) },
                            onToggleAutoNextManhwa = { viewModel.setAutoNextManhwa(!prefs.autoNextManhwa) },
                            onChangeEyeCare = viewModel::setEyeCareFilter,
                            onChangeMargin = viewModel::setReaderMargin,
                            onToggleAutoScroll = {
                                autoScrolling = !autoScrolling
                                if (autoScrolling) hudVisible = false
                            },
                            onChangeAutoScrollSpeed = viewModel::setAutoScrollSpeed,
                            onToggleTapZones = { viewModel.setTapZonesEnabled(!prefs.tapZonesEnabled) }
                        )
                    } else {
                        // Paged Mode (RTL Manga or LTR Comic)
                        val pagerState = rememberPagerState(
                            initialPage = initialPage,
                            pageCount = { pages.size + 1 }
                        )
                        val onFooterPage = pagerState.currentPage >= pages.size
                        val isRtl = prefs.readerMode == ReaderMode.PAGED_RTL

                        LaunchedEffect(pagerState.currentPage, containerWidthPx, activeItemKey) {
                            val imageLoader = context.imageLoader
                            val memCache = imageLoader.memoryCache
                            for (offset in listOf(1, 2, 3, -1)) {
                                val p = pages.getOrNull(pagerState.currentPage + offset) ?: continue
                                val f = p.file ?: continue
                                val cacheKey = readerPageCacheKey(f, containerWidthPx)
                                if (memCache?.get(MemoryCache.Key(cacheKey)) != null) continue
                                imageLoader.enqueue(
                                    buildReaderImageRequest(context, f, containerWidthPx)
                                )
                            }
                        }

                        LaunchedEffect(pagerState, activeItemKey) {
                            snapshotFlow { pagerState.currentPage }
                                .distinctUntilChanged()
                                .debounce(300L)
                                .collect { pageIdx ->
                                    val clamped = pageIdx.coerceIn(0, pages.size - 1)
                                    val pct = ((clamped + 1).toFloat() / pages.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    viewModel.saveProgress(clamped, 0, pct)
                                }
                        }

                        LaunchedEffect(volumeKeyChannel, prefs.volumeKeyNav) {
                            if (!prefs.volumeKeyNav) return@LaunchedEffect
                            volumeKeyChannel.collect { direction ->
                                val target = (pagerState.currentPage + direction).coerceIn(0, pages.size)
                                pagerState.animateScrollToPage(target)
                            }
                        }

                        HorizontalPager(
                            state = pagerState,
                            reverseLayout = isRtl,
                            beyondViewportPageCount = 2,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(prefs.tapZonesEnabled, isRtl, containerWidthPx, containerHeightPx) {
                                    detectTapGestures(
                                        onDoubleTap = { tap -> applyDoubleTapZoom(tap) },
                                        onTap = { tap ->
                                            if (!prefs.tapZonesEnabled || currentZoomScale > 1.05f) {
                                                hudVisible = !hudVisible
                                                return@detectTapGestures
                                            }
                                            val frac = tap.x / containerWidthPx.toFloat()
                                            val delta = when {
                                                frac < 0.28f -> if (isRtl) 1 else -1
                                                frac > 0.72f -> if (isRtl) -1 else 1
                                                else -> 0
                                            }
                                            if (delta == 0) {
                                                hudVisible = !hudVisible
                                            } else {
                                                scope.launch {
                                                    val target = (pagerState.currentPage + delta).coerceIn(0, pages.size)
                                                    pagerState.animateScrollToPage(target)
                                                }
                                            }
                                        }
                                    )
                                }
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = zoomOffset.x
                                    translationY = zoomOffset.y
                                }
                        ) { pageIndex ->
                            if (pageIndex < pages.size) {
                                val p = pages[pageIndex]
                                PagedPageItem(
                                    page = p,
                                    targetWidthPx = containerWidthPx,
                                    onRetryPage = { viewModel.retryPage(p.index) }
                                )
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ChapterTransitionFooter(
                                        isLocalComic = state.isLocalComic,
                                        chapterNumber = state.chapter?.chapterNumber ?: 0.0,
                                        hasPrev = state.prevChapterId != null,
                                        hasNext = state.nextChapterId != null,
                                        nextManhwa = state.nextManhwa,
                                        autoAdvanceActive = onFooterPage && !autoJumpCancelledForChapter && (
                                            (state.nextChapterId != null && prefs.autoNextChapter) ||
                                                (state.nextChapterId == null && state.nextManhwa != null && prefs.autoNextManhwa)
                                            ),
                                        onCancelAutoAdvance = { autoJumpCancelledForChapter = true },
                                        onPrev = { state.prevChapterId?.let { viewModel.loadChapter(it) } },
                                        onNext = { state.nextChapterId?.let { viewModel.loadChapter(it) } },
                                        onNextManhwa = { viewModel.loadNextManhwa() },
                                        onBack = onBack
                                    )
                                }
                            }
                        }

                        val displayPage = pagerState.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                        if (!hudVisible) {
                            MinimalProgressChrome(
                                progress = (displayPage + 1f) / pages.size.coerceAtLeast(1),
                                label = "${displayPage + 1}/${pages.size}",
                                autoScrolling = false,
                                onStopAutoScroll = {}
                            )
                        }

                        ReaderHudOverlay(
                            visible = hudVisible,
                            title = state.mangaTitle,
                            subtitle = readerSubtitle,
                            currentPage = displayPage,
                            totalPages = pages.size,
                            readerMode = prefs.readerMode,
                            brightness = prefs.readerBrightness,
                            lockRotation = prefs.lockRotation,
                            autoNextChapter = prefs.autoNextChapter,
                            autoNextManhwa = prefs.autoNextManhwa,
                            eyeCareFilter = prefs.eyeCareFilter,
                            readerMargin = prefs.readerMargin,
                            autoScrolling = false,
                            autoScrollSpeed = prefs.autoScrollSpeed,
                            tapZonesEnabled = prefs.tapZonesEnabled,
                            onBack = onBack,
                            onOpenChapterSheet = { showChapterSheet = true },
                            onJumpTop = { scope.launch { pagerState.scrollToPage(0) } },
                            onSeekPage = { target -> scope.launch { pagerState.scrollToPage(target) } },
                            onChangeMode = viewModel::setReaderMode,
                            onChangeBrightness = viewModel::setBrightness,
                            onToggleLockRotation = { viewModel.setLockRotation(!prefs.lockRotation) },
                            onToggleAutoNextChapter = { viewModel.setAutoNextChapter(!prefs.autoNextChapter) },
                            onToggleAutoNextManhwa = { viewModel.setAutoNextManhwa(!prefs.autoNextManhwa) },
                            onChangeEyeCare = viewModel::setEyeCareFilter,
                            onChangeMargin = viewModel::setReaderMargin,
                            onToggleAutoScroll = {},
                            onChangeAutoScrollSpeed = viewModel::setAutoScrollSpeed,
                            onToggleTapZones = { viewModel.setTapZonesEnabled(!prefs.tapZonesEnabled) }
                        )
                    }

                    // Zoom reset pill
                    if (zoomScale > 1.05f) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                            shape = CircleShape,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(top = 12.dp)
                                .clickable {
                                    zoomScale = 1f
                                    zoomOffset = Offset.Zero
                                }
                                .testTag("zoom_reset_pill")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.ZoomOutMap, "Reset zoom", tint = Color.White, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${String.format(java.util.Locale.US, "%.1f", zoomScale)}x • Reset",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            // Eye-care overlay (non-intercepting tint above images)
            when (prefs.eyeCareFilter) {
                EyeCareFilter.NONE -> Unit
                EyeCareFilter.WARM -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x33FF9800))
                )
                EyeCareFilter.EXTRA_DIM -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000))
                )
            }
        }
    }
}

@Composable
private fun MinimalProgressChrome(
    progress: Float,
    label: String,
    autoScrolling: Boolean,
    onStopAutoScroll: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
            trackColor = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .align(Alignment.TopCenter)
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (autoScrolling) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clickable(onClick = onStopAutoScroll)
                        .testTag("stop_auto_scroll_pill")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Rounded.Pause, "Stop auto-scroll", tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Auto", style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }
            }
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private fun clampReaderZoomOffset(
    offset: Offset,
    scale: Float,
    widthPx: Float,
    heightPx: Float
): Offset {
    val maxX = ((widthPx * (scale - 1f)) / 2f).coerceAtLeast(0f)
    val maxY = ((heightPx * (scale - 1f)) / 2f).coerceAtLeast(0f)
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY)
    )
}

private fun readerPageCacheKey(file: File, targetWidthPx: Int): String =
    "reader_${file.absolutePath}_${file.lastModified()}_${file.length()}_$targetWidthPx"

private fun buildReaderImageRequest(
    context: android.content.Context,
    file: File,
    targetWidthPx: Int
): ImageRequest = ImageRequest.Builder(context)
    .data(file)
    .memoryCacheKey(readerPageCacheKey(file, targetWidthPx))
    .size(Size(targetWidthPx, Dimension.Undefined))
    .diskCachePolicy(CachePolicy.DISABLED) // Already local; skip redundant disk cache copy!
    .bitmapConfig(Bitmap.Config.RGB_565)
    .precision(Precision.INEXACT)
    .crossfade(false)
    .build()

@Composable
private fun FailedPagePlaceholder(
    page: ReaderPageModel,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(Color(0xFF141418))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.BrokenImage,
            contentDescription = "Halaman ${page.index} gagal dimuat",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(40.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Halaman ${page.index} gagal dimuat",
            style = MaterialTheme.typography.titleSmall,
            color = Color.White
        )
        if (!page.error.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = page.error,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        if (page.isRetrying) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else if (page.srcUrl.isNotBlank()) {
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("retry_page_${page.index}_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Muat Ulang Halaman ${page.index}")
            }
        }
    }
}

@Composable
private fun WebtoonPageItem(
    page: ReaderPageModel,
    targetWidthPx: Int,
    onRetryPage: () -> Unit
) {
    val file = page.file
    if (file == null || page.isFailed) {
        FailedPagePlaceholder(
            page = page,
            onRetry = onRetryPage,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(page.aspectRatio.coerceAtLeast(0.75f))
        )
        return
    }
    val context = LocalContext.current
    val request = remember(file.absolutePath, file.lastModified(), file.length(), targetWidthPx) {
        buildReaderImageRequest(context, file, targetWidthPx)
    }
    var resolvedRatio by remember(file.absolutePath, file.lastModified(), file.length(), page.width, page.height) {
        mutableStateOf(if (page.hasKnownBounds) page.aspectRatio else null)
    }
    var isLoaded by remember(file.absolutePath, file.lastModified(), file.length()) {
        mutableStateOf(false)
    }
    val ratio = resolvedRatio
    val sizeModifier = if (ratio != null) {
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
    } else {
        Modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .heightIn(min = 120.dp)
    }
    Box(
        modifier = sizeModifier.then(
            if (isLoaded) Modifier else Modifier.background(Color(0xFF0A0A0C))
        ),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = request,
            contentDescription = "Halaman ${page.index}",
            contentScale = ContentScale.FillWidth,
            onSuccess = { success ->
                isLoaded = true
                val drawable = success.result.drawable
                val iw = drawable.intrinsicWidth
                val ih = drawable.intrinsicHeight
                if (iw > 0 && ih > 0) {
                    val trueRatio = (iw.toFloat() / ih.toFloat()).coerceIn(0.05f, 10.0f)
                    val current = resolvedRatio
                    if (current == null || kotlin.math.abs(trueRatio - current) > 0.015f) {
                        resolvedRatio = trueRatio
                    }
                }
            },
            modifier = if (ratio != null) Modifier.fillMaxSize() else Modifier.fillMaxWidth().wrapContentHeight()
        )
    }
}

@Composable
private fun PagedPageItem(
    page: ReaderPageModel,
    targetWidthPx: Int,
    onRetryPage: () -> Unit
) {
    val file = page.file
    if (file == null || page.isFailed) {
        FailedPagePlaceholder(
            page = page,
            onRetry = onRetryPage,
            modifier = Modifier.fillMaxSize()
        )
        return
    }
    val context = LocalContext.current
    val request = remember(file.absolutePath, file.lastModified(), file.length(), targetWidthPx) {
        buildReaderImageRequest(context, file, targetWidthPx)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = request,
            contentDescription = "Halaman ${page.index}",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ChapterTransitionFooter(
    isLocalComic: Boolean,
    chapterNumber: Double,
    hasPrev: Boolean,
    hasNext: Boolean,
    nextManhwa: NextManhwaTarget?,
    autoAdvanceActive: Boolean,
    onCancelAutoAdvance: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onNextManhwa: () -> Unit,
    onBack: () -> Unit
) {
    var progress by remember(autoAdvanceActive, chapterNumber) { mutableFloatStateOf(0f) }

    LaunchedEffect(autoAdvanceActive, chapterNumber, hasNext, nextManhwa?.chapterId) {
        if (!autoAdvanceActive) {
            progress = 0f
            return@LaunchedEffect
        }
        val steps = 24
        val stepDelayMs = 50L
        for (i in 1..steps) {
            delay(stepDelayMs)
            progress = i.toFloat() / steps.toFloat()
        }
        if (hasNext) {
            onNext()
        } else if (nextManhwa != null) {
            onNextManhwa()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0D0E12))
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (isLocalComic) {
                "Akhir Komik"
            } else {
                "Akhir Chapter ${Formatters.formatChapterNumber(chapterNumber)}"
            },
            style = MaterialTheme.typography.titleMedium,
            color = Color.White
        )

        if (autoAdvanceActive) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (hasNext) {
                        "Otomatis lanjut ke chapter berikutnya…"
                    } else if (isLocalComic) {
                        "Otomatis loncat ke komik: ${nextManhwa?.mangaTitle?.take(28).orEmpty()}"
                    } else {
                        "Otomatis loncat ke manhwa: ${nextManhwa?.mangaTitle?.take(28).orEmpty()}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress },
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.White.copy(alpha = 0.15f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onCancelAutoAdvance,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("cancel_auto_advance_button")
            ) {
                Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Batal Auto-Loncat", color = Color.White)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        if (hasNext) {
            Button(
                onClick = onNext,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("next_chapter_button")
            ) {
                Text(
                    text = stringResource(R.string.next_chapter_cta),
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
            }
            Spacer(modifier = Modifier.height(10.dp))
        } else if (nextManhwa != null) {
            Button(
                onClick = onNextManhwa,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("next_manhwa_button")
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isLocalComic) "Komik Lokal Berikutnya" else "Manhwa Berikutnya",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    Text(
                        text = if (isLocalComic) {
                            nextManhwa.mangaTitle
                        } else {
                            "${nextManhwa.mangaTitle} • Ch. ${Formatters.formatChapterNumber(nextManhwa.chapterNumber)}"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (hasPrev) {
                OutlinedButton(
                    onClick = onPrev,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("prev_chapter_button")
                ) {
                    Text(
                        text = if (isLocalComic) "Sebelumnya" else stringResource(R.string.prev_chapter_cta),
                        color = Color.White
                    )
                }
            }
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(if (isLocalComic) "Katalog Lokal" else "Daftar Chapter", color = Color.White)
            }
        }
    }
}
