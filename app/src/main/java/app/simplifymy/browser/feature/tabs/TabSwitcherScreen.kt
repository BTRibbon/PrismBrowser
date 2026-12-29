package app.simplifymy.browser.feature.tabs

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.tabgroups.PinchGridMath
import app.simplifymy.browser.feature.browser.TabItem
import app.simplifymy.browser.feature.browser.tabTitle
import app.simplifymy.browser.feature.tabgroups.TabGroupsHub
import app.simplifymy.browser.feature.tabgroups.TabGroupsViewModel
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.EmptyState
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.MenuRow
import app.simplifymy.browser.ui.component.Screen
import app.simplifymy.browser.ui.component.TabThumbnail
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space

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
    barAtBottom: Boolean = true,
    generalColumns: Int = 2,
    onGeneralColumnsChange: (Int) -> Unit = {},
    onSelect: (tabId: String, cardRect: Rect?) -> Unit,
    onClose: (String) -> Unit,
    onNewTab: (private: Boolean) -> Unit,
    onOpenGroupUrl: (group: TabGroupEntity, savedTab: SavedTabEntity, openInNewTab: Boolean, cardRect: Rect?) -> Unit,
    onCropSavedTab: (SavedTabEntity) -> Unit,
    onPickPhotoForSavedTab: (SavedTabEntity) -> Unit,
    onPinCurrentViewForSavedTab: (SavedTabEntity) -> Unit,
    onOpenImport: () -> Unit,
    onNotice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember(startMode) { mutableStateOf(startMode) }
    var showColMenu by remember { mutableStateOf(false) }
    val groups by groupsViewModel.groups.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val currentColumns by rememberUpdatedState(generalColumns.coerceIn(PinchGridMath.MIN_COLUMNS, PinchGridMath.MAX_COLUMNS))
    BackHandler(onBack = onDismiss)

    LaunchedEffect(startMode, initialGroupId) {
        if (startMode == TabSwitcherMode.Groups && initialGroupId != null) {
            groupsViewModel.selectGroup(initialGroupId)
        }
    }

    val switcherBar: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.gutter, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(BrowserIcons.Close, stringResource(R.string.action_close), onDismiss)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
                    .clip(Radius.pill)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, Radius.pill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ModePill(
                    label = stringResource(R.string.tab_groups_tab),
                    count = groups.size,
                    selected = mode == TabSwitcherMode.Groups,
                    modifier = Modifier.weight(1f),
                ) {
                    Haptics.tick(context)
                    mode = TabSwitcherMode.Groups
                }
                ModePill(
                    label = stringResource(R.string.action_tabs),
                    count = normalTabs.size,
                    selected = mode == TabSwitcherMode.Tabs,
                    modifier = Modifier.weight(1f),
                ) {
                    Haptics.tick(context)
                    mode = TabSwitcherMode.Tabs
                }
                ModePill(
                    label = stringResource(R.string.private_label),
                    count = privateTabs.size,
                    selected = mode == TabSwitcherMode.Private,
                    modifier = Modifier.weight(1f),
                ) {
                    Haptics.tick(context)
                    mode = TabSwitcherMode.Private
                }
            }
            IconAction(
                BrowserIcons.Plus,
                stringResource(R.string.action_new_tab),
                { onNewTab(mode == TabSwitcherMode.Private) },
            )
        }
    }

    Screen(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        if (!barAtBottom) {
            switcherBar()
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (mode) {
                TabSwitcherMode.Groups -> TabGroupsHub(
                    viewModel = groupsViewModel,
                    onOpenUrl = onOpenGroupUrl,
                    onCropSavedTab = onCropSavedTab,
                    onPickPhotoForSavedTab = onPickPhotoForSavedTab,
                    onPinCurrentViewForSavedTab = onPinCurrentViewForSavedTab,
                    currentLiveUrl = currentLiveUrl,
                    activeSavedTabId = activeSavedTabId,
                    onOpenImport = onOpenImport,
                    onNotice = onNotice,
                    modifier = Modifier.fillMaxSize(),
                )
                TabSwitcherMode.Tabs, TabSwitcherMode.Private -> {
                    val tabs = if (mode == TabSwitcherMode.Private) privateTabs else normalTabs
                    val cols = currentColumns
                    val grid = rememberLazyGridState(
                        initialFirstVisibleItemIndex = tabs.indexOfFirst { it.id == selectedId }.coerceAtLeast(0),
                    )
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
                                        val (nextCol, nextAcc) = PinchGridMath.stepColumns(currentColumns, zoomAcc)
                                        if (nextCol != currentColumns) {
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
                    Column(Modifier.fillMaxSize()) {
                        // Compact 2×..8× grid zoom bar matching Tab Groups!
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Space.toolbarInset, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "${if (tabs.size == 1) stringResource(R.string.tab_groups_count_one) else stringResource(R.string.tab_groups_count_many, tabs.size)} · ${stringResource(R.string.tab_groups_pinch_hint)}",
                                style = BrowserTheme.type.meta,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box {
                                Row(
                                    modifier = Modifier
                                        .clip(Radius.pill)
                                        .background(colors.surfaceAlt)
                                        .border(1.dp, colors.hairline, Radius.pill)
                                        .clickable { showColMenu = true }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(BrowserIcons.Grid, contentDescription = null, tint = colors.accent, modifier = Modifier.size(14.dp))
                                    Text("${cols}×", style = BrowserTheme.type.meta, color = colors.text, maxLines = 1, softWrap = false)
                                }
                                DropdownMenu(
                                    expanded = showColMenu,
                                    onDismissRequest = { showColMenu = false },
                                    shape = Radius.card,
                                    containerColor = colors.surfaceAlt,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                ) {
                                    (PinchGridMath.MIN_COLUMNS..PinchGridMath.MAX_COLUMNS).forEach { col ->
                                        MenuRow(
                                            label = stringResource(R.string.columns_format, col),
                                            onClick = {
                                                showColMenu = false
                                                Haptics.tick(context)
                                                onGeneralColumnsChange(col)
                                            },
                                            value = if (col == cols) "✓" else null,
                                        )
                                    }
                                }
                            }
                        }

                        if (tabs.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                EmptyState(stringResource(R.string.tabs_empty))
                            }
                        } else {
                            val spacing = when {
                                cols >= 6 -> 4.dp
                                cols >= 4 -> 7.dp
                                else -> 11.dp
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(cols),
                                modifier = Modifier.weight(1f).fillMaxWidth().then(pinchModifier),
                                state = grid,
                                contentPadding = PaddingValues(
                                    start = if (cols >= 6) 6.dp else Space.toolbarInset,
                                    end = if (cols >= 6) 6.dp else Space.toolbarInset,
                                    top = 4.dp,
                                    bottom = 16.dp,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(spacing),
                                verticalArrangement = Arrangement.spacedBy(spacing),
                            ) {
                                items(tabs, key = { it.id }) { tab ->
                                    TabCard(
                                        tab = tab,
                                        columns = cols,
                                        selected = tab.id == selectedId,
                                        onClick = { rect ->
                                            Haptics.tick(context)
                                            onSelect(tab.id, rect)
                                        },
                                        onClose = { onClose(tab.id) },
                                        modifier = Modifier.animateItem(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (barAtBottom) {
            Box(Modifier.fillMaxWidth().height(Sizes.hairline).background(colors.hairline.copy(alpha = 0.7f)))
            switcherBar()
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    Row(
        modifier = modifier
            .clip(Radius.pill)
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = BrowserTheme.type.meta,
            color = if (selected) colors.onAccent else colors.textMuted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .clip(Radius.pill)
                .background(
                    if (selected) colors.onAccent.copy(alpha = 0.22f)
                    else colors.surfaceAlt,
                )
                .padding(horizontal = 5.dp, vertical = 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (count > 99) "99+" else count.toString(),
                style = BrowserTheme.type.meta.copy(fontSize = TextUnit(10f, TextUnitType.Sp)),
                color = if (selected) colors.onAccent else colors.textMuted,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun TabCard(
    tab: TabItem,
    columns: Int,
    selected: Boolean,
    onClick: (Rect?) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BrowserTheme.colors
    val shape = RoundedCornerShape(if (columns >= 6) 6.dp else 14.dp)
    var cardBounds by remember { mutableStateOf<Rect?>(null) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { cardBounds = it.boundsInRoot() }
            .clickable { onClick(cardBounds) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (columns >= 6) 0.78f else 0.8f)
                .clip(shape)
                .border(
                    if (selected) 2.5.dp else 1.dp,
                    if (selected) colors.accent else colors.hairline.copy(alpha = 0.75f),
                    shape,
                ),
        ) {
            TabThumbnail(
                tabId = tab.id,
                private = tab.private,
                modifier = Modifier.fillMaxSize(),
            )
            if (columns >= 4) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (columns >= 6) 2.dp else 4.dp)
                        .size(if (columns >= 6) 18.dp else 22.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA000000))
                        .clickable(onClick = onClose),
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
                modifier = Modifier.padding(top = 6.dp),
            ) {
                Favicon(tab.url.takeUnless { tab.speedDial }.orEmpty(), bitmap = tab.icon, private = tab.private)
                Text(
                    tabTitle(tab),
                    style = BrowserTheme.type.label,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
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
