package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.DocumentFolder
import com.example.domain.model.DocumentSort
import com.example.domain.model.ScannedDocument
import com.example.ui.components.CreateFolderDialog
import com.example.ui.components.DeleteConfirmDialog
import com.example.ui.components.DocumentItemCard
import com.example.ui.components.EmptyDocumentsView
import com.example.ui.components.MoveToFolderDialog
import com.example.ui.components.RenameDocumentDialog
import com.example.ui.components.SkeletonDocumentCard
import com.example.ui.viewmodel.FilesFilterState

@Composable
fun FilesScreen(
    documents: List<ScannedDocument>,
    folders: List<DocumentFolder>,
    filterState: FilesFilterState,
    isLoading: Boolean,
    onSearchChange: (String) -> Unit,
    onSelectFolder: (Long?) -> Unit,
    onToggleFavorites: () -> Unit,
    onSelectSort: (DocumentSort) -> Unit,
    onCreateFolder: (String) -> Unit,
    onOpenDocument: (Long) -> Unit,
    onToggleFavorite: (ScannedDocument) -> Unit,
    onRenameDocument: (Long, String) -> Unit,
    onMoveDocument: (Long, Long?) -> Unit,
    onShareDocument: (ScannedDocument) -> Unit,
    onDeleteDocument: (Long) -> Unit,
    onScanClick: () -> Unit,
    onImportGalleryClick: () -> Unit,
    onImportPdfClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ScannedDocument?>(null) }
    var moveTarget by remember { mutableStateOf<ScannedDocument?>(null) }
    var deleteTarget by remember { mutableStateOf<ScannedDocument?>(null) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Documents", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "${documents.size} item(s) • ${filterState.sort.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row {
                    IconButton(
                        onClick = onImportPdfClick,
                        modifier = Modifier.testTag("files_import_pdf_btn")
                    ) {
                        Icon(Icons.Filled.UploadFile, contentDescription = "Import PDF")
                    }
                    IconButton(
                        onClick = { showCreateFolderDialog = true },
                        modifier = Modifier.testTag("files_new_folder_btn")
                    ) {
                        Icon(Icons.Filled.CreateNewFolder, contentDescription = "New Folder")
                    }
                    Box {
                        IconButton(
                            onClick = { sortMenuExpanded = true },
                            modifier = Modifier.testTag("files_sort_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort documents")
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            DocumentSort.entries.forEach { sortOption ->
                                DropdownMenuItem(
                                    text = { Text(sortOption.label) },
                                    onClick = {
                                        sortMenuExpanded = false
                                        onSelectSort(sortOption)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = filterState.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search titles or extracted OCR text...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (filterState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("files_search_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                item {
                    FilterChip(
                        selected = filterState.selectedFolderId == null && !filterState.favoritesOnly,
                        onClick = {
                            onSelectFolder(null)
                            if (filterState.favoritesOnly) onToggleFavorites()
                        },
                        label = { Text("All") },
                        modifier = Modifier.testTag("files_chip_all")
                    )
                }
                item {
                    FilterChip(
                        selected = filterState.favoritesOnly,
                        onClick = onToggleFavorites,
                        leadingIcon = {
                            Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Favorites") },
                        modifier = Modifier.testTag("files_chip_favorites")
                    )
                }
                items(folders, key = { it.id }) { folder ->
                    FilterChip(
                        selected = filterState.selectedFolderId == folder.id,
                        onClick = {
                            val next = if (filterState.selectedFolderId == folder.id) null else folder.id
                            onSelectFolder(next)
                        },
                        label = { Text(folder.name) }
                    )
                }
                item {
                    FilterChip(
                        selected = false,
                        onClick = { showCreateFolderDialog = true },
                        leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Folder") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isLoading) {
                    items(4) { SkeletonDocumentCard() }
                } else if (documents.isEmpty()) {
                    item {
                        EmptyDocumentsView(
                            title = if (filterState.searchQuery.isNotBlank() || filterState.favoritesOnly || filterState.selectedFolderId != null) {
                                "No matching documents"
                            } else {
                                "Your vault is empty"
                            },
                            subtitle = "Scan new documents, import images from Gallery, or open an existing PDF file.",
                            onScanClick = onScanClick,
                            onImportGalleryClick = onImportGalleryClick
                        )
                    }
                } else {
                    items(documents, key = { it.id }) { doc ->
                        DocumentItemCard(
                            document = doc,
                            onOpen = { onOpenDocument(doc.id) },
                            onToggleFavorite = { onToggleFavorite(doc) },
                            onRename = { renameTarget = doc },
                            onMoveToFolder = { moveTarget = doc },
                            onShare = { onShareDocument(doc) },
                            onDelete = { deleteTarget = doc }
                        )
                    }
                }
            }
        }
    }

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name ->
                onCreateFolder(name)
                showCreateFolderDialog = false
            }
        )
    }

    renameTarget?.let { target ->
        RenameDocumentDialog(
            initialTitle = target.title,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRenameDocument(target.id, newName)
                renameTarget = null
            }
        )
    }

    moveTarget?.let { target ->
        MoveToFolderDialog(
            folders = folders,
            currentFolderId = target.folderId,
            onDismiss = { moveTarget = null },
            onSelectFolder = { folderId ->
                onMoveDocument(target.id, folderId)
                moveTarget = null
            }
        )
    }

    deleteTarget?.let { target ->
        DeleteConfirmDialog(
            title = "Delete Document",
            message = "Delete \"${target.title}\" permanently from local storage?",
            onDismiss = { deleteTarget = null },
            onConfirm = {
                onDeleteDocument(target.id)
                deleteTarget = null
            }
        )
    }
}
