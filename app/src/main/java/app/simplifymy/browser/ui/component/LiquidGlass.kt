package app.simplifymy.browser.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Provides an in-window `HazeState` so floating Liquid Glass bars, bubbles, and pills
 * sample real GPU backdrop blur from scrolling Compose content underneath.
 * PopupWindows / GeckoView SurfaceView leave this null and receive rich smoked fallback glass.
 */
val LocalHazeState = compositionLocalOf<HazeState?> { null }

/**
 * Apple iOS 26 / UM VIP Liquid Glass surface modifier:
 * - Real GPU backdrop blur via Haze when `useBackdropBlur && LocalHazeState.current != null`.
 * - Rich smoked frosted fallback glass over GeckoView SurfaceView and PopupWindows.
 * - Concentric top-lit specular gradient rim + soft elevation shadow.
 */
fun Modifier.liquidGlass(
    shape: Shape,
    elevated: Boolean = false,
    accentTint: Color? = null,
    surfaceAlpha: Float = 0.72f,
    useBackdropBlur: Boolean = true,
    blurRadius: Dp = 22.dp,
): Modifier = composed {
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val hazeState = if (useBackdropBlur) LocalHazeState.current else null

    val effectiveAlpha = if (hazeState != null) {
        if (isLight) surfaceAlpha.coerceIn(0.58f, 0.78f) else surfaceAlpha.coerceIn(0.46f, 0.68f)
    } else {
        if (isLight) surfaceAlpha.coerceAtLeast(0.88f) else surfaceAlpha.coerceAtLeast(0.82f)
    }

    val baseFill = accentTint?.copy(alpha = if (isLight) 0.18f else 0.24f)
        ?: (if (isLight) Color(0xFFF6F7FA) else if (elevated) Color(0xFF1A1B20) else Color(0xFF14151A))
            .copy(alpha = effectiveAlpha)

    val rimBrush = Brush.verticalGradient(
        colors = if (isLight) {
            listOf(
                Color.White.copy(alpha = 0.90f),
                colors.hairline.copy(alpha = 0.42f),
                colors.hairline.copy(alpha = 0.22f),
            )
        } else {
            listOf(
                Color.White.copy(alpha = if (elevated) 0.28f else 0.18f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.04f),
            )
        },
    )

    val shadowMod = if (elevated) {
        Modifier.shadow(
            elevation = if (isLight) 16.dp else 22.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = if (isLight) 0.14f else 0.50f),
            spotColor = Color.Black.copy(alpha = if (isLight) 0.18f else 0.60f),
        )
    } else {
        Modifier
    }

    val backingMod = if (hazeState != null) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = if (isLight) Color(0xFFF6F7FA) else Color(0xFF121318),
                tint = HazeTint(baseFill),
                blurRadius = blurRadius,
                noiseFactor = 0.03f,
            ),
        )
    } else {
        Modifier.background(baseFill)
    }

    this
        .then(shadowMod)
        .clip(shape)
        .then(backingMod)
        .border(width = 0.85.dp, brush = rimBrush, shape = shape)
}

/**
 * Immediate spring press bounce + crisp haptic/SFX feedback for tactile Apple-style touch confidence.
 * Runs purely on the GPU `graphicsLayer` with zero relayout overhead.
 */
fun Modifier.tactilePress(
    enabled: Boolean = true,
    scaleDown: Float = 0.94f,
    hapticOnClick: Boolean = true,
    cue: FeedbackCue = FeedbackCue.SOFT_TICK,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 560f),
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
                if (hapticOnClick) {
                    when (cue) {
                        FeedbackCue.SOFT_TICK -> Haptics.tick(context)
                        FeedbackCue.WARM_CLICK -> Haptics.click(context)
                        FeedbackCue.GENTLE_CONFIRM -> Haptics.success(context)
                        FeedbackCue.SCRUB_DETENT -> Haptics.scrubDetent(context)
                        FeedbackCue.TOGGLE_ON -> Haptics.toggle(context, true)
                        FeedbackCue.TOGGLE_OFF -> Haptics.toggle(context, false)
                    }
                }
                onClick()
            },
        )
}

/**
 * Combined tap + long-press modifier with GPU spring bounce and crisp distinct haptic cues.
 */
fun Modifier.tactileCombinedPress(
    enabled: Boolean = true,
    scaleDown: Float = 0.965f,
    hapticOnClick: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 560f),
        label = "tactile_combined_scale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = {
                if (hapticOnClick) Haptics.tick(context)
                onClick()
            },
            onLongClick = if (onLongClick != null) {
                {
                    Haptics.click(context)
                    onLongClick()
                }
            } else null,
        )
}

/**
 * True Apple iOS 26 / UM VIP interactive Liquid Glass segmented control:
 * - Translucent frosted glass lens indicator (NO heavy solid blue blob!).
 * - Zero-slop unified Tap + Grab-and-Drag gesture (`awaitEachGesture`):
 *   - Moving > 4dp enters fluid drag mode immediately.
 *   - While dragged, the lens swells (`scaleX = 1.13f, scaleY = 1.09f`), brightens its
 *     specular rim, glides 1:1 with your finger, and fires crisp detents on every crossing.
 */
