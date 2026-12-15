package com.openleaf.reader.ui.screens

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openleaf.reader.VolumeKeyBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.openleaf_core.LibraryBook
import uniffi.openleaf_core.ReaderPreferences
import java.io.File
import kotlin.math.roundToInt

private enum class PdfDisplayFilter(val label: String) {
    Day("Day"),
    Night("Night"),
    Sepia("Sepia"),
}

@Composable
fun PdfReaderScreen(
    book: LibraryBook,
    preferences: ReaderPreferences? = null,
    onBack: () -> Unit,
    onProgressUpdate: (UInt, Double, UInt?) -> Unit,
    onRecordSessionSeconds: (String, ULong) -> Unit,
    onAddBookmark: (UInt, Double, String) -> Unit,
) {
    var pdfError by remember { mutableStateOf<String?>(null) }
    var showChrome by remember { mutableStateOf(true) }
    var displayFilter by remember { mutableStateOf(PdfDisplayFilter.Day) }
    var cropMargins by remember { mutableStateOf(false) }
    var brightnessOverride by remember { mutableFloatStateOf(-1f) }
    val renderMutex = remember { Mutex() }
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    val volumePaging = preferences?.volumeKeyPaging ?: true
    DisposableEffect(volumePaging) {
        VolumeKeyBus.interceptEnabled = volumePaging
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

    val rendererHolder = remember(book.filePath) {
        runCatching {
            val pfd = ParcelFileDescriptor.open(File(book.filePath), ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            pfd to renderer
        }.onFailure { pdfError = it.message }.getOrNull()
    }

    DisposableEffect(rendererHolder) {
        onDispose {
            rendererHolder?.second?.close()
            rendererHolder?.first?.close()
        }
    }

    LaunchedEffect(book.id) {
        while (true) {
            delay(15_000L)
            onRecordSessionSeconds(book.id, 15uL)
        }
    }

    val totalPages = rendererHolder?.second?.pageCount?.coerceAtLeast(1) ?: 1
    val initialPage = book.currentChapter.toInt().coerceIn(0, totalPages - 1)
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { totalPages })

    LaunchedEffect(volumePaging, totalPages) {
        if (volumePaging) {
            VolumeKeyBus.events.collect { delta ->
                val target = (pagerState.currentPage + delta).coerceIn(0, totalPages - 1)
                if (target != pagerState.currentPage) {
                    scope.launch { pagerState.animateScrollToPage(target) }
                }
            }
        }
    }

    LaunchedEffect(pagerState.settledPage, totalPages) {
        if (rendererHolder != null) {
            onProgressUpdate(pagerState.settledPage.toUInt(), 1.0, totalPages.toUInt())
        }
    }

    val activeColorFilter = remember(displayFilter) {
        when (displayFilter) {
            PdfDisplayFilter.Day -> null
            PdfDisplayFilter.Night -> ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
            PdfDisplayFilter.Sepia -> ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        0.95f, 0f, 0f, 0f, 8f,
                        0f, 0.87f, 0f, 0f, 4f,
                        0f, 0f, 0.72f, 0f, -8f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (displayFilter == PdfDisplayFilter.Night) Color.Black else Color(0xFF141414))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        if (pdfError != null) {
            Text(
                text = "Unable to open PDF: $pdfError",
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp),
            )
        } else if (rendererHolder != null) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { pageIndex ->
                PdfPageCanvas(
                    renderer = rendererHolder.second,
                    renderMutex = renderMutex,
                    pageIndex = pageIndex,
                    cropMargins = cropMargins,
                    colorFilter = activeColorFilter,
                    onTapLeft = {
                        if (pagerState.currentPage > 0) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                        }
                    },
                    onTapRight = {
                        if (pagerState.currentPage + 1 < totalPages) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        }
                    },
                    onTapCenter = { showChrome = !showChrome },
                )
            }
        }

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(color = Color(0xEE222222), shadowElevation = 4.dp) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        Text(
                            text = book.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            onAddBookmark(pagerState.currentPage.toUInt(), 1.0, "Page ${pagerState.currentPage + 1}")
                        }) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark Page", tint = Color.White)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PdfDisplayFilter.entries.forEach { mode ->
                            FilterChip(
                                selected = displayFilter == mode,
                                onClick = { displayFilter = mode },
                                leadingIcon = if (mode == PdfDisplayFilter.Night) {
                                    { Icon(Icons.Default.Contrast, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    labelColor = Color.White.copy(alpha = 0.85f),
                                ),
                            )
                        }
                        FilterChip(
                            selected = cropMargins,
                            onClick = { cropMargins = !cropMargins },
                            leadingIcon = {
                                Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Crop", style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = Color.White.copy(alpha = 0.85f),
                            ),
                        )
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
            Surface(color = Color(0xEE222222), shadowElevation = 4.dp) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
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
                        Slider(
                            value = pagerState.currentPage.toFloat(),
                            onValueChange = { v ->
                                val target = v.roundToInt().coerceIn(0, totalPages - 1)
                                scope.launch { pagerState.scrollToPage(target) }
                            },
                            valueRange = 0f..(totalPages - 1).toFloat(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                if (pagerState.currentPage > 0) {
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                                }
                            },
                            enabled = pagerState.currentPage > 0,
                        ) {
                            Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Page", tint = Color.White)
                        }
                        Text(
                            text = "Page ${pagerState.currentPage + 1} / $totalPages",
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        IconButton(
                            onClick = {
                                if (pagerState.currentPage + 1 < totalPages) {
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                                }
                            },
                            enabled = pagerState.currentPage + 1 < totalPages,
                        ) {
                            Icon(Icons.Default.ChevronRight, contentDescription = "Next Page", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCanvas(
    renderer: PdfRenderer,
    renderMutex: Mutex,
    pageIndex: Int,
    cropMargins: Boolean,
    colorFilter: ColorFilter?,
    onTapLeft: () -> Unit,
    onTapRight: () -> Unit,
    onTapCenter: () -> Unit,
) {
    var bitmap by remember(pageIndex, cropMargins) { mutableStateOf<Bitmap?>(null) }
    var zoom by remember(pageIndex) { mutableFloatStateOf(1f) }
    var panX by remember(pageIndex) { mutableFloatStateOf(0f) }
    var panY by remember(pageIndex) { mutableFloatStateOf(0f) }

    LaunchedEffect(renderer, pageIndex, cropMargins) {
        bitmap = withContext(Dispatchers.IO) {
            renderMutex.withLock {
                renderer.openPage(pageIndex).use { page ->
                    val scale = 2
                    val bmp = Bitmap.createBitmap(page.width * scale, page.height * scale, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    if (cropMargins) trimScannerBorders(bmp) else bmp
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(pageIndex) {
                detectTapGestures { offset ->
                    if (zoom <= 1.05f) {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        when {
                            offset.x < width * 0.28f -> onTapLeft()
                            offset.x > width * 0.72f -> onTapRight()
                            else -> onTapCenter()
                        }
                    } else {
                        onTapCenter()
                    }
                }
            }
            .pointerInput(pageIndex) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    val nextZoom = (zoom * zoomChange).coerceIn(1f, 4f)
                    zoom = nextZoom
                    if (nextZoom > 1.05f) {
                        panX += pan.x
                        panY += pan.y
                    } else {
                        panX = 0f
                        panY = 0f
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp == null) {
            CircularProgressIndicator(color = Color.White)
        } else {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "PDF Page ${pageIndex + 1}",
                contentScale = ContentScale.Fit,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp)
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = panX
                        translationY = panY
                    },
            )
        }
    }
}
