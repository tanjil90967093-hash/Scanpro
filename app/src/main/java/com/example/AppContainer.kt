package com.example

import android.content.Context
import com.example.data.local.PreferencesRepository
import com.example.data.local.ScanProDatabase
import com.example.data.repository.DocumentRepository
import com.example.service.ImageProcessingService
import com.example.service.OcrService
import com.example.service.OfficeExportService
import com.example.service.PdfService
import com.example.service.PdfToolkitService
import com.example.service.ai.GeminiDocumentCornerDetector
import com.example.service.ai.GeminiToolkitService
import com.example.service.scanner.DocumentAutoCropper
import com.example.service.scanner.DocumentDetectorService

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: ScanProDatabase by lazy { ScanProDatabase.getInstance(appContext) }
    val preferencesRepository: PreferencesRepository by lazy { PreferencesRepository(appContext) }
    val documentDetectorService: DocumentDetectorService by lazy { DocumentDetectorService() }
    val documentAutoCropper: DocumentAutoCropper by lazy { DocumentAutoCropper(documentDetectorService) }
    val geminiDocumentCornerDetector: GeminiDocumentCornerDetector by lazy { GeminiDocumentCornerDetector() }
    val imageProcessingService: ImageProcessingService by lazy {
        ImageProcessingService(
            context = appContext,
            documentDetectorService = documentDetectorService,
            documentAutoCropper = documentAutoCropper,
            geminiCornerDetector = geminiDocumentCornerDetector
        )
    }
    val pdfService: PdfService by lazy { PdfService(appContext) }
    val ocrService: OcrService by lazy { OcrService(pdfService) }
    val geminiToolkitService: GeminiToolkitService by lazy { GeminiToolkitService(ocrService) }
    val officeExportService: OfficeExportService by lazy { OfficeExportService(appContext) }
    val pdfToolkitService: PdfToolkitService by lazy { PdfToolkitService(appContext) }
    val documentRepository: DocumentRepository by lazy {
        DocumentRepository(
            context = appContext,
            documentDao = database.documentDao(),
            folderDao = database.folderDao(),
            pdfService = pdfService
        )
    }
}
