package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.domain.model.CapturePreset
import com.example.domain.model.ScanMode
import com.example.service.ImageCleanToolKind
import com.example.service.scanner.OpenCvInitializer
import com.example.ui.components.MainTab
import com.example.ui.components.ScanProBottomBar
import com.example.ui.components.ScanProNavigationRail
import com.example.ui.navigation.DocumentViewerRoute
import com.example.ui.navigation.FilesRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.IdCardMakerRoute
import com.example.ui.navigation.IdPhotoMakerRoute
import com.example.ui.navigation.ImageCleanRestoreRoute
import com.example.ui.navigation.PdfConvertToolRoute
import com.example.ui.navigation.PdfOrganizerRoute
import com.example.ui.navigation.PdfSecurityCompressRoute
import com.example.ui.navigation.PdfSignRoute
import com.example.ui.navigation.PdfWatermarkRoute
import com.example.ui.navigation.ProfileRoute
import com.example.ui.navigation.QuickOcrRoute
import com.example.ui.navigation.ScanEditorRoute
import com.example.ui.navigation.ScannerRoute
import com.example.ui.navigation.SmartTextToolRoute
import com.example.ui.navigation.ToolsRoute
import com.example.ui.screens.DocumentViewerScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.QuickOcrScreen
import com.example.ui.screens.ScanEditorScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.screens.ToolsScreenCallbacks
import com.example.ui.screens.tools.IdCardMakerScreen
import com.example.ui.screens.tools.IdPhotoMakerScreen
import com.example.ui.screens.tools.ImageCleanRestoreScreen
import com.example.ui.screens.tools.PdfConvertToolScreen
import com.example.ui.screens.tools.PdfOrganizerScreen
import com.example.ui.screens.tools.PdfSecurityCompressScreen
import com.example.ui.screens.tools.PdfSignScreen
import com.example.ui.screens.tools.PdfWatermarkScreen
import com.example.ui.screens.tools.SmartTextToolScreen
import com.example.ui.theme.ScanProTheme
import com.example.ui.viewmodel.ConvertToolKind
import com.example.ui.viewmodel.DocumentViewerViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.PdfOrganizerKind
import com.example.ui.viewmodel.PdfSecurityKind
import com.example.ui.viewmodel.ScanSessionViewModel
import com.example.ui.viewmodel.SmartTextMode
import com.example.ui.viewmodel.ToolsWorkflowViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenCvInitializer.ensureInitialized()
        enableEdgeToEdge()
        setContent {
            ScanProApp()
        }
    }
}

