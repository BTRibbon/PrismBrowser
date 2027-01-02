package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.simplifymy.browser.R
import app.simplifymy.browser.SPEED_DIAL_URL
import app.simplifymy.browser.components
import app.simplifymy.browser.core.adblock.AdBlocker
import app.simplifymy.browser.core.manga.BatchTranslateRequest
import app.simplifymy.browser.core.manga.LocalLlamaServerManager
import app.simplifymy.browser.core.manga.MangaTranslatorController
import app.simplifymy.browser.core.manga.MangaTranslatorStatus
import app.simplifymy.browser.core.manga.PcAiConnectionState
import app.simplifymy.browser.core.manga.TranslatedChapterStore
import app.simplifymy.browser.core.network.SiteDnsWarpManager
import app.simplifymy.browser.core.previews.PreviewHydrator
import app.simplifymy.browser.core.settings.SiteNetworkMode
import app.simplifymy.browser.feature.manga.BatchMangaTranslateSheet
import app.simplifymy.browser.feature.manga.MangaQuickControlSheet
import app.simplifymy.browser.feature.manga.TranslatedMangaReaderScreen
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.settings.DefaultBrowser
import app.simplifymy.browser.core.settings.TabStripPosition
import app.simplifymy.browser.core.settings.ToolbarPosition
import app.simplifymy.browser.core.tabgroups.ActiveGroupContext
import app.simplifymy.browser.core.tabgroups.GroupSessionTracker
import app.simplifymy.browser.core.tabgroups.UrlNormalizer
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
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.Snackbar
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.engine.EngineView
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.ktx.android.content.share
import java.io.File
import kotlin.math.roundToInt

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
fun BrowserScreen(engineView: EngineView, pageView: ScrollTrackingSwipeRefreshLayout) {
    val viewModel: BrowserViewModel = viewModel(factory = BrowserViewModel.Factory)
    val addons: AddonsViewModel = viewModel(factory = AddonsViewModel.Factory)
    val groupsViewModel: TabGroupsViewModel = viewModel(factory = TabGroupsViewModel.Factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val progress = viewModel.progress.collectAsStateWithLifecycle()
    val extensionActions = viewModel.extensionActions.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val blockedCount by AdBlocker.blockedCount.collectAsStateWithLifecycle()
    val prompt by addons.prompt.collectAsStateWithLifecycle()
    val popup by addons.popup.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val mangaStatus by context.components.mangaTranslator.status.collectAsStateWithLifecycle()
    val mangaServerState by context.components.mangaTranslator.serverState.collectAsStateWithLifecycle()
    val pcAiState by context.components.pcAiDiscovery.state.collectAsStateWithLifecycle()
    val imageContextRequest by context.components.imageContextMenu.activeRequest.collectAsStateWithLifecycle()
    val batchProgress by context.components.mangaBatchTranslator.progress.collectAsStateWithLifecycle()
    val pendingOpenChapter by context.components.pendingOpenMangaChapterId.collectAsStateWithLifecycle()
    var activeMangaChapterId by remember { mutableStateOf<String?>(null) }
    var activeMangaSavedTab by remember { mutableStateOf<SavedTabEntity?>(null) }
    var activeMangaGroupId by remember { mutableStateOf<String?>(null) }
    var pendingCloseMangaForZoomId by remember { mutableStateOf<Long?>(null) }
    var readerControlsVisible by remember { mutableStateOf(true) }
    var showMangaQuickSheet by remember { mutableStateOf(false) }
    var showSiteDnsPicker by remember { mutableStateOf(false) }
    var dismissedWarpPillHost by remember { mutableStateOf<String?>(null) }
    var batchSheetInfo by remember { mutableStateOf<MangaTranslatorController.ChapterInspectInfo?>(null) }
    val nativeWarpState by context.components.perSiteNetworkRouter.warpState.collectAsStateWithLifecycle()
    val probeResults by context.components.perSiteNetworkRouter.probeResults.collectAsStateWithLifecycle()

    val activeSiteNetworkMode = remember(state.url, settings.globalDns1111Enabled, settings.siteNetworkRulesJson) {
        SiteDnsWarpManager.applyRuntimeDns(
            runtime = context.components.runtime,
            activeUrl = state.url,
            globalDns1111 = settings.globalDns1111Enabled,
            rulesJson = settings.siteNetworkRulesJson,
        )
    }
    LaunchedEffect(Unit) {
        context.components.mangaTranslator.openQuickSheetEvent.collect {
            showMangaQuickSheet = true
        }
    }
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val groups by groupsViewModel.groups.collectAsStateWithLifecycle()
    val groupBindings by context.components.groupSessionTracker.bindings.collectAsStateWithLifecycle()
    val renderQueue by groupsViewModel.renderQueue.collectAsStateWithLifecycle()
    val offerDefaultBrowser by viewModel.showDefaultBrowserOffer.collectAsStateWithLifecycle()

    // Prune dead group bindings ONLY AFTER SessionStorage restore finishes, checking ALL tabs (normal + private)!
    LaunchedEffect(state.normalTabs, state.privateTabs) {
        context.components.tabsRestored.await()
        val aliveIds = context.components.store.state.tabs.map { it.id }.toSet()
        if (aliveIds.isNotEmpty()) {
            context.components.groupSessionTracker.pruneDeadTabs(aliveIds)
        }
    }

    val activeGroupContext = state.selectedTabId?.let { groupBindings[it] }
    val activeGroupEntity = remember(groups, activeGroupContext) {
        activeGroupContext?.groupId?.let { gid -> groups.firstOrNull { it.group.id == gid }?.group }
    }
    val activeGroupTabs by remember(activeGroupContext?.groupId) {
        activeGroupContext?.groupId?.let { groupsViewModel.observeTabsInGroup(it) } ?: flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val activeGroupStripItems = remember(activeGroupTabs) {
        activeGroupTabs.map { entry ->
            TabItem(
                id = entry.tab.id,
                title = entry.tab.title.ifBlank { entry.tab.domain },
                url = entry.tab.url,
                icon = null,
                private = false,
            )
        }
    }
    val looseNormalTabs = remember(state.normalTabs, groupBindings) {
        state.normalTabs.filter { it.id !in groupBindings }
    }
    val activeGroupLiveTabs = remember(state.normalTabs, groupBindings, activeGroupContext) {
        val gid = activeGroupContext?.groupId ?: return@remember emptyList()
        state.normalTabs.filter { groupBindings[it.id]?.groupId == gid }
    }

    // Samsung Internet / Safari style GPU card <-> fullscreen morph state + per-tab card rect memory
    var zoomRequest by remember { mutableStateOf<TabZoomRequest?>(null) }
    var zoomProgress by remember { mutableFloatStateOf(0f) }
    var pendingCloseOverlayForZoomId by remember { mutableStateOf<Long?>(null) }
    var suppressOverlayAnim by remember { mutableStateOf(false) }
    var lastCardRect by remember { mutableStateOf<Rect?>(null) }
    val cardRectsByKey = remember { mutableMapOf<String, Rect>() }
    val pageBoundsRef = remember { arrayOfNulls<Rect>(1) }
    var currentBgColor by remember { mutableStateOf(Color(0xFF0B0B0C)) }
    val morphHiddenKey = zoomRequest?.morphKey?.takeIf {
        val req = zoomRequest
        req != null && (req.expanding || zoomProgress > 0.06f)
    }

    // Continuously persist active non-private tab's EngineSessionState to disk so state survives exit/reboot!
    val activeEngineSessionState = state.selectedTabId?.let { id ->
        context.components.store.state.tabs.firstOrNull { it.id == id }?.engineState?.engineSessionState
    }
    LaunchedEffect(state.selectedTabId, state.private, activeGroupContext?.savedTabId, activeEngineSessionState) {
        if (state.private) return@LaunchedEffect
        val engineState = activeEngineSessionState ?: return@LaunchedEffect
        val diskKey = activeGroupContext?.savedTabId?.takeIf { it.isNotEmpty() } ?: state.selectedTabId ?: return@LaunchedEffect
        context.components.tabStateVault.saveState(diskKey, engineState)
    }

    val pendingImport by context.components.pendingImportPayload.collectAsState()
    val pendingImportFile by context.components.pendingImportFilePath.collectAsState()
    val initialUi = remember { context.components.appSessionState.load() }
    val activeGroupId by groupsViewModel.activeGroupId.collectAsStateWithLifecycle()

    var offeringDefaultBrowser by rememberSaveable { mutableStateOf(false) }
    val defaultBrowserRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    var overlay by remember {
        val start = if (context.components.openedFromLink.value || !pendingImport.isNullOrBlank() || !pendingImportFile.isNullOrBlank()) {
            Overlay.None
        } else {
            when (initialUi.overlayName) {
                "Groups" -> Overlay.Groups
                "Tabs" -> Overlay.Tabs
                else -> Overlay.None
            }
        }
        mutableStateOf(start)
    }
    var lastSwitcherModeName by remember { mutableStateOf(initialUi.switcherModeName) }
    var returnOverlayAfterSettings by remember { mutableStateOf(Overlay.None) }
    var uiRestoreDone by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var manualImmersive by remember { mutableStateOf(false) }

    LaunchedEffect(overlay, state.speedDial) {
        if (overlay != Overlay.None || state.speedDial) manualImmersive = false
    }
    BackHandler(enabled = manualImmersive && overlay == Overlay.None) {
        Haptics.tick(context)
        manualImmersive = false
    }

    // Restore open group ID when cold-starting back into Groups overlay before persisting updates
    LaunchedEffect(Unit) {
        if (overlay == Overlay.Groups && !initialUi.groupId.isNullOrBlank()) {
            groupsViewModel.selectGroup(initialUi.groupId)
        }
        uiRestoreDone = true
    }

    // Persist top-level UI context (None / Groups / Tabs + active group) across force-stops & restarts
    LaunchedEffect(uiRestoreDone, overlay, lastSwitcherModeName, activeGroupId) {
        if (!uiRestoreDone) return@LaunchedEffect
        when (overlay) {
            Overlay.None -> {
                context.components.appSessionState.save(
                    overlayName = Overlay.None.name,
                    switcherModeName = lastSwitcherModeName,
                    groupId = if (lastSwitcherModeName == TabSwitcherMode.Groups.name) activeGroupId else null,
                )
            }
            Overlay.Groups, Overlay.Tabs -> {
                val effectiveOverlay = if (lastSwitcherModeName == TabSwitcherMode.Groups.name) {
                    Overlay.Groups.name
                } else {
                    Overlay.Tabs.name
                }
                context.components.appSessionState.save(
                    overlayName = effectiveOverlay,
                    switcherModeName = lastSwitcherModeName,
                    groupId = if (lastSwitcherModeName == TabSwitcherMode.Groups.name) activeGroupId else null,
                )
            }
            else -> Unit
        }
    }

    val openSettingsFrom: (Overlay) -> Unit = { from ->
        returnOverlayAfterSettings = from
        overlay = Overlay.Settings
    }

    // Quick-Save & Custom Preview states
    var showQuickSave by remember { mutableStateOf(false) }
    var quickSaveBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var quickSaveLinkOverride by remember { mutableStateOf<Triple<String, String, Bitmap?>?>(null) }
    var cropTarget by remember { mutableStateOf<CropTarget?>(null) }
    var photoPickerTarget by remember { mutableStateOf<SavedTabEntity?>(null) }
    var photoPickerForCurrentPage by remember { mutableStateOf(false) }

    val pickPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = photoPickerTarget
        if (target != null) {
            photoPickerTarget = null
            groupsViewModel.saveCustomImage(target.id, uri) { ok ->
                notice = Notice(if (ok) "Đã lưu ảnh xem trước riêng" else "Không tải được ảnh")
            }
        } else if (photoPickerForCurrentPage && state.url.isNotEmpty()) {
            photoPickerForCurrentPage = false
            groupsViewModel.ensureSavedTab(state.url, state.title, state.selectedTabId) { saved ->
                groupsViewModel.saveCustomImage(saved.id, uri) { ok ->
                    notice = Notice(if (ok) "Đã lưu ảnh xem trước riêng" else "Không tải được ảnh")
                }
            }
        }
    }

    val currentGroupIds by remember(state.url) {
        if (state.url.isEmpty()) flowOf(emptyList()) else groupsViewModel.observeGroupIdsForUrl(state.url)
    }.collectAsState(initial = emptyList())

    // Forward any GeckoView HitResult missed by DOM content.js (e.g. iframes, Shadow DOM, <video>)
    LaunchedEffect(Unit) {
        context.components.store.flow().collect { bState ->
            val tab = bState.tabs.firstOrNull { it.id == bState.selectedTabId } ?: return@collect
            val hit = tab.content.hitResult ?: return@collect
            context.components.contextMenuUseCases.consumeHitResult(tab.id)
            context.components.imageContextMenu.submitHitResult(
                hitResult = hit,
                referer = tab.content.url,
                isPrivate = tab.content.private,
            )
        }
    }

    // Auto-inherit active Tab Group for tabs opened via <a target="_blank"> / window.open() (parentId).
    LaunchedEffect(Unit) {
        val tracker = context.components.groupSessionTracker
        context.components.store.flow().collect { bState ->
            val currentBindings = tracker.bindings.value
            for (tab in bState.tabs) {
                if (tab.content.private || tab.id in currentBindings) continue
                val parentId = tab.parentId ?: continue
                val parentCtx = currentBindings[parentId] ?: continue
                tracker.bind(
                    tab.id,
                    ActiveGroupContext(
                        groupId = parentCtx.groupId,
                        savedTabId = "",
                        groupName = parentCtx.groupName,
                        groupColorArgb = parentCtx.groupColorArgb,
                    ),
                )
            }
        }
    }

    val close = { overlay = Overlay.None }

    // Auto-save when a blank new tab opened inside a group navigates to a real URL.
    // Additive ONLY (never removes memberships in other groups) and guarded against stale URLs during tab switching.
    LaunchedEffect(state.selectedTabId, state.url, state.title, activeGroupContext) {
        val ctx = activeGroupContext ?: return@LaunchedEffect
        val liveId = state.selectedTabId ?: return@LaunchedEffect
        val storeTab = context.components.store.state.tabs.firstOrNull { it.id == liveId } ?: return@LaunchedEffect
        if (storeTab.content.private) return@LaunchedEffect
        val liveUrl = storeTab.content.url
        if (ctx.savedTabId.isEmpty() && liveUrl.isNotBlank() && liveUrl != SPEED_DIAL_URL && liveUrl == state.url) {
            val liveTitle = storeTab.content.title.ifBlank { state.title.ifBlank { liveUrl } }
            groupsViewModel.addPageToGroup(
                url = liveUrl,
                title = liveTitle,
                liveTabId = liveId,
                groupId = ctx.groupId,
            ) { saved ->
                val cur = context.components.groupSessionTracker.get(liveId)
                if (cur != null && cur.groupId == ctx.groupId && cur.savedTabId.isEmpty()) {
                    context.components.groupSessionTracker.bind(
                        liveId,
                        cur.copy(savedTabId = saved.id, normalizedUrl = saved.normalizedUrl),
                    )
                }
            }
        }
    }

    val openTabInGroup: (TabGroupEntity, String, Boolean) -> Unit = { group, url, selectTab ->
        val tracker = context.components.groupSessionTracker
        if (selectTab) {
            activeMangaChapterId = null
            zoomRequest = null
            pendingCloseOverlayForZoomId = null
        }
        val newId = context.components.tabsUseCases.addTab(url, selectTab = selectTab)
        val initialCtx = ActiveGroupContext(
            groupId = group.id,
            savedTabId = "",
            groupName = group.name,
            groupColorArgb = group.colorArgb,
        )
        tracker.bind(newId, initialCtx)
        if (!selectTab && url.isNotBlank() && url != SPEED_DIAL_URL) {
            groupsViewModel.addPageToGroup(
                url = url,
                title = url,
                liveTabId = newId,
                groupId = group.id,
            ) { saved ->
                val cur = tracker.get(newId)
                if (cur != null && cur.groupId == group.id && cur.savedTabId.isEmpty()) {
                    tracker.bind(
                        newId,
                        cur.copy(savedTabId = saved.id, normalizedUrl = saved.normalizedUrl),
                    )
                }
            }
        }
        if (selectTab) close()
    }

    val openNewTabInGroup: (TabGroupEntity) -> Unit = { group ->
        openTabInGroup(group, SPEED_DIAL_URL, true)
    }

    val openGroupTab: (TabGroupEntity, SavedTabEntity, Boolean, Rect?, Bitmap?) -> Unit = openGroupTab@{ group, saved, _, cardRect, liveBmp ->
        val chapterId = TranslatedChapterStore.extractChapterId(saved.url)
        if (chapterId != null) {
            activeMangaSavedTab = saved
            activeMangaGroupId = group.id.takeUnless { it == app.simplifymy.browser.core.tabgroups.TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID }
            val morphRect = cardRect ?: cardRectsByKey[saved.id]
            if (morphRect != null) {
                lastCardRect = morphRect
                cardRectsByKey[saved.id] = morphRect
                val cachedBmp = liveBmp?.takeUnless { it.isRecycled }
                    ?: context.components.previewStore.peekCachedSavedBitmap(saved.previewKey)
                zoomProgress = 0f
                suppressOverlayAnim = true
                val req = TabZoomRequest(
                    bitmap = cachedBmp,
                    cardRect = morphRect,
                    expanding = true,
                    targetRect = pageBoundsRef[0],
                    morphKey = saved.id,
                    resolveCardRect = { cardRectsByKey[saved.id] ?: morphRect },
                    fallbackTitle = saved.title.ifBlank { "Manga" },
                    surfaceColor = Color(0xFF09090B),
                )
                pendingCloseOverlayForZoomId = req.id
                zoomRequest = req
            } else {
                overlay = Overlay.None
            }
            activeMangaChapterId = chapterId
            return@openGroupTab
        }
        if (cardRect != null) {
            lastCardRect = cardRect
            cardRectsByKey[saved.id] = cardRect
        }
        val tracker = context.components.groupSessionTracker
        val liveTabs = context.components.store.state.tabs
        val aliveIds = liveTabs.map { it.id }.toSet()

        // 1. Check direct group binding; 2. Fallback to another ALREADY-GROUP-BOUND live tab with matching URL
        //    (NEVER silently kidnap a loose General tab into a Group!).
        val currentBindings = tracker.bindings.value
        val existingForSaved = tracker.findLiveTabForSavedTab(saved.id, aliveIds)
            ?: liveTabs.firstOrNull { tab ->
                !tab.content.private &&
                    tab.id in currentBindings &&
                    tab.content.url.isNotBlank() &&
                    UrlNormalizer.normalize(tab.content.url) == saved.normalizedUrl
            }?.id

        // Trigger zero-relayout GPU card -> fullscreen morph BEFORE hiding switcher!
        val morphRect = cardRect ?: cardRectsByKey[saved.id]
        if (morphRect != null) {
            val cachedBmp = liveBmp?.takeUnless { it.isRecycled }
                ?: context.components.previewStore.peekCachedSavedBitmap(saved.previewKey)
            zoomProgress = 0f
            suppressOverlayAnim = true
            val req = TabZoomRequest(
                bitmap = cachedBmp,
                cardRect = morphRect,
                expanding = true,
                targetRect = pageBoundsRef[0],
                morphKey = saved.id,
                resolveCardRect = { cardRectsByKey[saved.id] ?: morphRect },
                fallbackTitle = saved.title.ifBlank { saved.domain },
                surfaceColor = currentBgColor,
            )
            pendingCloseOverlayForZoomId = req.id
            zoomRequest = req
        }
        val targetLiveId: String = if (existingForSaved != null) {
            // Instant warm switch — zero reload, zero previous-tab flash!
            viewModel.selectTab(existingForSaved)
            tracker.touch(existingForSaved)
            existingForSaved
        } else {
            // Open fresh session so previous tab NEVER flashes! Persist evicted tab states to disk first.
            val newId = context.components.tabsUseCases.addTab(saved.url, selectTab = true)
            val maxWarm = settings.maxWarmGroupTabs.coerceIn(3, 30)
            val evicted = tracker.evictLruBeyond(
                maxWarmTabs = maxWarm,
                aliveTabIds = aliveIds + newId,
                protectedTabId = newId,
            )
            if (evicted.isNotEmpty()) {
                val vault = context.components.tabStateVault
                val storeTabs = context.components.store.state.tabs
                val bindings = tracker.bindings.value
                scope.launch {
                    evicted.forEach { evId ->
                        val evTab = storeTabs.firstOrNull { it.id == evId }
                        val evSavedId = bindings[evId]?.savedTabId
                        val evState = evTab?.engineState?.engineSessionState
                        if (!evSavedId.isNullOrEmpty() && evState != null) {
                            vault.saveState(evSavedId, evState)
                        }
                        context.components.tabsUseCases.removeTab(evId)
                    }
                }
            }
            // Restore saved scroll/history/form state from disk vault after EngineSession initializes!
            scope.launch {
                val diskState = context.components.tabStateVault.loadState(saved.id)
                if (diskState != null) {
                    val liveSession = withTimeoutOrNull(1500L) {
                        context.components.store.flow()
                            .mapNotNull { st ->
                                st.tabs.firstOrNull { it.id == newId }?.engineState?.engineSession
                            }
                            .first()
                    }
                    if (liveSession != null) {
                        runCatching { liveSession.restoreState(diskState) }
                    }
                }
            }
            newId
        }
        tracker.bind(
            targetLiveId,
            ActiveGroupContext(
                groupId = group.id,
                savedTabId = saved.id,
                groupName = group.name,
                groupColorArgb = group.colorArgb,
                normalizedUrl = saved.normalizedUrl,
            ),
        )
        groupsViewModel.recordVisit(saved.id, targetLiveId)
        if (morphRect == null) close()
    }

    var morphCaptureToken by remember { mutableStateOf(0L) }
    val openSwitcherWithMorph: (Overlay, String?) -> Unit = { targetOverlay, targetGroupId ->
        val token = ++morphCaptureToken
        val lookupKey = activeGroupContext?.savedTabId?.takeIf { it.isNotEmpty() } ?: state.selectedTabId
        val fallback = lastCardRect ?: Rect(120f, 520f, 540f, 1100f)
        val resolvedRect = lookupKey?.let { cardRectsByKey[it] } ?: fallback
        // Skip SurfaceView capture on SpeedDial / PageErrorView because GeckoView renders a blank white frame there.
        if (state.speedDial || state.pageError != null) {
            if (targetGroupId != null) groupsViewModel.selectGroup(targetGroupId)
            lastSwitcherModeName = if (targetOverlay == Overlay.Groups) TabSwitcherMode.Groups.name else TabSwitcherMode.Tabs.name
            suppressOverlayAnim = false
            overlay = targetOverlay
        } else {
            context.components.tabThumbnails.capture(engineView, context.components.store) { bmp ->
                if (token != morphCaptureToken) return@capture
                if (targetGroupId != null) groupsViewModel.selectGroup(targetGroupId)
                lastSwitcherModeName = if (targetOverlay == Overlay.Groups) TabSwitcherMode.Groups.name else TabSwitcherMode.Tabs.name
                val validBmp = bmp?.takeIf { !it.isRecycled && !isUniformBitmap(it) }
                if (validBmp != null) {
                    suppressOverlayAnim = true
                    zoomProgress = 1f
                    zoomRequest = TabZoomRequest(
                        bitmap = validBmp,
                        cardRect = resolvedRect,
                        expanding = false,
                        targetRect = pageBoundsRef[0],
                        morphKey = lookupKey,
                        resolveCardRect = { lookupKey?.let { cardRectsByKey[it] } ?: resolvedRect },
                        surfaceColor = currentBgColor,
                    )
                } else {
                    suppressOverlayAnim = false
                }
                overlay = targetOverlay
            }
        }
    }

    LaunchedEffect(pendingImport) {
        if (!pendingImport.isNullOrBlank()) {
            overlay = Overlay.Import
        }
    }

    // Load local migration JSON file pushed via ADB
    LaunchedEffect(pendingImportFile) {
        val path = pendingImportFile ?: return@LaunchedEffect
        val text = withContext(Dispatchers.IO) {
            runCatching { File(path).takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull()
        }
        context.components.pendingImportFilePath.value = null
        if (!text.isNullOrBlank()) {
            context.components.pendingImportPayload.value = text
            overlay = Overlay.Import
        } else {
            notice = Notice("Không đọc được tệp: $path")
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
                            if (ok) Haptics.success(context)
                            notice = Notice(if (ok) "Đã ghim đúng vị trí hiện tại" else "Không thể ghim ảnh")
                        }
                    }
                }
            }
        }
    }

    val menuActions = MenuActions(
        newTab = {
            Haptics.tick(context)
            viewModel.captureThumbnail(engineView)
            viewModel.newTab(it)
        },
        open = {
            Haptics.tick(context)
            if (it == Overlay.Settings) returnOverlayAfterSettings = Overlay.None
            overlay = it
        },
        pinPreview = pinCurrentViewNow,
        toggleAdBlock = { enabled ->
            Haptics.click(context)
            scope.launch { context.components.settings.setAdBlockEnabled(enabled) }
            notice = Notice(if (enabled) "Đã bật Chặn quảng cáo Native" else "Đã tạm tắt Chặn quảng cáo")
        },
        toggleMangaTranslate = { enabled ->
            Haptics.click(context)
            scope.launch { context.components.settings.setMangaTranslateEnabled(enabled) }
            notice = Notice(
                if (enabled) context.getString(R.string.manga_toast_enabled)
                else context.getString(R.string.manga_toast_disabled),
            )
        },
        unloadMangaAi = {
            Haptics.click(context)
            scope.launch {
                context.components.settings.setMangaTranslateEnabled(false)
                context.components.mangaTranslator.unloadAiNow()
            }
            notice = Notice(context.getString(R.string.manga_toast_ai_unloaded))
        },
        openMangaQuickSheet = {
            Haptics.click(context)
            showMangaQuickSheet = true
        },
        openSiteDnsPicker = {
            Haptics.click(context)
            showSiteDnsPicker = true
        },
        openBatchMangaTranslate = {
            Haptics.click(context)
            scope.launch {
                val info = context.components.mangaTranslator.inspectActiveChapter()
                if (info != null && info.pageUrl.isNotBlank()) {
                    batchSheetInfo = info
                } else {
                    notice = Notice(context.getString(R.string.manga_batch_inspect_failed))
                }
            }
        },
        forward = viewModel::goForward,
        savePage = viewModel::savePage,
        mobileView = viewModel::setMobileView,
        toggleImmersive = {
            Haptics.click(context)
            manualImmersive = !manualImmersive
        },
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
    LaunchedEffect(pendingOpenChapter) {
        val chId = pendingOpenChapter ?: return@LaunchedEffect
        context.components.pendingOpenMangaChapterId.value = null
        activeMangaChapterId = chId
        overlay = Overlay.None
    }
    LaunchedEffect(Unit) {
        context.components.mangaBatchTranslator.completionNotice.collect { ev ->
            notice = Notice(context.getString(R.string.manga_batch_done_toast, ev.completedPages, ev.groupName))
        }
    }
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
        val bgNow = BrowserTheme.colors.background
        SideEffect { currentBgColor = bgNow }
        SystemBars(
            hideStatusBar = (overlay == Overlay.None && (settings.hideStatusBar || manualImmersive)) ||
                (activeMangaChapterId != null && !readerControlsVisible),
            hideNavBar = (overlay == Overlay.None && manualImmersive) ||
                (activeMangaChapterId != null && !readerControlsVisible),
            webFullScreen = state.fullScreen,
        )
        Box(Modifier.fillMaxSize()) {
            if (renderQueue.isNotEmpty()) {
                OffscreenPreviewRenderer(queue = renderQueue)
            }

            BrowserChrome(
                state = state,
                tabStripPosition = settings.tabStripPosition,
                bottomNavBar = settings.bottomNavBar,
                hideOnScroll = settings.hideToolbarOnScroll,
                hideStatusBar = settings.hideStatusBar,
                immersiveMode = manualImmersive,
                onExitImmersive = { manualImmersive = false },
                adBlockEnabled = settings.adBlockEnabled,
                mangaTranslateEnabled = settings.mangaTranslateEnabled,
                mangaStatus = mangaStatus,
                mangaServerState = mangaServerState,
                pcAiState = pcAiState,
                siteNetworkMode = activeSiteNetworkMode,
                blockedCount = blockedCount,
                progress = { progress.value },
                extensionActions = { extensionActions.value },
                viewModel = viewModel,
                engineView = engineView,
                pageView = pageView,
                menuActions = menuActions,
                savedGroupCount = currentGroupIds.size,
                activeGroup = activeGroupContext,
                stripTabs = when {
                    state.private -> state.privateTabs
                    activeGroupContext != null && activeGroupStripItems.isNotEmpty() && activeGroupContext.savedTabId.isEmpty() ->
                        activeGroupStripItems + TabItem(
                            id = state.selectedTabId ?: "new_group_tab",
                            title = state.title.ifBlank { "" },
                            url = state.url.ifBlank { SPEED_DIAL_URL },
                            icon = null,
                            private = false,
                        )
                    activeGroupContext != null && activeGroupStripItems.isNotEmpty() -> activeGroupStripItems
                    activeGroupContext != null -> activeGroupLiveTabs
                    else -> looseNormalTabs
                },
                stripSelectedId = when {
                    activeGroupContext != null && activeGroupStripItems.isNotEmpty() && activeGroupContext.savedTabId.isEmpty() ->
                        state.selectedTabId ?: "new_group_tab"
                    activeGroupContext != null && activeGroupStripItems.isNotEmpty() -> activeGroupContext.savedTabId
                    else -> state.selectedTabId
                },
                onStripSelect = { id ->
                    if (activeGroupContext != null && activeGroupEntity != null && activeGroupStripItems.isNotEmpty()) {
                        val chosen = activeGroupTabs.firstOrNull { it.tab.id == id }?.tab
                        if (chosen != null) openGroupTab(activeGroupEntity, chosen, false, null, null)
                    } else {
                        if (id != state.selectedTabId) viewModel.captureThumbnail(engineView)
                        viewModel.selectTab(id)
                    }
                },
                onStripClose = { id ->
                    if (activeGroupContext != null && activeGroupEntity != null && activeGroupStripItems.isNotEmpty()) {
                        val idx = activeGroupTabs.indexOfFirst { it.tab.id == id }
                        val neighbor = activeGroupTabs.getOrNull(idx + 1)?.tab ?: activeGroupTabs.getOrNull(idx - 1)?.tab
                        groupsViewModel.removeTabsFromGroup(activeGroupContext.groupId, listOf(id))
                        if (id == activeGroupContext.savedTabId && neighbor != null) {
                            openGroupTab(activeGroupEntity, neighbor, false, null, null)
                        }
                    } else {
                        viewModel.closeTab(id)
                    }
                },
                switcherTabCount = when {
                    state.private -> state.privateTabs.size
                    activeGroupContext != null -> groups.firstOrNull { it.group.id == activeGroupContext.groupId }?.tabCount
                        ?: activeGroupLiveTabs.size
                    else -> looseNormalTabs.size
                },
                onOpenActiveGroup = {
                    val gid = activeGroupContext?.groupId ?: return@BrowserChrome
                    openSwitcherWithMorph(Overlay.Groups, gid)
                },
                onOpenAllGroups = {
                    viewModel.captureThumbnail(engineView)
                    groupsViewModel.selectGroup(null)
                    overlay = Overlay.Groups
                },
                onQuickSave = openQuickSave,
                onNewTabAction = {
                    val g = activeGroupEntity
                    if (g != null && !state.private) {
                        openNewTabInGroup(g)
                    } else {
                        viewModel.captureThumbnail(engineView)
                        viewModel.newTab(state.private)
                    }
                },
                onTabs = {
                    if (activeGroupContext != null) {
                        openSwitcherWithMorph(Overlay.Groups, activeGroupContext.groupId)
                    } else {
                        openSwitcherWithMorph(Overlay.Tabs, null)
                    }
                },
                onSubmit = {
                    if (it.trim().lowercase() in EXTENSIONS_SHORTCUTS) overlay = Overlay.Extensions else viewModel.submit(it)
                },
                onPageBoundsChanged = { pageBoundsRef[0] = it },
            )

            // Frame-locked background parallax depth during TabZoomOverlay morph
            // Block BrowserChrome bleed-through AND pointer passthrough behind the shrinking switcher until handoff (>= 0.84f).
            val isMorphing = zoomRequest != null
            if (isMorphing && zoomProgress < 0.84f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(currentBgColor)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
            val morphParallaxModifier = Modifier.graphicsLayer {
                if (isMorphing) {
                    val depth = zoomProgress.coerceIn(0f, 1f)
                    val s = lerp(1f, 0.91f, depth)
                    scaleX = s
                    scaleY = s
                    alpha = lerp(1f, 0.30f, depth)
                }
            }
            AnimatedContent(
                targetState = overlay,
                modifier = morphParallaxModifier,
                transitionSpec = {
                    when {
                        suppressOverlayAnim -> EnterTransition.None togetherWith ExitTransition.None
                        targetState == Overlay.None && (initialState == Overlay.Groups || initialState == Overlay.Tabs) ->
                            // Opaque slide-out eliminates semi-transparent double-exposure over live BrowserChrome.
                            EnterTransition.None togetherWith slideOutVertically(tween(190)) { it }
                        targetState == Overlay.None ->
                            EnterTransition.None togetherWith slideOutHorizontally(tween(170)) { it }
                        (targetState == Overlay.Groups || targetState == Overlay.Tabs) && initialState == Overlay.None ->
                            slideInVertically(spring(dampingRatio = 0.88f, stiffness = 420f)) { it / 2 } togetherWith ExitTransition.None
                        targetState == Overlay.Groups || targetState == Overlay.Tabs ->
                            fadeIn(tween(140)) togetherWith fadeOut(tween(110))
                        else ->
                            (fadeIn(tween(190)) + slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 420f)) { it / 6 }) togetherWith
                                (fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -it / 8 })
                    }
                },
                label = "overlay_transition",
            ) { currentOverlay ->
                when (currentOverlay) {
                    Overlay.None -> Box(Modifier.fillMaxSize())
                    Overlay.Groups, Overlay.Tabs -> TabSwitcherScreen(
                        normalTabs = looseNormalTabs,
                        privateTabs = state.privateTabs,
                        selectedId = state.selectedTabId,
                        startMode = when {
                            currentOverlay == Overlay.Groups -> TabSwitcherMode.Groups
                            state.private -> TabSwitcherMode.Private
                            lastSwitcherModeName == TabSwitcherMode.Private.name -> TabSwitcherMode.Private
                            else -> TabSwitcherMode.Tabs
                        },
                        groupsViewModel = groupsViewModel,
                        currentLiveUrl = state.url,
                        initialGroupId = if (currentOverlay == Overlay.Groups) (activeGroupContext?.groupId ?: initialUi.groupId) else null,
                        activeSavedTabId = activeGroupContext?.savedTabId,
                        hiddenMorphKey = morphHiddenKey,
                        onCardBoundsReported = { key, rect -> cardRectsByKey[key] = rect },
                        onModeChanged = { newMode ->
                            if (!uiRestoreDone) return@TabSwitcherScreen
                            lastSwitcherModeName = newMode.name
                            val mappedOverlay = if (newMode == TabSwitcherMode.Groups) Overlay.Groups else Overlay.Tabs
                            if (overlay == Overlay.Groups || overlay == Overlay.Tabs) {
                                context.components.appSessionState.save(
                                    overlayName = mappedOverlay.name,
                                    switcherModeName = newMode.name,
                                    groupId = if (newMode == TabSwitcherMode.Groups) activeGroupId else null,
                                )
                            }
                        },
                        onOpenSettings = { openSettingsFrom(currentOverlay) },
                        barAtBottom = settings.switcherBarPosition == ToolbarPosition.Bottom,
                        generalColumns = settings.generalTabsColumns,
                        onGeneralColumnsChange = { cols ->
                            scope.launch { context.components.settings.setGeneralTabsColumns(cols) }
                        },
                        onSelect = { tabId, rect, liveBmp ->
                            val morphRect = rect ?: cardRectsByKey[tabId]
                            if (morphRect != null) {
                                lastCardRect = morphRect
                                cardRectsByKey[tabId] = morphRect
                                val cachedBmp = liveBmp?.takeUnless { it.isRecycled }
                                    ?: context.components.previewStore.peekCachedLiveBitmap(tabId)
                                val tabTitleText = state.tabs.firstOrNull { it.id == tabId }?.title.orEmpty()
                                zoomProgress = 0f
                                suppressOverlayAnim = true
                                val req = TabZoomRequest(
                                    bitmap = cachedBmp,
                                    cardRect = morphRect,
                                    expanding = true,
                                    targetRect = pageBoundsRef[0],
                                    morphKey = tabId,
                                    resolveCardRect = { cardRectsByKey[tabId] ?: morphRect },
                                    fallbackTitle = tabTitleText,
                                    surfaceColor = currentBgColor,
                                )
                                pendingCloseOverlayForZoomId = req.id
                                zoomRequest = req
                                viewModel.selectTab(tabId)
                            } else {
                                viewModel.selectTab(tabId)
                                close()
                            }
                        },
                        onClose = viewModel::closeTab,
                        onNewTab = { viewModel.newTab(it); close() },
                        onNewTabInGroup = { group -> openNewTabInGroup(group) },
                        onSaveGeneralTabsToGroups = { chosenTabs, targetGroupIds, removeFromGeneral ->
                            val entries = chosenTabs
                                .filter { !it.speedDial && it.url.isNotBlank() && it.url != SPEED_DIAL_URL }
                                .map { Triple(it.id, it.url, it.title) }
                            if (entries.isEmpty()) {
                                notice = Notice("Không có trang web để lưu vào nhóm")
                            } else {
                                groupsViewModel.saveGeneralTabsToGroups(
                                    entries = entries,
                                    targetGroupIds = targetGroupIds,
                                    bitmapProvider = { tabId ->
                                        context.components.previewStore.peekCachedLiveBitmap(tabId)
                                    },
                                ) { count ->
                                    if (removeFromGeneral) {
                                        chosenTabs.forEach { viewModel.closeTab(it.id) }
                                    }
                                    Haptics.success(context)
                                    notice = Notice(
                                        if (removeFromGeneral) {
                                            "Đã chuyển $count thẻ vào ${targetGroupIds.size} nhóm"
                                        } else {
                                            "Đã lưu $count thẻ vào ${targetGroupIds.size} nhóm"
                                        },
                                    )
                                }
                            }
                        },
                        onOpenGroupUrl = { group, saved, openInNewTab, cardRect, liveBmp ->
                            openGroupTab(group, saved, openInNewTab, cardRect, liveBmp)
                        },
                        onCropSavedTab = { savedTab ->
                            scope.launch {
                                val full = groupsViewModel.loadFullPreviewForCrop(savedTab.previewKey)
                                if (full != null) {
                                    cropTarget = CropTarget(savedTab.id, savedTab.title, savedTab.url, full)
                                } else {
                                    notice = Notice("Mở trang hoặc cập nhật preview trước khi cắt")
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
                                        if (ok) Haptics.success(context)
                                        notice = Notice(if (ok) "Đã ghim vị trí hiện tại" else "Lỗi ghim ảnh")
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
                        onImported = { summaryMsg ->
                            notice = Notice(summaryMsg)
                            overlay = Overlay.Groups
                        },
                        onBack = { overlay = Overlay.Groups },
                    )
                    Overlay.Extensions -> AddonsScreen(addons, close)
                    Overlay.Settings -> SettingsScreen(
                        viewModel = viewModel(factory = SettingsViewModel.Factory),
                        onOpenUrl = { viewModel.newTab(false); viewModel.open(it); returnOverlayAfterSettings = Overlay.None; close() },
                        onOpenImport = { overlay = Overlay.Import },
                        onBack = {
                            overlay = returnOverlayAfterSettings
                            returnOverlayAfterSettings = Overlay.None
                        },
                    )
                    else -> LibraryScreen(
                        viewModel = viewModel(factory = LibraryViewModel.Factory),
                        start = currentOverlay.section!!,
                        onOpen = { viewModel.open(it); close() },
                        onNotice = { notice = Notice(it) },
                        onBack = close,
                    )
                }
            }

            if (showQuickSave) {
                val overrideTarget = quickSaveLinkOverride
                val qsUrl = overrideTarget?.first ?: state.url
                val qsTitle = overrideTarget?.second ?: state.title
                val qsBmp = overrideTarget?.third ?: quickSaveBitmap
                val qsInitialIds by remember(qsUrl) {
                    if (qsUrl.isEmpty()) flowOf(emptyList()) else groupsViewModel.observeGroupIdsForUrl(qsUrl)
                }.collectAsState(initial = if (overrideTarget == null) currentGroupIds else emptyList())
                QuickSaveGroupSheet(
                    url = qsUrl,
                    title = qsTitle,
                    previewBitmap = qsBmp,
                    groups = groups,
                    initialSelectedIds = qsInitialIds.toSet(),
                    onPinCurrentView = {
                        if (overrideTarget == null) {
                            context.components.tabThumbnails.capture(engineView, context.components.store) { bmp ->
                                if (bmp != null) quickSaveBitmap = bmp
                            }
                        }
                    },
                    onCropPreview = {
                        if (qsBmp != null) {
                            showQuickSave = false
                            quickSaveLinkOverride = null
                            cropTarget = CropTarget(null, qsTitle, qsUrl, qsBmp)
                        }
                    },
                    onPickPhoto = {
                        showQuickSave = false
                        quickSaveLinkOverride = null
                        photoPickerForCurrentPage = true
                        pickPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onCreateGroup = { name, color, cb ->
                        groupsViewModel.createGroup(name, color) { created -> cb(created.id) }
                    },
                    onSave = { selectedIds, pinView ->
                        groupsViewModel.savePageToGroups(
                            url = qsUrl,
                            title = qsTitle,
                            liveTabId = if (overrideTarget == null) state.selectedTabId else null,
                            selectedGroupIds = selectedIds,
                            liveBitmap = qsBmp,
                            pinCurrentView = pinView,
                        ) {
                            val msg = when {
                                selectedIds.isEmpty() -> "Đã bỏ khỏi mọi nhóm thẻ"
                                pinView -> "Đã lưu vào ${selectedIds.size} nhóm (ghim vị trí)"
                                else -> "Đã lưu vào ${selectedIds.size} nhóm"
                            }
                            notice = Notice(msg)
                        }
                        showQuickSave = false
                        quickSaveLinkOverride = null
                    },
                    onDismiss = {
                        showQuickSave = false
                        quickSaveLinkOverride = null
                    },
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
            batchSheetInfo?.let { info ->
                val liveMatches = remember(info) {
                    val sKey = app.simplifymy.browser.core.manga.MangaStoryContext.deriveSeriesKey(info.pageUrl, info.pageUrl)
                    context.components.mangaTranslator.liveVault.matchChapterPages(sKey, info)
                }
                BatchMangaTranslateSheet(
                    chapterInfo = info,
                    groups = groups,
                    initialTargetLang = context.components.currentSettings.value.mangaTargetLang,
                    liveTranslatedPages = liveMatches,
                    sourceGroupId = activeGroupContext?.groupId,
                    sourceSavedTabId = activeGroupContext?.savedTabId?.takeIf { it.isNotEmpty() },
                    activeBatchRunning = batchProgress.active,
                    queuedCount = batchProgress.queuedCount,
                    onStart = { fromP, toP, existingGroupId, newGroupName, targetLangs, saveMode, placeNextToSource ->
                        batchSheetInfo = null
                        val count = if (saveMode == app.simplifymy.browser.core.manga.BatchSaveMode.SAVE_ONLY_TRANSLATED) {
                            liveMatches.size.coerceAtLeast(1)
                        } else {
                            (toP - fromP + 1).coerceAtLeast(1)
                        }
                        if (existingGroupId != null) {
                            val gName = groups.find { it.group.id == existingGroupId }?.group?.name ?: "Manga"
                            val pos = context.components.mangaBatchTranslator.startBatch(
                                BatchTranslateRequest(
                                    title = info.title.ifBlank { state.title },
                                    sourceUrl = info.pageUrl.ifBlank { state.url },
                                    chapterInfo = info,
                                    fromPage = fromP,
                                    toPage = toP,
                                    targetGroupId = existingGroupId,
                                    targetGroupName = gName,
                                    targetLangs = targetLangs,
                                    saveMode = saveMode,
                                    placeNextToSource = placeNextToSource,
                                    sourceSavedTabId = activeGroupContext?.savedTabId?.takeIf { it.isNotEmpty() },
                                ),
                            )
                            notice = Notice(
                                when {
                                    saveMode == app.simplifymy.browser.core.manga.BatchSaveMode.SAVE_ONLY_TRANSLATED ->
                                        context.getString(R.string.manga_batch_saving_toast, count, gName)
                                    pos > 0 ->
                                        context.getString(R.string.manga_batch_queued_toast, pos + 1, gName)
                                    else ->
                                        context.getString(R.string.manga_batch_started_toast, count, gName)
                                },
                            )
                        } else if (!newGroupName.isNullOrBlank()) {
                            groupsViewModel.createGroup(newGroupName, 0xFF6E8BFFL) { created ->
                                val pos = context.components.mangaBatchTranslator.startBatch(
                                    BatchTranslateRequest(
                                        title = info.title.ifBlank { state.title },
                                        sourceUrl = info.pageUrl.ifBlank { state.url },
                                        chapterInfo = info,
                                        fromPage = fromP,
                                        toPage = toP,
                                        targetGroupId = created.id,
                                        targetGroupName = created.name,
                                        targetLangs = targetLangs,
                                        saveMode = saveMode,
                                        placeNextToSource = false,
                                        sourceSavedTabId = null,
                                    ),
                                )
                                notice = Notice(
                                    when {
                                        saveMode == app.simplifymy.browser.core.manga.BatchSaveMode.SAVE_ONLY_TRANSLATED ->
                                            context.getString(R.string.manga_batch_saving_toast, count, created.name)
                                        pos > 0 ->
                                            context.getString(R.string.manga_batch_queued_toast, pos + 1, created.name)
                                        else ->
                                            context.getString(R.string.manga_batch_started_toast, count, created.name)
                                    },
                                )
                            }
                        }
                    },
                    onDismiss = { batchSheetInfo = null },
                )
            }

            if (batchProgress.active && activeMangaChapterId == null && overlay == Overlay.None) {
                val isVi = java.util.Locale.getDefault().language == "vi"
                val eta = PreviewHydrator.formatEta(batchProgress.estimatedRemainingMs, isVi).ifEmpty { "…" }
                val baseLabel = stringResource(
                    R.string.manga_batch_pill_progress,
                    batchProgress.completed,
                    batchProgress.total,
                    eta,
                )
                val queueSuffix = if (batchProgress.queuedCount > 0) {
                    if (isVi) " · +${batchProgress.queuedCount} chờ" else " · +${batchProgress.queuedCount}q"
                } else ""
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(top = 56.dp, end = 12.dp)
                        .liquidGlass(shape = CircleShape, elevated = true, surfaceAlpha = 0.88f, useBackdropBlur = false)
                        .tactilePress(scaleDown = 0.94f) {
                            if (batchProgress.chapterId.isNotEmpty()) {
                                activeMangaChapterId = batchProgress.chapterId
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = baseLabel + queueSuffix,
                        style = BrowserTheme.type.meta,
                        color = BrowserTheme.colors.text,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            activeMangaChapterId?.let { chId ->
                val chUrl = TranslatedChapterStore.chapterUrl(chId)
                val chTitle = remember(chId) { context.components.translatedChapterStore.loadMeta(chId)?.title ?: "Manga" }
                TranslatedMangaReaderScreen(
                    chapterId = chId,
                    fallbackTitle = activeMangaSavedTab?.title.orEmpty(),
                    onControlsVisibleChanged = { readerControlsVisible = it },
                    onOpenQuickSettings = { showMangaQuickSheet = true },
                    onOpenSourceUrl = { srcUrl ->
                        readerControlsVisible = true
                        activeMangaChapterId = null
                        activeMangaSavedTab = null
                        activeMangaGroupId = null
                        overlay = Overlay.None
                        viewModel.open(srcUrl)
                    },
                    onPinPreviewBitmap = { bmp ->
                        val savedId = activeMangaSavedTab?.id
                        if (savedId != null) {
                            groupsViewModel.pinViewportPreview(savedId, bmp) { ok ->
                                if (ok) Haptics.success(context)
                                notice = Notice(if (ok) "Đã ghim ảnh xem trước tại vị trí này" else "Lỗi ghim ảnh")
                            }
                        } else {
                            groupsViewModel.ensureSavedTab(chUrl, chTitle, null) { saved ->
                                activeMangaSavedTab = saved
                                groupsViewModel.pinViewportPreview(saved.id, bmp) { ok ->
                                    if (ok) Haptics.success(context)
                                    notice = Notice(if (ok) "Đã ghim ảnh xem trước tại vị trí này" else "Lỗi ghim ảnh")
                                }
                            }
                        }
                    },
                    onCropPreviewBitmap = { bmp ->
                        cropTarget = CropTarget(activeMangaSavedTab?.id, chTitle, chUrl, bmp)
                    },
                    onAlignToSource = activeMangaGroupId
                        ?.takeUnless { it == app.simplifymy.browser.core.tabgroups.TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID }
                        ?.let { gid ->
                        {
                            groupsViewModel.alignChapterToSourceInGroup(gid, chId) { res ->
                                val sortHint = if (res.nonPositionalSort) context.getString(R.string.align_sort_mode_hint) else ""
                                val msg = when (res.status) {
                                    app.simplifymy.browser.core.tabgroups.TabGroupRepository.AlignSingleStatus.MOVED -> {
                                        Haptics.success(context)
                                        context.getString(R.string.align_single_moved) + sortHint
                                    }
                                    app.simplifymy.browser.core.tabgroups.TabGroupRepository.AlignSingleStatus.ALREADY_ADJACENT ->
                                        context.getString(R.string.align_single_already)
                                    app.simplifymy.browser.core.tabgroups.TabGroupRepository.AlignSingleStatus.SOURCE_NOT_FOUND ->
                                        context.getString(R.string.align_single_not_found)
                                    app.simplifymy.browser.core.tabgroups.TabGroupRepository.AlignSingleStatus.NOT_TRANSLATED ->
                                        context.getString(R.string.align_single_not_found)
                                }
                                notice = Notice(msg)
                            }
                        }
                    },
                    onBack = { exitBmp ->
                        readerControlsVisible = true
                        val saved = activeMangaSavedTab
                        val gid = activeMangaGroupId
                        val lookupKey = saved?.id
                        val fallback = lastCardRect ?: Rect(120f, 520f, 540f, 1100f)
                        val resolvedRect = lookupKey?.let { cardRectsByKey[it] } ?: fallback
                        if (gid != null) {
                            groupsViewModel.selectGroup(gid)
                        } else if (saved != null && TranslatedChapterStore.extractChapterId(saved.url) != null) {
                            groupsViewModel.selectGroup(app.simplifymy.browser.core.tabgroups.TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID)
                        }
                        lastSwitcherModeName = TabSwitcherMode.Groups.name
                        suppressOverlayAnim = true
                        val morphBmp = exitBmp?.takeUnless { it.isRecycled }
                            ?: saved?.let { context.components.previewStore.peekCachedSavedBitmap(it.previewKey) }
                        if (morphBmp != null) {
                            zoomProgress = 1f
                            val req = TabZoomRequest(
                                bitmap = morphBmp,
                                cardRect = resolvedRect,
                                expanding = false,
                                targetRect = pageBoundsRef[0],
                                morphKey = lookupKey,
                                resolveCardRect = { lookupKey?.let { cardRectsByKey[it] } ?: resolvedRect },
                                fallbackTitle = saved?.title ?: chTitle,
                                surfaceColor = Color(0xFF09090B),
                            )
                            pendingCloseMangaForZoomId = req.id
                            zoomRequest = req
                        }
                        activeMangaChapterId = null
                        activeMangaSavedTab = null
                        activeMangaGroupId = null
                        overlay = Overlay.Groups
                    },
                )
            }

            // CustomPreviewCropOverlay & TabZoomOverlay MUST render AFTER TranslatedMangaReaderScreen
            // so both cropping and enter/exit zoom morph animations draw cleanly ON TOP!
            cropTarget?.let { target ->
                CustomPreviewCropOverlay(
                    bitmap = target.bitmap,
                    title = target.title,
                    onSave = { l, t, r, b ->
                        val savedId = target.savedTabId
                        if (savedId != null) {
                            groupsViewModel.saveCroppedPreview(savedId, target.bitmap, l, t, r, b) { ok ->
                                notice = Notice(if (ok) "Đã lưu ảnh cắt tuỳ chỉnh" else "Lỗi cắt ảnh")
                            }
                        } else {
                            groupsViewModel.ensureSavedTab(target.url, target.title, state.selectedTabId) { saved ->
                                groupsViewModel.saveCroppedPreview(saved.id, target.bitmap, l, t, r, b) { ok ->
                                    notice = Notice(if (ok) "Đã lưu ảnh cắt tuỳ chỉnh" else "Lỗi cắt ảnh")
                                }
                            }
                        }
                        cropTarget = null
                    },
                    onCancel = { cropTarget = null },
                )
            }

            zoomRequest?.let { req ->
                TabZoomOverlay(
                    request = req,
                    onProgressChanged = { p ->
                        zoomProgress = p
                        if (req.expanding && p >= 0.85f && pendingCloseOverlayForZoomId == req.id) {
                            pendingCloseOverlayForZoomId = null
                            overlay = Overlay.None
                        }
                    },
                    onFinished = {
                        if (pendingCloseOverlayForZoomId == req.id) {
                            pendingCloseOverlayForZoomId = null
                            overlay = Overlay.None
                        }
                        if (pendingCloseMangaForZoomId == req.id) {
                            pendingCloseMangaForZoomId = null
                        }
                        if (zoomRequest?.id == req.id) {
                            zoomRequest = null
                            zoomProgress = 0f
                            suppressOverlayAnim = false
                        }
                    },
                )
            }

            // Live native WARP connecting pill (auto-hides once connected; zero external app required!)
            val curHost = remember(state.url) { SiteDnsWarpManager.normalizeHost(state.url) }
            val warpBusy = nativeWarpState is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Registering ||
                nativeWarpState is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Connecting
            val showWarpPill = overlay == Overlay.None && activeMangaChapterId == null &&
                (activeSiteNetworkMode == SiteNetworkMode.Warp1111 || activeSiteNetworkMode == SiteNetworkMode.AutoFastest) &&
                curHost.isNotEmpty() && dismissedWarpPillHost != curHost && warpBusy
            val warpBottomPad = if (settings.toolbarPosition == ToolbarPosition.Bottom) 126.dp else 72.dp
            androidx.compose.animation.AnimatedVisibility(
                visible = showWarpPill,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 },
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = warpBottomPad, start = 16.dp, end = 16.dp),
            ) {
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier
                        .liquidGlass(shape = CircleShape, elevated = true, surfaceAlpha = 0.94f, useBackdropBlur = false)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    Icon(BrowserIcons.Secure, contentDescription = null, tint = BrowserTheme.colors.accent, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(
                            if (nativeWarpState is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Registering) {
                                R.string.warp_native_registering
                            } else {
                                R.string.warp_native_connecting
                            },
                        ),
                        style = BrowserTheme.type.meta,
                        color = BrowserTheme.colors.text,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        BrowserIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = BrowserTheme.colors.textMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .tactilePress(scaleDown = 0.85f, hapticOnClick = false) {
                                Haptics.tick(context)
                                dismissedWarpPillHost = curHost
                            },
                    )
                }
            }

            if (showMangaQuickSheet) {
                MangaQuickControlSheet(
                    showBatchAction = activeMangaChapterId == null && state.url.isNotBlank(),
                    currentPageUrl = state.url,
                    onStartBatch = {
                        scope.launch {
                            val info = context.components.mangaTranslator.inspectActiveChapter()
                            if (info != null && info.pageUrl.isNotBlank()) {
                                batchSheetInfo = info
                            } else {
                                notice = Notice(context.getString(R.string.manga_batch_inspect_failed))
                            }
                        }
                    },
                    onDismiss = { showMangaQuickSheet = false },
                )
            }

            if (showSiteDnsPicker && state.url.isNotBlank()) {
                val hostLabel = SiteDnsWarpManager.normalizeHost(state.url)
                val probeLabel = probeResults[hostLabel]
                val warpStatusText = when (val ws = nativeWarpState) {
                    is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Running ->
                        stringResource(R.string.warp_native_running, ws.transport.label)
                    is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Registering ->
                        stringResource(R.string.warp_native_registering)
                    is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Connecting ->
                        stringResource(R.string.warp_native_connecting)
                    is app.simplifymy.browser.core.network.LocalWarpProxyManager.WarpState.Error ->
                        stringResource(R.string.warp_native_error, ws.message)
                    else -> null
                }
                BrowserDialog(
                    title = stringResource(R.string.site_dns_dialog_title, hostLabel),
                    onDismiss = { showSiteDnsPicker = false },
                    confirmLabel = stringResource(R.string.action_done),
                    onConfirm = { showSiteDnsPicker = false },
                ) {
                    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = buildString {
                                append(stringResource(R.string.dns_site_isolation_hint))
                                if (!probeLabel.isNullOrBlank()) append("\n• ").append(probeLabel)
                                if (!warpStatusText.isNullOrBlank()) append("\n• ").append(warpStatusText)
                            },
                            style = BrowserTheme.type.meta,
                            color = BrowserTheme.colors.textMuted,
                        )
                        SiteNetworkMode.entries.forEach { mode ->
                            val isSelected = activeSiteNetworkMode == mode
                            androidx.compose.foundation.layout.Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(
                                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                        elevated = false,
                                        accentTint = if (isSelected) BrowserTheme.colors.accent else null,
                                        surfaceAlpha = if (isSelected) 0.28f else 0.72f,
                                        useBackdropBlur = false,
                                    )
                                    .then(
                                        if (isSelected) Modifier.border(
                                            1.dp,
                                            BrowserTheme.colors.accent.copy(alpha = 0.55f),
                                            androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                        ) else Modifier,
                                    )
                                    .tactilePress(scaleDown = 0.96f, hapticOnClick = false) {
                                        Haptics.click(context)
                                        val nextJson = SiteDnsWarpManager.withRule(settings.siteNetworkRulesJson, hostLabel, mode)
                                        showSiteDnsPicker = false
                                        dismissedWarpPillHost = null
                                        scope.launch {
                                            if (mode != SiteNetworkMode.Default) {
                                                val (winner, ms) = context.components.perSiteNetworkRouter.ensureModeReady(hostLabel, mode)
                                                context.components.settings.setSiteNetworkRulesJson(nextJson)
                                                val extra = if (ms > 0L) " (${ms}ms)" else ""
                                                notice = Notice("$hostLabel → ${context.getString(winner.labelRes)}$extra")
                                            } else {
                                                context.components.settings.setSiteNetworkRulesJson(nextJson)
                                                notice = Notice("$hostLabel → ${context.getString(mode.labelRes)}")
                                            }
                                            viewModel.reload()
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(mode.labelRes),
                                    style = BrowserTheme.type.body,
                                    color = if (isSelected) BrowserTheme.colors.accent else BrowserTheme.colors.text,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                if (isSelected) {
                                    Text("✓", style = BrowserTheme.type.label, color = BrowserTheme.colors.accent)
                                }
                            }
                        }
                    }
                }
            }

            imageContextRequest?.let { req ->
                SafariImageContextOverlay(
                    request = req,
                    pageBounds = pageBoundsRef[0],
                    onDownload = {
                        scope.launch {
                            val res = context.components.imageContextMenu.downloadImageToGallery(req)
                            res.onSuccess { fileName ->
                                Haptics.success(context)
                                notice = Notice(context.getString(R.string.img_menu_saved_toast, fileName))
                            }.onFailure { err ->
                                notice = Notice("Lỗi tải ảnh: ${err.message}")
                            }
                        }
                    },
                    onCopyImage = {
                        scope.launch {
                            val ok = context.components.imageContextMenu.copyImageToClipboard(req)
                            notice = Notice(if (ok) context.getString(R.string.image_copied) else "Không sao chép được ảnh")
                        }
                    },
                    onCopyLink = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Image URL", req.imageUrl))
                        Haptics.tick(context)
                        notice = Notice("Đã sao chép liên kết ảnh")
                    },
                    onOpenNewTab = {
                        val g = activeGroupEntity
                        if (g != null && !state.private) {
                            openTabInGroup(g, req.imageUrl, true)
                        } else {
                            context.components.tabsUseCases.addTab(req.imageUrl, selectTab = true)
                        }
                    },
                    onShare = {
                        scope.launch { context.components.imageContextMenu.shareImage(req) }
                    },
                    onTranslateManga = {
                        scope.launch {
                            context.components.settings.setMangaTranslateEnabled(true)
                            notice = Notice(context.getString(R.string.manga_toast_enabled))
                        }
                    },
                    onOpenLink = { url ->
                        viewModel.open(url)
                    },
                    onOpenLinkNewTab = { url ->
                        val g = activeGroupEntity
                        if (g != null && !state.private) {
                            openTabInGroup(g, url, true)
                        } else {
                            context.components.tabsUseCases.addTab(url, selectTab = true)
                        }
                    },
                    onOpenLinkBackground = { url ->
                        val g = activeGroupEntity
                        if (g != null && !state.private) {
                            openTabInGroup(g, url, false)
                            Haptics.tick(context)
                            notice = Notice(context.getString(R.string.ctx_opened_bg_group_toast, g.name))
                        } else {
                            context.components.tabsUseCases.addTab(url, selectTab = false)
                            Haptics.tick(context)
                            notice = Notice(context.getString(R.string.ctx_opened_bg_toast))
                        }
                    },
                    onOpenLinkPrivate = { url ->
                        context.components.tabsUseCases.addTab(url, selectTab = true, private = true)
                    },
                    onSaveLinkToGroup = { url, title, bmp ->
                        quickSaveLinkOverride = Triple(url, title, bmp)
                        showQuickSave = true
                    },
                    onCopyUrl = { text ->
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("URL", text))
                        Haptics.tick(context)
                        notice = Notice(context.getString(R.string.ctx_link_copied_toast))
                    },
                    onShareUrl = { url, title ->
                        context.components.imageContextMenu.shareUrl(url, title)
                    },
                    onOpenExternal = { rawUri ->
                        context.components.imageContextMenu.openExternalUri(rawUri)
                    },
                    onDismiss = { context.components.imageContextMenu.dismiss() },
                )
            }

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserChrome(
    state: BrowserUiState,
    tabStripPosition: TabStripPosition,
    bottomNavBar: Boolean,
    hideOnScroll: Boolean,
    hideStatusBar: Boolean,
    immersiveMode: Boolean,
    onExitImmersive: () -> Unit,
    adBlockEnabled: Boolean,
    mangaTranslateEnabled: Boolean = false,
    mangaStatus: MangaTranslatorStatus = MangaTranslatorStatus.Idle,
    mangaServerState: LocalLlamaServerManager.ServerRunState = LocalLlamaServerManager.ServerRunState.Stopped,
    pcAiState: PcAiConnectionState = PcAiConnectionState.Offline,
    siteNetworkMode: SiteNetworkMode = SiteNetworkMode.Default,
    blockedCount: Int,
    progress: () -> Float,
    extensionActions: () -> List<ExtensionAction>,
    viewModel: BrowserViewModel,
    engineView: EngineView,
    pageView: ScrollTrackingSwipeRefreshLayout,
    menuActions: MenuActions,
    savedGroupCount: Int,
    activeGroup: ActiveGroupContext?,
    stripTabs: List<TabItem>,
    stripSelectedId: String?,
    onStripSelect: (String) -> Unit,
    onStripClose: (String) -> Unit,
    switcherTabCount: Int,
    onOpenActiveGroup: () -> Unit,
    onOpenAllGroups: () -> Unit,
    onQuickSave: () -> Unit,
    onNewTabAction: () -> Unit,
    onTabs: () -> Unit,
    onSubmit: (String) -> Unit,
    onPageBoundsChanged: (Rect) -> Unit = {},
) {
    val top = state.position == ToolbarPosition.Top
    val stripTop = tabStripPosition == TabStripPosition.Top
    val stripBottom = tabStripPosition == TabStripPosition.Bottom
    val effectiveFullScreen = state.fullScreen || immersiveMode
    val effectiveHideStatusBar = effectiveFullScreen || hideStatusBar
    var editing by remember { mutableStateOf(false) }
    val completion = viewModel.completion.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    LaunchedEffect(editing) { if (!editing) viewModel.setQuery("") }

    // Wire real scroll tracking for Hide Toolbar on Scroll
    val activeScrollHide = hideOnScroll && state.url.isNotEmpty() && !state.speedDial && !editing && !effectiveFullScreen && state.pageError == null
    LaunchedEffect(activeScrollHide, state.url) {
        pageView.scrollHideEnabled = activeScrollHide
        pageView.resetVisible()
    }
    val scrolledHidden by pageView.toolbarHidden.collectAsStateWithLifecycle()
    val targetVisible = if (effectiveFullScreen) 0f else if (activeScrollHide && scrolledHidden) 0f else 1f
    val visibleFraction by animateFloatAsState(
        targetValue = targetVisible,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 440f),
        label = "chrome_collapse",
    )

    val toolbar = @Composable {
        BrowserToolbar(
            state = state,
            progress = progress,
            onSubmit = onSubmit,
            onStop = viewModel::stopLoading,
            onReload = viewModel::reload,
            onQuickSave = onQuickSave,
            savedGroupCount = savedGroupCount,
            onTabs = onTabs,
            menu = {
                BrowserMenu(
                    state = state,
                    adBlockEnabled = adBlockEnabled,
                    blockedCount = blockedCount,
                    extensionActions = extensionActions,
                    actions = menuActions,
                    immersiveMode = immersiveMode,
                    mangaTranslateEnabled = mangaTranslateEnabled,
                    mangaServerState = mangaServerState,
                    pcAiState = pcAiState,
                    siteNetworkMode = siteNetworkMode,
                )
            },
            splitNavBar = bottomNavBar,
            editing = editing,
            onEditingChange = { editing = it },
            completion = completion.value,
            onQueryChange = viewModel::setQuery,
            onSelectEngine = viewModel::selectSearchEngine,
        )
    }
    val strip = @Composable {
        TabStrip(
            tabs = stripTabs,
            selectedId = stripSelectedId,
            activeGroup = activeGroup,
            onOpenActiveGroup = onOpenActiveGroup,
            onSelect = onStripSelect,
            onClose = onStripClose,
            onNewTab = onNewTabAction,
        )
    }
    val hasTopChrome = stripTop || top
    val hasBottomChrome = !top || stripBottom || bottomNavBar
    val density = LocalDensity.current
    val safeBoundsRef = remember { arrayOfNulls<Rect>(1) }
    val lastClipRef = remember { IntArray(1) { Int.MIN_VALUE } }
    var measuredTopChromePx by remember { mutableIntStateOf(0) }
    var measuredBottomChromePx by remember { mutableIntStateOf(0) }
    var safeBoxHeightPx by remember { mutableIntStateOf(0) }
    val effectiveTopChromePx = if (!effectiveFullScreen && hasTopChrome) measuredTopChromePx else 0
    val effectiveBottomChromePx = if (!effectiveFullScreen && hasBottomChrome) measuredBottomChromePx else 0
    val totalDynamicMaxHeightPx = effectiveTopChromePx + effectiveBottomChromePx
    val topOffsetPx = (effectiveTopChromePx * visibleFraction).roundToInt()
    val bottomOffsetPx = (effectiveBottomChromePx * visibleFraction).roundToInt()
    val topChromeDp = with(density) { effectiveTopChromePx.toDp() }
    val bottomChromeDp = with(density) { effectiveBottomChromePx.toDp() }

    val bg = BrowserTheme.colors.background
    val hairline = BrowserTheme.colors.hairline
    val latestClip by rememberUpdatedState(-(totalDynamicMaxHeightPx - (topOffsetPx + bottomOffsetPx)).coerceAtLeast(0))

    LaunchedEffect(totalDynamicMaxHeightPx, safeBoxHeightPx, effectiveFullScreen) {
        fun syncGeckoToolbar() {
            engineView.setDynamicToolbarMaxHeight(totalDynamicMaxHeightPx)
            // GeckoView.Display.setDynamicToolbarMaxHeight internally resets vertical clipping to 0.
            lastClipRef[0] = 0
            val c = latestClip
            if (c != 0) {
                lastClipRef[0] = c
                engineView.setVerticalClipping(c)
            }
        }
        syncGeckoToolbar()
        withFrameNanos { }
        syncGeckoToolbar()
        if (!effectiveFullScreen && totalDynamicMaxHeightPx > 0) {
            kotlinx.coroutines.delay(180)
            syncGeckoToolbar()
        }
    }

    SideEffect {
        pageView.translationY = topOffsetPx.toFloat()
        val clip = -(totalDynamicMaxHeightPx - (topOffsetPx + bottomOffsetPx)).coerceAtLeast(0)
        if (lastClipRef[0] != clip) {
            lastClipRef[0] = clip
            engineView.setVerticalClipping(clip)
        }
        safeBoundsRef[0]?.let { bounds ->
            val adjTop = bounds.top + topOffsetPx
            val adjBottom = (bounds.bottom - bottomOffsetPx).coerceAtLeast(adjTop)
            onPageBoundsChanged(Rect(bounds.left, adjTop, bounds.right, adjBottom))
        }
    }

    DisposableEffect(pageView, engineView) {
        onDispose {
            pageView.translationY = 0f
            engineView.setVerticalClipping(0)
        }
    }

    val contentInsets = when {
        effectiveFullScreen -> WindowInsets(0, 0, 0, 0)
        hideStatusBar -> WindowInsets.navigationBars.union(WindowInsets.imeAnimationTarget)
        else -> ChromeInsets
    }
    // Safari / Firefox Fenix Dynamic Toolbar: webpage strictly avoids status bar & visible chrome,
    // and smoothly expands on scroll via GeckoView vertical clipping (zero DOM reflow).
    Box(
        Modifier
            .fillMaxSize()
            .background(bg),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(contentInsets)
                .clipToBounds()
                .onGloballyPositioned {
                    val bounds = it.boundsInRoot()
                    safeBoundsRef[0] = bounds
                    val h = bounds.height.roundToInt()
                    if (h > 0 && h != safeBoxHeightPx) safeBoxHeightPx = h
                    val adjTop = bounds.top + topOffsetPx
                    val adjBottom = (bounds.bottom - bottomOffsetPx).coerceAtLeast(adjTop)
                    onPageBoundsChanged(Rect(bounds.left, adjTop, bounds.right, adjBottom))
                },
        ) {
            val spinner = BrowserTheme.colors.accent.toArgb()
            val spinnerBackground = BrowserTheme.colors.surface.toArgb()
            AndroidView(
                factory = { pageView },
                update = {
                    it.isEnabled = !effectiveFullScreen && !scrolledHidden
                    it.setColorSchemeColors(spinner)
                    it.setProgressBackgroundColorSchemeColor(spinnerBackground)
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (state.speedDial) {
                SpeedDialScreen(
                    onOpen = viewModel::open,
                    topChromePadding = topChromeDp + 12.dp,
                    bottomChromePadding = bottomChromeDp + 12.dp,
                )
            }
            state.pageError?.let {
                PageErrorView(
                    it,
                    onRetry = viewModel::reload,
                    modifier = Modifier.padding(top = topChromeDp, bottom = bottomChromeDp),
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = editing && suggestions.isNotEmpty(),
                enter = fadeIn(tween(140)) + androidx.compose.animation.slideInVertically(tween(160)) { if (top) -it / 6 else it / 6 },
                exit = fadeOut(tween(110)),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
                    .then(if (top) Modifier.padding(top = topChromeDp) else Modifier.padding(bottom = bottomChromeDp)),
            ) {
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
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (hasTopChrome && visibleFraction > 0.005f) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { measuredTopChromePx = it.height }
                        .graphicsLayer {
                            alpha = visibleFraction.coerceIn(0f, 1f)
                            translationY = -(1f - visibleFraction) * measuredTopChromePx.coerceAtLeast(1)
                        }
                        .background(bg),
                ) {
                    if (stripTop) strip()
                    if (top) toolbar()
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(hairline.copy(alpha = 0.35f)))
                }
            }
            if (hasBottomChrome && visibleFraction > 0.005f) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { measuredBottomChromePx = it.height }
                        .graphicsLayer {
                            alpha = visibleFraction.coerceIn(0f, 1f)
                            translationY = (1f - visibleFraction) * measuredBottomChromePx.coerceAtLeast(1)
                        }
                        .background(bg),
                ) {
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(hairline.copy(alpha = 0.35f)))
                    if (!top) toolbar()
                    if (stripBottom) strip()
                    if (bottomNavBar) {
                        BottomNavBar(
                            canGoBack = state.canGoBack,
                            canGoForward = state.canGoForward,
                            tabCount = switcherTabCount,
                            activeGroup = activeGroup,
                            onBack = viewModel::goBack,
                            onForward = viewModel::goForward,
                            onNewTab = onNewTabAction,
                            onTabs = onTabs,
                            onOpenAllGroups = onOpenAllGroups,
                            menu = {
                                BrowserMenu(
                                    state = state,
                                    adBlockEnabled = adBlockEnabled,
                                    blockedCount = blockedCount,
                                    extensionActions = extensionActions,
                                    actions = menuActions,
                                    icon = app.simplifymy.browser.ui.component.BrowserIcons.Menu,
                                    immersiveMode = immersiveMode,
                                    mangaTranslateEnabled = mangaTranslateEnabled,
                                    mangaServerState = mangaServerState,
                                    pcAiState = pcAiState,
                                    siteNetworkMode = siteNetworkMode,
                                )
                            },
                        )
                    }
                }
            }
        }
        // Opaque system bar guards: GeckoView's SurfaceView punches through Compose clipToBounds()
        // when translated down by topOffsetPx, so these scrims keep status/nav bars 100% clean.
        if (!effectiveHideStatusBar) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .background(bg),
            )
        }
        if (!effectiveFullScreen) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsBottomHeight(WindowInsets.navigationBars)
                    .background(bg),
            )
        }
        // Unobtrusive Manga Translator status pill (auto-hides shortly after Ready so artwork stays 100% clear)
        var showReadyPill by remember { mutableStateOf(false) }
        LaunchedEffect(mangaStatus, mangaTranslateEnabled) {
            if (mangaTranslateEnabled && mangaStatus is MangaTranslatorStatus.Ready) {
                showReadyPill = true
                kotlinx.coroutines.delay(3_500L)
                showReadyPill = false
            } else {
                showReadyPill = false
            }
        }
        val pillLabel = when (mangaStatus) {
            is MangaTranslatorStatus.Translating -> stringResource(R.string.manga_status_translating)
            is MangaTranslatorStatus.DownloadingModel -> stringResource(R.string.manga_status_downloading)
            is MangaTranslatorStatus.Ready -> if (showReadyPill) {
                val eng = mangaStatus.usedEngine
                    .replace(" Uncensored", "")
                    .replace(" (Kuromoji)", "")
                    .trim()
                when {
                    mangaStatus.elapsedMs == 0L -> "Cache · tức thì"
                    mangaStatus.elapsedMs >= 1000L -> {
                        val sec = String.format(java.util.Locale.US, "%.1fs", mangaStatus.elapsedMs / 1000f)
                        "$eng · ${mangaStatus.clusterCount} khung ($sec)"
                    }
                    else -> "$eng · ${mangaStatus.clusterCount} khung (${mangaStatus.elapsedMs}ms)"
                }
            } else null
            is MangaTranslatorStatus.Error -> stringResource(R.string.manga_status_error)
            MangaTranslatorStatus.Idle -> null
        }
        AnimatedVisibility(
            visible = mangaTranslateEnabled && !state.speedDial && pillLabel != null,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.92f),
            exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(contentInsets)
                .padding(top = topChromeDp + 10.dp, end = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .liquidGlass(shape = CircleShape, elevated = true, surfaceAlpha = 0.88f, useBackdropBlur = false)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = pillLabel.orEmpty(),
                    style = BrowserTheme.type.label,
                    color = if (mangaStatus is MangaTranslatorStatus.Error) {
                        BrowserTheme.colors.danger
                    } else {
                        BrowserTheme.colors.text
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (immersiveMode && !state.fullScreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 64.dp)
                    .alpha(0.62f)
                    .size(34.dp)
                    .liquidGlass(shape = CircleShape, elevated = true, surfaceAlpha = 0.72f, useBackdropBlur = false)
                    .tactilePress(scaleDown = 0.86f, onClick = onExitImmersive),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = BrowserIcons.FullscreenExit,
                    contentDescription = stringResource(R.string.action_exit_fullscreen),
                    tint = BrowserTheme.colors.text,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@Composable
private fun SystemBars(
    hideStatusBar: Boolean,
    hideNavBar: Boolean,
    webFullScreen: Boolean,
) {
    val view = LocalView.current
    val light = BrowserTheme.colors.isLight
    val window = LocalActivity.current?.window ?: return
    SideEffect {
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
        if (!webFullScreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hideStatusBar) {
                controller.hide(WindowInsetsCompat.Type.statusBars())
            } else {
                controller.show(WindowInsetsCompat.Type.statusBars())
            }
            if (hideNavBar) {
                controller.hide(WindowInsetsCompat.Type.navigationBars())
            } else {
                controller.show(WindowInsetsCompat.Type.navigationBars())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (hideStatusBar || hideNavBar) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                    }
                }
            }
        }
    }
}

private fun ThemeMode.nightMode() = when (this) {
    ThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    ThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
    ThemeMode.Dark, ThemeMode.Black -> AppCompatDelegate.MODE_NIGHT_YES
}

/**
 * Returns true when a captured bitmap is a solid uniform frame (e.g., blank white/black GeckoView
 * SurfaceView on PageErrorView or unrendered page) so TabZoomOverlay never flashes a blank rectangle.
 */
private fun isUniformBitmap(bmp: android.graphics.Bitmap): Boolean = runCatching {
    if (bmp.isRecycled) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.config == android.graphics.Bitmap.Config.HARDWARE) {
        return false
    }
    val w = bmp.width
    val h = bmp.height
    if (w < 8 || h < 8) return true
    val first = bmp.getPixel(w / 6, h / 6)
    val xs = intArrayOf(w / 6, w / 2, (w * 5) / 6)
    val ys = intArrayOf(h / 6, h / 2, (h * 5) / 6)
    for (x in xs) {
        for (y in ys) {
            if (bmp.getPixel(x, y) != first) return false
        }
    }
    true
}.getOrDefault(false)
