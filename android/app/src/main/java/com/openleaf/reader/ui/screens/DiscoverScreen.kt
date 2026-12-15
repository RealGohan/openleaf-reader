package com.openleaf.reader.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.openleaf.reader.ui.components.CatalogBookCard
import uniffi.openleaf_core.CatalogBook
import uniffi.openleaf_core.CatalogSource
import uniffi.openleaf_core.LibraryExtension

@Composable
fun DiscoverScreen(
    searchQuery: String,
    hasSearched: Boolean,
    selectedSources: Set<CatalogSource>,
    extensions: List<LibraryExtension>,
    featuredBooks: List<CatalogBook>,
    searchResults: List<CatalogBook>,
    isSearching: Boolean,
    isLoadingFeatured: Boolean,
    downloadingBookId: String?,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleSource: (CatalogSource) -> Unit,
    onDownloadBook: (CatalogBook) -> Unit,
    onOpenExtensions: () -> Unit,
    onBrowseBuiltin: (CatalogSource) -> Unit,
    onBrowseExtension: (LibraryExtension) -> Unit,
    onOpenWebBrowser: () -> Unit,
    onImportLocal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeList = if (hasSearched) searchResults else featuredBooks
    val enabledExtCount = extensions.count { it.enabled }
    var showCatalogFilters by remember { mutableStateOf(false) }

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
                        text = "Search Books",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = "Search open libraries, classics & textbooks — tap any book to read.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search book title or author...") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear")
                            }
                        }
                        TextButton(onClick = onSearch, enabled = searchQuery.isNotBlank() && !isSearching) {
                            Text("Search")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                shape = RoundedCornerShape(14.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = showCatalogFilters,
                    onClick = { showCatalogFilters = !showCatalogFilters },
                    leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    trailingIcon = {
                        Icon(
                            if (showCatalogFilters) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text("Sources & Catalogs (${selectedSources.size})") },
                )
                TextButton(onClick = onOpenWebBrowser) {
                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Web")
                }
            }
        }

        if (showCatalogFilters) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SourceChip(
                            label = "Gutenberg",
                            selected = selectedSources.contains(CatalogSource.GUTENBERG),
                            onClick = { onToggleSource(CatalogSource.GUTENBERG) },
                        )
                        SourceChip(
                            label = "Open Library",
                            selected = selectedSources.contains(CatalogSource.OPEN_LIBRARY),
                            onClick = { onToggleSource(CatalogSource.OPEN_LIBRARY) },
                        )
                        SourceChip(
                            label = "Internet Archive",
                            selected = selectedSources.contains(CatalogSource.INTERNET_ARCHIVE),
                            onClick = { onToggleSource(CatalogSource.INTERNET_ARCHIVE) },
                        )
                        SourceChip(
                            label = "Open Books PDF",
                            selected = selectedSources.contains(CatalogSource.OPEN_BOOKS),
                            onClick = { onToggleSource(CatalogSource.OPEN_BOOKS) },
                        )
                        SourceChip(
                            label = "arXiv Papers",
                            selected = selectedSources.contains(CatalogSource.ARXIV),
                            onClick = { onToggleSource(CatalogSource.ARXIV) },
                        )
                        SourceChip(
                            label = "Extensions ($enabledExtCount)",
                            selected = selectedSources.contains(CatalogSource.EXTENSION),
                            onClick = { onToggleSource(CatalogSource.EXTENSION) },
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        extensions.filter { it.enabled }.forEach { ext ->
                            AssistChip(
                                onClick = { onBrowseExtension(ext) },
                                leadingIcon = { Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Browse ${ext.name}") },
                            )
                        }
                        listOf(
                            CatalogSource.GUTENBERG to "Browse Gutenberg",
                            CatalogSource.OPEN_BOOKS to "Browse Open Books",
                            CatalogSource.INTERNET_ARCHIVE to "Browse Archive",
                            CatalogSource.OPEN_LIBRARY to "Browse Open Library",
                            CatalogSource.ARXIV to "Browse arXiv",
                        ).forEach { (source, title) ->
                            AssistChip(
                                onClick = { onBrowseBuiltin(source) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(title) },
                            )
                        }
                    }
                }
            }
        }

        if (isSearching || (isLoadingFeatured && activeList.isEmpty())) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(if (isSearching) "Searching open libraries..." else "Loading popular public-domain books...")
                }
            }
        } else if (hasSearched && activeList.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("No matching free books found", fontWeight = FontWeight.Bold)
                        Text(
                            "OpenLeaf searches legal public-domain and open-access libraries automatically (recent copyrighted bestsellers aren't hosted freely). Try a classic title/author, browse sites in the Web tab, or import an EPUB/PDF from your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(onClick = onOpenWebBrowser) {
                                Text("Open Web Tab")
                            }
                            OutlinedButton(onClick = onImportLocal) {
                                Text("Import File")
                            }
                            OutlinedButton(onClick = onOpenExtensions) {
                                Text("Sources")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Text(
                    text = if (hasSearched) "${searchResults.size} best matches" else "Popular Public Domain",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            itemsIndexed(activeList, key = { idx, book -> "${book.id}_$idx" }) { _, book ->
                CatalogBookCard(
                    book = book,
                    isDownloading = downloadingBookId == book.id,
                    onDownload = { onDownloadBook(book) },
                )
            }
        }
    }
}

@Composable
private fun SourceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
        } else null,
    )
}
