package com.example.ui.screens.tools

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.PdfCompressionLevel
import com.example.domain.model.ScannedDocument
import com.example.ui.viewmodel.PdfOrganizerKind
import com.example.ui.viewmodel.PdfOrganizerState
import com.example.ui.viewmodel.PdfSecurityCompressState
import com.example.ui.viewmodel.PdfSecurityKind
import java.io.File

@Composable
fun PdfOrganizerScreen(
    uiState: PdfOrganizerState,
    recentDocuments: List<ScannedDocument>,
    onAddMergeVaultDoc: (ScannedDocument) -> Unit,
    onAddMergeUri: (Uri) -> Unit,
    onMoveMergeItem: (index: Int, delta: Int) -> Unit,
    onRemoveMergeItem: (index: Int) -> Unit,
    onExecuteMerge: (title: String, (ScannedDocument) -> Unit) -> Unit,
    onSelectOrganizeVaultDoc: (ScannedDocument) -> Unit,
    onPickOrganizeUri: (Uri) -> Unit,
    onToggleExtractPage: (originalZeroIndex: Int) -> Unit,
    onMovePage: (index: Int, delta: Int) -> Unit,
    onRemovePage: (index: Int) -> Unit,
    onExecuteExtractOrReorder: ((ScannedDocument) -> Unit) -> Unit,
    onDocumentSaved: (ScannedDocument) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var mergeTitle by remember { mutableStateOf("Merged Document") }

    val mergePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onAddMergeUri(uri) }

    val orgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPickOrganizeUri(uri) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("organizer_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text(uiState.kind.title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = when (uiState.kind) {
                            PdfOrganizerKind.MERGE -> "Combine multiple PDFs into one file"
                            PdfOrganizerKind.EXTRACT_PAGES -> "Pick specific pages to save as a new PDF"
                            PdfOrganizerKind.REORDER_PAGES -> "Reorder or remove pages cleanly"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    val targetPicker = if (uiState.kind == PdfOrganizerKind.MERGE) mergePicker else orgPicker
                    targetPicker.launch(arrayOf("application/pdf"))
                }
            ) {
                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add PDF")
            }
        }

        if (uiState.isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        uiState.errorMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (uiState.kind == PdfOrganizerKind.MERGE) {
            OutlinedTextField(
                value = mergeTitle,
                onValueChange = { mergeTitle = it },
                label = { Text("Merged Output Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (uiState.mergeItems.isNotEmpty()) {
                    item {
                        Text(
                            "Queue (${uiState.mergeItems.size} selected — reorder below)",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    itemsIndexed(uiState.mergeItems, key = { _, item -> item.id }) { index, item ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${index + 1}.", fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${item.pageCount} page(s)", style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = { onMoveMergeItem(index, -1) }, enabled = index > 0) {
                                    Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up")
                                }
                                IconButton(onClick = { onMoveMergeItem(index, 1) }, enabled = index + 1 < uiState.mergeItems.size) {
                                    Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down")
                                }
                                IconButton(onClick = { onRemoveMergeItem(index) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove")
                                }
                            }
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(6.dp))
                    Text("Tap Vault PDFs to add:", style = MaterialTheme.typography.titleSmall)
                }
                items(recentDocuments, key = { "vault_${it.id}" }) { doc ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAddMergeVaultDoc(doc) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add", tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${doc.pageCount} page(s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { onExecuteMerge(mergeTitle, onDocumentSaved) },
                enabled = uiState.mergeItems.size >= 2 && !uiState.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .testTag("merge_execute_btn")
            ) {
                Text("Merge ${uiState.mergeItems.size} PDFs")
            }
        } else {
            // EXTRACT or REORDER
            if (uiState.sourcePdfFile == null) {
                VaultPdfChooserList(
                    documents = recentDocuments,
                    onSelect = onSelectOrganizeVaultDoc,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = "${uiState.sourcePdfTitle} • ${uiState.pageItems.size} pages",
                    style = MaterialTheme.typography.titleSmall
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 10.dp)
                ) {
                    itemsIndexed(uiState.pageItems, key = { _, item -> item.originalZeroIndex }) { idx, page ->
                        val checked = page.originalZeroIndex in uiState.selectedExtractIndices
                        Card(
                            modifier = Modifier.clickable {
                                if (uiState.kind == PdfOrganizerKind.EXTRACT_PAGES) {
                                    onToggleExtractPage(page.originalZeroIndex)
                                }
                            },
                            border = BorderStroke(
                                1.5.dp,
                                if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Image(
                                    bitmap = page.thumbnail.asImageBitmap(),
                                    contentDescription = "Page ${page.originalZeroIndex + 1}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(145.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "P.${page.originalZeroIndex + 1}",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    if (uiState.kind == PdfOrganizerKind.EXTRACT_PAGES) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { onToggleExtractPage(page.originalZeroIndex) }
                                        )
                                    } else {
                                        Row {
                                            IconButton(
                                                onClick = { onMovePage(idx, -1) },
                                                enabled = idx > 0,
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(Icons.Filled.ArrowUpward, contentDescription = "Move earlier", modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(
                                                onClick = { onMovePage(idx, 1) },
                                                enabled = idx + 1 < uiState.pageItems.size,
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(Icons.Filled.ArrowDownward, contentDescription = "Move later", modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(
                                                onClick = { onRemovePage(idx) },
                                                enabled = uiState.pageItems.size > 1,
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(Icons.Filled.Close, contentDescription = "Delete page", modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = { onExecuteExtractOrReorder(onDocumentSaved) },
                    enabled = !uiState.isBusy && (
                        uiState.kind == PdfOrganizerKind.REORDER_PAGES ||
                            uiState.selectedExtractIndices.isNotEmpty()
                        ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                        .testTag("organizer_save_btn")
                ) {
                    Text(
                        if (uiState.kind == PdfOrganizerKind.EXTRACT_PAGES) {
                            "Extract ${uiState.selectedExtractIndices.size} Page(s) to PDF"
                        } else {
                            "Save Reordered PDF (${uiState.pageItems.size} Pages)"
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun PdfSecurityCompressScreen(
    uiState: PdfSecurityCompressState,
    recentDocuments: List<ScannedDocument>,
    onSelectVaultDoc: (ScannedDocument) -> Unit,
    onPickDevicePdf: (Uri) -> Unit,
    onSelectCompressionLevel: (PdfCompressionLevel) -> Unit,
    onLockPdf: (password: String) -> Unit,
    onCompressPdf: ((ScannedDocument) -> Unit) -> Unit,
    onShareFile: (File, String) -> Unit,
    onDocumentSaved: (ScannedDocument) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    val pdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPickDevicePdf(uri) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("security_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text(uiState.kind.title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = if (uiState.kind == PdfSecurityKind.LOCK_PASSWORD) {
                            "128-bit standard PDF password encryption"
                        } else {
                            "Shrink PDF file size while keeping readable clarity"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            OutlinedButton(onClick = { pdfPicker.launch(arrayOf("application/pdf")) }) {
                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("PDF")
            }
        }

        if (uiState.isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        uiState.errorMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (uiState.sourcePdfFile == null) {
            VaultPdfChooserList(
                documents = recentDocuments,
                onSelect = onSelectVaultDoc,
                modifier = Modifier.weight(1f)
            )
        } else {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(uiState.sourcePdfTitle, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Original size: ${formatBytes(uiState.sourceSizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (uiState.kind == PdfSecurityKind.LOCK_PASSWORD) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("PDF Open Password (min 4 chars)") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = "Toggle password visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                val lockedFile = uiState.lockedOutputFile
                if (lockedFile != null) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text("Password-Locked PDF Saved!", fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = "Saved to Files vault (${formatBytes(lockedFile.length())}). External viewers will prompt for your password.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Button(
                                onClick = { onShareFile(lockedFile, "${uiState.sourcePdfTitle} (Locked)") },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share Locked PDF")
                            }
                        }
                    }
                }

                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onLockPdf(password) },
                    enabled = password.length >= 4 && !uiState.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                        .testTag("lock_pdf_btn")
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Encrypt & Save PDF")
                }
            } else {
                // Compress PDF
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfCompressionLevel.entries.forEach { level ->
                        val selected = uiState.compressionLevel == level
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectCompressionLevel(level) },
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = selected, onClick = { onSelectCompressionLevel(level) })
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(level.label, style = MaterialTheme.typography.titleSmall)
                                    Text(level.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                uiState.compressionReport?.let { rep ->
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Compression Complete!", fontWeight = FontWeight.Bold)
                            Text(
                                text = "${formatBytes(rep.originalBytes)}  →  ${formatBytes(rep.compressedBytes)} (${rep.savingsPercent}% reduced)",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Button(
                                onClick = { onShareFile(rep.outputFile, "${uiState.sourcePdfTitle} (Compressed)") },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share Compressed PDF")
                            }
                        }
                    }
                }

                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onCompressPdf(onDocumentSaved) },
                    enabled = !uiState.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                        .testTag("compress_pdf_btn")
                ) {
                    Icon(Icons.Filled.Compress, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Compress & Save PDF")
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    return String.format(java.util.Locale.US, "%.2f MB", kb / 1024.0)
}
