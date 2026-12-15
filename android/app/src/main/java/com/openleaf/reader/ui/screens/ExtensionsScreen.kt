package com.openleaf.reader.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uniffi.openleaf_core.BookFormat
import uniffi.openleaf_core.ExtensionKind
import uniffi.openleaf_core.ExtensionTestResult
import uniffi.openleaf_core.LibraryExtension
import uniffi.openleaf_core.WebSite

@Composable
fun ExtensionsScreen(
    extensions: List<LibraryExtension>,
    testResult: ExtensionTestResult?,
    isTesting: Boolean,
    isAutoAdding: Boolean,
    exportedJson: String?,
    onToggleExtension: (String, Boolean) -> Unit,
    onSaveExtension: (LibraryExtension) -> Unit,
    onAutoAddExtension: (url: String, nameHint: String?) -> Unit,
    onDeleteExtension: (String) -> Unit,
    onTestExtension: (LibraryExtension, String) -> Unit,
    onClearTestResult: () -> Unit,
    onImportJson: (String) -> Unit,
    onInstallFromUrl: (String) -> Unit,
    onExportJson: (String) -> Unit,
    onClearExportJson: () -> Unit,
    onBrowseExtension: (LibraryExtension) -> Unit,
    onOpenInWebBrowser: (String) -> Unit,
    onSaveWebSiteAndOpen: (WebSite) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editingExt by remember { mutableStateOf<LibraryExtension?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showAddWebsiteDialog by remember { mutableStateOf(false) }
    var quickUrl by remember { mutableStateOf("") }
    var quickName by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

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
                        text = "Extension Manager",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = "Paste any HTML, JavaScript, OPDS, or JSON website link — OpenLeaf auto-configures search & downloads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Paste Any Website Link", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = quickUrl,
                        onValueChange = { quickUrl = it },
                        label = { Text("Website, OPDS, or JSON link") },
                        placeholder = { Text("https://standardebooks.org or https://openstax.org") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.AddLink, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = quickName,
                        onValueChange = { quickName = it },
                        label = { Text("Name (optional — auto-detected)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = {
                                val u = quickUrl.trim()
                                val n = quickName.trim().ifEmpty { null }
                                if (u.isNotEmpty()) {
                                    onAutoAddExtension(u, n)
                                    quickUrl = ""
                                    quickName = ""
                                }
                            },
                            enabled = quickUrl.isNotBlank() && !isAutoAdding,
                        ) {
                            if (isAutoAdding) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Inspecting site...")
                            } else {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add Source")
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = {
                    onClearTestResult()
                    editingExt = null
                    showCreateDialog = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Custom / CSS Rule")
                }
                OutlinedButton(onClick = { showAddWebsiteDialog = true }) {
                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Bookmark to Web Tab")
                }
                OutlinedButton(onClick = { showImportDialog = true }) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import JSON")
                }
            }
        }

        if (extensions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("No extensions installed", fontWeight = FontWeight.Bold)
                        Text(
                            "Tap 'New Extension' to connect an OPDS feed (like Calibre or Kavita), a JSON book API, or an HTML library page.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        } else {
            items(extensions, key = { it.id }) { ext ->
                ExtensionCard(
                    ext = ext,
                    onBrowse = { onBrowseExtension(ext) },
                    onOpenWeb = {
                        val raw = ext.browseUrl?.takeIf { it.isNotBlank() } ?: ext.searchUrlTemplate
                        val clean = raw.replace("{query}", "").replace("{searchTerms}", "")
                        onOpenInWebBrowser(clean)
                    },
                    onToggle = { enabled -> onToggleExtension(ext.id, enabled) },
                    onEdit = {
                        onClearTestResult()
                        editingExt = ext
                        showCreateDialog = true
                    },
                    onTest = {
                        onClearTestResult()
                        editingExt = ext
                        showCreateDialog = true
                        onTestExtension(ext, "science")
                    },
                    onShare = { onExportJson(ext.id) },
                    onDelete = { onDeleteExtension(ext.id) },
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Quick Starter Templates", fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = { showAddWebsiteDialog = true }) {
                            Text("+ Website")
                        }
                        OutlinedButton(onClick = {
                            onClearTestResult()
                            editingExt = LibraryExtension(
                                id = "",
                                name = "My Calibre OPDS",
                                description = "Self-hosted Calibre or Kavita OPDS catalog",
                                kind = ExtensionKind.OPDS,
                                enabled = true,
                                searchUrlTemplate = "http://192.168.1.100:8080/opds/search/{query}",
                                browseUrl = null,
                                resultsPath = null,
                                titleField = null,
                                authorField = null,
                                summaryField = null,
                                coverUrlField = null,
                                downloadUrlField = null,
                                downloadUrlPrefix = null,
                                coverUrlPrefix = null,
                                defaultFormat = BookFormat.EPUB,
                                authHeader = null,
                                resultSelector = null,
                                downloadSelector = null,
                                useWebviewJs = false,
                                siteUrl = null,
                            )
                            showCreateDialog = true
                        }) { Text("+ Calibre OPDS") }

                        OutlinedButton(onClick = {
                            onClearTestResult()
                            editingExt = LibraryExtension(
                                id = "",
                                name = "Custom JSON Library",
                                description = "Any REST API returning a JSON list of books",
                                kind = ExtensionKind.JSON_API,
                                enabled = true,
                                searchUrlTemplate = "https://example.org/api/books?q={query}",
                                browseUrl = null,
                                resultsPath = "results",
                                titleField = "title",
                                authorField = "author",
                                summaryField = "summary",
                                coverUrlField = "cover_url",
                                downloadUrlField = "download_url",
                                downloadUrlPrefix = null,
                                coverUrlPrefix = null,
                                defaultFormat = BookFormat.EPUB,
                                authHeader = null,
                                resultSelector = null,
                                downloadSelector = null,
                                useWebviewJs = false,
                                siteUrl = null,
                            )
                            showCreateDialog = true
                        }) { Text("+ JSON API") }

                        OutlinedButton(onClick = {
                            onClearTestResult()
                            editingExt = LibraryExtension(
                                id = "",
                                name = "Custom JS / HTML Website",
                                description = "Crawls any HTML or JS website with optional CSS selectors",
                                kind = ExtensionKind.SMART_WEB,
                                enabled = true,
                                searchUrlTemplate = "https://example.org/search?q={query}",
                                browseUrl = "https://example.org/",
                                resultsPath = null,
                                titleField = null,
                                authorField = null,
                                summaryField = null,
                                coverUrlField = null,
                                downloadUrlField = null,
                                downloadUrlPrefix = null,
                                coverUrlPrefix = null,
                                defaultFormat = BookFormat.EPUB,
                                authHeader = null,
                                resultSelector = null,
                                downloadSelector = null,
                                useWebviewJs = true,
                                siteUrl = "https://example.org/",
                            )
                            showCreateDialog = true
                        }) { Text("+ Smart Web Rule") }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        ExtensionEditorDialog(
            initial = editingExt,
            testResult = testResult,
            isTesting = isTesting,
            onDismiss = {
                showCreateDialog = false
                onClearTestResult()
            },
            onTest = onTestExtension,
            onSave = { saved ->
                onSaveExtension(saved)
                showCreateDialog = false
                onClearTestResult()
            },
        )
    }

    if (showImportDialog) {
        ImportExtensionDialog(
            onDismiss = { showImportDialog = false },
            onImportJson = { json ->
                onImportJson(json)
                showImportDialog = false
            },
            onInstallFromUrl = { url ->
                onInstallFromUrl(url)
                showImportDialog = false
            },
        )
    }

    if (showAddWebsiteDialog) {
        WebSiteEditorDialog(
            initial = null,
            onDismiss = { showAddWebsiteDialog = false },
            onSave = { site ->
                onSaveWebSiteAndOpen(site)
                showAddWebsiteDialog = false
            },
        )
    }

    if (exportedJson != null) {
        AlertDialog(
            onDismissRequest = onClearExportJson,
            title = { Text("Extension JSON") },
            text = {
                OutlinedTextField(
                    value = exportedJson,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(exportedJson))
                    onClearExportJson()
                }) { Text("Copy & Close") }
            },
            dismissButton = {
                TextButton(onClick = onClearExportJson) { Text("Close") }
            },
        )
    }
}

