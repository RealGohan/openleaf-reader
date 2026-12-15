package com.openleaf.reader.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openleaf.reader.ui.components.BookCover
import uniffi.openleaf_core.BookFormat
import uniffi.openleaf_core.LibraryBook
import uniffi.openleaf_core.ReadingStats
import kotlin.math.roundToInt

private sealed interface LibraryFilter {
    data object All : LibraryFilter
    data object Books : LibraryFilter
    data object Comics : LibraryFilter
    data object Pdfs : LibraryFilter
    data object Unread : LibraryFilter
    data object Finished : LibraryFilter
    data class Shelf(val name: String) : LibraryFilter
}

private sealed interface LibraryListItem {
    data class SingleBook(val book: LibraryBook) : LibraryListItem
    data class SeriesGroup(val seriesName: String, val books: List<LibraryBook>) : LibraryListItem
}

@Composable
fun LibraryScreen(
    books: List<LibraryBook>,
    stats: ReadingStats?,
    customShelves: List<String> = emptyList(),
    onOpenBook: (LibraryBook) -> Unit,
    onDeleteBook: (String) -> Unit,
    onImportLocal: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenStats: () -> Unit,
    onCreateShelf: (String) -> Unit = {},
    onDeleteShelf: (String) -> Unit = {},
    onSetBookShelves: (String, List<String>) -> Unit = { _, _ -> },
    onSetBookSeries: (String, String?, UInt?) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf<LibraryFilter>(LibraryFilter.All) }
    var groupSeries by remember { mutableStateOf(true) }
    val expandedSeries = remember { mutableStateMapOf<String, Boolean>() }

    var showCreateShelfDialog by remember { mutableStateOf(false) }
    var newShelfName by remember { mutableStateOf("") }
    var editingBook by remember { mutableStateOf<LibraryBook?>(null) }

    val filteredBooks = remember(books, searchQuery, activeFilter) {
        val q = searchQuery.trim().lowercase()
        books.filter { b ->
            val matchesFilter = when (val f = activeFilter) {
                LibraryFilter.All -> true
                LibraryFilter.Books -> b.format == BookFormat.EPUB || b.format == BookFormat.FB2 || b.format == BookFormat.TXT
                LibraryFilter.Comics -> b.format == BookFormat.CBZ || b.format == BookFormat.CBR || b.format == BookFormat.CBT
                LibraryFilter.Pdfs -> b.format == BookFormat.PDF
                LibraryFilter.Unread -> !b.isFinished && b.progressPercent < 99.0
                LibraryFilter.Finished -> b.isFinished
                is LibraryFilter.Shelf -> b.shelves.any { it.equals(f.name, ignoreCase = true) }
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            b.title.lowercase().contains(q) ||
                b.authors.any { it.lowercase().contains(q) } ||
                (b.seriesName?.lowercase()?.contains(q) == true) ||
                b.shelves.any { it.lowercase().contains(q) }
        }
    }

    val listItems = remember(filteredBooks, groupSeries) {
        buildLibraryItems(filteredBooks, groupSeries)
    }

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
                Column {
                    Text(
                        text = "Your Library",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = "${books.size} books, comics & docs saved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stats != null) {
                        AssistChip(
                            onClick = onOpenStats,
                            leadingIcon = {
                                Icon(
                                    Icons.Default.LocalFireDepartment,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = { Text("${stats.currentStreakDays}d") },
                        )
                    }
                    OutlinedButton(onClick = onImportLocal) {
                        Icon(
                            Icons.Default.FileOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Import")
                    }
                }
            }
        }

        val currentBook = books.firstOrNull { !it.isFinished && it.lastReadEpochSec != null }
            ?: books.firstOrNull()
        if (currentBook != null && searchQuery.isBlank() && activeFilter == LibraryFilter.All) {
            item {
                ContinueReadingCard(book = currentBook, onResume = { onOpenBook(currentBook) })
            }
        }

        if (books.isEmpty()) {
            item {
                EmptyLibraryCard(onOpenDiscover = onOpenDiscover, onImportLocal = onImportLocal)
            }
        } else {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search titles, authors, series, shelves...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val builtins = listOf(
                        LibraryFilter.All to "All",
                        LibraryFilter.Books to "Books",
                        LibraryFilter.Comics to "Manga & Comics",
                        LibraryFilter.Pdfs to "PDFs",
                        LibraryFilter.Unread to "Unread",
                        LibraryFilter.Finished to "Finished",
                    )
                    builtins.forEach { (flt, label) ->
                        FilterChip(
                            selected = activeFilter == flt,
                            onClick = { activeFilter = flt },
                            label = { Text(label) },
                        )
                    }
                    customShelves.forEach { shelf ->
                        val flt = LibraryFilter.Shelf(shelf)
                        FilterChip(
                            selected = activeFilter == flt,
                            onClick = { activeFilter = if (activeFilter == flt) LibraryFilter.All else flt },
                            label = { Text(shelf) },
                        )
                    }
                    AssistChip(
                        onClick = {
                            newShelfName = ""
                            showCreateShelfDialog = true
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("New Shelf") },
                    )
                    FilterChip(
                        selected = groupSeries,
                        onClick = { groupSeries = !groupSeries },
                        label = { Text("Group Series") },
                    )
                }
            }

            if (listItems.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Text(
                            text = "No matching items for this filter or query.",
                            modifier = Modifier.padding(18.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(
                    items = listItems,
                    key = { item ->
                        when (item) {
                            is LibraryListItem.SingleBook -> "b:${item.book.id}"
                            is LibraryListItem.SeriesGroup -> "s:${item.seriesName}"
                        }
                    },
                ) { item ->
                    when (item) {
                        is LibraryListItem.SingleBook -> LibraryBookRow(
                            book = item.book,
                            onClick = { onOpenBook(item.book) },
                            onOrganize = { editingBook = item.book },
                            onDelete = { onDeleteBook(item.book.id) },
                        )
                        is LibraryListItem.SeriesGroup -> {
                            val isExpanded = expandedSeries[item.seriesName] == true
                            SeriesGroupCard(
                                seriesName = item.seriesName,
                                volumes = item.books,
                                expanded = isExpanded,
                                onToggleExpand = { expandedSeries[item.seriesName] = !isExpanded },
                                onOpenVolume = onOpenBook,
                                onOrganizeVolume = { editingBook = it },
                                onDeleteVolume = onDeleteBook,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateShelfDialog) {
        AlertDialog(
            onDismissRequest = { showCreateShelfDialog = false },
            title = { Text("Manage Custom Shelves") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newShelfName,
                        onValueChange = { newShelfName = it },
                        label = { Text("New Shelf Name") },
                        placeholder = { Text("e.g. Favorites, Sci-Fi, Manga") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (customShelves.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Existing Shelves", style = MaterialTheme.typography.labelMedium)
                        customShelves.forEach { shelf ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(shelf)
                                IconButton(onClick = {
                                    if (activeFilter == LibraryFilter.Shelf(shelf)) {
                                        activeFilter = LibraryFilter.All
                                    }
                                    onDeleteShelf(shelf)
                                }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete shelf")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = newShelfName.trim()
                        if (clean.isNotEmpty()) {
                            onCreateShelf(clean)
                        }
                        showCreateShelfDialog = false
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateShelfDialog = false }) { Text("Close") }
            },
        )
    }

    val targetBook = editingBook
    if (targetBook != null) {
        BookOrganizeDialog(
            book = targetBook,
            allShelves = customShelves,
            onDismiss = { editingBook = null },
            onSave = { updatedShelves, seriesName, volNum ->
                onSetBookShelves(targetBook.id, updatedShelves)
                onSetBookSeries(targetBook.id, seriesName, volNum)
                editingBook = null
            },
        )
    }
}

private fun buildLibraryItems(
    books: List<LibraryBook>,
    groupSeries: Boolean,
): List<LibraryListItem> {
    if (!groupSeries) {
        return books.map { LibraryListItem.SingleBook(it) }
    }
    val bySeries = books
        .mapNotNull { b -> b.seriesName?.trim()?.takeIf { it.isNotEmpty() }?.let { it.lowercase() to b } }
        .groupBy({ it.first }, { it.second })

    val emittedSeries = HashSet<String>()
    val result = mutableListOf<LibraryListItem>()
    for (b in books) {
        val rawSeries = b.seriesName?.trim()?.takeIf { it.isNotEmpty() }
        val key = rawSeries?.lowercase()
        val group = key?.let { bySeries[it] }
        if (rawSeries != null && key != null && group != null && group.size >= 2) {
            if (emittedSeries.add(key)) {
                val sorted = group.sortedWith(
                    compareBy<LibraryBook> { it.volumeNumber ?: UInt.MAX_VALUE }
                        .thenBy { it.title.lowercase() },
                )
                result += LibraryListItem.SeriesGroup(
                    seriesName = sorted.first().seriesName ?: rawSeries,
                    books = sorted,
                )
            }
        } else {
            result += LibraryListItem.SingleBook(b)
        }
    }
    return result
}

@Composable
private fun SeriesGroupCard(
    seriesName: String,
    volumes: List<LibraryBook>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenVolume: (LibraryBook) -> Unit,
    onOrganizeVolume: (LibraryBook) -> Unit,
    onDeleteVolume: (String) -> Unit,
) {
    val lead = volumes.firstOrNull { !it.isFinished && it.lastReadEpochSec != null } ?: volumes.first()
    val avgPct = volumes.map { it.progressPercent }.average().roundToInt().coerceIn(0, 100)
    val finishedCount = volumes.count { it.isFinished }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCover(
                    title = seriesName,
                    authors = lead.authors,
                    format = lead.format,
                    coverUrl = lead.coverUrl,
                    modifier = Modifier.size(width = 58.dp, height = 84.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = seriesName,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = "${volumes.size} vols",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = "$finishedCount/${volumes.size} finished • Next: ${lead.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { avgPct / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                    )
                }
                IconButton(onClick = onToggleExpand) {
                    Icon(
                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Expand series",
                    )
                }
            }

            if (expanded) {
                HorizontalDivider()
                volumes.forEach { vol ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenVolume(vol) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = vol.volumeNumber?.let { "Vol. $it" } ?: "•",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = vol.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${vol.format.name} • ${vol.progressPercent.toInt()}% • ${unitLabel(vol)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onOrganizeVolume(vol) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.CollectionsBookmark, contentDescription = "Organize", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { onDeleteVolume(vol.id) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookOrganizeDialog(
    book: LibraryBook,
    allShelves: List<String>,
    onDismiss: () -> Unit,
    onSave: (shelves: List<String>, seriesName: String?, volumeNumber: UInt?) -> Unit,
) {
    var selectedShelves by remember(book.id) { mutableStateOf(book.shelves.toSet()) }
    var customShelfInput by remember { mutableStateOf("") }
    var seriesInput by remember(book.id) { mutableStateOf(book.seriesName.orEmpty()) }
    var volumeInput by remember(book.id) { mutableStateOf(book.volumeNumber?.toString().orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shelves & Series", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Custom Shelves", style = MaterialTheme.typography.labelLarge)
                val shelfChoices = (allShelves + selectedShelves).distinct()
                if (shelfChoices.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        shelfChoices.forEach { shelf ->
                            val picked = selectedShelves.any { it.equals(shelf, ignoreCase = true) }
                            FilterChip(
                                selected = picked,
                                onClick = {
                                    selectedShelves = if (picked) {
                                        selectedShelves.filterNot { it.equals(shelf, ignoreCase = true) }.toSet()
                                    } else {
                                        selectedShelves + shelf
                                    }
                                },
                                label = { Text(shelf) },
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = customShelfInput,
                        onValueChange = { customShelfInput = it },
                        placeholder = { Text("Add shelf tag...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val clean = customShelfInput.trim()
                        if (clean.isNotEmpty()) {
                            selectedShelves = selectedShelves + clean
                            customShelfInput = ""
                        }
                    }) { Text("Add") }
                }

                HorizontalDivider()
                Text("Series Grouping", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = seriesInput,
                    onValueChange = { seriesInput = it },
                    label = { Text("Series Name") },
                    placeholder = { Text("Optional e.g. Sherlock Holmes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = volumeInput,
                    onValueChange = { v -> volumeInput = v.filter { it.isDigit() } },
                    label = { Text("Volume / Chapter #") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val vol = volumeInput.trim().toUIntOrNull()
                onSave(
                    selectedShelves.toList(),
                    seriesInput.trim().takeIf { it.isNotEmpty() },
                    vol,
                )
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ContinueReadingCard(
    book: LibraryBook,
    onResume: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onResume),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCover(
                title = book.title,
                authors = book.authors,
                format = book.format,
                coverUrl = book.coverUrl,
                modifier = Modifier.size(width = 72.dp, height = 104.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "CONTINUE READING",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.authors.isNotEmpty()) {
                    Text(
                        text = book.authors.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { (book.progressPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${book.progressPercent.toInt()}% • ${unitLabel(book)}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Button(
                        onClick = onResume,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        Text("Read")
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryBookRow(
    book: LibraryBook,
    onClick: () -> Unit,
    onOrganize: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCover(
                title = book.title,
                authors = book.authors,
                format = book.format,
                coverUrl = book.coverUrl,
                modifier = Modifier.size(width = 58.dp, height = 84.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (book.isFinished) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = "Finished",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (book.authors.isNotEmpty()) {
                    Text(
                        text = book.authors.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = book.format.name,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    book.shelves.take(2).forEach { shelf ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = shelf,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = "${book.progressPercent.toInt()}% • ${formatDuration(book.totalReadingSeconds)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (book.progressPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onOrganize, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.CollectionsBookmark,
                        contentDescription = "Shelves & Series",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "Remove book",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(
    onOpenDiscover: () -> Unit,
    onImportLocal: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = "Start your reading shelf",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Search thousands of free books, manga & comics from Project Gutenberg, Open Library, and Internet Archive—or import EPUB, FB2, CBZ, CBR, CBT, PDF, or TXT files.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onOpenDiscover) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Discover Books")
                }
                OutlinedButton(onClick = onImportLocal) {
                    Text("Import File")
                }
            }
        }
    }
}

private fun unitLabel(book: LibraryBook): String = when (book.format) {
    BookFormat.PDF, BookFormat.CBZ, BookFormat.CBR, BookFormat.CBT ->
        "Page ${book.currentChapter + 1u}/${book.totalChapters.coerceAtLeast(1u)}"
    else -> "Ch. ${book.currentChapter + 1u}/${book.totalChapters.coerceAtLeast(1u)}"
}

fun formatDuration(seconds: ULong): String {
    val totalMin = (seconds / 60u).toLong()
    val hours = totalMin / 60
    val mins = totalMin % 60
    return if (hours > 0) "${hours}h ${mins}m" else "${mins}m"
}
