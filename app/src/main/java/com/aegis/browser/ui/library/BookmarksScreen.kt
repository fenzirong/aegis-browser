package com.aegis.browser.ui.library

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.browser.data.model.BookmarkEntity
import java.util.UUID

/** Sentinel folder id for the "All" chip; never a real folder name. */
private const val ALL_FOLDERS = "\u0000all"

/** Folder used when the editor is left blank. */
private const val DEFAULT_FOLDER = "Default"

/**
 * Bookmarks library: folder filter chips, full-text search, and inline
 * edit/delete actions.
 *
 * Stateless by design — the caller owns the list and persistence, this screen
 * only renders [bookmarks] and reports intents through the callbacks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    bookmarks: List<BookmarkEntity>,
    modifier: Modifier = Modifier,
    folders: List<String> = emptyList(),
    onOpenBookmark: (BookmarkEntity) -> Unit = {},
    onSaveBookmark: (BookmarkEntity) -> Unit = {},
    onDeleteBookmark: (BookmarkEntity) -> Unit = {},
    onImportBookmarks: () -> Unit = {},
    onExportBookmarks: () -> Unit = {},
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFolder by rememberSaveable { mutableStateOf(ALL_FOLDERS) }
    var editorTarget by remember { mutableStateOf<BookmarkEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<BookmarkEntity?>(null) }
    var actionsExpanded by remember { mutableStateOf(false) }

    val availableFolders = remember(bookmarks, folders) {
        (folders + bookmarks.map { it.folder })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    val visibleBookmarks = remember(bookmarks, searchQuery, selectedFolder) {
        val query = searchQuery.trim()
        bookmarks
            .asSequence()
            .filter { selectedFolder == ALL_FOLDERS || it.folder == selectedFolder }
            .filter { bookmark ->
                query.isEmpty() ||
                    bookmark.title.contains(query, ignoreCase = true) ||
                    bookmark.url.contains(query, ignoreCase = true)
            }
            .sortedByDescending { it.createdAt }
            .toList()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Bookmarks") },
                actions = {
                    Box {
                        IconButton(onClick = { actionsExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
                        }
                        DropdownMenu(
                            expanded = actionsExpanded,
                            onDismissRequest = { actionsExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Import Netscape HTML") },
                                leadingIcon = {
                                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                                },
                                onClick = {
                                    actionsExpanded = false
                                    onImportBookmarks()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Export Netscape HTML") },
                                leadingIcon = {
                                    Icon(Icons.Filled.FileDownload, contentDescription = null)
                                },
                                onClick = {
                                    actionsExpanded = false
                                    onExportBookmarks()
                                },
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            editorTarget = null
                            showEditor = true
                        },
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add bookmark")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("Search bookmarks") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                ),
            )

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = ALL_FOLDERS) {
                    FilterChip(
                        selected = selectedFolder == ALL_FOLDERS,
                        onClick = { selectedFolder = ALL_FOLDERS },
                        label = { Text("All") },
                    )
                }
                items(availableFolders, key = { it }) { folder ->
                    FilterChip(
                        selected = selectedFolder == folder,
                        onClick = { selectedFolder = folder },
                        label = { Text(folder, maxLines = 1) },
                    )
                }
            }

            if (visibleBookmarks.isEmpty()) {
                EmptyBookmarksState(
                    hasFilters = searchQuery.isNotBlank() || selectedFolder != ALL_FOLDERS,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visibleBookmarks, key = { it.id }) { bookmark ->
                        BookmarkRow(
                            bookmark = bookmark,
                            onOpen = { onOpenBookmark(bookmark) },
                            onEdit = {
                                editorTarget = bookmark
                                showEditor = true
                            },
                            onDelete = { pendingDelete = bookmark },
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        BookmarkEditorDialog(
            existing = editorTarget,
            suggestedFolder = if (selectedFolder == ALL_FOLDERS) DEFAULT_FOLDER else selectedFolder,
            onDismiss = { showEditor = false },
            onConfirm = { saved ->
                showEditor = false
                onSaveBookmark(saved)
            },
        )
    }

    pendingDelete?.let { bookmark ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete bookmark?") },
            text = { Text("\u201c${bookmark.title}\u201d will be removed from your library.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteBookmark(bookmark)
                    },
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun BookmarkRow(
    bookmark: BookmarkEntity,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bookmark.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = bookmark.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = bookmark.folder,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "Edit bookmark",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete bookmark",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun EmptyBookmarksState(hasFilters: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Filled.BookmarkBorder,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.outline,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = if (hasFilters) "No bookmarks match your filters" else "No bookmarks yet",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!hasFilters) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Tap + to save the page you are browsing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun BookmarkEditorDialog(
    existing: BookmarkEntity?,
    suggestedFolder: String,
    onDismiss: () -> Unit,
    onConfirm: (BookmarkEntity) -> Unit,
) {
    var title by remember(existing) { mutableStateOf(existing?.title.orEmpty()) }
    var url by remember(existing) { mutableStateOf(existing?.url.orEmpty()) }
    var folder by remember(existing) {
        mutableStateOf(existing?.folder ?: suggestedFolder.ifBlank { DEFAULT_FOLDER })
    }

    val canSave = title.isNotBlank() && url.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add bookmark" else "Edit bookmark") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text("Folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val normalizedFolder = folder.trim().ifBlank { DEFAULT_FOLDER }
                    onConfirm(
                        BookmarkEntity(
                            id = existing?.id ?: UUID.randomUUID().toString(),
                            title = title.trim(),
                            url = url.trim(),
                            folder = normalizedFolder,
                            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                        ),
                    )
                },
            ) {
                Text(if (existing == null) "Save" else "Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