@Composable
private fun ExtensionCard(
    ext: LibraryExtension,
    onBrowse: () -> Unit,
    onOpenWeb: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onBrowse),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ext.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(
                                    text = ext.kind.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                            if (ext.useWebviewJs) {
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    shape = RoundedCornerShape(4.dp),
                                ) {
                                    Text(
                                        text = "JS DOM",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Switch(checked = ext.enabled, onCheckedChange = onToggle)
            }
            if (ext.description.isNotBlank()) {
                Text(
                    text = ext.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(
                text = ext.searchUrlTemplate,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(onClick = onBrowse) {
                    Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Browse")
                }
                Row {
                    IconButton(onClick = onOpenWeb) {
                        Icon(Icons.Default.Language, contentDescription = "Open in Web Browser")
                    }
                    IconButton(onClick = onTest) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Test")
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit")
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Default.Code, contentDescription = "Export JSON")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete")
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionEditorDialog(
    initial: LibraryExtension?,
    testResult: ExtensionTestResult?,
    isTesting: Boolean,
    onDismiss: () -> Unit,
    onTest: (LibraryExtension, String) -> Unit,
    onSave: (LibraryExtension) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var description by remember(initial) { mutableStateOf(initial?.description ?: "") }
    var kind by remember(initial) { mutableStateOf(initial?.kind ?: ExtensionKind.SMART_WEB) }
    var searchUrl by remember(initial) { mutableStateOf(initial?.searchUrlTemplate ?: "") }
    var browseUrl by remember(initial) { mutableStateOf(initial?.browseUrl ?: "") }
    var resultsPath by remember(initial) { mutableStateOf(initial?.resultsPath ?: "results") }
    var titleField by remember(initial) { mutableStateOf(initial?.titleField ?: "title") }
    var authorField by remember(initial) { mutableStateOf(initial?.authorField ?: "author") }
    var downloadField by remember(initial) { mutableStateOf(initial?.downloadUrlField ?: "download_url") }
    var coverField by remember(initial) { mutableStateOf(initial?.coverUrlField ?: "") }
    var dlPrefix by remember(initial) { mutableStateOf(initial?.downloadUrlPrefix ?: "") }
    var authHeader by remember(initial) { mutableStateOf(initial?.authHeader ?: "") }
    var defaultFmt by remember(initial) { mutableStateOf(initial?.defaultFormat ?: BookFormat.EPUB) }
    var resultSelector by remember(initial) { mutableStateOf(initial?.resultSelector ?: "") }
    var downloadSelector by remember(initial) { mutableStateOf(initial?.downloadSelector ?: "") }
    var useWebviewJs by remember(initial) { mutableStateOf(initial?.useWebviewJs ?: false) }
    var testQuery by remember { mutableStateOf("pride") }

    fun buildModel(): LibraryExtension = LibraryExtension(
        id = initial?.id ?: "",
        name = name.trim(),
        description = description.trim(),
        kind = kind,
        enabled = initial?.enabled ?: true,
        searchUrlTemplate = searchUrl.trim(),
        browseUrl = browseUrl.trim().ifEmpty { null },
        resultsPath = if (kind == ExtensionKind.JSON_API) resultsPath.trim().ifEmpty { null } else null,
        titleField = if (kind == ExtensionKind.JSON_API) titleField.trim().ifEmpty { null } else null,
        authorField = if (kind == ExtensionKind.JSON_API) authorField.trim().ifEmpty { null } else null,
        summaryField = initial?.summaryField,
        coverUrlField = if (kind == ExtensionKind.JSON_API) coverField.trim().ifEmpty { null } else null,
        downloadUrlField = if (kind == ExtensionKind.JSON_API) downloadField.trim().ifEmpty { null } else null,
        downloadUrlPrefix = if (kind == ExtensionKind.JSON_API) dlPrefix.trim().ifEmpty { null } else null,
        coverUrlPrefix = initial?.coverUrlPrefix,
        defaultFormat = defaultFmt,
        authHeader = authHeader.trim().ifEmpty { null },
        resultSelector = if (kind == ExtensionKind.SMART_WEB || kind == ExtensionKind.HTML_LINKS) {
            resultSelector.trim().ifEmpty { null }
        } else null,
        downloadSelector = if (kind == ExtensionKind.SMART_WEB || kind == ExtensionKind.HTML_LINKS) {
            downloadSelector.trim().ifEmpty { null }
        } else null,
        useWebviewJs = if (kind == ExtensionKind.SMART_WEB || kind == ExtensionKind.HTML_LINKS) useWebviewJs else false,
        siteUrl = initial?.siteUrl,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial?.id?.isNotBlank() == true) "Edit Extension" else "Create Library Extension") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ExtensionKind.entries.forEach { k ->
                        FilterChip(
                            selected = kind == k,
                            onClick = { kind = k },
                            label = { Text(k.name) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Library Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = searchUrl,
                    onValueChange = { searchUrl = it },
                    label = { Text("Search URL (use {query})") },
                    placeholder = { Text("https://.../search?q={query} or catalog URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = browseUrl,
                    onValueChange = { browseUrl = it },
                    label = { Text("Browse Catalog URL (optional)") },
                    placeholder = { Text("https://.../opds/new or feed URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (kind == ExtensionKind.SMART_WEB || kind == ExtensionKind.HTML_LINKS) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Run JavaScript (WebView DOM)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "Needed for React/Vue/SPA sites or sites with JS search.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = useWebviewJs, onCheckedChange = { useWebviewJs = it })
                    }
                    OutlinedTextField(
                        value = resultSelector,
                        onValueChange = { resultSelector = it },
                        label = { Text("Book Link CSS Selector (optional)") },
                        placeholder = { Text("e.g. .book-card a") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = downloadSelector,
                        onValueChange = { downloadSelector = it },
                        label = { Text("Download Link CSS Selector (optional)") },
                        placeholder = { Text("e.g. a[href$='.epub'], a.download-pdf") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (kind == ExtensionKind.JSON_API) {
                    OutlinedTextField(
                        value = resultsPath,
                        onValueChange = { resultsPath = it },
                        label = { Text("JSON Array Path (e.g. results or response.docs)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = titleField,
                        onValueChange = { titleField = it },
                        label = { Text("Title Field Path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = authorField,
                        onValueChange = { authorField = it },
                        label = { Text("Author Field Path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = downloadField,
                        onValueChange = { downloadField = it },
                        label = { Text("Download URL Field Path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = coverField,
                        onValueChange = { coverField = it },
                        label = { Text("Cover URL Field Path (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = dlPrefix,
                        onValueChange = { dlPrefix = it },
                        label = { Text("Download URL Prefix (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BookFormat.entries.forEach { f ->
                            FilterChip(
                                selected = defaultFmt == f,
                                onClick = { defaultFmt = f },
                                label = { Text(f.name) },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = authHeader,
                    onValueChange = { authHeader = it },
                    label = { Text("Authorization Header (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = testQuery,
                        onValueChange = { testQuery = it },
                        label = { Text("Test Query") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onTest(buildModel(), testQuery) },
                        enabled = !isTesting && name.isNotBlank() && searchUrl.isNotBlank(),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Test")
                        }
                    }
                }

                if (testResult != null) {
                    Surface(
                        color = if (testResult.ok) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(testResult.message, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            testResult.sampleTitles.forEach { t ->
                                Text("• $t", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(buildModel()) },
                enabled = name.isNotBlank() && searchUrl.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ImportExtensionDialog(
    onDismiss: () -> Unit,
    onImportJson: (String) -> Unit,
    onInstallFromUrl: (String) -> Unit,
) {
    var modeUrl by remember { mutableStateOf(true) }
    var urlText by remember { mutableStateOf("") }
    var jsonText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Library Extension") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = modeUrl, onClick = { modeUrl = true }, label = { Text("From URL") })
                    FilterChip(selected = !modeUrl, onClick = { modeUrl = false }, label = { Text("Paste JSON") })
                }
                if (modeUrl) {
                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it },
                        label = { Text("https://.../extension.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = jsonText,
                        onValueChange = { jsonText = it },
                        label = { Text("Paste Extension JSON object or array") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (modeUrl && urlText.isNotBlank()) onInstallFromUrl(urlText)
                    else if (!modeUrl && jsonText.isNotBlank()) onImportJson(jsonText)
                },
            ) { Text("Install") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
