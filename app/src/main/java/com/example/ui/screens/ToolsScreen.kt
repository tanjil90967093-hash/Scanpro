package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.BrandingWatermark
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.Height
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Merge
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Portrait
import androidx.compose.material.icons.outlined.PresentToAll
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.ScanMode
import com.example.ui.theme.ToolsCanvasBackground
import com.example.ui.theme.ToolsCardBorder
import com.example.ui.theme.ToolsCardSurface
import com.example.ui.theme.ToolsConvertIconBg
import com.example.ui.theme.ToolsConvertIconTint
import com.example.ui.theme.ToolsEditIconBg
import com.example.ui.theme.ToolsEditIconTint
import com.example.ui.theme.ToolsImportIconBg
import com.example.ui.theme.ToolsImportIconTint
import com.example.ui.theme.ToolsProBadgeBg
import com.example.ui.theme.ToolsProBadgeBorder
import com.example.ui.theme.ToolsProBadgeText
import com.example.ui.theme.ToolsScanIconBg
import com.example.ui.theme.ToolsScanIconTint
import com.example.ui.theme.ToolsTextPrimary
import com.example.ui.theme.ToolsTextSecondary

enum class ToolkitToolId(val displayTitle: String, val isPro: Boolean = false) {
    // Category 1: Scan
    ID_CARDS("ID Cards"),
    EXTRACT_TEXT_OCR("Extract Text (OCR)"),
    ID_PHOTO_MAKER("ID Photo Maker"),
    FORMULA("Formula"),
    PHOTO_TRANSLATION("Photo Translation"),
    BOOK("Book"),
    SLIDES("Slides"),
    WHITEBOARD("Whiteboard"),
    TIMESTAMP("Timestamp"),

    // Category 2: Import
    IMPORT_IMAGES("Import Images"),
    IMPORT_FILES("Import Files"),

    // Category 3: Convert
    TO_WORD("To Word", isPro = true),
    TO_EXCEL("To Excel", isPro = true),
    TO_PPT("To PPT", isPro = true),
    PDF_TO_IMAGES("PDF to Images"),
    PDF_TO_LONG_IMAGE("PDF to Long Image"),

    // Category 4: Edit
    SIGN("Sign"),
    ADD_WATERMARK("Add Watermark"),
    SMART_ERASE("Smart Erase"),
    ERASE_MARKS("Erase Marks"),
    RESTORE_PHOTO("Restore Photo"),
    MERGE_FILES("Merge Files"),
    EXTRACT_PDF_PAGES("Extract PDF Pages"),
    REORDER_PAGES("Reorder Pages"),
    LOCK_PASSWORD("Lock (Password)"),
    COMPRESS("Compress")
}

/**
 * Navigation hooks for every tool card on [ToolsScreen].
 */
