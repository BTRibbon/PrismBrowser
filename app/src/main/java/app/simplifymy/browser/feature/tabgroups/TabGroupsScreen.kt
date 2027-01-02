package app.simplifymy.browser.feature.tabgroups

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.CircularProgressIndicator
import app.simplifymy.browser.feature.manga.formatBytesShort
import androidx.compose.ui.res.stringResource
import app.simplifymy.browser.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.components
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.database.TabGroupSortMode
import app.simplifymy.browser.core.database.TabGroupSummary
import app.simplifymy.browser.core.manga.TranslatedChapterStore
import app.simplifymy.browser.core.previews.BadPreviewMatch
import app.simplifymy.browser.core.previews.BadPreviewReason
import app.simplifymy.browser.core.previews.HydrationProgress
import app.simplifymy.browser.core.previews.PreviewHydrator
import app.simplifymy.browser.core.tabgroups.GROUP_PALETTE
import app.simplifymy.browser.core.tabgroups.PinchGridMath
import app.simplifymy.browser.core.tabgroups.TabGroupRepository
import app.simplifymy.browser.ui.component.BindGridScrollFeedback
import app.simplifymy.browser.ui.component.BrowserDialog
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Checkbox
import app.simplifymy.browser.ui.component.EmptyState
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.FeedbackCue
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.GridScrollbarAndJumpOverlay
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.InputField
import app.simplifymy.browser.ui.component.LiquidGlassBottomSheet
import app.simplifymy.browser.ui.component.LiquidGlassDropdownMenu
import app.simplifymy.browser.ui.component.LocalHazeState
import app.simplifymy.browser.ui.component.MenuDivider
import dev.chrisbanes.haze.hazeSource
import app.simplifymy.browser.ui.component.MenuRow
import app.simplifymy.browser.ui.component.SavedTabPreview
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactileCombinedPress
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.component.touchThroughBarrier
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Space
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import mozilla.components.support.ktx.android.content.share
import java.util.Locale

