package com.example.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.repository.DocumentRepository
import com.example.domain.model.IdPhotoAspect
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfCompressionLevel
import com.example.domain.model.PdfPageSize
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument
import com.example.service.ExportedImageResult
import com.example.service.ImageCleanToolKind
import com.example.service.ImageProcessingService
import com.example.service.NormalizedBrushStroke
import com.example.service.OcrService
import com.example.service.OfficeExportService
import com.example.service.PdfCompressionReport
import com.example.service.PdfService
import com.example.service.PdfToolkitService
import com.example.service.ai.GeminiToolkitService
import com.example.service.ai.OfficeExportFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class SmartTextMode(val title: String, val subtitle: String) {
    OCR("Extract Text (OCR)", "Recognize clean text across 5 scripts"),
    FORMULA("Formula", "Extract & format math & science equations"),
    TRANSLATE("Photo Translation", "Recognize & translate document text")
}

data class SmartTextToolState(
    val mode: SmartTextMode = SmartTextMode.OCR,
    val selectedScript: OcrScript = OcrScript.LATIN,
    val targetLanguage: String = "Spanish",
    val sourceUri: Uri? = null,
    val previewBitmap: Bitmap? = null,
    val isLoading: Boolean = false,
    val resultText: String = "",
    val secondaryText: String = "",
    val detectedLanguage: String = "",
    val engineLabel: String = "",
    val errorMessage: String? = null
)

data class IdCardMakerState(
    val frontBitmap: Bitmap? = null,
    val backBitmap: Bitmap? = null,
    val composedA4Bitmap: Bitmap? = null,
    val isBusy: Boolean = false,
    val statusText: String = "",
    val errorMessage: String? = null
)

