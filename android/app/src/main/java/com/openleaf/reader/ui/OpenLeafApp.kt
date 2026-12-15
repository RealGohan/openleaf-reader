package com.openleaf.reader.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.openleaf.reader.ui.screens.BrowseCatalogScreen
import com.openleaf.reader.ui.screens.ComicReaderScreen
import com.openleaf.reader.ui.screens.DiscoverScreen
import com.openleaf.reader.ui.screens.ExtensionsScreen
import com.openleaf.reader.ui.screens.LibraryScreen
import com.openleaf.reader.ui.screens.PdfReaderScreen
import com.openleaf.reader.ui.screens.ReaderScreen
import com.openleaf.reader.ui.screens.StatsScreen
import com.openleaf.reader.ui.screens.WebBrowserScreen
import com.openleaf.reader.vm.MainTab
import com.openleaf.reader.vm.ReaderViewModel
import uniffi.openleaf_core.BookFormat

@Composable
fun OpenLeafApp(
    incomingBookUri: Uri? = null,
    onConsumeIncomingBookUri: () -> Unit = {},
    vm: ReaderViewModel = viewModel(),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            vm.importLocalUri(context, uri)
        }
    }

    LaunchedEffect(incomingBookUri) {
        if (incomingBookUri != null) {
            vm.importLocalUri(context, incomingBookUri, openAfterImport = true)
            onConsumeIncomingBookUri()
        }
    }

    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.errorMessage ?: state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.clearBanner()
        }
    }

    val activeBook = state.activeBook
    if (activeBook != null) {
        BackHandler { vm.closeReader() }
        when (activeBook.format) {
            BookFormat.PDF -> PdfReaderScreen(
                book = activeBook,
                preferences = state.preferences,
                onBack = vm::closeReader,
                onProgressUpdate = { page, scroll, total ->
                    vm.updateBookProgress(page, scroll, total)
                },
                onRecordSessionSeconds = vm::recordReadingTime,
                onAddBookmark = vm::addBookmark,
            )
            BookFormat.CBZ, BookFormat.CBR, BookFormat.CBT -> ComicReaderScreen(
                book = activeBook,
                bookmarks = state.activeBookmarks,
                nextVolume = vm.findNextVolume(activeBook),
                volumeKeyPaging = state.preferences.volumeKeyPaging,
                onOpenNextVolume = { nextBook -> vm.openBook(nextBook) },
                onLoadPageBytes = { pageIdx -> vm.loadCbzPage(activeBook.id, pageIdx) },
                onSetDirection = { dir -> vm.setComicDirection(activeBook.id, dir) },
                onBack = vm::closeReader,
                onProgressUpdate = { page, scroll, total ->
                    vm.updateBookProgress(page, scroll, total)
                },
                onRecordSessionSeconds = vm::recordReadingTime,
                onAddBookmark = vm::addBookmark,
                onRemoveBookmark = vm::removeBookmark,
            )
            else -> ReaderScreen(
                book = activeBook,
                chapter = state.activeChapter,
                chaptersToc = state.activeChaptersToc,
                bookmarks = state.activeBookmarks,
                highlights = state.activeHighlights,
                preferences = state.preferences,
                isLoading = state.isLoadingChapter,
                nextVolume = vm.findNextVolume(activeBook),
                onOpenNextVolume = { nextBook -> vm.openBook(nextBook) },
                onBack = vm::closeReader,
                onSelectChapter = { ch, offset -> vm.openChapter(ch, offset) },
                onProgressUpdate = { ch, offset -> vm.updateBookProgress(ch, offset) },
                onRecordSessionSeconds = vm::recordReadingTime,
                onAddBookmark = vm::addBookmark,
                onRemoveBookmark = vm::removeBookmark,
                onAddHighlight = vm::addHighlight,
                onUpdateHighlight = vm::updateHighlight,
                onRemoveHighlight = vm::removeHighlight,
                onExportHighlightsMarkdown = { vm.exportHighlightsMarkdown(activeBook.id) },
                onSearchInBook = { query -> vm.searchInBook(activeBook.id, query) },
                onLookupWord = { word -> vm.lookupWord(word) },
                onUpdatePreferences = vm::updatePreferences,
                onLoadEpubImage = { entryPath -> vm.loadEpubImage(activeBook.id, entryPath) },
            )
        }
        return
    }

    val browseTarget = state.browseTarget
    if (browseTarget != null) {
        BrowseCatalogScreen(
            title = browseTarget.title,
            fallbackWebUrl = browseTarget.fallbackWebUrl,
            page = state.browsePage,
            isLoading = state.isLoadingBrowse,
            isLoadingMore = state.isLoadingMoreBrowse,
            canNavigateBackShelf = state.browseHistory.isNotEmpty(),
            downloadingBookId = state.downloadingBookId,
            errorMessage = state.browseError,
            onBack = vm::navigateBackBrowse,
            onRefresh = vm::refreshBrowse,
            onOpenShelf = vm::openBrowseShelf,
            onLoadMore = vm::loadMoreBrowse,
            onDownloadBook = vm::downloadCatalogBook,
            onOpenInWebBrowser = vm::openInWebBrowser,
        )
        return
    }

    Scaffold(
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data -> Snackbar(snackbarData = data) }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = state.activeTab == MainTab.Library,
                    onClick = { vm.selectTab(MainTab.Library) },
                    icon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                    label = { Text("Library") },
                )
                NavigationBarItem(
                    selected = state.activeTab == MainTab.Discover,
                    onClick = { vm.selectTab(MainTab.Discover) },
                    icon = { Icon(Icons.Default.Explore, contentDescription = null) },
                    label = { Text("Discover") },
                )
                NavigationBarItem(
                    selected = state.activeTab == MainTab.Web,
                    onClick = { vm.selectTab(MainTab.Web) },
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("Web") },
                )
                NavigationBarItem(
                    selected = state.activeTab == MainTab.Extensions,
                    onClick = { vm.selectTab(MainTab.Extensions) },
                    icon = { Icon(Icons.Default.Extension, contentDescription = null) },
                    label = { Text("Sources") },
                )
                NavigationBarItem(
                    selected = state.activeTab == MainTab.Stats,
                    onClick = { vm.selectTab(MainTab.Stats) },
                    icon = { Icon(Icons.Default.BarChart, contentDescription = null) },
                    label = { Text("Streaks") },
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (state.activeTab) {
                MainTab.Library -> LibraryScreen(
                    books = state.libraryBooks,
                    stats = state.readingStats,
                    customShelves = state.customShelves,
                    onOpenBook = vm::openBook,
                    onDeleteBook = vm::removeBook,
                    onImportLocal = {
                        filePicker.launch(
                            arrayOf(
                                "application/epub+zip",
                                "application/x-fictionbook+xml",
                                "application/pdf",
                                "application/vnd.comicbook+zip",
                                "application/vnd.comicbook-rar",
                                "application/x-cbz",
                                "application/x-cbr",
                                "application/x-cbt",
                                "text/plain",
                                "*/*",
                            ),
                        )
                    },
                    onOpenDiscover = { vm.selectTab(MainTab.Discover) },
                    onOpenStats = { vm.selectTab(MainTab.Stats) },
                    onCreateShelf = vm::createShelf,
                    onDeleteShelf = vm::deleteShelf,
                    onSetBookShelves = vm::setBookShelves,
                    onSetBookSeries = vm::setBookSeries,
                )
                MainTab.Discover -> DiscoverScreen(
                    searchQuery = state.searchQuery,
                    hasSearched = state.hasSearched,
                    selectedSources = state.selectedSources,
                    extensions = state.extensions,
                    featuredBooks = state.featuredBooks,
                    searchResults = state.searchResults,
                    isSearching = state.isSearching,
                    isLoadingFeatured = state.isLoadingFeatured,
                    downloadingBookId = state.downloadingBookId,
                    onQueryChange = vm::updateSearchQuery,
                    onSearch = vm::performSearch,
                    onToggleSource = vm::toggleSource,
                    onDownloadBook = vm::downloadCatalogBook,
                    onOpenExtensions = { vm.selectTab(MainTab.Extensions) },
                    onBrowseBuiltin = vm::openBrowseBuiltin,
                    onBrowseExtension = vm::openBrowseExtension,
                    onOpenWebBrowser = { vm.selectTab(MainTab.Web) },
                    onImportLocal = {
                        filePicker.launch(
                            arrayOf(
                                "application/epub+zip",
                                "application/pdf",
                                "application/vnd.comicbook+zip",
                                "application/x-cbz",
                                "text/plain",
                                "*/*",
                            ),
                        )
                    },
                )
                MainTab.Web -> WebBrowserScreen(
                    sites = state.webSites,
                    activeUrl = state.activeWebUrl,
                    isDownloadingFromWeb = state.isDownloadingFromWeb,
                    lastDownloadedBook = state.lastDownloadedWebBook,
                    onOpenUrl = vm::openWebUrl,
                    onSaveSite = { site -> vm.saveWebSite(site, openAfterSave = false) },
                    onDeleteSite = vm::removeWebSite,
                    onDownloadDetected = { url, ua, disp, mime, referer ->
                        vm.downloadFromWebView(context, url, ua, disp, mime, referer)
                    },
                    onPackWebComic = { title, pageUrl, imageUrls, ua, referer ->
                        vm.packWebImagesToComic(context, title, pageUrl, imageUrls, ua, referer)
                    },
                    onReadBook = vm::openBook,
                    onDismissDownloadedBanner = vm::dismissDownloadedWebBanner,
                )
                MainTab.Extensions -> ExtensionsScreen(
                    extensions = state.extensions,
                    testResult = state.extensionTestResult,
                    isTesting = state.isTestingExtension,
                    isAutoAdding = state.isAutoAddingExtension,
                    exportedJson = state.exportedExtensionJson,
                    onToggleExtension = vm::toggleExtension,
                    onSaveExtension = vm::saveExtension,
                    onAutoAddExtension = vm::autoCreateExtension,
                    onDeleteExtension = vm::removeExtension,
                    onTestExtension = vm::testExtension,
                    onClearTestResult = vm::clearExtensionTestResult,
                    onImportJson = vm::importExtensionsJson,
                    onInstallFromUrl = vm::installExtensionsFromUrl,
                    onExportJson = vm::exportExtensionJson,
                    onClearExportJson = vm::clearExportedExtensionJson,
                    onBrowseExtension = vm::openBrowseExtension,
                    onOpenInWebBrowser = vm::openInWebBrowser,
                    onSaveWebSiteAndOpen = { site -> vm.saveWebSite(site, openAfterSave = true) },
                )
                MainTab.Stats -> StatsScreen(
                    stats = state.readingStats,
                    books = state.libraryBooks,
                    preferences = state.preferences,
                    onUpdateDailyGoal = { mins ->
                        vm.updatePreferences { it.copy(dailyGoalMinutes = mins) }
                    },
                )
            }
        }
    }
}