@Composable
fun TabGroupsHub(
    viewModel: TabGroupsViewModel,
    onOpenUrl: (group: TabGroupEntity, savedTab: SavedTabEntity, openInNewTab: Boolean, cardRect: Rect?, bitmap: Bitmap?) -> Unit,
    onCropSavedTab: (SavedTabEntity) -> Unit,
    onPickPhotoForSavedTab: (SavedTabEntity) -> Unit,
    onPinCurrentViewForSavedTab: (SavedTabEntity) -> Unit,
    currentLiveUrl: String,
    activeSavedTabId: String? = null,
    hiddenMorphKey: String? = null,
    localChapterIds: Set<String> = emptySet(),
    remoteChapterIds: Set<String> = emptySet(),
    downloadingChapterIds: Set<String> = emptySet(),
    totalTranslatedDiskBytes: Long = 0L,
    realGroupNamesByTabId: Map<String, List<String>> = emptyMap(),
    onDownloadChapters: (List<String>) -> Unit = {},
    onFreeChapters: (List<String>) -> Unit = {},
    onCardBoundsReported: (key: String, rect: Rect) -> Unit = { _, _ -> },
    onOpenImport: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val translatedSummary by viewModel.translatedGroupSummary.collectAsStateWithLifecycle()
    val localChapterIds by viewModel.localChapterIds.collectAsStateWithLifecycle()
    val remoteChapterIds by viewModel.remoteChapterIds.collectAsStateWithLifecycle()
    val downloadingChapterIds by viewModel.downloadingChapterIds.collectAsStateWithLifecycle()
    val totalTranslatedDiskBytes by viewModel.totalTranslatedDiskBytes.collectAsStateWithLifecycle()
    val realGroupNamesByTabId by viewModel.realGroupNamesByTabId.collectAsStateWithLifecycle()
    val activeGroupId by viewModel.activeGroupId.collectAsStateWithLifecycle()
    val activeGroup by viewModel.activeGroup.collectAsStateWithLifecycle()
    val activeTabs by viewModel.activeTabs.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val hydration by viewModel.hydrationProgress.collectAsStateWithLifecycle()
    val badScanProgress by viewModel.badScanProgress.collectAsStateWithLifecycle()
    val badScanResults by viewModel.badScanResults.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val onDownloadChapters: (List<String>) -> Unit = { ids ->
        viewModel.downloadTranslatedChapters(ids) { ok, fail ->
            if (ok > 0) Haptics.success(context)
            val msg = when {
                ok > 0 && fail > 0 -> context.getString(R.string.translated_download_partial, ok, fail)
                ok > 0 -> context.getString(R.string.translated_download_done, ok)
                else -> context.getString(R.string.translated_download_none)
            }
            onNotice(msg)
        }
    }
    val onFreeChapters: (List<String>) -> Unit = { ids ->
        viewModel.freeLocalChapters(ids) { count, bytes ->
            if (count > 0) Haptics.success(context)
            onNotice(context.getString(R.string.translated_free_done, count, formatBytesShort(bytes)))
        }
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<TabGroupEntity?>(null) }
    var hydrateChoiceTargetGroupId by remember { mutableStateOf<String?>(null) }
    var hydrateChoiceSelectedTabs by remember { mutableStateOf<List<SavedTabEntity>?>(null) }
    var showHydrateChoiceDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTabletTwoPane = maxWidth >= 600.dp

        // Auto-select first group on tablet two-pane layout so right pane is immediately useful.
        LaunchedEffect(isTabletTwoPane, groups, activeGroupId) {
            if (isTabletTwoPane && activeGroupId == null && groups.isNotEmpty()) {
                viewModel.selectGroup(groups.first().group.id)
            }
        }

        if (isTabletTwoPane) {
            Row(Modifier.fillMaxSize()) {
                // Left rail: Tab Groups list
                Column(
                    modifier = Modifier
                        .width(264.dp)
                        .fillMaxHeight()
                        .background(BrowserTheme.colors.surface)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.tab_groups_title).uppercase(),
                            style = BrowserTheme.type.section,
                            color = BrowserTheme.colors.textMuted,
                            modifier = Modifier.weight(1f),
                        )
                        IconAction(BrowserIcons.Import, stringResource(R.string.tab_groups_import), onOpenImport, tint = BrowserTheme.colors.textMuted)
                        IconAction(BrowserIcons.Settings, stringResource(R.string.action_settings), onOpenSettings, tint = BrowserTheme.colors.textMuted)
                        IconAction(BrowserIcons.Plus, stringResource(R.string.tab_groups_new), { showCreateDialog = true }, tint = BrowserTheme.colors.accent)
                    }
                    if (groups.isEmpty() && translatedSummary.tabCount == 0) {
                        EmptyState(stringResource(R.string.tab_groups_sidebar_empty), icon = BrowserIcons.Folder)
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            item(key = TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID) {
                                TabletGroupRow(
                                    summary = translatedSummary,
                                    selected = activeGroupId == TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID,
                                    isVirtual = true,
                                    storageLabel = if (totalTranslatedDiskBytes > 0L) formatBytesShort(totalTranslatedDiskBytes) else null,
                                    onClick = { viewModel.selectGroup(TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID) },
                                    onEdit = {},
                                )
                            }
                            items(groups, key = { it.group.id }) { summary ->
                                val selected = summary.group.id == activeGroupId
                                TabletGroupRow(
                                    summary = summary,
                                    selected = selected,
                                    onClick = { viewModel.selectGroup(summary.group.id) },
                                    onEdit = { editingGroup = summary.group },
                                )
                            }
                        }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(BrowserTheme.colors.hairline))
                // Right pane: active group detail grid
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    val currentGroup = activeGroup
                    if (currentGroup != null) {
                        TabGroupDetailContent(
                            group = currentGroup,
                            allGroups = groups,
                            tabs = activeTabs,
                            searchQuery = searchQuery,
                            hydration = hydration,
                            showBackButton = false,
                            currentLiveUrl = currentLiveUrl,
                            activeSavedTabId = activeSavedTabId,
                            hiddenMorphKey = hiddenMorphKey,
                            localChapterIds = localChapterIds,
                            remoteChapterIds = remoteChapterIds,
                            downloadingChapterIds = downloadingChapterIds,
                            totalTranslatedDiskBytes = totalTranslatedDiskBytes,
                            realGroupNamesByTabId = realGroupNamesByTabId,
                            onDownloadChapters = onDownloadChapters,
                            onFreeChapters = onFreeChapters,
                            onCardBoundsReported = onCardBoundsReported,
                            onBack = {},
                            onSearchChange = viewModel::setSearchQuery,
                            onSortChange = { viewModel.setSortMode(currentGroup.id, it) },
                            onColumnsChange = { viewModel.setGridColumns(currentGroup.id, it) },
                            onEditGroup = { editingGroup = currentGroup },
                            onDeleteGroup = { viewModel.deleteGroup(currentGroup.id) },
                            onHydrateGroup = {
                                hydrateChoiceSelectedTabs = null
                                hydrateChoiceTargetGroupId = currentGroup.id
                                showHydrateChoiceDialog = true
                            },
                            onHydrateSelected = { chosenTabs ->
                                hydrateChoiceSelectedTabs = chosenTabs
                                showHydrateChoiceDialog = true
                            },
                            onTogglePauseHydration = viewModel::togglePauseHydration,
                            onCancelHydration = viewModel::cancelHydration,
                            onOpenImport = onOpenImport,
                            onOpenSettings = onOpenSettings,
                            onOpenTab = { saved, newTab, rect, bmp ->
                                viewModel.recordVisit(saved.id, null)
                                onOpenUrl(currentGroup, saved, newTab, rect, bmp)
                            },
                            onMoveTabs = { ids, targetId ->
                                viewModel.moveTabs(ids, currentGroup.id, targetId)
                                onNotice("Đã chuyển ${ids.size} thẻ")
                            },
                            onAddTabsToGroups = { ids, targetIds ->
                                viewModel.addTabsToGroups(ids, targetIds)
                                onNotice("Đã thêm vào ${targetIds.size} nhóm")
                            },
                            onCreateGroup = { name, color, cb ->
                                viewModel.createGroup(name, color) { g -> cb(g.id) }
                            },
                            onRemoveTabsFromGroup = { ids ->
                                viewModel.removeTabsFromGroup(currentGroup.id, ids)
                                onNotice("Đã bỏ ${ids.size} thẻ khỏi nhóm")
                            },
                            onDeleteTabsEverywhere = { ids ->
                                viewModel.deleteTabsEverywhere(ids)
                                onNotice("Đã xoá ${ids.size} thẻ khỏi mọi nhóm")
                            },
                            onRenameTab = viewModel::renameSavedTab,
                            onCropTab = onCropSavedTab,
                            onPickPhotoTab = onPickPhotoForSavedTab,
                            onPinCurrentViewTab = onPinCurrentViewForSavedTab,
                            onRefreshSinglePreview = viewModel::startHydrateSingle,
                            onResetAutoPreview = viewModel::resetPreviewToAuto,
                            onRewriteUrls = { selIds, oldP, newP, rehydrate ->
                                viewModel.rewriteTabsUrlPrefix(currentGroup.id, selIds, oldP, newP, rehydrate) { count ->
                                    onNotice("Đã đổi URL cho $count thẻ" + if (rehydrate && count > 0) " · đang tải preview mới" else "")
                                }
                            },
                            onAlignSingleTranslated = { savedId ->
                                viewModel.alignTranslatedTabToSource(currentGroup.id, savedId) { res ->
                                    if (res.status == TabGroupRepository.AlignSingleStatus.MOVED) Haptics.success(context)
                                    onNotice(formatAlignSingleNotice(context, res))
                                }
                            },
                            onAlignSelectedTranslated = { savedIds ->
                                viewModel.alignTranslatedTabsToSources(currentGroup.id, savedIds) { res ->
                                    if (res.movedCount > 0) Haptics.success(context)
                                    onNotice(formatAlignGroupNotice(context, res))
                                }
                            },
                            onAlignAllTranslated = {
                                viewModel.alignAllTranslatedTabsInGroup(currentGroup.id) { res ->
                                    if (res.movedCount > 0) Haptics.success(context)
                                    onNotice(formatAlignGroupNotice(context, res))
                                }
                            },
                            onNotice = onNotice,
                        )
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            GroupsEmptyCallout(
                                onCreateGroup = { showCreateDialog = true },
                                onImport = onOpenImport,
                            )
                        }
                    }
                }
            }
        } else {
            // Phone layout (< 600dp): Smooth animated Groups Overview <-> Group Detail
            AnimatedContent(
                targetState = activeGroup?.id,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(spring(dampingRatio = 0.86f, stiffness = 440f), initialScale = 0.96f)) togetherWith
                        (fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.97f))
                },
                label = "group_hub_transition",
            ) { groupId ->
            val currentGroup = when (groupId) {
                null -> null
                TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID -> translatedSummary.group
                else -> groups.firstOrNull { it.group.id == groupId }?.group
            }
            if (currentGroup != null) {
                TabGroupDetailContent(
                    group = currentGroup,
                    allGroups = groups,
                    tabs = activeTabs,
                    searchQuery = searchQuery,
                    hydration = hydration,
                    showBackButton = true,
                    currentLiveUrl = currentLiveUrl,
                    activeSavedTabId = activeSavedTabId,
                    hiddenMorphKey = hiddenMorphKey,
                    localChapterIds = localChapterIds,
                    remoteChapterIds = remoteChapterIds,
                    downloadingChapterIds = downloadingChapterIds,
                    totalTranslatedDiskBytes = totalTranslatedDiskBytes,
                    realGroupNamesByTabId = realGroupNamesByTabId,
                    onDownloadChapters = onDownloadChapters,
                    onFreeChapters = onFreeChapters,
                    onCardBoundsReported = onCardBoundsReported,
                    onBack = { viewModel.selectGroup(null) },
                    onSearchChange = viewModel::setSearchQuery,
                    onSortChange = { viewModel.setSortMode(currentGroup.id, it) },
                    onColumnsChange = { viewModel.setGridColumns(currentGroup.id, it) },
                    onEditGroup = { editingGroup = currentGroup },
                    onDeleteGroup = { viewModel.deleteGroup(currentGroup.id) },
                    onHydrateGroup = {
                        hydrateChoiceSelectedTabs = null
                        hydrateChoiceTargetGroupId = currentGroup.id
                        showHydrateChoiceDialog = true
                    },
                    onHydrateSelected = { chosenTabs ->
                        hydrateChoiceSelectedTabs = chosenTabs
                        showHydrateChoiceDialog = true
                    },
                    onTogglePauseHydration = viewModel::togglePauseHydration,
                    onCancelHydration = viewModel::cancelHydration,
                    onOpenImport = onOpenImport,
                    onOpenSettings = onOpenSettings,
                    onOpenTab = { saved, newTab, rect, bmp ->
                        viewModel.recordVisit(saved.id, null)
                        onOpenUrl(currentGroup, saved, newTab, rect, bmp)
                    },
                    onMoveTabs = { ids, targetId ->
                        viewModel.moveTabs(ids, currentGroup.id, targetId)
                        onNotice("Đã chuyển ${ids.size} thẻ")
                    },
                    onAddTabsToGroups = { ids, targetIds ->
                        viewModel.addTabsToGroups(ids, targetIds)
                        onNotice("Đã thêm vào ${targetIds.size} nhóm")
                    },
                    onCreateGroup = { name, color, cb ->
                        viewModel.createGroup(name, color) { g -> cb(g.id) }
                    },
                    onRemoveTabsFromGroup = { ids ->
                        viewModel.removeTabsFromGroup(currentGroup.id, ids)
                        onNotice("Đã bỏ ${ids.size} thẻ khỏi nhóm")
                    },
                    onDeleteTabsEverywhere = { ids ->
                        viewModel.deleteTabsEverywhere(ids)
                        onNotice("Đã xoá ${ids.size} thẻ khỏi mọi nhóm")
                    },
                    onRenameTab = viewModel::renameSavedTab,
                    onCropTab = onCropSavedTab,
                    onPickPhotoTab = onPickPhotoForSavedTab,
                    onPinCurrentViewTab = onPinCurrentViewForSavedTab,
                    onRefreshSinglePreview = viewModel::startHydrateSingle,
                    onResetAutoPreview = viewModel::resetPreviewToAuto,
                    onRewriteUrls = { selIds, oldP, newP, rehydrate ->
                        viewModel.rewriteTabsUrlPrefix(currentGroup.id, selIds, oldP, newP, rehydrate) { count ->
                            onNotice("Đã đổi URL cho $count thẻ" + if (rehydrate && count > 0) " · đang tải preview mới" else "")
                        }
                    },
                    onAlignSingleTranslated = { savedId ->
                        viewModel.alignTranslatedTabToSource(currentGroup.id, savedId) { res ->
                            if (res.status == TabGroupRepository.AlignSingleStatus.MOVED) Haptics.success(context)
                            onNotice(formatAlignSingleNotice(context, res))
                        }
                    },
                    onAlignSelectedTranslated = { savedIds ->
                        viewModel.alignTranslatedTabsToSources(currentGroup.id, savedIds) { res ->
                            if (res.movedCount > 0) Haptics.success(context)
                            onNotice(formatAlignGroupNotice(context, res))
                        }
                    },
                    onAlignAllTranslated = {
                        viewModel.alignAllTranslatedTabsInGroup(currentGroup.id) { res ->
                            if (res.movedCount > 0) Haptics.success(context)
                            onNotice(formatAlignGroupNotice(context, res))
                        }
                    },
                    onNotice = onNotice,
                )
            } else {
                PhoneGroupsOverview(
                    groups = groups,
                    translatedSummary = translatedSummary,
                    totalTranslatedDiskBytes = totalTranslatedDiskBytes,
                    hydration = hydration,
                    onSelectGroup = { viewModel.selectGroup(it.group.id) },
                    onEditGroup = { editingGroup = it.group },
                    onCreateGroup = { showCreateDialog = true },
                    onImport = onOpenImport,
                    onOpenSettings = onOpenSettings,
                    onHydrateAllMissing = {
                        hydrateChoiceTargetGroupId = null
                        showHydrateChoiceDialog = true
                    },
                    onTogglePauseHydration = viewModel::togglePauseHydration,
                    onCancelHydration = viewModel::cancelHydration,
                )
            }
            }
        }
    }

    if (showCreateDialog) {
        GroupEditorDialog(
            initial = null,
            onDismiss = { showCreateDialog = false },
            onSave = { name, color, _ ->
                viewModel.createGroup(name, color) { created ->
                    viewModel.selectGroup(created.id)
                }
                showCreateDialog = false
            },
        )
    }

    editingGroup?.let { group ->
        GroupEditorDialog(
            initial = group,
            onDismiss = { editingGroup = null },
            onSave = { name, color, pinned ->
                viewModel.updateGroupInfo(group.id, name, color, pinned)
                editingGroup = null
            },
        )
    }

    if (showHydrateChoiceDialog) {
        val targetGid = hydrateChoiceTargetGroupId
        val selectedList = hydrateChoiceSelectedTabs
        HydratePreviewChoiceDialog(
            onSelect = { onlyMissing ->
                showHydrateChoiceDialog = false
                hydrateChoiceSelectedTabs = null
                when {
                    !selectedList.isNullOrEmpty() -> viewModel.startHydrateSelected(selectedList, onlyMissing = onlyMissing)
                    targetGid != null -> viewModel.startHydrateGroup(targetGid, onlyMissing = onlyMissing)
                    else -> viewModel.startHydrateAll(onlyMissing = onlyMissing)
                }
            },
            onScanBad = {
                showHydrateChoiceDialog = false
                hydrateChoiceSelectedTabs = null
                viewModel.scanBadPreviews(groupId = targetGid)
            },
            onDismiss = {
                showHydrateChoiceDialog = false
                hydrateChoiceSelectedTabs = null
            },
        )
    }

    if (badScanProgress.scanning) {
        BrowserDialog(
            title = stringResource(R.string.bad_preview_scanning_title),
            onDismiss = {},
            confirmLabel = "",
            onConfirm = {},
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.bad_preview_scanning_body, badScanProgress.scanned, badScanProgress.total.coerceAtLeast(1)),
                    style = BrowserTheme.type.meta,
                    color = BrowserTheme.colors.textMuted,
                )
                LinearProgressIndicator(
                    progress = {
                        if (badScanProgress.total > 0) badScanProgress.scanned.toFloat() / badScanProgress.total else 0f
                    },
                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                )
            }
        }
    }

    badScanResults?.let { matches ->
        BadPreviewRepairDialog(
            matches = matches,
            onDeleteAndRetry = {
                viewModel.repairBadPreviews(matches, rehydrateAfter = true) { count ->
                    Haptics.success(context)
                    onNotice(context.getString(R.string.bad_preview_retrying_toast, count))
                }
            },
            onDeleteOnly = {
                viewModel.repairBadPreviews(matches, rehydrateAfter = false) { count ->
                    Haptics.success(context)
                    onNotice(context.getString(R.string.bad_preview_repaired_toast, count))
                }
            },
            onDismiss = viewModel::dismissBadScanResults,
        )
    }
}

