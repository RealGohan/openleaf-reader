package com.openleaf.reader.vm

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.CookieManager
import android.webkit.URLUtil
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openleaf.reader.comic.CbrArchiveHelper
import com.openleaf.reader.web.WebSiteDomSearcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import uniffi.openleaf_core.BookFormat
import uniffi.openleaf_core.BookSearchHit
import uniffi.openleaf_core.Bookmark
import uniffi.openleaf_core.BrowseCatalogPage
import uniffi.openleaf_core.CatalogBook
import uniffi.openleaf_core.CatalogSource
import uniffi.openleaf_core.ChapterContent
import uniffi.openleaf_core.ChapterSummary
import uniffi.openleaf_core.ComicDirection
import uniffi.openleaf_core.DictionaryEntry
import uniffi.openleaf_core.ExtensionKind
import uniffi.openleaf_core.ExtensionTestResult
import uniffi.openleaf_core.Highlight
import uniffi.openleaf_core.HighlightColor
import uniffi.openleaf_core.LibraryBook
import uniffi.openleaf_core.LibraryExtension
import uniffi.openleaf_core.OpenLeafEngine
import uniffi.openleaf_core.ReaderFontFamily
import uniffi.openleaf_core.ReaderPreferences
import uniffi.openleaf_core.ReaderTheme
import uniffi.openleaf_core.ReadingStats
import uniffi.openleaf_core.WebSite
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

enum class MainTab { Library, Discover, Web, Extensions, Stats }

sealed interface BrowseSourceTarget {
    val title: String
    val fallbackWebUrl: String

    data class Builtin(val source: CatalogSource) : BrowseSourceTarget {
        override val title: String
            get() = when (source) {
                CatalogSource.GUTENBERG -> "Project Gutenberg"
                CatalogSource.OPEN_LIBRARY -> "Open Library"
                CatalogSource.INTERNET_ARCHIVE -> "Internet Archive"
                CatalogSource.ARXIV -> "arXiv Papers"
                CatalogSource.OPEN_BOOKS -> "Open Books PDF"
                CatalogSource.EXTENSION -> "Catalog"
            }

        override val fallbackWebUrl: String
            get() = when (source) {
                CatalogSource.GUTENBERG -> "https://www.gutenberg.org"
                CatalogSource.OPEN_LIBRARY -> "https://openlibrary.org"
                CatalogSource.INTERNET_ARCHIVE -> "https://archive.org/details/texts"
                CatalogSource.ARXIV -> "https://arxiv.org"
                CatalogSource.OPEN_BOOKS -> "https://openalex.org"
                CatalogSource.EXTENSION -> "https://standardebooks.org"
            }
    }

    data class Extension(val ext: LibraryExtension) : BrowseSourceTarget {
        override val title: String get() = ext.name
        override val fallbackWebUrl: String
            get() = (ext.browseUrl?.takeIf { it.isNotBlank() } ?: ext.searchUrlTemplate)
                .replace("{query}", "")
                .replace("{searchTerms}", "")
    }
}

