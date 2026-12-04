package com.example.domain.model

import kotlinx.serialization.Serializable

enum class ScanMode(val label: String, val aspectRatioHint: Float?) {
    DOCUMENT("Document", 0.707f),
    ID_CARD("ID Card", 1.586f),
    PASSPORT("Passport", 1.42f),
    RECEIPT("Receipt", 0.45f)
}

enum class CapturePreset(val label: String, val badge: String) {
    STANDARD("Standard", ""),
    BOOK("Book", "Book Mode"),
    SLIDES("Slides", "Slides Mode"),
    WHITEBOARD("Whiteboard", "Whiteboard Mode"),
    TIMESTAMP("Timestamp", "Timestamp Mode")
}

enum class IdPhotoAspect(val label: String, val widthMm: Int, val heightMm: Int, val ratio: Float) {
    PASSPORT_35X45("35 x 45 mm", 35, 45, 35f / 45f),
    US_2X2("2 x 2 in", 51, 51, 1f),
    ID_30X40("30 x 40 mm", 30, 40, 30f / 40f)
}

enum class PdfCompressionLevel(val label: String, val jpegQuality: Int, val maxWidthPx: Int, val subtitle: String) {
    LOW("Low Compression", 82, 1600, "Best clarity, moderate savings"),
    MEDIUM("Medium Compression", 60, 1200, "Balanced size & crisp text"),
    HIGH("High Compression", 38, 920, "Smallest file size")
}

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    AUTO_ENHANCE("Enhance"),
    MAGIC_COLOR("Magic Color"),
    GRAYSCALE("Grayscale"),
    BLACK_AND_WHITE("B&W")
}

enum class PdfPageSize(val label: String, val widthPoints: Int?, val heightPoints: Int?) {
    AUTO("Auto Fit", null, null),
    A4("A4", 595, 842),
    LETTER("US Letter", 612, 792)
}

enum class OcrScript(val label: String, val badge: String) {
    LATIN("Latin / Global", "EN / EU"),
    CHINESE("Chinese", "中文"),
    DEVANAGARI("Devanagari", "हिन्दी"),
    JAPANESE("Japanese", "日本語"),
    KOREAN("Korean", "한국어")
}

enum class DocumentSort(val label: String) {
    NEWEST("Newest First"),
    OLDEST("Oldest First"),
    NAME_ASC("Name (A–Z)"),
    SIZE_DESC("Largest Size")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

@Serializable
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

@Serializable
data class QuadPoints(
    val topLeft: NormalizedPoint = NormalizedPoint(0.06f, 0.08f),
    val topRight: NormalizedPoint = NormalizedPoint(0.94f, 0.08f),
    val bottomRight: NormalizedPoint = NormalizedPoint(0.94f, 0.92f),
    val bottomLeft: NormalizedPoint = NormalizedPoint(0.06f, 0.92f)
) {
    companion object {
        val FULL = QuadPoints(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f)
        )
    }
}

enum class DocumentDetectionStatus {
    AUTO_DETECTED,
    LOW_CONFIDENCE_FALLBACK,
    DETECTION_FAILED_FALLBACK
}

enum class DetectionSource {
    GEMINI_AI,
    OPENCV_FALLBACK,
    DEFAULT_INSET_FALLBACK
}

data class DraftScanPage(
    val id: String,
    val rawImagePath: String,
    val previewImagePath: String,
    val corners: QuadPoints = QuadPoints(),
    val needsManualCrop: Boolean = false,
    val detectionStatus: DocumentDetectionStatus = DocumentDetectionStatus.AUTO_DETECTED,
    val detectionConfidence: Float = 1.0f,
    val detectionSource: DetectionSource = DetectionSource.DEFAULT_INSET_FALLBACK,
    val detectionDiagnostic: String = "",
    val rotationDegrees: Int = 0,
    val filter: ScanFilter = ScanFilter.MAGIC_COLOR,
    val brightness: Float = 0f,
    val contrast: Float = 1.0f,
    val ocrText: String = "",
    val scanMode: ScanMode = ScanMode.DOCUMENT,
    val capturePreset: CapturePreset = CapturePreset.STANDARD
)

data class ScannedDocument(
    val id: Long = 0,
    val title: String,
    val pdfPath: String,
    val thumbnailPath: String?,
    val pageCount: Int,
    val fileSizeBytes: Long,
    val folderId: Long? = null,
    val scanMode: ScanMode = ScanMode.DOCUMENT,
    val isFavorite: Boolean = false,
    val ocrText: String = "",
    val ocrScript: OcrScript = OcrScript.LATIN,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class DocumentFolder(
    val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class AppNotification(
    val id: String,
    val title: String,
    val message: String,
    val timestamp: Long,
    val isRead: Boolean = false
)

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultPdfPageSize: PdfPageSize = PdfPageSize.A4,
    val defaultScanFilter: ScanFilter = ScanFilter.MAGIC_COLOR,
    val defaultOcrScript: OcrScript = OcrScript.LATIN,
    val autoRunOcrOnExport: Boolean = true
)