@Composable
private fun PhoneGroupsOverview(
    groups: List<TabGroupSummary>,
    translatedSummary: TabGroupSummary,
    totalTranslatedDiskBytes: Long,
    hydration: HydrationProgress,
    onSelectGroup: (TabGroupSummary) -> Unit,
    onEditGroup: (TabGroupSummary) -> Unit,
    onCreateGroup: () -> Unit,
    onImport: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onHydrateAllMissing: () -> Unit,
    onTogglePauseHydration: () -> Unit,
    onCancelHydration: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Column(Modifier.fillMaxSize()) {
        // Compact header with Settings access directly from Tab Groups
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Space.toolbarInset, end = Space.toolbarInset, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.tab_groups_title),
                style = BrowserTheme.type.headline,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .liquidGlass(shape = CircleShape, elevated = false, surfaceAlpha = 0.72f, useBackdropBlur = false)
                    .tactilePress(scaleDown = 0.88f, onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    BrowserIcons.Settings,
                    contentDescription = stringResource(R.string.action_settings),
                    tint = colors.text,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        // Quick actions row (max 3 pills, never wraps!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.toolbarInset, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HeaderActionPill(
                icon = BrowserIcons.Plus,
                label = stringResource(R.string.tab_groups_new),
                accent = true,
                modifier = Modifier.weight(1f),
                onClick = onCreateGroup,
            )
            HeaderActionPill(
                icon = BrowserIcons.Import,
                label = stringResource(R.string.tab_groups_import),
                accent = false,
                modifier = Modifier.weight(1f),
                onClick = onImport,
            )
            HeaderActionPill(
                icon = BrowserIcons.Photo,
                label = stringResource(R.string.tab_groups_previews),
                accent = false,
                modifier = Modifier.weight(1f),
                onClick = onHydrateAllMissing,
            )
        }

        if (hydration.active) {
            HydrationStatusBanner(
                hydration = hydration,
                onTogglePause = onTogglePauseHydration,
                onCancel = onCancelHydration,
                modifier = Modifier.padding(horizontal = Space.toolbarInset, vertical = 4.dp),
            )
        }

        if (groups.isEmpty() && translatedSummary.tabCount == 0) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                GroupsEmptyCallout(onCreateGroup = onCreateGroup, onImport = onImport)
            }
        } else {
            val overviewScrollStore = LocalContext.current.components.scrollPositionStore
            val overviewKey = "groups_overview"
            val initialOverviewPos = remember { overviewScrollStore.get(overviewKey) }
            val overviewGrid = remember {
                LazyGridState(initialOverviewPos?.first ?: 0, initialOverviewPos?.second ?: 0)
            }
            @OptIn(FlowPreview::class)
            LaunchedEffect(overviewGrid) {
                snapshotFlow { overviewGrid.firstVisibleItemIndex to overviewGrid.firstVisibleItemScrollOffset }
                    .distinctUntilChanged()
                    .debounce(100)
                    .collect { (idx, off) ->
                        if (groups.isNotEmpty() || translatedSummary.tabCount > 0) overviewScrollStore.save(overviewKey, idx, off)
                    }
            }
            DisposableEffect(overviewGrid) {
                onDispose {
                    overviewScrollStore.save(
                        overviewKey,
                        overviewGrid.firstVisibleItemIndex,
                        overviewGrid.firstVisibleItemScrollOffset,
                    )
                }
            }
            BindGridScrollFeedback(overviewGrid)
            val overviewHaze = LocalHazeState.current
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    state = overviewGrid,
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (overviewHaze != null) Modifier.hazeSource(overviewHaze) else Modifier),
                    contentPadding = PaddingValues(start = Space.toolbarInset, end = Space.toolbarInset, top = Space.toolbarInset, bottom = 118.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(key = TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID) {
                        GroupFolderCard(
                            summary = translatedSummary,
                            isVirtual = true,
                            storageLabel = if (totalTranslatedDiskBytes > 0L) formatBytesShort(totalTranslatedDiskBytes) else null,
                            onClick = { onSelectGroup(translatedSummary) },
                            onLongClick = {},
                        )
                    }
                    items(groups, key = { it.group.id }) { summary ->
                        GroupFolderCard(
                            summary = summary,
                            onClick = { onSelectGroup(summary) },
                            onLongClick = { onEditGroup(summary) },
                        )
                    }
                }
                GridScrollbarAndJumpOverlay(
                    gridState = overviewGrid,
                    itemCount = groups.size + 1,
                    columns = 2,
                    bottomClearance = 88.dp,
                )
            }
        }
    }
}

