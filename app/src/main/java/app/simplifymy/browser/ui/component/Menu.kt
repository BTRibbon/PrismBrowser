package app.simplifymy.browser.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.MenuDensity
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States

/**
 * Apple iOS 26 / WWDC25 Liquid Glass popup menu container with spring pop-in animation
 * and concentric `22.dp` 45° Fresnel specular rim.
 * Safe across PopupWindow boundaries (`useBackdropBlur = false`).
 */
@Composable
fun LiquidGlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeightFraction: Float = 0.68f,
    maxHeightCapDp: Int = 540,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxMenuHeight = (LocalConfiguration.current.screenHeightDp * maxHeightFraction).dp.coerceAtMost(maxHeightCapDp.dp)
    val isLight = BrowserTheme.colors.isLight
    val menuScroll = rememberScrollState()
    LaunchedEffect(expanded) {
        if (expanded) menuScroll.scrollTo(0)
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        scrollState = menuScroll,
        modifier = Modifier.heightIn(max = maxMenuHeight),
        shape = RoundedCornerShape(22.dp),
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        val enter = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            enter.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 480f))
        }
        Column(
            modifier = modifier
                .graphicsLayer {
                    val v = enter.value
                    val s = 0.90f + 0.10f * v
                    scaleX = s
                    scaleY = s
                    alpha = v.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0.0f)
                }
                .liquidGlass(
                    shape = RoundedCornerShape(22.dp),
                    elevated = true,
                    surfaceAlpha = if (isLight) 0.995f else 0.975f,
                    useBackdropBlur = false,
                    luminousSheen = false,
                    allowTranslucentFallback = false,
                )
                .padding(vertical = 6.dp, horizontal = 4.dp),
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
        targetValue = if (pressed && enabled) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 560f),
        label = "menu_row_scale",
    )
    val rowBg by animateColorAsState(
        targetValue = when {
            pressed && enabled && destructive -> colors.danger.copy(alpha = 0.14f)
            pressed && enabled -> if (colors.isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.10f)
            else -> Color.Transparent
        },
        label = "menu_row_bg",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(BrowserTheme.menuDensity.rowHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(13.dp))
            .background(rowBg)
            .alpha(if (enabled) 1f else States.DISABLED)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                if (destructive) Haptics.click(context) else Haptics.tick(context)
                onClick()
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(19.dp)) else leading()
        Text(
            label,
            style = BrowserTheme.type.body.copy(fontWeight = if (destructive) FontWeight.Medium else FontWeight.Normal),
            color = textTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                value,
                style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.Medium),
                color = if (destructive) colors.danger else colors.textMuted,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (checked != null) Checkbox(checked)
    }
}

/**
 * Concentric Apple iOS 26 circular checkmark indicator.
 */
@Composable
fun Checkbox(
    checked: Boolean,
    modifier: Modifier = Modifier,
    highContrastOverMedia: Boolean = false,
) {
    val colors = BrowserTheme.colors
    val bg by animateColorAsState(
        targetValue = when {
            checked -> colors.accent
            highContrastOverMedia -> Color(0xA8000000)
            else -> Color.Transparent
        },
        label = "chk_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            highContrastOverMedia -> Color.White
            checked -> colors.accent
            else -> colors.textMuted.copy(alpha = 0.65f)
        },
        label = "chk_border",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.4f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 540f),
        label = "chk_pop",
    )
    Box(
        modifier = modifier
            .then(
                if (highContrastOverMedia) {
                    Modifier.shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.55f))
                } else {
                    Modifier
                },
            )
            .size(if (highContrastOverMedia) 22.dp else 20.dp)
            .clip(CircleShape)
            .background(bg)
            .border(if (highContrastOverMedia) 2.dp else 1.5.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                BrowserIcons.Check,
                contentDescription = null,
                tint = if (highContrastOverMedia) Color.White else colors.onAccent,
                modifier = Modifier
                    .size(if (highContrastOverMedia) 14.dp else 13.dp)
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
            .padding(horizontal = 14.dp, vertical = if (BrowserTheme.menuDensity == MenuDensity.Small) 3.dp else 5.dp)
            .fillMaxWidth()
            .height(Sizes.hairline)
            .background(if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)),
    )
}

@Composable
fun QuickAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier = modifier
            .size(42.dp)
            .alpha(if (enabled) 1f else States.DISABLED)
            .liquidGlass(
                shape = CircleShape,
                elevated = false,
                surfaceAlpha = if (BrowserTheme.colors.isLight) 0.72f else 0.62f,
                useBackdropBlur = false,
                allowTranslucentFallback = true,
            )
            .tactilePress(enabled = enabled, scaleDown = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = BrowserTheme.colors.text, modifier = Modifier.size(19.dp))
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
