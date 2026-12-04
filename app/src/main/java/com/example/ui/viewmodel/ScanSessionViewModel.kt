package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.PreferencesRepository
import com.example.data.repository.DocumentRepository
import com.example.domain.model.CapturePreset
import com.example.domain.model.DetectionSource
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
import com.example.service.scanner.QuadGeometry
import kotlinx.coroutines.CancellationException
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
    val capturePreset: CapturePreset = CapturePreset.STANDARD,
    val flashOption: FlashOption = FlashOption.AUTO,
    val zoomRatio: Float = 1f,
    val useFrontCamera: Boolean = false,
    val hasFrontCamera: Boolean = false,
    val isMultiPageMode: Boolean = false,
    val isProcessingCapture: Boolean = false,
    val processingMessage: String = "Optimizing & detecting document...",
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

    companion object {
        private const val TAG = "ScanSessionViewModel"
    }

    private val _uiState = MutableStateFlow(ScanSessionUiState())
    val uiState: StateFlow<ScanSessionUiState> = _uiState.asStateFlow()

    private val _editorPreviewBitmap = MutableStateFlow<Bitmap?>(null)
    val editorPreviewBitmap: StateFlow<Bitmap?> = _editorPreviewBitmap.asStateFlow()

    private val _cropSourceBitmap = MutableStateFlow<Bitmap?>(null)
    val cropSourceBitmap: StateFlow<Bitmap?> = _cropSourceBitmap.asStateFlow()

    private var previewJob: Job? = null
    private var cachedRawPath: String? = null
    private var cachedRawBitmap: Bitmap? = null

    fun startSession(
        mode: ScanMode = ScanMode.DOCUMENT,
        preset: CapturePreset = CapturePreset.STANDARD,
        clearExisting: Boolean = false
    ) {
        _uiState.update { current ->
            if (clearExisting) {
                ScanSessionUiState(
                    scanMode = mode,
                    capturePreset = preset,
                    hasFrontCamera = current.hasFrontCamera
                )
            } else {
                current.copy(
                    scanMode = mode,
                    capturePreset = preset,
                    isRetakingCurrentPage = false,
                    isProcessingCapture = false,
                    exportState = ExportUiState.Idle
                )
            }
        }
    }

    fun setScanMode(mode: ScanMode) {
        _uiState.update { it.copy(scanMode = mode) }
    }

    fun setCapturePreset(preset: CapturePreset) {
        _uiState.update { it.copy(capturePreset = preset) }
    }

    fun setCameraCapabilities(hasFront: Boolean) {
        _uiState.update { it.copy(hasFrontCamera = hasFront) }
    }

    fun toggleCameraLens() {
        if (!_uiState.value.hasFrontCamera) return
        _uiState.update { it.copy(useFrontCamera = !it.useFrontCamera) }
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

    fun createTempCaptureFile(): File {
        return File(documentRepository.draftDir, "cap_${UUID.randomUUID()}.jpg")
    }

    private fun createTempPreviewFile(): File {
        return File(documentRepository.draftDir, "prev_${UUID.randomUUID()}.jpg")
    }

    private fun deleteDraftFiles(page: DraftScanPage) {
        runCatching { File(page.rawImagePath).delete() }
        if (page.previewImagePath != page.rawImagePath) {
            runCatching { File(page.previewImagePath).delete() }
        }
    }

    fun onPhotoCaptured(
        file: File,
        onComplete: ((isMultiPage: Boolean) -> Unit)? = null
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessingCapture = true,
                    processingMessage = "Optimizing & detecting document...",
                    errorMessage = null
                )
            }
            var wasRetake = false
            var isMulti = false
            try {
                val prefs = preferencesRepository.preferencesFlow.first()
                val scanMode = _uiState.value.scanMode
                val capturePreset = _uiState.value.capturePreset

                // 1. Bake EXIF rotation (0/90/180/270) into the JPEG FIRST so Gemini, warp, and Crop match upright dimensions
                imageProcessingService.normalizeImageFileOrientation(file, maxDimension = 2400)
                val decoded = imageProcessingService.decodeFileScaled(file.absolutePath, maxDimension = 1800)

                if (decoded != null && !decoded.isRecycled) {
                    cachedRawPath = file.absolutePath
                    cachedRawBitmap = decoded
                }

                val outcome = if (decoded != null) {
                    imageProcessingService.detectSmartCornersWithAi(decoded, scanMode)
                } else {
                    com.example.service.SmartDetectionOutcome(
                        corners = QuadGeometry.defaultInsetCorners(),
                        status = DocumentDetectionStatus.DETECTION_FAILED_FALLBACK,
                        confidence = 0f,
                        source = DetectionSource.DEFAULT_INSET_FALLBACK,
                        diagnostic = "Could not decode captured photo"
                    )
                }

                val cleanFilter = when {
                    capturePreset == CapturePreset.SLIDES -> ScanFilter.AUTO_ENHANCE
                    capturePreset == CapturePreset.WHITEBOARD -> ScanFilter.MAGIC_COLOR
                    capturePreset == CapturePreset.BOOK -> ScanFilter.MAGIC_COLOR
                    prefs.defaultScanFilter == ScanFilter.ORIGINAL -> ScanFilter.AUTO_ENHANCE
                    else -> prefs.defaultScanFilter
                }

                // 2. Immediately warp & enhance cropped document preview before opening Scan Editor
                val previewFile = createTempPreviewFile()
                val croppedEnhanced = if (decoded != null && !decoded.isRecycled) {
                    imageProcessingService.renderEditedFromBitmap(
                        source = decoded,
                        corners = outcome.corners,
                        rotationDegrees = 0,
                        filter = cleanFilter,
                        brightness = 0f,
                        contrast = 1.0f,
                        capturePreset = capturePreset
                    ).also { rendered ->
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            java.io.FileOutputStream(previewFile).use { out ->
                                rendered.compress(Bitmap.CompressFormat.JPEG, 90, out)
                            }
                        }
                    }
                } else {
                    null
                }

                // Always keep rawImagePath pointing to the upright uncropped original so Crop can fine-tune later
                val draft = DraftScanPage(
                    id = UUID.randomUUID().toString(),
                    rawImagePath = file.absolutePath,
                    previewImagePath = if (croppedEnhanced != null) previewFile.absolutePath else file.absolutePath,
                    corners = outcome.corners,
                    needsManualCrop = false,
                    detectionStatus = outcome.status,
                    detectionConfidence = outcome.confidence,
                    detectionSource = outcome.source,
                    detectionDiagnostic = outcome.diagnostic,
                    filter = cleanFilter,
                    scanMode = scanMode,
                    capturePreset = capturePreset
                )

                _uiState.update { state ->
                    wasRetake = state.isRetakingCurrentPage
                    isMulti = state.isMultiPageMode
                    if (state.isRetakingCurrentPage && state.selectedIndex in state.pages.indices) {
                        val mutable = state.pages.toMutableList()
                        deleteDraftFiles(mutable[state.selectedIndex])
                        mutable[state.selectedIndex] = draft
                        state.copy(
                            pages = mutable,
                            isRetakingCurrentPage = false,
                            isCropMode = false,
                            errorMessage = null
                        )
                    } else {
                        val updated = state.pages + draft
                        state.copy(
                            pages = updated,
                            selectedIndex = updated.lastIndex,
                            isRetakingCurrentPage = false,
                            isCropMode = false,
                            errorMessage = null
                        )
                    }
                }
                if (croppedEnhanced != null) {
                    _cropSourceBitmap.value = decoded
                    _editorPreviewBitmap.value = croppedEnhanced
                } else {
                    renderActivePageBitmapsSync()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Post-capture AI auto-crop failed safely", e)
                _uiState.update { it.copy(errorMessage = "Could not process photo. Please try again.") }
            } finally {
                _uiState.update { it.copy(isProcessingCapture = false) }
            }
            onComplete?.invoke(!wasRetake && isMulti)
        }
    }

    fun importGalleryUris(uris: List<Uri>, onReady: () -> Unit) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessingCapture = true,
                    processingMessage = "Optimizing & detecting document...",
                    errorMessage = null
                )
            }
            val newDrafts = mutableListOf<DraftScanPage>()
            try {
                val prefs = preferencesRepository.preferencesFlow.first()
                val scanMode = _uiState.value.scanMode
                val capturePreset = _uiState.value.capturePreset
                val cleanFilter = when {
                    capturePreset == CapturePreset.SLIDES -> ScanFilter.AUTO_ENHANCE
                    capturePreset == CapturePreset.WHITEBOARD -> ScanFilter.MAGIC_COLOR
                    capturePreset == CapturePreset.BOOK -> ScanFilter.MAGIC_COLOR
                    prefs.defaultScanFilter == ScanFilter.ORIGINAL -> ScanFilter.AUTO_ENHANCE
                    else -> prefs.defaultScanFilter
                }

                uris.forEach { uri ->
                    val targetFile = createTempCaptureFile()
                    runCatching {
                        imageProcessingService.copyUriToFile(uri, targetFile)
                        val decoded = imageProcessingService.decodeFileScaled(targetFile.absolutePath, 1600)
                        val outcome = if (decoded != null) {
                            imageProcessingService.detectSmartCornersWithAi(decoded, scanMode)
                        } else {
                            com.example.service.SmartDetectionOutcome(
                                corners = QuadGeometry.defaultInsetCorners(),
                                status = DocumentDetectionStatus.DETECTION_FAILED_FALLBACK,
                                confidence = 0f,
                                source = DetectionSource.DEFAULT_INSET_FALLBACK,
                                diagnostic = "Could not decode selected photo"
                            )
                        }

                        val previewFile = createTempPreviewFile()
                        var previewReady = false
                        if (decoded != null && !decoded.isRecycled) {
                            val rendered = imageProcessingService.renderEditedFromBitmap(
                                source = decoded,
                                corners = outcome.corners,
                                rotationDegrees = 0,
                                filter = cleanFilter,
                                brightness = 0f,
                                contrast = 1.0f,
                                capturePreset = capturePreset
                            )
                            try {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    java.io.FileOutputStream(previewFile).use { out ->
                                        rendered.compress(Bitmap.CompressFormat.JPEG, 90, out)
                                    }
                                }
                                previewReady = true
                            } finally {
                                if (!rendered.isRecycled) rendered.recycle()
                            }
                            if (!decoded.isRecycled) decoded.recycle()
                        }

                        // rawImagePath keeps the upright uncropped original image for manual Crop re-editing
                        newDrafts += DraftScanPage(
                            id = UUID.randomUUID().toString(),
                            rawImagePath = targetFile.absolutePath,
                            previewImagePath = if (previewReady) previewFile.absolutePath else targetFile.absolutePath,
                            corners = outcome.corners,
                            needsManualCrop = false,
                            detectionStatus = outcome.status,
                            detectionConfidence = outcome.confidence,
                            detectionSource = outcome.source,
                            detectionDiagnostic = outcome.diagnostic,
                            filter = cleanFilter,
                            scanMode = scanMode,
                            capturePreset = capturePreset
                        )
                    }.onFailure { err ->
                        Log.w(TAG, "Skipping unreadable gallery image: $uri", err)
                    }
                }

                if (newDrafts.isNotEmpty()) {
                    _uiState.update { state ->
                        val updated = state.pages + newDrafts
                        state.copy(
                            pages = updated,
                            selectedIndex = if (state.pages.isEmpty()) 0 else state.pages.size,
                            isRetakingCurrentPage = false,
                            isCropMode = false,
                            errorMessage = null,
                            exportState = ExportUiState.Idle
                        )
                    }
                    renderActivePageBitmapsSync()
                } else {
                    _uiState.update { it.copy(errorMessage = "Could not import selected images") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gallery AI auto-crop failed safely", e)
                _uiState.update { it.copy(errorMessage = "Could not import selected images") }
            } finally {
                _uiState.update { it.copy(isProcessingCapture = false) }
            }

            if (newDrafts.isNotEmpty()) {
                onReady()
            }
        }
    }

    /**
     * Opens an already-composed bitmap (e.g., ID Card Front+Back A4 sheet, ID Photo, or Restored Image)
     * directly inside ScanEditorScreen as a clean, full-frame draft page ready for PDF export.
     */
    fun openPreparedBitmapInEditor(
        bitmap: Bitmap,
        mode: ScanMode = ScanMode.DOCUMENT,
        diagnosticLabel: String = "Prepared page ready for PDF export",
        onReady: () -> Unit
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessingCapture = true,
                    processingMessage = "Preparing Scan Editor...",
                    errorMessage = null
                )
            }
            try {
                val targetFile = createTempCaptureFile()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    java.io.FileOutputStream(targetFile).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
                    }
                }
                val draft = DraftScanPage(
                    id = UUID.randomUUID().toString(),
                    rawImagePath = targetFile.absolutePath,
                    previewImagePath = targetFile.absolutePath,
                    corners = QuadPoints.FULL,
                    needsManualCrop = false,
                    detectionStatus = DocumentDetectionStatus.AUTO_DETECTED,
                    detectionConfidence = 1.0f,
                    detectionSource = DetectionSource.GEMINI_AI,
                    detectionDiagnostic = diagnosticLabel,
                    filter = ScanFilter.ORIGINAL,
                    scanMode = mode,
                    capturePreset = CapturePreset.STANDARD
                )
                cachedRawPath = targetFile.absolutePath
                cachedRawBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                _uiState.value = ScanSessionUiState(
                    pages = listOf(draft),
                    selectedIndex = 0,
                    scanMode = mode,
                    capturePreset = CapturePreset.STANDARD,
                    hasFrontCamera = _uiState.value.hasFrontCamera
                )
                renderActivePageBitmapsSync()
                onReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed opening prepared bitmap in editor", e)
                _uiState.update { it.copy(errorMessage = "Unable to open prepared page") }
            } finally {
                _uiState.update { it.copy(isProcessingCapture = false) }
            }
        }
    }

    fun selectPage(index: Int) {
        if (index !in _uiState.value.pages.indices) return
        _uiState.update {
            it.copy(
                selectedIndex = index,
                isCropMode = false,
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
        deleteDraftFiles(removed)
        val remaining = state.pages.toMutableList().apply { removeAt(state.selectedIndex) }
        val nextIndex = remaining.lastIndex.coerceAtLeast(0).coerceAtMost(state.selectedIndex)
        _uiState.update { it.copy(pages = remaining, selectedIndex = nextIndex, isCropMode = false) }
        refreshActivePageBitmaps()
    }

    fun prepareRetakeCurrentPage() {
        _uiState.update {
            it.copy(
                isRetakingCurrentPage = true,
                isCropMode = false,
                isProcessingCapture = false
            )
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
            _uiState.update {
                it.copy(
                    isProcessingCapture = true,
                    processingMessage = "Detecting document edges..."
                )
            }
            try {
                val cached = cachedRawBitmap?.takeIf { cachedRawPath == page.rawImagePath && !it.isRecycled }
                val bmp = cached ?: imageProcessingService.decodeFileScaled(page.rawImagePath, 1600) ?: return@launch
                val shouldRecycle = bmp !== cached
                val outcome = try {
                    imageProcessingService.detectSmartCornersWithAi(bmp, page.scanMode)
                } finally {
                    if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
                }

                updateActivePage {
                    it.copy(
                        corners = outcome.corners,
                        needsManualCrop = false,
                        detectionStatus = outcome.status,
                        detectionConfidence = outcome.confidence,
                        detectionSource = outcome.source,
                        detectionDiagnostic = outcome.diagnostic
                    )
                }
                _uiState.update { it.copy(errorMessage = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Re-detect edges failed safely", e)
            } finally {
                _uiState.update { it.copy(isProcessingCapture = false) }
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
        if (_uiState.value.activePage == null) {
            _editorPreviewBitmap.value = null
            _cropSourceBitmap.value = null
            cachedRawPath = null
            cachedRawBitmap = null
            return
        }
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            renderActivePageBitmapsSync()
        }
    }

    private suspend fun renderActivePageBitmapsSync() {
        val page = _uiState.value.activePage
        if (page == null) {
            _editorPreviewBitmap.value = null
            _cropSourceBitmap.value = null
            cachedRawPath = null
            cachedRawBitmap = null
            return
        }
        _uiState.update { it.copy(isRenderingPreview = true) }
        try {
            val rawBmp = cachedRawBitmap?.takeIf {
                cachedRawPath == page.rawImagePath && !it.isRecycled
            } ?: imageProcessingService.decodeFileScaled(page.rawImagePath, maxDimension = 1400)?.also {
                cachedRawPath = page.rawImagePath
                cachedRawBitmap = it
            }

            // cropSourceBitmap always holds the uncropped original photo for Crop re-editing
            _cropSourceBitmap.value = rawBmp
            val rendered = if (rawBmp != null && !rawBmp.isRecycled) {
                imageProcessingService.renderEditedFromBitmap(
                    source = rawBmp,
                    corners = page.corners,
                    rotationDegrees = page.rotationDegrees,
                    filter = page.filter,
                    brightness = page.brightness,
                    contrast = page.contrast,
                    capturePreset = page.capturePreset
                )
            } else {
                null
            }
            _editorPreviewBitmap.value = rendered
        } finally {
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
                        maxDimension = 1900,
                        capturePreset = page.capturePreset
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

                pagesSnapshot.forEach { deleteDraftFiles(it) }
                _uiState.value = ScanSessionUiState(
                    hasFrontCamera = _uiState.value.hasFrontCamera,
                    exportState = ExportUiState.Success(savedDoc)
                )
                _editorPreviewBitmap.value = null
                _cropSourceBitmap.value = null
                cachedRawPath = null
                cachedRawBitmap = null
                onExported(savedDoc)
            } catch (e: CancellationException) {
                throw e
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
        _uiState.value.pages.forEach { deleteDraftFiles(it) }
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