@Composable
private fun GroupFolderCard(
    summary: TabGroupSummary,
    modifier: Modifier = Modifier,
    isVirtual: Boolean = false,
    storageLabel: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    val accent = Color(summary.group.colorArgb)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = if (colors.isLight) 0.10f else 0.15f),
                        colors.surface,
                    ),
                ),
            )
            .border(
                0.95.dp,
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = if (colors.isLight) 0.90f else 0.34f),
                        0.45f to (if (colors.isLight) Color.Black else Color.White).copy(alpha = 0.08f),
                        1.0f to Color.White.copy(alpha = if (colors.isLight) 0.50f else 0.16f),
                    ),
                ),
                RoundedCornerShape(24.dp),
            )
            .tactileCombinedPress(scaleDown = 0.965f, onLongClick = onLongClick, onClick = onClick)
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 2x2 collage of permanent saved previews (concentric 24dp - 9dp = 15dp!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.05f)
                .clip(RoundedCornerShape(15.dp))
                .background(colors.background.copy(alpha = if (colors.isLight) 0.55f else 0.85f)),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (r in 0..1) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        for (c in 0..1) {
                            val idx = r * 2 + c
                            val key = summary.previewKeys.getOrNull(idx)
                            if (key != null) {
                                SavedTabPreview(
                                    previewKey = key,
                                    targetWidthPx = 240,
                                    modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)),
                                )
                            } else {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.surfaceAlt)
                                        .background(accent.copy(alpha = 0.06f)),
                                )
                            }
                        }
                    }
                }
            }
            if (isVirtual && storageLabel != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(Radius.pill)
                        .background(Color(0xB8000000))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = storageLabel,
                        style = BrowserTheme.type.meta.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isVirtual) {
                Icon(BrowserIcons.Translate, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
            } else {
                Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
            }
            Text(
                summary.group.name,
                style = BrowserTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(Radius.pill)
                    .background(accent.copy(alpha = if (colors.isLight) 0.13f else 0.18f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    summary.tabCount.toString(),
                    style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                    color = accent,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun TabletGroupRow(
    summary: TabGroupSummary,
    selected: Boolean,
    isVirtual: Boolean = false,
    storageLabel: String? = null,
    onClick: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.16f) else colors.surfaceAlt.copy(alpha = 0.5f))
            .border(
                1.dp,
                if (selected) colors.accent.copy(alpha = 0.55f) else Color.Transparent,
                RoundedCornerShape(12.dp),
            )
            .tactileCombinedPress(scaleDown = 0.965f, onLongClick = onEdit, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isVirtual) {
            Icon(BrowserIcons.Translate, contentDescription = null, tint = Color(summary.group.colorArgb), modifier = Modifier.size(14.dp))
        } else {
            Box(Modifier.size(11.dp).clip(CircleShape).background(Color(summary.group.colorArgb)))
        }
        Column(Modifier.weight(1f)) {
            Text(
                summary.group.name,
                style = BrowserTheme.type.label,
                color = if (selected) colors.text else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isVirtual && storageLabel != null) {
                Text(
                    storageLabel,
                    style = BrowserTheme.type.meta,
                    color = colors.textFaint,
                    maxLines = 1,
                )
            }
        }
        Text(
            summary.tabCount.toString(),
            style = BrowserTheme.type.meta,
            color = if (selected) colors.accent else colors.textFaint,
            maxLines = 1,
        )
    }
}

@Composable
private fun TabGroupDetailContent(
    group: TabGroupEntity,
    allGroups: List<TabGroupSummary>,
    tabs: List<SavedTabInGroup>,
    searchQuery: String,
    hydration: HydrationProgress,
    showBackButton: Boolean,
    currentLiveUrl: String,
    activeSavedTabId: String? = null,
    hiddenMorphKey: String? = null,
    localChapterIds: Set<String> = emptySet(),
    remoteChapterIds: Set<String> = emptySet(),
    downloadingChapterIds: Set<String> = emptySet(),
    totalTranslatedDiskBytes: Long = 0L,
    realGroupNamesByTabId: Map<String, List<String>> = emptyMap(),
    onDownloadChapters: (List<String>) -> Unit = {},
    onFreeChapters: (List<String>) -> Unit = {},
    onCardBoundsReported: (key: String, rect: Rect) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSortChange: (TabGroupSortMode) -> Unit,
    onColumnsChange: (Int) -> Unit,
    onEditGroup: () -> Unit,
    onDeleteGroup: () -> Unit,
    onHydrateGroup: () -> Unit,
    onHydrateSelected: (List<SavedTabEntity>) -> Unit,
    onTogglePauseHydration: () -> Unit,
    onCancelHydration: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenTab: (SavedTabEntity, Boolean, Rect?, Bitmap?) -> Unit,
    onMoveTabs: (List<String>, String) -> Unit,
    onAddTabsToGroups: (List<String>, Collection<String>) -> Unit,
    onCreateGroup: (String, Long, (String) -> Unit) -> Unit,
    onRemoveTabsFromGroup: (List<String>) -> Unit,
    onDeleteTabsEverywhere: (List<String>) -> Unit,
    onRenameTab: (String, String) -> Unit,
    onCropTab: (SavedTabEntity) -> Unit,
    onPickPhotoTab: (SavedTabEntity) -> Unit,
    onPinCurrentViewTab: (SavedTabEntity) -> Unit,
    onRefreshSinglePreview: (SavedTabEntity) -> Unit,
    onResetAutoPreview: (String) -> Unit,
    onRewriteUrls: (Set<String>?, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onAlignSingleTranslated: (String) -> Unit = {},
    onAlignSelectedTranslated: (List<String>) -> Unit = {},
    onAlignAllTranslated: () -> Unit = {},
    onNotice: (String) -> Unit,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    var searching by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    var showSortMenu by remember { mutableStateOf(false) }
    var showGridMenu by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var confirmDeleteGroup by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    val multiSelect = selectedIds.isNotEmpty()
    val isVirtualTranslated = group.id == TabGroupRepository.VIRTUAL_TRANSLATED_GROUP_ID
    var showMoveSheet by remember { mutableStateOf(false) }
    var showAddGroupsSheet by remember { mutableStateOf(false) }
    var showBulkMore by remember { mutableStateOf(false) }
    var activeTabMenu by remember { mutableStateOf<SavedTabInGroup?>(null) }
    var renamingTab by remember { mutableStateOf<SavedTabEntity?>(null) }
    var targetIdsForPicker by remember { mutableStateOf<List<String>>(emptyList()) }
    var showRewriteDialog by remember { mutableStateOf(false) }
    var rewriteTargetIds by remember { mutableStateOf<Set<String>?>(null) }
    var pendingFreeChapterIds by remember { mutableStateOf<List<String>?>(null) }

    BackHandler(enabled = multiSelect || searching || showBackButton) {
        when {
            multiSelect -> selectedIds = emptySet()
            searching -> {
                onSearchChange("")
                searching = false
            }
            showBackButton -> onBack()
        }
    }

    LaunchedEffect(searching) {
        if (searching) searchFocus.requestFocus()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val defaultCols = remember(maxWidth) { PinchGridMath.defaultColumnsForWidthDp(maxWidth.value.toInt()) }
        val columns = if (group.gridColumns in PinchGridMath.MIN_COLUMNS..PinchGridMath.MAX_COLUMNS) {
            group.gridColumns
        } else {
            defaultCols
        }
        val currentColumns by rememberUpdatedState(columns)
        val containerWidthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val previewTargetPx = remember(columns, containerWidthPx) {
            PinchGridMath.targetPreviewWidthPx(columns, containerWidthPx)
        }

        Column(Modifier.fillMaxSize()) {
            // Group Header / Search Bar
            if (multiSelect) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceAlt)
                        .padding(horizontal = Space.gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(BrowserIcons.Close, "Clear selection", { selectedIds = emptySet() })
                    Text(
                        stringResource(R.string.general_selected_count, selectedIds.size),
                        style = BrowserTheme.type.title,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    )
                    Box(
                        modifier = Modifier
                            .clip(Radius.pill)
                            .background(colors.background)
                            .tactilePress(scaleDown = 0.92f) {
                                selectedIds = if (selectedIds.size == tabs.size) emptySet() else tabs.map { it.tab.id }.toSet()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            stringResource(
                                if (selectedIds.size == tabs.size) R.string.general_select_none
                                else R.string.general_select_all,
                            ),
                            style = BrowserTheme.type.label,
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
            } else if (searching) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(BrowserIcons.Back, "Close search", {
                        onSearchChange("")
                        searching = false
                    })
                    InputField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = stringResource(R.string.search_in_group, group.name),
                        modifier = Modifier.weight(1f).focusRequester(searchFocus),
                    )
                    if (searchQuery.isNotEmpty()) {
                        IconAction(BrowserIcons.Close, "Clear", { onSearchChange("") })
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showBackButton) {
                        IconAction(BrowserIcons.Back, "Back", onBack)
                    } else {
                        Spacer(Modifier.width(12.dp))
                    }
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Color(group.colorArgb)))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            group.name,
                            style = BrowserTheme.type.title,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (isVirtualTranslated) {
                                buildString {
                                    append(if (tabs.size == 1) stringResource(R.string.tab_groups_count_one) else stringResource(R.string.tab_groups_count_many, tabs.size))
                                    if (totalTranslatedDiskBytes > 0L) {
                                        append(" · ${formatBytesShort(totalTranslatedDiskBytes)}")
                                    }
                                    append(" · ${stringResource(R.string.translated_playlist_subtitle)}")
                                }
                            } else {
                                "${if (tabs.size == 1) stringResource(R.string.tab_groups_count_one) else stringResource(R.string.tab_groups_count_many, tabs.size)} · ${stringResource(R.string.tab_groups_pinch_hint)}"
                            },
                            style = BrowserTheme.type.meta,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconAction(BrowserIcons.Search, "Search", { searching = true })
                    Box {
                        IconAction(BrowserIcons.More, "More", { showOverflow = true })
                        LiquidGlassDropdownMenu(
                            expanded = showOverflow,
                            onDismissRequest = { showOverflow = false },
                        ) {
                            if (isVirtualTranslated) {
                                val missingLocalIds = tabs.mapNotNull { TranslatedChapterStore.extractChapterId(it.tab.url) }
                                    .filter { it !in localChapterIds }
                                val storedLocalIds = tabs.mapNotNull { TranslatedChapterStore.extractChapterId(it.tab.url) }
                                    .filter { it in localChapterIds }
                                if (missingLocalIds.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.translated_download_all_missing, missingLocalIds.size), {
                                        showOverflow = false
                                        Haptics.click(context)
                                        onDownloadChapters(missingLocalIds)
                                    }, icon = BrowserIcons.Download)
                                }
                                if (storedLocalIds.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.translated_free_all_storage, formatBytesShort(totalTranslatedDiskBytes)), {
                                        showOverflow = false
                                        pendingFreeChapterIds = storedLocalIds
                                    }, icon = BrowserIcons.Delete, destructive = true)
                                }
                                if (tabs.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.tab_groups_select), { showOverflow = false; selectedIds = setOf(tabs.first().tab.id) }, icon = BrowserIcons.Check)
                                }
                                MenuDivider()
                                MenuRow(stringResource(R.string.action_settings), { showOverflow = false; onOpenSettings() }, icon = BrowserIcons.Settings)
                            } else {
                                MenuRow(stringResource(R.string.tab_groups_render_live), { showOverflow = false; onHydrateGroup() }, icon = BrowserIcons.Photo)
                                if (tabs.any { TranslatedChapterStore.extractChapterId(it.tab.url) != null }) {
                                    MenuRow(stringResource(R.string.align_all_translated_menu), {
                                        showOverflow = false
                                        Haptics.tick(context)
                                        onAlignAllTranslated()
                                    }, icon = BrowserIcons.Move)
                                }
                                if (tabs.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.rewrite_url_menu), {
                                        showOverflow = false
                                        rewriteTargetIds = null
                                        showRewriteDialog = true
                                    }, icon = BrowserIcons.Edit)
                                }
                                MenuRow(stringResource(R.string.tab_groups_import), { showOverflow = false; onOpenImport() }, icon = BrowserIcons.Import)
                                MenuRow(stringResource(R.string.tab_groups_edit), { showOverflow = false; onEditGroup() }, icon = BrowserIcons.Edit)
                                if (tabs.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.tab_groups_select), { showOverflow = false; selectedIds = setOf(tabs.first().tab.id) }, icon = BrowserIcons.Check)
                                }
                                MenuDivider()
                                MenuRow(stringResource(R.string.action_settings), { showOverflow = false; onOpenSettings() }, icon = BrowserIcons.Settings)
                                MenuDivider()
                                MenuRow(stringResource(R.string.tab_groups_delete), { showOverflow = false; confirmDeleteGroup = true }, icon = BrowserIcons.Delete, destructive = true)
                            }
                        }
                    }
                }

                // Compact Sort & Grid Zoom Pills (strictly 2 clean pills!)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.toolbarInset, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val sortMode = TabGroupSortMode.entries.find { it.name == group.sortMode } ?: TabGroupSortMode.ADDED_DESC
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(Radius.pill)
                                .background(colors.surfaceAlt)
                                .border(1.dp, colors.hairline, Radius.pill)
                                .tactilePress(scaleDown = 0.92f) { showSortMenu = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(BrowserIcons.Sort, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
                            Text(sortMode.localizedLabel(), style = BrowserTheme.type.meta, color = colors.text, maxLines = 1, softWrap = false)
                        }
                        LiquidGlassDropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            TabGroupSortMode.entries.forEach { mode ->
                                MenuRow(
                                    label = mode.localizedLabel(),
                                    onClick = {
                                        showSortMenu = false
                                        Haptics.tick(context)
                                        onSortChange(mode)
                                    },
                                    value = if (mode == sortMode) "✓" else null,
                                )
                            }
                        }
                    }

                    Box {
                        Row(
                            modifier = Modifier
                                .clip(Radius.pill)
                                .background(colors.surfaceAlt)
                                .border(1.dp, colors.hairline, Radius.pill)
                                .tactilePress(scaleDown = 0.92f) { showGridMenu = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(BrowserIcons.Grid, contentDescription = null, tint = colors.accent, modifier = Modifier.size(14.dp))
                            Text("${columns}×", style = BrowserTheme.type.meta, color = colors.text, maxLines = 1, softWrap = false)
                        }
                        LiquidGlassDropdownMenu(
                            expanded = showGridMenu,
                            onDismissRequest = { showGridMenu = false },
                        ) {
                            (PinchGridMath.MIN_COLUMNS..PinchGridMath.MAX_COLUMNS).forEach { col ->
                                MenuRow(
                                    label = stringResource(R.string.columns_format, col),
                                    onClick = {
                                        showGridMenu = false
                                        Haptics.tick(context)
                                        onColumnsChange(col)
                                    },
                                    value = if (col == columns) "✓" else null,
                                )
                            }
                        }
                    }
                }
            }

            if (hydration.active) {
                HydrationStatusBanner(
                    hydration = hydration,
                    onTogglePause = onTogglePauseHydration,
                    onCancel = onCancelHydration,
                    modifier = Modifier.padding(horizontal = Space.toolbarInset, vertical = 4.dp),
                )
            }

            // Pinch-to-zoom grid (2x..8x): ONLY consumes when >= 2 fingers are down so
            // 1-finger scrolling and taps inside LazyVerticalGrid stay 100% butter-smooth.
            val pinchModifier = Modifier.pointerInput(group.id) {
                awaitEachGesture {
                    var zoomAcc = 1f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            val zoom = event.calculateZoom()
                            if (zoom != 1f) {
                                zoomAcc *= zoom
                                val (nextCol, nextAcc) = PinchGridMath.stepColumns(currentColumns, zoomAcc)
                                if (nextCol != currentColumns) {
                                    Haptics.scrubDetent(context)
                                    onColumnsChange(nextCol)
                                    event.changes.forEach { it.consume() }
                                }
                                zoomAcc = nextAcc
                            }
                        } else {
                            zoomAcc = 1f
                        }
                        if (pressedCount == 0) break
                    }
                }
            }

            val scrollStore = context.components.scrollPositionStore
            val scrollKey = "group:${group.id}"
            val initialSavedPos = remember(scrollKey) { scrollStore.get(scrollKey) }
            val gridState = remember(scrollKey) {
                LazyGridState(initialSavedPos?.first ?: 0, initialSavedPos?.second ?: 0)
            }
            var initializedKey by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(scrollKey, tabs.size) {
                if (tabs.isNotEmpty() && initializedKey != scrollKey) {
                    val saved = scrollStore.get(scrollKey)
                    if (saved != null) {
                        gridState.scrollToItem(
                            saved.first.coerceIn(0, tabs.lastIndex),
                            saved.second.coerceAtLeast(0),
                        )
                    } else {
                        // Default to BOTTOM when entering a group for the first time!
                        gridState.scrollToItem(tabs.lastIndex)
                    }
                    initializedKey = scrollKey
                }
            }

            @OptIn(FlowPreview::class)
            LaunchedEffect(scrollKey, gridState) {
                snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                    .distinctUntilChanged()
                    .debounce(100)
                    .collect { (idx, off) ->
                        if (initializedKey == scrollKey && tabs.isNotEmpty()) {
                            scrollStore.save(scrollKey, idx, off)
                        }
                    }
            }

            DisposableEffect(scrollKey, gridState) {
                onDispose {
                    if (initializedKey == scrollKey) {
                        scrollStore.save(
                            scrollKey,
                            gridState.firstVisibleItemIndex,
                            gridState.firstVisibleItemScrollOffset,
                        )
                    }
                }
            }

            BindGridScrollFeedback(gridState)

            val latestTabs by rememberUpdatedState(tabs)
            val latestSelectedIds by rememberUpdatedState(selectedIds)
            var suppressClickUntilMs by remember(group.id) { mutableLongStateOf(0L) }
            var activeDragCardId by remember(group.id) { mutableStateOf<String?>(null) }
            val liftScope = rememberCoroutineScope()
            var liftClearJob by remember(group.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
            DisposableEffect(group.id) {
                onDispose {
                    liftClearJob?.cancel()
                    activeDragCardId = null
                }
            }
            val setLiftedCard: (String) -> Unit = { id ->
                liftClearJob?.cancel()
                activeDragCardId = id
            }
            val releaseLiftedCard: () -> Unit = {
                liftClearJob?.cancel()
                liftClearJob = liftScope.launch {
                    kotlinx.coroutines.delay(500L)
                    activeDragCardId = null
                }
            }

            // Long-press to select + drag across cards to multi-select!
            // Keys intentionally exclude selectedIds so gesture never cancels on first selection.
            val dragMultiSelectModifier = Modifier.pointerInput(group.id, gridState) {
                var lastDraggedId: String? = null
                fun findTabIdAt(pos: androidx.compose.ui.geometry.Offset): String? {
                    val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                        val left = item.offset.x.toFloat()
                        val top = item.offset.y.toFloat()
                        pos.x in left..(left + item.size.width) && pos.y in top..(top + item.size.height)
                    } ?: return null
                    return info.key as? String ?: latestTabs.getOrNull(info.index)?.tab?.id
                }
                detectDragGesturesAfterLongPress(
                    onDragStart = { startOffset ->
                        suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 600L
                        val id = findTabIdAt(startOffset)
                        if (id != null) {
                            lastDraggedId = id
                            setLiftedCard(id)
                            Haptics.click(context)
                            selectedIds = latestSelectedIds + id
                        }
                    },
                    onDrag = { change, _ ->
                        suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 300L
                        val id = findTabIdAt(change.position)
                        if (id != null && id != lastDraggedId) {
                            lastDraggedId = id
                            setLiftedCard(id)
                            if (id !in latestSelectedIds) {
                                Haptics.scrubDetent(context)
                                selectedIds = latestSelectedIds + id
                            }
                        }
                    },
                    onDragEnd = {
                        suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 260L
                        lastDraggedId = null
                        releaseLiftedCard()
                    },
                    onDragCancel = {
                        suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 260L
                        lastDraggedId = null
                        releaseLiftedCard()
                    },
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth().then(pinchModifier)) {
                if (tabs.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyState(
                            when {
                                searchQuery.isNotBlank() -> "Không tìm thấy thẻ khớp \"$searchQuery\""
                                isVirtualTranslated -> stringResource(R.string.translated_playlist_empty)
                                else -> "Chưa có thẻ nào trong nhóm.\nDùng nút lưu nhanh trên trang web hoặc Nhập dữ liệu."
                            },
                        )
                    }
                } else {
                    val spacing = when {
                        columns >= 6 -> 4.dp
                        columns >= 4 -> 7.dp
                        else -> 11.dp
                    }
                    val detailHaze = LocalHazeState.current
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (detailHaze != null) Modifier.hazeSource(detailHaze) else Modifier)
                            .then(dragMultiSelectModifier),
                        contentPadding = PaddingValues(
                            start = if (columns >= 6) 6.dp else Space.toolbarInset,
                            end = if (columns >= 6) 6.dp else Space.toolbarInset,
                            top = 8.dp,
                            bottom = if (multiSelect) 184.dp else 118.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                        verticalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        items(tabs, key = { it.tab.id }) { item ->
                            val isSelected = item.tab.id in selectedIds
                            val isActiveOpen = activeSavedTabId != null && item.tab.id == activeSavedTabId
                            val chId = TranslatedChapterStore.extractChapterId(item.tab.url)
                            val realGroupsLabel = if (isVirtualTranslated) {
                                realGroupNamesByTabId[item.tab.id]?.takeIf { it.isNotEmpty() }?.joinToString(", ")
                            } else {
                                null
                            }
                            val isLifted = activeDragCardId == item.tab.id
                            SavedTabGridCard(
                                item = item,
                                columns = columns,
                                targetWidthPx = previewTargetPx,
                                multiSelect = multiSelect,
                                selected = isSelected,
                                isActiveOpen = isActiveOpen,
                                isDragLifted = isLifted,
                                hiddenForMorph = hiddenMorphKey == item.tab.id,
                                isCloudOnlyChapter = chId != null && chId !in localChapterIds,
                                isDownloadingChapter = chId != null && chId in downloadingChapterIds,
                                subtitleOverride = realGroupsLabel,
                                onBoundsMeasured = { rect -> onCardBoundsReported(item.tab.id, rect) },
                                onClick = { rect, bmp ->
                                    if (android.os.SystemClock.uptimeMillis() < suppressClickUntilMs) return@SavedTabGridCard
                                    if (multiSelect) {
                                        Haptics.tick(context)
                                        selectedIds = if (isSelected) selectedIds - item.tab.id else selectedIds + item.tab.id
                                    } else {
                                        Haptics.tick(context)
                                        scrollStore.save(
                                            scrollKey,
                                            gridState.firstVisibleItemIndex,
                                            gridState.firstVisibleItemScrollOffset,
                                        )
                                        onOpenTab(item.tab, false, rect, bmp)
                                    }
                                },
                                onLongClick = {
                                    Haptics.click(context)
                                    selectedIds = selectedIds + item.tab.id
                                },
                                modifier = Modifier
                                    .zIndex(if (isLifted) 4f else 0f)
                                    .animateItem(fadeInSpec = null, fadeOutSpec = null),
                            )
                        }
                    }

                    GridScrollbarAndJumpOverlay(
                        gridState = gridState,
                        itemCount = tabs.size,
                        columns = columns,
                        bottomClearance = if (multiSelect) 158.dp else 88.dp,
                    )
                }

                // Floating glass Bulk Action Dock (strictly narrow-row safe!)
                androidx.compose.animation.AnimatedVisibility(
                    visible = multiSelect,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 80.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 540.dp)
                            .fillMaxWidth()
                            .liquidGlass(shape = RoundedCornerShape(20.dp), elevated = true, surfaceAlpha = 0.72f)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!isVirtualTranslated) {
                            BulkDockButton(
                                icon = BrowserIcons.Move,
                                label = stringResource(R.string.tab_groups_move),
                                primary = true,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    targetIdsForPicker = selectedIds.toList()
                                    showMoveSheet = true
                                },
                            )
                        }
                        BulkDockButton(
                            icon = BrowserIcons.Layers,
                            label = stringResource(R.string.tab_groups_add_to),
                            primary = isVirtualTranslated,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                targetIdsForPicker = selectedIds.toList()
                                showAddGroupsSheet = true
                            },
                        )
                        BulkDockButton(
                            icon = BrowserIcons.ExternalOpenFallback,
                            label = stringResource(R.string.tab_groups_open),
                            primary = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val chosen = tabs.filter { it.tab.id in selectedIds }
                                chosen.forEachIndexed { idx, entry -> onOpenTab(entry.tab, idx > 0, null, null) }
                                selectedIds = emptySet()
                            },
                        )
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.background)
                                    .tactilePress(scaleDown = 0.88f) { showBulkMore = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(BrowserIcons.More, contentDescription = "More", tint = colors.text, modifier = Modifier.size(18.dp))
                            }
                            LiquidGlassDropdownMenu(
                                expanded = showBulkMore,
                                onDismissRequest = { showBulkMore = false },
                            ) {
                                MenuRow(stringResource(R.string.load_preview_selected, selectedIds.size), {
                                    val chosen = tabs.filter { it.tab.id in selectedIds }.map { it.tab }
                                    showBulkMore = false
                                    selectedIds = emptySet()
                                    if (chosen.isNotEmpty()) onHydrateSelected(chosen)
                                }, icon = BrowserIcons.Photo)
                                MenuRow(stringResource(R.string.rewrite_url_menu), {
                                    val ids = selectedIds
                                    showBulkMore = false
                                    selectedIds = emptySet()
                                    rewriteTargetIds = ids
                                    showRewriteDialog = true
                                }, icon = BrowserIcons.Edit)
                                val selectedChapterIds = tabs.filter { it.tab.id in selectedIds }
                                    .mapNotNull { TranslatedChapterStore.extractChapterId(it.tab.url) }
                                val selMissingLocal = selectedChapterIds.filter { it !in localChapterIds }
                                val selStoredLocal = selectedChapterIds.filter { it in localChapterIds }
                                if (selMissingLocal.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.translated_download_selected, selMissingLocal.size), {
                                        showBulkMore = false
                                        selectedIds = emptySet()
                                        Haptics.click(context)
                                        onDownloadChapters(selMissingLocal)
                                    }, icon = BrowserIcons.Download)
                                }
                                if (selStoredLocal.isNotEmpty()) {
                                    MenuRow(stringResource(R.string.translated_free_selected, selStoredLocal.size), {
                                        showBulkMore = false
                                        selectedIds = emptySet()
                                        pendingFreeChapterIds = selStoredLocal
                                    }, icon = BrowserIcons.Delete)
                                }
                                if (!isVirtualTranslated && tabs.any { it.tab.id in selectedIds && TranslatedChapterStore.extractChapterId(it.tab.url) != null }) {
                                    MenuRow(stringResource(R.string.align_selected_translated_menu), {
                                        val ids = selectedIds.toList()
                                        showBulkMore = false
                                        selectedIds = emptySet()
                                        Haptics.tick(context)
                                        onAlignSelectedTranslated(ids)
                                    }, icon = BrowserIcons.Move)
                                }
                                if (selectedIds.size == 1) {
                                    val single = tabs.firstOrNull { it.tab.id == selectedIds.first() }
                                    if (single != null) {
                                        MenuDivider()
                                        MenuRow("Tuỳ chọn thẻ này…", {
                                            showBulkMore = false
                                            selectedIds = emptySet()
                                            activeTabMenu = single
                                        }, icon = BrowserIcons.Edit)
                                    }
                                }
                                MenuDivider()
                                if (!isVirtualTranslated) {
                                    MenuRow(stringResource(R.string.remove_from_group_count, selectedIds.size), {
                                        showBulkMore = false
                                        onRemoveTabsFromGroup(selectedIds.toList())
                                        selectedIds = emptySet()
                                    }, icon = BrowserIcons.Close)
                                }
                                MenuRow(stringResource(R.string.delete_everywhere_count, selectedIds.size), {
                                    showBulkMore = false
                                    onDeleteTabsEverywhere(selectedIds.toList())
                                    selectedIds = emptySet()
                                }, icon = BrowserIcons.Delete, destructive = true)
                            }
                        }
                    }
                }
            }
        }
    }

    // Single-tab action sheet
    activeTabMenu?.let { item ->
        val isCurrentLive = currentLiveUrl.isNotBlank() &&
            item.tab.normalizedUrl == app.simplifymy.browser.core.tabgroups.UrlNormalizer.normalize(currentLiveUrl)
        val chId = TranslatedChapterStore.extractChapterId(item.tab.url)
        val isTranslatedChapter = chId != null
        val isLocal = chId != null && chId in localChapterIds
        SingleTabActionSheet(
            item = item,
            isCurrentLive = isCurrentLive,
            isTranslatedChapter = isTranslatedChapter,
            isVirtualGroup = isVirtualTranslated,
            onDownloadChapter = if (chId != null && !isLocal) {
                {
                    activeTabMenu = null
                    Haptics.click(context)
                    onDownloadChapters(listOf(chId))
                }
            } else null,
            onFreeChapterStorage = if (chId != null && isLocal) {
                {
                    activeTabMenu = null
                    pendingFreeChapterIds = listOf(chId)
                }
            } else null,
            onAlignToSource = if (isTranslatedChapter && !isVirtualTranslated) {
                {
                    activeTabMenu = null
                    Haptics.tick(context)
                    onAlignSingleTranslated(item.tab.id)
                }
            } else null,
            onDismiss = { activeTabMenu = null },
            onOpen = { activeTabMenu = null; onOpenTab(item.tab, false, null, null) },
            onOpenNewTab = { activeTabMenu = null; onOpenTab(item.tab, true, null, null) },
            onSelectMultiple = { activeTabMenu = null; selectedIds = setOf(item.tab.id) },
            onMove = {
                activeTabMenu = null
                targetIdsForPicker = listOf(item.tab.id)
                showMoveSheet = true
            },
            onAddToGroups = {
                activeTabMenu = null
                targetIdsForPicker = listOf(item.tab.id)
                showAddGroupsSheet = true
            },
            onPinCurrentView = { activeTabMenu = null; onPinCurrentViewTab(item.tab) },
            onCropPreview = { activeTabMenu = null; onCropTab(item.tab) },
            onPickPhoto = { activeTabMenu = null; onPickPhotoTab(item.tab) },
            onRefreshPreview = { activeTabMenu = null; onRefreshSinglePreview(item.tab) },
            onResetAutoPreview = { activeTabMenu = null; onResetAutoPreview(item.tab.id); onNotice("Preview unlocked for auto-update") },
            onRename = { activeTabMenu = null; renamingTab = item.tab },
            onCopyUrl = {
                activeTabMenu = null
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("URL", item.tab.url))
                onNotice("URL copied")
            },
            onShare = { activeTabMenu = null; context.share(item.tab.url) },
            onRemoveFromGroup = { activeTabMenu = null; onRemoveTabsFromGroup(listOf(item.tab.id)) },
            onDeleteEverywhere = { activeTabMenu = null; onDeleteTabsEverywhere(listOf(item.tab.id)) },
        )
    }

    // Move to Group Sheet (single target)
    if (showMoveSheet) {
        GroupPickerSheet(
            title = stringResource(R.string.move_tabs_title, targetIdsForPicker.size),
            groups = allGroups.filter { it.group.id != group.id },
            multiSelect = false,
            onCreateGroup = onCreateGroup,
            onConfirm = { chosenIds ->
                val targetId = chosenIds.firstOrNull()
                if (targetId != null) {
                    onMoveTabs(targetIdsForPicker, targetId)
                    selectedIds = emptySet()
                }
                showMoveSheet = false
            },
            onDismiss = { showMoveSheet = false },
        )
    }

    // Add to Multiple Groups Sheet
    if (showAddGroupsSheet) {
        GroupPickerSheet(
            title = stringResource(R.string.add_tabs_title, targetIdsForPicker.size),
            groups = allGroups,
            multiSelect = true,
            onCreateGroup = onCreateGroup,
            onConfirm = { chosenIds ->
                if (chosenIds.isNotEmpty()) {
                    onAddTabsToGroups(targetIdsForPicker, chosenIds)
                    selectedIds = emptySet()
                }
                showAddGroupsSheet = false
            },
            onDismiss = { showAddGroupsSheet = false },
        )
    }

    // Rename dialog
    renamingTab?.let { tab ->
        var text by remember(tab.id) { mutableStateOf(tab.title) }
        BrowserDialog(
            title = stringResource(R.string.tab_groups_rename),
            onDismiss = { renamingTab = null },
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = {
                onRenameTab(tab.id, text)
                renamingTab = null
            },
            dismissLabel = stringResource(R.string.action_cancel),
        ) {
            InputField(value = text, onValueChange = { text = it }, placeholder = stringResource(R.string.rename_tab_placeholder), modifier = Modifier.fillMaxWidth())
        }
    }

    pendingFreeChapterIds?.let { ids ->
        val allBackedUp = ids.all { it in remoteChapterIds }
        BrowserDialog(
            title = stringResource(R.string.translated_free_confirm_title, ids.size),
            onDismiss = { pendingFreeChapterIds = null },
            confirmLabel = stringResource(R.string.manga_reader_free_storage_confirm),
            onConfirm = {
                pendingFreeChapterIds = null
                onFreeChapters(ids)
            },
            dismissLabel = stringResource(R.string.action_cancel),
            destructiveConfirm = true,
        ) {
            Text(
                text = if (allBackedUp) {
                    stringResource(R.string.translated_free_confirm_backed_up)
                } else {
                    stringResource(R.string.translated_free_confirm_not_all_backed_up)
                },
                style = BrowserTheme.type.body,
                color = colors.textMuted,
            )
        }
    }

    if (confirmDeleteGroup) {
        BrowserDialog(
            title = stringResource(R.string.delete_group_confirm_title, group.name),
            onDismiss = { confirmDeleteGroup = false },
            confirmLabel = stringResource(R.string.download_remove_confirm),
            onConfirm = {
                Haptics.heavy(context)
                confirmDeleteGroup = false
                onDeleteGroup()
            },
            dismissLabel = stringResource(R.string.action_cancel),
            destructiveConfirm = true,
        ) {
            Text(
                stringResource(R.string.delete_group_confirm_msg, tabs.size),
                style = BrowserTheme.type.body,
                color = colors.textMuted,
            )
        }
    }

    if (showRewriteDialog) {
        val candidates = remember(tabs, rewriteTargetIds) {
            val sel = rewriteTargetIds
            if (sel.isNullOrEmpty()) tabs.map { it.tab } else tabs.filter { it.tab.id in sel }.map { it.tab }
        }
        val suggestedOld = remember(candidates) {
            app.simplifymy.browser.core.tabgroups.UrlPrefixRewriter.mostCommonHost(candidates.map { it.url })
        }
        var oldPrefix by remember(showRewriteDialog) { mutableStateOf(suggestedOld) }
        var newPrefix by remember(showRewriteDialog) { mutableStateOf("") }
        var rehydrate by remember(showRewriteDialog) { mutableStateOf(true) }
        val matchCount = remember(candidates, oldPrefix, newPrefix) {
            if (oldPrefix.isBlank() || newPrefix.isBlank()) {
                if (oldPrefix.isBlank()) 0
                else candidates.count {
                    app.simplifymy.browser.core.tabgroups.UrlPrefixRewriter.rewriteUrlPrefix(it.url, oldPrefix, "__check__.invalid") != null
                }
            } else {
                candidates.count {
                    app.simplifymy.browser.core.tabgroups.UrlPrefixRewriter.rewriteUrlPrefix(it.url, oldPrefix, newPrefix) != null
                }
            }
        }
        BrowserDialog(
            title = stringResource(R.string.rewrite_url_title),
            onDismiss = { showRewriteDialog = false },
            confirmLabel = stringResource(R.string.rewrite_url_apply),
            onConfirm = {
                if (matchCount > 0 && oldPrefix.isNotBlank() && newPrefix.isNotBlank()) {
                    Haptics.click(context)
                    onRewriteUrls(rewriteTargetIds, oldPrefix.trim(), newPrefix.trim(), rehydrate)
                    showRewriteDialog = false
                }
            },
            dismissLabel = stringResource(R.string.action_cancel),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.rewrite_url_desc),
                    style = BrowserTheme.type.meta,
                    color = colors.textMuted,
                )
                InputField(
                    value = oldPrefix,
                    onValueChange = { oldPrefix = it },
                    placeholder = stringResource(R.string.rewrite_url_old_hint),
                    modifier = Modifier.fillMaxWidth(),
                )
                InputField(
                    value = newPrefix,
                    onValueChange = { newPrefix = it },
                    placeholder = stringResource(R.string.rewrite_url_new_hint),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.rewrite_url_match_count, matchCount, candidates.size),
                    style = BrowserTheme.type.meta,
                    color = if (matchCount > 0) colors.accent else colors.textMuted,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .tactilePress(scaleDown = 0.97f) { rehydrate = !rehydrate }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.rewrite_url_rehydrate),
                        style = BrowserTheme.type.label,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Checkbox(checked = rehydrate)
                }
            }
        }
    }
}

