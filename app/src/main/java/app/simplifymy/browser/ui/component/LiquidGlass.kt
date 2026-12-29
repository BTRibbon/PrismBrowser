package app.simplifymy.browser.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme

/**
 * Apple iOS 26 Liquid Glass surface modifier:
 * translucent frosted backing + concentric top-edge specular rim light + soft elevation shadow.
 */
fun Modifier.liquidGlass(
    shape: Shape,
    elevated: Boolean = false,
    accentTint: Color? = null,
    surfaceAlpha: Float = 0.72f,
): Modifier = composed {
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val baseFill = accentTint?.copy(alpha = if (isLight) 0.16f else 0.22f)
        ?: (if (elevated) colors.surfaceAlt else colors.surface).copy(
            alpha = if (isLight) surfaceAlpha.coerceAtLeast(0.80f) else surfaceAlpha,
        )

    val rimBrush = Brush.verticalGradient(
        colors = if (isLight) {
            listOf(
                Color.White.copy(alpha = 0.80f),
                colors.hairline.copy(alpha = 0.36f),
                colors.hairline.copy(alpha = 0.18f),
            )
        } else {
            listOf(
                Color.White.copy(alpha = if (elevated) 0.26f else 0.18f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.04f),
            )
        },
    )

    this
        .then(
            if (elevated) {
                Modifier.shadow(
                    elevation = if (isLight) 14.dp else 18.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = if (isLight) 0.12f else 0.45f),
                    spotColor = Color.Black.copy(alpha = if (isLight) 0.16f else 0.55f),
                )
            } else {
                Modifier
            },
        )
        .clip(shape)
        .background(baseFill)
        .border(width = 0.8.dp, brush = rimBrush, shape = shape)
}

/**
 * Immediate spring press bounce + crisp haptic tick for tactile Apple-style touch confidence.
 */
fun Modifier.tactilePress(
    enabled: Boolean = true,
    scaleDown: Float = 0.94f,
    hapticOnClick: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 560f),
        label = "tactile_scale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = {
                if (hapticOnClick) Haptics.tick(context)
                onClick()
            },
        )
}

/**
 * iOS 26 sliding glass highlight pill segmented control.
 * Smoothly glides the active pill across segments with spring physics.
 */
@Composable
fun <T> LiquidGlassSegmentedBar(
    items: List<T>,
    selectedIndex: Int,
    onSelect: (Int, T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    pillShape: Shape = RoundedCornerShape(20.dp),
    content: @Composable (item: T, selected: Boolean) -> Unit,
) {
    if (items.isEmpty()) return
    val colors = BrowserTheme.colors
    val context = LocalContext.current
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)

    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .liquidGlass(shape = pillShape, elevated = false, surfaceAlpha = 0.74f)
            .padding(3.dp),
    ) {
        val segmentWidth = maxWidth / items.size
        val indicatorOffset by animateDpAsState(
            targetValue = segmentWidth * safeIndex,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
            label = "glass_pill_slide",
        )
        val innerRadius = (height / 2) - 3.dp
        val indicatorShape = RoundedCornerShape(innerRadius.coerceAtLeast(10.dp))

        // Translucent frosted sliding glass highlight pill
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .fillMaxHeight()
                .shadow(
                    elevation = 4.dp,
                    shape = indicatorShape,
                    ambientColor = colors.accent.copy(alpha = 0.20f),
                    spotColor = colors.accent.copy(alpha = 0.28f),
                )
                .clip(indicatorShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            colors.accent.copy(alpha = 0.92f),
                            colors.accent.copy(alpha = 0.78f),
                        ),
                    ),
                )
                .border(
                    width = 0.75.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.42f),
                            Color.White.copy(alpha = 0.10f),
                        ),
                    ),
                    shape = indicatorShape,
                ),
        )

        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { idx, item ->
                val selected = idx == safeIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(indicatorShape)
                        .clickable {
                            if (idx != safeIndex) Haptics.tick(context)
                            onSelect(idx, item)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    content(item, selected)
                }
            }
        }
    }
}
