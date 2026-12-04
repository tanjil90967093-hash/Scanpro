package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.domain.model.ScanMode
import com.example.ui.theme.ScanLaserGlow
import com.example.ui.viewmodel.FlashOption
import com.example.ui.viewmodel.ScanSessionViewModel
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@Composable
fun ScannerScreen(
    scanViewModel: ScanSessionViewModel,
    onBack: () -> Unit,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by scanViewModel.uiState.collectAsStateWithLifecycle()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) permissionDeniedOnce = true
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris ->
        if (uris.isNotEmpty()) {
            scanViewModel.importGalleryUris(uris) {
                onOpenEditor()
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isTakingPhoto by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    var previewWidthPx by remember { mutableIntStateOf(0) }
    var previewHeightPx by remember { mutableIntStateOf(0) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(900L)
            focusPoint = null
        }
    }

    val isBusy = isTakingPhoto || uiState.isProcessingCapture

    val performCapture: () -> Unit = {
        val capture = imageCapture
        if (capture != null && !isBusy && hasCameraPermission && cameraError == null) {
            isTakingPhoto = true
            val outFile = scanViewModel.createTempCaptureFile()
            val opts = ImageCapture.OutputFileOptions.Builder(outFile).build()
            runCatching {
                capture.takePicture(
                    opts,
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                            isTakingPhoto = false
                            scanViewModel.onPhotoCaptured(file = outFile) { stayInScannerForMultiPage ->
                                if (!stayInScannerForMultiPage) {
                                    onOpenEditor()
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            isTakingPhoto = false
                            cameraError = exception.message ?: "Capture failed"
                        }
                    }
                )
            }.onFailure { err ->
                isTakingPhoto = false
                cameraError = err.message ?: "Capture failed"
            }
        }
    }

    LaunchedEffect(uiState.flashOption, uiState.useFrontCamera, camera) {
        val cam = camera ?: return@LaunchedEffect
        val capture = imageCapture
        val hasFlashUnit = cam.cameraInfo.hasFlashUnit()
        when (uiState.flashOption) {
            FlashOption.OFF -> {
                if (hasFlashUnit) cam.cameraControl.enableTorch(false)
                capture?.flashMode = ImageCapture.FLASH_MODE_OFF
            }
            FlashOption.AUTO -> {
                if (hasFlashUnit) cam.cameraControl.enableTorch(false)
                capture?.flashMode = ImageCapture.FLASH_MODE_AUTO
            }
            FlashOption.ON -> {
                if (hasFlashUnit) cam.cameraControl.enableTorch(false)
                capture?.flashMode = ImageCapture.FLASH_MODE_ON
            }
            FlashOption.TORCH -> {
                if (hasFlashUnit) cam.cameraControl.enableTorch(true)
                capture?.flashMode = ImageCapture.FLASH_MODE_OFF
            }
        }
    }

    LaunchedEffect(uiState.zoomRatio, camera) {
        camera?.cameraControl?.setZoomRatio(uiState.zoomRatio)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF07110D))
    ) {
        if (hasCameraPermission && cameraError == null) {
            val previewView = remember {
                PreviewView(context).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        if (v.width > 0 && v.height > 0) {
                            previewWidthPx = v.width
                            previewHeightPx = v.height
                        }
                    }
                }
            }

            val isPreviewLaidOut = previewWidthPx > 0 && previewHeightPx > 0

            DisposableEffect(lifecycleOwner, uiState.useFrontCamera, isPreviewLaidOut) {
                if (!isPreviewLaidOut) {
                    onDispose { }
                } else {
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
                    var cancelled = false
                    val listener = Runnable {
                        if (cancelled) return@Runnable
                        runCatching {
                            val provider = cameraProviderFuture.get()
                            val hasBack = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                            val hasFront = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                            scanViewModel.setCameraCapabilities(hasFront = hasFront && hasBack)

                            val selector = when {
                                uiState.useFrontCamera && hasFront -> CameraSelector.DEFAULT_FRONT_CAMERA
                                hasBack -> CameraSelector.DEFAULT_BACK_CAMERA
                                hasFront -> CameraSelector.DEFAULT_FRONT_CAMERA
                                else -> error("No camera hardware available on this device")
                            }

                            val preview = Preview.Builder().build().apply {
                                surfaceProvider = previewView.surfaceProvider
                            }
                            val capture = ImageCapture.Builder()
                                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                                .build()

                            val groupBuilder = UseCaseGroup.Builder()
                                .addUseCase(preview)
                                .addUseCase(capture)
                            previewView.viewPort?.let { groupBuilder.setViewPort(it) }

                            provider.unbindAll()
                            val boundCamera = provider.bindToLifecycle(
                                lifecycleOwner,
                                selector,
                                groupBuilder.build()
                            )
                            camera = boundCamera
                            imageCapture = capture
                        }.onFailure { err ->
                            cameraError = err.message ?: "Camera unavailable on this device"
                        }
                    }
                    cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))
                    onDispose {
                        cancelled = true
                        runCatching { cameraProviderFuture.get().unbindAll() }
                    }
                }
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            if (zoom != 1f) {
                                scanViewModel.setZoomRatio(uiState.zoomRatio * zoom)
                            }
                        }
                    }
                    .pointerInput(camera) {
                        detectTapGestures { offset ->
                            val cam = camera ?: return@detectTapGestures
                            focusPoint = offset
                            val meteringPt = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(meteringPt)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    }
            )

            CleanViewfinderGuideOverlay(
                scanMode = uiState.scanMode,
                focusPoint = focusPoint,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CameraUnavailableFallback(
                permissionDenied = permissionDeniedOnce || !hasCameraPermission,
                errorMessage = cameraError,
                onRequestPermission = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                onPickFromGallery = {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
            )
        }

        // Top Bar Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.48f))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("scanner_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                // Single vs Multi-Page toggle chip
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (uiState.isMultiPageMode) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.White.copy(alpha = 0.16f)
                    },
                    modifier = Modifier
                        .testTag("scanner_multipage_toggle_btn")
                        .clickable(enabled = !isBusy) { scanViewModel.toggleMultiPageMode() }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (uiState.isMultiPageMode) "Multi-Page" else "Single Page",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (uiState.hasFrontCamera) {
                        IconButton(
                            onClick = { scanViewModel.toggleCameraLens() },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("scanner_switch_camera_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cameraswitch,
                                contentDescription = "Switch camera",
                                tint = Color.White
                            )
                        }
                    }

                    IconButton(
                        onClick = { scanViewModel.cycleFlashOption() },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("scanner_flash_btn")
                    ) {
                        val flashIcon = when (uiState.flashOption) {
                            FlashOption.OFF -> Icons.Filled.FlashOff
                            FlashOption.AUTO -> Icons.Filled.FlashAuto
                            FlashOption.ON -> Icons.Filled.FlashOn
                            FlashOption.TORCH -> Icons.Filled.Highlight
                        }
                        Icon(
                            imageVector = flashIcon,
                            contentDescription = "Flash ${uiState.flashOption.label}",
                            tint = if (uiState.flashOption == FlashOption.TORCH) ScanLaserGlow else Color.White
                        )
                    }
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                items(ScanMode.entries) { mode ->
                    val selected = uiState.scanMode == mode
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.14f),
                        modifier = Modifier
                            .testTag("scanner_mode_${mode.name.lowercase()}")
                            .clickable(enabled = !isBusy) { scanViewModel.setScanMode(mode) }
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            if (hasCameraPermission && cameraError == null) {
                val hintText = when {
                    uiState.isRetakingCurrentPage ->
                        "Retake Page ${uiState.selectedIndex + 1} — AI will auto-crop after capture"
                    uiState.capturePreset.badge.isNotBlank() ->
                        "${uiState.capturePreset.badge} — Frame & tap shutter"
                    else ->
                        "Frame document inside guides & tap shutter"
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .testTag("scanner_status_label")
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Bottom Controls Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.60f))
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (hasCameraPermission && cameraError == null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(1.0f, 1.5f, 2.0f).forEach { zoom ->
                        val active = abs(uiState.zoomRatio - zoom) < 0.18f
                        Surface(
                            shape = CircleShape,
                            color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.18f),
                            modifier = Modifier
                                .testTag("scanner_zoom_${zoom}")
                                .clickable(enabled = !isBusy) { scanViewModel.setZoomRatio(zoom) }
                        ) {
                            Text(
                                text = "${zoom}x",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("scanner_gallery_btn")
                        .clickable(enabled = !isBusy) {
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                        .padding(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Collections,
                            contentDescription = "Import from gallery",
                            tint = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Gallery",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }

                Box(
                    modifier = Modifier.size(84.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .border(3.5.dp, Color.White, CircleShape)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(if (isBusy) ScanLaserGlow else MaterialTheme.colorScheme.primary)
                            .testTag("scanner_capture_btn")
                            .clickable(enabled = !isBusy && hasCameraPermission && cameraError == null) {
                                performCapture()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CameraAlt,
                            contentDescription = "Capture page",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = uiState.pages.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .testTag("scanner_next_editor_btn")
                            .clickable(enabled = !isBusy, onClick = onOpenEditor)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        val lastPath = uiState.pages.lastOrNull()?.previewImagePath
                        if (lastPath != null) {
                            AsyncImage(
                                model = File(lastPath),
                                contentDescription = "Last captured page",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "${uiState.pages.size}",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Edit pages",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (uiState.pages.isEmpty()) {
                    Spacer(modifier = Modifier.width(62.dp))
                }
            }
        }
    }
}

@Composable
private fun CleanViewfinderGuideOverlay(
    scanMode: ScanMode,
    focusPoint: Offset?,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        when (scanMode) {
            ScanMode.ID_CARD, ScanMode.PASSPORT -> {
                val boxW = w * 0.82f
                val ratio = if (scanMode == ScanMode.ID_CARD) 1f / 1.586f else 1f / 1.42f
                val boxH = boxW * ratio
                val left = (w - boxW) / 2f
                val top = (h - boxH) / 2f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.50f),
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(14.dp.toPx()),
                    style = Stroke(width = 1.75.dp.toPx())
                )
            }
            ScanMode.RECEIPT -> {
                val boxW = w * 0.62f
                val boxH = h * 0.62f
                val left = (w - boxW) / 2f
                val top = (h - boxH) / 2f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.45f),
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(10.dp.toPx()),
                    style = Stroke(width = 1.75.dp.toPx())
                )
            }
            ScanMode.DOCUMENT -> {
                // Static corner reticles only — no shaky polygon chasing
                val left = w * 0.10f
                val right = w * 0.90f
                val top = h * 0.20f
                val bottom = h * 0.74f
                val len = 24.dp.toPx()
                val stroke = 2.5.dp.toPx()
                val guideColor = Color.White.copy(alpha = 0.52f)

                drawLine(guideColor, Offset(left, top), Offset(left + len, top), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(left, top), Offset(left, top + len), stroke, StrokeCap.Round)

                drawLine(guideColor, Offset(right, top), Offset(right - len, top), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(right, top), Offset(right, top + len), stroke, StrokeCap.Round)

                drawLine(guideColor, Offset(right, bottom), Offset(right - len, bottom), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(right, bottom), Offset(right, bottom - len), stroke, StrokeCap.Round)

                drawLine(guideColor, Offset(left, bottom), Offset(left + len, bottom), stroke, StrokeCap.Round)
                drawLine(guideColor, Offset(left, bottom), Offset(left, bottom - len), stroke, StrokeCap.Round)
            }
        }

        if (focusPoint != null) {
            drawCircle(
                color = ScanLaserGlow,
                radius = 28.dp.toPx(),
                center = focusPoint,
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun CameraUnavailableFallback(
    permissionDenied: Boolean,
    errorMessage: String?,
    onRequestPermission: () -> Unit,
    onPickFromGallery: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = Color.White.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CameraAlt,
                    contentDescription = null,
                    tint = ScanLaserGlow,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = if (errorMessage != null) "Camera Unavailable" else "Camera Permission Needed",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Text(
                    text = errorMessage
                        ?: "Allow camera access to scan documents, or import photos directly from your Gallery.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.8f)
                )
                Spacer(modifier = Modifier.height(4.dp))
                if (permissionDenied && errorMessage == null) {
                    Button(onClick = onRequestPermission) {
                        Text("Grant Camera Access")
                    }
                }
                OutlinedButton(
                    onClick = onPickFromGallery,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Filled.Collections, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import from Gallery")
                }
            }
        }
    }
}
