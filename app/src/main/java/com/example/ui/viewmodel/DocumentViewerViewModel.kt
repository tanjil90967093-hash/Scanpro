package com.example.ui.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.repository.DocumentRepository
import com.example.domain.model.OcrScript
import com.example.domain.model.ScannedDocument
import com.example.service.OcrService
import com.example.service.PdfService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class DocumentViewerUiState(
    val document: ScannedDocument? = null,
    val renderedPages: List<Bitmap> = emptyList(),
    val isLoadingPages: Boolean = true,
    val isRunningOcr: Boolean = false,
    val selectedScript: OcrScript = OcrScript.LATIN,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class DocumentViewerViewModel(
    private val documentId: Long,
    private val documentRepository: DocumentRepository,
    private val pdfService: PdfService,
    private val ocrService: OcrService
) : ViewModel() {

    private val _uiState = MutableStateFlow(DocumentViewerUiState())
    val uiState: StateFlow<DocumentViewerUiState> = _uiState.asStateFlow()

    private var loadedPdfPath: String? = null

    init {
        viewModelScope.launch {
            documentRepository.observeDocumentById(documentId).collect { doc ->
                _uiState.update {
                    it.copy(
                        document = doc,
                        selectedScript = doc?.ocrScript ?: it.selectedScript
                    )
                }
                if (doc != null && doc.pdfPath != loadedPdfPath) {
                    loadedPdfPath = doc.pdfPath
                    loadPdfPages(File(doc.pdfPath))
                } else if (doc == null) {
                    _uiState.update { it.copy(isLoadingPages = false, errorMessage = "Document not found") }
                }
            }
        }
    }

    private fun loadPdfPages(pdfFile: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPages = true, errorMessage = null) }
            val count = pdfService.getPdfPageCount(pdfFile)
            if (count <= 0) {
                _uiState.update {
                    it.copy(isLoadingPages = false, errorMessage = "Unable to open PDF pages")
                }
                return@launch
            }
            val pages = mutableListOf<Bitmap>()
            for (i in 0 until count) {
                pdfService.renderPdfPageBitmap(pdfFile, i, maxWidth = 1280)?.let { pages.add(it) }
            }
            _uiState.update {
                it.copy(renderedPages = pages, isLoadingPages = false)
            }
        }
    }

    fun selectScript(script: OcrScript) {
        _uiState.update { it.copy(selectedScript = script) }
    }

    fun runOcrExtraction() {
        val doc = _uiState.value.document ?: return
        val script = _uiState.value.selectedScript
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningOcr = true, statusMessage = null) }
            val result = ocrService.extractTextFromPdf(File(doc.pdfPath), script)
            result.onSuccess { text ->
                documentRepository.updateOcrText(doc.id, text, script)
                _uiState.update {
                    it.copy(
                        isRunningOcr = false,
                        statusMessage = if (text.isBlank()) {
                            "No text detected using ${script.label}"
                        } else {
                            "Extracted text saved (${script.label})"
                        }
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isRunningOcr = false,
                        statusMessage = err.message ?: "OCR extraction failed"
                    )
                }
            }
        }
    }

    fun toggleFavorite() {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            documentRepository.toggleFavorite(doc.id, !doc.isFavorite)
        }
    }

    fun renameDocument(newTitle: String) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            documentRepository.renameDocument(doc.id, newTitle)
        }
    }

    fun sharePdf() {
        val doc = _uiState.value.document ?: return
        pdfService.sharePdf(File(doc.pdfPath), doc.title)
    }

    fun exportOcrText() {
        val doc = _uiState.value.document ?: return
        if (doc.ocrText.isNotBlank()) {
            pdfService.shareOcrTextFile(doc.title, doc.ocrText)
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        _uiState.value.renderedPages.forEach { if (!it.isRecycled) it.recycle() }
    }

    class Factory(
        private val documentId: Long,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DocumentViewerViewModel(
                documentId = documentId,
                documentRepository = container.documentRepository,
                pdfService = container.pdfService,
                ocrService = container.ocrService
            ) as T
        }
    }
}
