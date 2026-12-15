package com.openleaf.reader.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import uniffi.openleaf_core.LibraryBook
import uniffi.openleaf_core.WebSite

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserScreen(
    sites: List<WebSite>,
    activeUrl: String?,
    isDownloadingFromWeb: Boolean,
    lastDownloadedBook: LibraryBook?,
    onOpenUrl: (String?) -> Unit,
    onSaveSite: (WebSite) -> Unit,
    onDeleteSite: (String) -> Unit,
    onDownloadDetected: (url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, referer: String?) -> Unit,
    onPackWebComic: (title: String, pageUrl: String, imageUrls: List<String>, userAgent: String?, referer: String?) -> Unit,
    onReadBook: (LibraryBook) -> Unit,
    onDismissDownloadedBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var addressInput by remember(activeUrl) { mutableStateOf(activeUrl ?: "") }
    var currentPageTitle by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var showSiteDialog by remember { mutableStateOf(false) }
    var editingSite by remember { mutableStateOf<WebSite?>(null) }

    val webViewHolder = remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = activeUrl != null) {
        val wv = webViewHolder.value
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onOpenUrl(null)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Address & Browser Controls Header
        Surface(
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (activeUrl != null) {
                        IconButton(
                            onClick = { onOpenUrl(null) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.Home, contentDescription = "Saved Websites")
                        }
                    }

                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Enter any book website URL or search...") },
                        leadingIcon = {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (addressInput.isNotBlank()) {
                                    IconButton(
                                        onClick = { addressInput = "" },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        val normalized = normalizeBrowserUrl(addressInput)
                                        if (normalized.isNotEmpty()) {
                                            addressInput = normalized
                                            onOpenUrl(normalized)
                                        }
                                    },
                                    enabled = addressInput.isNotBlank(),
                                ) {
                                    Text("Go")
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                val normalized = normalizeBrowserUrl(addressInput)
                                if (normalized.isNotEmpty()) {
                                    addressInput = normalized
                                    onOpenUrl(normalized)
                                }
                            },
                        ),
                        shape = RoundedCornerShape(14.dp),
                    )
                }

                if (activeUrl != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { webViewHolder.value?.goBack() },
                                enabled = canGoBack,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            IconButton(
                                onClick = { webViewHolder.value?.goForward() },
                                enabled = canGoForward,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
                            }
                            IconButton(
                                onClick = { webViewHolder.value?.reload() },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Reload")
                            }
                        }

                        Text(
                            text = currentPageTitle.ifBlank { activeUrl },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val wv = webViewHolder.value ?: return@IconButton
                                    val liveUrl = wv.url ?: activeUrl
                                    val ua = wv.settings.userAgentString
                                    val fallbackTitle = currentPageTitle.ifBlank { Uri.parse(liveUrl).host ?: "Web Comic" }
                                    val extractJs = """
                                        (function() {
                                          var urls = [];
                                          var seen = new Set();
                                          var imgs = document.querySelectorAll('img');
                                          for (var i = 0; i < imgs.length; i++) {
                                            var img = imgs[i];
                                            var raw = img.currentSrc || img.getAttribute('src') || img.getAttribute('data-src') || img.getAttribute('data-original') || img.getAttribute('data-lazy-src') || '';
                                            if (!raw || raw.indexOf('data:') === 0) continue;
                                            var abs = '';
                                            try { abs = new URL(raw, location.href).href; } catch(e) { continue; }
                                            if (!/^https?:/i.test(abs)) continue;
                                            var low = abs.toLowerCase();
                                            if (low.includes('favicon') || low.includes('avatar') || low.includes('emoji') || low.endsWith('.svg')) continue;
                                            var rect = img.getBoundingClientRect();
                                            var natW = img.naturalWidth || 0;
                                            var natH = img.naturalHeight || 0;
                                            var looksLikePanel = (natW >= 260 && natH >= 180) || (rect.width >= 240 && rect.height >= 180);
                                            if (!looksLikePanel) continue;
                                            if (seen.has(abs)) continue;
                                            seen.add(abs);
                                            urls.push(abs);
                                            if (urls.length >= 200) break;
                                          }
                                          return JSON.stringify({ title: document.title || '', urls: urls });
                                        })();
                                    """.trimIndent()
                                    wv.evaluateJavascript(extractJs) { rawResult ->
                                        val parsed = runCatching {
                                            val unquoted = JSONObject("{\"v\":$rawResult}").optString("v", rawResult)
                                            JSONObject(unquoted)
                                        }.getOrNull()
                                        val title = parsed?.optString("title")?.takeIf { it.isNotBlank() } ?: fallbackTitle
                                        val arr = parsed?.optJSONArray("urls")
                                        val urls = mutableListOf<String>()
                                        if (arr != null) {
                                            for (i in 0 until arr.length()) {
                                                arr.optString(i).takeIf { it.isNotBlank() }?.let { urls += it }
                                            }
                                        }
                                        onPackWebComic(title, liveUrl, urls, ua, liveUrl)
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Default.CollectionsBookmark, contentDescription = "Save Comic Panels (.cbz)")
                            }
                            IconButton(
                                onClick = {
                                    val liveUrl = webViewHolder.value?.url ?: activeUrl
                                    editingSite = WebSite(
                                        id = "",
                                        name = currentPageTitle.ifBlank { Uri.parse(liveUrl).host ?: "Book Website" },
                                        url = liveUrl,
                                        description = "",
                                        addedAtEpochSec = 0L,
                                    )
                                    showSiteDialog = true
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark Website")
                            }
                            IconButton(
                                onClick = {
                                    val liveUrl = webViewHolder.value?.url ?: activeUrl
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(liveUrl)))
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = "Open in External Browser")
                            }
                        }
                    }

                    if (loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        if (isDownloadingFromWeb) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Downloading book into your OpenLeaf library...",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        } else if (lastDownloadedBook != null) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Added to Library",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = lastDownloadedBook.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = {
                            onDismissDownloadedBanner()
                            onReadBook(lastDownloadedBook)
                        }) {
                            Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Read")
                        }
                        IconButton(onClick = onDismissDownloadedBanner) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss")
                        }
                    }
                }
            }
        }

        if (activeUrl == null) {
            SavedWebSitesHome(
                sites = sites,
                onOpenSite = { url ->
                    addressInput = url
                    onOpenUrl(url)
                },
                onAddNew = {
                    editingSite = null
                    showSiteDialog = true
                },
                onEditSite = { site ->
                    editingSite = site
                    showSiteDialog = true
                },
                onDeleteSite = { site -> onDeleteSite(site.id) },
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.setSupportMultipleWindows(false)
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) {
                                        currentPageTitle = title
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val uri = request?.url ?: return false
                                    val rawUrl = uri.toString()
                                    val urlStr = unwrapRedirectUrl(rawUrl)
                                    val targetUri = Uri.parse(urlStr)
                                    val scheme = targetUri.scheme?.lowercase() ?: ""
                                    if (scheme != "http" && scheme != "https") {
                                        return true
                                    }
                                    if (isDirectBookFileUrl(urlStr)) {
                                        onDownloadDetected(
                                            urlStr,
                                            view?.settings?.userAgentString,
                                            null,
                                            null,
                                            view?.url,
                                        )
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    if (!url.isNullOrBlank()) {
                                        addressInput = url
                                    }
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (!url.isNullOrBlank()) {
                                        addressInput = url
                                    }
                                    currentPageTitle = view?.title ?: ""
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }
                            }

                            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                                val guessed = URLUtil.guessFileName(url, contentDisposition, mimetype)
                                val lowerMime = mimetype?.lowercase().orEmpty()
                                val lowerUrl = url.lowercase()
                                val isLikelyBook = isDirectBookFileUrl(url) ||
                                    guessed.endsWith(".epub", ignoreCase = true) ||
                                    guessed.endsWith(".fb2", ignoreCase = true) ||
                                    guessed.endsWith(".pdf", ignoreCase = true) ||
                                    guessed.endsWith(".cbz", ignoreCase = true) ||
                                    guessed.endsWith(".cbr", ignoreCase = true) ||
                                    guessed.endsWith(".cbt", ignoreCase = true) ||
                                    guessed.endsWith(".txt", ignoreCase = true) ||
                                    lowerMime.contains("epub") ||
                                    lowerMime.contains("fictionbook") ||
                                    lowerMime.contains("cbz") ||
                                    lowerMime.contains("cbr") ||
                                    lowerMime.contains("cbt") ||
                                    lowerMime.contains("comicbook") ||
                                    lowerMime.contains("pdf") ||
                                    lowerMime.contains("octet-stream") ||
                                    lowerMime.startsWith("text/plain") ||
                                    lowerUrl.contains("download")
                                if (isLikelyBook) {
                                    onDownloadDetected(url, userAgent, contentDisposition, mimetype, this.url)
                                } else {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                }
                            }

                            webViewHolder.value = this
                            tag = activeUrl
                            loadUrl(activeUrl)
                        }
                    },
                    update = { wv ->
                        val loaded = wv.url
                        val target = activeUrl
                        if (loaded == null) {
                            wv.tag = target
                            wv.loadUrl(target)
                        } else if (wv.tag != target) {
                            // Only reload programmatically when activeUrl actually changed via Compose state
                            wv.tag = target
                            if (loaded != target) {
                                wv.loadUrl(target)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                DisposableEffect(Unit) {
                    onDispose {
                        webViewHolder.value?.stopLoading()
                        webViewHolder.value?.destroy()
                        webViewHolder.value = null
                    }
                }
            }
        }
    }

    if (showSiteDialog) {
        WebSiteEditorDialog(
            initial = editingSite,
            onDismiss = { showSiteDialog = false },
            onSave = { saved ->
                onSaveSite(saved)
                showSiteDialog = false
            },
        )
    }
}

