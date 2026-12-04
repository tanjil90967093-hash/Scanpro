package com.example.ui.screens.tools

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.domain.model.ScannedDocument
import com.example.ui.viewmodel.PdfSignState
import com.example.ui.viewmodel.PdfWatermarkState
import java.io.File
import kotlin.math.roundToInt

private data class InkPath(
    val points: List<Offset>,
    val color: Color,
    val strokeWidth: Float
)

@Composable
fun PdfSignScreen(
    uiState: PdfSignState,
    recentDocuments: List<ScannedDocument>,
    onSelectVaultDoc: (ScannedDocument) -> Unit,
    onPickDevicePdf: (Uri) -> Unit,
    onSelectPage: (Int) -> Unit,
    onSignatureCreated: (Bitmap?) -> Unit,
    onMoveSignature: (dxNorm: Float, dyNorm: Float) -> Unit,
    onScaleSignature: (Float) -> Unit,
    onSaveSignedPdf: ((ScannedDocument) -> Unit) -> Unit,
    onDocumentSaved: (ScannedDocument) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSignaturePad by remember { mutableStateOf(false) }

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
                IconButton(onClick = onBack, modifier = Modifier.testTag("sign_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text("Sign PDF", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = uiState.pdfTitle.ifBlank { "Draw your signature & drag onto any page" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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

        if (showSignaturePad) {
            SignatureDrawPad(
                onCancel = { showSignaturePad = false },
                onConfirm = { bmp ->
                    onSignatureCreated(bmp)
                    showSignaturePad = false
                },
                modifier = Modifier.weight(1f)
            )
        } else if (uiState.pdfFile == null) {
            VaultPdfChooserList(
                documents = recentDocuments,
                onSelect = onSelectVaultDoc,
                modifier = Modifier.weight(1f)
            )
        } else {
            // Interactive PDF page + draggable signature overlay
            val preview = uiState.pagePreviewBitmap
            if (preview != null && !preview.isRecycled) {
                val ratio = preview.width.toFloat() / preview.height.coerceAtLeast(1)
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val density = LocalDensity.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .aspectRatio(ratio)
                                .fillMaxSize()
                                .background(Color.White)
                        ) {
                            val pageWpx = with(density) { maxWidth.toPx() }
                            val pageHpx = with(density) { maxHeight.toPx() }
                            Image(
                                bitmap = preview.asImageBitmap(),
                                contentDescription = "PDF page to sign",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )

                            val sig = uiState.signatureBitmap
                            if (sig != null && !sig.isRecycled) {
                                val sigAspect = sig.height.toFloat() / sig.width.coerceAtLeast(1)
                                val sigWpx = pageWpx * uiState.sigNormWidth
                                val sigHpx = sigWpx * sigAspect
                                val leftPx = (uiState.sigNormX * pageWpx - sigWpx / 2f).roundToInt()
                                val topPx = (uiState.sigNormY * pageHpx - sigHpx / 2f).roundToInt()
                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(leftPx, topPx) }
                                        .size(
                                            width = with(density) { sigWpx.toDp() },
                                            height = with(density) { sigHpx.toDp() }
                                        )
                                        .border(
                                            1.5.dp,
                                            MaterialTheme.colorScheme.primary,
                                            RoundedCornerShape(6.dp)
                                        )
                                        .pointerInput(pageWpx, pageHpx) {
                                            detectDragGestures { change, dragAmount ->
                                                change.consume()
                                                onMoveSignature(
                                                    dragAmount.x / pageWpx.coerceAtLeast(1f),
                                                    dragAmount.y / pageHpx.coerceAtLeast(1f)
                                                )
                                            }
                                        }
                                ) {
                                    Image(
                                        bitmap = sig.asImageBitmap(),
                                        contentDescription = "Draggable signature",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (uiState.pageCount > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onSelectPage(uiState.currentPageIndex - 1) },
                        enabled = uiState.currentPageIndex > 0
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous page")
                    }
                    Text("Page ${uiState.currentPageIndex + 1} / ${uiState.pageCount}", style = MaterialTheme.typography.labelLarge)
                    IconButton(
                        onClick = { onSelectPage(uiState.currentPageIndex + 1) },
                        enabled = uiState.currentPageIndex + 1 < uiState.pageCount
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next page")
                    }
                }
            }

            if (uiState.signatureBitmap != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Size", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Slider(
                        value = uiState.sigNormWidth,
                        onValueChange = onScaleSignature,
                        valueRange = 0.18f..0.65f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { showSignaturePad = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Draw, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (uiState.signatureBitmap == null) "Draw Signature" else "Redraw")
                }

                Button(
                    onClick = { onSaveSignedPdf(onDocumentSaved) },
                    enabled = uiState.signatureBitmap != null && !uiState.isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sign_save_pdf_btn")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Signed")
                }
            }
        }
    }
}

