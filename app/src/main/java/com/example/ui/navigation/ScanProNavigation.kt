package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object ToolsRoute

@Serializable
data class ScannerRoute(val initialMode: String = "DOCUMENT")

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