@Composable
fun <T> LiquidGlassSegmentedBar(
    items: List<T>,
    selectedIndex: Int,
    onSelect: (Int, T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    elevated: Boolean = false,
    pillShape: Shape = RoundedCornerShape(20.dp),
    useBackdropBlur: Boolean = true,
    content: @Composable (item: T, selected: Boolean) -> Unit,
) {
    if (items.isEmpty()) return
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val context = LocalContext.current
    val density = LocalDensity.current
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)
    val latestItems by rememberUpdatedState(items)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestSafeIndex by rememberUpdatedState(safeIndex)

    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var activeDragIndex by remember { mutableIntStateOf(safeIndex) }

    val dragThresholdPx = with(density) { 4.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .liquidGlass(
                shape = pillShape,
                elevated = elevated,
                surfaceAlpha = if (elevated) 0.58f else 0.72f,
                useBackdropBlur = useBackdropBlur,
            )
            .padding(4.dp),
    ) {
        val segmentWidth = maxWidth / items.size
        val segmentWidthPx = with(density) { segmentWidth.toPx() }.coerceAtLeast(1f)
        val maxOffsetPx = segmentWidthPx * (items.size - 1).coerceAtLeast(0)

        val restingOffsetDp by animateDpAsState(
            targetValue = segmentWidth * safeIndex,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 430f),
            label = "glass_pill_slide",
        )
        val restingOffsetPx = with(density) { restingOffsetDp.toPx() }
        val pillScaleX by animateFloatAsState(
            targetValue = if (isDragging) 1.13f else 1f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 460f),
            label = "glass_pill_scale_x",
        )
        val pillScaleY by animateFloatAsState(
            targetValue = if (isDragging) 1.09f else 1f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 460f),
            label = "glass_pill_scale_y",
        )

        val innerRadius = (height / 2) - 4.dp
        val indicatorShape = RoundedCornerShape(innerRadius.coerceAtLeast(10.dp))

        val unifiedGestureMod = Modifier.pointerInput(items.size, segmentWidthPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startX = down.position.x
                var dragged = false
                var lastIdx = (startX / segmentWidthPx).toInt().coerceIn(0, latestItems.lastIndex)

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                    if (change == null) break
                    if (!change.pressed) {
                        if (!dragged) {
                            val tapIdx = (change.position.x / segmentWidthPx).toInt().coerceIn(0, latestItems.lastIndex)
                            if (tapIdx != latestSafeIndex) {
                                Haptics.tick(context)
                                latestOnSelect(tapIdx, latestItems[tapIdx])
                            }
                        }
                        break
                    }
                    val dx = change.position.x - startX
                    if (!dragged && abs(dx) > dragThresholdPx) {
                        dragged = true
                        isDragging = true
                        activeDragIndex = lastIdx
                        dragOffsetPx = (change.position.x - segmentWidthPx * 0.5f).coerceIn(0f, maxOffsetPx)
                        if (lastIdx != latestSafeIndex) {
                            Haptics.scrubDetent(context)
                            latestOnSelect(lastIdx, latestItems[lastIdx])
                        } else {
                            Haptics.tick(context)
                        }
                    }
                    if (dragged) {
                        change.consume()
                        dragOffsetPx = (change.position.x - segmentWidthPx * 0.5f).coerceIn(0f, maxOffsetPx)
                        val nextIdx = (change.position.x / segmentWidthPx).toInt().coerceIn(0, latestItems.lastIndex)
                        if (nextIdx != activeDragIndex) {
                            activeDragIndex = nextIdx
                            lastIdx = nextIdx
                            Haptics.scrubDetent(context)
                            latestOnSelect(nextIdx, latestItems[nextIdx])
                        }
                    }
                }
                isDragging = false
            }
        }

        val lensFill = Brush.verticalGradient(
            if (isLight) {
                listOf(
                    Color.White.copy(alpha = if (isDragging) 0.92f else 0.78f),
                    Color.Black.copy(alpha = if (isDragging) 0.04f else 0.06f),
                )
            } else {
                listOf(
                    Color.White.copy(alpha = if (isDragging) 0.24f else 0.16f),
                    Color.White.copy(alpha = if (isDragging) 0.12f else 0.08f),
                )
            },
        )
        val lensTint = if (isDragging) colors.accent.copy(alpha = if (isLight) 0.10f else 0.14f) else Color.Transparent
        val lensRim = Brush.verticalGradient(
            if (isLight) {
                listOf(
                    Color.White.copy(alpha = if (isDragging) 0.98f else 0.85f),
                    colors.hairline.copy(alpha = if (isDragging) 0.55f else 0.35f),
                )
            } else {
                listOf(
                    Color.White.copy(alpha = if (isDragging) 0.62f else 0.28f),
                    Color.White.copy(alpha = if (isDragging) 0.18f else 0.06f),
                )
            },
        )

        Box(Modifier.fillMaxSize().then(unifiedGestureMod)) {
            // Sliding / swelling translucent Liquid Glass lens indicator
            Box(
                modifier = Modifier
                    .offset {
                        val xPx = if (isDragging) dragOffsetPx else restingOffsetPx
                        IntOffset(xPx.roundToInt(), 0)
                    }
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleX = pillScaleX
                        scaleY = pillScaleY
                    }
                    .shadow(
                        elevation = if (isDragging) 12.dp else 3.dp,
                        shape = indicatorShape,
                        ambientColor = (if (isDragging) colors.accent else Color.Black).copy(alpha = if (isDragging) 0.28f else 0.18f),
                        spotColor = (if (isDragging) colors.accent else Color.Black).copy(alpha = if (isDragging) 0.36f else 0.22f),
                    )
                    .clip(indicatorShape)
                    .background(lensFill)
                    .background(lensTint)
                    .border(
                        width = if (isDragging) 1.2.dp else 0.75.dp,
                        brush = lensRim,
                        shape = indicatorShape,
                    ),
            )

            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { idx, item ->
                    val selected = if (isDragging) idx == activeDragIndex else idx == safeIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        content(item, selected)
                    }
                }
            }
        }
    }
}
