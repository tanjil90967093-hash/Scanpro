package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size as AndroidSize
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Button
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanMode
import com.example.service.scanner.DetectionQualityState
import com.example.service.scanner.DocumentDetectorService
import com.example.service.scanner.OpenCvInitializer
import com.example.ui.theme.ScanLaserGlow
import com.example.ui.viewmodel.FlashOption
import com.example.ui.viewmodel.ScanSessionViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

@Composable
fun ScannerScreen(
    scanViewModel: ScanSessionViewModel,
    documentDetectorService: DocumentDetectorService,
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
        OpenCvInitializer.ensureInitialized()
        if (!hasCameraPermission) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    val lastAnalysisMs = remember { AtomicLong(0L) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    var previewWidthPx by remember { mutableIntStateOf(0) }
    var previewHeightPx by remember { mutableIntStateOf(0) }
    val currentPreviewWidth by rememberUpdatedState(previewWidthPx)
    val currentPreviewHeight by rememberUpdatedState(previewHeightPx)
    val currentUseFront by rememberUpdatedState(uiState.useFrontCamera)
    val currentScanMode by rememberUpdatedState(uiState.scanMode)
    val currentIsCapturing by rememberUpdatedState(isCapturing)

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(900L)
            focusPoint = null
        }
    }

    val performCapture: () -> Unit = {
        val capture = imageCapture
        if (capture != null && !isCapturing && !uiState.isCaptureInProgress && hasCameraPermission && cameraError == null) {
            isCapturing = true
            scanViewModel.setCaptureInProgress(true)
            val capturedImageQuad = uiState.liveImageQuad
            val outFile = scanViewModel.createTempCaptureFile()
            val opts = ImageCapture.OutputFileOptions.Builder(outFile).build()
            runCatching {
                capture.takePicture(
                    opts,
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                            scanViewModel.onPhotoCaptured(
                                file = outFile,
                                capturedImageQuadHint = capturedImageQuad
                            ) { stayInScannerForMultiPage ->
                                isCapturing = false
                                scanViewModel.setCaptureInProgress(false)
                                if (!stayInScannerForMultiPage) {
                                    onOpenEditor()
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            isCapturing = false
                            scanViewModel.resetStabilityAfterCapture()
                            cameraError = exception.message ?: "Capture failed"
                        }
                    }
                )
            }.onFailure { err ->
                isCapturing = false
                scanViewModel.resetStabilityAfterCapture()
                cameraError = err.message ?: "Capture failed"
            }
        }
    }

    // Consume single-shot auto-capture trigger cleanly so returning to ScannerScreen never replays capture
    LaunchedEffect(uiState.autoCaptureTrigger, uiState.autoCaptureEnabled) {
        val triggerId = uiState.autoCaptureTrigger
        if (triggerId > 0L) {
            scanViewModel.consumeAutoCaptureTrigger(triggerId)
            if (uiState.autoCaptureEnabled && !isCapturing && !uiState.isCaptureInProgress) {
                performCapture()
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

                            val analysisResolutionSelector = ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        AndroidSize(1280, 720),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                    )
                                )
                                .build()

                            val preview = Preview.Builder().build().apply {
                                surfaceProvider = previewView.surfaceProvider
                            }
                            val capture = ImageCapture.Builder()
                                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                                .build()
                            val analysis = ImageAnalysis.Builder()
                                .setResolutionSelector(analysisResolutionSelector)
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .apply {
                                    setAnalyzer(analysisExecutor) { imageProxy ->
                                        try {
                                            if (!currentIsCapturing) {
                                                val now = System.currentTimeMillis()
                                                val prevMs = lastAnalysisMs.get()
                                                if (now - prevMs >= 110L && lastAnalysisMs.compareAndSet(prevMs, now)) {
                                                    val detection = documentDetectorService.analyzeCameraFrame(
                                                        imageProxy = imageProxy,
                                                        isFrontCamera = currentUseFront,
                                                        previewWidth = currentPreviewWidth,
                                                        previewHeight = currentPreviewHeight,
                                                        scanMode = currentScanMode
                                                    )
                                                    previewView.post {
                                                        if (!currentIsCapturing) {
                                                            scanViewModel.onFrameAnalyzed(detection, now)
                                                        }
                                                    }
                                                }
                                            }
                                        } finally {
                                            imageProxy.close()
                                        }
                                    }
                                }

                            val groupBuilder = UseCaseGroup.Builder()
                                .addUseCase(preview)
                                .addUseCase(capture)
                                .addUseCase(analysis)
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

            ScannerOverlayCanvas(
                scanMode = uiState.scanMode,
                detectedQuad = uiState.livePreviewQuad,
                qualityState = uiState.detectionQuality,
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

        // Top Controls + Detection Guidance Pill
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
                    modifier = Modifier.testTag("scanner_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Auto-capture toggle chip
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (uiState.autoCaptureEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.White.copy(alpha = 0.16f)
                        },
                        modifier = Modifier
                            .testTag("scanner_auto_toggle_btn")
                            .clickable { scanViewModel.toggleAutoCapture() }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (uiState.autoCaptureEnabled) "Auto" else "Manual",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }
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
                            .clickable { scanViewModel.toggleMultiPageMode() }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Layers,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (uiState.isMultiPageMode) "Multi" else "Single",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (uiState.hasFrontCamera) {
                        IconButton(
                            onClick = { scanViewModel.toggleCameraLens() },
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
                            .clickable { scanViewModel.setScanMode(mode) }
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
                val statusText = when {
                    uiState.isRetakingCurrentPage -> "Retake Page ${uiState.selectedIndex + 1}"
                    uiState.detectionQuality == DetectionQualityState.LOW_LIGHT ->
                        "Low light — tap Flash or Torch"
                    uiState.detectionQuality == DetectionQualityState.BLURRY ->
                        "Hold steady — focusing..."
                    uiState.detectionQuality == DetectionQualityState.STABILIZING ->
                        if (uiState.autoCaptureEnabled) "Document detected — hold steady..." else "Document detected — tap capture"
                    uiState.detectionQuality == DetectionQualityState.LOCKED ->
                        "Capturing document..."
                    uiState.detectionQuality == DetectionQualityState.ALIGNING ->
                        "Align document edges cleanly"
                    else -> "Point at document, or tap shutter anytime"
                }
                val statusColor = when (uiState.detectionQuality) {
                    DetectionQualityState.STABILIZING,
                    DetectionQualityState.LOCKED -> ScanLaserGlow
                    DetectionQualityState.LOW_LIGHT,
                    DetectionQualityState.BLURRY -> Color(0xFFFBBF24)
                    else -> Color.White.copy(alpha = 0.88f)
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor,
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
                                .clickable { scanViewModel.setZoomRatio(zoom) }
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
                // Gallery Import
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("scanner_gallery_btn")
                        .clickable {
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

                // Manual Capture Shutter + Real-Time Auto-Capture Progress Ring
                Box(
                    modifier = Modifier.size(84.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (uiState.autoCaptureEnabled && uiState.stabilityProgress > 0f) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawArc(
                                color = ScanLaserGlow,
                                startAngle = -90f,
                                sweepAngle = 360f * uiState.stabilityProgress,
                                useCenter = false,
                                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .border(3.5.dp, Color.White, CircleShape)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(if (isCapturing) ScanLaserGlow else MaterialTheme.colorScheme.primary)
                            .testTag("scanner_capture_btn")
                            .clickable(enabled = !isCapturing && hasCameraPermission && cameraError == null) {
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

                // Multi-page stack & Next to Editor
                AnimatedVisibility(visible = uiState.pages.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .testTag("scanner_next_editor_btn")
                            .clickable(onClick = onOpenEditor)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        val lastPath = uiState.pages.lastOrNull()?.rawImagePath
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
private fun ScannerOverlayCanvas(
    scanMode: ScanMode,
    detectedQuad: QuadPoints?,
    qualityState: DetectionQualityState,
    focusPoint: Offset?,
    modifier: Modifier = Modifier
) {
    // 8 normalized scalar Animatables (tlX, tlY, trX, trY, brX, brY, blX, blY) for 60fps glide
    val animCoords = remember { List(8) { Animatable(0f) } }
    var hasInitializedAnim by remember { mutableStateOf(false) }

    LaunchedEffect(detectedQuad) {
        if (detectedQuad == null) {
            hasInitializedAnim = false
            return@LaunchedEffect
        }
        val targets = listOf(
            detectedQuad.topLeft.x, detectedQuad.topLeft.y,
            detectedQuad.topRight.x, detectedQuad.topRight.y,
            detectedQuad.bottomRight.x, detectedQuad.bottomRight.y,
            detectedQuad.bottomLeft.x, detectedQuad.bottomLeft.y
        )
        if (!hasInitializedAnim) {
            // Snap on initial appearance so the polygon does not sweep in from (0, 0)
            targets.forEachIndexed { idx, value -> animCoords[idx].snapTo(value) }
            hasInitializedAnim = true
        } else {
            val spec = tween<Float>(durationMillis = 90, easing = LinearOutSlowInEasing)
            coroutineScope {
                targets.forEachIndexed { idx, value ->
                    launch { animCoords[idx].animateTo(value, spec) }
                }
            }
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        if (detectedQuad != null && hasInitializedAnim) {
            val outlineColor = when (qualityState) {
                DetectionQualityState.STABILIZING,
                DetectionQualityState.LOCKED -> ScanLaserGlow
                DetectionQualityState.BLURRY,
                DetectionQualityState.LOW_LIGHT -> Color(0xFFFBBF24)
                else -> Color(0xFF6EE7B7)
            }

            val p0 = Offset(animCoords[0].value * w, animCoords[1].value * h)
            val p1 = Offset(animCoords[2].value * w, animCoords[3].value * h)
            val p2 = Offset(animCoords[4].value * w, animCoords[5].value * h)
            val p3 = Offset(animCoords[6].value * w, animCoords[7].value * h)

            val path = Path().apply {
                moveTo(p0.x, p0.y)
                lineTo(p1.x, p1.y)
                lineTo(p2.x, p2.y)
                lineTo(p3.x, p3.y)
                close()
            }
            drawPath(
                path = path,
                color = outlineColor.copy(alpha = if (qualityState == DetectionQualityState.LOCKED) 0.22f else 0.14f)
            )
            drawPath(
                path = path,
                color = outlineColor,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            listOf(p0, p1, p2, p3).forEach { corner ->
                drawCircle(color = Color.White, radius = 6.dp.toPx(), center = corner)
                drawCircle(color = outlineColor, radius = 4.dp.toPx(), center = corner)
            }
        }

        // Draw subtle mode-specific alignment guide for specialized formats
        if (scanMode == ScanMode.ID_CARD || scanMode == ScanMode.PASSPORT) {
            val boxW = w * 0.82f
            val ratio = if (scanMode == ScanMode.ID_CARD) 1f / 1.586f else 1f / 1.42f
            val boxH = boxW * ratio
            val left = (w - boxW) / 2f
            val top = (h - boxH) / 2f
            drawRoundRect(
                color = Color.White.copy(alpha = 0.45f),
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(14.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx())
            )
        } else if (scanMode == ScanMode.RECEIPT) {
            val boxW = w * 0.62f
            val boxH = h * 0.62f
            val left = (w - boxW) / 2f
            val top = (h - boxH) / 2f
            drawRoundRect(
                color = Color.White.copy(alpha = 0.4f),
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx())
            )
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
                        ?: "Allow camera access to scan documents live, or import photos directly from your Gallery.",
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
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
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