@Composable
private fun HydratePreviewChoiceDialog(
    onSelect: (onlyMissing: Boolean) -> Unit,
    onScanBad: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BrowserTheme.colors
    val context = LocalContext.current
    BrowserDialog(
        title = stringResource(R.string.hydrate_choice_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.hydrate_only_missing_cta),
        onConfirm = {
            Haptics.click(context)
            onSelect(true)
        },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radius.control)
                    .background(colors.background)
                    .border(1.dp, colors.accent.copy(alpha = 0.5f), Radius.control)
                    .tactilePress(scaleDown = 0.97f, cue = FeedbackCue.WARM_CLICK) {
                        onSelect(true)
                    }
                    .padding(12.dp),
            ) {
                Text(stringResource(R.string.hydrate_only_missing), style = BrowserTheme.type.label, color = colors.text)
                Text(stringResource(R.string.hydrate_only_missing_hint), style = BrowserTheme.type.meta, color = colors.textMuted)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radius.control)
                    .background(colors.background)
                    .border(1.dp, colors.hairline, Radius.control)
                    .tactilePress(scaleDown = 0.97f, cue = FeedbackCue.WARM_CLICK) {
                        onSelect(false)
                    }
                    .padding(12.dp),
            ) {
                Text(stringResource(R.string.hydrate_all), style = BrowserTheme.type.label, color = colors.text)
                Text(stringResource(R.string.hydrate_all_hint), style = BrowserTheme.type.meta, color = colors.textMuted)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radius.control)
                    .background(colors.danger.copy(alpha = 0.08f))
                    .border(1.dp, colors.danger.copy(alpha = 0.42f), Radius.control)
                    .tactilePress(scaleDown = 0.97f, cue = FeedbackCue.WARM_CLICK) {
                        onScanBad()
                    }
                    .padding(12.dp),
            ) {
                Text(stringResource(R.string.hydrate_scan_bad), style = BrowserTheme.type.label, color = colors.danger)
                Text(stringResource(R.string.hydrate_scan_bad_hint), style = BrowserTheme.type.meta, color = colors.textMuted)
            }
        }
    }
}