data class ToolsScreenCallbacks(
    val onIdCards: () -> Unit = {},
    val onExtractOcr: () -> Unit = {},
    val onIdPhotoMaker: () -> Unit = {},
    val onFormula: () -> Unit = {},
    val onPhotoTranslation: () -> Unit = {},
    val onBook: () -> Unit = {},
    val onSlides: () -> Unit = {},
    val onWhiteboard: () -> Unit = {},
    val onTimestamp: () -> Unit = {},
    val onImportImages: () -> Unit = {},
    val onImportFiles: () -> Unit = {},
    val onToWord: () -> Unit = {},
    val onToExcel: () -> Unit = {},
    val onToPpt: () -> Unit = {},
    val onPdfToImages: () -> Unit = {},
    val onPdfToLongImage: () -> Unit = {},
    val onSign: () -> Unit = {},
    val onAddWatermark: () -> Unit = {},
    val onSmartErase: () -> Unit = {},
    val onEraseMarks: () -> Unit = {},
    val onRestorePhoto: () -> Unit = {},
    val onMergeFiles: () -> Unit = {},
    val onExtractPdfPages: () -> Unit = {},
    val onReorderPages: () -> Unit = {},
    val onLockPassword: () -> Unit = {},
    val onCompress: () -> Unit = {},
    val onAnyToolClick: ((ToolkitToolId) -> Unit)? = null
) {
    fun dispatch(toolId: ToolkitToolId) {
        when (toolId) {
            ToolkitToolId.ID_CARDS -> onIdCards()
            ToolkitToolId.EXTRACT_TEXT_OCR -> onExtractOcr()
            ToolkitToolId.ID_PHOTO_MAKER -> onIdPhotoMaker()
            ToolkitToolId.FORMULA -> onFormula()
            ToolkitToolId.PHOTO_TRANSLATION -> onPhotoTranslation()
            ToolkitToolId.BOOK -> onBook()
            ToolkitToolId.SLIDES -> onSlides()
            ToolkitToolId.WHITEBOARD -> onWhiteboard()
            ToolkitToolId.TIMESTAMP -> onTimestamp()
            ToolkitToolId.IMPORT_IMAGES -> onImportImages()
            ToolkitToolId.IMPORT_FILES -> onImportFiles()
            ToolkitToolId.TO_WORD -> onToWord()
            ToolkitToolId.TO_EXCEL -> onToExcel()
            ToolkitToolId.TO_PPT -> onToPpt()
            ToolkitToolId.PDF_TO_IMAGES -> onPdfToImages()
            ToolkitToolId.PDF_TO_LONG_IMAGE -> onPdfToLongImage()
            ToolkitToolId.SIGN -> onSign()
            ToolkitToolId.ADD_WATERMARK -> onAddWatermark()
            ToolkitToolId.SMART_ERASE -> onSmartErase()
            ToolkitToolId.ERASE_MARKS -> onEraseMarks()
            ToolkitToolId.RESTORE_PHOTO -> onRestorePhoto()
            ToolkitToolId.MERGE_FILES -> onMergeFiles()
            ToolkitToolId.EXTRACT_PDF_PAGES -> onExtractPdfPages()
            ToolkitToolId.REORDER_PAGES -> onReorderPages()
            ToolkitToolId.LOCK_PASSWORD -> onLockPassword()
            ToolkitToolId.COMPRESS -> onCompress()
        }
        onAnyToolClick?.invoke(toolId)
    }

    companion object {
        fun withLegacyDefaults(
            onStartScan: (ScanMode) -> Unit,
            onImageToPdf: () -> Unit,
            onImportPdf: () -> Unit,
            onExtractOcr: () -> Unit,
            onUpcomingTool: (ToolkitToolId) -> Unit = {}
        ): ToolsScreenCallbacks = ToolsScreenCallbacks(
            onIdCards = { onStartScan(ScanMode.ID_CARD) },
            onExtractOcr = onExtractOcr,
            onIdPhotoMaker = { onUpcomingTool(ToolkitToolId.ID_PHOTO_MAKER) },
            onFormula = { onUpcomingTool(ToolkitToolId.FORMULA) },
            onPhotoTranslation = { onUpcomingTool(ToolkitToolId.PHOTO_TRANSLATION) },
            onBook = { onStartScan(ScanMode.DOCUMENT) },
            onSlides = { onUpcomingTool(ToolkitToolId.SLIDES) },
            onWhiteboard = { onUpcomingTool(ToolkitToolId.WHITEBOARD) },
            onTimestamp = { onUpcomingTool(ToolkitToolId.TIMESTAMP) },
            onImportImages = onImageToPdf,
            onImportFiles = onImportPdf,
            onToWord = { onUpcomingTool(ToolkitToolId.TO_WORD) },
            onToExcel = { onUpcomingTool(ToolkitToolId.TO_EXCEL) },
            onToPpt = { onUpcomingTool(ToolkitToolId.TO_PPT) },
            onPdfToImages = { onUpcomingTool(ToolkitToolId.PDF_TO_IMAGES) },
            onPdfToLongImage = { onUpcomingTool(ToolkitToolId.PDF_TO_LONG_IMAGE) },
            onSign = { onUpcomingTool(ToolkitToolId.SIGN) },
            onAddWatermark = { onUpcomingTool(ToolkitToolId.ADD_WATERMARK) },
            onSmartErase = { onUpcomingTool(ToolkitToolId.SMART_ERASE) },
            onEraseMarks = { onUpcomingTool(ToolkitToolId.ERASE_MARKS) },
            onRestorePhoto = { onUpcomingTool(ToolkitToolId.RESTORE_PHOTO) },
            onMergeFiles = { onUpcomingTool(ToolkitToolId.MERGE_FILES) },
            onExtractPdfPages = { onUpcomingTool(ToolkitToolId.EXTRACT_PDF_PAGES) },
            onReorderPages = { onUpcomingTool(ToolkitToolId.REORDER_PAGES) },
            onLockPassword = { onUpcomingTool(ToolkitToolId.LOCK_PASSWORD) },
            onCompress = { onUpcomingTool(ToolkitToolId.COMPRESS) }
        )
    }
}

