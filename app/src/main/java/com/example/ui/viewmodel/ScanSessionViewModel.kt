package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.PreferencesRepository
import com.example.data.repository.DocumentRepository
import com.example.domain.model.DocumentDetectionStatus
import com.example.domain.model.DraftScanPage
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfPageSize
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument
import com.example.service.ImageProcessingService
import com.example.service.OcrService
import com.example.service.PdfService
import com.example.service.scanner.DetectionQualityState
import com.example.service.scanner.DocumentStabilityTracker
import com.example.service.scanner.FrameDetectionResult
import com.example.service.scanner.QuadGeometry
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class FlashOption(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On"),
    TORCH("Torch")
}

sealed interface ExportUiState {
    data object Idle : ExportUiState
    data class Exporting(val stepLabel: String) : ExportUiState
    data class Success(val document: ScannedDocument) : ExportUiState
    data class Error(val message: String) : ExportUiState
}

data class ScanSessionUiState(
    val pages: List<DraftScanPage> = emptyList(),
    val selectedIndex: Int = 0,
    val scanMode: ScanMode = ScanMode.DOCUMENT,
    val flashOption: FlashOption = FlashOption.AUTO,
    val zoomRatio: Float = 1f,
    val useFrontCamera: Boolean = false,
    val hasFrontCamera: Boolean = false,
    val autoCaptureEnabled: Boolean = true,
    val isMultiPageMode: Boolean = false,
    val livePreviewQuad: QuadPoints? = null,
    val liveImageQuad: QuadPoints? = null,
    val detectionQuality: DetectionQualityState = DetectionQualityState.NO_DOCUMENT,
    val stabilityProgress: Float = 0f,
    val autoCaptureTrigger: Long = 0L,
    val isCaptureInProgress: Boolean = false,
    val isRetakingCurrentPage: Boolean = false,
    val isCropMode: Boolean = false,
    val isRenderingPreview: Boolean = false,
    val quickOcrText: String = "",
    val isRunningQuickOcr: Boolean = false,
    val quickOcrError: String? = null,
    val exportState: ExportUiState = ExportUiState.Idle,
    val errorMessage: String? = null
) {
    val activePage: DraftScanPage? get() = pages.getOrNull(selectedIndex)
}

