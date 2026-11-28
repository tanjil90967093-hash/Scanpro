package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppNotification
import com.example.domain.model.DocumentFolder
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument
import com.example.ui.components.DeleteConfirmDialog
import com.example.ui.components.DocumentItemCard
import com.example.ui.components.EmptyDocumentsView
import com.example.ui.components.MoveToFolderDialog
import com.example.ui.components.RenameDocumentDialog
import com.example.ui.components.ScanProLogoBadge
import com.example.ui.components.SkeletonDocumentCard
import com.example.ui.theme.HeroGradientEnd
import com.example.ui.theme.HeroGradientStart

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recentDocuments: List<ScannedDocument>,
    folders: List<DocumentFolder>,
    notifications: List<AppNotification>,
    isInitialLoading: Boolean,
    isImportingPdf: Boolean,
    onStartScan: (ScanMode) -> Unit,
    onImportPdfClick: () -> Unit,
    onImportGalleryClick: () -> Unit,
    onQuickOcrClick: () -> Unit,
    onOpenFilesTab: () -> Unit,
    onOpenProfileTab: () -> Unit,
    onOpenDocument: (Long) -> Unit,
    onToggleFavorite: (ScannedDocument) -> Unit,
    onRenameDocument: (Long, String) -> Unit,
    onMoveDocument: (Long, Long?) -> Unit,
    onShareDocument: (ScannedDocument) -> Unit,
    onDeleteDocument: (Long) -> Unit,
    onMarkNotificationsRead: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showNotificationsSheet by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ScannedDocument?>(null) }
    var moveTarget by remember { mutableStateOf<ScannedDocument?>(null) }
    var deleteTarget by remember { mutableStateOf<ScannedDocument?>(null) }

    val unreadCount = remember(notifications) { notifications.count { !it.isRead } }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWide = maxWidth >= 700.dp

        LazyColumn(
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                HomeHeaderBar(
                    unreadCount = unreadCount,
                    onNotificationsClick = {
                        showNotificationsSheet = true
                        onMarkNotificationsRead()
                    },
                    onProfileClick = onOpenProfileTab
                )
            }

            if (isImportingPdf) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                    )
                }
            }

            item {
                ScanHeroCard(
                    onStartScan = onStartScan
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ImportActionTile(
                        title = "Import PDF",
                        subtitle = "Read & extract OCR",
                        icon = Icons.Filled.UploadFile,
                        testTag = "home_import_pdf",
                        onClick = onImportPdfClick,
                        modifier = Modifier.weight(1f)
                    )
                    ImportActionTile(
                        title = "Gallery Import",
                        subtitle = "Photos to clean PDF",
                        icon = Icons.Filled.Collections,
                        testTag = "home_import_gallery",
                        onClick = onImportGalleryClick,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Quick Tools",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    QuickToolsGrid(
                        isWide = isWide,
                        onImageToPdf = onImportGalleryClick,
                        onQuickOcr = onQuickOcrClick,
                        onIdScan = { onStartScan(ScanMode.ID_CARD) },
                        onReceiptScan = { onStartScan(ScanMode.RECEIPT) }
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Documents",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (recentDocuments.isNotEmpty()) {
                        TextButton(
                            onClick = onOpenFilesTab,
                            modifier = Modifier.testTag("home_see_all_docs")
                        ) {
                            Text("See All")
                        }
                    }
                }
            }

            if (isInitialLoading) {
                items(3) {
                    SkeletonDocumentCard()
                }
            } else if (recentDocuments.isEmpty()) {
                item {
                    EmptyDocumentsView(
                        title = "No scanned documents yet",
                        subtitle = "Capture paper notes, IDs, or receipts with automatic edge detection and export crisp PDFs.",
                        onScanClick = { onStartScan(ScanMode.DOCUMENT) },
                        onImportGalleryClick = onImportGalleryClick
                    )
                }
            } else {
                items(recentDocuments.take(5), key = { it.id }) { doc ->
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

            item {
                WorkspaceHighlightCard(
                    onOpenOcrTool = onQuickOcrClick,
                    onOpenSettings = onOpenProfileTab
                )
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showNotificationsSheet) {
        ModalBottomSheet(onDismissRequest = { showNotificationsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Activity & Tips",
                    style = MaterialTheme.typography.headlineSmall
                )
                notifications.forEach { item ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = item.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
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
            message = "Delete \"${target.title}\" and its local PDF? This cannot be undone.",
            onDismiss = { deleteTarget = null },
            onConfirm = {
                onDeleteDocument(target.id)
                deleteTarget = null
            }
        )
    }
}

@Composable
private fun HomeHeaderBar(
    unreadCount: Int,
    onNotificationsClick: () -> Unit,
    onProfileClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScanProLogoBadge()
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "ScanPro",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Scanner & PDF Tools",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onNotificationsClick,
                modifier = Modifier.testTag("home_notifications_btn")
            ) {
                BadgedBox(
                    badge = {
                        if (unreadCount > 0) {
                            Badge(containerColor = MaterialTheme.colorScheme.primary)
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (unreadCount > 0) {
                            Icons.Filled.Notifications
                        } else {
                            Icons.Outlined.Notifications
                        },
                        contentDescription = "Notifications"
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .size(42.dp)
                    .testTag("home_profile_btn")
                    .clickable(onClick = onProfileClick)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = "Profile and settings",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanHeroCard(onStartScan: (ScanMode) -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_scan_hero_card"),
        shape = MaterialTheme.shapes.extraLarge,
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(HeroGradientStart, HeroGradientEnd)))
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_scanpro_hero),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.24f,
                modifier = Modifier.matchParentSize()
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "SMART EDGE DETECTION",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Scan Document",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Auto-crop, enhance filters, multi-page PDF & on-device OCR",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.88f)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Button(
                        onClick = { onStartScan(ScanMode.DOCUMENT) },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = HeroGradientStart
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                        modifier = Modifier.testTag("home_scan_now_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DocumentScanner,
                            contentDescription = "Start scanning",
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan", fontWeight = FontWeight.Bold)
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(ScanMode.entries) { mode ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.16f),
                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .testTag("hero_mode_${mode.name.lowercase()}")
                                .clickable { onStartScan(mode) }
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .testTag(testTag)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QuickToolsGrid(
    isWide: Boolean,
    onImageToPdf: () -> Unit,
    onQuickOcr: () -> Unit,
    onIdScan: () -> Unit,
    onReceiptScan: () -> Unit
) {
    val items = listOf(
        QuickToolData("Image to PDF", "Convert photos", Icons.Filled.PictureAsPdf, "tool_img_pdf", onImageToPdf),
        QuickToolData("Extract OCR", "5 script families", Icons.Filled.TextFields, "tool_ocr", onQuickOcr),
        QuickToolData("ID & Passport", "Guided framing", Icons.Filled.Badge, "tool_id_scan", onIdScan),
        QuickToolData("Receipt Scan", "Auto enhance", Icons.Filled.ReceiptLong, "tool_receipt", onReceiptScan)
    )

    if (isWide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items.forEach { item ->
                QuickToolCard(item = item, modifier = Modifier.weight(1f))
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickToolCard(item = items[0], modifier = Modifier.weight(1f))
                QuickToolCard(item = items[1], modifier = Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickToolCard(item = items[2], modifier = Modifier.weight(1f))
                QuickToolCard(item = items[3], modifier = Modifier.weight(1f))
            }
        }
    }
}

private data class QuickToolData(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
private fun QuickToolCard(item: QuickToolData, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .testTag(item.testTag)
            .clickable(onClick = item.onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun WorkspaceHighlightCard(
    onOpenOcrTool: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "On-Device OCR & Private Vault",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Extract Latin, Chinese, Devanagari, Japanese & Korean text offline without leaving your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onOpenOcrTool,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("home_try_ocr_btn")
                    ) {
                        Text("Run OCR")
                    }
                    TextButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("home_defaults_btn")
                    ) {
                        Text("Defaults")
                    }
                }
            }
        }
    }
}
