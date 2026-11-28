package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.PreferencesRepository
import com.example.data.repository.DocumentRepository
import com.example.domain.model.AppNotification
import com.example.domain.model.DocumentFolder
import com.example.domain.model.DocumentSort
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfPageSize
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScannedDocument
import com.example.domain.model.ThemeMode
import com.example.domain.model.UserPreferences
import com.example.service.ImageProcessingService
import com.example.service.OcrService
import com.example.service.PdfService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class FilesFilterState(
    val searchQuery: String = "",
    val selectedFolderId: Long? = null,
    val favoritesOnly: Boolean = false,
    val sort: DocumentSort = DocumentSort.NEWEST
)

data class StorageStats(
    val documentsBytes: Long = 0L,
    val cacheBytes: Long = 0L
)

data class QuickOcrUiState(
    val isLoading: Boolean = false,
    val sourceUri: Uri? = null,
    val selectedScript: OcrScript = OcrScript.LATIN,
    val extractedText: String = "",
    val errorMessage: String? = null
)

class MainViewModel(
    private val documentRepository: DocumentRepository,
    private val preferencesRepository: PreferencesRepository,
    private val pdfService: PdfService,
    private val imageProcessingService: ImageProcessingService,
    private val ocrService: OcrService
) : ViewModel() {

    private val _isInitialLoading = MutableStateFlow(true)
    val isInitialLoading: StateFlow<Boolean> = _isInitialLoading.asStateFlow()

    private val _filesFilter = MutableStateFlow(FilesFilterState())
    val filesFilter: StateFlow<FilesFilterState> = _filesFilter.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isImportingPdf = MutableStateFlow(false)
    val isImportingPdf: StateFlow<Boolean> = _isImportingPdf.asStateFlow()

    private val _quickOcrState = MutableStateFlow(QuickOcrUiState())
    val quickOcrState: StateFlow<QuickOcrUiState> = _quickOcrState.asStateFlow()

    private val _notifications = MutableStateFlow(
        listOf(
            AppNotification(
                id = "welcome",
                title = "Welcome to ScanPro",
                message = "Tap the center Scan button to capture multi-page PDFs with auto edge detection and on-device OCR.",
                timestamp = System.currentTimeMillis()
            )
        )
    )
    val notifications: StateFlow<List<AppNotification>> = _notifications.asStateFlow()

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    val allDocuments: StateFlow<List<ScannedDocument>> = documentRepository.observeDocuments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<DocumentFolder>> = documentRepository.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredDocuments: StateFlow<List<ScannedDocument>> = combine(
        allDocuments,
        _filesFilter
    ) { docs, filter ->
        val query = filter.searchQuery.trim().lowercase()
        val matched = docs.filter { doc ->
            val matchesQuery = query.isEmpty() ||
                doc.title.lowercase().contains(query) ||
                doc.ocrText.lowercase().contains(query)
            val matchesFolder = filter.selectedFolderId == null || doc.folderId == filter.selectedFolderId
            val matchesFav = !filter.favoritesOnly || doc.isFavorite
            matchesQuery && matchesFolder && matchesFav
        }
        when (filter.sort) {
            DocumentSort.NEWEST -> matched.sortedByDescending { it.updatedAt }
            DocumentSort.OLDEST -> matched.sortedBy { it.updatedAt }
            DocumentSort.NAME_ASC -> matched.sortedBy { it.title.lowercase() }
            DocumentSort.SIZE_DESC -> matched.sortedByDescending { it.fileSizeBytes }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            documentRepository.observeDocuments().collect {
                _isInitialLoading.value = false
                refreshStorageStats()
            }
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            val (docsBytes, cacheBytes) = documentRepository.calculateStorageBytes()
            _storageStats.value = StorageStats(docsBytes, cacheBytes)
        }
    }

    fun updateSearchQuery(query: String) {
        _filesFilter.update { it.copy(searchQuery = query) }
    }

    fun selectFolderFilter(folderId: Long?) {
        _filesFilter.update { it.copy(selectedFolderId = folderId) }
    }

    fun toggleFavoritesFilter() {
        _filesFilter.update { it.copy(favoritesOnly = !it.favoritesOnly) }
    }

    fun updateSort(sort: DocumentSort) {
        _filesFilter.update { it.copy(sort = sort) }
    }

    fun importPdf(uri: Uri, onImported: (ScannedDocument) -> Unit) {
        viewModelScope.launch {
            _isImportingPdf.value = true
            val result = documentRepository.importExternalPdf(uri)
            _isImportingPdf.value = false
            result.onSuccess { doc ->
                addNotification("PDF Imported", "\"${doc.title}\" (${doc.pageCount} pages) added to Files.")
                refreshStorageStats()
                onImported(doc)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Failed to import PDF"
            }
        }
    }

    fun runQuickOcrOnUri(uri: Uri, script: OcrScript) {
        viewModelScope.launch {
            _quickOcrState.update {
                it.copy(isLoading = true, sourceUri = uri, selectedScript = script, errorMessage = null)
            }
            val bitmap = imageProcessingService.decodeUriOriented(uri, maxDimension = 2000)
            if (bitmap == null) {
                _quickOcrState.update {
                    it.copy(isLoading = false, errorMessage = "Unable to decode the selected image.")
                }
                return@launch
            }
            val ocrResult = ocrService.extractTextFromBitmap(bitmap, script)
            bitmap.recycle()
            ocrResult.onSuccess { text ->
                _quickOcrState.update {
                    it.copy(
                        isLoading = false,
                        extractedText = text,
                        errorMessage = if (text.isBlank()) "No readable text detected for ${script.label}." else null
                    )
                }
            }.onFailure { err ->
                _quickOcrState.update {
                    it.copy(isLoading = false, errorMessage = err.message ?: "OCR failed")
                }
            }
        }
    }

    fun changeQuickOcrScript(script: OcrScript) {
        val currentUri = _quickOcrState.value.sourceUri
        _quickOcrState.update { it.copy(selectedScript = script) }
        if (currentUri != null) {
            runQuickOcrOnUri(currentUri, script)
        }
    }

    fun exportQuickOcrText() {
        val text = _quickOcrState.value.extractedText
        if (text.isNotBlank()) {
            pdfService.shareOcrTextFile("ScanPro_OCR", text)
        }
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            val id = documentRepository.createFolder(name)
            if (id > 0) {
                _statusBanner.value = "Folder \"$name\" created"
            }
        }
    }

    fun deleteFolder(folderId: Long) {
        viewModelScope.launch {
            if (_filesFilter.value.selectedFolderId == folderId) {
                _filesFilter.update { it.copy(selectedFolderId = null) }
            }
            documentRepository.deleteFolder(folderId)
        }
    }

    fun renameDocument(id: Long, newTitle: String) {
        viewModelScope.launch {
            documentRepository.renameDocument(id, newTitle)
        }
    }

    fun toggleFavorite(doc: ScannedDocument) {
        viewModelScope.launch {
            documentRepository.toggleFavorite(doc.id, !doc.isFavorite)
        }
    }

    fun moveDocumentToFolder(docId: Long, folderId: Long?) {
        viewModelScope.launch {
            documentRepository.moveToFolder(docId, folderId)
        }
    }

    fun deleteDocument(docId: Long) {
        viewModelScope.launch {
            documentRepository.deleteDocument(docId)
            refreshStorageStats()
            _statusBanner.value = "Document deleted"
        }
    }

    fun shareDocumentPdf(doc: ScannedDocument) {
        val file = File(doc.pdfPath)
        if (file.exists()) {
            pdfService.sharePdf(file, doc.title)
        } else {
            _statusBanner.value = "PDF file not found on device"
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setDefaultPdfPageSize(size: PdfPageSize) {
        viewModelScope.launch { preferencesRepository.setDefaultPdfPageSize(size) }
    }

    fun setDefaultScanFilter(filter: ScanFilter) {
        viewModelScope.launch { preferencesRepository.setDefaultScanFilter(filter) }
    }

    fun setDefaultOcrScript(script: OcrScript) {
        viewModelScope.launch { preferencesRepository.setDefaultOcrScript(script) }
    }

    fun setAutoRunOcr(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoRunOcr(enabled) }
    }

    fun clearTempCache() {
        viewModelScope.launch {
            documentRepository.clearTempCache()
            refreshStorageStats()
            _statusBanner.value = "Temporary scan cache cleared"
        }
    }

    fun addNotification(title: String, message: String) {
        val item = AppNotification(
            id = UUID.randomUUID().toString(),
            title = title,
            message = message,
            timestamp = System.currentTimeMillis()
        )
        _notifications.update { (listOf(item) + it).take(20) }
    }

    fun markAllNotificationsRead() {
        _notifications.update { list -> list.map { it.copy(isRead = true) } }
    }

    fun consumeStatusBanner() {
        _statusBanner.value = null
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                documentRepository = container.documentRepository,
                preferencesRepository = container.preferencesRepository,
                pdfService = container.pdfService,
                imageProcessingService = container.imageProcessingService,
                ocrService = container.ocrService
            ) as T
        }
    }
}