class ScanSessionViewModel(
    private val documentRepository: DocumentRepository,
    private val preferencesRepository: PreferencesRepository,
    private val imageProcessingService: ImageProcessingService,
    private val pdfService: PdfService,
    private val ocrService: OcrService
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanSessionUiState())
    val uiState: StateFlow<ScanSessionUiState> = _uiState.asStateFlow()

    private val _editorPreviewBitmap = MutableStateFlow<Bitmap?>(null)
    val editorPreviewBitmap: StateFlow<Bitmap?> = _editorPreviewBitmap.asStateFlow()

    private val _cropSourceBitmap = MutableStateFlow<Bitmap?>(null)
    val cropSourceBitmap: StateFlow<Bitmap?> = _cropSourceBitmap.asStateFlow()

    private val stabilityTracker = DocumentStabilityTracker()
    private var previewJob: Job? = null
    private var cachedRawPath: String? = null
    private var cachedRawBitmap: Bitmap? = null

    fun startSession(mode: ScanMode = ScanMode.DOCUMENT, clearExisting: Boolean = false) {
        stabilityTracker.reset()
        _uiState.update { current ->
            if (clearExisting) {
                ScanSessionUiState(
                    scanMode = mode,
                    hasFrontCamera = current.hasFrontCamera
                )
            } else {
                current.copy(
                    scanMode = mode,
                    isRetakingCurrentPage = false,
                    exportState = ExportUiState.Idle,
                    livePreviewQuad = null,
                    liveImageQuad = null,
                    stabilityProgress = 0f,
                    autoCaptureTrigger = 0L,
                    isCaptureInProgress = false
                )
            }
        }
    }

    fun setScanMode(mode: ScanMode) {
        _uiState.update { it.copy(scanMode = mode) }
    }

    fun setCameraCapabilities(hasFront: Boolean) {
        _uiState.update { it.copy(hasFrontCamera = hasFront) }
    }

    fun toggleCameraLens() {
        if (!_uiState.value.hasFrontCamera) return
        stabilityTracker.reset()
        _uiState.update {
            it.copy(
                useFrontCamera = !it.useFrontCamera,
                livePreviewQuad = null,
                liveImageQuad = null,
                stabilityProgress = 0f,
                autoCaptureTrigger = 0L,
                detectionQuality = DetectionQualityState.NO_DOCUMENT
            )
        }
    }

    fun toggleAutoCapture() {
        stabilityTracker.reset()
        _uiState.update {
            it.copy(
                autoCaptureEnabled = !it.autoCaptureEnabled,
                stabilityProgress = 0f,
                autoCaptureTrigger = 0L
            )
        }
    }

    fun toggleMultiPageMode() {
        _uiState.update { it.copy(isMultiPageMode = !it.isMultiPageMode) }
    }

    fun cycleFlashOption() {
        val next = when (_uiState.value.flashOption) {
            FlashOption.AUTO -> FlashOption.ON
            FlashOption.ON -> FlashOption.TORCH
            FlashOption.TORCH -> FlashOption.OFF
            FlashOption.OFF -> FlashOption.AUTO
        }
        _uiState.update { it.copy(flashOption = next) }
    }

    fun setZoomRatio(ratio: Float) {
        _uiState.update { it.copy(zoomRatio = ratio.coerceIn(1f, 4f)) }
    }

    fun setCaptureInProgress(inProgress: Boolean) {
        _uiState.update { it.copy(isCaptureInProgress = inProgress) }
    }

    fun consumeAutoCaptureTrigger(handledTriggerId: Long) {
        _uiState.update { state ->
            if (state.autoCaptureTrigger == handledTriggerId) {
                state.copy(autoCaptureTrigger = 0L)
            } else {
                state
            }
        }
    }

    fun onFrameAnalyzed(
        result: FrameDetectionResult,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val current = _uiState.value
        if (current.isCaptureInProgress) return

        val update = stabilityTracker.update(
            detectedQuad = result.previewQuad,
            brightness = result.brightness,
            sharpnessVariance = result.sharpnessVariance,
            autoCaptureEnabled = current.autoCaptureEnabled,
            nowMs = nowMs,
            isCaptureInProgress = current.isCaptureInProgress
        )
        _uiState.update { state ->
            val nextImageQuad = when {
                update.smoothedQuad == null -> null
                update.wasOutlierRejected -> state.liveImageQuad
                result.imageQuad == null -> state.liveImageQuad
                state.liveImageQuad == null -> result.imageQuad
                else -> QuadGeometry.lerpQuad(state.liveImageQuad, result.imageQuad, alpha = 0.26f)
            }
            state.copy(
                livePreviewQuad = update.smoothedQuad,
                liveImageQuad = nextImageQuad,
                detectionQuality = update.qualityState,
                stabilityProgress = update.stabilityProgress,
                autoCaptureTrigger = if (update.shouldAutoCapture && state.autoCaptureTrigger == 0L) {
                    nowMs.coerceAtLeast(1L)
                } else {
                    state.autoCaptureTrigger
                }
            )
        }
    }

    fun resetStabilityAfterCapture() {
        stabilityTracker.reset()
        _uiState.update {
            it.copy(
                stabilityProgress = 0f,
                detectionQuality = DetectionQualityState.NO_DOCUMENT,
                autoCaptureTrigger = 0L,
                isCaptureInProgress = false
            )
        }
    }

    fun createTempCaptureFile(): File {
        return File(documentRepository.draftDir, "cap_${UUID.randomUUID()}.jpg")
    }

    fun onPhotoCaptured(
        file: File,
        capturedImageQuadHint: QuadPoints? = _uiState.value.liveImageQuad,
        onComplete: ((isMultiPage: Boolean) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val scanMode = _uiState.value.scanMode
            val decoded = imageProcessingService.decodeFileScaled(file.absolutePath, maxDimension = 1800)

            val cropResult = if (decoded != null) {
                try {
                    imageProcessingService.detectAndAutoCrop(
                        bitmap = decoded,
                        scanMode = scanMode,
                        liveHint = capturedImageQuadHint,
                        maxOutputDimension = 1600
                    )
                } finally {
                    if (!decoded.isRecycled) decoded.recycle()
                }
            } else {
                null
            }

            if (cropResult != null && !cropResult.croppedBitmap.isRecycled) {
                cropResult.croppedBitmap.recycle()
            }

            val resolvedHintOnly = if (cropResult == null) {
                capturedImageQuadHint?.let { hint ->
                    QuadGeometry.orderCorners(
                        listOf(hint.topLeft, hint.topRight, hint.bottomRight, hint.bottomLeft)
                    )?.takeIf { QuadGeometry.validateDocumentQuad(it) }
                }
            } else {
                null
            }

            val finalStatus = when {
                cropResult != null -> cropResult.status
                resolvedHintOnly != null -> DocumentDetectionStatus.AUTO_DETECTED
                else -> DocumentDetectionStatus.DETECTION_FAILED_FALLBACK
            }
            val finalCorners = cropResult?.corners ?: resolvedHintOnly ?: QuadGeometry.defaultInsetCorners()
            val finalConfidence = cropResult?.confidence ?: if (resolvedHintOnly != null) 0.55f else 0f
            val detectionFailed = finalStatus != DocumentDetectionStatus.AUTO_DETECTED

            val draft = DraftScanPage(
                id = UUID.randomUUID().toString(),
                rawImagePath = file.absolutePath,
                previewImagePath = file.absolutePath,
                corners = finalCorners,
                needsManualCrop = detectionFailed,
                detectionStatus = finalStatus,
                detectionConfidence = finalConfidence,
                filter = prefs.defaultScanFilter,
                scanMode = scanMode
            )

            var wasRetake = false
            var isMulti = false
            _uiState.update { state ->
                wasRetake = state.isRetakingCurrentPage
                isMulti = state.isMultiPageMode
                val openManualCropImmediately = detectionFailed && (wasRetake || !isMulti)
                val infoMessage = if (openManualCropImmediately) {
                    "Could not clearly detect paper edges — drag the 4 corners to adjust."
                } else {
                    null
                }
                if (state.isRetakingCurrentPage && state.selectedIndex in state.pages.indices) {
                    val mutable = state.pages.toMutableList()
                    mutable[state.selectedIndex] = draft
                    state.copy(
                        pages = mutable,
                        isRetakingCurrentPage = false,
                        isCropMode = openManualCropImmediately,
                        errorMessage = infoMessage
                    )
                } else {
                    val updated = state.pages + draft
                    state.copy(
                        pages = updated,
                        selectedIndex = updated.lastIndex,
                        isRetakingCurrentPage = false,
                        isCropMode = openManualCropImmediately,
                        errorMessage = infoMessage
                    )
                }
            }
            resetStabilityAfterCapture()
            refreshActivePageBitmaps()
            onComplete?.invoke(!wasRetake && isMulti)
        }
    }

    fun importGalleryUris(uris: List<Uri>, onReady: () -> Unit) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val scanMode = _uiState.value.scanMode
            val newDrafts = mutableListOf<DraftScanPage>()
            uris.forEach { uri ->
                val targetFile = createTempCaptureFile()
                runCatching {
                    imageProcessingService.copyUriToFile(uri, targetFile)
                    val decoded = imageProcessingService.decodeFileScaled(targetFile.absolutePath, 1600)
                    val cropResult = if (decoded != null) {
                        try {
                            imageProcessingService.detectAndAutoCrop(
                                bitmap = decoded,
                                scanMode = scanMode,
                                maxOutputDimension = 1400
                            )
                        } finally {
                            if (!decoded.isRecycled) decoded.recycle()
                        }
                    } else {
                        null
                    }
                    if (cropResult != null && !cropResult.croppedBitmap.isRecycled) {
                        cropResult.croppedBitmap.recycle()
                    }
                    val status = cropResult?.status ?: DocumentDetectionStatus.DETECTION_FAILED_FALLBACK
                    val needsCrop = status != DocumentDetectionStatus.AUTO_DETECTED
                    newDrafts += DraftScanPage(
                        id = UUID.randomUUID().toString(),
                        rawImagePath = targetFile.absolutePath,
                        previewImagePath = targetFile.absolutePath,
                        corners = cropResult?.corners ?: QuadGeometry.defaultInsetCorners(),
                        needsManualCrop = needsCrop,
                        detectionStatus = status,
                        detectionConfidence = cropResult?.confidence ?: 0f,
                        filter = prefs.defaultScanFilter,
                        scanMode = scanMode
                    )
                }
            }

            if (newDrafts.isNotEmpty()) {
                val firstNeedsCrop = newDrafts.first().needsManualCrop
                _uiState.update { state ->
                    val updated = state.pages + newDrafts
                    state.copy(
                        pages = updated,
                        selectedIndex = if (state.pages.isEmpty()) 0 else state.pages.size,
                        isRetakingCurrentPage = false,
                        isCropMode = firstNeedsCrop,
                        errorMessage = if (firstNeedsCrop) {
                            "Could not clearly detect paper edges — drag the 4 corners to adjust."
                        } else null,
                        exportState = ExportUiState.Idle
                    )
                }
                refreshActivePageBitmaps()
                onReady()
            } else {
                _uiState.update { it.copy(errorMessage = "Could not import selected images") }
            }
        }
    }

    fun selectPage(index: Int) {
        if (index !in _uiState.value.pages.indices) return
        val page = _uiState.value.pages[index]
        _uiState.update {
            it.copy(
                selectedIndex = index,
                isCropMode = page.needsManualCrop,
                quickOcrText = "",
                quickOcrError = null
            )
        }
        refreshActivePageBitmaps()
    }

    fun removeCurrentPage() {
        val state = _uiState.value
        if (state.pages.isEmpty()) return
        val removed = state.pages[state.selectedIndex]
        runCatching { File(removed.rawImagePath).delete() }
        val remaining = state.pages.toMutableList().apply { removeAt(state.selectedIndex) }
        val nextIndex = remaining.lastIndex.coerceAtLeast(0).coerceAtMost(state.selectedIndex)
        _uiState.update { it.copy(pages = remaining, selectedIndex = nextIndex, isCropMode = false) }
        refreshActivePageBitmaps()
    }

    fun prepareRetakeCurrentPage() {
        stabilityTracker.reset()
        _uiState.update {
            it.copy(
                isRetakingCurrentPage = true,
                isCropMode = false,
                stabilityProgress = 0f,
                autoCaptureTrigger = 0L,
                isCaptureInProgress = false
            )
        }
    }

    fun ensureCropModeIfNeededOnEditorOpen() {
        val page = _uiState.value.activePage ?: return
        if (page.needsManualCrop && !_uiState.value.isCropMode) {
            _uiState.update {
                it.copy(
                    isCropMode = true,
                    errorMessage = "Could not clearly detect paper edges — drag the 4 corners to adjust."
                )
            }
        }
    }

    fun toggleCropMode(enabled: Boolean) {
        if (!enabled) {
            updateActivePage { it.copy(needsManualCrop = false) }
        }
        _uiState.update { it.copy(isCropMode = enabled) }
        if (!enabled) {
            refreshActivePageBitmaps()
        }
    }

    fun updateActiveCorners(corners: QuadPoints) {
        updateActivePage { it.copy(corners = corners, needsManualCrop = false) }
    }

    fun resetActiveCornersFull() {
        updateActivePage { it.copy(corners = QuadPoints.FULL, needsManualCrop = false) }
    }

    fun autoDetectActiveCorners() {
        val page = _uiState.value.activePage ?: return
        viewModelScope.launch {
            val cached = cachedRawBitmap?.takeIf { cachedRawPath == page.rawImagePath && !it.isRecycled }
            val bmp = cached ?: imageProcessingService.decodeFileScaled(page.rawImagePath, 1600) ?: return@launch
            val shouldRecycle = bmp !== cached
            val cropResult = try {
                imageProcessingService.detectAndAutoCrop(
                    bitmap = bmp,
                    scanMode = page.scanMode,
                    maxOutputDimension = 1400
                )
            } finally {
                if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
            }
            if (!cropResult.croppedBitmap.isRecycled) {
                cropResult.croppedBitmap.recycle()
            }

            if (cropResult.isAutoDetected) {
                updateActivePage {
                    it.copy(
                        corners = cropResult.corners,
                        needsManualCrop = false,
                        detectionStatus = cropResult.status,
                        detectionConfidence = cropResult.confidence
                    )
                }
                _uiState.update { it.copy(errorMessage = null) }
            } else {
                updateActivePage {
                    it.copy(
                        corners = cropResult.corners,
                        needsManualCrop = true,
                        detectionStatus = cropResult.status,
                        detectionConfidence = cropResult.confidence
                    )
                }
                _uiState.update {
                    it.copy(errorMessage = "Edges unclear — reset to safe default corners. Drag handles to adjust.")
                }
            }
        }
    }

    fun consumeError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun rotateRight() {
        updateActivePage { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) }
        refreshActivePageBitmaps()
    }

    fun setFilter(filter: ScanFilter) {
        updateActivePage { it.copy(filter = filter) }
        refreshActivePageBitmaps()
    }

    fun setBrightness(brightness: Float) {
        updateActivePage { it.copy(brightness = brightness.coerceIn(-0.4f, 0.4f)) }
        refreshActivePageBitmaps()
    }

    fun setContrast(contrast: Float) {
        updateActivePage { it.copy(contrast = contrast.coerceIn(0.6f, 1.8f)) }
        refreshActivePageBitmaps()
    }

    fun refreshActivePageBitmaps() {
        val page = _uiState.value.activePage
        if (page == null) {
            _editorPreviewBitmap.value = null
            _cropSourceBitmap.value = null
            cachedRawPath = null
            cachedRawBitmap = null
            return
        }
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            _uiState.update { it.copy(isRenderingPreview = true) }
            val rawBmp = cachedRawBitmap?.takeIf {
                cachedRawPath == page.rawImagePath && !it.isRecycled
            } ?: imageProcessingService.decodeFileScaled(page.rawImagePath, maxDimension = 1300)?.also {
                cachedRawPath = page.rawImagePath
                cachedRawBitmap = it
            }

            _cropSourceBitmap.value = rawBmp
            val rendered = if (rawBmp != null && !rawBmp.isRecycled) {
                imageProcessingService.renderEditedFromBitmap(
                    source = rawBmp,
                    corners = page.corners,
                    rotationDegrees = page.rotationDegrees,
                    filter = page.filter,
                    brightness = page.brightness,
                    contrast = page.contrast
                )
            } else {
                null
            }
            _editorPreviewBitmap.value = rendered
            _uiState.update { it.copy(isRenderingPreview = false) }
        }
    }

    fun runQuickOcrOnCurrentPage(script: OcrScript) {
        val preview = _editorPreviewBitmap.value ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningQuickOcr = true, quickOcrError = null) }
            val result = ocrService.extractTextFromBitmap(preview, script)
            result.onSuccess { text ->
                updateActivePage { it.copy(ocrText = text) }
                _uiState.update {
                    it.copy(
                        isRunningQuickOcr = false,
                        quickOcrText = text,
                        quickOcrError = if (text.isBlank()) "No readable text found on this page." else null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isRunningQuickOcr = false, quickOcrError = err.message ?: "OCR failed")
                }
            }
        }
    }

    fun exportToPdf(
        title: String,
        pageSize: PdfPageSize,
        folderId: Long?,
        runOcr: Boolean,
        ocrScript: OcrScript,
        onExported: (ScannedDocument) -> Unit
    ) {
        val pagesSnapshot = _uiState.value.pages
        if (pagesSnapshot.isEmpty()) return

        viewModelScope.launch {
            _uiState.update { it.copy(exportState = ExportUiState.Exporting("Enhancing ${pagesSnapshot.size} page(s)...")) }
            val renderedBitmaps = mutableListOf<Bitmap>()
            try {
                for (page in pagesSnapshot) {
                    val bmp = imageProcessingService.renderEditedBitmap(
                        rawPath = page.rawImagePath,
                        corners = page.corners,
                        rotationDegrees = page.rotationDegrees,
                        filter = page.filter,
                        brightness = page.brightness,
                        contrast = page.contrast,
                        maxDimension = 1900
                    )
                    if (bmp != null) renderedBitmaps.add(bmp)
                }
                if (renderedBitmaps.isEmpty()) {
                    _uiState.update { it.copy(exportState = ExportUiState.Error("Failed to render scanned pages")) }
                    return@launch
                }

                val extractedText = if (runOcr) {
                    _uiState.update { it.copy(exportState = ExportUiState.Exporting("Running on-device OCR...")) }
                    ocrService.extractTextFromBitmaps(renderedBitmaps, ocrScript).getOrDefault("")
                } else {
                    pagesSnapshot.mapNotNull { it.ocrText.takeIf(String::isNotBlank) }.joinToString("\n\n")
                }

                _uiState.update { it.copy(exportState = ExportUiState.Exporting("Building PDF document...")) }
                val outFile = documentRepository.allocateNewPdfFile(title)
                pdfService.exportBitmapsToPdf(renderedBitmaps, outFile, pageSize)

                val savedDoc = documentRepository.saveExportedDocument(
                    title = title,
                    pdfFile = outFile,
                    firstPageBitmap = renderedBitmaps.firstOrNull(),
                    pageCount = renderedBitmaps.size,
                    folderId = folderId,
                    scanMode = _uiState.value.scanMode,
                    ocrText = extractedText,
                    ocrScript = ocrScript
                )

                pagesSnapshot.forEach { runCatching { File(it.rawImagePath).delete() } }
                _uiState.value = ScanSessionUiState(
                    hasFrontCamera = _uiState.value.hasFrontCamera,
                    exportState = ExportUiState.Success(savedDoc)
                )
                _editorPreviewBitmap.value = null
                _cropSourceBitmap.value = null
                cachedRawPath = null
                cachedRawBitmap = null
                onExported(savedDoc)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(exportState = ExportUiState.Error(e.message ?: "Failed to export PDF"))
                }
            } finally {
                renderedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    fun resetExportState() {
        _uiState.update { it.copy(exportState = ExportUiState.Idle) }
    }

    fun clearSession() {
        stabilityTracker.reset()
        _uiState.value.pages.forEach { runCatching { File(it.rawImagePath).delete() } }
        _uiState.value = ScanSessionUiState(hasFrontCamera = _uiState.value.hasFrontCamera)
        _editorPreviewBitmap.value = null
        _cropSourceBitmap.value = null
        cachedRawPath = null
        cachedRawBitmap = null
    }

    private fun updateActivePage(transform: (DraftScanPage) -> DraftScanPage) {
        _uiState.update { state ->
            val idx = state.selectedIndex
            if (idx !in state.pages.indices) return@update state
            val updated = state.pages.toMutableList()
            updated[idx] = transform(updated[idx])
            state.copy(pages = updated)
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ScanSessionViewModel(
                documentRepository = container.documentRepository,
                preferencesRepository = container.preferencesRepository,
                imageProcessingService = container.imageProcessingService,
                pdfService = container.pdfService,
                ocrService = container.ocrService
            ) as T
        }
    }
}
