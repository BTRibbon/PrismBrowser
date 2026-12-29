package app.simplifymy.browser.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.tabgroups.ActiveGroupContext
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States

@Composable
fun TabStrip(
    tabs: List<TabItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNewTab: () -> Unit,
    modifier: Modifier = Modifier,
    activeGroup: ActiveGroupContext? = null,
    onOpenActiveGroup: () -> Unit = {},
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val selectedIndex = tabs.indexOfFirst { it.id == selectedId }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) listState.animateScrollToItem(selectedIndex)
    }
    Row(
        modifier = modifier
            .background(BrowserTheme.colors.background)
            .padding(horizontal = Space.base, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (activeGroup != null) {
            val gColor = Color(activeGroup.groupColorArgb)
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .widthIn(max = 132.dp)
                    .clip(Radius.pill)
                    .background(gColor.copy(alpha = 0.16f))
                    .border(Sizes.hairline, gColor.copy(alpha = 0.55f), Radius.pill)
                    .clickable {
                        Haptics.tick(context)
                        onOpenActiveGroup()
                    }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(gColor))
                Text(
                    activeGroup.groupName,
                    style = BrowserTheme.type.meta,
                    color = gColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(tabs, key = { it.id }) { tab ->
                TabChip(
                    tab = tab,
                    selected = tab.id == selectedId,
                    onClick = {
                        Haptics.tick(context)
                        onSelect(tab.id)
                    },
                    onClose = {
                        Haptics.tick(context)
                        onClose(tab.id)
                    },
                )
            }
        }
        IconAction(BrowserIcons.Plus, stringResource(R.string.action_new_tab), onNewTab, modifier = Modifier.size(34.dp))
    }
}

@Composable
fun tabTitle(tab: TabItem): String = when {
    tab.speedDial -> stringResource(R.string.speed_dial)
    tab.title.isNotEmpty() -> tab.title
    else -> tab.url
}

@Composable
private fun TabChip(tab: TabItem, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val colors = BrowserTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .width(156.dp)
            .height(34.dp)
            .clip(shape)
            .background(if (selected) colors.surfaceAlt else Color.Transparent)
            .then(
                if (selected) Modifier.border(Sizes.hairline, colors.hairline, shape) else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Favicon(tab.url.takeUnless { tab.speedDial }.orEmpty(), bitmap = tab.icon, private = tab.private)
        Text(
            tabTitle(tab),
            style = BrowserTheme.type.meta,
            color = if (selected) colors.text else colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            BrowserIcons.Close,
            contentDescription = stringResource(R.string.action_close_tab),
            tint = colors.textMuted.copy(alpha = if (selected) 1f else States.DISABLED),
            modifier = Modifier
                .size(30.dp)
                .clip(shape)
                .clickable(onClick = onClose)
                .padding(8.dp),
        )
    }
}

@Preview
@Composable
private fun TabStripPreview() {
    BrowserTheme {
        TabStrip(
            tabs = listOf(
                TabItem("a", "Example Domain", "https://example.com", null, false),
                TabItem("b", "", "about:blank", null, false),
            ),
            selectedId = "b",
            onSelect = {},
            onClose = {},
            onNewTab = {},
        )
    }
}
