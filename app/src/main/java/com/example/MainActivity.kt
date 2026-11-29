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
import com.example.domain.model.ScanMode
import com.example.service.ai.configureAppCheck
import com.example.service.scanner.OpenCvInitializer
import com.example.ui.components.MainTab
import com.example.ui.components.ScanProBottomBar
import com.example.ui.components.ScanProNavigationRail
import com.example.ui.navigation.DocumentViewerRoute
import com.example.ui.navigation.FilesRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.ProfileRoute
import com.example.ui.navigation.QuickOcrRoute
import com.example.ui.navigation.ScanEditorRoute
import com.example.ui.navigation.ScannerRoute
import com.example.ui.navigation.ToolsRoute
import com.example.ui.screens.DocumentViewerScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.QuickOcrScreen
import com.example.ui.screens.ScanEditorScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.ScanProTheme
import com.example.ui.viewmodel.DocumentViewerViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.ScanSessionViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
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

    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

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
            scanSessionViewModel.startSession(ScanMode.DOCUMENT, clearExisting = true)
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

    val launchScanner: (ScanMode) -> Unit = { mode ->
        scanSessionViewModel.startSession(mode = mode, clearExisting = true)
        navController.navigate(ScannerRoute(mode.name))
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
                MainTab.SCAN -> ScannerRoute(ScanMode.DOCUMENT.name)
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
                                    onStartScan = launchScanner,
                                    onImageToPdf = launchGalleryPicker,
                                    onImportPdf = launchPdfImporter,
                                    onExtractOcr = { navController.navigate(QuickOcrRoute) }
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
                                LaunchedEffect(mode) {
                                    if (scanSessionViewModel.uiState.value.pages.isEmpty()) {
                                        scanSessionViewModel.setScanMode(mode)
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
                                    onBack = {
                                        navController.popBackStack()
                                    },
                                    onAddMorePages = {
                                        val previousIsScanner = navController.previousBackStackEntry
                                            ?.destination?.hasRoute<ScannerRoute>() == true
                                        if (previousIsScanner) {
                                            navController.popBackStack()
                                        } else {
                                            navController.navigate(
                                                ScannerRoute(scanSessionViewModel.uiState.value.scanMode.name)
                                            )
                                        }
                                    },
                                    onRetakePage = {
                                        val previousIsScanner = navController.previousBackStackEntry
                                            ?.destination?.hasRoute<ScannerRoute>() == true
                                        if (previousIsScanner) {
                                            navController.popBackStack()
                                        } else {
                                            navController.navigate(
                                                ScannerRoute(scanSessionViewModel.uiState.value.scanMode.name)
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
