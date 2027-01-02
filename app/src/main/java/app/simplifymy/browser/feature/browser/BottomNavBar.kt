package app.simplifymy.browser.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.tabgroups.ActiveGroupContext
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States

/**
 * Apple iOS 26 / iPadOS 26 floating Liquid Glass capsule navigation island:
 * Centered within `520.dp` on tablets (Tab S9) so buttons feel ergonomic & cohesive.
 * [ Back | Forward | + New Tab | [N] Group/Tab Switcher | ≡ Menu ]
 */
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
    val pillTapBarrier = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .height(50.dp)
                .liquidGlass(
                    shape = CircleShape,
                    elevated = true,
                    surfaceAlpha = if (BrowserTheme.colors.isLight) 0.995f else 0.975f,
                    useBackdropBlur = false,
                    luminousSheen = false,
                    allowTranslucentFallback = false,
                )
                .clickable(
                    interactionSource = pillTapBarrier,
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavIconButton(
                icon = BrowserIcons.Back,
                label = stringResource(R.string.action_back),
                enabled = canGoBack,
                onClick = onBack,
            )
            NavIconButton(
                icon = BrowserIcons.Forward,
                label = stringResource(R.string.action_forward),
                enabled = canGoForward,
                onClick = onForward,
            )
            NavIconButton(
                icon = BrowserIcons.Plus,
                label = stringResource(R.string.action_new_tab),
                enabled = true,
                clickHaptic = true,
                onClick = onNewTab,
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
    clickHaptic: Boolean = false,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .size(42.dp)
            .alpha(if (enabled) 1f else States.DISABLED)
            .clip(CircleShape)
            .tactilePress(enabled = enabled, scaleDown = 0.86f, hapticOnClick = !clickHaptic) {
                if (clickHaptic) Haptics.click(context)
                onClick()
            }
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
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 560f),
        label = "counter_bounce",
    )
    Box(
        modifier = Modifier
            .size(42.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 26.dp, minHeight = 24.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (activeGroup != null) accent.copy(alpha = 0.16f) else Color.Transparent)
                .border(1.6.dp, accent, RoundedCornerShape(8.dp))
                .padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (count > 999) "999+" else count.toString(),
                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                color = if (activeGroup != null) accent else colors.text,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (activeGroup != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 5.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
        }
    }
}
