package app.simplifymy.browser.feature.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.tabgroups.ActiveGroupContext
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States

/**
 * Edge / Samsung Internet style bottom navigation bar:
 * [ Back | Forward | + New Tab | [N] Group/Tab Switcher | ≡ Menu ]
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BottomNavBar(
    canGoBack: Boolean,
    canGoForward: Boolean,
    tabCount: Int,
    activeGroup: ActiveGroupContext?,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNewTab: () -> Unit,
    onTabs: () -> Unit,
    onOpenAllGroups: () -> Unit,
    menu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    Column(modifier.fillMaxWidth().background(colors.background)) {
        Box(Modifier.fillMaxWidth().height(Sizes.hairline).background(colors.hairline.copy(alpha = 0.8f)))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = Space.base),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavIconButton(
                icon = BrowserIcons.Back,
                label = stringResource(R.string.action_back),
                enabled = canGoBack,
                onClick = {
                    Haptics.tick(context)
                    onBack()
                },
            )
            NavIconButton(
                icon = BrowserIcons.Forward,
                label = stringResource(R.string.action_forward),
                enabled = canGoForward,
                onClick = {
                    Haptics.tick(context)
                    onForward()
                },
            )
            NavIconButton(
                icon = BrowserIcons.Plus,
                label = stringResource(R.string.action_new_tab),
                enabled = true,
                onClick = {
                    Haptics.click(context)
                    onNewTab()
                },
            )
            BottomTabCounter(
                count = tabCount,
                activeGroup = activeGroup,
                onClick = {
                    Haptics.tick(context)
                    onTabs()
                },
                onLongClick = {
                    Haptics.click(context)
                    onOpenAllGroups()
                },
            )
            Box(
                modifier = Modifier.size(Space.hitTarget),
                contentAlignment = Alignment.Center,
            ) {
                menu()
            }
        }
    }
}

@Composable
private fun NavIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(Space.hitTarget)
            .alpha(if (enabled) 1f else States.DISABLED)
            .clip(Radius.control)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = BrowserTheme.colors.text, modifier = Modifier.size(21.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BottomTabCounter(
    count: Int,
    activeGroup: ActiveGroupContext?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = BrowserTheme.colors
    val label = stringResource(R.string.action_tabs)
    val accent = if (activeGroup != null) Color(activeGroup.groupColorArgb) else colors.text
    Box(
        modifier = Modifier
            .size(Space.hitTarget)
            .clip(Radius.control)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 26.dp, minHeight = 24.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (activeGroup != null) accent.copy(alpha = 0.14f) else Color.Transparent)
                .border(1.6.dp, accent, RoundedCornerShape(7.dp))
                .padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (count > 999) "999+" else count.toString(),
                style = BrowserTheme.type.meta,
                color = if (activeGroup != null) accent else colors.text,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (activeGroup != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 7.dp, end = 6.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
        }
    }
}
