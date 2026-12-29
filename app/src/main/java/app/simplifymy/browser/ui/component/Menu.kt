package app.simplifymy.browser.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.MenuDensity
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States

/**
 * UM VIP / iOS 26 frosted Liquid Glass popup menu container.
 * Safe across PopupWindow boundaries (`useBackdropBlur = false` with smoked frosted backing + specular rim).
 */
@Composable
fun LiquidGlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(18.dp),
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = modifier
                .liquidGlass(
                    shape = RoundedCornerShape(18.dp),
                    elevated = true,
                    surfaceAlpha = 0.90f,
                    useBackdropBlur = false,
                )
                .padding(vertical = 4.dp),
            content = content,
        )
    }
}

@Composable
fun MenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
    leading: @Composable () -> Unit = {},
    value: String? = null,
    checked: Boolean? = null,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val iconTint = if (destructive) colors.danger else colors.textMuted
    val textTint = if (destructive) colors.danger else colors.text
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 560f),
        label = "menu_row_scale",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(BrowserTheme.menuDensity.rowHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else States.DISABLED)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                if (destructive) Haptics.click(context) else Haptics.tick(context)
                onClick()
            }
            .padding(horizontal = Space.screen),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.screen),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(Sizes.icon)) else leading()
        Text(
            label,
            style = BrowserTheme.type.body,
            color = textTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value != null) Text(value, style = BrowserTheme.type.meta, color = if (destructive) colors.danger else colors.textMuted)
        if (checked != null) Checkbox(checked)
    }
}

@Composable
fun Checkbox(checked: Boolean, modifier: Modifier = Modifier) {
    val colors = BrowserTheme.colors
    val bg by animateColorAsState(if (checked) colors.accent else Color.Transparent, label = "chk_bg")
    val borderColor by animateColorAsState(if (checked) colors.accent else colors.textMuted, label = "chk_border")
    val iconScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.45f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 560f),
        label = "chk_pop",
    )
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(Radius.control)
            .background(bg)
            .border(1.5.dp, borderColor, Radius.control),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                BrowserIcons.Check,
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    },
            )
        }
    }
}

@Composable
fun MenuDivider(modifier: Modifier = Modifier) {
    val isLight = BrowserTheme.colors.isLight
    Box(
        modifier
            .padding(horizontal = Space.screen, vertical = if (BrowserTheme.menuDensity == MenuDensity.Small) 2.dp else Space.gutter)
            .fillMaxWidth()
            .height(Sizes.hairline)
            .background(if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f)),
    )
}

@Composable
fun QuickAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier = modifier
            .size(Space.hitTarget)
            .alpha(if (enabled) 1f else States.DISABLED)
            .liquidGlass(shape = Radius.control, elevated = false, surfaceAlpha = 0.72f, useBackdropBlur = false)
            .tactilePress(enabled = enabled, scaleDown = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = BrowserTheme.colors.text, modifier = Modifier.size(Sizes.icon))
    }
}

@Preview
@Composable
private fun MenuPreview() {
    BrowserTheme {
        Column(Modifier.width(280.dp).background(BrowserTheme.colors.surfaceAlt)) {
            MenuRow("New tab", {}, icon = BrowserIcons.Plus)
            MenuRow("Mobile view", {}, icon = BrowserIcons.Mobile, checked = true)
            MenuDivider()
            MenuRow("Delete", {}, icon = BrowserIcons.Delete, destructive = true)
            Row(Modifier.fillMaxWidth().padding(Space.base), horizontalArrangement = Arrangement.SpaceEvenly) {
                QuickAction(BrowserIcons.Forward, "Forward", {})
                QuickAction(BrowserIcons.Reload, "Reload", {})
            }
        }
    }
}
