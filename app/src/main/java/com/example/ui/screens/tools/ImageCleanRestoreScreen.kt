package com.example.ui.screens.tools

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.domain.model.NormalizedPoint
import com.example.service.ImageCleanToolKind
import com.example.service.NormalizedBrushStroke
import com.example.ui.viewmodel.ImageCleanState
import java.io.File
import kotlin.math.min

@Composable
fun ImageCleanRestoreScreen(
    uiState: ImageCleanState,
    createCameraCaptureUri: () -> Pair<Uri, File>,
    onPickImage: (Uri) -> Unit,
    onAddStroke: (NormalizedBrushStroke) -> Unit,
    onUndoStroke: () -> Unit,
    onClearStrokes: () -> Unit,
    onBrushSizeChange: (Float) -> Unit,
    onRestoreStrengthChange: (Float) -> Unit,
    onApplyEffect: () -> Unit,
    onSaveToGallery: (shareAfter: Boolean) -> Unit,
    onOpenInEditor: (Bitmap) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }
    var activePoints by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) onPickImage(uri) }

    val camera = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = pendingCaptureUri
        if (ok && uri != null) onPickImage(uri)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val (uri, _) = createCameraCaptureUri()
            pendingCaptureUri = uri
            camera.launch(uri)
        }
    }

    val isBrushMode = uiState.kind != ImageCleanToolKind.RESTORE_PHOTO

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
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("clean_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text(uiState.kind.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = uiState.kind.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        val (uri, _) = createCameraCaptureUri()
                        pendingCaptureUri = uri
                        camera.launch(uri)
                    } else {
                        permLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Camera")
            }
            OutlinedButton(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Filled.Collections, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Pick Photo")
            }
        }

        if (uiState.isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        uiState.statusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        uiState.errorMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        val displayBmp = uiState.editedBitmap ?: uiState.originalBitmap
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (displayBmp == null || displayBmp.isRecycled) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isBrushMode) {
                            "Pick or capture a document photo, paint over marks/spots with your finger, and apply clean erase."
                        } else {
                            "Pick or capture an old or faded document photo to restore crisp clarity and shadow balance."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            } else {
                val ratio = displayBmp.width.toFloat() / displayBmp.height.coerceAtLeast(1)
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
                            .clip(RoundedCornerShape(10.dp))
                    ) {
                        Image(
                            bitmap = displayBmp.asImageBitmap(),
                            contentDescription = "Photo to clean or restore",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isBrushMode) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(uiState.brushSizeFraction) {
                                        detectDragGestures(
                                            onDragStart = { pos ->
                                                val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                                val ny = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                                activePoints = listOf(NormalizedPoint(nx, ny))
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                                val ny = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                                activePoints = activePoints + NormalizedPoint(nx, ny)
                                            },
                                            onDragEnd = {
                                                if (activePoints.isNotEmpty()) {
                                                    onAddStroke(NormalizedBrushStroke(activePoints, uiState.brushSizeFraction))
                                                }
                                                activePoints = emptyList()
                                            },
                                            onDragCancel = { activePoints = emptyList() }
                                        )
                                    }
                            ) {
                                val minDim = min(size.width, size.height)
                                val allStrokes = if (activePoints.isNotEmpty()) {
                                    uiState.strokes + NormalizedBrushStroke(activePoints, uiState.brushSizeFraction)
                                } else {
                                    uiState.strokes
                                }
                                allStrokes.forEach { stroke ->
                                    val strokeWidthPx = (stroke.radiusFraction * minDim * 2f).coerceAtLeast(8f)
                                    val maskColor = Color(0x88EF4444)
                                    if (stroke.points.size == 1) {
                                        val p = stroke.points.first()
                                        drawCircle(maskColor, radius = strokeWidthPx / 2f, center = Offset(p.x * size.width, p.y * size.height))
                                    } else if (stroke.points.size > 1) {
                                        val path = Path().apply {
                                            val first = stroke.points.first()
                                            moveTo(first.x * size.width, first.y * size.height)
                                            stroke.points.drop(1).forEach { pt ->
                                                lineTo(pt.x * size.width, pt.y * size.height)
                                            }
                                        }
                                        drawPath(
                                            path = path,
                                            color = maskColor,
                                            style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (displayBmp != null) {
            if (isBrushMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Brush", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Slider(
                        value = uiState.brushSizeFraction,
                        onValueChange = onBrushSizeChange,
                        valueRange = 0.016f..0.075f,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onUndoStroke, enabled = uiState.strokes.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo stroke")
                    }
                    OutlinedButton(onClick = onClearStrokes) {
                        Text("Reset")
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Clarity", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Slider(
                        value = uiState.restoreStrength,
                        onValueChange = onRestoreStrengthChange,
                        valueRange = 0.2f..1.0f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onApplyEffect,
                    enabled = !uiState.isBusy && (!isBrushMode || uiState.strokes.isNotEmpty() || uiState.kind == ImageCleanToolKind.ERASE_MARKS),
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("clean_apply_btn")
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isBrushMode) "Erase" else "Restore")
                }

                OutlinedButton(
                    onClick = { onSaveToGallery(false) },
                    enabled = !uiState.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save")
                }

                OutlinedButton(
                    onClick = { uiState.editedBitmap?.let(onOpenInEditor) },
                    enabled = !uiState.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("PDF")
                }
            }
        }
    }
}
