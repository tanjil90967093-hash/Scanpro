package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object ToolsRoute

@Serializable
data class ScannerRoute(
    val initialMode: String = "DOCUMENT",
    val initialPreset: String = "STANDARD"
)

@Serializable
data object FilesRoute

@Serializable
data object ProfileRoute

@Serializable
data object ScanEditorRoute

@Serializable
data class DocumentViewerRoute(val documentId: Long)

@Serializable
data object QuickOcrRoute

@Serializable
data class SmartTextToolRoute(val initialMode: String = "OCR")

@Serializable
data object IdCardMakerRoute

@Serializable
data object IdPhotoMakerRoute

@Serializable
data class PdfConvertToolRoute(val kind: String)

@Serializable
data object PdfSignRoute

@Serializable
data object PdfWatermarkRoute

@Serializable
data class ImageCleanRestoreRoute(val kind: String)

@Serializable
data class PdfOrganizerRoute(val kind: String)

@Serializable
data class PdfSecurityCompressRoute(val kind: String)