@Composable
private fun SavedWebSitesHome(
    sites: List<WebSite>,
    onOpenSite: (String) -> Unit,
    onAddNew: () -> Unit,
    onEditSite: (WebSite) -> Unit,
    onDeleteSite: (WebSite) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Web Bookmarks",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = "Browse any book, manga, or comic website directly; tap EPUB, CBZ, PDF, or TXT downloads or pack comic strip pages into a CBZ.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onAddNew) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Site")
                }
            }
        }

        if (sites.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("No saved websites", fontWeight = FontWeight.Bold)
                        Text(
                            "Enter any URL above or tap 'Add Site' to save your favorite online book sites.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        } else {
            items(sites, key = { it.id }) { site ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSite(site.url) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = site.name,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = site.url,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (site.description.isNotBlank()) {
                                Text(
                                    text = site.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        Row {
                            IconButton(onClick = { onEditSite(site) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit Website")
                            }
                            IconButton(onClick = { onDeleteSite(site) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Remove Website")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WebSiteEditorDialog(
    initial: WebSite?,
    onDismiss: () -> Unit,
    onSave: (WebSite) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var url by remember(initial) { mutableStateOf(initial?.url ?: "https://") }
    var description by remember(initial) { mutableStateOf(initial?.description ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial?.id?.isNotBlank() == true) "Edit Website" else "Save Book Website") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Website Name") },
                    placeholder = { Text("e.g. Standard Ebooks") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Website URL") },
                    placeholder = { Text("https://example.org") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val normalizedUrl = normalizeBrowserUrl(url)
                    onSave(
                        WebSite(
                            id = initial?.id ?: "",
                            name = name.trim(),
                            url = normalizedUrl,
                            description = description.trim(),
                            addedAtEpochSec = initial?.addedAtEpochSec ?: 0L,
                        ),
                    )
                },
                enabled = name.isNotBlank() && url.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

internal fun normalizeBrowserUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return trimmed
    if (!trimmed.contains(" ") && trimmed.contains(".")) {
        return if (trimmed.contains(":") && !trimmed.startsWith("www.")) {
            "http://$trimmed"
        } else {
            "https://$trimmed"
        }
    }
    return "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
}

private fun unwrapRedirectUrl(url: String): String {
    return runCatching {
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase().orEmpty()
        if (host.contains("google.") && uri.path == "/url") {
            val target = uri.getQueryParameter("q") ?: uri.getQueryParameter("url")
            if (!target.isNullOrBlank() && (target.startsWith("http://") || target.startsWith("https://"))) {
                return target
            }
        }
        url
    }.getOrDefault(url)
}

private fun isDirectBookFileUrl(url: String): Boolean {
    val clean = url.substringBefore('#').substringBefore('?').lowercase()
    if (clean.endsWith(".html") || clean.endsWith(".htm")) return false
    return clean.endsWith(".epub") ||
        clean.endsWith(".fb2") ||
        clean.endsWith(".fb2.zip") ||
        clean.endsWith(".pdf") ||
        clean.endsWith(".cbz") ||
        clean.endsWith(".cbr") ||
        clean.endsWith(".cbt") ||
        clean.endsWith(".txt") ||
        Regex(".*/pdf/[^/]+$").matches(clean)
}
