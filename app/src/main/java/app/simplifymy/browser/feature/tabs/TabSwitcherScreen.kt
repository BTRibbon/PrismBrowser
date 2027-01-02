package app.simplifymy.browser.feature.tabs

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.tabgroups.PinchGridMath
import app.simplifymy.browser.feature.browser.TabItem
import app.simplifymy.browser.feature.browser.tabTitle
import app.simplifymy.browser.feature.tabgroups.GroupPickerSheet
import app.simplifymy.browser.feature.tabgroups.TabGroupsHub
import app.simplifymy.browser.feature.tabgroups.TabGroupsViewModel
import app.simplifymy.browser.ui.component.BindGridScrollFeedback
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Checkbox
import app.simplifymy.browser.ui.component.EmptyState
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.FeedbackCue
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.GridScrollbarAndJumpOverlay
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.LiquidGlassDropdownMenu
import app.simplifymy.browser.ui.component.LiquidGlassSegmentedBar
import app.simplifymy.browser.ui.component.LocalHazeState
import app.simplifymy.browser.ui.component.MenuRow
import app.simplifymy.browser.ui.component.Screen
import app.simplifymy.browser.ui.component.TabThumbnail
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

enum class TabSwitcherMode { Groups, Tabs, Private }

@Composable
fun TabSwitcherScreen(
    normalTabs: List<TabItem>,
    privateTabs: List<TabItem>,
    selectedId: String?,
    startMode: TabSwitcherMode,
    groupsViewModel: TabGroupsViewModel,
    currentLiveUrl: String,
    initialGroupId: String? = null,
    activeSavedTabId: String? = null,
    hiddenMorphKey: String? = null,
    onCardBoundsReported: (key: String, rect: Rect) -> Unit = { _, _ -> },
    onModeChanged: (TabSwitcherMode) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    barAtBottom: Boolean = true,
    generalColumns: Int = 2,
    onGeneralColumnsChange: (Int) -> Unit = {},
    onSelect: (tabId: String, cardRect: Rect?, bitmap: Bitmap?) -> Unit,
    onClose: (String) -> Unit,
    onNewTab: (private: Boolean) -> Unit,
    onNewTabInGroup: (TabGroupEntity) -> Unit = {},
    onSaveGeneralTabsToGroups: (tabs: List<TabItem>, groupIds: Set<String>, removeFromGeneral: Boolean) -> Unit = { _, _, _ -> },
    onOpenGroupUrl: (group: TabGroupEntity, savedTab: SavedTabEntity, openInNewTab: Boolean, cardRect: Rect?, bitmap: Bitmap?) -> Unit,
    onCropSavedTab: (SavedTabEntity) -> Unit,
    onPickPhotoForSavedTab: (SavedTabEntity) -> Unit,
    onPinCurrentViewForSavedTab: (SavedTabEntity) -> Unit,
    onOpenImport: () -> Unit,
    onNotice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember(startMode) { mutableStateOf(startMode) }
    var showColMenu by remember { mutableStateOf(false) }
    var selectedTabIds by remember { mutableStateOf(setOf<String>()) }
    var pickerRemoveFromGeneral by remember { mutableStateOf<Boolean?>(null) }
    val groups by groupsViewModel.groups.collectAsStateWithLifecycle()
    val activeGroup by groupsViewModel.activeGroup.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val currentColumns by rememberUpdatedState(generalColumns.coerceIn(PinchGridMath.MIN_COLUMNS, PinchGridMath.MAX_COLUMNS))
    val multiSelect = mode != TabSwitcherMode.Groups && selectedTabIds.isNotEmpty()

    LaunchedEffect(mode) {
        selectedTabIds = emptySet()
        pickerRemoveFromGeneral = null
        onModeChanged(mode)
    }

    BackHandler(enabled = true) {
        when {
            pickerRemoveFromGeneral != null -> pickerRemoveFromGeneral = null
            multiSelect -> selectedTabIds = emptySet()
            else -> onDismiss()
        }
    }

    LaunchedEffect(startMode, initialGroupId) {
        if (startMode == TabSwitcherMode.Groups && initialGroupId != null) {
            groupsViewModel.selectGroup(initialGroupId)
        }
    }

    val hazeState = rememberHazeState()

    val switcherBar: @Composable () -> Unit = {
        val modes = remember { listOf(TabSwitcherMode.Groups, TabSwitcherMode.Tabs, TabSwitcherMode.Private) }
        // Apple iOS 26 / iPadOS 26 / UM VIP floating island bar (centered on Tab S9 within 540.dp!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .liquidGlass(shape = CircleShape, elevated = true, surfaceAlpha = 0.56f, useBackdropBlur = true, luminousSheen = true)
                        .tactilePress(scaleDown = 0.88f, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        BrowserIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = colors.text,
                        modifier = Modifier.size(19.dp),
                    )
                }
                LiquidGlassSegmentedBar(
                    items = modes,
                    selectedIndex = modes.indexOf(mode).coerceAtLeast(0),
                    onSelect = { _, picked -> mode = picked },
                    modifier = Modifier.weight(1f),
                    height = 56.dp,
                    elevated = true,
                    pillShape = CircleShape,
                    useBackdropBlur = true,
                ) { tabMode, selected ->
                    val (icon, label, count) = when (tabMode) {
                        TabSwitcherMode.Groups -> Triple(BrowserIcons.Folder, stringResource(R.string.tab_groups_tab), groups.size)
                        TabSwitcherMode.Tabs -> Triple(BrowserIcons.Layers, stringResource(R.string.action_tabs), normalTabs.size)
                        TabSwitcherMode.Private -> Triple(BrowserIcons.Private, stringResource(R.string.private_label), privateTabs.size)
                    }
                    ModePillLabel(icon = icon, label = label, count = count, selected = selected)
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .liquidGlass(
                            shape = CircleShape,
                            elevated = true,
                            accentTint = colors.accent,
                            variant = GlassVariant.Prominent,
                            useBackdropBlur = false,
                        )
                        .tactilePress(scaleDown = 0.88f) {
                            val openGroup = activeGroup
                            if (mode == TabSwitcherMode.Groups && openGroup != null) {
                                onNewTabInGroup(openGroup)
                            } else {
                                onNewTab(mode == TabSwitcherMode.Private)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        BrowserIcons.Plus,
                        contentDescription = stringResource(R.string.action_new_tab),
                        tint = colors.onAccent,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }

    CompositionLocalProvider(LocalHazeState provides hazeState) {
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = if (!barAtBottom) 76.dp else 0.dp),
        ) {
            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(spring(dampingRatio = 0.86f, stiffness = 440f), initialScale = 0.96f)) togetherWith
                        (fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.97f))
                },
                label = "switcher_mode_transition",
            ) { activeMode ->
            when (activeMode) {
                TabSwitcherMode.Groups -> TabGroupsHub(
                    viewModel = groupsViewModel,
                    onOpenUrl = onOpenGroupUrl,
                    onCropSavedTab = onCropSavedTab,
                    onPickPhotoForSavedTab = onPickPhotoForSavedTab,
                    onPinCurrentViewForSavedTab = onPinCurrentViewForSavedTab,
                    currentLiveUrl = currentLiveUrl,
                    activeSavedTabId = activeSavedTabId,
                    hiddenMorphKey = hiddenMorphKey,
                    onCardBoundsReported = onCardBoundsReported,
                    onOpenImport = onOpenImport,
                    onOpenSettings = onOpenSettings,
                    onNotice = onNotice,
                    modifier = Modifier.fillMaxSize(),
                )
                TabSwitcherMode.Tabs, TabSwitcherMode.Private -> {
                    val tabs = if (activeMode == TabSwitcherMode.Private) privateTabs else normalTabs
                    val cols = currentColumns
                    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
                    val effectiveGridCols = if (cols == 1) 1 else if (screenW >= 840) maxOf(cols, 4) else if (screenW >= 600) maxOf(cols, 3) else cols
                    val scrollStore = context.components.scrollPositionStore
                    val scrollKey = if (activeMode == TabSwitcherMode.Private) "private_tabs" else "general_tabs"
                    val initialPos = remember(scrollKey) { scrollStore.get(scrollKey) }
                    val fallbackIndex = remember(scrollKey, selectedId) {
                        tabs.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
                    }
                    val grid = remember(scrollKey) {
                        LazyGridState(
                            firstVisibleItemIndex = initialPos?.first?.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
                                ?: fallbackIndex,
                            firstVisibleItemScrollOffset = initialPos?.second ?: 0,
                        )
                    }

                    @OptIn(FlowPreview::class)
                    LaunchedEffect(scrollKey, grid) {
                        snapshotFlow { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }
                            .distinctUntilChanged()
                            .debounce(100)
                            .collect { (idx, off) ->
                                if (tabs.isNotEmpty()) scrollStore.save(scrollKey, idx, off)
                            }
                    }

                    DisposableEffect(scrollKey, grid) {
                        onDispose {
                            if (tabs.isNotEmpty()) {
                                scrollStore.save(
                                    scrollKey,
                                    grid.firstVisibleItemIndex,
                                    grid.firstVisibleItemScrollOffset,
                                )
                            }
                        }
                    }

                    BindGridScrollFeedback(grid)

                    val latestTabs by rememberUpdatedState(tabs)
                    val latestSelectedIds by rememberUpdatedState(selectedTabIds)
                    var suppressClickUntilMs by remember(mode) { mutableLongStateOf(0L) }
                    var activeDragCardId by remember(mode) { mutableStateOf<String?>(null) }
                    val liftScope = androidx.compose.runtime.rememberCoroutineScope()
                    var liftClearJob by remember(mode) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                    DisposableEffect(mode) {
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

                    val pinchModifier = Modifier.pointerInput(mode) {
                        awaitEachGesture {
                            var zoomAcc = 1f
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f) {
                                        zoomAcc *= zoom
                                        val (nextCol, nextAcc) = PinchGridMath.stepColumns(effectiveGridCols, zoomAcc)
                                        if (nextCol != effectiveGridCols) {
                                            Haptics.scrubDetent(context)
                                            onGeneralColumnsChange(nextCol)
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

                    // Long-press to select + drag across cards to multi-select!
                    val dragMultiSelectModifier = Modifier.pointerInput(mode, grid) {
                        var lastDraggedId: String? = null
                        fun findTabIdAt(pos: Offset): String? {
                            val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                val left = item.offset.x.toFloat()
                                val top = item.offset.y.toFloat()
                                pos.x in left..(left + item.size.width) && pos.y in top..(top + item.size.height)
                            } ?: return null
                            return info.key as? String ?: latestTabs.getOrNull(info.index)?.id
                        }
                        detectDragGesturesAfterLongPress(
                            onDragStart = { startOffset ->
                                suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 600L
                                val id = findTabIdAt(startOffset)
                                if (id != null) {
                                    lastDraggedId = id
                                    setLiftedCard(id)
                                    Haptics.click(context)
                                    selectedTabIds = latestSelectedIds + id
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
                                        selectedTabIds = latestSelectedIds + id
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

                    Column(Modifier.fillMaxSize()) {
                        if (multiSelect) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surfaceAlt)
                                    .padding(horizontal = Space.gutter, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconAction(BrowserIcons.Close, stringResource(R.string.action_close), { selectedTabIds = emptySet() })
                                Text(
                                    stringResource(R.string.general_selected_count, selectedTabIds.size),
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
                                            selectedTabIds = if (selectedTabIds.size == tabs.size) emptySet() else tabs.map { it.id }.toSet()
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                ) {
                                    Text(
                                        stringResource(
                                            if (selectedTabIds.size == tabs.size) R.string.general_select_none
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
                        } else {
                            // Large Title + subtitle header matching Tab Groups!
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = Space.toolbarInset, end = Space.toolbarInset, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        stringResource(if (activeMode == TabSwitcherMode.Private) R.string.private_label else R.string.action_tabs),
                                        style = BrowserTheme.type.headline,
                                        color = colors.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${if (tabs.size == 1) stringResource(R.string.tab_groups_count_one) else stringResource(R.string.tab_groups_count_many, tabs.size)} · ${stringResource(R.string.tab_groups_pinch_hint)}",
                                        style = BrowserTheme.type.meta,
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box {
                                    Row(
                                        modifier = Modifier
                                            .clip(Radius.pill)
                                            .background(colors.surfaceAlt)
                                            .border(0.85.dp, colors.hairline, Radius.pill)
                                            .tactilePress(scaleDown = 0.92f) { showColMenu = true }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(BrowserIcons.Grid, contentDescription = null, tint = colors.accent, modifier = Modifier.size(14.dp))
                                        Text("${effectiveGridCols}×", style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold), color = colors.text, maxLines = 1, softWrap = false)
                                    }
                                    LiquidGlassDropdownMenu(
                                        expanded = showColMenu,
                                        onDismissRequest = { showColMenu = false },
                                    ) {
                                        (PinchGridMath.MIN_COLUMNS..PinchGridMath.MAX_COLUMNS).forEach { col ->
                                            MenuRow(
                                                label = stringResource(R.string.columns_format, col),
                                                onClick = {
                                                    showColMenu = false
                                                    Haptics.tick(context)
                                                    onGeneralColumnsChange(col)
                                                },
                                                value = if (col == effectiveGridCols) "✓" else null,
                                            )
                                        }
                                    }
                                }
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
                        }

                        Box(Modifier.weight(1f).fillMaxWidth().then(pinchModifier)) {
                            if (tabs.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    EmptyState(
                                        stringResource(R.string.tabs_empty),
                                        icon = if (activeMode == TabSwitcherMode.Private) BrowserIcons.Private else BrowserIcons.Layers,
                                    )
                                }
                            } else {
                                val spacing = when {
                                    effectiveGridCols >= 6 -> 4.dp
                                    effectiveGridCols >= 4 -> 7.dp
                                    else -> 11.dp
                                }
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(effectiveGridCols),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .hazeSource(state = hazeState)
                                        .then(dragMultiSelectModifier),
                                    state = grid,
                                    contentPadding = PaddingValues(
                                        start = if (effectiveGridCols >= 6) 6.dp else Space.toolbarInset,
                                        end = if (effectiveGridCols >= 6) 6.dp else Space.toolbarInset,
                                        top = if (effectiveGridCols == 1) 10.dp else 4.dp,
                                        bottom = when {
                                            barAtBottom && multiSelect -> 184.dp
                                            barAtBottom -> 118.dp
                                            multiSelect -> 96.dp
                                            else -> 24.dp
                                        },
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(spacing),
                                    verticalArrangement = Arrangement.spacedBy(spacing),
                                ) {
                                    items(tabs, key = { it.id }) { tab ->
                                        val isSelected = tab.id in selectedTabIds
                                        val isLifted = activeDragCardId == tab.id
                                        TabCard(
                                            tab = tab,
                                            columns = effectiveGridCols,
                                            selected = tab.id == selectedId,
                                            multiSelect = multiSelect,
                                            checked = isSelected,
                                            isDragLifted = isLifted,
                                            hiddenForMorph = hiddenMorphKey == tab.id,
                                            onBoundsMeasured = { rect -> onCardBoundsReported(tab.id, rect) },
                                            onClick = { rect, bmp ->
                                                if (android.os.SystemClock.uptimeMillis() < suppressClickUntilMs) return@TabCard
                                                if (multiSelect) {
                                                    Haptics.tick(context)
                                                    selectedTabIds = if (isSelected) selectedTabIds - tab.id else selectedTabIds + tab.id
                                                } else {
                                                    Haptics.tick(context)
                                                    scrollStore.save(
                                                        scrollKey,
                                                        grid.firstVisibleItemIndex,
                                                        grid.firstVisibleItemScrollOffset,
                                                    )
                                                    onSelect(tab.id, rect, bmp)
                                                }
                                            },
                                            onClose = { onClose(tab.id) },
                                            modifier = Modifier
                                                .zIndex(if (isLifted) 4f else 0f)
                                                .animateItem(fadeInSpec = null, fadeOutSpec = null),
                                        )
                                    }
                                }

                                GridScrollbarAndJumpOverlay(
                                    gridState = grid,
                                    itemCount = tabs.size,
                                    columns = effectiveGridCols,
                                    bottomClearance = when {
                                        barAtBottom && multiSelect -> 158.dp
                                        barAtBottom -> 88.dp
                                        multiSelect -> 84.dp
                                        else -> 16.dp
                                    },
                                )
                            }

                            androidx.compose.animation.AnimatedVisibility(
                                visible = multiSelect,
                                enter = slideInVertically { it } + fadeIn(),
                                exit = slideOutVertically { it } + fadeOut(),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 12.dp, vertical = if (barAtBottom) 80.dp else 14.dp),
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
                                    if (activeMode == TabSwitcherMode.Tabs) {
                                        GeneralDockButton(
                                            icon = BrowserIcons.Layers,
                                            label = stringResource(R.string.general_save_to_groups),
                                            primary = false,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                Haptics.tick(context)
                                                pickerRemoveFromGeneral = false
                                            },
                                        )
                                        GeneralDockButton(
                                            icon = BrowserIcons.Move,
                                            label = stringResource(R.string.general_move_to_groups),
                                            primary = true,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                Haptics.tick(context)
                                                pickerRemoveFromGeneral = true
                                            },
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(colors.background)
                                                .tactilePress(scaleDown = 0.88f, cue = FeedbackCue.WARM_CLICK) {
                                                    val ids = selectedTabIds.toList()
                                                    selectedTabIds = emptySet()
                                                    ids.forEach(onClose)
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                BrowserIcons.Delete,
                                                contentDescription = stringResource(R.string.general_close_selected),
                                                tint = colors.text,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        GeneralDockButton(
                                            icon = BrowserIcons.Delete,
                                            label = "${stringResource(R.string.general_close_selected)} (${selectedTabIds.size})",
                                            primary = true,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                Haptics.click(context)
                                                val ids = selectedTabIds.toList()
                                                selectedTabIds = emptySet()
                                                ids.forEach(onClose)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }

        // Subtle edge feather vignette behind floating island bar (pass-through, zero touch interception)
        Box(
            modifier = Modifier
                .align(if (barAtBottom) Alignment.BottomCenter else Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        if (barAtBottom) {
                            listOf(
                                Color.Transparent,
                                colors.background.copy(alpha = if (colors.isLight) 0.36f else 0.30f),
                            )
                        } else {
                            listOf(
                                colors.background.copy(alpha = if (colors.isLight) 0.36f else 0.30f),
                                Color.Transparent,
                            )
                        },
                    ),
                )
                .then(if (barAtBottom) Modifier.navigationBarsPadding().padding(top = 18.dp) else Modifier.statusBarsPadding().padding(bottom = 14.dp)),
        ) {
            switcherBar()
        }
    }
    }

    pickerRemoveFromGeneral?.let { removeAfterSave ->
        val chosenTabs = normalTabs.filter { it.id in selectedTabIds }
        GroupPickerSheet(
            title = stringResource(
                if (removeAfterSave) R.string.general_move_groups_title else R.string.general_save_groups_title,
                chosenTabs.size,
            ),
            groups = groups,
            multiSelect = true,
            onCreateGroup = { name, color, cb ->
                groupsViewModel.createGroup(name, color) { created -> cb(created.id) }
            },
            onConfirm = { targetGroupIds ->
                if (targetGroupIds.isNotEmpty() && chosenTabs.isNotEmpty()) {
                    onSaveGeneralTabsToGroups(chosenTabs, targetGroupIds, removeAfterSave)
                    selectedTabIds = emptySet()
                }
                pickerRemoveFromGeneral = null
            },
            onDismiss = { pickerRemoveFromGeneral = null },
        )
    }
}

@Composable
private fun GeneralDockButton(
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
private fun ModePillLabel(
    icon: ImageVector,
    label: String,
    count: Int,
    selected: Boolean,
) {
    val colors = BrowserTheme.colors
    val activeTint = if (selected) colors.accent else colors.text.copy(alpha = 0.72f)
    Column(
        modifier = Modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(bottom = 1.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = activeTint,
                modifier = Modifier.size(17.dp),
            )
            Box(
                modifier = Modifier
                    .clip(Radius.pill)
                    .background(
                        if (selected) colors.accent
                        else if (colors.isLight) Color.Black.copy(alpha = 0.13f)
                        else Color.White.copy(alpha = 0.18f),
                    )
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (count > 99) "99+" else count.toString(),
                    style = BrowserTheme.type.meta.copy(
                        fontSize = TextUnit(9.0f, TextUnitType.Sp),
                        lineHeight = TextUnit(10.0f, TextUnitType.Sp),
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (selected) colors.onAccent else colors.text,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Text(
            label,
            style = BrowserTheme.type.meta.copy(
                fontSize = TextUnit(10.5f, TextUnitType.Sp),
                lineHeight = TextUnit(12f, TextUnitType.Sp),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = activeTint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TabCard(
    tab: TabItem,
    columns: Int,
    selected: Boolean,
    multiSelect: Boolean = false,
    checked: Boolean = false,
    isDragLifted: Boolean = false,
    hiddenForMorph: Boolean = false,
    onBoundsMeasured: (Rect) -> Unit = {},
    onClick: (Rect?, Bitmap?) -> Unit,
    onClose: () -> Unit,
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
    val cardBoundsRef = remember { arrayOfNulls<Rect>(1) }
    val loadedBitmapRef = remember(tab.id) { arrayOfNulls<Bitmap>(1) }
    val liftScale by animateFloatAsState(
        targetValue = when {
            isDragLifted -> 1.085f
            multiSelect && checked -> 0.972f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 340f),
        label = "tab_card_select_scale",
    )
    val liftShadowPx = with(androidx.compose.ui.platform.LocalDensity.current) { if (isDragLifted) 28.dp.toPx() else 0f }
    val liftOffsetYPx = with(androidx.compose.ui.platform.LocalDensity.current) { if (isDragLifted) (-4).dp.toPx() else 0f }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = if (hiddenForMorph) 0f else 1f
                scaleX = liftScale
                scaleY = liftScale
                translationY = liftOffsetYPx
                shadowElevation = liftShadowPx
                this.shape = shape
                clip = false
            }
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
                    if (isDragLifted) 3.5.dp else if (checked || (!multiSelect && selected)) 2.dp else 0.85.dp,
                    if (isDragLifted) colors.accent else if (checked || (!multiSelect && selected)) colors.accent else colors.hairline.copy(alpha = 0.75f),
                    shape,
                ),
        ) {
            TabThumbnail(
                tabId = tab.id,
                private = tab.private,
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
            if (multiSelect) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (columns >= 6) 3.dp else 7.dp),
                ) {
                    Checkbox(checked = checked, highContrastOverMedia = true)
                }
            } else if (columns >= 4) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (columns >= 6) 2.dp else 4.dp)
                        .size(if (columns >= 6) 18.dp else 22.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA000000))
                        .tactilePress(scaleDown = 0.82f, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        BrowserIcons.Close,
                        contentDescription = stringResource(R.string.action_close_tab),
                        tint = Color.White,
                        modifier = Modifier.size(if (columns >= 6) 10.dp else 12.dp),
                    )
                }
            }
        }
        if (columns <= 3) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = if (columns == 1) 8.dp else 6.dp, bottom = if (columns == 1) 4.dp else 0.dp),
            ) {
                Favicon(tab.url.takeUnless { tab.speedDial }.orEmpty(), bitmap = tab.icon, private = tab.private)
                Text(
                    tabTitle(tab),
                    style = if (columns == 1) BrowserTheme.type.body.copy(fontWeight = FontWeight.Medium) else BrowserTheme.type.label,
                    color = colors.text,
                    maxLines = if (columns == 1) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                if (!multiSelect) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .tactilePress(scaleDown = 0.82f, onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            BrowserIcons.Close,
                            contentDescription = stringResource(R.string.action_close_tab),
                            tint = colors.textMuted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        } else if (columns <= 5) {
            Text(
                tabTitle(tab),
                style = BrowserTheme.type.meta,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 3.dp),
            )
        }
    }
}
