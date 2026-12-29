package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.settings.DefaultBrowser
import app.simplifymy.browser.core.settings.ToolbarPosition
import app.simplifymy.browser.feature.addons.AddonsScreen
import app.simplifymy.browser.feature.addons.AddonsViewModel
import app.simplifymy.browser.feature.addons.ExtensionPopup
import app.simplifymy.browser.feature.addons.ExtensionPrompt
import app.simplifymy.browser.feature.importexport.ImportTabsScreen
import app.simplifymy.browser.feature.library.LibraryScreen
import app.simplifymy.browser.feature.library.LibrarySection
import app.simplifymy.browser.feature.library.LibraryViewModel
import app.simplifymy.browser.feature.settings.SettingsScreen
import app.simplifymy.browser.feature.settings.SettingsViewModel
import app.simplifymy.browser.feature.speeddial.SpeedDialScreen
import app.simplifymy.browser.feature.tabgroups.CustomPreviewCropOverlay
import app.simplifymy.browser.feature.tabgroups.OffscreenPreviewRenderer
import app.simplifymy.browser.feature.tabgroups.QuickSaveGroupSheet
import app.simplifymy.browser.feature.tabgroups.TabGroupsViewModel
import app.simplifymy.browser.feature.tabs.TabSwitcherMode
import app.simplifymy.browser.feature.tabs.TabSwitcherScreen
import app.simplifymy.browser.ui.component.Snackbar
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Motion
import app.simplifymy.browser.ui.theme.ThemeMode
import app.simplifymy.browser.ui.theme.enterTween
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.EngineView
import mozilla.components.support.ktx.android.content.share

private val EXTENSIONS_SHORTCUTS = setOf("addons", "about:addons")
private val NOTICE_OFFSET = 112.dp

@OptIn(ExperimentalLayoutApi::class)
private val ChromeInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing.exclude(WindowInsets.ime).union(WindowInsets.imeAnimationTarget)

private class Notice(val text: String, val opensDownloads: Boolean = false)

enum class Overlay(val section: LibrarySection? = null) {
    None,
    Groups,
    Tabs,
    Import,
    Extensions,
    Bookmarks(LibrarySection.Bookmarks),
    History(LibrarySection.History),
    Downloads(LibrarySection.Downloads),
    Settings,
}

private data class CropTarget(
    val savedTabId: String?,
    val title: String,
    val url: String,
    val bitmap: Bitmap,
)