@Composable
private fun BadPreviewRepairDialog(
    matches: List<BadPreviewMatch>,
    onDeleteAndRetry: () -> Unit,
    onDeleteOnly: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BrowserTheme.colors
    val context = LocalContext.current
    val rateOrErrCount = remember(matches) {
        matches.count { it.reason == BadPreviewReason.RATE_LIMITED || it.reason == BadPreviewReason.ERROR_PAGE }
    }
    val blankCount = remember(matches) {
        matches.count { it.reason == BadPreviewReason.BLANK_OR_BROKEN }
    }
    if (matches.isEmpty()) {
        BrowserDialog(
            title = stringResource(R.string.bad_preview_result_title),
            onDismiss = onDismiss,
            confirmLabel = stringResource(R.string.action_done),
            onConfirm = onDismiss,
        ) {
            Text(
                stringResource(R.string.bad_preview_none_found),
                style = BrowserTheme.type.body,
                color = colors.text,
            )
        }
        return
    }
    BrowserDialog(
        title = stringResource(R.string.bad_preview_result_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.bad_preview_delete_and_retry),
        onConfirm = {
            Haptics.click(context)
            onDeleteAndRetry()
        },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.bad_preview_summary, matches.size, rateOrErrCount, blankCount),
                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                color = colors.danger,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(matches.take(12), key = { it.tab.id }) { m ->
                    Box(
                        modifier = Modifier
                            .size(width = 72.dp, height = 90.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, colors.danger.copy(alpha = 0.55f), RoundedCornerShape(10.dp)),
                    ) {
                        SavedTabPreview(
                            previewKey = m.tab.previewKey,
                            targetWidthPx = 180,
                            modifier = Modifier.fillMaxSize(),
                            fallbackUrl = m.tab.url,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radius.control)
                    .background(colors.background)
                    .border(1.dp, colors.hairline, Radius.control)
                    .tactilePress(scaleDown = 0.97f, cue = FeedbackCue.WARM_CLICK) {
                        onDeleteOnly()
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.bad_preview_delete_only),
                    style = BrowserTheme.type.label,
                    color = colors.text,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val BrowserIcons.ExternalOpenFallback: ImageVector get() = Forward

@Composable
private fun SavedTabGridCard(
    item: SavedTabInGroup,
    columns: Int,
    targetWidthPx: Int,
    multiSelect: Boolean,
    selected: Boolean,
    isActiveOpen: Boolean = false,
    isDragLifted: Boolean = false,
    hiddenForMorph: Boolean = false,
    isCloudOnlyChapter: Boolean = false,
    isDownloadingChapter: Boolean = false,
    subtitleOverride: String? = null,
    onBoundsMeasured: (Rect) -> Unit = {},
    onClick: (Rect?, Bitmap?) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BrowserTheme.colors
    val shape = RoundedCornerShape(
        when {
            columns == 1 -> 20.dp
            columns >= 6 -> 6.dp
            else -> 16.dp
        },
    )
    val locked = item.tab.parsedPreviewMode.isCustomLocked
    val cardBoundsRef = remember { arrayOfNulls<Rect>(1) }
    val loadedBitmapRef = remember(item.tab.previewKey) { arrayOfNulls<Bitmap>(1) }
    val liftScale by animateFloatAsState(
        targetValue = if (isDragLifted) 1.085f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 340f),
        label = "saved_card_lift",
    )
    val liftShadow by animateDpAsState(
        targetValue = if (isDragLifted) 28.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 360f),
        label = "saved_card_shadow",
    )
    val liftOffsetY by animateDpAsState(
        targetValue = if (isDragLifted) (-4).dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 360f),
        label = "saved_card_offset_y",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = if (hiddenForMorph) 0f else 1f
                scaleX = liftScale
                scaleY = liftScale
                translationY = liftOffsetY.toPx()
                shadowElevation = liftShadow.toPx()
                this.shape = shape
                clip = false
            }
            .clip(shape)
            .background(if (columns >= 4) colors.surface else Color.Transparent)
            .tactilePress(
                scaleDown = if (isDragLifted) 1f else 0.965f,
                hapticOnClick = false,
            ) { onClick(cardBoundsRef[0], loadedBitmapRef[0]) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(
                    when {
                        columns == 1 -> 1.18f
                        columns >= 6 -> 0.78f
                        else -> 0.8f
                    },
                )
                .onGloballyPositioned {
                    val b = it.boundsInRoot()
                    cardBoundsRef[0] = b
                    if (b.width > 10f && b.height > 10f) onBoundsMeasured(b)
                }
                .clip(shape)
                .border(
                    width = if (isDragLifted) 3.5.dp else if (selected || isActiveOpen) 2.dp else 0.85.dp,
                    color = if (isDragLifted) colors.accent else if (selected || isActiveOpen) colors.accent else colors.hairline.copy(alpha = 0.7f),
                    shape = shape,
                ),
        ) {
            SavedTabPreview(
                previewKey = item.tab.previewKey,
                targetWidthPx = targetWidthPx,
                fallbackUrl = item.tab.url,
                modifier = Modifier.fillMaxSize(),
                onBitmapLoaded = { loadedBitmapRef[0] = it },
            )
            if (isDragLifted) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(Color.White.copy(alpha = 0.20f))
                        .border(1.5.dp, Color.White.copy(alpha = 0.92f), shape),
                )
            }
            if (!multiSelect && isActiveOpen && columns <= 4) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(Radius.pill)
                        .background(colors.accent)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        stringResource(R.string.tab_open_now),
                        style = BrowserTheme.type.meta,
                        color = colors.onAccent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            // Selection circle ONLY shown in multi-select mode (per repo UI rules)
            if (multiSelect) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (columns >= 6) 3.dp else 7.dp)
                        .shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
                        .size(if (columns >= 6) 17.dp else 23.dp)
                        .clip(CircleShape)
                        .background(if (selected) colors.accent else Color(0xB8000000))
                        .border(if (columns >= 6) 1.5.dp else 2.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(BrowserIcons.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(if (columns >= 6) 10.dp else 14.dp))
                    }
                }
            } else if (locked && columns <= 4) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA000000))
                        .padding(4.dp),
                ) {
                    Icon(BrowserIcons.Pin, contentDescription = "Custom pinned preview", tint = colors.accent, modifier = Modifier.size(11.dp))
                }
            }
            if (!multiSelect && (isDownloadingChapter || isCloudOnlyChapter) && columns <= 6) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(if (columns >= 5) 4.dp else 5.dp)
                        .clip(Radius.pill)
                        .background(Color(0xCC000000))
                        .border(0.75.dp, Color.White.copy(alpha = 0.28f), Radius.pill)
                        .padding(horizontal = if (columns >= 5) 5.dp else 6.dp, vertical = 3.dp),
                ) {
                    if (isDownloadingChapter) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = colors.accent,
                        )
                    } else {
                        Icon(
                            BrowserIcons.Download,
                            contentDescription = "Cloud only",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            if (!multiSelect && item.groupCount > 1 && columns <= 3) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .clip(Radius.pill)
                        .background(Color(0xB8000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("${item.groupCount}g", style = BrowserTheme.type.meta, color = Color.White, maxLines = 1, softWrap = false)
                }
            }
        }
        if (columns <= 3) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = if (columns == 1) 8.dp else 6.dp, start = 2.dp, end = 2.dp, bottom = if (columns == 1) 4.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Favicon(item.tab.url, size = if (columns == 1) 18.dp else 15.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        item.tab.title.ifBlank { item.tab.domain },
                        style = if (columns == 1) BrowserTheme.type.title else BrowserTheme.type.label,
                        color = colors.text,
                        maxLines = if (columns == 1) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitleOverride ?: item.tab.domain,
                        style = BrowserTheme.type.meta,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (columns <= 5) {
            Text(
                item.tab.title.ifBlank { item.tab.domain },
                style = BrowserTheme.type.meta,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun BulkDockButton(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) colors.accent else colors.background)
            .tactilePress(scaleDown = 0.94f, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = label, tint = if (primary) colors.onAccent else colors.text, modifier = Modifier.size(15.dp))
        Text(
            label,
            style = BrowserTheme.type.label,
            color = if (primary) colors.onAccent else colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeaderActionPill(
    icon: ImageVector,
    label: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = modifier
            .then(
                if (accent) {
                    Modifier
                        .clip(Radius.pill)
                        .background(Brush.verticalGradient(listOf(colors.accent, colors.accent.copy(alpha = 0.88f))))
                        .border(
                            0.75.dp,
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), Color.Transparent)),
                            Radius.pill,
                        )
                } else {
                    Modifier.liquidGlass(shape = Radius.pill, elevated = false)
                },
            )
            .tactilePress(scaleDown = 0.94f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = label, tint = if (accent) colors.onAccent else colors.text, modifier = Modifier.size(14.dp))
        Text(
            label,
            style = BrowserTheme.type.label.copy(
                fontSize = 13.sp,
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (accent) colors.onAccent else colors.text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TabGroupSortMode.localizedLabel(): String = when (this) {
    TabGroupSortMode.MANUAL -> stringResource(R.string.sort_manual)
    TabGroupSortMode.ADDED_DESC -> stringResource(R.string.sort_newest)
    TabGroupSortMode.ADDED_ASC -> stringResource(R.string.sort_oldest)
    TabGroupSortMode.VISITED_DESC -> stringResource(R.string.sort_visited)
    TabGroupSortMode.TITLE_ASC -> stringResource(R.string.sort_title_asc)
    TabGroupSortMode.TITLE_DESC -> stringResource(R.string.sort_title_desc)
    TabGroupSortMode.DOMAIN_ASC -> stringResource(R.string.sort_domain)
    TabGroupSortMode.CUSTOM_PREVIEW_FIRST -> stringResource(R.string.sort_pinned)
}

@Composable
private fun HydrationStatusBanner(
    hydration: HydrationProgress,
    onTogglePause: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BrowserTheme.colors
    val isVi = Locale.getDefault().language == "vi"
    val isMetadata = hydration.phase == "metadata"
    val localizedStage = when {
        isMetadata -> stringResource(R.string.hydrating_scanning_fast)
        hydration.stage.startsWith("Rendering") -> stringResource(R.string.hydrating_rendering)
        hydration.stage.startsWith("Fetching") -> stringResource(R.string.hydrating_fetching)
        else -> hydration.stage
    }
    val progressLabel = if (isMetadata) {
        if (hydration.completed > 0) {
            stringResource(R.string.hydrating_scanned_with_done, hydration.scanned, hydration.total, hydration.completed)
        } else {
            "$localizedStage (${hydration.scanned}/${hydration.total})"
        }
    } else {
        "$localizedStage (${hydration.completed}/${hydration.total})"
    }
    val etaText = if (!hydration.paused) PreviewHydrator.formatEta(hydration.estimatedRemainingMs, isVi) else ""
    val rawFraction = if (hydration.total > 0) {
        if (isMetadata) {
            ((hydration.scanned * 0.15f + hydration.completed * 0.85f) / hydration.total.toFloat()).coerceIn(0f, 1f)
        } else {
            (hydration.completed.toFloat() / hydration.total.toFloat()).coerceIn(0f, 1f)
        }
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = tween(240),
        label = "hydration_progress",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.85f, stiffness = 420f))
            .liquidGlass(shape = RoundedCornerShape(16.dp), elevated = false, surfaceAlpha = 0.92f)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Row 1: Stage + counter on left, dedicated tabular-num ETA pill + controls on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = progressLabel,
                style = BrowserTheme.type.meta.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (etaText.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clip(Radius.pill)
                        .background(colors.background.copy(alpha = 0.72f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = etaText,
                        style = BrowserTheme.type.meta.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.textMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (hydration.stage.startsWith("Rendering")) {
                IconAction(
                    icon = if (hydration.paused) BrowserIcons.Play else BrowserIcons.Pause,
                    label = if (hydration.paused) "Resume" else "Pause",
                    onClick = onTogglePause,
                    modifier = Modifier.size(30.dp),
                )
            }
            IconAction(BrowserIcons.Close, "Cancel", onCancel, modifier = Modifier.size(30.dp), tint = colors.textMuted)
        }
        // Row 2: Always-present single-line item title (prevents vertical jitter!)
        Text(
            text = hydration.currentTitle.ifBlank { " " },
            style = BrowserTheme.type.meta,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Row 3: Dedicated full-width rate-limit/cooldown pill (never truncated, no double ellipsis!)
        if (hydration.cooldownNote.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accent.copy(alpha = 0.12f))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            ) {
                Text(
                    text = hydration.cooldownNote,
                    style = BrowserTheme.type.meta.copy(
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.accent,
                    maxLines = 2,
                )
            }
        }
        LinearProgressIndicator(
            progress = { animatedFraction },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(Radius.pill),
            color = colors.accent,
            trackColor = colors.background,
        )
    }
}

@Composable
private fun GroupsEmptyCallout(
    onCreateGroup: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Column(
        modifier = Modifier.padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .liquidGlass(shape = CircleShape, elevated = false, accentTint = colors.accent, surfaceAlpha = 0.14f, useBackdropBlur = false),
            contentAlignment = Alignment.Center,
        ) {
            Icon(BrowserIcons.Folder, contentDescription = null, tint = colors.accent, modifier = Modifier.size(30.dp))
        }
        Text(stringResource(R.string.tab_groups_empty_title), style = BrowserTheme.type.title, color = colors.text)
        Text(
            stringResource(R.string.tab_groups_empty_body),
            style = BrowserTheme.type.body,
            color = colors.textMuted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            Box(
                modifier = Modifier
                    .liquidGlass(
                        shape = CircleShape,
                        elevated = true,
                        accentTint = colors.accent,
                        variant = app.simplifymy.browser.ui.component.GlassVariant.Prominent,
                        useBackdropBlur = false,
                    )
                    .tactilePress(scaleDown = 0.94f, cue = FeedbackCue.WARM_CLICK, onClick = onCreateGroup)
                    .padding(horizontal = 20.dp, vertical = 11.dp),
            ) {
                Text(stringResource(R.string.tab_groups_create_btn), style = BrowserTheme.type.label, color = colors.onAccent, maxLines = 1, softWrap = false)
            }
            Box(
                modifier = Modifier
                    .liquidGlass(
                        shape = CircleShape,
                        elevated = false,
                        useBackdropBlur = false,
                    )
                    .tactilePress(scaleDown = 0.94f, onClick = onImport)
                    .padding(horizontal = 20.dp, vertical = 11.dp),
            ) {
                Text(stringResource(R.string.tab_groups_import), style = BrowserTheme.type.label, color = colors.text, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun GroupEditorDialog(
    initial: TabGroupEntity?,
    onDismiss: () -> Unit,
    onSave: (name: String, colorArgb: Long, isPinned: Boolean) -> Unit,
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var color by remember(initial?.id) { mutableLongStateOf(initial?.colorArgb ?: GROUP_PALETTE.first()) }
    val colors = BrowserTheme.colors
    BrowserDialog(
        title = stringResource(if (initial == null) R.string.tab_groups_new else R.string.group_edit_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = { if (name.isNotBlank()) onSave(name.trim(), color, initial?.isPinned ?: false) },
        dismissLabel = stringResource(R.string.action_cancel),
    ) {
        InputField(value = name, onValueChange = { name = it }, placeholder = stringResource(R.string.quicksave_group_name_hint), modifier = Modifier.fillMaxWidth())
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GROUP_PALETTE.forEach { swatch ->
                val picked = swatch == color
                val swatchSize by animateDpAsState(if (picked) 28.dp else 24.dp, label = "grp_swatch")
                Box(
                    Modifier
                        .size(swatchSize)
                        .clip(CircleShape)
                        .background(Color(swatch))
                        .border(
                            if (picked) 2.2.dp else 1.dp,
                            if (picked) colors.text else Color.Black.copy(alpha = 0.14f),
                            CircleShape,
                        )
                        .tactilePress(scaleDown = 0.84f) { color = swatch },
                )
            }
        }
    }
}

@Composable
internal fun GroupPickerSheet(
    title: String,
    groups: List<TabGroupSummary>,
    multiSelect: Boolean,
    onCreateGroup: (String, Long, (String) -> Unit) -> Unit,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val colors = BrowserTheme.colors
    var selected by remember { mutableStateOf(setOf<String>()) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newColor by remember { mutableLongStateOf(GROUP_PALETTE[1]) }

    LiquidGlassBottomSheet(onDismiss = onDismiss) { dismissSheet ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.screen, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = BrowserTheme.type.title, color = colors.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconAction(BrowserIcons.Close, stringResource(R.string.action_close), dismissSheet, glass = true)
            }
            if (creating) {
                InputField(newName, { newName = it }, stringResource(R.string.manga_batch_new_group_hint), Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    Box(
                        Modifier
                            .liquidGlass(shape = CircleShape, elevated = false, variant = GlassVariant.Regular, useBackdropBlur = false)
                            .tactilePress(scaleDown = 0.92f) { creating = false }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.action_cancel), style = BrowserTheme.type.label, color = colors.textMuted, maxLines = 1, softWrap = false)
                    }
                    Box(
                        Modifier
                            .liquidGlass(
                                shape = CircleShape,
                                elevated = false,
                                accentTint = colors.accent,
                                variant = GlassVariant.Prominent,
                                useBackdropBlur = false,
                            )
                            .tactilePress(scaleDown = 0.92f, cue = FeedbackCue.WARM_CLICK) {
                                if (newName.isNotBlank()) {
                                    onCreateGroup(newName.trim(), newColor) { createdId ->
                                        if (multiSelect) {
                                            selected = selected + createdId
                                        } else {
                                            onConfirm(setOf(createdId))
                                        }
                                    }
                                    creating = false
                                    newName = ""
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.quicksave_create), style = BrowserTheme.type.label, color = colors.onAccent, maxLines = 1, softWrap = false)
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceAlt)
                        .tactilePress(scaleDown = 0.97f) { creating = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(BrowserIcons.Plus, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.tab_groups_new), style = BrowserTheme.type.label, color = colors.accent, maxLines = 1)
                }
            }

            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(groups, key = { it.group.id }) { summary ->
                    val checked = summary.group.id in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (checked) colors.accent.copy(alpha = 0.14f) else colors.surfaceAlt)
                            .tactilePress(scaleDown = 0.975f) {
                                if (multiSelect) {
                                    selected = if (checked) selected - summary.group.id else selected + summary.group.id
                                } else {
                                    onConfirm(setOf(summary.group.id))
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(11.dp).clip(CircleShape).background(Color(summary.group.colorArgb)))
                        Text(summary.group.name, style = BrowserTheme.type.body, color = colors.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${summary.tabCount}", style = BrowserTheme.type.meta, color = colors.textMuted)
                        if (multiSelect) Checkbox(checked)
                    }
                }
            }

            if (multiSelect) {
                val canConfirm = selected.isNotEmpty()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = CircleShape,
                            elevated = canConfirm,
                            accentTint = if (canConfirm) colors.accent else null,
                            variant = if (canConfirm) GlassVariant.Prominent else GlassVariant.Regular,
                            useBackdropBlur = false,
                        )
                        .tactilePress(enabled = canConfirm, scaleDown = 0.96f, cue = FeedbackCue.GENTLE_CONFIRM) { onConfirm(selected) }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (!canConfirm) stringResource(R.string.select_groups_cta)
                        else stringResource(R.string.add_to_n_groups_cta, selected.size),
                        style = BrowserTheme.type.label,
                        color = if (!canConfirm) colors.textFaint else colors.onAccent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun SingleTabActionSheet(
    item: SavedTabInGroup,
    isCurrentLive: Boolean,
    isTranslatedChapter: Boolean = false,
    isVirtualGroup: Boolean = false,
    onDownloadChapter: (() -> Unit)? = null,
    onFreeChapterStorage: (() -> Unit)? = null,
    onAlignToSource: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onOpenNewTab: () -> Unit,
    onSelectMultiple: () -> Unit,
    onMove: () -> Unit,
    onAddToGroups: () -> Unit,
    onPinCurrentView: () -> Unit,
    onCropPreview: () -> Unit,
    onPickPhoto: () -> Unit,
    onRefreshPreview: () -> Unit,
    onResetAutoPreview: () -> Unit,
    onRename: () -> Unit,
    onCopyUrl: () -> Unit,
    onShare: () -> Unit,
    onRemoveFromGroup: () -> Unit,
    onDeleteEverywhere: () -> Unit,
) {
    val colors = BrowserTheme.colors
    LiquidGlassBottomSheet(onDismiss = onDismiss) { dismissSheet ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SavedTabPreview(item.tab.previewKey, 180, Modifier.size(width = 44.dp, height = 54.dp).clip(RoundedCornerShape(8.dp)), fallbackUrl = item.tab.url)
                Column(Modifier.weight(1f)) {
                    Text(item.tab.title.ifBlank { item.tab.domain }, style = BrowserTheme.type.label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${item.tab.domain} · ${item.tab.parsedPreviewMode.name.lowercase().replace('_', ' ')}", style = BrowserTheme.type.meta, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconAction(BrowserIcons.Close, stringResource(R.string.action_close), dismissSheet, glass = true)
            }
            MenuDivider()
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                item { MenuRow(stringResource(R.string.tab_groups_open), onOpen, icon = BrowserIcons.Forward) }
                item { MenuRow(stringResource(R.string.tab_groups_open_new_tab), onOpenNewTab, icon = BrowserIcons.Plus) }
                if (isTranslatedChapter && onDownloadChapter != null) {
                    item { MenuRow(stringResource(R.string.translated_download_single), onDownloadChapter, icon = BrowserIcons.Download) }
                }
                if (isTranslatedChapter && onFreeChapterStorage != null) {
                    item { MenuRow(stringResource(R.string.translated_free_single), onFreeChapterStorage, icon = BrowserIcons.Delete) }
                }
                if (isTranslatedChapter && onAlignToSource != null) {
                    item { MenuRow(stringResource(R.string.align_single_translated_menu), onAlignToSource, icon = BrowserIcons.Move) }
                }
                item { MenuRow(stringResource(R.string.tab_groups_select_multiple), onSelectMultiple, icon = BrowserIcons.Check) }
                if (!isVirtualGroup) {
                    item { MenuRow(stringResource(R.string.tab_groups_move_ellipsis), onMove, icon = BrowserIcons.Move) }
                }
                item { MenuRow(stringResource(R.string.tab_groups_add_more_ellipsis), onAddToGroups, icon = BrowserIcons.Layers) }
                item { MenuDivider() }
                if (isCurrentLive) {
                    item { MenuRow(stringResource(R.string.tab_groups_pin_current), onPinCurrentView, icon = BrowserIcons.Pin) }
                }
                item { MenuRow(stringResource(R.string.tab_groups_crop_region), onCropPreview, icon = BrowserIcons.Crop) }
                item { MenuRow(stringResource(R.string.tab_groups_pick_photo), onPickPhoto, icon = BrowserIcons.Photo) }
                item { MenuRow(stringResource(R.string.tab_groups_refresh_preview), onRefreshPreview, icon = BrowserIcons.Reload) }
                if (item.tab.parsedPreviewMode.isCustomLocked) {
                    item { MenuRow(stringResource(R.string.tab_groups_unlock_preview), onResetAutoPreview, icon = BrowserIcons.Reload) }
                }
                item { MenuDivider() }
                item { MenuRow(stringResource(R.string.tab_groups_rename), onRename, icon = BrowserIcons.Edit) }
                item { MenuRow(stringResource(R.string.tab_groups_copy_url), onCopyUrl, icon = BrowserIcons.Copy) }
                item { MenuRow(stringResource(R.string.action_share), onShare, icon = BrowserIcons.Share) }
                item { MenuDivider() }
                if (!isVirtualGroup) {
                    item { MenuRow(stringResource(R.string.tab_groups_remove_from_group), onRemoveFromGroup, icon = BrowserIcons.Close) }
                }
                item { MenuRow(stringResource(R.string.tab_groups_delete_all), onDeleteEverywhere, icon = BrowserIcons.Delete, destructive = true) }
            }
        }
    }
}

private fun formatAlignSingleNotice(context: Context, res: TabGroupRepository.AlignSingleResult): String {
    val sortHint = if (res.nonPositionalSort) context.getString(R.string.align_sort_mode_hint) else ""
    return when (res.status) {
        TabGroupRepository.AlignSingleStatus.MOVED ->
            context.getString(R.string.align_single_moved) + sortHint
        TabGroupRepository.AlignSingleStatus.ALREADY_ADJACENT ->
            context.getString(R.string.align_single_already)
        TabGroupRepository.AlignSingleStatus.SOURCE_NOT_FOUND,
        TabGroupRepository.AlignSingleStatus.NOT_TRANSLATED,
        -> context.getString(R.string.align_single_not_found)
    }
}

private fun formatAlignGroupNotice(context: Context, res: TabGroupRepository.AlignGroupResult): String {
    val sortHint = if (res.nonPositionalSort) context.getString(R.string.align_sort_mode_hint) else ""
    return when {
        res.movedCount > 0 && res.unmatchedCount > 0 ->
            context.getString(R.string.align_group_moved_partial, res.movedCount, res.unmatchedCount) + sortHint
        res.movedCount > 0 ->
            context.getString(R.string.align_group_moved, res.movedCount) + sortHint
        res.alreadyAlignedCount > 0 && res.unmatchedCount == 0 ->
            context.getString(R.string.align_group_already)
        res.unmatchedCount > 0 ->
            context.getString(R.string.align_group_none_found)
        else ->
            context.getString(R.string.align_group_already)
    }
}