data class IdPhotoMakerState(
    val sourceBitmap: Bitmap? = null,
    val processedBitmap: Bitmap? = null,
    val aspect: IdPhotoAspect = IdPhotoAspect.PASSPORT_35X45,
    val cleanBackground: Boolean = true,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

enum class ConvertToolKind(val title: String, val isOffice: Boolean) {
    PDF_TO_IMAGES("PDF to Images", false),
    PDF_TO_LONG_IMAGE("PDF to Long Image", false),
    TO_WORD("PDF / Scan to Word", true),
    TO_EXCEL("PDF / Scan to Excel", true),
    TO_PPT("PDF / Scan to PPT", true)
}

data class ConvertToolState(
    val kind: ConvertToolKind = ConvertToolKind.PDF_TO_IMAGES,
    val selectedPdfFile: File? = null,
    val selectedPdfTitle: String = "",
    val isBusy: Boolean = false,
    val progressLabel: String = "",
    val exportedImages: List<ExportedImageResult> = emptyList(),
    val exportedOfficeFile: File? = null,
    val officeFormat: OfficeExportFormat? = null,
    val engineUsed: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

data class PdfSignState(
    val pdfFile: File? = null,
    val pdfTitle: String = "",
    val pageCount: Int = 0,
    val currentPageIndex: Int = 0,
    val pagePreviewBitmap: Bitmap? = null,
    val signatureBitmap: Bitmap? = null,
    val sigNormX: Float = 0.72f,
    val sigNormY: Float = 0.78f,
    val sigNormWidth: Float = 0.34f,
    val isBusy: Boolean = false,
    val savedDocument: ScannedDocument? = null,
    val errorMessage: String? = null
)

data class PdfWatermarkState(
    val pdfFile: File? = null,
    val pdfTitle: String = "",
    val pageCount: Int = 0,
    val previewBitmap: Bitmap? = null,
    val watermarkText: String = "CONFIDENTIAL",
    val opacity: Float = 0.28f,
    val angleDegrees: Float = -35f,
    val fontScale: Float = 1.0f,
    val colorArgb: Int = Color.rgb(30, 64, 175),
    val isBusy: Boolean = false,
    val savedDocument: ScannedDocument? = null,
    val errorMessage: String? = null
)

data class ImageCleanState(
    val kind: ImageCleanToolKind = ImageCleanToolKind.SMART_ERASE,
    val originalBitmap: Bitmap? = null,
    val editedBitmap: Bitmap? = null,
    val strokes: List<NormalizedBrushStroke> = emptyList(),
    val brushSizeFraction: Float = 0.036f,
    val restoreStrength: Float = 0.75f,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

enum class PdfOrganizerKind(val title: String) {
    MERGE("Merge PDFs"),
    EXTRACT_PAGES("Extract PDF Pages"),
    REORDER_PAGES("Reorder PDF Pages")
}

data class MergeSourceItem(
    val id: String,
    val title: String,
    val file: File,
    val pageCount: Int
)

data class PageThumbnailItem(
    val originalZeroIndex: Int,
    val thumbnail: Bitmap
)

data class PdfOrganizerState(
    val kind: PdfOrganizerKind = PdfOrganizerKind.MERGE,
    val mergeItems: List<MergeSourceItem> = emptyList(),
    val sourcePdfFile: File? = null,
    val sourcePdfTitle: String = "",
    val pageItems: List<PageThumbnailItem> = emptyList(),
    val selectedExtractIndices: Set<Int> = emptySet(),
    val isBusy: Boolean = false,
    val savedDocument: ScannedDocument? = null,
    val errorMessage: String? = null
)

enum class PdfSecurityKind(val title: String) {
    LOCK_PASSWORD("Lock PDF with Password"),
    COMPRESS("Compress PDF")
}

data class PdfSecurityCompressState(
    val kind: PdfSecurityKind = PdfSecurityKind.LOCK_PASSWORD,
    val sourcePdfFile: File? = null,
    val sourcePdfTitle: String = "",
    val sourceSizeBytes: Long = 0L,
    val compressionLevel: PdfCompressionLevel = PdfCompressionLevel.MEDIUM,
    val isBusy: Boolean = false,
    val lockedOutputFile: File? = null,
    val compressionReport: PdfCompressionReport? = null,
    val savedDocument: ScannedDocument? = null,
    val errorMessage: String? = null
)

class ToolsWorkflowViewModel(
    private val appContext: Context,
    private val documentRepository: DocumentRepository,
    private val imageProcessingService: ImageProcessingService,
    private val pdfService: PdfService,
    private val ocrService: OcrService,
    private val geminiToolkitService: GeminiToolkitService,
    private val officeExportService: OfficeExportService,
    private val pdfToolkitService: PdfToolkitService
) : ViewModel() {

    private val _smartText = MutableStateFlow(SmartTextToolState())
    val smartText: StateFlow<SmartTextToolState> = _smartText.asStateFlow()

    private val _idCard = MutableStateFlow(IdCardMakerState())
    val idCard: StateFlow<IdCardMakerState> = _idCard.asStateFlow()

    private val _idPhoto = MutableStateFlow(IdPhotoMakerState())
    val idPhoto: StateFlow<IdPhotoMakerState> = _idPhoto.asStateFlow()

    private val _convert = MutableStateFlow(ConvertToolState())
    val convert: StateFlow<ConvertToolState> = _convert.asStateFlow()

    private val _sign = MutableStateFlow(PdfSignState())
    val sign: StateFlow<PdfSignState> = _sign.asStateFlow()

    private val _watermark = MutableStateFlow(PdfWatermarkState())
    val watermark: StateFlow<PdfWatermarkState> = _watermark.asStateFlow()

    private val _imageClean = MutableStateFlow(ImageCleanState())
    val imageClean: StateFlow<ImageCleanState> = _imageClean.asStateFlow()

    private val _organizer = MutableStateFlow(PdfOrganizerState())
    val organizer: StateFlow<PdfOrganizerState> = _organizer.asStateFlow()

    private val _security = MutableStateFlow(PdfSecurityCompressState())
    val security: StateFlow<PdfSecurityCompressState> = _security.asStateFlow()

    fun createCameraCaptureUri(): Pair<Uri, File> {
        val file = File(documentRepository.draftDir, "tool_cap_${UUID.randomUUID()}.jpg")
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        return uri to file
    }

    // region Smart Text (OCR, Formula, Photo Translation)
    fun initSmartTextMode(mode: SmartTextMode) {
        _smartText.update {
            if (it.mode == mode) it else it.copy(mode = mode, errorMessage = null)
        }
        val uri = _smartText.value.sourceUri
        if (uri != null && _smartText.value.previewBitmap != null) {
            processSmartTextUri(uri)
        }
    }

    fun setSmartTextScript(script: OcrScript) {
        _smartText.update { it.copy(selectedScript = script) }
        _smartText.value.sourceUri?.let { processSmartTextUri(it) }
    }

    fun setTranslationLanguage(language: String) {
        _smartText.update { it.copy(targetLanguage = language) }
        if (_smartText.value.mode == SmartTextMode.TRANSLATE) {
            _smartText.value.sourceUri?.let { processSmartTextUri(it) }
        }
    }

    fun processSmartTextUri(uri: Uri) {
        viewModelScope.launch {
            val stateSnapshot = _smartText.value
            _smartText.update {
                it.copy(isLoading = true, sourceUri = uri, errorMessage = null)
            }
            val bmp = imageProcessingService.decodeUriOriented(uri, maxDimension = 1800)
            if (bmp == null) {
                _smartText.update {
                    it.copy(isLoading = false, errorMessage = "Unable to decode the selected image.")
                }
                return@launch
            }
            _smartText.update { it.copy(previewBitmap = bmp) }

            val result = when (stateSnapshot.mode) {
                SmartTextMode.OCR -> ocrService.extractTextFromBitmap(bmp, stateSnapshot.selectedScript).map { txt ->
                    com.example.service.ai.SmartTextExtractionResult(
                        text = txt,
                        engineLabel = "On-Device ML Kit OCR",
                        isAiPowered = false
                    )
                }
                SmartTextMode.FORMULA -> geminiToolkitService.extractFormula(bmp, stateSnapshot.selectedScript)
                SmartTextMode.TRANSLATE -> geminiToolkitService.translatePhotoText(
                    bitmap = bmp,
                    targetLanguage = stateSnapshot.targetLanguage,
                    script = stateSnapshot.selectedScript
                )
            }

            result.onSuccess { res ->
                _smartText.update {
                    it.copy(
                        isLoading = false,
                        resultText = res.text,
                        secondaryText = res.secondaryText,
                        detectedLanguage = res.detectedLanguage,
                        engineLabel = res.engineLabel,
                        errorMessage = if (res.text.isBlank()) "No readable content detected." else null
                    )
                }
            }.onFailure { err ->
                _smartText.update {
                    it.copy(isLoading = false, errorMessage = err.message ?: "Processing failed")
                }
            }
        }
    }

    fun processSmartTextPdf(pdfFile: File) {
        viewModelScope.launch {
            _smartText.update { it.copy(isLoading = true, errorMessage = null, previewBitmap = null) }
            val result = ocrService.extractTextFromPdf(pdfFile, _smartText.value.selectedScript)
            result.onSuccess { txt ->
                val formatted = if (_smartText.value.mode == SmartTextMode.FORMULA) {
                    GeminiToolkitService.formatOfflineFormulaText(txt)
                } else txt
                _smartText.update {
                    it.copy(
                        isLoading = false,
                        resultText = formatted,
                        secondaryText = "",
                        engineLabel = "On-Device PDF OCR",
                        errorMessage = if (formatted.isBlank()) "No readable text found in PDF." else null
                    )
                }
            }.onFailure { err ->
                _smartText.update {
                    it.copy(isLoading = false, errorMessage = err.message ?: "PDF OCR failed")
                }
            }
        }
    }

    fun exportSmartTextTxt() {
        val st = _smartText.value
        val content = st.resultText.ifBlank { st.secondaryText }
        if (content.isNotBlank()) {
            pdfService.shareOcrTextFile("ScanPro_${st.mode.name}", content)
        }
    }
    // endregion

    // region ID Cards (Front & Back A4 Composer)
    fun resetIdCardSession() {
        _idCard.value = IdCardMakerState()
    }

    fun setIdCardSideUri(isFront: Boolean, uri: Uri) {
        viewModelScope.launch {
            _idCard.update { it.copy(isBusy = true, statusText = "Detecting card borders...", errorMessage = null) }
            try {
                val upright = imageProcessingService.decodeUriOriented(uri, maxDimension = 1800)
                    ?: error("Could not load selected image")
                val corners = imageProcessingService.detectSmartCornersWithAi(upright, ScanMode.ID_CARD).corners
                val cropped = imageProcessingService.warpPerspective(upright, corners, maxOutputDimension = 1200)
                if (cropped !== upright && !upright.isRecycled) upright.recycle()

                val cur = _idCard.value
                val nextFront = if (isFront) cropped else cur.frontBitmap
                val nextBack = if (!isFront) cropped else cur.backBitmap
                val composed = if (nextFront != null) {
                    imageProcessingService.arrangeIdCardFrontBackA4(nextFront, nextBack)
                } else null

                _idCard.update {
                    it.copy(
                        frontBitmap = nextFront,
                        backBitmap = nextBack,
                        composedA4Bitmap = composed,
                        isBusy = false,
                        statusText = ""
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _idCard.update { it.copy(isBusy = false, errorMessage = e.message ?: "Failed to process card") }
            }
        }
    }

    fun saveIdCardA4Directly(
        title: String,
        onSaved: (ScannedDocument) -> Unit
    ) {
        val a4 = _idCard.value.composedA4Bitmap ?: return
        viewModelScope.launch {
            _idCard.update { it.copy(isBusy = true, statusText = "Generating A4 PDF...", errorMessage = null) }
            try {
                val outFile = documentRepository.allocateNewPdfFile(title)
                pdfService.exportBitmapsToPdf(listOf(a4), outFile, PdfPageSize.A4)
                val saved = documentRepository.saveExportedDocument(
                    title = title.ifBlank { "ID Card Copy" },
                    pdfFile = outFile,
                    firstPageBitmap = a4,
                    pageCount = 1,
                    folderId = null,
                    scanMode = ScanMode.ID_CARD,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                _idCard.update { it.copy(isBusy = false, statusText = "Saved to Files vault") }
                onSaved(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _idCard.update { it.copy(isBusy = false, errorMessage = e.message ?: "Failed saving PDF") }
            }
        }
    }
    // endregion

    // region ID Photo Maker
    fun setIdPhotoUri(uri: Uri) {
        viewModelScope.launch {
            _idPhoto.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val raw = imageProcessingService.decodeUriOriented(uri, maxDimension = 1800)
            if (raw == null) {
                _idPhoto.update { it.copy(isBusy = false, errorMessage = "Unable to decode portrait photo") }
                return@launch
            }
            val cur = _idPhoto.value
            val processed = imageProcessingService.cropPortraitForIdPhoto(raw, cur.aspect, cur.cleanBackground)
            _idPhoto.update {
                it.copy(sourceBitmap = raw, processedBitmap = processed, isBusy = false)
            }
        }
    }

    fun updateIdPhotoOptions(aspect: IdPhotoAspect, cleanBackground: Boolean) {
        val raw = _idPhoto.value.sourceBitmap
        _idPhoto.update { it.copy(aspect = aspect, cleanBackground = cleanBackground, statusMessage = null) }
        if (raw != null && !raw.isRecycled) {
            viewModelScope.launch {
                _idPhoto.update { it.copy(isBusy = true) }
                val processed = imageProcessingService.cropPortraitForIdPhoto(raw, aspect, cleanBackground)
                _idPhoto.update { it.copy(processedBitmap = processed, isBusy = false) }
            }
        }
    }

    fun saveIdPhotoToGallery(shareAfter: Boolean = false) {
        val bmp = _idPhoto.value.processedBitmap ?: return
        viewModelScope.launch {
            _idPhoto.update { it.copy(isBusy = true, statusMessage = null) }
            val file = imageProcessingService.saveBitmapToEditedFile(bmp, "ID_Photo")
            imageProcessingService.saveBitmapToGallery(bmp, "ID_Photo_${_idPhoto.value.aspect.widthMm}x${_idPhoto.value.aspect.heightMm}")
            _idPhoto.update {
                it.copy(isBusy = false, statusMessage = "Saved to Pictures/ScanPro")
            }
            if (shareAfter) {
                pdfToolkitService.shareImageFiles(listOf(file), "ID Photo")
            }
        }
    }
    // endregion

    // region Convert (PDF to Images / Long Image / Word / Excel / PPT)
    fun initConvertTool(kind: ConvertToolKind) {
        _convert.value = ConvertToolState(kind = kind)
    }

    fun selectConvertPdfFromDoc(doc: ScannedDocument) {
        _convert.update {
            it.copy(
                selectedPdfFile = File(doc.pdfPath),
                selectedPdfTitle = doc.title,
                exportedImages = emptyList(),
                exportedOfficeFile = null,
                statusMessage = null,
                errorMessage = null
            )
        }
    }

    fun selectConvertPdfFromUri(uri: Uri) {
        viewModelScope.launch {
            val imported = copyUriToTempPdf(uri, "convert_src")
            if (imported == null) {
                _convert.update { it.copy(errorMessage = "Could not open selected PDF") }
                return@launch
            }
            val (file, title) = imported
            _convert.update {
                it.copy(
                    selectedPdfFile = file,
                    selectedPdfTitle = title,
                    exportedImages = emptyList(),
                    exportedOfficeFile = null,
                    statusMessage = null,
                    errorMessage = null
                )
            }
        }
    }

    fun runPdfConversion() {
        val state = _convert.value
        val pdf = state.selectedPdfFile ?: return
        viewModelScope.launch {
            _convert.update { it.copy(isBusy = true, progressLabel = "Processing ${state.selectedPdfTitle}...", errorMessage = null, statusMessage = null) }
            when (state.kind) {
                ConvertToolKind.PDF_TO_IMAGES -> {
                    val res = pdfToolkitService.exportPdfToImages(pdf, state.selectedPdfTitle, saveToGallery = true)
                    res.onSuccess { items ->
                        _convert.update {
                            it.copy(
                                isBusy = false,
                                exportedImages = items,
                                statusMessage = "${items.size} image(s) saved to Pictures/ScanPro"
                            )
                        }
                    }.onFailure { err ->
                        _convert.update { it.copy(isBusy = false, errorMessage = err.message ?: "Conversion failed") }
                    }
                }
                ConvertToolKind.PDF_TO_LONG_IMAGE -> {
                    val res = pdfToolkitService.exportPdfToLongImage(pdf, state.selectedPdfTitle, saveToGallery = true)
                    res.onSuccess { item ->
                        _convert.update {
                            it.copy(
                                isBusy = false,
                                exportedImages = listOf(item),
                                statusMessage = "Long image (${item.width}x${item.height}px) saved to Pictures/ScanPro"
                            )
                        }
                    }.onFailure { err ->
                        _convert.update { it.copy(isBusy = false, errorMessage = err.message ?: "Long image conversion failed") }
                    }
                }
                ConvertToolKind.TO_WORD, ConvertToolKind.TO_EXCEL, ConvertToolKind.TO_PPT -> {
                    val format = when (state.kind) {
                        ConvertToolKind.TO_WORD -> OfficeExportFormat.WORD
                        ConvertToolKind.TO_EXCEL -> OfficeExportFormat.EXCEL
                        ConvertToolKind.TO_PPT -> OfficeExportFormat.PPT
                        else -> OfficeExportFormat.WORD
                    }
                    _convert.update { it.copy(progressLabel = "Extracting text & structure...") }
                    val ocrText = ocrService.extractTextFromPdf(pdf).getOrDefault("")
                    val firstBmp = pdfService.renderPdfPageBitmap(pdf, 0, maxWidth = 1200)
                    try {
                        val structured = geminiToolkitService.buildStructuredOfficeContent(
                            title = state.selectedPdfTitle.ifBlank { "ScanPro Export" },
                            sampleBitmap = firstBmp,
                            fallbackText = ocrText,
                            format = format
                        )
                        _convert.update { it.copy(progressLabel = "Building ${format.label}...") }
                        val exportRes = officeExportService.exportToOfficeFile(
                            content = structured,
                            format = format,
                            baseName = state.selectedPdfTitle
                        )
                        exportRes.onSuccess { file ->
                            _convert.update {
                                it.copy(
                                    isBusy = false,
                                    exportedOfficeFile = file,
                                    officeFormat = format,
                                    engineUsed = structured.engineLabel,
                                    statusMessage = "${file.name} saved to Downloads/ScanPro"
                                )
                            }
                        }.onFailure { err ->
                            _convert.update { it.copy(isBusy = false, errorMessage = err.message ?: "Export failed") }
                        }
                    } finally {
                        firstBmp?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
            }
        }
    }

    fun convertImageDirectlyToOffice(imageUri: Uri) {
        val kind = _convert.value.kind
        val format = when (kind) {
            ConvertToolKind.TO_WORD -> OfficeExportFormat.WORD
            ConvertToolKind.TO_EXCEL -> OfficeExportFormat.EXCEL
            ConvertToolKind.TO_PPT -> OfficeExportFormat.PPT
            else -> return
        }
        viewModelScope.launch {
            _convert.update { it.copy(isBusy = true, progressLabel = "Reading image for ${format.label}...", errorMessage = null) }
            val bmp = imageProcessingService.decodeUriOriented(imageUri, maxDimension = 1600)
            if (bmp == null) {
                _convert.update { it.copy(isBusy = false, errorMessage = "Unable to decode selected image") }
                return@launch
            }
            try {
                val ocrText = ocrService.extractTextFromBitmap(bmp).getOrDefault("")
                val structured = geminiToolkitService.buildStructuredOfficeContent(
                    title = "ScanPro_${format.name}",
                    sampleBitmap = bmp,
                    fallbackText = ocrText,
                    format = format
                )
                val exportRes = officeExportService.exportToOfficeFile(structured, format, "ScanPro_Image")
                exportRes.onSuccess { file ->
                    _convert.update {
                        it.copy(
                            isBusy = false,
                            exportedOfficeFile = file,
                            officeFormat = format,
                            engineUsed = structured.engineLabel,
                            statusMessage = "${file.name} saved to Downloads/ScanPro"
                        )
                    }
                }.onFailure { err ->
                    _convert.update { it.copy(isBusy = false, errorMessage = err.message ?: "Export failed") }
                }
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    fun shareConvertedImages() {
        pdfToolkitService.shareImageFiles(_convert.value.exportedImages.map { it.file }, _convert.value.selectedPdfTitle)
    }

    fun shareConvertedOfficeFile() {
        val f = _convert.value.exportedOfficeFile ?: return
        val fmt = _convert.value.officeFormat ?: return
        officeExportService.shareOfficeFile(f, fmt)
    }

    fun openConvertedOfficeFile(): Boolean {
        val f = _convert.value.exportedOfficeFile ?: return false
        val fmt = _convert.value.officeFormat ?: return false
        return officeExportService.openOfficeFile(f, fmt)
    }
    // endregion

    // region Sign PDF
    fun resetSignState() {
        _sign.value = PdfSignState()
    }

    fun loadPdfForSign(file: File, title: String) {
        viewModelScope.launch {
            _sign.update { it.copy(isBusy = true, errorMessage = null, savedDocument = null) }
            val count = pdfService.getPdfPageCount(file)
            if (count <= 0) {
                _sign.update { it.copy(isBusy = false, errorMessage = "Invalid or password-locked PDF") }
                return@launch
            }
            val pageBmp = pdfService.renderPdfPageBitmap(file, 0, maxWidth = 1100)
            _sign.update {
                it.copy(
                    pdfFile = file,
                    pdfTitle = title,
                    pageCount = count,
                    currentPageIndex = 0,
                    pagePreviewBitmap = pageBmp,
                    isBusy = false
                )
            }
        }
    }

    fun loadPdfUriForSign(uri: Uri) {
        viewModelScope.launch {
            val pair = copyUriToTempPdf(uri, "sign_src")
            if (pair == null) {
                _sign.update { it.copy(errorMessage = "Could not open PDF") }
            } else {
                loadPdfForSign(pair.first, pair.second)
            }
        }
    }

    fun selectSignPage(index: Int) {
        val file = _sign.value.pdfFile ?: return
        if (index !in 0 until _sign.value.pageCount) return
        viewModelScope.launch {
            _sign.update { it.copy(isBusy = true, currentPageIndex = index) }
            val bmp = pdfService.renderPdfPageBitmap(file, index, maxWidth = 1100)
            _sign.update { it.copy(pagePreviewBitmap = bmp, isBusy = false) }
        }
    }

    fun setSignatureBitmap(bmp: Bitmap?) {
        _sign.update { it.copy(signatureBitmap = bmp) }
    }

    fun updateSignaturePlacement(dxNorm: Float, dyNorm: Float) {
        _sign.update {
            it.copy(
                sigNormX = (it.sigNormX + dxNorm).coerceIn(0.12f, 0.88f),
                sigNormY = (it.sigNormY + dyNorm).coerceIn(0.10f, 0.90f)
            )
        }
    }

    fun setSignatureScale(widthNorm: Float) {
        _sign.update { it.copy(sigNormWidth = widthNorm.coerceIn(0.16f, 0.72f)) }
    }

    fun saveSignedPdf(onSaved: (ScannedDocument) -> Unit) {
        val st = _sign.value
        val src = st.pdfFile ?: return
        val sig = st.signatureBitmap ?: return
        viewModelScope.launch {
            _sign.update { it.copy(isBusy = true, errorMessage = null) }
            val newTitle = "${st.pdfTitle} (Signed)"
            val outFile = documentRepository.allocateNewPdfFile(newTitle)
            val res = pdfToolkitService.signPdfPage(
                sourcePdf = src,
                targetPageIndex = st.currentPageIndex,
                signatureBitmap = sig,
                normCenterX = st.sigNormX,
                normCenterY = st.sigNormY,
                normWidth = st.sigNormWidth,
                outputFile = outFile
            )
            res.onSuccess { count ->
                val thumb = pdfService.renderPdfPageBitmap(outFile, 0, maxWidth = 520)
                val savedDoc = documentRepository.saveExportedDocument(
                    title = newTitle,
                    pdfFile = outFile,
                    firstPageBitmap = thumb,
                    pageCount = count,
                    folderId = null,
                    scanMode = ScanMode.DOCUMENT,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                thumb?.recycle()
                _sign.update { it.copy(isBusy = false, savedDocument = savedDoc) }
                onSaved(savedDoc)
            }.onFailure { err ->
                _sign.update { it.copy(isBusy = false, errorMessage = err.message ?: "Failed signing PDF") }
            }
        }
    }
    // endregion

    // region Add Watermark
    fun resetWatermarkState() {
        _watermark.value = PdfWatermarkState()
    }

    fun loadPdfForWatermark(file: File, title: String) {
        viewModelScope.launch {
            _watermark.update { it.copy(isBusy = true, errorMessage = null, savedDocument = null) }
            val count = pdfService.getPdfPageCount(file)
            if (count <= 0) {
                _watermark.update { it.copy(isBusy = false, errorMessage = "Invalid or locked PDF") }
                return@launch
            }
            val bmp = pdfService.renderPdfPageBitmap(file, 0, maxWidth = 960)
            _watermark.update {
                it.copy(
                    pdfFile = file,
                    pdfTitle = title,
                    pageCount = count,
                    previewBitmap = bmp,
                    isBusy = false
                )
            }
        }
    }

    fun loadPdfUriForWatermark(uri: Uri) {
        viewModelScope.launch {
            val pair = copyUriToTempPdf(uri, "wm_src")
            if (pair == null) _watermark.update { it.copy(errorMessage = "Could not open PDF") }
            else loadPdfForWatermark(pair.first, pair.second)
        }
    }

    fun updateWatermarkConfig(
        text: String = _watermark.value.watermarkText,
        opacity: Float = _watermark.value.opacity,
        angleDegrees: Float = _watermark.value.angleDegrees,
        fontScale: Float = _watermark.value.fontScale,
        colorArgb: Int = _watermark.value.colorArgb
    ) {
        _watermark.update {
            it.copy(
                watermarkText = text,
                opacity = opacity.coerceIn(0.1f, 0.85f),
                angleDegrees = angleDegrees,
                fontScale = fontScale.coerceIn(0.6f, 1.6f),
                colorArgb = colorArgb
            )
        }
    }

    fun applyAndSaveWatermarkedPdf(onSaved: (ScannedDocument) -> Unit) {
        val st = _watermark.value
        val src = st.pdfFile ?: return
        viewModelScope.launch {
            _watermark.update { it.copy(isBusy = true, errorMessage = null) }
            val newTitle = "${st.pdfTitle} (Watermarked)"
            val outFile = documentRepository.allocateNewPdfFile(newTitle)
            val res = pdfToolkitService.addWatermarkToPdf(
                sourcePdf = src,
                watermarkText = st.watermarkText,
                opacity = st.opacity,
                angleDegrees = st.angleDegrees,
                colorArgb = st.colorArgb,
                fontScale = st.fontScale,
                outputFile = outFile
            )
            res.onSuccess { count ->
                val thumb = pdfService.renderPdfPageBitmap(outFile, 0, maxWidth = 520)
                val savedDoc = documentRepository.saveExportedDocument(
                    title = newTitle,
                    pdfFile = outFile,
                    firstPageBitmap = thumb,
                    pageCount = count,
                    folderId = null,
                    scanMode = ScanMode.DOCUMENT,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                thumb?.recycle()
                _watermark.update { it.copy(isBusy = false, savedDocument = savedDoc) }
                onSaved(savedDoc)
            }.onFailure { err ->
                _watermark.update { it.copy(isBusy = false, errorMessage = err.message ?: "Watermark failed") }
            }
        }
    }
    // endregion

    // region Smart Erase / Erase Marks / Restore Photo
    fun initImageCleanTool(kind: ImageCleanToolKind) {
        _imageClean.value = ImageCleanState(kind = kind)
    }

    fun loadImageForClean(uri: Uri) {
        viewModelScope.launch {
            _imageClean.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val bmp = imageProcessingService.decodeUriOriented(uri, maxDimension = 1400)
            if (bmp == null) {
                _imageClean.update { it.copy(isBusy = false, errorMessage = "Unable to decode selected photo") }
                return@launch
            }
            _imageClean.update {
                it.copy(
                    originalBitmap = bmp,
                    editedBitmap = bmp,
                    strokes = emptyList(),
                    isBusy = false
                )
            }
        }
    }

    fun addBrushStroke(stroke: NormalizedBrushStroke) {
        if (stroke.points.isEmpty()) return
        _imageClean.update { it.copy(strokes = it.strokes + stroke, statusMessage = null) }
    }

    fun undoBrushStroke() {
        _imageClean.update {
            if (it.strokes.isEmpty()) it else it.copy(strokes = it.strokes.dropLast(1))
        }
    }

    fun clearBrushStrokes() {
        _imageClean.update {
            it.copy(strokes = emptyList(), editedBitmap = it.originalBitmap, statusMessage = null)
        }
    }

    fun setCleanBrushSize(fraction: Float) {
        _imageClean.update { it.copy(brushSizeFraction = fraction.coerceIn(0.015f, 0.08f)) }
    }

    fun setRestoreStrength(strength: Float) {
        _imageClean.update { it.copy(restoreStrength = strength.coerceIn(0.15f, 1.0f)) }
    }

    fun applyImageCleanOrRestore() {
        val st = _imageClean.value
        val base = st.editedBitmap ?: st.originalBitmap ?: return
        viewModelScope.launch {
            _imageClean.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val out = imageProcessingService.applyCleanOrRestore(
                source = base,
                strokes = st.strokes,
                kind = st.kind,
                strength = st.restoreStrength
            )
            _imageClean.update {
                it.copy(
                    editedBitmap = out,
                    strokes = emptyList(),
                    isBusy = false,
                    statusMessage = when (st.kind) {
                        ImageCleanToolKind.SMART_ERASE -> "Masked areas cleaned"
                        ImageCleanToolKind.ERASE_MARKS -> "Pen marks removed"
                        ImageCleanToolKind.RESTORE_PHOTO -> "Photo clarity restored"
                    }
                )
            }
        }
    }

    fun saveCleanedImageToGallery(shareAfter: Boolean = false) {
        val bmp = _imageClean.value.editedBitmap ?: return
        viewModelScope.launch {
            _imageClean.update { it.copy(isBusy = true) }
            val file = imageProcessingService.saveBitmapToEditedFile(bmp, _imageClean.value.kind.name)
            imageProcessingService.saveBitmapToGallery(bmp, "ScanPro_${_imageClean.value.kind.name}")
            _imageClean.update { it.copy(isBusy = false, statusMessage = "Saved to Pictures/ScanPro") }
            if (shareAfter) {
                pdfToolkitService.shareImageFiles(listOf(file), _imageClean.value.kind.title)
            }
        }
    }
    // endregion

    // region PDF Organizer (Merge, Extract Pages, Reorder Pages)
    fun initOrganizer(kind: PdfOrganizerKind) {
        _organizer.value = PdfOrganizerState(kind = kind)
    }

    fun addDocumentToMerge(doc: ScannedDocument) {
        val current = _organizer.value.mergeItems
        if (current.any { it.file.absolutePath == doc.pdfPath }) return
        val item = MergeSourceItem(
            id = "doc_${doc.id}",
            title = doc.title,
            file = File(doc.pdfPath),
            pageCount = doc.pageCount
        )
        _organizer.update { it.copy(mergeItems = it.mergeItems + item, errorMessage = null) }
    }

    fun addUriToMerge(uri: Uri) {
        viewModelScope.launch {
            val pair = copyUriToTempPdf(uri, "merge_part")
            if (pair == null) {
                _organizer.update { it.copy(errorMessage = "Could not load selected PDF") }
                return@launch
            }
            val count = pdfService.getPdfPageCount(pair.first)
            if (count <= 0) {
                _organizer.update { it.copy(errorMessage = "Selected PDF has no readable pages") }
                return@launch
            }
            val item = MergeSourceItem(
                id = UUID.randomUUID().toString(),
                title = pair.second,
                file = pair.first,
                pageCount = count
            )
            _organizer.update { it.copy(mergeItems = it.mergeItems + item, errorMessage = null) }
        }
    }

    fun moveMergeItem(index: Int, delta: Int) {
        _organizer.update { state ->
            val target = index + delta
            if (index !in state.mergeItems.indices || target !in state.mergeItems.indices) return@update state
            val list = state.mergeItems.toMutableList()
            val moved = list.removeAt(index)
            list.add(target, moved)
            state.copy(mergeItems = list)
        }
    }

    fun removeMergeItem(index: Int) {
        _organizer.update { state ->
            if (index !in state.mergeItems.indices) return@update state
            val list = state.mergeItems.toMutableList().apply { removeAt(index) }
            state.copy(mergeItems = list)
        }
    }

    fun executeMergePdfs(outputTitle: String, onSaved: (ScannedDocument) -> Unit) {
        val items = _organizer.value.mergeItems
        if (items.size < 2) {
            _organizer.update { it.copy(errorMessage = "Add at least 2 PDF files to merge") }
            return
        }
        viewModelScope.launch {
            _organizer.update { it.copy(isBusy = true, errorMessage = null) }
            val resolvedTitle = outputTitle.trim().ifBlank { "Merged PDF" }
            val outFile = documentRepository.allocateNewPdfFile(resolvedTitle)
            val res = pdfToolkitService.mergePdfFiles(items.map { it.file }, outFile)
            res.onSuccess { totalPages ->
                val thumb = pdfService.renderPdfPageBitmap(outFile, 0, maxWidth = 520)
                val saved = documentRepository.saveExportedDocument(
                    title = resolvedTitle,
                    pdfFile = outFile,
                    firstPageBitmap = thumb,
                    pageCount = totalPages,
                    folderId = null,
                    scanMode = ScanMode.DOCUMENT,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                thumb?.recycle()
                _organizer.update { it.copy(isBusy = false, savedDocument = saved) }
                onSaved(saved)
            }.onFailure { err ->
                _organizer.update { it.copy(isBusy = false, errorMessage = err.message ?: "Merge failed") }
            }
        }
    }

    fun loadPdfForPageOrganize(file: File, title: String) {
        viewModelScope.launch {
            _organizer.update { it.copy(isBusy = true, errorMessage = null, savedDocument = null) }
            val thumbs = pdfToolkitService.renderPageThumbnails(file, maxWidth = 320)
            if (thumbs.isEmpty()) {
                _organizer.update { it.copy(isBusy = false, errorMessage = "Could not read PDF pages") }
                return@launch
            }
            val items = thumbs.mapIndexed { idx, bmp -> PageThumbnailItem(idx, bmp) }
            _organizer.update {
                it.copy(
                    sourcePdfFile = file,
                    sourcePdfTitle = title,
                    pageItems = items,
                    selectedExtractIndices = emptySet(),
                    isBusy = false
                )
            }
        }
    }

    fun loadPdfUriForPageOrganize(uri: Uri) {
        viewModelScope.launch {
            val pair = copyUriToTempPdf(uri, "org_src")
            if (pair == null) _organizer.update { it.copy(errorMessage = "Could not open PDF") }
            else loadPdfForPageOrganize(pair.first, pair.second)
        }
    }

    fun toggleExtractPageSelection(originalZeroIndex: Int) {
        _organizer.update { state ->
            val next = state.selectedExtractIndices.toMutableSet()
            if (!next.add(originalZeroIndex)) next.remove(originalZeroIndex)
            state.copy(selectedExtractIndices = next)
        }
    }

    fun movePageThumbnail(index: Int, delta: Int) {
        _organizer.update { state ->
            val target = index + delta
            if (index !in state.pageItems.indices || target !in state.pageItems.indices) return@update state
            val list = state.pageItems.toMutableList()
            val moved = list.removeAt(index)
            list.add(target, moved)
            state.copy(pageItems = list)
        }
    }

    fun removePageThumbnail(index: Int) {
        _organizer.update { state ->
            if (state.pageItems.size <= 1 || index !in state.pageItems.indices) return@update state
            val list = state.pageItems.toMutableList().apply { removeAt(index) }
            state.copy(pageItems = list)
        }
    }

    fun executeExtractOrReorder(onSaved: (ScannedDocument) -> Unit) {
        val st = _organizer.value
        val src = st.sourcePdfFile ?: return
        val orderedIndices = if (st.kind == PdfOrganizerKind.EXTRACT_PAGES) {
            st.pageItems.map { it.originalZeroIndex }.filter { it in st.selectedExtractIndices }
        } else {
            st.pageItems.map { it.originalZeroIndex }
        }
        if (orderedIndices.isEmpty()) {
            _organizer.update { it.copy(errorMessage = "Select at least 1 page") }
            return
        }
        viewModelScope.launch {
            _organizer.update { it.copy(isBusy = true, errorMessage = null) }
            val suffix = if (st.kind == PdfOrganizerKind.EXTRACT_PAGES) "Extracted" else "Reordered"
            val newTitle = "${st.sourcePdfTitle} ($suffix)"
            val outFile = documentRepository.allocateNewPdfFile(newTitle)
            val res = pdfToolkitService.extractOrReorderPdfPages(src, orderedIndices, outFile)
            res.onSuccess { count ->
                val thumb = pdfService.renderPdfPageBitmap(outFile, 0, maxWidth = 520)
                val saved = documentRepository.saveExportedDocument(
                    title = newTitle,
                    pdfFile = outFile,
                    firstPageBitmap = thumb,
                    pageCount = count,
                    folderId = null,
                    scanMode = ScanMode.DOCUMENT,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                thumb?.recycle()
                _organizer.update { it.copy(isBusy = false, savedDocument = saved) }
                onSaved(saved)
            }.onFailure { err ->
                _organizer.update { it.copy(isBusy = false, errorMessage = err.message ?: "Failed saving PDF") }
            }
        }
    }
    // endregion

    // region Lock Password & Compress PDF
    fun initSecurityOrCompress(kind: PdfSecurityKind) {
        _security.value = PdfSecurityCompressState(kind = kind)
    }

    fun selectPdfForSecurityOrCompress(file: File, title: String) {
        _security.update {
            it.copy(
                sourcePdfFile = file,
                sourcePdfTitle = title,
                sourceSizeBytes = file.length(),
                lockedOutputFile = null,
                compressionReport = null,
                savedDocument = null,
                errorMessage = null
            )
        }
    }

    fun selectPdfUriForSecurityOrCompress(uri: Uri) {
        viewModelScope.launch {
            val pair = copyUriToTempPdf(uri, "sec_src")
            if (pair == null) _security.update { it.copy(errorMessage = "Could not open PDF") }
            else selectPdfForSecurityOrCompress(pair.first, pair.second)
        }
    }

    fun setCompressionLevel(level: PdfCompressionLevel) {
        _security.update { it.copy(compressionLevel = level) }
    }

    fun lockPdfWithPassword(password: String) {
        val st = _security.value
        val src = st.sourcePdfFile ?: return
        if (password.length < 4) {
            _security.update { it.copy(errorMessage = "Use at least 4 characters for the password") }
            return
        }
        viewModelScope.launch {
            _security.update { it.copy(isBusy = true, errorMessage = null) }
            val newTitle = "${st.sourcePdfTitle} (Locked)"
            val outFile = documentRepository.allocateNewPdfFile(newTitle)
            val res = pdfToolkitService.lockPdfWithPassword(src, password, outFile)
            res.onSuccess { count ->
                // Generate placeholder thumbnail from source page 0 before encryption locks renderer
                val thumb = pdfService.renderPdfPageBitmap(src, 0, maxWidth = 520)
                val saved = documentRepository.saveExportedDocument(
                    title = newTitle,
                    pdfFile = outFile,
                    firstPageBitmap = thumb,
                    pageCount = count,
                    folderId = null,
                    scanMode = ScanMode.DOCUMENT,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                thumb?.recycle()
                _security.update {
                    it.copy(isBusy = false, lockedOutputFile = outFile, savedDocument = saved)
                }
            }.onFailure { err ->
                _security.update { it.copy(isBusy = false, errorMessage = err.message ?: "Encryption failed") }
            }
        }
    }

    fun compressPdfDocument(onSaved: (ScannedDocument) -> Unit) {
        val st = _security.value
        val src = st.sourcePdfFile ?: return
        viewModelScope.launch {
            _security.update { it.copy(isBusy = true, errorMessage = null) }
            val newTitle = "${st.sourcePdfTitle} (Compressed)"
            val outFile = documentRepository.allocateNewPdfFile(newTitle)
            val res = pdfToolkitService.compressPdf(src, st.compressionLevel, outFile)
            res.onSuccess { report ->
                val thumb = pdfService.renderPdfPageBitmap(outFile, 0, maxWidth = 520)
                val saved = documentRepository.saveExportedDocument(
                    title = newTitle,
                    pdfFile = outFile,
                    firstPageBitmap = thumb,
                    pageCount = report.pageCount,
                    folderId = null,
                    scanMode = ScanMode.DOCUMENT,
                    ocrText = "",
                    ocrScript = OcrScript.LATIN
                )
                thumb?.recycle()
                _security.update {
                    it.copy(isBusy = false, compressionReport = report, savedDocument = saved)
                }
                onSaved(saved)
            }.onFailure { err ->
                _security.update { it.copy(isBusy = false, errorMessage = err.message ?: "Compression failed") }
            }
        }
    }

    fun sharePdfFile(file: File, title: String) {
        pdfService.sharePdf(file, title)
    }
    // endregion

    private suspend fun copyUriToTempPdf(uri: Uri, prefix: String): Pair<File, String>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val displayName = appContext.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.ifBlank { null } ?: "Selected PDF"

                val temp = File(documentRepository.draftDir, "${prefix}_${UUID.randomUUID()}.pdf")
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output) }
                } ?: return@runCatching null
                temp to displayName
            }.getOrNull()
        }

    class Factory(
        private val context: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ToolsWorkflowViewModel(
                appContext = context.applicationContext,
                documentRepository = container.documentRepository,
                imageProcessingService = container.imageProcessingService,
                pdfService = container.pdfService,
                ocrService = container.ocrService,
                geminiToolkitService = container.geminiToolkitService,
                officeExportService = container.officeExportService,
                pdfToolkitService = container.pdfToolkitService
            ) as T
        }
    }
}