@Composable
fun ScanProApp() {
    val context = LocalContext.current
    val appContainer = remember { AppContainer(context) }

    val mainViewModel: MainViewModel = viewModel(
        factory = MainViewModel.Factory(appContainer)
    )
    val scanSessionViewModel: ScanSessionViewModel = viewModel(
        factory = ScanSessionViewModel.Factory(appContainer)
    )
    val toolsWorkflowViewModel: ToolsWorkflowViewModel = viewModel(
        factory = ToolsWorkflowViewModel.Factory(context, appContainer)
    )

    val preferences by mainViewModel.preferences.collectAsStateWithLifecycle()
    val allDocuments by mainViewModel.allDocuments.collectAsStateWithLifecycle()
    val filteredDocuments by mainViewModel.filteredDocuments.collectAsStateWithLifecycle()
    val folders by mainViewModel.folders.collectAsStateWithLifecycle()
    val filesFilter by mainViewModel.filesFilter.collectAsStateWithLifecycle()
    val notifications by mainViewModel.notifications.collectAsStateWithLifecycle()
    val storageStats by mainViewModel.storageStats.collectAsStateWithLifecycle()
    val isInitialLoading by mainViewModel.isInitialLoading.collectAsStateWithLifecycle()
    val isImportingPdf by mainViewModel.isImportingPdf.collectAsStateWithLifecycle()
    val statusBanner by mainViewModel.statusBanner.collectAsStateWithLifecycle()
    val quickOcrState by mainViewModel.quickOcrState.collectAsStateWithLifecycle()
    val scanSessionUiState by scanSessionViewModel.uiState.collectAsStateWithLifecycle()

    val smartTextState by toolsWorkflowViewModel.smartText.collectAsStateWithLifecycle()
    val idCardState by toolsWorkflowViewModel.idCard.collectAsStateWithLifecycle()
    val idPhotoState by toolsWorkflowViewModel.idPhoto.collectAsStateWithLifecycle()
    val convertState by toolsWorkflowViewModel.convert.collectAsStateWithLifecycle()
    val signState by toolsWorkflowViewModel.sign.collectAsStateWithLifecycle()
    val watermarkState by toolsWorkflowViewModel.watermark.collectAsStateWithLifecycle()
    val imageCleanState by toolsWorkflowViewModel.imageClean.collectAsStateWithLifecycle()
    val organizerState by toolsWorkflowViewModel.organizer.collectAsStateWithLifecycle()
    val securityState by toolsWorkflowViewModel.security.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(statusBanner) {
        statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            mainViewModel.consumeStatusBanner()
        }
    }

    val galleryToEditorLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 15)
    ) { uris ->
        if (uris.isNotEmpty()) {
            scanSessionViewModel.startSession(ScanMode.DOCUMENT, CapturePreset.STANDARD, clearExisting = true)
            scanSessionViewModel.importGalleryUris(uris) {
                navController.navigate(ScanEditorRoute)
            }
        }
    }

    val importImagesMultipleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scanSessionViewModel.startSession(ScanMode.DOCUMENT, CapturePreset.STANDARD, clearExisting = true)
            scanSessionViewModel.importGalleryUris(uris) {
                navController.navigate(ScanEditorRoute)
            }
        }
    }

    val importPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            mainViewModel.importPdf(uri) { importedDoc ->
                navController.navigate(DocumentViewerRoute(importedDoc.id))
            }
        }
    }

    val launchGalleryPicker = {
        galleryToEditorLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    val launchPdfImporter = {
        importPdfLauncher.launch(arrayOf("application/pdf"))
    }

    val launchScannerPreset: (ScanMode, CapturePreset) -> Unit = { mode, preset ->
        scanSessionViewModel.startSession(mode = mode, preset = preset, clearExisting = true)
        navController.navigate(ScannerRoute(mode.name, preset.name))
    }

    val launchScanner: (ScanMode) -> Unit = { mode ->
        launchScannerPreset(mode, CapturePreset.STANDARD)
    }

    ScanProTheme(themeMode = preferences.themeMode) {
        val backStackEntry by navController.currentBackStackEntryAsState()
        val destination = backStackEntry?.destination

        val selectedMainTab = when {
            destination?.hasRoute<HomeRoute>() == true -> MainTab.HOME
            destination?.hasRoute<ToolsRoute>() == true -> MainTab.TOOLS
            destination?.hasRoute<FilesRoute>() == true -> MainTab.FILES
            destination?.hasRoute<ProfileRoute>() == true -> MainTab.PROFILE
            else -> null
        }

        val navigateTopLevel: (MainTab) -> Unit = { tab ->
            val route: Any = when (tab) {
                MainTab.HOME -> HomeRoute
                MainTab.TOOLS -> ToolsRoute
                MainTab.FILES -> FilesRoute
                MainTab.PROFILE -> ProfileRoute
                MainTab.SCAN -> ScannerRoute(ScanMode.DOCUMENT.name, CapturePreset.STANDARD.name)
            }
            if (tab == MainTab.SCAN) {
                launchScanner(ScanMode.DOCUMENT)
            } else {
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = if (selectedMainTab != null) {
                    WindowInsets.safeDrawing
                } else {
                    WindowInsets(0, 0, 0, 0)
                },
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (selectedMainTab != null && !useNavigationRail) {
                        ScanProBottomBar(
                            selectedTab = selectedMainTab,
                            onSelectTab = navigateTopLevel,
                            onScanClick = { launchScanner(ScanMode.DOCUMENT) }
                        )
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (selectedMainTab != null && useNavigationRail) {
                        ScanProNavigationRail(
                            selectedTab = selectedMainTab,
                            onSelectTab = navigateTopLevel,
                            onScanClick = { launchScanner(ScanMode.DOCUMENT) }
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        NavHost(
                            navController = navController,
                            startDestination = HomeRoute,
                            enterTransition = { fadeIn(tween(180)) },
                            exitTransition = { fadeOut(tween(160)) },
                            popEnterTransition = { EnterTransition.None },
                            popExitTransition = { ExitTransition.None }
                        ) {
                            composable<HomeRoute> {
                                HomeScreen(
                                    recentDocuments = allDocuments,
                                    folders = folders,
                                    notifications = notifications,
                                    isInitialLoading = isInitialLoading,
                                    isImportingPdf = isImportingPdf,
                                    onStartScan = launchScanner,
                                    onImportPdfClick = launchPdfImporter,
                                    onImportGalleryClick = launchGalleryPicker,
                                    onQuickOcrClick = { navController.navigate(QuickOcrRoute) },
                                    onOpenFilesTab = { navigateTopLevel(MainTab.FILES) },
                                    onOpenProfileTab = { navigateTopLevel(MainTab.PROFILE) },
                                    onOpenDocument = { id ->
                                        navController.navigate(DocumentViewerRoute(id))
                                    },
                                    onToggleFavorite = mainViewModel::toggleFavorite,
                                    onRenameDocument = mainViewModel::renameDocument,
                                    onMoveDocument = mainViewModel::moveDocumentToFolder,
                                    onShareDocument = mainViewModel::shareDocumentPdf,
                                    onDeleteDocument = mainViewModel::deleteDocument,
                                    onMarkNotificationsRead = mainViewModel::markAllNotificationsRead
                                )
                            }

                            composable<ToolsRoute> {
                                ToolsScreen(
                                    callbacks = ToolsScreenCallbacks(
                                        onIdCards = {
                                            toolsWorkflowViewModel.resetIdCardSession()
                                            navController.navigate(IdCardMakerRoute)
                                        },
                                        onExtractOcr = {
                                            toolsWorkflowViewModel.initSmartTextMode(SmartTextMode.OCR)
                                            navController.navigate(SmartTextToolRoute(SmartTextMode.OCR.name))
                                        },
                                        onIdPhotoMaker = {
                                            navController.navigate(IdPhotoMakerRoute)
                                        },
                                        onFormula = {
                                            toolsWorkflowViewModel.initSmartTextMode(SmartTextMode.FORMULA)
                                            navController.navigate(SmartTextToolRoute(SmartTextMode.FORMULA.name))
                                        },
                                        onPhotoTranslation = {
                                            toolsWorkflowViewModel.initSmartTextMode(SmartTextMode.TRANSLATE)
                                            navController.navigate(SmartTextToolRoute(SmartTextMode.TRANSLATE.name))
                                        },
                                        onBook = { launchScannerPreset(ScanMode.DOCUMENT, CapturePreset.BOOK) },
                                        onSlides = { launchScannerPreset(ScanMode.DOCUMENT, CapturePreset.SLIDES) },
                                        onWhiteboard = { launchScannerPreset(ScanMode.DOCUMENT, CapturePreset.WHITEBOARD) },
                                        onTimestamp = { launchScannerPreset(ScanMode.DOCUMENT, CapturePreset.TIMESTAMP) },
                                        onImportImages = { importImagesMultipleLauncher.launch("image/*") },
                                        onImportFiles = launchPdfImporter,
                                        onToWord = {
                                            toolsWorkflowViewModel.initConvertTool(ConvertToolKind.TO_WORD)
                                            navController.navigate(PdfConvertToolRoute(ConvertToolKind.TO_WORD.name))
                                        },
                                        onToExcel = {
                                            toolsWorkflowViewModel.initConvertTool(ConvertToolKind.TO_EXCEL)
                                            navController.navigate(PdfConvertToolRoute(ConvertToolKind.TO_EXCEL.name))
                                        },
                                        onToPpt = {
                                            toolsWorkflowViewModel.initConvertTool(ConvertToolKind.TO_PPT)
                                            navController.navigate(PdfConvertToolRoute(ConvertToolKind.TO_PPT.name))
                                        },
                                        onPdfToImages = {
                                            toolsWorkflowViewModel.initConvertTool(ConvertToolKind.PDF_TO_IMAGES)
                                            navController.navigate(PdfConvertToolRoute(ConvertToolKind.PDF_TO_IMAGES.name))
                                        },
                                        onPdfToLongImage = {
                                            toolsWorkflowViewModel.initConvertTool(ConvertToolKind.PDF_TO_LONG_IMAGE)
                                            navController.navigate(PdfConvertToolRoute(ConvertToolKind.PDF_TO_LONG_IMAGE.name))
                                        },
                                        onSign = {
                                            toolsWorkflowViewModel.resetSignState()
                                            navController.navigate(PdfSignRoute)
                                        },
                                        onAddWatermark = {
                                            toolsWorkflowViewModel.resetWatermarkState()
                                            navController.navigate(PdfWatermarkRoute)
                                        },
                                        onSmartErase = {
                                            toolsWorkflowViewModel.initImageCleanTool(ImageCleanToolKind.SMART_ERASE)
                                            navController.navigate(ImageCleanRestoreRoute(ImageCleanToolKind.SMART_ERASE.name))
                                        },
                                        onEraseMarks = {
                                            toolsWorkflowViewModel.initImageCleanTool(ImageCleanToolKind.ERASE_MARKS)
                                            navController.navigate(ImageCleanRestoreRoute(ImageCleanToolKind.ERASE_MARKS.name))
                                        },
                                        onRestorePhoto = {
                                            toolsWorkflowViewModel.initImageCleanTool(ImageCleanToolKind.RESTORE_PHOTO)
                                            navController.navigate(ImageCleanRestoreRoute(ImageCleanToolKind.RESTORE_PHOTO.name))
                                        },
                                        onMergeFiles = {
                                            toolsWorkflowViewModel.initOrganizer(PdfOrganizerKind.MERGE)
                                            navController.navigate(PdfOrganizerRoute(PdfOrganizerKind.MERGE.name))
                                        },
                                        onExtractPdfPages = {
                                            toolsWorkflowViewModel.initOrganizer(PdfOrganizerKind.EXTRACT_PAGES)
                                            navController.navigate(PdfOrganizerRoute(PdfOrganizerKind.EXTRACT_PAGES.name))
                                        },
                                        onReorderPages = {
                                            toolsWorkflowViewModel.initOrganizer(PdfOrganizerKind.REORDER_PAGES)
                                            navController.navigate(PdfOrganizerRoute(PdfOrganizerKind.REORDER_PAGES.name))
                                        },
                                        onLockPassword = {
                                            toolsWorkflowViewModel.initSecurityOrCompress(PdfSecurityKind.LOCK_PASSWORD)
                                            navController.navigate(PdfSecurityCompressRoute(PdfSecurityKind.LOCK_PASSWORD.name))
                                        },
                                        onCompress = {
                                            toolsWorkflowViewModel.initSecurityOrCompress(PdfSecurityKind.COMPRESS)
                                            navController.navigate(PdfSecurityCompressRoute(PdfSecurityKind.COMPRESS.name))
                                        }
                                    )
                                )
                            }

                            composable<FilesRoute> {
                                FilesScreen(
                                    documents = filteredDocuments,
                                    folders = folders,
                                    filterState = filesFilter,
                                    isLoading = isInitialLoading,
                                    onSearchChange = mainViewModel::updateSearchQuery,
                                    onSelectFolder = mainViewModel::selectFolderFilter,
                                    onToggleFavorites = mainViewModel::toggleFavoritesFilter,
                                    onSelectSort = mainViewModel::updateSort,
                                    onCreateFolder = mainViewModel::createFolder,
                                    onOpenDocument = { id ->
                                        navController.navigate(DocumentViewerRoute(id))
                                    },
                                    onToggleFavorite = mainViewModel::toggleFavorite,
                                    onRenameDocument = mainViewModel::renameDocument,
                                    onMoveDocument = mainViewModel::moveDocumentToFolder,
                                    onShareDocument = mainViewModel::shareDocumentPdf,
                                    onDeleteDocument = mainViewModel::deleteDocument,
                                    onScanClick = { launchScanner(ScanMode.DOCUMENT) },
                                    onImportGalleryClick = launchGalleryPicker,
                                    onImportPdfClick = launchPdfImporter
                                )
                            }

                            composable<ProfileRoute> {
                                ProfileScreen(
                                    preferences = preferences,
                                    documentCount = allDocuments.size,
                                    folderCount = folders.size,
                                    storageStats = storageStats,
                                    onThemeModeChange = mainViewModel::setThemeMode,
                                    onDefaultPdfSizeChange = mainViewModel::setDefaultPdfPageSize,
                                    onDefaultFilterChange = mainViewModel::setDefaultScanFilter,
                                    onDefaultOcrScriptChange = mainViewModel::setDefaultOcrScript,
                                    onAutoRunOcrChange = mainViewModel::setAutoRunOcr,
                                    onClearCache = mainViewModel::clearTempCache
                                )
                            }

                            composable<ScannerRoute> { backStack ->
                                val route = backStack.toRoute<ScannerRoute>()
                                val mode = runCatching { ScanMode.valueOf(route.initialMode) }
                                    .getOrDefault(ScanMode.DOCUMENT)
                                val preset = runCatching { CapturePreset.valueOf(route.initialPreset) }
                                    .getOrDefault(CapturePreset.STANDARD)
                                LaunchedEffect(mode, preset) {
                                    if (scanSessionViewModel.uiState.value.pages.isEmpty()) {
                                        scanSessionViewModel.setScanMode(mode)
                                        scanSessionViewModel.setCapturePreset(preset)
                                    }
                                }
                                ScannerScreen(
                                    scanViewModel = scanSessionViewModel,
                                    onBack = {
                                        scanSessionViewModel.clearSession()
                                        navController.popBackStack()
                                    },
                                    onOpenEditor = {
                                        navController.navigate(ScanEditorRoute) {
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }

                            composable<ScanEditorRoute> {
                                ScanEditorScreen(
                                    scanViewModel = scanSessionViewModel,
                                    folders = folders,
                                    preferences = preferences,
                                    onBack = { navController.popBackStack() },
                                    onAddMorePages = {
                                        val previousIsScanner = navController.previousBackStackEntry
                                            ?.destination?.hasRoute<ScannerRoute>() == true
                                        if (previousIsScanner) {
                                            navController.popBackStack()
                                        } else {
                                            val st = scanSessionViewModel.uiState.value
                                            navController.navigate(
                                                ScannerRoute(st.scanMode.name, st.capturePreset.name)
                                            )
                                        }
                                    },
                                    onRetakePage = {
                                        val previousIsScanner = navController.previousBackStackEntry
                                            ?.destination?.hasRoute<ScannerRoute>() == true
                                        if (previousIsScanner) {
                                            navController.popBackStack()
                                        } else {
                                            val st = scanSessionViewModel.uiState.value
                                            navController.navigate(
                                                ScannerRoute(st.scanMode.name, st.capturePreset.name)
                                            )
                                        }
                                    },
                                    onExportSuccess = { savedDoc ->
                                        mainViewModel.addNotification(
                                            title = "PDF Exported",
                                            message = "\"${savedDoc.title}\" (${savedDoc.pageCount} page(s)) saved to your Files vault."
                                        )
                                        mainViewModel.refreshStorageStats()
                                        navController.navigate(DocumentViewerRoute(savedDoc.id)) {
                                            popUpTo(HomeRoute) { inclusive = false }
                                        }
                                    }
                                )
                            }

                            composable<DocumentViewerRoute> { backStack ->
                                val route = backStack.toRoute<DocumentViewerRoute>()
                                val viewerViewModel: DocumentViewerViewModel = viewModel(
                                    key = "viewer_${route.documentId}",
                                    factory = DocumentViewerViewModel.Factory(route.documentId, appContainer)
                                )
                                DocumentViewerScreen(
                                    viewModel = viewerViewModel,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<QuickOcrRoute> {
                                QuickOcrScreen(
                                    uiState = quickOcrState,
                                    onPickImage = { uri ->
                                        mainViewModel.runQuickOcrOnUri(uri, quickOcrState.selectedScript)
                                    },
                                    onSelectScript = mainViewModel::changeQuickOcrScript,
                                    onExportText = mainViewModel::exportQuickOcrText,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<SmartTextToolRoute> { backStack ->
                                val route = backStack.toRoute<SmartTextToolRoute>()
                                LaunchedEffect(route.initialMode) {
                                    val mode = runCatching { SmartTextMode.valueOf(route.initialMode) }
                                        .getOrDefault(SmartTextMode.OCR)
                                    toolsWorkflowViewModel.initSmartTextMode(mode)
                                }
                                SmartTextToolScreen(
                                    uiState = smartTextState,
                                    recentDocuments = allDocuments,
                                    createCameraCaptureUri = toolsWorkflowViewModel::createCameraCaptureUri,
                                    onSelectMode = toolsWorkflowViewModel::initSmartTextMode,
                                    onSelectScript = toolsWorkflowViewModel::setSmartTextScript,
                                    onSelectLanguage = toolsWorkflowViewModel::setTranslationLanguage,
                                    onPickImageUri = toolsWorkflowViewModel::processSmartTextUri,
                                    onPickPdfDocument = toolsWorkflowViewModel::processSmartTextPdf,
                                    onExportTxt = toolsWorkflowViewModel::exportSmartTextTxt,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<IdCardMakerRoute> {
                                IdCardMakerScreen(
                                    uiState = idCardState,
                                    createCameraCaptureUri = toolsWorkflowViewModel::createCameraCaptureUri,
                                    onSideCapturedOrPicked = toolsWorkflowViewModel::setIdCardSideUri,
                                    onOpenInEditor = { a4Bitmap ->
                                        scanSessionViewModel.openPreparedBitmapInEditor(
                                            bitmap = a4Bitmap,
                                            mode = ScanMode.ID_CARD,
                                            diagnosticLabel = "ID Card Front & Back A4 Layout"
                                        ) {
                                            navController.navigate(ScanEditorRoute)
                                        }
                                    },
                                    onSaveA4PdfDirectly = toolsWorkflowViewModel::saveIdCardA4Directly,
                                    onDocumentSaved = { savedDoc ->
                                        mainViewModel.refreshStorageStats()
                                        navController.navigate(DocumentViewerRoute(savedDoc.id)) {
                                            popUpTo(ToolsRoute) { inclusive = false }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<IdPhotoMakerRoute> {
                                IdPhotoMakerScreen(
                                    uiState = idPhotoState,
                                    createCameraCaptureUri = toolsWorkflowViewModel::createCameraCaptureUri,
                                    onImageSelected = toolsWorkflowViewModel::setIdPhotoUri,
                                    onOptionsChanged = toolsWorkflowViewModel::updateIdPhotoOptions,
                                    onSaveToGallery = toolsWorkflowViewModel::saveIdPhotoToGallery,
                                    onOpenInEditor = { photoBmp ->
                                        scanSessionViewModel.openPreparedBitmapInEditor(
                                            bitmap = photoBmp,
                                            mode = ScanMode.DOCUMENT,
                                            diagnosticLabel = "Passport / ID Photo Ready for PDF"
                                        ) {
                                            navController.navigate(ScanEditorRoute)
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PdfConvertToolRoute> {
                                PdfConvertToolScreen(
                                    uiState = convertState,
                                    recentDocuments = allDocuments,
                                    onSelectVaultDoc = toolsWorkflowViewModel::selectConvertPdfFromDoc,
                                    onPickDevicePdf = toolsWorkflowViewModel::selectConvertPdfFromUri,
                                    onPickImageForOffice = toolsWorkflowViewModel::convertImageDirectlyToOffice,
                                    onRunConversion = toolsWorkflowViewModel::runPdfConversion,
                                    onShareImages = toolsWorkflowViewModel::shareConvertedImages,
                                    onShareOffice = toolsWorkflowViewModel::shareConvertedOfficeFile,
                                    onOpenOffice = {
                                        if (!toolsWorkflowViewModel.openConvertedOfficeFile()) {
                                            uiScope.launch {
                                                snackbarHostState.showSnackbar("No viewer app installed; use Share instead")
                                            }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PdfSignRoute> {
                                PdfSignScreen(
                                    uiState = signState,
                                    recentDocuments = allDocuments,
                                    onSelectVaultDoc = { doc ->
                                        toolsWorkflowViewModel.loadPdfForSign(java.io.File(doc.pdfPath), doc.title)
                                    },
                                    onPickDevicePdf = toolsWorkflowViewModel::loadPdfUriForSign,
                                    onSelectPage = toolsWorkflowViewModel::selectSignPage,
                                    onSignatureCreated = toolsWorkflowViewModel::setSignatureBitmap,
                                    onMoveSignature = toolsWorkflowViewModel::updateSignaturePlacement,
                                    onScaleSignature = toolsWorkflowViewModel::setSignatureScale,
                                    onSaveSignedPdf = toolsWorkflowViewModel::saveSignedPdf,
                                    onDocumentSaved = { savedDoc ->
                                        mainViewModel.refreshStorageStats()
                                        navController.navigate(DocumentViewerRoute(savedDoc.id)) {
                                            popUpTo(ToolsRoute) { inclusive = false }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PdfWatermarkRoute> {
                                PdfWatermarkScreen(
                                    uiState = watermarkState,
                                    recentDocuments = allDocuments,
                                    onSelectVaultDoc = { doc ->
                                        toolsWorkflowViewModel.loadPdfForWatermark(java.io.File(doc.pdfPath), doc.title)
                                    },
                                    onPickDevicePdf = toolsWorkflowViewModel::loadPdfUriForWatermark,
                                    onUpdateConfig = toolsWorkflowViewModel::updateWatermarkConfig,
                                    onSaveWatermarkedPdf = toolsWorkflowViewModel::applyAndSaveWatermarkedPdf,
                                    onDocumentSaved = { savedDoc ->
                                        mainViewModel.refreshStorageStats()
                                        navController.navigate(DocumentViewerRoute(savedDoc.id)) {
                                            popUpTo(ToolsRoute) { inclusive = false }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<ImageCleanRestoreRoute> {
                                ImageCleanRestoreScreen(
                                    uiState = imageCleanState,
                                    createCameraCaptureUri = toolsWorkflowViewModel::createCameraCaptureUri,
                                    onPickImage = toolsWorkflowViewModel::loadImageForClean,
                                    onAddStroke = toolsWorkflowViewModel::addBrushStroke,
                                    onUndoStroke = toolsWorkflowViewModel::undoBrushStroke,
                                    onClearStrokes = toolsWorkflowViewModel::clearBrushStrokes,
                                    onBrushSizeChange = toolsWorkflowViewModel::setCleanBrushSize,
                                    onRestoreStrengthChange = toolsWorkflowViewModel::setRestoreStrength,
                                    onApplyEffect = toolsWorkflowViewModel::applyImageCleanOrRestore,
                                    onSaveToGallery = toolsWorkflowViewModel::saveCleanedImageToGallery,
                                    onOpenInEditor = { bmp ->
                                        scanSessionViewModel.openPreparedBitmapInEditor(
                                            bitmap = bmp,
                                            mode = ScanMode.DOCUMENT,
                                            diagnosticLabel = "Cleaned / Restored Image"
                                        ) {
                                            navController.navigate(ScanEditorRoute)
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PdfOrganizerRoute> {
                                PdfOrganizerScreen(
                                    uiState = organizerState,
                                    recentDocuments = allDocuments,
                                    onAddMergeVaultDoc = toolsWorkflowViewModel::addDocumentToMerge,
                                    onAddMergeUri = toolsWorkflowViewModel::addUriToMerge,
                                    onMoveMergeItem = toolsWorkflowViewModel::moveMergeItem,
                                    onRemoveMergeItem = toolsWorkflowViewModel::removeMergeItem,
                                    onExecuteMerge = toolsWorkflowViewModel::executeMergePdfs,
                                    onSelectOrganizeVaultDoc = { doc ->
                                        toolsWorkflowViewModel.loadPdfForPageOrganize(java.io.File(doc.pdfPath), doc.title)
                                    },
                                    onPickOrganizeUri = toolsWorkflowViewModel::loadPdfUriForPageOrganize,
                                    onToggleExtractPage = toolsWorkflowViewModel::toggleExtractPageSelection,
                                    onMovePage = toolsWorkflowViewModel::movePageThumbnail,
                                    onRemovePage = toolsWorkflowViewModel::removePageThumbnail,
                                    onExecuteExtractOrReorder = toolsWorkflowViewModel::executeExtractOrReorder,
                                    onDocumentSaved = { savedDoc ->
                                        mainViewModel.refreshStorageStats()
                                        navController.navigate(DocumentViewerRoute(savedDoc.id)) {
                                            popUpTo(ToolsRoute) { inclusive = false }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PdfSecurityCompressRoute> {
                                PdfSecurityCompressScreen(
                                    uiState = securityState,
                                    recentDocuments = allDocuments,
                                    onSelectVaultDoc = { doc ->
                                        toolsWorkflowViewModel.selectPdfForSecurityOrCompress(
                                            java.io.File(doc.pdfPath),
                                            doc.title
                                        )
                                    },
                                    onPickDevicePdf = toolsWorkflowViewModel::selectPdfUriForSecurityOrCompress,
                                    onSelectCompressionLevel = toolsWorkflowViewModel::setCompressionLevel,
                                    onLockPdf = { pwd ->
                                        toolsWorkflowViewModel.lockPdfWithPassword(pwd)
                                        mainViewModel.refreshStorageStats()
                                    },
                                    onCompressPdf = toolsWorkflowViewModel::compressPdfDocument,
                                    onShareFile = toolsWorkflowViewModel::sharePdfFile,
                                    onDocumentSaved = { savedDoc ->
                                        mainViewModel.refreshStorageStats()
                                        navController.navigate(DocumentViewerRoute(savedDoc.id)) {
                                            popUpTo(ToolsRoute) { inclusive = false }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }

            AiProcessingOverlay(
                visible = scanSessionUiState.isProcessingCapture,
                message = scanSessionUiState.processingMessage
            )
        }
    }
}

@Composable
private fun AiProcessingOverlay(
    visible: Boolean,
    message: String
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(180))
    ) {
        val blockingInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    interactionSource = blockingInteraction,
                    indication = null,
                    onClick = {}
                )
                .testTag("ai_processing_overlay"),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .padding(24.dp)
                    .widthIn(min = 240.dp, max = 320.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(16.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 3.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Icon(
                            imageVector = Icons.Filled.AutoFixHigh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Detecting outer edges and enhancing page clarity",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
