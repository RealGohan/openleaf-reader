package com.openleaf.reader.ui.screens

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.openleaf.reader.R
import com.openleaf.reader.VolumeKeyBus
import com.openleaf.reader.ui.theme.ReaderPalette
import com.openleaf.reader.ui.theme.readerPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.openleaf_core.BlockKind
import uniffi.openleaf_core.BookSearchHit
import uniffi.openleaf_core.Bookmark
import uniffi.openleaf_core.ChapterContent
import uniffi.openleaf_core.ChapterSummary
import uniffi.openleaf_core.DictionaryEntry
import uniffi.openleaf_core.Highlight
import uniffi.openleaf_core.HighlightColor
import uniffi.openleaf_core.LibraryBook
import uniffi.openleaf_core.ReaderBlock
import uniffi.openleaf_core.ReaderFontFamily
import uniffi.openleaf_core.ReaderPreferences
import uniffi.openleaf_core.ReaderTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class PageSlice(
    val blockIndex: Int,
    val kind: BlockKind,
    val text: String,
)

private enum class SleepMode(val label: String, val minutes: Int) {
    Off("Off", 0),
    Min15("15m", 15),
    Min30("30m", 30),
    EndOfChapter("End Ch", -1),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    book: LibraryBook,
    chapter: ChapterContent?,
    chaptersToc: List<ChapterSummary>,
    bookmarks: List<Bookmark>,
    highlights: List<Highlight> = emptyList(),
    preferences: ReaderPreferences,
    isLoading: Boolean,
    nextVolume: LibraryBook? = null,
    onOpenNextVolume: (LibraryBook) -> Unit = {},
    onBack: () -> Unit,
    onSelectChapter: (UInt, Double) -> Unit,
    onProgressUpdate: (UInt, Double) -> Unit,
    onRecordSessionSeconds: (String, ULong) -> Unit,
    onAddBookmark: (UInt, Double, String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onAddHighlight: (UInt, Double, String, String, HighlightColor) -> Unit = { _, _, _, _, _ -> },
    onUpdateHighlight: (String, String, HighlightColor) -> Unit = { _, _, _ -> },
    onRemoveHighlight: (String) -> Unit = {},
    onExportHighlightsMarkdown: suspend () -> String = { "" },
    onSearchInBook: suspend (String) -> List<BookSearchHit> = { emptyList() },
    onLookupWord: suspend (String) -> Result<DictionaryEntry> = { Result.failure(Exception("Unavailable")) },
    onUpdatePreferences: ((ReaderPreferences) -> ReaderPreferences) -> Unit,
    onLoadEpubImage: suspend (String) -> ByteArray? = { null },
) {
    val palette = readerPalette(preferences.theme)
    val fontFamily = rememberFontFamily(preferences.fontFamily)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current

    var showChrome by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showNotebookSheet by remember { mutableStateOf(false) }
    var notebookTabIndex by remember { mutableIntStateOf(0) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var showSearchSheet by remember { mutableStateOf(false) }
    var brightnessOverride by remember { mutableFloatStateOf(-1f) }

    // Highlight / Note / Dictionary modal state
    var selectedSlice by remember { mutableStateOf<PageSlice?>(null) }
    var slicePageOffset by remember { mutableStateOf(0.0) }

    // Search sheet state
    var bookSearchQuery by remember(book.id) { mutableStateOf("") }
    var bookSearchHits by remember(book.id) { mutableStateOf<List<BookSearchHit>>(emptyList()) }
    var isSearchingBook by remember { mutableStateOf(false) }

    // TTS Audiobook + Sleep timer state
    var showTtsBar by remember { mutableStateOf(false) }
    var ttsPlaying by remember { mutableStateOf(false) }
    var ttsSpeakBlockIdx by remember { mutableIntStateOf(0) }
    var ttsSpeed by remember { mutableFloatStateOf(1.0f) }
    var sleepMode by remember { mutableStateOf(SleepMode.Off) }
    var sleepSecondsLeft by remember { mutableIntStateOf(0) }
    var ttsReady by remember { mutableStateOf(false) }
    var autoContinueNextChapter by remember { mutableStateOf(false) }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val ttsHolder = remember { arrayOfNulls<TextToSpeech>(1) }

    DisposableEffect(Unit) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine.language = Locale.getDefault()
                ttsReady = true
            }
        }
        ttsHolder[0] = engine
        onDispose {
            runCatching {
                engine.stop()
                engine.shutdown()
            }
            ttsHolder[0] = null
        }
    }

    // Window brightness override cleanly restored on exit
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

    // Disable volume-key capture while any sheet/dialog is open
    val anyModalOpen = showTocSheet || showNotebookSheet || showTypographySheet || showSearchSheet || selectedSlice != null
    val interceptVolume = preferences.volumeKeyPaging && !anyModalOpen
    DisposableEffect(interceptVolume) {
        VolumeKeyBus.interceptEnabled = interceptVolume
        onDispose { VolumeKeyBus.interceptEnabled = false }
    }

    // Track active reading time in 15-second increments so streaks & daily goal update live.
    LaunchedEffect(book.id) {
        while (true) {
            delay(15_000L)
            onRecordSessionSeconds(book.id, 15uL)
        }
    }

    // Sleep timer countdown
    LaunchedEffect(ttsPlaying, sleepSecondsLeft, sleepMode) {
        if (ttsPlaying && sleepMode.minutes > 0 && sleepSecondsLeft > 0) {
            delay(1000L)
            val next = sleepSecondsLeft - 1
            sleepSecondsLeft = next
            if (next <= 0) {
                ttsPlaying = false
                ttsHolder[0]?.stop()
                sleepMode = SleepMode.Off
            }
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
                val marginDp = preferences.marginDp.toInt().coerceIn(12, 48).dp
                val isTwoPageSpread = maxWidth >= 680.dp && preferences.twoPageLandscape
                val gutterPx = if (isTwoPageSpread) with(density) { 18.dp.roundToPx() } else 0
                val horizontalPadPx = with(density) { marginDp.roundToPx() }
                val headerReservePx = with(density) { 42.dp.roundToPx() }
                val footerReservePx = with(density) { 40.dp.roundToPx() }

                val totalViewportW = constraints.maxWidth
                val singleColWidthPx = if (isTwoPageSpread) {
                    (((totalViewportW - gutterPx) / 2) - horizontalPadPx * 2).coerceAtLeast(120)
                } else {
                    (totalViewportW - horizontalPadPx * 2).coerceAtLeast(120)
                }
                val contentHeightPx = (constraints.maxHeight - headerReservePx - footerReservePx).coerceAtLeast(160)

                val pages = remember(
                    chapter.chapterIndex,
                    chapter.blocks,
                    singleColWidthPx,
                    contentHeightPx,
                    preferences.fontSizeSp,
                    preferences.lineHeightMultiplier,
                    preferences.fontFamily,
                ) {
                    paginateChapterBlocks(
                        blocks = chapter.blocks,
                        textMeasurer = textMeasurer,
                        widthPx = singleColWidthPx,
                        heightPx = contentHeightPx,
                        density = density,
                        fontSizeSp = preferences.fontSizeSp,
                        lineHeightMultiplier = preferences.lineHeightMultiplier,
                        fontFamily = fontFamily,
                    )
                }

                val spreadSlots = remember(pages, isTwoPageSpread) {
                    if (isTwoPageSpread) pages.chunked(2) else pages.map { listOf(it) }
                }
                val slotCount = spreadSlots.size.coerceAtLeast(1)

                val hasPrevChapter = chapter.chapterIndex > 0u
                val hasNextChapter = chapter.chapterIndex + 1u < chapter.totalChapters
                val prevOffset = if (hasPrevChapter) 1 else 0
                val totalPagerItems = prevOffset + slotCount + if (hasNextChapter) 1 else 0

                val initialRealPage = remember(chapter.chapterIndex, pages.size) {
                    if (pages.size <= 1) 0
                    else (book.chapterScrollOffset * (pages.size - 1)).roundToInt().coerceIn(0, pages.lastIndex)
                }
                val initialSlot = remember(initialRealPage, isTwoPageSpread, slotCount) {
                    if (isTwoPageSpread) (initialRealPage / 2).coerceIn(0, slotCount - 1)
                    else initialRealPage.coerceIn(0, slotCount - 1)
                }

                val pagerState = rememberPagerState(
                    initialPage = prevOffset + initialSlot,
                    pageCount = { totalPagerItems },
                )

                // Re-sync pager if chapter or pagination changes cleanly.
                LaunchedEffect(chapter.chapterIndex, slotCount, book.chapterScrollOffset) {
                    val curSlot = pagerState.currentPage - prevOffset
                    val expectedPage = if (pages.size <= 1) 0
                    else (book.chapterScrollOffset * (pages.size - 1)).roundToInt().coerceIn(0, pages.lastIndex)
                    val expectedSlot = if (isTwoPageSpread) (expectedPage / 2).coerceIn(0, slotCount - 1) else expectedPage
                    if (curSlot !in 0 until slotCount) {
                        pagerState.scrollToPage(prevOffset + expectedSlot)
                    }
                }

                // Auto-transition smoothly across chapter boundaries when swiping past first/last page.
                LaunchedEffect(pagerState.settledPage, chapter.chapterIndex, pages.size, isTwoPageSpread) {
                    val settled = pagerState.settledPage
                    if (hasPrevChapter && settled == 0) {
                        onSelectChapter(chapter.chapterIndex - 1u, 1.0)
                    } else if (hasNextChapter && settled == prevOffset + slotCount) {
                        onSelectChapter(chapter.chapterIndex + 1u, 0.0)
                    } else {
                        val realSlot = (settled - prevOffset).coerceIn(0, slotCount - 1)
                        val realPage = if (isTwoPageSpread) (realSlot * 2).coerceIn(0, pages.lastIndex) else realSlot
                        onProgressUpdate(chapter.chapterIndex, pageToOffset(realPage, pages.size))
                    }
                }

                val activeSlot = (pagerState.currentPage - prevOffset).coerceIn(0, slotCount - 1)
                val activeRealPage = if (isTwoPageSpread) (activeSlot * 2).coerceIn(0, pages.lastIndex) else activeSlot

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

                // Volume-key page turning
                LaunchedEffect(interceptVolume, chapter.chapterIndex, totalPagerItems) {
                    if (interceptVolume) {
                        VolumeKeyBus.events.collect { delta ->
                            if (delta > 0) turnNextPage() else turnPrevPage()
                        }
                    }
                }

                // TTS chapter start & block-by-block speech synchronization
                LaunchedEffect(chapter.chapterIndex) {
                    if (autoContinueNextChapter && ttsPlaying) {
                        autoContinueNextChapter = false
                        ttsSpeakBlockIdx = 0
                    } else if (!ttsPlaying) {
                        ttsSpeakBlockIdx = 0
                    }
                }

                LaunchedEffect(ttsPlaying, ttsReady, chapter.chapterIndex, ttsSpeakBlockIdx, ttsSpeed) {
                    val tts = ttsHolder[0] ?: return@LaunchedEffect
                    if (!ttsPlaying || !ttsReady) {
                        tts.stop()
                        return@LaunchedEffect
                    }
                    val blocks = chapter.blocks
                    var idx = ttsSpeakBlockIdx
                    while (idx < blocks.size && !isSpeakableBlock(blocks[idx])) {
                        idx++
                    }
                    if (idx >= blocks.size) {
                        if (sleepMode == SleepMode.EndOfChapter) {
                            ttsPlaying = false
                            sleepMode = SleepMode.Off
                        } else if (hasNextChapter) {
                            autoContinueNextChapter = true
                            onSelectChapter(chapter.chapterIndex + 1u, 0.0)
                        } else {
                            ttsPlaying = false
                        }
                        return@LaunchedEffect
                    }
                    if (idx != ttsSpeakBlockIdx) {
                        ttsSpeakBlockIdx = idx
                        return@LaunchedEffect
                    }

                    // Auto-turn page to match currently spoken block
                    val pageForBlock = pages.indexOfFirst { pg -> pg.any { it.blockIndex == idx } }
                    if (pageForBlock >= 0) {
                        val slotForBlock = if (isTwoPageSpread) pageForBlock / 2 else pageForBlock
                        if (pagerState.currentPage != prevOffset + slotForBlock) {
                            scope.launch { pagerState.animateScrollToPage(prevOffset + slotForBlock) }
                        }
                    }

                    val expectedUtteranceId = "u_${chapter.chapterIndex}_$idx"
                    tts.setSpeechRate(ttsSpeed)
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            if (utteranceId == expectedUtteranceId) {
                                mainHandler.post {
                                    if (ttsPlaying) {
                                        ttsSpeakBlockIdx = idx + 1
                                    }
                                }
                            }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {}
                    })
                    tts.speak(blocks[idx].text, TextToSpeech.QUEUE_FLUSH, null, expectedUtteranceId)
                }

                val chapterHighlights = remember(highlights, chapter.chapterIndex) {
                    highlights.filter { it.chapterIndex == chapter.chapterIndex }
                }

                fun handleWindowTapX(winX: Float) {
                    val w = totalViewportW.toFloat().coerceAtLeast(1f)
                    when {
                        winX < w * 0.30f -> turnPrevPage()
                        winX > w * 0.70f -> turnNextPage()
                        else -> showChrome = !showChrome
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(chapter.chapterIndex, slotCount, isTwoPageSpread) {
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
                                val scale = lerp(1f, 0.965f, absOffset)
                                scaleX = scale
                                scaleY = scale
                                alpha = lerp(1f, 0.72f, absOffset)
                                translationX = if (pageOffset > 0f) -size.width * 0.08f * absOffset else 0f
                            }
                            .background(palette.background),
                    ) {
                        if (hasPrevChapter && pagerIdx == 0) {
                            ChapterBoundaryPage(label = "Turning back to previous chapter...", palette = palette, fontFamily = fontFamily)
                        } else if (hasNextChapter && pagerIdx == prevOffset + slotCount) {
                            ChapterBoundaryPage(label = "Continuing to next chapter...", palette = palette, fontFamily = fontFamily)
                        } else {
                            val slotIdx = (pagerIdx - prevOffset).coerceIn(0, slotCount - 1)
                            val pair = spreadSlots[slotIdx]
                            if (isTwoPageSpread) {
                                val leftIdx = slotIdx * 2
                                val rightIdx = leftIdx + 1
                                Row(modifier = Modifier.fillMaxSize()) {
                                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                        BookPageView(
                                            bookTitle = book.title,
                                            chapterTitle = chapter.title,
                                            chapterIndex = chapter.chapterIndex,
                                            totalChapters = chapter.totalChapters,
                                            pageIndex = leftIdx,
                                            totalPagesInChapter = pages.size,
                                            slices = pair[0],
                                            preferences = preferences,
                                            fontFamily = fontFamily,
                                            marginDp = marginDp,
                                            palette = palette,
                                            chapterHighlights = chapterHighlights,
                                            speakingBlockIndex = if (ttsPlaying) ttsSpeakBlockIdx else -1,
                                            onLoadEpubImage = onLoadEpubImage,
                                            onWindowTapX = ::handleWindowTapX,
                                            onLongPressSlice = { sl ->
                                                slicePageOffset = pageToOffset(leftIdx, pages.size)
                                                selectedSlice = sl
                                            },
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .fillMaxHeight()
                                            .padding(vertical = 28.dp)
                                            .background(palette.secondaryText.copy(alpha = 0.2f)),
                                    )
                                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                        if (pair.size > 1) {
                                            BookPageView(
                                                bookTitle = book.title,
                                                chapterTitle = chapter.title,
                                                chapterIndex = chapter.chapterIndex,
                                                totalChapters = chapter.totalChapters,
                                                pageIndex = rightIdx,
                                                totalPagesInChapter = pages.size,
                                                slices = pair[1],
                                                preferences = preferences,
                                                fontFamily = fontFamily,
                                                marginDp = marginDp,
                                                palette = palette,
                                                chapterHighlights = chapterHighlights,
                                                speakingBlockIndex = if (ttsPlaying) ttsSpeakBlockIdx else -1,
                                                onLoadEpubImage = onLoadEpubImage,
                                                onWindowTapX = ::handleWindowTapX,
                                                onLongPressSlice = { sl ->
                                                    slicePageOffset = pageToOffset(rightIdx, pages.size)
                                                    selectedSlice = sl
                                                },
                                            )
                                        }
                                    }
                                }
                            } else {
                                BookPageView(
                                    bookTitle = book.title,
                                    chapterTitle = chapter.title,
                                    chapterIndex = chapter.chapterIndex,
                                    totalChapters = chapter.totalChapters,
                                    pageIndex = slotIdx,
                                    totalPagesInChapter = pages.size,
                                    slices = pair[0],
                                    preferences = preferences,
                                    fontFamily = fontFamily,
                                    marginDp = marginDp,
                                    palette = palette,
                                    chapterHighlights = chapterHighlights,
                                    speakingBlockIndex = if (ttsPlaying) ttsSpeakBlockIdx else -1,
                                    onLoadEpubImage = onLoadEpubImage,
                                    onWindowTapX = ::handleWindowTapX,
                                    onLongPressSlice = { sl ->
                                        slicePageOffset = pageToOffset(slotIdx, pages.size)
                                        selectedSlice = sl
                                    },
                                )
                            }
                        }
                    }
                }

                // Continue to Next Volume pill when reaching the end of the final chapter
                val atVeryEnd = !hasNextChapter && activeRealPage >= pages.lastIndex
                if (nextVolume != null && atVeryEnd && !showTtsBar) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = if (showChrome) 110.dp else 46.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Continue Series", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = nextVolume.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Button(onClick = { onOpenNextVolume(nextVolume) }) {
                                Text("Next")
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                // Minimal Kindle-style overlay chrome toggled by tapping center of page.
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
                            IconButton(onClick = { showSearchSheet = true }) {
                                Icon(Icons.Default.Search, contentDescription = "Search inside book", tint = palette.text)
                            }
                            IconButton(onClick = {
                                showTtsBar = !showTtsBar
                                if (showTtsBar && !ttsPlaying) {
                                    val firstOnPage = pages.getOrNull(activeRealPage)?.firstOrNull()?.blockIndex ?: 0
                                    ttsSpeakBlockIdx = firstOnPage.coerceAtLeast(0)
                                }
                            }) {
                                Icon(
                                    Icons.Default.Headphones,
                                    contentDescription = "Read Aloud (TTS)",
                                    tint = if (ttsPlaying || showTtsBar) palette.accent else palette.text,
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
                            IconButton(onClick = { showNotebookSheet = true }) {
                                Icon(Icons.Default.Bookmarks, contentDescription = "Bookmarks & Highlights", tint = palette.text)
                            }
                            IconButton(onClick = { showTypographySheet = true }) {
                                Icon(Icons.Default.TextFields, contentDescription = "Display", tint = palette.text)
                            }
                        }
                    }
                }

                // TTS Audiobook Mini-Player Bar
                AnimatedVisibility(
                    visible = showTtsBar,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (showChrome) 96.dp else 12.dp, start = 12.dp, end = 12.dp),
                ) {
                    Surface(
                        color = palette.chromeBackground.copy(alpha = 0.98f),
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = {
                                        ttsSpeakBlockIdx = (ttsSpeakBlockIdx - 1).coerceAtLeast(0)
                                    }) {
                                        Icon(Icons.Default.SkipPrevious, contentDescription = "Prev Paragraph", tint = palette.text)
                                    }
                                    IconButton(onClick = {
                                        if (ttsPlaying) {
                                            ttsPlaying = false
                                        } else {
                                            if (ttsSpeakBlockIdx !in 0 until chapter.blocks.size) {
                                                ttsSpeakBlockIdx = pages.getOrNull(activeRealPage)?.firstOrNull()?.blockIndex ?: 0
                                            }
                                            ttsPlaying = true
                                        }
                                    }) {
                                        Icon(
                                            if (ttsPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = if (ttsPlaying) "Pause" else "Play",
                                            tint = palette.accent,
                                        )
                                    }
                                    IconButton(onClick = {
                                        ttsSpeakBlockIdx = (ttsSpeakBlockIdx + 1).coerceAtMost(chapter.blocks.lastIndex.coerceAtLeast(0))
                                    }) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Next Paragraph", tint = palette.text)
                                    }
                                }

                                val sleepText = when {
                                    sleepMode.minutes > 0 && sleepSecondsLeft > 0 ->
                                        "Sleep ${sleepSecondsLeft / 60}:${"%02d".format(sleepSecondsLeft % 60)}"
                                    sleepMode == SleepMode.EndOfChapter -> "Sleep: End Ch."
                                    else -> "Read Aloud"
                                }
                                Text(
                                    text = sleepText,
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.labelMedium,
                                )

                                IconButton(onClick = {
                                    ttsPlaying = false
                                    showTtsBar = false
                                    sleepMode = SleepMode.Off
                                    sleepSecondsLeft = 0
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = "Close TTS", tint = palette.secondaryText)
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                listOf(0.8f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                    FilterChip(
                                        selected = abs(ttsSpeed - spd) < 0.05f,
                                        onClick = { ttsSpeed = spd },
                                        label = { Text("${spd}x", style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                                SleepMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = sleepMode == mode,
                                        onClick = {
                                            sleepMode = mode
                                            sleepSecondsLeft = if (mode.minutes > 0) mode.minutes * 60 else 0
                                        },
                                        label = { Text("Zzz ${mode.label}", style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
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
                            if (slotCount > 1) {
                                Slider(
                                    value = activeSlot.toFloat(),
                                    onValueChange = { target ->
                                        val s = target.roundToInt().coerceIn(0, slotCount - 1)
                                        scope.launch { pagerState.scrollToPage(prevOffset + s) }
                                    },
                                    valueRange = 0f..(slotCount - 1).toFloat(),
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
                                    enabled = activeSlot > 0 || hasPrevChapter,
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
                                    enabled = activeSlot + 1 < slotCount || hasNextChapter,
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

    // Long-press Passage Action Sheet (Highlight Color + Note + Word Dictionary Lookup)
    val sheetSlice = selectedSlice
    if (sheetSlice != null && chapter != null) {
        var sheetTab by remember(sheetSlice) { mutableIntStateOf(0) }
        var excerptInput by remember(sheetSlice) { mutableStateOf(sheetSlice.text) }
        var noteInput by remember(sheetSlice) { mutableStateOf("") }
        var pickedColor by remember(sheetSlice) { mutableStateOf(HighlightColor.YELLOW) }

        val candidateWords = remember(sheetSlice.text) {
            Regex("[A-Za-z][A-Za-z'-]{1,24}")
                .findAll(sheetSlice.text)
                .map { it.value }
                .distinctBy { it.lowercase() }
                .take(32)
                .toList()
        }
        var dictWordInput by remember(sheetSlice) { mutableStateOf(candidateWords.firstOrNull().orEmpty()) }
        var dictLoading by remember(sheetSlice) { mutableStateOf(false) }
        var dictEntry by remember(sheetSlice) { mutableStateOf<DictionaryEntry?>(null) }
        var dictError by remember(sheetSlice) { mutableStateOf<String?>(null) }

        fun runDefine(word: String) {
            val clean = word.trim()
            if (clean.isEmpty()) return
            dictWordInput = clean
            dictLoading = true
            dictError = null
            scope.launch {
                onLookupWord(clean)
                    .onSuccess { entry ->
                        dictEntry = entry
                        dictLoading = false
                    }
                    .onFailure { e ->
                        dictEntry = null
                        dictError = e.message ?: "Definition not found"
                        dictLoading = false
                    }
            }
        }

        ModalBottomSheet(onDismissRequest = { selectedSlice = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TabRow(selectedTabIndex = sheetTab) {
                    Tab(selected = sheetTab == 0, onClick = { sheetTab = 0 }, text = { Text("Highlight & Note") })
                    Tab(
                        selected = sheetTab == 1,
                        onClick = {
                            sheetTab = 1
                            if (dictEntry == null && !dictLoading && dictWordInput.isNotBlank()) {
                                runDefine(dictWordInput)
                            }
                        },
                        text = { Text("Dictionary") },
                    )
                }

                if (sheetTab == 0) {
                    OutlinedTextField(
                        value = excerptInput,
                        onValueChange = { excerptInput = it },
                        label = { Text("Selected Excerpt (edit to narrow)") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HighlightColor.entries.forEach { hc ->
                            FilterChip(
                                selected = pickedColor == hc,
                                onClick = { pickedColor = hc },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .background(highlightSwatchColor(hc), RoundedCornerShape(3.dp)),
                                    )
                                },
                                label = { Text(hc.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("Margin Note (optional)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = {
                                if (excerptInput.isNotBlank()) {
                                    onAddHighlight(
                                        chapter.chapterIndex,
                                        slicePageOffset,
                                        excerptInput.trim(),
                                        noteInput.trim(),
                                        pickedColor,
                                    )
                                    selectedSlice = null
                                }
                            },
                        ) {
                            Text("Save Highlight")
                        }
                    }
                } else {
                    Text("Tap any word to define (cached offline once fetched):", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        candidateWords.forEach { w ->
                            FilterChip(
                                selected = dictWordInput.equals(w, ignoreCase = true),
                                onClick = { runDefine(w) },
                                label = { Text(w) },
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = dictWordInput,
                            onValueChange = { dictWordInput = it },
                            label = { Text("Word") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { runDefine(dictWordInput) }, enabled = !dictLoading) {
                            Text("Define")
                        }
                    }
                    if (dictLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    } else if (dictError != null) {
                        Text(dictError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else if (dictEntry != null) {
                        val e = dictEntry!!
                        Surface(
                            tonalElevation = 1.dp,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "${e.word} ${e.phonetic.orEmpty()} (${e.partOfSpeech})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                e.definitions.forEachIndexed { idx, def ->
                                    Text("${idx + 1}. $def", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // Table of Contents Sheet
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

    // In-Book Full-Text Search Sheet
    if (showSearchSheet && chapter != null) {
        ModalBottomSheet(onDismissRequest = { showSearchSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Search Inside Book", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = bookSearchQuery,
                        onValueChange = { bookSearchQuery = it },
                        placeholder = { Text("Find quote, character, or keyword...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val q = bookSearchQuery.trim()
                            if (q.isNotEmpty()) {
                                isSearchingBook = true
                                scope.launch {
                                    bookSearchHits = onSearchInBook(q)
                                    isSearchingBook = false
                                }
                            }
                        },
                        enabled = !isSearchingBook && bookSearchQuery.isNotBlank(),
                    ) {
                        Text("Find")
                    }
                }

                if (isSearchingBook) {
                    Box(modifier = Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(modifier = Modifier.height(320.dp)) {
                        if (bookSearchHits.isEmpty() && bookSearchQuery.isNotBlank()) {
                            item {
                                Text(
                                    text = "Tap Find to search across all chapters.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(bookSearchHits) { hit ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showSearchSheet = false
                                            onSelectChapter(hit.chapterIndex, hit.scrollOffset)
                                        }
                                        .padding(vertical = 10.dp),
                                ) {
                                    Text(
                                        text = hit.chapterTitle,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(hit.snippet, style = MaterialTheme.typography.bodySmall)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    // Notebook Sheet (Bookmarks + Highlights & Notes + Export Markdown)
    if (showNotebookSheet) {
        ModalBottomSheet(onDismissRequest = { showNotebookSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Reader Notebook", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (highlights.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                val md = onExportHighlightsMarkdown()
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "${book.title} — Notes")
                                    putExtra(Intent.EXTRA_TEXT, md)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Export Highlights as Markdown"))
                            }
                        }) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export .md")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TabRow(selectedTabIndex = notebookTabIndex) {
                    Tab(selected = notebookTabIndex == 0, onClick = { notebookTabIndex = 0 }, text = { Text("Bookmarks (${bookmarks.size})") })
                    Tab(selected = notebookTabIndex == 1, onClick = { notebookTabIndex = 1 }, text = { Text("Highlights (${highlights.size})") })
                }
                Spacer(Modifier.height(10.dp))

                if (notebookTabIndex == 0) {
                    if (bookmarks.isEmpty()) {
                        Text(
                            "No bookmarks yet. Tap the bookmark icon in the top bar while reading.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LazyColumn(modifier = Modifier.height(300.dp)) {
                            items(bookmarks, key = { it.id }) { bm ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showNotebookSheet = false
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
                } else {
                    if (highlights.isEmpty()) {
                        Text(
                            "Long-press any paragraph while reading to highlight passages, write notes, or define words.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LazyColumn(modifier = Modifier.height(320.dp)) {
                            items(highlights, key = { it.id }) { hl ->
                                Surface(
                                    color = highlightTintColor(hl.color),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clickable {
                                            showNotebookSheet = false
                                            onSelectChapter(hl.chapterIndex, hl.scrollOffset)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Chapter ${hl.chapterIndex + 1u}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                text = "\"${hl.excerpt}\"",
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (hl.note.isNotBlank()) {
                                                Text(
                                                    text = "Note: ${hl.note}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontStyle = FontStyle.Italic,
                                                    modifier = Modifier.padding(top = 4.dp),
                                                )
                                            }
                                        }
                                        IconButton(onClick = { onRemoveHighlight(hl.id) }) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete highlight")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // Expanded Typography, Font, Margins, Brightness & Hardware Sheet
    if (showTypographySheet) {
        ModalBottomSheet(onDismissRequest = { showTypographySheet = false }) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Book Display", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                Text("Theme", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReaderTheme.entries.forEach { t ->
                        FilterChip(
                            selected = preferences.theme == t,
                            onClick = { onUpdatePreferences { it.copy(theme = t) } },
                            label = { Text(t.name.lowercase().replaceFirstChar { c -> c.uppercase() }) },
                        )
                    }
                }

                Text("Typeface", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        ReaderFontFamily.SERIF to "Serif",
                        ReaderFontFamily.SANS to "Sans",
                        ReaderFontFamily.MONO to "Mono",
                        ReaderFontFamily.LEXEND to "Lexend",
                    ).forEach { (ff, label) ->
                        FilterChip(
                            selected = preferences.fontFamily == ff,
                            onClick = { onUpdatePreferences { it.copy(fontFamily = ff) } },
                            label = { Text(label) },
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
                    Text("Line Spacing: ${"%.1f".format(preferences.lineHeightMultiplier)}x")
                    Row {
                        TextButton(onClick = {
                            onUpdatePreferences { it.copy(lineHeightMultiplier = (it.lineHeightMultiplier - 0.1f).coerceAtLeast(1.1f)) }
                        }) { Text("Tighter") }
                        TextButton(onClick = {
                            onUpdatePreferences { it.copy(lineHeightMultiplier = (it.lineHeightMultiplier + 0.1f).coerceAtMost(2.2f)) }
                        }) { Text("Wider") }
                    }
                }

                Text("Margins", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(14u to "Narrow", 24u to "Normal", 36u to "Wide").forEach { (dpVal, lbl) ->
                        FilterChip(
                            selected = preferences.marginDp == dpVal,
                            onClick = { onUpdatePreferences { it.copy(marginDp = dpVal) } },
                            label = { Text(lbl) },
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Brightness6, contentDescription = "Brightness", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Slider(
                        value = if (brightnessOverride < 0f) 0.5f else brightnessOverride,
                        onValueChange = { brightnessOverride = it.coerceIn(0.05f, 1f) },
                        valueRange = 0.05f..1f,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Volume Key Page Turn")
                    Switch(
                        checked = preferences.volumeKeyPaging,
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(volumeKeyPaging = checked) }
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("2-Page Spread (Landscape)")
                    Switch(
                        checked = preferences.twoPageLandscape,
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(twoPageLandscape = checked) }
                        },
                    )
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
    fontFamily: FontFamily,
    marginDp: Dp,
    palette: ReaderPalette,
    chapterHighlights: List<Highlight>,
    speakingBlockIndex: Int,
    onLoadEpubImage: suspend (String) -> ByteArray?,
    onWindowTapX: (Float) -> Unit,
    onLongPressSlice: (PageSlice) -> Unit,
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
            .padding(horizontal = if (singleFullImage) 12.dp else marginDp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (pageIndex == 0) bookTitle else chapterTitle,
                color = palette.secondaryText.copy(alpha = 0.72f),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = fontFamily),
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
                    fontFamily = fontFamily,
                    palette = palette,
                    chapterHighlights = chapterHighlights,
                    isSpeaking = speakingBlockIndex >= 0 && slice.blockIndex == speakingBlockIndex,
                    fullPageImage = singleFullImage,
                    onLoadEpubImage = onLoadEpubImage,
                    onWindowTapX = onWindowTapX,
                    onLongPress = { onLongPressSlice(slice) },
                )
            }
        }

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
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = fontFamily),
            )
            Text(
                text = "$overallPct%",
                color = palette.secondaryText.copy(alpha = 0.78f),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = fontFamily),
            )
        }
    }
}

@Composable
private fun ChapterBoundaryPage(label: String, palette: ReaderPalette, fontFamily: FontFamily) {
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
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamily),
        )
    }
}

@Composable
private fun PageSliceItem(
    slice: PageSlice,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    fontFamily: FontFamily,
    palette: ReaderPalette,
    chapterHighlights: List<Highlight>,
    isSpeaking: Boolean,
    fullPageImage: Boolean = false,
    onLoadEpubImage: suspend (String) -> ByteArray? = { null },
    onWindowTapX: (Float) -> Unit = {},
    onLongPress: () -> Unit = {},
) {
    val style = blockTextStyle(slice.kind, fontSizeSp, lineHeightMultiplier, fontFamily, palette)
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val interactMod = if (slice.kind == BlockKind.IMAGE || slice.kind == BlockKind.SEPARATOR) {
        Modifier
    } else {
        Modifier
            .onGloballyPositioned { coords = it }
            .pointerInput(slice.text) {
                detectTapGestures(
                    onLongPress = { onLongPress() },
                    onTap = { tap ->
                        val winX = coords?.localToWindow(tap)?.x ?: tap.x
                        onWindowTapX(winX)
                    },
                )
            }
    }

    val speakingTint = if (isSpeaking) palette.accent.copy(alpha = 0.16f) else Color.Transparent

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
                    modifier = imgModifier.background(Color.Gray.copy(alpha = 0.12f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = palette.accent)
                }
            }
        }
        BlockKind.QUOTE -> {
            val accent = palette.accent
            Surface(
                color = if (isSpeaking) speakingTint else palette.quoteBackground,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(interactMod)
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
                    text = buildHighlightedText(slice.text, chapterHighlights),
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
            text = buildHighlightedText(slice.text, chapterHighlights),
            style = style,
            modifier = Modifier
                .fillMaxWidth()
                .background(speakingTint, RoundedCornerShape(4.dp))
                .then(interactMod),
        )
    }
}

private fun buildHighlightedText(text: String, highlights: List<Highlight>): AnnotatedString {
    if (highlights.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        val lowSlice = text.lowercase()
        for (hl in highlights) {
            val ex = hl.excerpt.trim()
            if (ex.length < 3) continue
            val lowEx = ex.lowercase()
            val tint = highlightTintColor(hl.color)
            if (lowEx.contains(lowSlice) && lowSlice.length >= 12) {
                addStyle(SpanStyle(background = tint), 0, text.length)
            } else {
                var idx = lowSlice.indexOf(lowEx)
                while (idx >= 0) {
                    addStyle(SpanStyle(background = tint), idx, (idx + ex.length).coerceAtMost(text.length))
                    idx = lowSlice.indexOf(lowEx, idx + ex.length)
                }
            }
        }
    }
}

private fun rememberFontFamily(ff: ReaderFontFamily): FontFamily = when (ff) {
    ReaderFontFamily.SERIF -> FontFamily.Serif
    ReaderFontFamily.SANS -> FontFamily.SansSerif
    ReaderFontFamily.MONO -> FontFamily.Monospace
    ReaderFontFamily.LEXEND -> FontFamily(Font(R.font.lexend_regular))
}

private fun highlightTintColor(color: HighlightColor): Color = when (color) {
    HighlightColor.YELLOW -> Color(0x55FFD54F)
    HighlightColor.MINT -> Color(0x5581C784)
    HighlightColor.PINK -> Color(0x55F06292)
    HighlightColor.BLUE -> Color(0x5564B5F6)
}

private fun highlightSwatchColor(color: HighlightColor): Color = when (color) {
    HighlightColor.YELLOW -> Color(0xFFFFD54F)
    HighlightColor.MINT -> Color(0xFF81C784)
    HighlightColor.PINK -> Color(0xFFF06292)
    HighlightColor.BLUE -> Color(0xFF64B5F6)
}

private fun isSpeakableBlock(block: ReaderBlock): Boolean =
    block.kind != BlockKind.IMAGE && block.kind != BlockKind.SEPARATOR && block.text.isNotBlank()

private fun blockTextStyle(
    kind: BlockKind,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    fontFamily: FontFamily,
    palette: ReaderPalette?,
): TextStyle = when (kind) {
    BlockKind.HEADING1 -> TextStyle(
        color = palette?.text ?: Color.Unspecified,
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = (fontSizeSp + 7f).sp,
        lineHeight = ((fontSizeSp + 7f) * 1.25f).sp,
    )
    BlockKind.HEADING2 -> TextStyle(
        color = palette?.text ?: Color.Unspecified,
        fontFamily = fontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = (fontSizeSp + 3f).sp,
        lineHeight = ((fontSizeSp + 3f) * 1.3f).sp,
    )
    BlockKind.QUOTE -> TextStyle(
        color = palette?.text ?: Color.Unspecified,
        fontFamily = fontFamily,
        fontStyle = FontStyle.Italic,
        fontSize = (fontSizeSp - 1f).sp,
        lineHeight = ((fontSizeSp - 1f) * lineHeightMultiplier).sp,
    )
    BlockKind.SEPARATOR -> TextStyle(
        color = palette?.secondaryText ?: Color.Unspecified,
        fontFamily = fontFamily,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.4f).sp,
    )
    BlockKind.PARAGRAPH, BlockKind.IMAGE -> TextStyle(
        color = palette?.text ?: Color.Unspecified,
        fontFamily = fontFamily,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
    )
}

private fun paginateChapterBlocks(
    blocks: List<ReaderBlock>,
    textMeasurer: TextMeasurer,
    widthPx: Int,
    heightPx: Int,
    density: Density,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    fontFamily: FontFamily,
): List<List<PageSlice>> {
    if (blocks.isEmpty()) {
        return listOf(listOf(PageSlice(0, BlockKind.PARAGRAPH, "")))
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

    for ((blockIndex, block) in blocks.withIndex()) {
        if (block.kind == BlockKind.IMAGE) {
            if (currentPage.isNotEmpty() &&
                (currentPage.any { it.kind == BlockKind.IMAGE } || remainingHeight < (heightPx * 0.45f).toInt())
            ) {
                sealPage()
            }
            currentPage.add(PageSlice(blockIndex, BlockKind.IMAGE, block.text))
            remainingHeight -= ((heightPx * 0.60f).toInt() + paragraphGapPx)
            if (remainingHeight <= (heightPx * 0.12f).toInt()) {
                sealPage()
            }
            continue
        }
        val style = blockTextStyle(block.kind, fontSizeSp, lineHeightMultiplier, fontFamily, palette = null)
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
                currentPage.add(PageSlice(blockIndex, block.kind, remainingText))
                remainingHeight -= (totalNeed + paragraphGapPx)
                break
            }

            val availTextHeight = (remainingHeight - extraVPad).coerceAtLeast(0)
            var fittingLines = 0
            while (fittingLines < layout.lineCount && layout.getLineBottom(fittingLines) <= availTextHeight) {
                fittingLines++
            }

            val minLinesToSplit = if (block.kind == BlockKind.HEADING1 || block.kind == BlockKind.HEADING2) {
                Int.MAX_VALUE
            } else if (currentPage.isEmpty()) 1 else 2

            if (fittingLines >= minLinesToSplit && layout.lineCount > 1) {
                val endOffset = layout.getLineEnd(fittingLines - 1, visibleEnd = true)
                    .coerceIn(0, remainingText.length)
                if (endOffset in 1 until remainingText.length) {
                    val head = remainingText.substring(0, endOffset).trimEnd()
                    val tail = remainingText.substring(endOffset).trimStart()
                    if (head.isNotEmpty()) {
                        currentPage.add(PageSlice(blockIndex, block.kind, head))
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

            currentPage.add(PageSlice(blockIndex, block.kind, remainingText))
            sealPage()
            break
        }
    }

    sealPage()
    return if (pages.isEmpty()) listOf(listOf(PageSlice(0, BlockKind.PARAGRAPH, ""))) else pages
}

private fun pageToOffset(pageIndex: Int, totalPages: Int): Double {
    if (totalPages <= 1) return 1.0
    return (pageIndex.toDouble() / (totalPages - 1).toDouble()).coerceIn(0.0, 1.0)
}