@Composable
private fun SignatureDrawPad(
    onCancel: () -> Unit,
    onConfirm: (Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    val strokes = remember { mutableStateListOf<InkPath>() }
    var activePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var inkColor by remember { mutableStateOf(Color(0xFF111827)) }
    var strokeThickness by remember { mutableStateOf(8f) }
    var canvasWidthPx by remember { mutableStateOf(800) }
    var canvasHeightPx by remember { mutableStateOf(400) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Draw your signature below", style = MaterialTheme.typography.titleMedium)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(Color(0xFF111827), Color(0xFF1D4ED8), Color(0xFF0D7C66), Color(0xFFB91C1C)).forEach { color ->
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(
                            width = if (inkColor == color) 3.dp else 1.dp,
                            color = if (inkColor == color) MaterialTheme.colorScheme.primary else Color.LightGray,
                            shape = CircleShape
                        )
                        .clickable { inkColor = color }
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("Stroke", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = strokeThickness,
                onValueChange = { strokeThickness = it },
                valueRange = 4f..18f,
                modifier = Modifier.weight(1f)
            )
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color.White,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(inkColor, strokeThickness) {
                        detectDragGestures(
                            onDragStart = { offset -> activePoints = listOf(offset) },
                            onDrag = { change, _ ->
                                change.consume()
                                activePoints = activePoints + change.position
                            },
                            onDragEnd = {
                                if (activePoints.isNotEmpty()) {
                                    strokes.add(InkPath(activePoints, inkColor, strokeThickness))
                                }
                                activePoints = emptyList()
                            },
                            onDragCancel = { activePoints = emptyList() }
                        )
                    }
            ) {
                canvasWidthPx = size.width.roundToInt().coerceAtLeast(200)
                canvasHeightPx = size.height.roundToInt().coerceAtLeast(150)

                val allPaths = if (activePoints.isNotEmpty()) {
                    strokes + InkPath(activePoints, inkColor, strokeThickness)
                } else {
                    strokes
                }
                allPaths.forEach { ink ->
                    if (ink.points.size == 1) {
                        drawCircle(ink.color, radius = ink.strokeWidth / 2f, center = ink.points.first())
                    } else if (ink.points.size > 1) {
                        val path = Path().apply {
                            moveTo(ink.points.first().x, ink.points.first().y)
                            ink.points.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(
                            path = path,
                            color = ink.color,
                            style = Stroke(
                                width = ink.strokeWidth,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = { strokes.clear() }, modifier = Modifier.weight(1f)) {
                Text("Clear")
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val bmp = renderTransparentSignatureBitmap(strokes, canvasWidthPx, canvasHeightPx)
                    onConfirm(bmp)
                },
                enabled = strokes.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Use Sign")
            }
        }
    }
}

private fun renderTransparentSignatureBitmap(
    strokes: List<InkPath>,
    width: Int,
    height: Int
): Bitmap {
    val bmp = Bitmap.createBitmap(width.coerceAtLeast(200), height.coerceAtLeast(150), Bitmap.Config.ARGB_8888)
    bmp.eraseColor(AndroidColor.TRANSPARENT)
    val canvas = AndroidCanvas(bmp)
    strokes.forEach { ink ->
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = ink.color.toArgb()
            style = AndroidPaint.Style.STROKE
            strokeWidth = ink.strokeWidth
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
        }
        val path = AndroidPath()
        ink.points.forEachIndexed { idx, pt ->
            if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        canvas.drawPath(path, paint)
    }
    return bmp
}

@Composable
fun PdfWatermarkScreen(
    uiState: PdfWatermarkState,
    recentDocuments: List<ScannedDocument>,
    onSelectVaultDoc: (ScannedDocument) -> Unit,
    onPickDevicePdf: (Uri) -> Unit,
    onUpdateConfig: (text: String, opacity: Float, angle: Float, fontScale: Float, colorArgb: Int) -> Unit,
    onSaveWatermarkedPdf: ((ScannedDocument) -> Unit) -> Unit,
    onDocumentSaved: (ScannedDocument) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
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
                IconButton(onClick = onBack, modifier = Modifier.testTag("watermark_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text("Add Watermark", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = uiState.pdfTitle.ifBlank { "Stamp custom diagonal text across all pages" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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

        if (uiState.pdfFile == null) {
            VaultPdfChooserList(
                documents = recentDocuments,
                onSelect = onSelectVaultDoc,
                modifier = Modifier.weight(1f)
            )
        } else {
            OutlinedTextField(
                value = uiState.watermarkText,
                onValueChange = {
                    onUpdateConfig(it, uiState.opacity, uiState.angleDegrees, uiState.fontScale, uiState.colorArgb)
                },
                label = { Text("Watermark Text") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    AndroidColor.rgb(30, 64, 175),
                    AndroidColor.rgb(185, 28, 28),
                    AndroidColor.rgb(13, 124, 102),
                    AndroidColor.rgb(55, 65, 81)
                ).forEach { argb ->
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                width = if (uiState.colorArgb == argb) 3.dp else 1.dp,
                                color = if (uiState.colorArgb == argb) MaterialTheme.colorScheme.primary else Color.LightGray,
                                shape = CircleShape
                            )
                            .clickable {
                                onUpdateConfig(uiState.watermarkText, uiState.opacity, uiState.angleDegrees, uiState.fontScale, argb)
                            }
                    )
                }
                Spacer(Modifier.width(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(-45f, -30f, 0f, 35f)) { angle ->
                        FilterChip(
                            selected = uiState.angleDegrees == angle,
                            onClick = {
                                onUpdateConfig(uiState.watermarkText, uiState.opacity, angle, uiState.fontScale, uiState.colorArgb)
                            },
                            label = { Text("${angle.toInt()}°") }
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Opacity ${(uiState.opacity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(86.dp))
                Slider(
                    value = uiState.opacity,
                    onValueChange = {
                        onUpdateConfig(uiState.watermarkText, it, uiState.angleDegrees, uiState.fontScale, uiState.colorArgb)
                    },
                    valueRange = 0.10f..0.75f,
                    modifier = Modifier.weight(1f)
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val bmp = uiState.previewBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "PDF preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                        )
                    }
                    Surface(
                        color = Color.Transparent,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = uiState.watermarkText.ifBlank { "WATERMARK" },
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(uiState.colorArgb).copy(alpha = uiState.opacity)
                        )
                    }
                }
            }

            Button(
                onClick = { onSaveWatermarkedPdf(onDocumentSaved) },
                enabled = uiState.watermarkText.isNotBlank() && !uiState.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .testTag("watermark_apply_btn")
            ) {
                Text("Apply to ${uiState.pageCount} Page(s) & Save PDF")
            }
        }
    }
}

@Composable
internal fun VaultPdfChooserList(
    documents: List<ScannedDocument>,
    onSelect: (ScannedDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item {
            Text(
                text = "Choose a PDF from Vault or tap PDF above",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (documents.isEmpty()) {
            item {
                Text(
                    text = "No saved PDFs yet. Tap the PDF button in the top-right to pick one from your device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(documents, key = { it.id }) { doc ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(doc) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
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
                            Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = "${doc.pageCount} page(s) • ${(doc.fileSizeBytes / 1024).coerceAtLeast(1)} KB",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