data class OpenLeafUiState(
    val activeTab: MainTab = MainTab.Library,
    val libraryBooks: List<LibraryBook> = emptyList(),
    val featuredBooks: List<CatalogBook> = emptyList(),
    val searchResults: List<CatalogBook> = emptyList(),
    val searchQuery: String = "",
    val hasSearched: Boolean = false,
    val selectedSources: Set<CatalogSource> = setOf(
        CatalogSource.GUTENBERG,
        CatalogSource.OPEN_LIBRARY,
        CatalogSource.INTERNET_ARCHIVE,
        CatalogSource.OPEN_BOOKS,
        CatalogSource.EXTENSION,
    ),
    val extensions: List<LibraryExtension> = emptyList(),
    val webSites: List<WebSite> = emptyList(),
    val activeWebUrl: String? = null,
    val isDownloadingFromWeb: Boolean = false,
    val lastDownloadedWebBook: LibraryBook? = null,
    val browseTarget: BrowseSourceTarget? = null,
    val browsePage: BrowseCatalogPage? = null,
    val browseHistory: List<String?> = emptyList(),
    val isLoadingBrowse: Boolean = false,
    val isLoadingMoreBrowse: Boolean = false,
    val browseError: String? = null,
    val extensionTestResult: ExtensionTestResult? = null,
    val isTestingExtension: Boolean = false,
    val isAutoAddingExtension: Boolean = false,
    val exportedExtensionJson: String? = null,
    val readingStats: ReadingStats? = null,
    val customShelves: List<String> = emptyList(),
    val preferences: ReaderPreferences = ReaderPreferences(
        fontSizeSp = 18f,
        lineHeightMultiplier = 1.55f,
        theme = ReaderTheme.SEPIA,
        dailyGoalMinutes = 15u,
        fontFamily = ReaderFontFamily.SERIF,
        marginDp = 24u,
        volumeKeyPaging = true,
        twoPageLandscape = true,
    ),
    val activeBook: LibraryBook? = null,
    val activeChapter: ChapterContent? = null,
    val activeChaptersToc: List<ChapterSummary> = emptyList(),
    val activeBookmarks: List<Bookmark> = emptyList(),
    val activeHighlights: List<Highlight> = emptyList(),
    val isLoadingChapter: Boolean = false,
    val isSearching: Boolean = false,
    val isLoadingFeatured: Boolean = false,
    val downloadingBookId: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class ReaderViewModel(application: Application) : AndroidViewModel(application) {
    private val engine: OpenLeafEngine =
        OpenLeafEngine(application.filesDir.resolve("openleaf_data").absolutePath)

    private val _state = MutableStateFlow(OpenLeafUiState())
    val state: StateFlow<OpenLeafUiState> = _state.asStateFlow()

    @Volatile
    private var lastWebDownloadKey: Pair<String, Long>? = null
    private var activeSearchJob: Job? = null

    init {
        refreshAll()
        loadFeatured()
    }

    fun selectTab(tab: MainTab) {
        _state.update { it.copy(activeTab = tab, errorMessage = null) }
        if (tab == MainTab.Stats) {
            refreshStats()
        }
    }

    fun clearBanner() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun refreshAll() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val books = engine.listLibrary()
                    val stats = engine.getReadingStats()
                    val prefs = engine.getPreferences()
                    val exts = engine.listExtensions()
                    val sites = engine.listWebSites()
                    val shelves = engine.listShelves()
                    EngineSnapshot(books, stats, prefs, exts, sites, shelves)
                }
            }.onSuccess { snap ->
                _state.update {
                    it.copy(
                        libraryBooks = snap.books,
                        readingStats = snap.stats,
                        preferences = snap.prefs,
                        extensions = snap.extensions,
                        webSites = snap.webSites,
                        customShelves = snap.shelves,
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun refreshStats() {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { engine.getReadingStats() } }
                .onSuccess { stats -> _state.update { it.copy(readingStats = stats) } }
        }
    }

    fun loadFeatured() {
        viewModelScope.launch {
            _state.update { it.copy(isLoadingFeatured = true) }
            runCatching { withContext(Dispatchers.IO) { engine.browseFeatured() } }
                .onSuccess { items ->
                    _state.update { it.copy(featuredBooks = items, isLoadingFeatured = false) }
                }
                .onFailure {
                    _state.update { it.copy(isLoadingFeatured = false) }
                }
        }
    }

    fun updateSearchQuery(query: String) {
        _state.update {
            if (query.isEmpty()) {
                it.copy(searchQuery = "", hasSearched = false, searchResults = emptyList())
            } else {
                it.copy(searchQuery = query)
            }
        }
    }

    fun toggleSource(source: CatalogSource) {
        _state.update { s ->
            val next = s.selectedSources.toMutableSet()
            if (next.contains(source)) {
                if (next.size > 1) next.remove(source)
            } else {
                next.add(source)
            }
            s.copy(selectedSources = next)
        }
    }

    fun performSearch() {
        val query = _state.value.searchQuery.trim()
        if (query.isEmpty()) return
        val sources = _state.value.selectedSources.toList()
        val enabledWebExts = if (sources.contains(CatalogSource.EXTENSION)) {
            _state.value.extensions.filter {
                it.enabled && (it.kind == ExtensionKind.SMART_WEB || it.kind == ExtensionKind.HTML_LINKS)
            }
        } else {
            emptyList()
        }

        activeSearchJob?.cancel()
        activeSearchJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isSearching = true,
                    hasSearched = true,
                    searchResults = emptyList(),
                    errorMessage = null,
                )
            }
            var mergedResults: List<CatalogBook> = emptyList()
            var rustErr: Throwable? = null
            runCatching {
                withContext(Dispatchers.IO) { engine.searchOnline(query, sources) }
            }.onSuccess { rustResults ->
                mergedResults = rustResults
            }.onFailure { e ->
                rustErr = e
            }

            val hitSources = mergedResults.map { it.sourceName }.toHashSet()
            val jsFallbackExts = enabledWebExts.filter { ext ->
                ext.useWebviewJs || !hitSources.contains(ext.name)
            }

            if (mergedResults.isNotEmpty() || jsFallbackExts.isEmpty()) {
                _state.update {
                    it.copy(
                        searchResults = mergedResults,
                        isSearching = jsFallbackExts.isNotEmpty() && mergedResults.isEmpty(),
                        errorMessage = if (mergedResults.isEmpty() && jsFallbackExts.isEmpty()) {
                            rustErr?.message
                        } else null,
                    )
                }
            }

            if (jsFallbackExts.isNotEmpty()) {
                val libIds = _state.value.libraryBooks.map { it.id }.toHashSet()
                val appCtx = getApplication<Application>()
                for (ext in jsFallbackExts) {
                    val outcome = runCatching {
                        WebSiteDomSearcher.searchOrBrowseExtension(appCtx, ext, query, libIds)
                    }.getOrNull() ?: continue
                    if (outcome.books.isNotEmpty()) {
                        val existingKeys = mergedResults.map { it.id }.toHashSet()
                        val uniqueNew = outcome.books.filter { existingKeys.add(it.id) }
                        if (uniqueNew.isNotEmpty()) {
                            mergedResults = mergedResults + uniqueNew
                            _state.update { it.copy(searchResults = mergedResults, errorMessage = null) }
                        }
                    }
                }
                _state.update {
                    it.copy(
                        isSearching = false,
                        errorMessage = if (mergedResults.isEmpty()) rustErr?.message else null,
                    )
                }
            } else {
                _state.update { it.copy(isSearching = false) }
            }
        }
    }

    fun downloadCatalogBook(book: CatalogBook) {
        val existing = _state.value.libraryBooks.firstOrNull { it.id == book.id }
        if (existing != null) {
            openBook(existing)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(downloadingBookId = book.id, errorMessage = null) }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    try {
                        finalizeImportedBook(engine.downloadAndAddBook(book))
                    } catch (primaryErr: Throwable) {
                        val fallbackUrl = book.downloadUrl?.takeIf {
                            it.startsWith("http://") || it.startsWith("https://")
                        }
                        if (fallbackUrl != null) {
                            fetchUrlToLibraryWithCookies(
                                context = getApplication(),
                                url = fallbackUrl,
                                userAgent = null,
                                contentDisposition = null,
                                mimeType = null,
                                referer = null,
                            )
                        } else {
                            throw primaryErr
                        }
                    }
                }
            }
            result.onSuccess { added ->
                refreshAll()
                _state.update { s ->
                    s.copy(
                        downloadingBookId = null,
                        statusMessage = "Downloaded \"${added.title}\"",
                        featuredBooks = s.featuredBooks.map {
                            if (it.id == book.id) it.copy(isInLibrary = true) else it
                        },
                        searchResults = s.searchResults.map {
                            if (it.id == book.id) it.copy(isInLibrary = true) else it
                        },
                        browsePage = s.browsePage?.let { page ->
                            page.copy(
                                books = page.books.map {
                                    if (it.id == book.id) it.copy(isInLibrary = true) else it
                                },
                            )
                        },
                    )
                }
                openBook(added)
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        downloadingBookId = null,
                        errorMessage = e.message ?: "Download failed",
                    )
                }
            }
        }
    }

    fun importLocalUri(context: Context, uri: Uri, openAfterImport: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(errorMessage = null, statusMessage = "Importing book...") }
            runCatching {
                withContext(Dispatchers.IO) {
                    val name = queryDisplayName(context, uri) ?: "book.epub"
                    val tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}_$name")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tempFile.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Cannot read selected file")
                    try {
                        finalizeImportedBook(engine.importLocalBook(tempFile.absolutePath, name))
                    } finally {
                        tempFile.delete()
                    }
                }
            }.onSuccess { imported ->
                refreshAll()
                _state.update { it.copy(statusMessage = "Imported \"${imported.title}\"") }
                if (openAfterImport) {
                    openBook(imported)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(statusMessage = null, errorMessage = e.message ?: "Import failed")
                }
            }
        }
    }

    fun removeBook(bookId: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { engine.removeBook(bookId) } }
                .onSuccess { refreshAll() }
                .onFailure { e -> _state.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun openBook(book: LibraryBook) {
        viewModelScope.launch {
            val isReflowText = book.format == BookFormat.EPUB ||
                book.format == BookFormat.TXT ||
                book.format == BookFormat.FB2
            _state.update {
                it.copy(
                    activeBook = book,
                    isLoadingChapter = isReflowText,
                    activeChapter = null,
                    errorMessage = null,
                )
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val prepared = if (book.format == BookFormat.CBR &&
                        (book.totalChapters <= 1u || book.coverUrl == null)
                    ) {
                        finalizeImportedBook(book)
                    } else {
                        book
                    }
                    val toc = engine.getChapters(prepared.id)
                    val bookmarks = engine.listBookmarks(prepared.id)
                    val highlights = engine.listHighlights(prepared.id)
                    val chapter = if (isReflowText) {
                        engine.readChapter(prepared.id, prepared.currentChapter)
                    } else null
                    OpenBookLoaded(prepared, toc, bookmarks, highlights, chapter)
                }
            }.onSuccess { loaded ->
                _state.update { s ->
                    val normalizedBook = if (loaded.book.format.isComicFormat() && loaded.toc.isNotEmpty()) {
                        loaded.book.copy(totalChapters = loaded.toc.size.toUInt())
                    } else {
                        loaded.book
                    }
                    s.copy(
                        activeBook = normalizedBook,
                        activeChaptersToc = loaded.toc,
                        activeBookmarks = loaded.bookmarks,
                        activeHighlights = loaded.highlights,
                        activeChapter = loaded.chapter,
                        isLoadingChapter = false,
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        activeBook = null,
                        isLoadingChapter = false,
                        errorMessage = e.message ?: "Failed to open book",
                    )
                }
            }
        }
    }

    suspend fun loadCbzPage(bookId: String, pageIndex: UInt): ByteArray = withContext(Dispatchers.IO) {
        val active = _state.value.activeBook?.takeIf { it.id == bookId }
            ?: _state.value.libraryBooks.firstOrNull { it.id == bookId }
        if (active?.format == BookFormat.CBR) {
            CbrArchiveHelper.readPageBytes(File(active.filePath), pageIndex.toInt())
        } else {
            engine.readCbzPage(bookId, pageIndex)
        }
    }

    suspend fun loadEpubImage(bookId: String, entryPath: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { engine.readEpubImage(bookId, entryPath) }.getOrNull()
    }

    suspend fun searchInBook(bookId: String, query: String): List<BookSearchHit> =
        withContext(Dispatchers.IO) {
            runCatching { engine.searchInsideBook(bookId, query) }.getOrDefault(emptyList())
        }

    suspend fun lookupWord(word: String): Result<DictionaryEntry> = withContext(Dispatchers.IO) {
        runCatching { engine.lookupDictionaryWord(word) }
    }

    fun addHighlight(
        chapterIndex: UInt,
        scrollOffset: Double,
        excerpt: String,
        note: String,
        color: HighlightColor,
    ) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.addHighlight(book.id, chapterIndex, scrollOffset, excerpt, note, color)
                    engine.listHighlights(book.id)
                }
            }.onSuccess { list ->
                _state.update { it.copy(activeHighlights = list, statusMessage = "Saved highlight") }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun updateHighlight(highlightId: String, note: String, color: HighlightColor) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.updateHighlight(highlightId, note, color)
                    engine.listHighlights(book.id)
                }
            }.onSuccess { list ->
                _state.update { it.copy(activeHighlights = list) }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun removeHighlight(highlightId: String) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.removeHighlight(highlightId)
                    engine.listHighlights(book.id)
                }
            }.onSuccess { list ->
                _state.update { it.copy(activeHighlights = list) }
            }
        }
    }

    suspend fun exportHighlightsMarkdown(bookId: String): String = withContext(Dispatchers.IO) {
        engine.exportHighlightsMarkdown(bookId)
    }

    fun createShelf(name: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { engine.createShelf(name) } }
                .onSuccess { list ->
                    _state.update { it.copy(customShelves = list, statusMessage = "Shelf \"$name\" ready") }
                }
                .onFailure { e -> _state.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun deleteShelf(name: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val shelves = engine.deleteShelf(name)
                    val books = engine.listLibrary()
                    shelves to books
                }
            }.onSuccess { (shelves, books) ->
                _state.update { it.copy(customShelves = shelves, libraryBooks = books) }
            }
        }
    }

    fun setBookShelves(bookId: String, shelves: List<String>) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val updated = engine.setBookShelves(bookId, shelves)
                    val allShelves = engine.listShelves()
                    updated to allShelves
                }
            }.onSuccess { (updated, allShelves) ->
                _state.update { s ->
                    s.copy(
                        customShelves = allShelves,
                        libraryBooks = s.libraryBooks.map { if (it.id == updated.id) updated else it },
                        activeBook = if (s.activeBook?.id == updated.id) updated else s.activeBook,
                    )
                }
            }
        }
    }

    fun setBookSeries(bookId: String, seriesName: String?, volumeNumber: UInt?) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.setBookSeries(bookId, seriesName, volumeNumber)
                }
            }.onSuccess { updated ->
                _state.update { s ->
                    s.copy(
                        libraryBooks = s.libraryBooks.map { if (it.id == updated.id) updated else it },
                        activeBook = if (s.activeBook?.id == updated.id) updated else s.activeBook,
                    )
                }
            }
        }
    }

    fun findNextVolume(book: LibraryBook): LibraryBook? {
        val series = book.seriesName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val curVol = book.volumeNumber ?: return null
        return _state.value.libraryBooks
            .filter {
                it.id != book.id &&
                    it.seriesName?.trim()?.lowercase() == series &&
                    (it.volumeNumber ?: 0u) > curVol
            }
            .minByOrNull { it.volumeNumber ?: UInt.MAX_VALUE }
    }

    fun setComicDirection(bookId: String, direction: ComicDirection) {
        _state.update { s ->
            val updated = s.activeBook?.takeIf { it.id == bookId }?.copy(comicDirection = direction)
            s.copy(activeBook = updated ?: s.activeBook)
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.setComicDirection(bookId, direction) }
            }.onSuccess { saved ->
                _state.update { s ->
                    s.copy(
                        activeBook = if (s.activeBook?.id == saved.id) saved else s.activeBook,
                        libraryBooks = s.libraryBooks.map { if (it.id == saved.id) saved else it },
                    )
                }
            }
        }
    }

    fun closeReader() {
        _state.update {
            it.copy(
                activeBook = null,
                activeChapter = null,
                activeChaptersToc = emptyList(),
                activeBookmarks = emptyList(),
                activeHighlights = emptyList(),
            )
        }
        refreshAll()
    }

    fun openChapter(chapterIndex: UInt, scrollOffset: Double = 0.0) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingChapter = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val updated = engine.updateProgress(book.id, chapterIndex, scrollOffset, null)
                    val content = engine.readChapter(book.id, chapterIndex)
                    updated to content
                }
            }.onSuccess { (updated, content) ->
                _state.update {
                    it.copy(
                        activeBook = updated,
                        activeChapter = content,
                        isLoadingChapter = false,
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(isLoadingChapter = false, errorMessage = e.message) }
            }
        }
    }

    fun updateBookProgress(chapterOrPage: UInt, scrollOffset: Double, totalOverride: UInt? = null) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.updateProgress(book.id, chapterOrPage, scrollOffset, totalOverride)
                }
            }.onSuccess { updated ->
                _state.update { s ->
                    s.copy(
                        activeBook = updated,
                        libraryBooks = s.libraryBooks.map {
                            if (it.id == updated.id) updated else it
                        },
                    )
                }
            }
        }
    }

    fun recordReadingTime(bookId: String, seconds: ULong) {
        if (seconds == 0uL) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.recordReadingSession(bookId, seconds) }
            }.onSuccess { stats ->
                _state.update { it.copy(readingStats = stats) }
            }
        }
    }

    fun addBookmark(chapterIndex: UInt, scrollOffset: Double, label: String) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.addBookmark(book.id, chapterIndex, scrollOffset, label)
                    engine.listBookmarks(book.id)
                }
            }.onSuccess { list ->
                _state.update {
                    it.copy(activeBookmarks = list, statusMessage = "Bookmark saved")
                }
            }
        }
    }

    fun removeBookmark(bookmarkId: String) {
        val book = _state.value.activeBook ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.removeBookmark(bookmarkId)
                    engine.listBookmarks(book.id)
                }
            }.onSuccess { list ->
                _state.update { it.copy(activeBookmarks = list) }
            }
        }
    }

    fun saveExtension(ext: LibraryExtension) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.saveExtension(ext)
                    engine.listExtensions()
                }
            }.onSuccess { list ->
                _state.update { s ->
                    s.copy(
                        extensions = list,
                        selectedSources = s.selectedSources + CatalogSource.EXTENSION,
                        statusMessage = "Saved extension \"${ext.name}\"",
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun toggleExtension(extensionId: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.setExtensionEnabled(extensionId, enabled)
                    engine.listExtensions()
                }
            }.onSuccess { list ->
                _state.update { it.copy(extensions = list) }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun removeExtension(extensionId: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.removeExtension(extensionId)
                    engine.listExtensions()
                }
            }.onSuccess { list ->
                _state.update { it.copy(extensions = list, statusMessage = "Extension removed") }
            }
        }
    }

    fun importExtensionsJson(jsonText: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.importExtensionsJson(jsonText) }
            }.onSuccess { list ->
                _state.update { s ->
                    s.copy(
                        extensions = list,
                        selectedSources = s.selectedSources + CatalogSource.EXTENSION,
                        statusMessage = "Extensions imported (${list.size} total)",
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message ?: "Invalid extension JSON") }
            }
        }
    }

    fun installExtensionsFromUrl(manifestUrl: String) {
        viewModelScope.launch {
            _state.update { it.copy(statusMessage = "Fetching extension manifest...") }
            runCatching {
                withContext(Dispatchers.IO) { engine.installExtensionsFromUrl(manifestUrl) }
            }.onSuccess { list ->
                _state.update { s ->
                    s.copy(
                        extensions = list,
                        selectedSources = s.selectedSources + CatalogSource.EXTENSION,
                        statusMessage = "Installed extensions (${list.size} total)",
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(statusMessage = null, errorMessage = e.message ?: "Install failed")
                }
            }
        }
    }

    fun autoCreateExtension(url: String, nameHint: String?) {
        viewModelScope.launch {
            _state.update { it.copy(isAutoAddingExtension = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val created = engine.autoCreateExtension(url, nameHint)
                    val all = engine.listExtensions()
                    created to all
                }
            }.onSuccess { (created, all) ->
                val summary = created.firstOrNull()?.let { ext ->
                    val mode = when {
                        ext.useWebviewJs -> "JS DOM + Crawler"
                        ext.kind == ExtensionKind.OPDS -> "OPDS Feed"
                        ext.kind == ExtensionKind.JSON_API -> "JSON API"
                        else -> "Smart Web Crawler"
                    }
                    "Added \"${ext.name}\" ($mode)"
                } ?: "Added ${created.size} extension(s)"
                _state.update { s ->
                    s.copy(
                        isAutoAddingExtension = false,
                        extensions = all,
                        selectedSources = s.selectedSources + CatalogSource.EXTENSION,
                        statusMessage = summary,
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isAutoAddingExtension = false,
                        errorMessage = e.message ?: "Could not add extension from link",
                    )
                }
            }
        }
    }

    fun testExtension(ext: LibraryExtension, query: String) {
        viewModelScope.launch {
            _state.update { it.copy(isTestingExtension = true, extensionTestResult = null) }
            runCatching {
                val rustRes = withContext(Dispatchers.IO) { engine.testExtension(ext, query) }
                if (rustRes.resultCount > 0u ||
                    (ext.kind != ExtensionKind.SMART_WEB && ext.kind != ExtensionKind.HTML_LINKS)
                ) {
                    rustRes
                } else {
                    val jsOutcome = WebSiteDomSearcher.searchOrBrowseExtension(
                        getApplication(),
                        ext,
                        query.ifBlank { "science" },
                        emptySet(),
                    )
                    when {
                        jsOutcome.books.isNotEmpty() -> ExtensionTestResult(
                            ok = true,
                            resultCount = jsOutcome.books.size.toUInt(),
                            sampleTitles = jsOutcome.books.take(5).map { it.title },
                            message = "Found ${jsOutcome.books.size} books via WebView JS DOM (first: ${jsOutcome.books[0].title})",
                        )
                        jsOutcome.blockedByChallenge -> ExtensionTestResult(
                            ok = false,
                            resultCount = 0u,
                            sampleTitles = emptyList(),
                            message = "Website showed a human-verification check — tap the globe icon to open it in Web Browser.",
                        )
                        else -> rustRes
                    }
                }
            }.onSuccess { res ->
                _state.update { it.copy(isTestingExtension = false, extensionTestResult = res) }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isTestingExtension = false,
                        extensionTestResult = ExtensionTestResult(
                            ok = false,
                            resultCount = 0u,
                            sampleTitles = emptyList(),
                            message = e.message ?: "Test failed",
                        ),
                    )
                }
            }
        }
    }

    fun clearExtensionTestResult() {
        _state.update { it.copy(extensionTestResult = null) }
    }

    fun exportExtensionJson(extensionId: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.exportExtensionJson(extensionId) }
            }.onSuccess { json ->
                _state.update { it.copy(exportedExtensionJson = json) }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun clearExportedExtensionJson() {
        _state.update { it.copy(exportedExtensionJson = null) }
    }

    fun openWebUrl(url: String?) {
        _state.update { it.copy(activeWebUrl = url) }
    }

    fun openInWebBrowser(url: String) {
        _state.update {
            it.copy(
                browseTarget = null,
                browsePage = null,
                browseHistory = emptyList(),
                browseError = null,
                activeTab = MainTab.Web,
                activeWebUrl = url,
            )
        }
    }

    fun saveWebSite(site: WebSite, openAfterSave: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val saved = engine.saveWebSite(site)
                    val list = engine.listWebSites()
                    saved to list
                }
            }.onSuccess { (saved, list) ->
                _state.update { s ->
                    s.copy(
                        webSites = list,
                        statusMessage = "Saved \"${saved.name}\"",
                        activeTab = if (openAfterSave) MainTab.Web else s.activeTab,
                        activeWebUrl = if (openAfterSave) saved.url else s.activeWebUrl,
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message ?: "Failed saving website") }
            }
        }
    }

    fun removeWebSite(siteId: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.removeWebSite(siteId)
                    engine.listWebSites()
                }
            }.onSuccess { list ->
                _state.update { it.copy(webSites = list, statusMessage = "Website removed") }
            }.onFailure { e ->
                _state.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun downloadFromWebView(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        referer: String?,
    ) {
        val now = System.currentTimeMillis()
        val prev = lastWebDownloadKey
        if (prev != null && prev.first == url && (now - prev.second) < 1500L) return
        lastWebDownloadKey = url to now

        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            _state.update {
                it.copy(errorMessage = "Unsupported download URL scheme; try opening the page in an external browser.")
            }
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(
                    isDownloadingFromWeb = true,
                    lastDownloadedWebBook = null,
                    errorMessage = null,
                )
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    fetchUrlToLibraryWithCookies(
                        context = context,
                        url = url,
                        userAgent = userAgent,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        referer = referer,
                    )
                }
            }.onSuccess { imported ->
                refreshAll()
                _state.update {
                    it.copy(
                        isDownloadingFromWeb = false,
                        lastDownloadedWebBook = imported,
                        statusMessage = "Saved \"${imported.title}\" to Library",
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isDownloadingFromWeb = false,
                        errorMessage = e.message ?: "Web download failed",
                    )
                }
            }
        }
    }

    private fun fetchUrlToLibraryWithCookies(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        referer: String?,
    ): LibraryBook {
        val tempFile = File(context.cacheDir, "web_dl_${System.currentTimeMillis()}.part")
        try {
            var currentUrl = url
            var finalConn: HttpURLConnection? = null
            for (hop in 0 until 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 12_000
                    readTimeout = 25_000
                    setRequestProperty(
                        "User-Agent",
                        userAgent?.takeIf { it.isNotBlank() } ?: "Mozilla/5.0 (Android)",
                    )
                    CookieManager.getInstance().getCookie(currentUrl)?.let { cookie ->
                        setRequestProperty("Cookie", cookie)
                    }
                    if (hop == 0 && !referer.isNullOrBlank()) {
                        setRequestProperty("Referer", referer)
                    }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) {
                        error("Empty redirect location ($code)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                } else {
                    finalConn = conn
                    break
                }
            }
            val conn = finalConn ?: error("Too many HTTP redirects")
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("Server returned HTTP $code")
                }
                val respMime = conn.contentType?.substringBefore(';')?.trim()?.lowercase()
                val respDisp = conn.getHeaderField("Content-Disposition")
                conn.inputStream.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                }

                val header = ByteArray(16)
                val readLen = tempFile.inputStream().use { it.read(header) }.coerceAtLeast(0)
                val detectedExt = detectBookExtension(
                    rawUrl = currentUrl,
                    disposition = respDisp ?: contentDisposition,
                    mimeType = respMime ?: mimeType,
                    magicHeader = header.copyOf(readLen),
                    downloadedFile = tempFile,
                ) ?: error("The downloaded file is not a supported EPUB, CBZ, PDF, or TXT book.")

                val guessed = URLUtil.guessFileName(
                    currentUrl,
                    respDisp ?: contentDisposition,
                    respMime ?: mimeType,
                )
                val stem = guessed.substringBeforeLast('.').ifBlank { "web_book" }
                val displayName = "$stem.$detectedExt"
                return finalizeImportedBook(engine.importLocalBook(tempFile.absolutePath, displayName))
            } finally {
                conn.disconnect()
            }
        } finally {
            tempFile.delete()
        }
    }

    fun packWebImagesToComic(
        context: Context,
        title: String,
        pageUrl: String,
        imageUrls: List<String>,
        userAgent: String?,
        referer: String?,
    ) {
        if (imageUrls.isEmpty()) {
            _state.update {
                it.copy(
                    errorMessage = "No large comic/manga panel images detected on this page yet — scroll to load panels first.",
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isDownloadingFromWeb = true,
                    lastDownloadedWebBook = null,
                    errorMessage = null,
                )
            }
            runCatching {
                val packDir = File(context.cacheDir, "comic_pack_${System.currentTimeMillis()}").apply {
                    mkdirs()
                }
                try {
                    val savedPaths = withContext(Dispatchers.IO) {
                        val sem = Semaphore(4)
                        coroutineScope {
                            imageUrls.mapIndexed { idx, imgUrl ->
                                async {
                                    sem.withPermit {
                                        downloadComicPanelImage(
                                            url = imgUrl,
                                            destFile = File(packDir, "panel_%04d.img".format(idx + 1)),
                                            userAgent = userAgent,
                                            referer = referer ?: pageUrl,
                                        )
                                    }
                                }
                            }.awaitAll().filterNotNull()
                        }
                    }
                    if (savedPaths.isEmpty()) {
                        error("Failed to download comic panel images from this page")
                    }
                    val host = runCatching { Uri.parse(pageUrl).host }.getOrNull().orEmpty().ifBlank { "Web Comic" }
                    val lowTitle = (title + " " + pageUrl).lowercase()
                    val dir = when {
                        lowTitle.contains("webtoon") || lowTitle.contains("manhwa") -> ComicDirection.WEBTOON
                        lowTitle.contains("manga") -> ComicDirection.RTL
                        else -> ComicDirection.WEBTOON
                    }
                    withContext(Dispatchers.IO) {
                        engine.packComicCbz(
                            title = title,
                            sourceLabel = host,
                            imagePaths = savedPaths,
                            coverUrl = null,
                            direction = dir,
                        )
                    }
                } finally {
                    packDir.deleteRecursively()
                }
            }.onSuccess { imported ->
                refreshAll()
                _state.update {
                    it.copy(
                        isDownloadingFromWeb = false,
                        lastDownloadedWebBook = imported,
                        statusMessage = "Packed ${imported.totalChapters} panels into \"${imported.title}\"",
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isDownloadingFromWeb = false,
                        errorMessage = e.message ?: "Failed packing comic images",
                    )
                }
            }
        }
    }

    private fun downloadComicPanelImage(
        url: String,
        destFile: File,
        userAgent: String?,
        referer: String?,
    ): String? {
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 18_000
                setRequestProperty("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: "Mozilla/5.0 (Android)")
                CookieManager.getInstance().getCookie(url)?.let { setRequestProperty("Cookie", it) }
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }
            try {
                if (conn.responseCode !in 200..299) return null
                val ct = conn.contentType?.lowercase().orEmpty()
                if (ct.contains("text/html")) return null
                conn.inputStream.use { input ->
                    destFile.outputStream().use { output -> input.copyTo(output) }
                }
                if (destFile.length() < 2048L) {
                    destFile.delete()
                    return null
                }
                destFile.absolutePath
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    fun dismissDownloadedWebBanner() {
        _state.update { it.copy(lastDownloadedWebBook = null) }
    }

    fun openBrowseBuiltin(source: CatalogSource) {
        val target = BrowseSourceTarget.Builtin(source)
        loadBrowseTarget(target, pageUrl = null, pushUrl = null, resetStack = true)
    }

    fun openBrowseExtension(ext: LibraryExtension) {
        val target = BrowseSourceTarget.Extension(ext)
        loadBrowseTarget(target, pageUrl = null, pushUrl = null, resetStack = true)
    }

    fun openBrowseShelf(shelfUrl: String) {
        val target = _state.value.browseTarget ?: return
        val current = _state.value.browsePage?.currentUrl
        loadBrowseTarget(target, pageUrl = shelfUrl, pushUrl = current, resetStack = false)
    }

    fun refreshBrowse() {
        val target = _state.value.browseTarget ?: return
        val current = _state.value.browsePage?.currentUrl
        loadBrowseTarget(target, pageUrl = current, pushUrl = null, resetStack = false)
    }

    fun navigateBackBrowse() {
        val stack = _state.value.browseHistory
        val target = _state.value.browseTarget ?: return
        if (stack.isNotEmpty()) {
            val prevUrl = stack.last()
            val trimmedStack = stack.dropLast(1)
            viewModelScope.launch {
                _state.update {
                    it.copy(
                        browseHistory = trimmedStack,
                        isLoadingBrowse = true,
                        browseError = null,
                    )
                }
                fetchBrowseInternal(target, prevUrl)
            }
        } else {
            _state.update {
                it.copy(
                    browseTarget = null,
                    browsePage = null,
                    browseHistory = emptyList(),
                    browseError = null,
                )
            }
        }
    }

    fun loadMoreBrowse(nextUrl: String) {
        val target = _state.value.browseTarget ?: return
        val existingPage = _state.value.browsePage ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingMoreBrowse = true, browseError = null) }
            runCatching {
                executeBrowseFetch(target, nextUrl)
            }.onSuccess { nextPage ->
                val seenIds = existingPage.books.map { it.id }.toHashSet()
                val appended = nextPage.books.filter { seenIds.add(it.id) }
                _state.update {
                    it.copy(
                        isLoadingMoreBrowse = false,
                        browsePage = existingPage.copy(
                            nextPageUrl = nextPage.nextPageUrl,
                            books = existingPage.books + appended,
                        ),
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isLoadingMoreBrowse = false,
                        errorMessage = e.message ?: "Failed loading more books",
                    )
                }
            }
        }
    }

    private fun loadBrowseTarget(
        target: BrowseSourceTarget,
        pageUrl: String?,
        pushUrl: String?,
        resetStack: Boolean,
    ) {
        viewModelScope.launch {
            _state.update { s ->
                s.copy(
                    browseTarget = target,
                    browsePage = if (resetStack) null else s.browsePage,
                    browseHistory = when {
                        resetStack -> emptyList()
                        pushUrl != null -> s.browseHistory + pushUrl
                        else -> s.browseHistory
                    },
                    isLoadingBrowse = true,
                    browseError = null,
                )
            }
            fetchBrowseInternal(target, pageUrl)
        }
    }

    private suspend fun fetchBrowseInternal(target: BrowseSourceTarget, pageUrl: String?) {
        runCatching {
            executeBrowseFetch(target, pageUrl)
        }.onSuccess { loaded ->
            _state.update {
                it.copy(
                    browsePage = loaded,
                    isLoadingBrowse = false,
                    browseError = null,
                )
            }
        }.onFailure { e ->
            _state.update {
                it.copy(
                    browsePage = null,
                    isLoadingBrowse = false,
                    browseError = e.message ?: "Failed loading catalog",
                )
            }
        }
    }

    private suspend fun executeBrowseFetch(target: BrowseSourceTarget, pageUrl: String?): BrowseCatalogPage =
        when (target) {
            is BrowseSourceTarget.Builtin -> withContext(Dispatchers.IO) {
                engine.browseBuiltinSource(target.source, pageUrl)
            }
            is BrowseSourceTarget.Extension -> {
                val rustAttempt = runCatching {
                    withContext(Dispatchers.IO) { engine.browseExtension(target.ext.id, pageUrl) }
                }
                val rustPage = rustAttempt.getOrNull()
                if (rustPage != null && (rustPage.books.isNotEmpty() || rustPage.shelves.isNotEmpty())) {
                    rustPage
                } else if (pageUrl == null &&
                    (target.ext.useWebviewJs || target.ext.kind == ExtensionKind.SMART_WEB || target.ext.kind == ExtensionKind.HTML_LINKS)
                ) {
                    val libIds = _state.value.libraryBooks.map { it.id }.toHashSet()
                    val jsOutcome = WebSiteDomSearcher.searchOrBrowseExtension(
                        getApplication(),
                        target.ext,
                        null,
                        libIds,
                    )
                    if (jsOutcome.blockedByChallenge) {
                        error("This website requires human verification — tap the globe icon above to open it in Web Browser.")
                    }
                    BrowseCatalogPage(
                        sourceTitle = target.ext.name,
                        currentUrl = target.fallbackWebUrl,
                        nextPageUrl = null,
                        shelves = emptyList(),
                        books = jsOutcome.books,
                    )
                } else {
                    rustAttempt.getOrThrow()
                }
            }
        }

    private fun finalizeImportedBook(book: LibraryBook): LibraryBook {
        if (book.format != BookFormat.CBR) return book
        val file = File(book.filePath)
        val count = runCatching { CbrArchiveHelper.listPages(file).size }.getOrDefault(1).coerceAtLeast(1)
        val safeId = book.id.replace(Regex("[^A-Za-z0-9]"), "_")
        val coverFile = File(engine.getCoversDir(), "$safeId.cover")
        val hasCover = CbrArchiveHelper.extractCover(file, coverFile)
        val coverUri = if (hasCover && coverFile.exists()) "file://${coverFile.absolutePath}" else book.coverUrl
        return engine.updateBookMeta(book.id, count.toUInt(), coverUri)
    }

    private fun detectBookExtension(
        rawUrl: String,
        disposition: String?,
        mimeType: String?,
        magicHeader: ByteArray,
        downloadedFile: File? = null,
    ): String? {
        val headerStr = String(magicHeader, Charsets.ISO_8859_1)
        if (headerStr.startsWith("%PDF-")) return "pdf"
        if (headerStr.startsWith("Rar!")) return "cbr"
        val isHtmlMagic = headerStr.trimStart().lowercase().let {
            it.startsWith("<!doc") || it.startsWith("<html")
        }
        val lowerMime = mimeType?.lowercase().orEmpty()
        if (isHtmlMagic || lowerMime.contains("text/html")) return null

        val lowerName = (disposition ?: "").lowercase()
        val cleanUrl = rawUrl.substringBefore('#').substringBefore('?').lowercase()
        val isZipMagic = magicHeader.size >= 4 &&
            magicHeader[0] == 0x50.toByte() &&
            magicHeader[1] == 0x4B.toByte() &&
            magicHeader[2] == 0x03.toByte() &&
            magicHeader[3] == 0x04.toByte()
        return when {
            lowerMime.contains("x-cbr") ||
                lowerMime.contains("comicbook-rar") ||
                lowerName.contains(".cbr") ||
                cleanUrl.endsWith(".cbr") -> if (isZipMagic) "cbz" else "cbr"
            lowerMime.contains("x-cbt") ||
                lowerMime.contains("comicbook+tar") ||
                lowerName.contains(".cbt") ||
                cleanUrl.endsWith(".cbt") -> "cbt"
            lowerMime.contains("fictionbook") ||
                lowerName.contains(".fb2") ||
                cleanUrl.endsWith(".fb2") ||
                cleanUrl.endsWith(".fb2.zip") ||
                headerStr.contains("<FictionBook") -> "fb2"
            lowerMime.contains("cbz") ||
                lowerMime.contains("comicbook") ||
                lowerName.contains(".cbz") ||
                cleanUrl.endsWith(".cbz") -> "cbz"
            lowerMime.contains("epub") || lowerName.contains(".epub") || cleanUrl.endsWith(".epub") -> "epub"
            lowerMime.contains("pdf") || lowerName.contains(".pdf") || cleanUrl.endsWith(".pdf") -> "pdf"
            isZipMagic -> {
                if (downloadedFile != null && looksLikeCbzArchive(downloadedFile)) "cbz" else "epub"
            }
            lowerMime.startsWith("text/plain") || lowerName.contains(".txt") || cleanUrl.endsWith(".txt") -> "txt"
            else -> null
        }
    }

    private fun looksLikeCbzArchive(file: File): Boolean = runCatching {
        ZipFile(file).use { zip ->
            if (zip.getEntry("META-INF/container.xml") != null) return false
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val n = entries.nextElement().name.lowercase()
                if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")) {
                    return true
                }
            }
            false
        }
    }.getOrDefault(false)

    fun updatePreferences(transform: (ReaderPreferences) -> ReaderPreferences) {
        val next = transform(_state.value.preferences)
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.setPreferences(next) }
            }.onSuccess { saved ->
                _state.update { it.copy(preferences = saved) }
                refreshStats()
            }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment
    }
}

private data class EngineSnapshot(
    val books: List<LibraryBook>,
    val stats: ReadingStats,
    val prefs: ReaderPreferences,
    val extensions: List<LibraryExtension>,
    val webSites: List<WebSite>,
    val shelves: List<String>,
)

private data class OpenBookLoaded(
    val book: LibraryBook,
    val toc: List<ChapterSummary>,
    val bookmarks: List<Bookmark>,
    val highlights: List<Highlight>,
    val chapter: ChapterContent?,
)

fun BookFormat.isComicFormat(): Boolean =
    this == BookFormat.CBZ || this == BookFormat.CBR || this == BookFormat.CBT