private data class ToolGridItem(
    val id: ToolkitToolId,
    val icon: ImageVector,
    val iconTint: Color,
    val iconContainerColor: Color,
    val testTag: String
)

private data class ToolCategorySection(
    val title: String,
    val accentColor: Color,
    val items: List<ToolGridItem>
)

@Composable
fun ToolsScreen(
    callbacks: ToolsScreenCallbacks,
    modifier: Modifier = Modifier
) {
    val sections = listOf(
        ToolCategorySection(
            title = "Scan",
            accentColor = ToolsScanIconTint,
            items = listOf(
                ToolGridItem(ToolkitToolId.ID_CARDS, Icons.Outlined.Badge, ToolsScanIconTint, ToolsScanIconBg, "tool_id_cards"),
                ToolGridItem(ToolkitToolId.EXTRACT_TEXT_OCR, Icons.Outlined.DocumentScanner, ToolsScanIconTint, ToolsScanIconBg, "tool_extract_text_ocr"),
                ToolGridItem(ToolkitToolId.ID_PHOTO_MAKER, Icons.Outlined.Portrait, ToolsScanIconTint, ToolsScanIconBg, "tool_id_photo_maker"),
                ToolGridItem(ToolkitToolId.FORMULA, Icons.Outlined.Functions, ToolsScanIconTint, ToolsScanIconBg, "tool_formula"),
                ToolGridItem(ToolkitToolId.PHOTO_TRANSLATION, Icons.Outlined.Translate, ToolsScanIconTint, ToolsScanIconBg, "tool_photo_translation"),
                ToolGridItem(ToolkitToolId.BOOK, Icons.Outlined.MenuBook, ToolsScanIconTint, ToolsScanIconBg, "tool_book"),
                ToolGridItem(ToolkitToolId.SLIDES, Icons.Outlined.PresentToAll, ToolsScanIconTint, ToolsScanIconBg, "tool_slides"),
                ToolGridItem(ToolkitToolId.WHITEBOARD, Icons.Outlined.Draw, ToolsScanIconTint, ToolsScanIconBg, "tool_whiteboard"),
                ToolGridItem(ToolkitToolId.TIMESTAMP, Icons.Outlined.Schedule, ToolsScanIconTint, ToolsScanIconBg, "tool_timestamp")
            )
        ),
        ToolCategorySection(
            title = "Import",
            accentColor = ToolsImportIconTint,
            items = listOf(
                ToolGridItem(ToolkitToolId.IMPORT_IMAGES, Icons.Outlined.PhotoLibrary, ToolsImportIconTint, ToolsImportIconBg, "tool_import_images"),
                ToolGridItem(ToolkitToolId.IMPORT_FILES, Icons.Outlined.FolderOpen, ToolsImportIconTint, ToolsImportIconBg, "tool_import_files")
            )
        ),
        ToolCategorySection(
            title = "Convert",
            accentColor = ToolsConvertIconTint,
            items = listOf(
                ToolGridItem(ToolkitToolId.TO_WORD, Icons.Outlined.Description, ToolsConvertIconTint, ToolsConvertIconBg, "tool_to_word"),
                ToolGridItem(ToolkitToolId.TO_EXCEL, Icons.Outlined.TableChart, ToolsConvertIconTint, ToolsConvertIconBg, "tool_to_excel"),
                ToolGridItem(ToolkitToolId.TO_PPT, Icons.Outlined.Slideshow, ToolsConvertIconTint, ToolsConvertIconBg, "tool_to_ppt"),
                ToolGridItem(ToolkitToolId.PDF_TO_IMAGES, Icons.Outlined.Collections, ToolsConvertIconTint, ToolsConvertIconBg, "tool_pdf_to_images"),
                ToolGridItem(ToolkitToolId.PDF_TO_LONG_IMAGE, Icons.Outlined.Height, ToolsConvertIconTint, ToolsConvertIconBg, "tool_pdf_to_long_image")
            )
        ),
        ToolCategorySection(
            title = "Edit",
            accentColor = ToolsEditIconTint,
            items = listOf(
                ToolGridItem(ToolkitToolId.SIGN, Icons.Outlined.EditNote, ToolsEditIconTint, ToolsEditIconBg, "tool_sign"),
                ToolGridItem(ToolkitToolId.ADD_WATERMARK, Icons.Outlined.BrandingWatermark, ToolsEditIconTint, ToolsEditIconBg, "tool_add_watermark"),
                ToolGridItem(ToolkitToolId.SMART_ERASE, Icons.Outlined.AutoFixHigh, ToolsEditIconTint, ToolsEditIconBg, "tool_smart_erase"),
                ToolGridItem(ToolkitToolId.ERASE_MARKS, Icons.Outlined.CleaningServices, ToolsEditIconTint, ToolsEditIconBg, "tool_erase_marks"),
                ToolGridItem(ToolkitToolId.RESTORE_PHOTO, Icons.Outlined.AutoAwesome, ToolsEditIconTint, ToolsEditIconBg, "tool_restore_photo"),
                ToolGridItem(ToolkitToolId.MERGE_FILES, Icons.Outlined.Merge, ToolsEditIconTint, ToolsEditIconBg, "tool_merge_files"),
                ToolGridItem(ToolkitToolId.EXTRACT_PDF_PAGES, Icons.Outlined.ContentCut, ToolsEditIconTint, ToolsEditIconBg, "tool_extract_pdf_pages"),
                ToolGridItem(ToolkitToolId.REORDER_PAGES, Icons.Outlined.SwapVert, ToolsEditIconTint, ToolsEditIconBg, "tool_reorder_pages"),
                ToolGridItem(ToolkitToolId.LOCK_PASSWORD, Icons.Outlined.Lock, ToolsEditIconTint, ToolsEditIconBg, "tool_lock_password"),
                ToolGridItem(ToolkitToolId.COMPRESS, Icons.Outlined.Compress, ToolsEditIconTint, ToolsEditIconBg, "tool_compress")
            )
        )
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ToolsCanvasBackground),
        contentAlignment = Alignment.TopCenter
    ) {
        val columns = if (maxWidth >= 560.dp) 4 else 3

        LazyColumn(
            modifier = Modifier
                .widthIn(max = 920.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            item(key = "tools_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Tools",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = ToolsTextPrimary
                    )
                    Text(
                        text = "Scan, import, convert, and edit your documents",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ToolsTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            sections.forEach { section ->
                item(key = "section_${section.title}") {
                    ToolCategoryBlock(
                        section = section,
                        columns = columns,
                        onToolClick = { item -> callbacks.dispatch(item.id) }
                    )
                }
            }

            item(key = "tools_bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ToolCategoryBlock(
    section: ToolCategorySection,
    columns: Int,
    onToolClick: (ToolGridItem) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(section.accentColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = ToolsTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                shape = RoundedCornerShape(100.dp),
                color = section.accentColor.copy(alpha = 0.08f)
            ) {
                Text(
                    text = "${section.items.size} tools",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = section.accentColor,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }
        }

        val rows = section.items.chunked(columns)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { item ->
                        ToolGridCard(
                            item = item,
                            onClick = { onToolClick(item) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    val emptySlots = columns - rowItems.size
                    repeat(emptySlots) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolGridCard(
    item: ToolGridItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .heightIn(min = 114.dp)
            .minimumInteractiveComponentSize()
            .clip(shape)
            .testTag(item.testTag)
            .clickable(onClick = onClick),
        shape = shape,
        color = ToolsCardSurface,
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, ToolsCardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(52.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(item.iconContainerColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.id.displayTitle,
                        tint = item.iconTint,
                        modifier = Modifier.size(24.dp)
                    )
                }

                if (item.id.isPro) {
                    ProBadge(
                        modifier = Modifier.align(Alignment.TopEnd)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Text(
                    text = item.id.displayTitle,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        letterSpacing = 0.sp
                    ),
                    color = ToolsTextPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ProBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(ToolsProBadgeBg)
            .border(0.75.dp, ToolsProBadgeBorder.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "PRO",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.5.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            ),
            color = ToolsProBadgeText,
            maxLines = 1
        )
    }
}
