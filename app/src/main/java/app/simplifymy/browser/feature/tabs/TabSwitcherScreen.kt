package app.simplifymy.browser.feature.tabs

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.simplifymy.browser.R
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.feature.browser.TabItem
import app.simplifymy.browser.feature.browser.tabTitle
import app.simplifymy.browser.feature.tabgroups.TabGroupsHub
import app.simplifymy.browser.feature.tabgroups.TabGroupsViewModel
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.EmptyState
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.Screen
import app.simplifymy.browser.ui.component.TabThumbnail
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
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
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNewTab: (private: Boolean) -> Unit,
    onOpenGroupUrl: (group: TabGroupEntity, savedTab: SavedTabEntity, openInNewTab: Boolean) -> Unit,
    onCropSavedTab: (SavedTabEntity) -> Unit,
    onPickPhotoForSavedTab: (SavedTabEntity) -> Unit,
    onPinCurrentViewForSavedTab: (SavedTabEntity) -> Unit,
    onOpenImport: () -> Unit,
    onNotice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember(startMode) { mutableStateOf(startMode) }
    val groups by groupsViewModel.groups.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    BackHandler(onBack = onDismiss)

    LaunchedEffect(startMode, initialGroupId) {
        if (startMode == TabSwitcherMode.Groups && initialGroupId != null) {
            groupsViewModel.selectGroup(initialGroupId)
        }
    }

    // Screen now hosts a non-ancestor sibling Layer 0 touch-through barrier,
    // so touches never bleed through while LazyVerticalGrid scroll stays 100% smooth.
    Screen(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Unified top bar: Close | Groups / Tabs / Private | New Tab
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
                    .padding(horizontal = 6.dp)
                    .clip(Radius.pill)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, Radius.pill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ModePill("${stringResource(R.string.tab_groups_tab)} ${groups.size}", mode == TabSwitcherMode.Groups, Modifier.weight(1f)) {
                    Haptics.tick(context)
                    mode = TabSwitcherMode.Groups
                }
                ModePill("${stringResource(R.string.action_tabs)} ${normalTabs.size}", mode == TabSwitcherMode.Tabs, Modifier.weight(1f)) {
                    Haptics.tick(context)
                    mode = TabSwitcherMode.Tabs
                }
                ModePill("${stringResource(R.string.private_label)} ${privateTabs.size}", mode == TabSwitcherMode.Private, Modifier.weight(1f)) {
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
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            TabSwitcherMode.Tabs, TabSwitcherMode.Private -> {
                val tabs = if (mode == TabSwitcherMode.Private) privateTabs else normalTabs
                val grid = rememberLazyGridState(
                    initialFirstVisibleItemIndex = tabs.indexOfFirst { it.id == selectedId }.coerceAtLeast(0),
                )
                if (tabs.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        EmptyState(stringResource(R.string.tabs_empty))
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(150.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = grid,
                        contentPadding = PaddingValues(Space.toolbarInset),
                        horizontalArrangement = Arrangement.spacedBy(Space.toolbarInset),
                        verticalArrangement = Arrangement.spacedBy(Space.rowGap),
                    ) {
                        items(tabs, key = { it.id }) { tab ->
                            TabCard(
                                tab = tab,
                                selected = tab.id == selectedId,
                                onClick = {
                                    Haptics.tick(context)
                                    onSelect(tab.id)
                                },
                                onClose = { onClose(tab.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModePill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = BrowserTheme.colors
    Box(
        modifier = modifier
            .clip(Radius.pill)
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = BrowserTheme.type.meta,
            color = if (selected) colors.onAccent else colors.textMuted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TabCard(tab: TabItem, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val colors = BrowserTheme.colors
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.clickable(onClick = onClick)) {
        TabThumbnail(
            tabId = tab.id,
            private = tab.private,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.8f)
                .clip(shape)
                .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.hairline, shape),
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = Space.gutter)) {
            Favicon(tab.url.takeUnless { tab.speedDial }.orEmpty(), bitmap = tab.icon, private = tab.private)
            Text(
                tabTitle(tab),
                style = BrowserTheme.type.label,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = Space.base),
            )
            IconAction(BrowserIcons.Close, stringResource(R.string.action_close_tab), onClose, tint = colors.textMuted)
        }
    }
}