@Composable
fun BrowserScreen(engineView: EngineView, pageView: SwipeRefreshLayout) {
    val viewModel: BrowserViewModel = viewModel(factory = BrowserViewModel.Factory)
    val addons: AddonsViewModel = viewModel(factory = AddonsViewModel.Factory)
    val groupsViewModel: TabGroupsViewModel = viewModel(factory = TabGroupsViewModel.Factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val progress = viewModel.progress.collectAsStateWithLifecycle()
    val extensionActions = viewModel.extensionActions.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val prompt by addons.prompt.collectAsStateWithLifecycle()
    val popup by addons.popup.collectAsStateWithLifecycle()
    val groups by groupsViewModel.groups.collectAsStateWithLifecycle()
    val renderQueue by groupsViewModel.renderQueue.collectAsStateWithLifecycle()
    val offerDefaultBrowser by viewModel.showDefaultBrowserOffer.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val pendingImport by context.components.pendingImportPayload.collectAsState()

    var offeringDefaultBrowser by rememberSaveable { mutableStateOf(false) }
    val defaultBrowserRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    var overlay by remember { mutableStateOf(Overlay.None) }
    var notice by remember { mutableStateOf<Notice?>(null) }

    // Quick-Save & Custom Preview states
    var showQuickSave by remember { mutableStateOf(false) }
    var quickSaveBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cropTarget by remember { mutableStateOf<CropTarget?>(null) }
    var photoPickerTarget by remember { mutableStateOf<SavedTabEntity?>(null) }
    var photoPickerForCurrentPage by remember { mutableStateOf(false) }

    val pickPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = photoPickerTarget
        if (target != null) {
            photoPickerTarget = null
            groupsViewModel.saveCustomImage(target.id, uri) { ok ->
                notice = Notice(if (ok) "Custom preview photo saved" else "Couldn't load photo")
            }
        } else if (photoPickerForCurrentPage && state.url.isNotEmpty()) {
            photoPickerForCurrentPage = false
            groupsViewModel.ensureSavedTab(state.url, state.title, state.selectedTabId) { saved ->
                groupsViewModel.saveCustomImage(saved.id, uri) { ok ->
                    notice = Notice(if (ok) "Custom preview photo saved" else "Couldn't load photo")
                }
            }
        }
    }

    val currentGroupIds by remember(state.url) {
        if (state.url.isEmpty()) flowOf(emptyList()) else groupsViewModel.observeGroupIdsForUrl(state.url)
    }.collectAsState(initial = emptyList())

    val close = { overlay = Overlay.None }

    // Auto-open Import screen if user shared multiple URLs or an HTML/JSON file from Chrome/Edge Android.
    LaunchedEffect(pendingImport) {
        if (!pendingImport.isNullOrBlank()) {
            overlay = Overlay.Import
        }
    }

    val openQuickSave: () -> Unit = {
        if (state.url.isNotEmpty() && !state.private) {
            context.components.tabThumbnails.capture(engineView, context.components.store) { bmp ->
                quickSaveBitmap = bmp
                showQuickSave = true
            }
        }
    }

    val pinCurrentViewNow: () -> Unit = {
        if (state.url.isNotEmpty() && !state.private) {
            context.components.tabThumbnails.capture(engineView, context.components.store) { bmp ->
                if (bmp != null) {
                    groupsViewModel.ensureSavedTab(state.url, state.title, state.selectedTabId) { saved ->
                        groupsViewModel.pinViewportPreview(saved.id, bmp) { ok ->
                            notice = Notice(if (ok) "Pinned exact view as permanent preview" else "Failed to pin preview")
                        }
                    }
                }
            }
        }
    }

    val menuActions = MenuActions(
        newTab = {
            viewModel.captureThumbnail(engineView)
            viewModel.newTab(it)
        },
        open = { overlay = it },
        pinPreview = pinCurrentViewNow,
        forward = viewModel::goForward,
        savePage = viewModel::savePage,
        mobileView = viewModel::setMobileView,
        toggleBookmark = viewModel::toggleBookmark,
        share = { context.share(state.url) },
        reload = viewModel::reload,
        exit = { activity?.finishAndRemoveTask() },
    )

    val started = stringResource(R.string.download_started)
    val finished = stringResource(R.string.download_finished)
    LaunchedEffect(viewModel) {
        viewModel.downloadNotices.collect {
            val text = when (it) {
                is DownloadNotice.Started -> started.format(it.fileName)
                is DownloadNotice.Finished -> finished.format(it.fileName)
            }
            notice = Notice(text, opensDownloads = true)
        }
    }
    LaunchedEffect(viewModel) { viewModel.linkOpened.collect { overlay = Overlay.None } }
    LaunchedEffect(prompt != null || popup != null) { viewModel.setDialogVisible(prompt != null || popup != null) }
    LaunchedEffect(offerDefaultBrowser) {
        if (offerDefaultBrowser) {
            offeringDefaultBrowser = true
            viewModel.onDefaultBrowserOfferShown()
        }
    }
    LaunchedEffect(settings.themeMode) { AppCompatDelegate.setDefaultNightMode(settings.themeMode.nightMode()) }

    BrowserTheme(
        mode = if (state.private) ThemeMode.Black else settings.themeMode,
        accent = settings.accent,
        contrast = settings.contrast,
        corners = settings.corners,
        family = settings.font,
        textScale = settings.textScale,
        menuDensity = settings.menuDensity,
        oneHanded = settings.oneHanded,
    ) {
        SystemBars()
        Box(Modifier.fillMaxSize()) {
            // Offscreen GeckoView hydrator mounted ONLY while actively rendering queued previews.
            if (renderQueue.isNotEmpty()) {
                OffscreenPreviewRenderer(queue = renderQueue)
            }

            BrowserChrome(
                state = state,
                showTabStrip = settings.showTabStrip,
                hideOnScroll = settings.hideToolbarOnScroll,
                progress = { progress.value },
                extensionActions = { extensionActions.value },
                viewModel = viewModel,
                engineView = engineView,
                pageView = pageView,
                menuActions = menuActions,
                savedGroupCount = currentGroupIds.size,
                onQuickSave = openQuickSave,
                onTabs = {
                    viewModel.captureThumbnail(engineView)
                    overlay = Overlay.Tabs
                },
                onSubmit = {
                    if (it.trim().lowercase() in EXTENSIONS_SHORTCUTS) overlay = Overlay.Extensions else viewModel.submit(it)
                },
            )

            when (overlay) {
                Overlay.None -> Unit
                Overlay.Groups, Overlay.Tabs -> TabSwitcherScreen(
                    normalTabs = state.normalTabs,
                    privateTabs = state.privateTabs,
                    selectedId = state.selectedTabId,
                    startMode = when {
                        overlay == Overlay.Groups -> TabSwitcherMode.Groups
                        state.private -> TabSwitcherMode.Private
                        else -> TabSwitcherMode.Tabs
                    },
                    groupsViewModel = groupsViewModel,
                    currentLiveUrl = state.url,
                    onSelect = { viewModel.selectTab(it); close() },
                    onClose = viewModel::closeTab,
                    onNewTab = { viewModel.newTab(it); close() },
                    onOpenGroupUrl = { url, newTab, _ ->
                        if (newTab) {
                            context.components.tabsUseCases.addTab(url, selectTab = true)
                        } else {
                            viewModel.open(url)
                        }
                        close()
                    },
                    onCropSavedTab = { savedTab ->
                        scope.launch {
                            val full = groupsViewModel.loadFullPreviewForCrop(savedTab.previewKey)
                            if (full != null) {
                                cropTarget = CropTarget(savedTab.id, savedTab.title, savedTab.url, full)
                            } else {
                                notice = Notice("Open this page or refresh preview first to crop")
                            }
                        }
                    },
                    onPickPhotoForSavedTab = { savedTab ->
                        photoPickerTarget = savedTab
                        pickPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onPinCurrentViewForSavedTab = { savedTab ->
                        context.components.tabThumbnails.capture(engineView, context.components.store) { bmp ->
                            if (bmp != null) {
                                groupsViewModel.pinViewportPreview(savedTab.id, bmp) { ok ->
                                    notice = Notice(if (ok) "Pinned current view" else "Failed to pin view")
                                }
                            }
                        }
                    },
                    onOpenImport = { overlay = Overlay.Import },
                    onNotice = { notice = Notice(it) },
                    onDismiss = close,
                )
                Overlay.Import -> ImportTabsScreen(
                    groupsViewModel = groupsViewModel,
                    initialPayload = pendingImport,
                    onConsumeInitialPayload = { context.components.pendingImportPayload.value = null },
                    onImported = { gCount, tCount ->
                        notice = Notice("Imported $tCount tab(s) into $gCount group(s). Fetching previews…")
                        overlay = Overlay.Groups
                    },
                    onBack = { overlay = Overlay.Groups },
                )
                Overlay.Extensions -> AddonsScreen(addons, close)
                Overlay.Settings -> SettingsScreen(
                    viewModel = viewModel(factory = SettingsViewModel.Factory),
                    onOpenUrl = { viewModel.newTab(false); viewModel.open(it); close() },
                    onOpenImport = { overlay = Overlay.Import },
                    onBack = close,
                )
                else -> LibraryScreen(
                    viewModel = viewModel(factory = LibraryViewModel.Factory),
                    start = overlay.section!!,
                    onOpen = { viewModel.open(it); close() },
                    onNotice = { notice = Notice(it) },
                    onBack = close,
                )
            }

            if (showQuickSave) {
                QuickSaveGroupSheet(
                    url = state.url,
                    title = state.title,
                    previewBitmap = quickSaveBitmap,
                    groups = groups,
                    initialSelectedIds = currentGroupIds.toSet(),
                    onPinCurrentView = {
                        context.components.tabThumbnails.capture(engineView, context.components.store) { bmp ->
                            if (bmp != null) quickSaveBitmap = bmp
                        }
                    },
                    onCropPreview = {
                        val bmp = quickSaveBitmap
                        if (bmp != null) {
                            showQuickSave = false
                            cropTarget = CropTarget(null, state.title, state.url, bmp)
                        }
                    },
                    onPickPhoto = {
                        showQuickSave = false
                        photoPickerForCurrentPage = true
                        pickPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onCreateGroup = { name, color, cb ->
                        groupsViewModel.createGroup(name, color) { created -> cb(created.id) }
                    },
                    onSave = { selectedIds, pinView ->
                        groupsViewModel.savePageToGroups(
                            url = state.url,
                            title = state.title,
                            liveTabId = state.selectedTabId,
                            selectedGroupIds = selectedIds,
                            liveBitmap = quickSaveBitmap,
                            pinCurrentView = pinView,
                        ) {
                            val msg = when {
                                selectedIds.isEmpty() -> "Removed from Tab Groups"
                                pinView -> "Saved to ${selectedIds.size} group(s) with pinned view"
                                else -> "Saved to ${selectedIds.size} group(s)"
                            }
                            notice = Notice(msg)
                        }
                        showQuickSave = false
                    },
                    onDismiss = { showQuickSave = false },
                )
            }

            cropTarget?.let { target ->
                CustomPreviewCropOverlay(
                    bitmap = target.bitmap,
                    title = target.title,
                    onSave = { l, t, r, b ->
                        val savedId = target.savedTabId
                        if (savedId != null) {
                            groupsViewModel.saveCroppedPreview(savedId, target.bitmap, l, t, r, b) { ok ->
                                notice = Notice(if (ok) "Custom cropped preview saved" else "Crop failed")
                            }
                        } else {
                            groupsViewModel.ensureSavedTab(target.url, target.title, state.selectedTabId) { saved ->
                                groupsViewModel.saveCroppedPreview(saved.id, target.bitmap, l, t, r, b) { ok ->
                                    notice = Notice(if (ok) "Custom cropped preview saved" else "Crop failed")
                                }
                            }
                        }
                        cropTarget = null
                    },
                    onCancel = { cropTarget = null },
                )
            }

            prompt?.let { ExtensionPrompt(it, addons) { text -> notice = Notice(text) } }
            notice?.let { current ->
                Snackbar(
                    text = current.text,
                    onDone = { notice = null },
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = NOTICE_OFFSET),
                    onClick = { overlay = Overlay.Downloads }.takeIf { current.opensDownloads },
                )
            }
            popup?.let { extension -> ExtensionPopup(extension) { addons.closePopup(extension) } }
            if (offeringDefaultBrowser) {
                DefaultBrowserOffer(
                    onMakeDefault = {
                        offeringDefaultBrowser = false
                        defaultBrowserRequest.launch(DefaultBrowser.requestIntent(context))
                    },
                    onDismiss = { offeringDefaultBrowser = false },
                )
            }
        }
    }
}

@Composable
private fun BrowserChrome(
    state: BrowserUiState,
    showTabStrip: Boolean,
    hideOnScroll: Boolean,
    progress: () -> Float,
    extensionActions: () -> List<ExtensionAction>,
    viewModel: BrowserViewModel,
    engineView: EngineView,
    pageView: SwipeRefreshLayout,
    menuActions: MenuActions,
    savedGroupCount: Int,
    onQuickSave: () -> Unit,
    onTabs: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val top = state.position == ToolbarPosition.Top
    val chrome = rememberChromeVisibility(engineView, hideOnScroll, state.url)
    val showChrome = chrome.present && !state.fullScreen
    var editing by remember { mutableStateOf(false) }
    val completion = viewModel.completion.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    LaunchedEffect(editing) { if (!editing) viewModel.setQuery("") }
    val toolbar = @Composable {
        BrowserToolbar(
            state = state,
            progress = progress,
            onSubmit = onSubmit,
            onStop = viewModel::stopLoading,
            onQuickSave = onQuickSave,
            savedGroupCount = savedGroupCount,
            onTabs = onTabs,
            menu = { BrowserMenu(state, extensionActions, menuActions) },
            editing = editing,
            onEditingChange = { editing = it },
            completion = completion.value,
            onQueryChange = viewModel::setQuery,
            onSelectEngine = viewModel::selectSearchEngine,
        )
    }
    val strip = @Composable {
        TabStrip(
            tabs = state.tabs,
            selectedId = state.selectedTabId,
            onSelect = {
                if (it != state.selectedTabId) viewModel.captureThumbnail(engineView)
                viewModel.selectTab(it)
            },
            onClose = viewModel::closeTab,
            onNewTab = {
                viewModel.captureThumbnail(engineView)
                viewModel.newTab(state.private)
            },
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(BrowserTheme.colors.background)
            .then(if (state.fullScreen) Modifier else Modifier.windowInsetsPadding(ChromeInsets)),
    ) {
        if (top && showChrome) {
            Column(Modifier.graphicsLayer { alpha = chrome.alpha() }) {
                if (showTabStrip) strip()
                toolbar()
            }
        }
        Box(Modifier.weight(1f)) {
            val spinner = BrowserTheme.colors.accent.toArgb()
            val spinnerBackground = BrowserTheme.colors.surface.toArgb()
            AndroidView(
                factory = { pageView },
                update = {
                    it.isEnabled = !state.fullScreen
                    it.setColorSchemeColors(spinner)
                    it.setProgressBackgroundColorSchemeColor(spinnerBackground)
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (state.speedDial) SpeedDialScreen(onOpen = viewModel::open)
            state.pageError?.let { PageErrorView(it, onRetry = viewModel::reload) }
            if (editing && suggestions.isNotEmpty()) {
                SuggestionList(
                    suggestions = suggestions,
                    nearBottom = !top,
                    onPick = { suggestion ->
                        editing = false
                        when (suggestion) {
                            is Suggestion.Page -> viewModel.open(suggestion.url)
                            is Suggestion.Search -> onSubmit(suggestion.text)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().align(if (top) Alignment.TopCenter else Alignment.BottomCenter),
                )
            }
        }
        if (!top && showChrome) {
            Column(Modifier.graphicsLayer { alpha = chrome.alpha() }) {
                toolbar()
                if (showTabStrip) strip()
            }
        }
    }
}

@Composable
private fun SystemBars() {
    val view = LocalView.current
    val light = BrowserTheme.colors.isLight
    val window = LocalActivity.current?.window ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}

private class ChromeVisibility(val present: Boolean, val alpha: () -> Float)

@Composable
private fun rememberChromeVisibility(engineView: EngineView, enabled: Boolean, url: String): ChromeVisibility {
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(enabled, url) {
        hidden = false
        if (enabled) hidden = false
    }
    val alpha = animateFloatAsState(if (hidden) 0f else 1f, enterTween(Motion.TOKEN), label = "chrome")
    return ChromeVisibility(present = !hidden || alpha.value > 0f, alpha = { alpha.value })
}

private fun ThemeMode.nightMode() = when (this) {
    ThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    ThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
    ThemeMode.Dark, ThemeMode.Black -> AppCompatDelegate.MODE_NIGHT_YES
}
