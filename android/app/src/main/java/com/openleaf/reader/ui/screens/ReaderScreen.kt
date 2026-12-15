package com.openleaf.reader.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.openleaf.reader.ui.theme.ReaderPalette
import com.openleaf.reader.ui.theme.readerPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.openleaf_core.BlockKind
import uniffi.openleaf_core.Bookmark
import uniffi.openleaf_core.ChapterContent
import uniffi.openleaf_core.ChapterSummary
import uniffi.openleaf_core.LibraryBook
import uniffi.openleaf_core.ReaderBlock
import uniffi.openleaf_core.ReaderPreferences
import uniffi.openleaf_core.ReaderTheme
import kotlin.math.abs
import kotlin.math.roundToInt

private data class PageSlice(
    val kind: BlockKind,
    val text: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    book: LibraryBook,
    chapter: ChapterContent?,
    chaptersToc: List<ChapterSummary>,
    bookmarks: List<Bookmark>,
    preferences: ReaderPreferences,
    isLoading: Boolean,
    onBack: () -> Unit,
    onSelectChapter: (UInt, Double) -> Unit,
    onProgressUpdate: (UInt, Double) -> Unit,
    onRecordSessionSeconds: (String, ULong) -> Unit,
    onAddBookmark: (UInt, Double, String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onUpdatePreferences: ((ReaderPreferences) -> ReaderPreferences) -> Unit,
    onLoadEpubImage: suspend (String) -> ByteArray? = { null },
) {
    val palette = readerPalette(preferences.theme)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var showChrome by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showTypographySheet by remember { mutableStateOf(false) }

    // Track active reading time in 15-second increments so streaks & daily goal update live.
    LaunchedEffect(book.id) {
        while (true) {
            delay(15_000L)
            onRecordSessionSeconds(book.id, 15uL)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        if (isLoading || chapter == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = palette.accent,
            )
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                val horizontalPadPx = with(density) { 24.dp.roundToPx() }
                val headerReservePx = with(density) { 42.dp.roundToPx() }
                val footerReservePx = with(density) { 40.dp.roundToPx() }
                val contentWidthPx = (constraints.maxWidth - horizontalPadPx * 2).coerceAtLeast(120)
                val contentHeightPx = (constraints.maxHeight - headerReservePx - footerReservePx).coerceAtLeast(160)

                val pages = remember(
                    chapter.chapterIndex,
                    chapter.blocks,
                    contentWidthPx,
                    contentHeightPx,
                    preferences.fontSizeSp,
                    preferences.lineHeightMultiplier,
                ) {
                    paginateChapterBlocks(
                        blocks = chapter.blocks,
                        textMeasurer = textMeasurer,
                        widthPx = contentWidthPx,
                        heightPx = contentHeightPx,
                        density = density,
                        fontSizeSp = preferences.fontSizeSp,
                        lineHeightMultiplier = preferences.lineHeightMultiplier,
                    )
                }

                val hasPrevChapter = chapter.chapterIndex > 0u
                val hasNextChapter = chapter.chapterIndex + 1u < chapter.totalChapters
                val prevOffset = if (hasPrevChapter) 1 else 0
                val totalPagerItems = prevOffset + pages.size + if (hasNextChapter) 1 else 0

                val initialRealPage = remember(chapter.chapterIndex, pages.size) {
                    if (pages.size <= 1) 0
                    else (book.chapterScrollOffset * (pages.size - 1)).roundToInt().coerceIn(0, pages.lastIndex)
                }

                val pagerState = rememberPagerState(
                    initialPage = prevOffset + initialRealPage,
                    pageCount = { totalPagerItems },
                )

                // Re-sync pager position when restoring a chapter or jumping from a bookmark.
                LaunchedEffect(chapter.chapterIndex, pages.size, book.chapterScrollOffset) {
                    val currentReal = pagerState.currentPage - prevOffset
                    val expectedReal = if (pages.size <= 1) 0
                    else (book.chapterScrollOffset * (pages.size - 1)).roundToInt().coerceIn(0, pages.lastIndex)
                    if (currentReal !in 0 until pages.size) {
                        pagerState.scrollToPage(prevOffset + expectedReal)
                    }
                }

                // Auto-transition smoothly across chapter boundaries when swiping past first/last page.
                LaunchedEffect(pagerState.settledPage, chapter.chapterIndex, pages.size) {
                    val settled = pagerState.settledPage
                    if (hasPrevChapter && settled == 0) {
                        onSelectChapter(chapter.chapterIndex - 1u, 1.0)
                    } else if (hasNextChapter && settled == prevOffset + pages.size) {
                        onSelectChapter(chapter.chapterIndex + 1u, 0.0)
                    } else {
                        val realPage = (settled - prevOffset).coerceIn(0, pages.lastIndex)
                        val offset = pageToOffset(realPage, pages.size)
                        onProgressUpdate(chapter.chapterIndex, offset)
                    }
                }

                val activeRealPage = (pagerState.currentPage - prevOffset).coerceIn(0, pages.lastIndex)

                DisposableEffect(chapter.chapterIndex, activeRealPage, pages.size) {
                    onDispose {
                        onProgressUpdate(chapter.chapterIndex, pageToOffset(activeRealPage, pages.size))
                    }
                }

                fun turnNextPage() {
                    val nextPagerIdx = pagerState.currentPage + 1
                    if (nextPagerIdx < totalPagerItems) {
                        scope.launch { pagerState.animateScrollToPage(nextPagerIdx) }
                    } else {
                        onProgressUpdate(chapter.chapterIndex, 1.0)
                        showChrome = true
                    }
                }

                fun turnPrevPage() {
                    val prevPagerIdx = pagerState.currentPage - 1
                    if (prevPagerIdx >= 0) {
                        scope.launch { pagerState.animateScrollToPage(prevPagerIdx) }
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(chapter.chapterIndex, pages.size) {
                            detectTapGestures { offset ->
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                when {
                                    offset.x < width * 0.30f -> turnPrevPage()
                                    offset.x > width * 0.70f -> turnNextPage()
                                    else -> showChrome = !showChrome
                                }
                            }
                        },
                ) { pagerIdx ->
                    val pageOffset = (pagerState.currentPage - pagerIdx) + pagerState.currentPageOffsetFraction
                    val absOffset = abs(pageOffset).coerceIn(0f, 1f)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // Subtle physical sheet lift & depth when turning pages
                                val scale = lerp(1f, 0.965f, absOffset)
                                scaleX = scale
                                scaleY = scale
                                alpha = lerp(1f, 0.72f, absOffset)
                                translationX = if (pageOffset > 0f) -size.width * 0.08f * absOffset else 0f
                            }
                            .background(palette.background),
                    ) {
                        if (hasPrevChapter && pagerIdx == 0) {
                            ChapterBoundaryPage(
                                label = "Turning back to previous chapter...",
                                palette = palette,
                            )
                        } else if (hasNextChapter && pagerIdx == prevOffset + pages.size) {
                            ChapterBoundaryPage(
                                label = "Continuing to next chapter...",
                                palette = palette,
                            )
                        } else {
                            val realIdx = (pagerIdx - prevOffset).coerceIn(0, pages.lastIndex)
                            BookPageView(
                                bookTitle = book.title,
                                chapterTitle = chapter.title,
                                chapterIndex = chapter.chapterIndex,
                                totalChapters = chapter.totalChapters,
                                pageIndex = realIdx,
                                totalPagesInChapter = pages.size,
                                slices = pages[realIdx],
                                preferences = preferences,
                                palette = palette,
                                onLoadEpubImage = onLoadEpubImage,
                            )
                        }
                    }
                }

                // Minimal Kindle-style overlay chrome toggled by tapping the center of the page.
                AnimatedVisibility(
                    visible = showChrome,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.chromeBackground.copy(alpha = 0.97f),
                        shadowElevation = 6.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.text)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = book.title,
                                    color = palette.text,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = chapter.title,
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { showTocSheet = true }) {
                                Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "Contents", tint = palette.text)
                            }
                            IconButton(onClick = {
                                val offset = pageToOffset(activeRealPage, pages.size)
                                onAddBookmark(
                                    chapter.chapterIndex,
                                    offset,
                                    "${chapter.title} • p.${activeRealPage + 1}/${pages.size}",
                                )
                            }) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark page", tint = palette.text)
                            }
                            IconButton(onClick = { showBookmarksSheet = true }) {
                                Icon(Icons.Default.Bookmarks, contentDescription = "Bookmarks", tint = palette.text)
                            }
                            IconButton(onClick = { showTypographySheet = true }) {
                                Icon(Icons.Default.TextFields, contentDescription = "Display", tint = palette.text)
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showChrome,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.chromeBackground.copy(alpha = 0.97f),
                        shadowElevation = 6.dp,
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            if (pages.size > 1) {
                                Slider(
                                    value = activeRealPage.toFloat(),
                                    onValueChange = { target ->
                                        val p = target.roundToInt().coerceIn(0, pages.lastIndex)
                                        scope.launch { pagerState.scrollToPage(prevOffset + p) }
                                    },
                                    valueRange = 0f..pages.lastIndex.toFloat(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = palette.accent,
                                        activeTrackColor = palette.accent,
                                    ),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = ::turnPrevPage,
                                    enabled = activeRealPage > 0 || hasPrevChapter,
                                ) {
                                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Page", tint = palette.text)
                                }
                                Text(
                                    text = "Page ${activeRealPage + 1} of ${pages.size}  •  Ch. ${chapter.chapterIndex + 1u}/${chapter.totalChapters}",
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                IconButton(
                                    onClick = ::turnNextPage,
                                    enabled = activeRealPage + 1 < pages.size || hasNextChapter,
                                ) {
                                    Icon(Icons.Default.ChevronRight, contentDescription = "Next Page", tint = palette.text)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTocSheet && chapter != null) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Table of Contents", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyColumn(modifier = Modifier.height(380.dp)) {
                    items(chaptersToc, key = { it.index.toInt() }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showTocSheet = false
                                    onSelectChapter(item.index, 0.0)
                                }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        ) {
                            Text(
                                text = item.title,
                                fontWeight = if (item.index == chapter.chapterIndex) FontWeight.Bold else FontWeight.Normal,
                                color = if (item.index == chapter.chapterIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Bookmarks (${bookmarks.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                if (bookmarks.isEmpty()) {
                    Text("Tap the center of a page and hit the bookmark icon to save your place.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.height(300.dp)) {
                        items(bookmarks, key = { it.id }) { bm ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showBookmarksSheet = false
                                        onSelectChapter(bm.chapterIndex, bm.scrollOffset)
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(bm.label, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onRemoveBookmark(bm.id) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete bookmark")
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showTypographySheet) {
        ModalBottomSheet(onDismissRequest = { showTypographySheet = false }) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Book Display", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderTheme.entries.forEach { t ->
                        FilterChip(
                            selected = preferences.theme == t,
                            onClick = { onUpdatePreferences { it.copy(theme = t) } },
                            label = { Text(t.name.lowercase().replaceFirstChar { c -> c.uppercase() }) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Font Size: ${preferences.fontSizeSp.toInt()} sp")
                    Row {
                        TextButton(onClick = {
                            onUpdatePreferences { it.copy(fontSizeSp = (it.fontSizeSp - 2f).coerceAtLeast(12f)) }
                        }) { Text("A-") }
                        TextButton(onClick = {
                            onUpdatePreferences { it.copy(fontSizeSp = (it.fontSizeSp + 2f).coerceAtMost(32f)) }
                        }) { Text("A+") }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Line Spacing: ${"%.2f".format(preferences.lineHeightMultiplier)}x")
                    Row {
                        TextButton(onClick = {
                            onUpdatePreferences { it.copy(lineHeightMultiplier = (it.lineHeightMultiplier - 0.1f).coerceAtLeast(1.1f)) }
                        }) { Text("Tighter") }
                        TextButton(onClick = {
                            onUpdatePreferences { it.copy(lineHeightMultiplier = (it.lineHeightMultiplier + 0.1f).coerceAtMost(2.2f)) }
                        }) { Text("Wider") }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun BookPageView(
    bookTitle: String,
    chapterTitle: String,
    chapterIndex: UInt,
    totalChapters: UInt,
    pageIndex: Int,
    totalPagesInChapter: Int,
    slices: List<PageSlice>,
    preferences: ReaderPreferences,
    palette: ReaderPalette,
    onLoadEpubImage: suspend (String) -> ByteArray?,
) {
    val overallPct = if (totalChapters == 0u) 0 else {
        val chFraction = pageToOffset(pageIndex, totalPagesInChapter)
        (((chapterIndex.toDouble() + chFraction) / totalChapters.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 100)
    }
    val singleFullImage = slices.size == 1 && slices[0].kind == BlockKind.IMAGE

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = if (singleFullImage) 12.dp else 24.dp),
    ) {
        // Subtle running book header just like a printed novel page
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (pageIndex == 0) bookTitle else chapterTitle,
                color = palette.secondaryText.copy(alpha = 0.72f),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = if (singleFullImage) Arrangement.Center else Arrangement.spacedBy(12.dp),
        ) {
            slices.forEach { slice ->
                PageSliceItem(
                    slice = slice,
                    fontSizeSp = preferences.fontSizeSp,
                    lineHeightMultiplier = preferences.lineHeightMultiplier,
                    palette = palette,
                    fullPageImage = singleFullImage,
                    onLoadEpubImage = onLoadEpubImage,
                )
            }
        }

        // Subtle running footer with exact page number inside chapter + overall %
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Page ${pageIndex + 1} of $totalPagesInChapter",
                color = palette.secondaryText.copy(alpha = 0.78f),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif),
            )
            Text(
                text = "$overallPct%",
                color = palette.secondaryText.copy(alpha = 0.78f),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif),
            )
        }
    }
}

@Composable
private fun ChapterBoundaryPage(label: String, palette: ReaderPalette) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(color = palette.accent)
        Spacer(Modifier.height(12.dp))
        Text(
            text = label,
            color = palette.secondaryText,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
        )
    }
}

@Composable
private fun PageSliceItem(
    slice: PageSlice,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    palette: ReaderPalette,
    fullPageImage: Boolean = false,
    onLoadEpubImage: suspend (String) -> ByteArray? = { null },
) {
    val style = blockTextStyle(slice.kind, fontSizeSp, lineHeightMultiplier, palette)
    when (slice.kind) {
        BlockKind.IMAGE -> {
            val bitmap by produceState<ImageBitmap?>(initialValue = null, slice.text) {
                value = withContext(Dispatchers.IO) {
                    val bytes = onLoadEpubImage(slice.text) ?: return@withContext null
                    decodeSampledBitmap(bytes, maxDim = 1800)?.asImageBitmap()
                }
            }
            val imgModifier = if (fullPageImage) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 380.dp)
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap!!,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = imgModifier.clip(RoundedCornerShape(6.dp)),
                )
            } else {
                Box(
                    modifier = imgModifier.background(
                        Color.Gray.copy(alpha = 0.12f),
                        RoundedCornerShape(6.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = palette.accent)
                }
            }
        }
        BlockKind.QUOTE -> {
            val accent = palette.accent
            Surface(
                color = palette.quoteBackground,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawLine(
                            color = accent,
                            start = Offset(0f, 0f),
                            end = Offset(0f, size.height),
                            strokeWidth = 8f,
                        )
                    },
            ) {
                Text(
                    text = slice.text,
                    style = style,
                    modifier = Modifier.padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                )
            }
        }
        BlockKind.SEPARATOR -> Text(
            text = slice.text,
            style = style,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
        )
        else -> Text(
            text = slice.text,
            style = style,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun blockTextStyle(
    kind: BlockKind,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    palette: ReaderPalette?,
): TextStyle = when (kind) {
    BlockKind.HEADING1 -> TextStyle(
        color = palette?.text ?: androidx.compose.ui.graphics.Color.Unspecified,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = (fontSizeSp + 6f).sp,
        lineHeight = ((fontSizeSp + 6f) * 1.25f).sp,
    )
    BlockKind.HEADING2 -> TextStyle(
        color = palette?.text ?: androidx.compose.ui.graphics.Color.Unspecified,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = (fontSizeSp + 3f).sp,
        lineHeight = ((fontSizeSp + 3f) * 1.3f).sp,
    )
    BlockKind.QUOTE -> TextStyle(
        color = palette?.text ?: androidx.compose.ui.graphics.Color.Unspecified,
        fontFamily = FontFamily.Serif,
        fontStyle = FontStyle.Italic,
        fontSize = (fontSizeSp - 1f).sp,
        lineHeight = ((fontSizeSp - 1f) * lineHeightMultiplier).sp,
    )
    BlockKind.SEPARATOR -> TextStyle(
        color = palette?.secondaryText ?: androidx.compose.ui.graphics.Color.Unspecified,
        fontFamily = FontFamily.Serif,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.4f).sp,
    )
    BlockKind.PARAGRAPH, BlockKind.IMAGE -> TextStyle(
        color = palette?.text ?: androidx.compose.ui.graphics.Color.Unspecified,
        fontFamily = FontFamily.Serif,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
    )
}

/**
 * Splits a chapter's semantic blocks into screen-fitted pages using [TextMeasurer] so every
 * word is preserved across page turns without vertical scrolling or clipped text.
 */
private fun paginateChapterBlocks(
    blocks: List<ReaderBlock>,
    textMeasurer: TextMeasurer,
    widthPx: Int,
    heightPx: Int,
    density: Density,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
): List<List<PageSlice>> {
    if (blocks.isEmpty()) {
        return listOf(listOf(PageSlice(BlockKind.PARAGRAPH, "")))
    }

    val paragraphGapPx = with(density) { 12.dp.roundToPx() }
    val quoteHorizontalInsetPx = with(density) { 26.dp.roundToPx() }
    val quoteVerticalPadPx = with(density) { 16.dp.roundToPx() }
    val separatorExtraPx = with(density) { 8.dp.roundToPx() }

    val pages = mutableListOf<List<PageSlice>>()
    var currentPage = mutableListOf<PageSlice>()
    var remainingHeight = heightPx

    fun sealPage() {
        if (currentPage.isNotEmpty()) {
            pages.add(currentPage)
            currentPage = mutableListOf()
            remainingHeight = heightPx
        }
    }

    for (block in blocks) {
        if (block.kind == BlockKind.IMAGE) {
            if (currentPage.isNotEmpty() &&
                (currentPage.any { it.kind == BlockKind.IMAGE } || remainingHeight < (heightPx * 0.45f).toInt())
            ) {
                sealPage()
            }
            currentPage.add(PageSlice(BlockKind.IMAGE, block.text))
            remainingHeight -= ((heightPx * 0.60f).toInt() + paragraphGapPx)
            if (remainingHeight <= (heightPx * 0.12f).toInt()) {
                sealPage()
            }
            continue
        }
        val style = blockTextStyle(block.kind, fontSizeSp, lineHeightMultiplier, palette = null)
        val availWidth = if (block.kind == BlockKind.QUOTE) {
            (widthPx - quoteHorizontalInsetPx).coerceAtLeast(80)
        } else {
            widthPx
        }
        val extraVPad = when (block.kind) {
            BlockKind.QUOTE -> quoteVerticalPadPx
            BlockKind.SEPARATOR -> separatorExtraPx
            else -> 0
        }

        var remainingText = block.text
        var guard = 0
        while (remainingText.isNotEmpty() && guard < 200) {
            guard++
            val layout = textMeasurer.measure(
                text = AnnotatedString(remainingText),
                style = style,
                constraints = Constraints(maxWidth = availWidth),
            )
            val totalNeed = layout.size.height + extraVPad

            if (totalNeed <= remainingHeight) {
                currentPage.add(PageSlice(block.kind, remainingText))
                remainingHeight -= (totalNeed + paragraphGapPx)
                break
            }

            val availTextHeight = (remainingHeight - extraVPad).coerceAtLeast(0)
            var fittingLines = 0
            while (fittingLines < layout.lineCount && layout.getLineBottom(fittingLines) <= availTextHeight) {
                fittingLines++
            }

            val minLinesToSplit = if (block.kind == BlockKind.HEADING1 || block.kind == BlockKind.HEADING2) {
                Int.MAX_VALUE // Keep headings whole with the start of the next page when possible.
            } else if (currentPage.isEmpty()) 1 else 2

            if (fittingLines >= minLinesToSplit && layout.lineCount > 1) {
                val endOffset = layout.getLineEnd(fittingLines - 1, visibleEnd = true)
                    .coerceIn(0, remainingText.length)
                if (endOffset in 1 until remainingText.length) {
                    val head = remainingText.substring(0, endOffset).trimEnd()
                    val tail = remainingText.substring(endOffset).trimStart()
                    if (head.isNotEmpty()) {
                        currentPage.add(PageSlice(block.kind, head))
                    }
                    sealPage()
                    remainingText = tail
                    continue
                }
            }

            if (currentPage.isNotEmpty()) {
                sealPage()
                continue
            }

            // Force-place onto an empty page if a single line/word exceeds viewport height.
            currentPage.add(PageSlice(block.kind, remainingText))
            sealPage()
            break
        }
    }

    sealPage()
    return if (pages.isEmpty()) listOf(listOf(PageSlice(BlockKind.PARAGRAPH, ""))) else pages
}

private fun pageToOffset(pageIndex: Int, totalPages: Int): Double {
    if (totalPages <= 1) return 1.0
    return (pageIndex.toDouble() / (totalPages - 1).toDouble()).coerceIn(0.0, 1.0)
}
