package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.domain.model.DetectionSource
import com.example.domain.model.DocumentFolder
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfPageSize
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScannedDocument
import com.example.domain.model.UserPreferences
import com.example.service.scanner.QuadGeometry
import com.example.ui.theme.ScanLaserGlow
import com.example.ui.viewmodel.ExportUiState
import com.example.ui.viewmodel.ScanSessionViewModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanEditorScreen(
    scanViewModel: ScanSessionViewModel,
    folders: List<DocumentFolder>,
    preferences: UserPreferences,
    onBack: () -> Unit,
    onAddMorePages: () -> Unit,
    onRetakePage: () -> Unit,
    onExportSuccess: (ScannedDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by scanViewModel.uiState.collectAsStateWithLifecycle()
    val previewBitmap by scanViewModel.editorPreviewBitmap.collectAsStateWithLifecycle()
    val cropBitmap by scanViewModel.cropSourceBitmap.collectAsStateWithLifecycle()
    val clipboardManager = LocalClipboardManager.current

    var selectedControlTab by remember { mutableIntStateOf(0) } // 0 = Filters, 1 = Adjust
    var showExportDialog by remember { mutableStateOf(false) }
    var showOcrSheet by remember { mutableStateOf(false) }
    var selectedOcrScript by remember(preferences.defaultOcrScript) {
        mutableStateOf(preferences.defaultOcrScript)
    }

    val activePage = uiState.activePage

    BackHandler(enabled = uiState.isCropMode) {
        scanViewModel.toggleCropMode(false)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("editor_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text(
                        text = if (uiState.isCropMode) "Crop & Deskew" else "Scan Editor",
                        style = MaterialTheme.typography.titleLarge
                    )
                    if (uiState.pages.isNotEmpty()) {
                        Text(
                            text = "Page ${uiState.selectedIndex + 1} of ${uiState.pages.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        showOcrSheet = true
                        scanViewModel.runQuickOcrOnCurrentPage(selectedOcrScript)
                    },
                    enabled = activePage != null && !uiState.isCropMode,
                    modifier = Modifier.testTag("editor_ocr_btn")
                ) {
                    Icon(Icons.Filled.TextFields, contentDescription = "Extract OCR text")
                }

                Button(
                    onClick = {
                        if (uiState.isCropMode) {
                            scanViewModel.toggleCropMode(false)
                        } else {
                            showExportDialog = true
                        }
                    },
                    enabled = uiState.pages.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("editor_export_pdf_btn")
                ) {
                    Icon(
                        imageVector = if (uiState.isCropMode) Icons.Filled.Check else Icons.Filled.PictureAsPdf,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (uiState.isCropMode) "Apply" else "Save PDF")
                }
            }
        }

        if (activePage != null && !uiState.isCropMode && activePage.detectionDiagnostic.isNotBlank()) {
            val isAi = activePage.detectionSource == DetectionSource.GEMINI_AI
            Surface(
                color = if (isAi) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("editor_detection_status_banner")
                    .clickable { scanViewModel.toggleCropMode(true) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (isAi) Icons.Filled.AutoFixHigh else Icons.Filled.Crop,
                            contentDescription = null,
                            tint = if (isAi) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = activePage.detectionDiagnostic,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isAi) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Adjust",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        uiState.errorMessage?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable { scanViewModel.consumeError() }
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        // Main Image Canvas / Interactive Perspective Cropper
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
            contentAlignment = Alignment.Center
        ) {
            if (activePage == null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No pages in this session", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = onAddMorePages) {
                        Text("Open Scanner")
                    }
                }
            } else if (uiState.isCropMode && cropBitmap != null) {
                InteractiveQuadCropper(
                    bitmap = cropBitmap!!,
                    corners = activePage.corners,
                    onCornersChange = { scanViewModel.updateActiveCorners(it) },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp)
                )
            } else if (previewBitmap != null) {
                Image(
                    bitmap = previewBitmap!!.asImageBitmap(),
                    contentDescription = "Edited document page",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                )
            } else {
                CircularProgressIndicator()
            }

            if (uiState.isRenderingPreview && !uiState.isCropMode) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Enhancing...", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Page Strip (Multi-Page + Add Page + Retake + Delete)
        if (uiState.pages.isNotEmpty() && !uiState.isCropMode) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(uiState.pages) { index, page ->
                    val selected = index == uiState.selectedIndex
                    Box(
                        modifier = Modifier
                            .size(width = 50.dp, height = 64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .testTag("editor_page_thumb_$index")
                            .clickable { scanViewModel.selectPage(index) }
                    ) {
                        if (selected && previewBitmap != null && !previewBitmap!!.isRecycled) {
                            Image(
                                bitmap = previewBitmap!!.asImageBitmap(),
                                contentDescription = "Page ${index + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            AsyncImage(
                                model = File(page.previewImagePath),
                                contentDescription = "Page ${index + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(bottomEnd = 8.dp)
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .size(width = 56.dp, height = 64.dp)
                            .testTag("editor_add_page_btn")
                            .clickable(onClick = onAddMorePages)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AddAPhoto,
                                contentDescription = "Add page",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Add",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        // Bottom Toolbar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (uiState.isCropMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    OutlinedButton(
                        onClick = { scanViewModel.autoDetectActiveCorners() },
                        modifier = Modifier.testTag("crop_auto_btn")
                    ) {
                        Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Auto Edge")
                    }
                    OutlinedButton(
                        onClick = { scanViewModel.resetActiveCornersFull() },
                        modifier = Modifier.testTag("crop_full_btn")
                    ) {
                        Text("Full Frame")
                    }
                    Button(
                        onClick = { scanViewModel.toggleCropMode(false) },
                        modifier = Modifier.testTag("crop_done_btn")
                    ) {
                        Text("Done")
                    }
                }
            } else if (activePage != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (selectedControlTab == 0) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(ScanFilter.entries) { _, filter ->
                                val selected = activePage.filter == filter
                                FilterChip(
                                    selected = selected,
                                    onClick = { scanViewModel.setFilter(filter) },
                                    label = { Text(filter.label) },
                                    modifier = Modifier.testTag("filter_${filter.name.lowercase()}")
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Brightness",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(82.dp)
                                )
                                Slider(
                                    value = activePage.brightness,
                                    onValueChange = { scanViewModel.setBrightness(it) },
                                    valueRange = -0.35f..0.35f,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Contrast",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(82.dp)
                                )
                                Slider(
                                    value = activePage.contrast,
                                    onValueChange = { scanViewModel.setContrast(it) },
                                    valueRange = 0.65f..1.65f,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        EditorActionChip(
                            label = "Crop",
                            icon = Icons.Filled.Crop,
                            selected = false,
                            testTag = "editor_crop_btn",
                            onClick = { scanViewModel.toggleCropMode(true) }
                        )
                        EditorActionChip(
                            label = "Rotate",
                            icon = Icons.AutoMirrored.Filled.RotateRight,
                            selected = false,
                            testTag = "editor_rotate_btn",
                            onClick = { scanViewModel.rotateRight() }
                        )
                        EditorActionChip(
                            label = "Filters",
                            icon = Icons.Filled.PhotoFilter,
                            selected = selectedControlTab == 0,
                            testTag = "editor_filters_tab",
                            onClick = { selectedControlTab = 0 }
                        )
                        EditorActionChip(
                            label = "Adjust",
                            icon = Icons.Filled.Tune,
                            selected = selectedControlTab == 1,
                            testTag = "editor_adjust_tab",
                            onClick = { selectedControlTab = 1 }
                        )
                        EditorActionChip(
                            label = "Retake",
                            icon = Icons.Filled.Refresh,
                            selected = false,
                            testTag = "editor_retake_btn",
                            onClick = {
                                scanViewModel.prepareRetakeCurrentPage()
                                onRetakePage()
                            }
                        )
                        if (uiState.pages.size > 1) {
                            EditorActionChip(
                                label = "Remove",
                                icon = Icons.Filled.DeleteOutline,
                                selected = false,
                                testTag = "editor_remove_page_btn",
                                onClick = { scanViewModel.removeCurrentPage() }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showOcrSheet) {
        ModalBottomSheet(onDismissRequest = { showOcrSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Page Text Recognition (OCR)", style = MaterialTheme.typography.headlineSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(OcrScript.entries) { _, script ->
                        FilterChip(
                            selected = selectedOcrScript == script,
                            onClick = {
                                selectedOcrScript = script
                                scanViewModel.runQuickOcrOnCurrentPage(script)
                            },
                            label = { Text("${script.badge} ${script.label}") }
                        )
                    }
                }

                if (uiState.isRunningQuickOcr) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Recognizing text on-device...", style = MaterialTheme.typography.bodyMedium)
                } else if (uiState.quickOcrError != null) {
                    Text(
                        text = uiState.quickOcrError!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                    ) {
                        Text(
                            text = uiState.quickOcrText.ifBlank { "No text recognized yet." },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Button(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(uiState.quickOcrText))
                            },
                            enabled = uiState.quickOcrText.isNotBlank()
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Text")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }

    if (showExportDialog) {
        ExportPdfDialog(
            defaultTitle = remember {
                "Scan_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())}"
            },
            defaultPageSize = preferences.defaultPdfPageSize,
            defaultRunOcr = preferences.autoRunOcrOnExport,
            defaultOcrScript = preferences.defaultOcrScript,
            folders = folders,
            exportState = uiState.exportState,
            onDismiss = {
                if (uiState.exportState !is ExportUiState.Exporting) {
                    scanViewModel.resetExportState()
                    showExportDialog = false
                }
            },
            onConfirmExport = { title, pageSize, folderId, runOcr, script ->
                scanViewModel.exportToPdf(
                    title = title,
                    pageSize = pageSize,
                    folderId = folderId,
                    runOcr = runOcr,
                    ocrScript = script,
                    onExported = { doc ->
                        showExportDialog = false
                        onExportSuccess(doc)
                    }
                )
            }
        )
    }
}

@Composable
private fun InteractiveQuadCropper(
    bitmap: Bitmap,
    corners: QuadPoints,
    onCornersChange: (QuadPoints) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentCorners by rememberUpdatedState(corners)
    val currentOnCornersChange by rememberUpdatedState(onCornersChange)
    var activeHandle by remember { mutableIntStateOf(-1) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val boxAspect = maxWidth / maxHeight
        val (displayW, displayH) = if (aspect > boxAspect) {
            maxWidth to (maxWidth / aspect)
        } else {
            (maxHeight * aspect) to maxHeight
        }

        Box(
            modifier = Modifier
                .size(displayW, displayH)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val c = currentCorners
                            val cornersList = listOf(
                                Offset(c.topLeft.x * w, c.topLeft.y * h),
                                Offset(c.topRight.x * w, c.topRight.y * h),
                                Offset(c.bottomRight.x * w, c.bottomRight.y * h),
                                Offset(c.bottomLeft.x * w, c.bottomLeft.y * h)
                            )
                            val midpoints = List(4) { i ->
                                val a = cornersList[i]
                                val b = cornersList[(i + 1) % 4]
                                Offset((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f)
                            }
                            val allHandles = cornersList + midpoints
                            // Prefer corner handles slightly when both a corner and midpoint are close
                            val nearest = allHandles.indices.minByOrNull { idx ->
                                val d = hypot(allHandles[idx].x - offset.x, allHandles[idx].y - offset.y)
                                if (idx >= 4) d * 1.15f else d
                            } ?: -1
                            activeHandle = nearest
                        },
                        onDragEnd = { activeHandle = -1 },
                        onDragCancel = { activeHandle = -1 },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val handle = activeHandle
                            if (handle !in 0..7) return@detectDragGestures
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val dx = dragAmount.x / w
                            val dy = dragAmount.y / h
                            val c = currentCorners
                            val candidate = when (handle) {
                                0 -> c.copy(
                                    topLeft = NormalizedPoint(
                                        (c.topLeft.x + dx).coerceIn(0f, 1f),
                                        (c.topLeft.y + dy).coerceIn(0f, 1f)
                                    )
                                )
                                1 -> c.copy(
                                    topRight = NormalizedPoint(
                                        (c.topRight.x + dx).coerceIn(0f, 1f),
                                        (c.topRight.y + dy).coerceIn(0f, 1f)
                                    )
                                )
                                2 -> c.copy(
                                    bottomRight = NormalizedPoint(
                                        (c.bottomRight.x + dx).coerceIn(0f, 1f),
                                        (c.bottomRight.y + dy).coerceIn(0f, 1f)
                                    )
                                )
                                3 -> c.copy(
                                    bottomLeft = NormalizedPoint(
                                        (c.bottomLeft.x + dx).coerceIn(0f, 1f),
                                        (c.bottomLeft.y + dy).coerceIn(0f, 1f)
                                    )
                                )
                                in 4..7 -> QuadGeometry.translateEdge(c, handle - 4, dx, dy)
                                else -> c
                            }
                            if (QuadGeometry.isValidManualQuad(candidate)) {
                                currentOnCornersChange(candidate)
                            }
                        }
                    )
                }
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "Crop source",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val p0 = Offset(corners.topLeft.x * w, corners.topLeft.y * h)
                val p1 = Offset(corners.topRight.x * w, corners.topRight.y * h)
                val p2 = Offset(corners.bottomRight.x * w, corners.bottomRight.y * h)
                val p3 = Offset(corners.bottomLeft.x * w, corners.bottomLeft.y * h)

                val path = Path().apply {
                    moveTo(p0.x, p0.y)
                    lineTo(p1.x, p1.y)
                    lineTo(p2.x, p2.y)
                    lineTo(p3.x, p3.y)
                    close()
                }
                drawPath(path, color = ScanLaserGlow.copy(alpha = 0.14f))
                drawPath(path, color = ScanLaserGlow, style = Stroke(width = 2.5.dp.toPx()))

                val pts = listOf(p0, p1, p2, p3)
                for (i in 0 until 4) {
                    val mid = Offset((pts[i].x + pts[(i + 1) % 4].x) * 0.5f, (pts[i].y + pts[(i + 1) % 4].y) * 0.5f)
                    drawCircle(color = Color.White, radius = 5.dp.toPx(), center = mid)
                    drawCircle(color = ScanLaserGlow, radius = 3.5.dp.toPx(), center = mid)
                }

                pts.forEachIndexed { idx, pt ->
                    val isDragging = idx == activeHandle
                    drawCircle(color = Color.White, radius = (if (isDragging) 14 else 11).dp.toPx(), center = pt)
                    drawCircle(color = ScanLaserGlow, radius = (if (isDragging) 10 else 8).dp.toPx(), center = pt)
                }

                // Precision corner magnifier loupe while dragging
                val activePtNorm = when (activeHandle) {
                    0 -> corners.topLeft
                    1 -> corners.topRight
                    2 -> corners.bottomRight
                    3 -> corners.bottomLeft
                    else -> null
                }
                if (activePtNorm != null) {
                    val loupeSize = 96.dp.toPx()
                    val margin = 12.dp.toPx()
                    val placeRight = activePtNorm.x < 0.5f
                    val loupeLeft = if (placeRight) w - loupeSize - margin else margin
                    val loupeTop = margin
                    val loupeCenter = Offset(loupeLeft + loupeSize / 2f, loupeTop + loupeSize / 2f)

                    val patchSize = (minOf(bitmap.width, bitmap.height) * 0.18f).roundToInt().coerceIn(40, 320)
                    val srcCx = (activePtNorm.x * bitmap.width).roundToInt()
                    val srcCy = (activePtNorm.y * bitmap.height).roundToInt()
                    val srcLeft = (srcCx - patchSize / 2).coerceIn(0, (bitmap.width - patchSize).coerceAtLeast(0))
                    val srcTop = (srcCy - patchSize / 2).coerceIn(0, (bitmap.height - patchSize).coerceAtLeast(0))
                    val srcW = minOf(patchSize, bitmap.width - srcLeft).coerceAtLeast(1)
                    val srcH = minOf(patchSize, bitmap.height - srcTop).coerceAtLeast(1)

                    val circlePath = Path().apply {
                        addOval(
                            androidx.compose.ui.geometry.Rect(
                                loupeLeft,
                                loupeTop,
                                loupeLeft + loupeSize,
                                loupeTop + loupeSize
                            )
                        )
                    }
                    clipPath(circlePath) {
                        drawImage(
                            image = imageBitmap,
                            srcOffset = IntOffset(srcLeft, srcTop),
                            srcSize = IntSize(srcW, srcH),
                            dstOffset = IntOffset(loupeLeft.roundToInt(), loupeTop.roundToInt()),
                            dstSize = IntSize(loupeSize.roundToInt(), loupeSize.roundToInt())
                        )
                    }
                    drawCircle(
                        color = Color.White,
                        radius = loupeSize / 2f,
                        center = loupeCenter,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawLine(
                        color = ScanLaserGlow,
                        start = Offset(loupeCenter.x - 10.dp.toPx(), loupeCenter.y),
                        end = Offset(loupeCenter.x + 10.dp.toPx(), loupeCenter.y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = ScanLaserGlow,
                        start = Offset(loupeCenter.x, loupeCenter.y - 10.dp.toPx()),
                        end = Offset(loupeCenter.x, loupeCenter.y + 10.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun ExportPdfDialog(
    defaultTitle: String,
    defaultPageSize: PdfPageSize,
    defaultRunOcr: Boolean,
    defaultOcrScript: OcrScript,
    folders: List<DocumentFolder>,
    exportState: ExportUiState,
    onDismiss: () -> Unit,
    onConfirmExport: (String, PdfPageSize, Long?, Boolean, OcrScript) -> Unit
) {
    var title by remember { mutableStateOf(defaultTitle) }
    var pageSize by remember { mutableStateOf(defaultPageSize) }
    var selectedFolderId by remember { mutableStateOf<Long?>(null) }
    var runOcr by remember { mutableStateOf(defaultRunOcr) }
    var ocrScript by remember { mutableStateOf(defaultOcrScript) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export PDF Document") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (exportState is ExportUiState.Exporting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(exportState.stepLabel, style = MaterialTheme.typography.bodyMedium)
                } else {
                    if (exportState is ExportUiState.Error) {
                        Text(
                            text = exportState.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Document Title") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_title_input")
                    )

                    Text("Page Size", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfPageSize.entries.forEach { size ->
                            FilterChip(
                                selected = pageSize == size,
                                onClick = { pageSize = size },
                                label = { Text(size.label) }
                            )
                        }
                    }

                    if (folders.isNotEmpty()) {
                        Text("Folder", style = MaterialTheme.typography.labelLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = selectedFolderId == null,
                                    onClick = { selectedFolderId = null },
                                    label = { Text("Unfiled") }
                                )
                            }
                            itemsIndexed(folders) { _, folder ->
                                FilterChip(
                                    selected = selectedFolderId == folder.id,
                                    onClick = { selectedFolderId = folder.id },
                                    label = { Text(folder.name) }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Run On-Device OCR", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Makes document text searchable & copyable",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = runOcr, onCheckedChange = { runOcr = it })
                    }

                    if (runOcr) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(OcrScript.entries) { _, script ->
                                FilterChip(
                                    selected = ocrScript == script,
                                    onClick = { ocrScript = script },
                                    label = { Text(script.badge) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmExport(
                        title.trim().ifBlank { defaultTitle },
                        pageSize,
                        selectedFolderId,
                        runOcr,
                        ocrScript
                    )
                },
                enabled = exportState !is ExportUiState.Exporting,
                modifier = Modifier.testTag("export_confirm_btn")
            ) {
                Text("Save PDF")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = exportState !is ExportUiState.Exporting
            ) {
                Text("Cancel")
            }
        }
    )
}
