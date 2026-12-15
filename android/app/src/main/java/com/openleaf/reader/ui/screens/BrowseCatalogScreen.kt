package com.openleaf.reader.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openleaf.reader.ui.components.CatalogBookCard
import uniffi.openleaf_core.BrowseCatalogPage
import uniffi.openleaf_core.CatalogBook

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseCatalogScreen(
    title: String,
    fallbackWebUrl: String?,
    page: BrowseCatalogPage?,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    canNavigateBackShelf: Boolean,
    downloadingBookId: String?,
    errorMessage: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenShelf: (String) -> Unit,
    onLoadMore: (String) -> Unit,
    onDownloadBook: (CatalogBook) -> Unit,
    onOpenInWebBrowser: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var filterQuery by remember(page?.currentUrl) { mutableStateOf("") }

    BackHandler { onBack() }

    val needle = filterQuery.trim().lowercase()
    val filteredShelves = remember(page?.shelves, needle) {
        val all = page?.shelves.orEmpty()
        if (needle.isEmpty()) all
        else all.filter {
            it.title.lowercase().contains(needle) ||
                (it.subtitle?.lowercase()?.contains(needle) == true)
        }
    }
    val filteredBooks = remember(page?.books, needle) {
        val all = page?.books.orEmpty()
        if (needle.isEmpty()) all
        else all.filter { b ->
            b.title.lowercase().contains(needle) ||
                b.authors.any { it.lowercase().contains(needle) }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (canNavigateBackShelf) "Previous Shelf" else "Close Catalog",
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = page?.sourceTitle?.ifBlank { title } ?: title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (page != null) {
                            Text(
                                text = page.currentUrl,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    val webUrl = page?.currentUrl ?: fallbackWebUrl
                    if (!webUrl.isNullOrBlank()) {
                        IconButton(onClick = { onOpenInWebBrowser(webUrl) }) {
                            Icon(Icons.Default.Language, contentDescription = "Open in Web Browser")
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = !isLoading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload Catalog")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            if (page != null && (page.books.isNotEmpty() || page.shelves.isNotEmpty())) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    placeholder = { Text("Filter titles, authors, or shelves...") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filterQuery.isNotEmpty()) {
                            IconButton(onClick = { filterQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear Filter")
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                )
            }

            if (isLoading && page == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator()
                        Text("Loading catalog...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else if (errorMessage != null && page == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Could not load catalog", fontWeight = FontWeight.Bold)
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onRefresh) { Text("Retry") }
                                if (!fallbackWebUrl.isNullOrBlank()) {
                                    OutlinedButton(onClick = { onOpenInWebBrowser(fallbackWebUrl) }) {
                                        Text("Open in Web")
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (page != null && filteredBooks.isEmpty() && filteredShelves.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = if (needle.isNotEmpty()) "No items match \"$filterQuery\"" else "No direct book feeds on this page",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "If this source points to an interactive website instead of an OPDS/JSON feed or direct .epub/.pdf page, open it in OpenLeaf's built-in Web Browser.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onRefresh) { Text("Refresh") }
                                Button(onClick = { onOpenInWebBrowser(page.currentUrl) }) {
                                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Open in Web Browser")
                                }
                            }
                        }
                    }
                }
            } else if (page != null) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (filteredShelves.isNotEmpty()) {
                        item {
                            Text(
                                text = "Categories & Shelves (${filteredShelves.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        itemsIndexed(filteredShelves, key = { idx, shelf -> "${shelf.url}_$idx" }) { _, shelf ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenShelf(shelf.url) },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = shelf.title,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                        if (!shelf.subtitle.isNullOrBlank()) {
                                            Text(
                                                text = shelf.subtitle!!,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Icon(
                                        Icons.Default.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }
                    }

                    if (filteredBooks.isNotEmpty()) {
                        item {
                            Text(
                                text = "Books (${filteredBooks.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        itemsIndexed(filteredBooks, key = { idx, book -> "${book.id}_$idx" }) { _, book ->
                            CatalogBookCard(
                                book = book,
                                isDownloading = downloadingBookId == book.id,
                                onDownload = { onDownloadBook(book) },
                            )
                        }
                    }

                    val nextUrl = page.nextPageUrl
                    if (!nextUrl.isNullOrBlank()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                OutlinedButton(
                                    onClick = { onLoadMore(nextUrl) },
                                    enabled = !isLoadingMore,
                                ) {
                                    if (isLoadingMore) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Loading more...")
                                    } else {
                                        Text("Load More Books")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
