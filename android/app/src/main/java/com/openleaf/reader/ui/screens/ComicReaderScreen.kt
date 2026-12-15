package com.openleaf.reader.ui.screens

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.openleaf.reader.VolumeKeyBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.openleaf_core.Bookmark
import uniffi.openleaf_core.ComicDirection
import uniffi.openleaf_core.LibraryBook
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicReaderScreen(
    book: LibraryBook,
    bookmarks: List<Bookmark>,
    nextVolume: LibraryBook? = null,
    volumeKeyPaging: Boolean = true,
    onOpenNextVolume: (LibraryBook) -> Unit = {},
    onLoadPageBytes: suspend (UInt) -> ByteArray,
    onSetDirection: (ComicDirection) -> Unit,
    onBack: () -> Unit,
    onProgressUpdate: (page: UInt, scroll: Double, total: UInt) -> Unit,
    onRecordSessionSeconds: (String, ULong) -> Unit,
    onAddBookmark: (UInt, Double, String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE

    val totalPages = book.totalChapters.toInt().coerceAtLeast(1)
    val initialPage = book.currentChapter.toInt().coerceIn(0, totalPages - 1)

    var direction by remember(book.id, book.comicDirection) { mutableStateOf(book.comicDirection) }
    var currentPage by remember(book.id) { mutableIntStateOf(initialPage) }
    var showChrome by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var cropBorders by remember { mutableStateOf(false) }
    var dualPageLandscape by remember { mutableStateOf(true) }
    var webtoonAutoScroll by remember { mutableStateOf(false) }
    var webtoonScrollSpeed by remember { mutableFloatStateOf(1.2f) }
    var brightnessOverride by remember { mutableFloatStateOf(-1f) }

    val pageCache = remember(book.id) {
        object : LruCache<Int, Bitmap>(14) {}
    }

    DisposableEffect(volumeKeyPaging) {
        VolumeKeyBus.interceptEnabled = volumeKeyPaging
        onDispose { VolumeKeyBus.interceptEnabled = false }
    }

    DisposableEffect(brightnessOverride) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val attrs = window.attributes
            attrs.screenBrightness = if (brightnessOverride in 0.05f..1f) {
                brightnessOverride
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = attrs
        }
        onDispose {
            val w = (view.context as? Activity)?.window
            if (w != null) {
                val attrs = w.attributes
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = attrs
            }
        }
    }

    // Track active reading duration every 15s for reading streaks & daily goals.
    LaunchedEffect(book.id) {
        while (true) {
            delay(15_000L)
            onRecordSessionSeconds(book.id, 15uL)
        }
    }

    // Prefetch adjacent comic/manga panels on IO dispatcher for zero-stutter page turns.
    LaunchedEffect(book.id, currentPage, cropBorders) {
        val neighbors = listOf(currentPage, currentPage + 1, currentPage - 1, currentPage + 2)
            .filter { it in 0 until totalPages }
        withContext(Dispatchers.IO) {
            for (idx in neighbors) {
                val key = comicCacheKey(idx, cropBorders)
                if (pageCache.get(key) == null) {
                    runCatching {
                        val bytes = onLoadPageBytes(idx.toUInt())
                        decodeComicBitmap(bytes, cropBorders = cropBorders, maxDim = 2200)
                    }.getOrNull()?.let { bmp ->
                        pageCache.put(key, bmp)
                    }
                }
            }
        }
    }

    val saveCurrentProgress = { pageIdx: Int ->
        val safePage = pageIdx.coerceIn(0, totalPages - 1)
        val fraction = if (totalPages <= 1) 1.0 else safePage.toDouble() / (totalPages - 1).toDouble()
        onProgressUpdate(safePage.toUInt(), fraction.coerceIn(0.0, 1.0), totalPages.toUInt())
    }

    DisposableEffect(book.id, currentPage) {
        onDispose {
            saveCurrentProgress(currentPage)
        }
    }

    val useDualSpread = direction != ComicDirection.WEBTOON && isLandscape && dualPageLandscape && totalPages > 1
    val spreadCount = if (useDualSpread) ((totalPages + 1) / 2).coerceAtLeast(1) else totalPages
    val currentSpread = if (useDualSpread) (currentPage / 2).coerceIn(0, spreadCount - 1) else currentPage

    val pagerState = rememberPagerState(initialPage = currentSpread) { spreadCount }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentPage)

    // Sync pager / list index when toggling Webtoon or Dual Spread
    LaunchedEffect(direction, useDualSpread) {
        if (direction == ComicDirection.WEBTOON) {
            webtoonAutoScroll = false
            listState.scrollToItem(currentPage.coerceIn(0, totalPages - 1))
        } else {
            val targetPager = if (useDualSpread) (currentPage / 2).coerceIn(0, spreadCount - 1)
            else currentPage.coerceIn(0, totalPages - 1)
            pagerState.scrollToPage(targetPager)
        }
    }

    // Webtoon smooth auto-scroll loop
    LaunchedEffect(webtoonAutoScroll, webtoonScrollSpeed, direction) {
        if (webtoonAutoScroll && direction == ComicDirection.WEBTOON) {
            while (true) {
                withFrameNanos {
                    // Frame tick drives steady gentle scroll speed
                }
                val pxPerFrame = 2.6f * webtoonScrollSpeed
                val consumed = listState.scrollBy(pxPerFrame)
                if (abs(consumed) < 0.1f) {
                    webtoonAutoScroll = false
                    break
                }
            }
        }
    }

    LaunchedEffect(pagerState.currentPage, direction, useDualSpread) {
        if (direction != ComicDirection.WEBTOON) {
            val mappedPage = if (useDualSpread) (pagerState.currentPage * 2).coerceIn(0, totalPages - 1)
            else pagerState.currentPage
            if (currentPage != mappedPage) {
                currentPage = mappedPage
                saveCurrentProgress(mappedPage)
            }
        }
    }

    val visibleWebtoonPage by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }
    LaunchedEffect(visibleWebtoonPage, direction) {
        if (direction == ComicDirection.WEBTOON && currentPage != visibleWebtoonPage) {
            currentPage = visibleWebtoonPage
            saveCurrentProgress(currentPage)
        }
    }

    fun jumpToPage(target: Int) {
        val clamped = target.coerceIn(0, totalPages - 1)
        currentPage = clamped
        saveCurrentProgress(clamped)
        scope.launch {
            if (direction == ComicDirection.WEBTOON) {
                listState.scrollToItem(clamped)
            } else {
                val targetSlot = if (useDualSpread) (clamped / 2).coerceIn(0, spreadCount - 1) else clamped
                pagerState.animateScrollToPage(targetSlot)
            }
        }
    }

    // Hardware volume-key navigation
    LaunchedEffect(volumeKeyPaging, direction, useDualSpread, totalPages) {
        if (volumeKeyPaging) {
            VolumeKeyBus.events.collect { delta ->
                if (direction == ComicDirection.WEBTOON) {
                    listState.scrollBy(delta * 650f)
                } else {
                    val step = if (useDualSpread) delta * 2 else delta
                    jumpToPage(currentPage + step)
                }
            }
        }
    }

    val darkBg = Color(0xFF0E0E10)
    val chromeSurface = Color(0xF01B1B1F)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(darkBg),
    ) {
        if (direction == ComicDirection.WEBTOON) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                    ) { showChrome = !showChrome },
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(count = totalPages, key = { it }) { pageIdx ->
                    ComicPageBitmap(
                        bookId = book.id,
                        pageIndex = pageIdx,
                        cropBorders = cropBorders,
                        cache = pageCache,
                        onLoadPageBytes = onLoadPageBytes,
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.FillWidth,
                        fixedFill = false,
                    )
                }
            }
        } else {
            val isRtl = direction == ComicDirection.RTL
            HorizontalPager(
                state = pagerState,
                reverseLayout = isRtl,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { slotIdx ->
                if (useDualSpread) {
                    val firstIdx = slotIdx * 2
                    val secondIdx = (firstIdx + 1).takeIf { it < totalPages }
                    val leftPage = if (isRtl) secondIdx else firstIdx
                    val rightPage = if (isRtl) firstIdx else secondIdx
                    DualSpreadComicPage(
                        bookId = book.id,
                        leftPageIndex = leftPage,
                        rightPageIndex = rightPage,
                        cropBorders = cropBorders,
                        cache = pageCache,
                        onLoadPageBytes = onLoadPageBytes,
                        onTapLeft = {
                            if (isRtl) jumpToPage(firstIdx + 2) else jumpToPage(firstIdx - 2)
                        },
                        onTapRight = {
                            if (isRtl) jumpToPage(firstIdx - 2) else jumpToPage(firstIdx + 2)
                        },
                        onTapCenter = { showChrome = !showChrome },
                    )
                } else {
                    ZoomableComicPage(
                        bookId = book.id,
                        pageIndex = slotIdx,
                        cropBorders = cropBorders,
                        cache = pageCache,
                        onLoadPageBytes = onLoadPageBytes,
                        onTapLeft = {
                            if (isRtl) {
                                if (slotIdx + 1 < totalPages) jumpToPage(slotIdx + 1) else showChrome = true
                            } else {
                                if (slotIdx > 0) jumpToPage(slotIdx - 1)
                            }
                        },
                        onTapRight = {
                            if (isRtl) {
                                if (slotIdx > 0) jumpToPage(slotIdx - 1)
                            } else {
                                if (slotIdx + 1 < totalPages) jumpToPage(slotIdx + 1) else showChrome = true
                            }
                        },
                        onTapCenter = { showChrome = !showChrome },
                    )
                }
            }
        }

        // Continue to Next Volume pill when finishing the current comic/manga
        val nearEnd = currentPage >= (totalPages - if (useDualSpread) 2 else 1).coerceAtLeast(0)
        if (nextVolume != null && nearEnd) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = if (showChrome) 118.dp else 44.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Up Next in Series",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = nextVolume.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Button(
                        onClick = {
                            saveCurrentProgress(currentPage)
                            onOpenNextVolume(nextVolume)
                        },
                    ) {
                        Text("Next")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Subtle always-on corner page indicator when HUD is hidden
        if (!showChrome) {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 12.dp, bottom = 10.dp),
            ) {
                Text(
                    text = "${currentPage + 1}/$totalPages • ${directionLabel(direction)}",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        // Top HUD
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = chromeSurface,
                modifier = Modifier.fillMaxWidth(),
                shadowElevation = 6.dp,
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = {
                            saveCurrentProgress(currentPage)
                            onBack()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = book.title,
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Page ${currentPage + 1} of $totalPages • ${directionLabel(direction)}",
                                color = Color.White.copy(alpha = 0.72f),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        IconButton(onClick = {
                            onAddBookmark(
                                currentPage.toUInt(),
                                0.0,
                                "Page ${currentPage + 1}",
                            )
                        }) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark Page", tint = Color.White)
                        }
                        IconButton(onClick = { showBookmarksSheet = true }) {
                            Icon(Icons.Default.Bookmarks, contentDescription = "Bookmarks", tint = Color.White)
                        }
                    }

                    // Mode + Crop + Landscape 2-Page chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            ComicDirection.LTR to "Comic (LTR)",
                            ComicDirection.RTL to "Manga (RTL)",
                            ComicDirection.WEBTOON to "Webtoon",
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = direction == mode,
                                onClick = {
                                    direction = mode
                                    onSetDirection(mode)
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    labelColor = Color.White.copy(alpha = 0.8f),
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            )
                        }
                        FilterChip(
                            selected = cropBorders,
                            onClick = { cropBorders = !cropBorders },
                            leadingIcon = {
                                Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Crop Borders", style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = Color.White.copy(alpha = 0.8f),
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                        if (isLandscape && direction != ComicDirection.WEBTOON) {
                            FilterChip(
                                selected = dualPageLandscape,
                                onClick = { dualPageLandscape = !dualPageLandscape },
                                label = { Text("2-Page Spread", style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    labelColor = Color.White.copy(alpha = 0.8f),
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Bottom Scrubber, Brightness & Webtoon Auto-Scroll HUD
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = chromeSurface,
                modifier = Modifier.fillMaxWidth(),
                shadowElevation = 6.dp,
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    if (direction == ComicDirection.WEBTOON) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FilterChip(
                                selected = webtoonAutoScroll,
                                onClick = { webtoonAutoScroll = !webtoonAutoScroll },
                                leadingIcon = {
                                    Icon(
                                        if (webtoonAutoScroll) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(if (webtoonAutoScroll) "Scrolling" else "Auto-Scroll") },
                                colors = FilterChipDefaults.filterChipColors(
                                    labelColor = Color.White.copy(alpha = 0.85f),
                                ),
                            )
                            listOf(0.8f to "Slow", 1.2f to "Med", 2.0f to "Fast").forEach { (spd, lbl) ->
                                FilterChip(
                                    selected = abs(webtoonScrollSpeed - spd) < 0.05f,
                                    onClick = { webtoonScrollSpeed = spd },
                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        labelColor = Color.White.copy(alpha = 0.8f),
                                    ),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            Icons.Default.Brightness6,
                            contentDescription = "Brightness",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Slider(
                            value = if (brightnessOverride < 0f) 0.5f else brightnessOverride,
                            onValueChange = { brightnessOverride = it.coerceIn(0.05f, 1f) },
                            valueRange = 0.05f..1f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (totalPages > 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val isRtl = direction == ComicDirection.RTL
                            IconButton(
                                onClick = {
                                    val delta = if (useDualSpread) 2 else 1
                                    jumpToPage(if (isRtl) currentPage + delta else currentPage - delta)
                                },
                                enabled = if (isRtl) currentPage < totalPages - 1 else currentPage > 0,
                            ) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "Left", tint = Color.White)
                            }
                            Slider(
                                value = currentPage.toFloat(),
                                onValueChange = { value -> jumpToPage(value.roundToInt()) },
                                valueRange = 0f..(totalPages - 1).toFloat(),
                                steps = (totalPages - 2).coerceAtLeast(0).coerceAtMost(80),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    val delta = if (useDualSpread) 2 else 1
                                    jumpToPage(if (isRtl) currentPage - delta else currentPage + delta)
                                },
                                enabled = if (isRtl) currentPage > 0 else currentPage < totalPages - 1,
                            ) {
                                Icon(Icons.Default.ChevronRight, contentDescription = "Right", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Bookmarked Pages",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (bookmarks.isEmpty()) {
                    Text(
                        text = "No page bookmarks yet. Tap the bookmark icon in the top bar while reading.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    bookmarks.forEach { bm ->
                        Surface(
                            tonalElevation = 1.dp,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showBookmarksSheet = false
                                    jumpToPage(bm.chapterIndex.toInt())
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(bm.label, fontWeight = FontWeight.Medium)
                                IconButton(onClick = { onRemoveBookmark(bm.id) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete bookmark")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun DualSpreadComicPage(
    bookId: String,
    leftPageIndex: Int?,
    rightPageIndex: Int?,
    cropBorders: Boolean,
    cache: LruCache<Int, Bitmap>,
    onLoadPageBytes: suspend (UInt) -> ByteArray,
    onTapLeft: () -> Unit,
    onTapRight: () -> Unit,
    onTapCenter: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(leftPageIndex, rightPageIndex) {
                detectTapGestures { tap ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    when {
                        tap.x < w * 0.28f -> onTapLeft()
                        tap.x > w * 0.72f -> onTapRight()
                        else -> onTapCenter()
                    }
                }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                if (leftPageIndex != null) {
                    ComicPageBitmap(
                        bookId = bookId,
                        pageIndex = leftPageIndex,
                        cropBorders = cropBorders,
                        cache = cache,
                        onLoadPageBytes = onLoadPageBytes,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        fixedFill = true,
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                if (rightPageIndex != null) {
                    ComicPageBitmap(
                        bookId = bookId,
                        pageIndex = rightPageIndex,
                        cropBorders = cropBorders,
                        cache = cache,
                        onLoadPageBytes = onLoadPageBytes,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        fixedFill = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableComicPage(
    bookId: String,
    pageIndex: Int,
    cropBorders: Boolean,
    cache: LruCache<Int, Bitmap>,
    onLoadPageBytes: suspend (UInt) -> ByteArray,
    onTapLeft: () -> Unit,
    onTapRight: () -> Unit,
    onTapCenter: () -> Unit,
) {
    var scale by remember(pageIndex) { mutableFloatStateOf(1f) }
    var offset by remember(pageIndex) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(pageIndex) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.2f
                        }
                    },
                    onTap = { tap ->
                        if (scale > 1.05f) {
                            onTapCenter()
                        } else {
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            when {
                                tap.x < w * 0.28f -> onTapLeft()
                                tap.x > w * 0.72f -> onTapRight()
                                else -> onTapCenter()
                            }
                        }
                    },
                )
            }
            .pointerInput(pageIndex) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2 || scale > 1.03f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, 3.5f)
                            val maxX = ((viewportSize.width * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                            val maxY = ((viewportSize.height * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                            scale = newScale
                            offset = if (newScale <= 1.02f) {
                                Offset.Zero
                            } else {
                                Offset(
                                    x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                    y = (offset.y + panChange.y).coerceIn(-maxY, maxY),
                                )
                            }
                            if (pointerCount >= 2 || abs(panChange.x) > 0f || abs(panChange.y) > 0f) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        contentAlignment = Alignment.Center,
    ) {
        ComicPageBitmap(
            bookId = bookId,
            pageIndex = pageIndex,
            cropBorders = cropBorders,
            cache = cache,
            onLoadPageBytes = onLoadPageBytes,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            fixedFill = true,
        )
    }
}

@Composable
private fun ComicPageBitmap(
    bookId: String,
    pageIndex: Int,
    cropBorders: Boolean,
    cache: LruCache<Int, Bitmap>,
    onLoadPageBytes: suspend (UInt) -> ByteArray,
    modifier: Modifier,
    contentScale: ContentScale,
    fixedFill: Boolean,
) {
    val key = comicCacheKey(pageIndex, cropBorders)
    val cached = cache.get(key)
    val bitmap by produceState<Bitmap?>(initialValue = cached, bookId, pageIndex, cropBorders) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = onLoadPageBytes(pageIndex.toUInt())
                    decodeComicBitmap(bytes, cropBorders = cropBorders, maxDim = 2200)
                }.getOrNull()?.also { bmp ->
                    cache.put(key, bmp)
                }
            }
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "Page ${pageIndex + 1}",
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = if (fixedFill) modifier else modifier.height(360.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
    }
}

private fun comicCacheKey(pageIndex: Int, cropBorders: Boolean): Int =
    pageIndex * 2 + if (cropBorders) 1 else 0

private fun decodeComicBitmap(bytes: ByteArray, cropBorders: Boolean, maxDim: Int): Bitmap? {
    val bmp = decodeSampledBitmap(bytes, maxDim) ?: return null
    return if (cropBorders) trimScannerBorders(bmp) else bmp
}

internal fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sampleSize = 1
    val longest = max(bounds.outWidth, bounds.outHeight)
    if (longest > maxDim && maxDim > 0) {
        while ((longest / sampleSize) > maxDim) {
            sampleSize *= 2
        }
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
}

private fun directionLabel(direction: ComicDirection): String = when (direction) {
    ComicDirection.LTR -> "Comic LTR"
    ComicDirection.RTL -> "Manga RTL"
    ComicDirection.WEBTOON -> "Webtoon"
}
