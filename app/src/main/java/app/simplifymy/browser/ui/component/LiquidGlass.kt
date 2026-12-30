package app.simplifymy.browser.ui.component

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
 * Apple WWDC25 / iOS 26 Liquid Glass material variants:
 * - [Regular]: Standard adaptive optical glass for toolbars, bars, menus, and sheets.
 * - [Clear]: High-transparency optical glass over media/artwork (`.clear`).
 * - [Prominent]: Luminous tinted glass CTA capsule (`.buttonStyle(.glassProminent)`).
 */
enum class GlassVariant { Regular, Clear, Prominent }

/**
 * Lightweight API 33+ AGSL optical Fresnel specular sheen shader for hero Liquid Glass capsules.
 * Automatically degrades cleanly to pure `drawWithCache` optical Fresnel brushes on API 29-32.
 */
private const val OPTICAL_SHEEN_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float strength;
half4 main(float2 coord) {
    half4 col = content.eval(coord);
    float2 uv = coord / max(resolution, float2(1.0));
    float diag = abs((uv.x + uv.y) - 1.0);
    float corner = smoothstep(0.45, 1.0, diag);
    float topBand = smoothstep(0.42, 0.0, uv.y) * 0.55;
    float edgeX = min(uv.x, 1.0 - uv.x);
    float edgeY = min(uv.y, 1.0 - uv.y);
    float rim = smoothstep(0.14, 0.0, min(edgeX, edgeY));
    float lum = (corner * 0.14 + topBand * 0.10 + rim * 0.18) * strength;
    return half4(col.rgb + half3(lum) * col.a, col.a);
}
"""

/**
 * Apple iOS 26 / iPadOS 26 Optical Liquid Glass surface modifier (zero-allocation `drawWithCache`):
 * - Real GPU backdrop blur via Haze when `useBackdropBlur && LocalHazeState.current != null`.
 * - 45° dual-corner optical Fresnel specular rim (top-left bright catchlight + bottom-right secondary).
 * - Subtle top inner specular glass sheen mimicking curved convex refraction.
 * - Optional API 33+ AGSL optical sheen shader for hero floating capsules.
 */
fun Modifier.liquidGlass(
    shape: Shape,
    elevated: Boolean = false,
    accentTint: Color? = null,
    surfaceAlpha: Float = 0.72f,
    useBackdropBlur: Boolean = true,
    blurRadius: Dp = 24.dp,
    variant: GlassVariant = GlassVariant.Regular,
    luminousSheen: Boolean = false,
): Modifier = composed {
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val hazeState = if (useBackdropBlur) LocalHazeState.current else null

    val effectiveAlpha = when (variant) {
        GlassVariant.Prominent -> if (isLight) 0.94f else 0.90f
        GlassVariant.Clear -> if (hazeState != null) {
            if (isLight) 0.38f else 0.24f
        } else {
            if (isLight) 0.76f else 0.68f
        }
        GlassVariant.Regular -> if (hazeState != null) {
            if (isLight) surfaceAlpha.coerceIn(0.56f, 0.78f) else surfaceAlpha.coerceIn(0.46f, 0.68f)
        } else {
            if (isLight) surfaceAlpha.coerceAtLeast(0.90f) else surfaceAlpha.coerceAtLeast(0.86f)
        }
    }

    val effectiveAccent = accentTint ?: colors.accent
    val baseFill = when (variant) {
        GlassVariant.Prominent -> effectiveAccent.copy(alpha = effectiveAlpha)
        else -> accentTint?.copy(alpha = if (isLight) 0.16f else 0.22f)
            ?: (if (isLight) Color(0xFFF7F7FB) else if (elevated) Color(0xFF1A1B22) else Color(0xFF14151B))
                .copy(alpha = effectiveAlpha)
    }

    val prominentBottom = if (variant == GlassVariant.Prominent) {
        lerp(effectiveAccent, Color.Black, if (isLight) 0.10f else 0.22f).copy(alpha = effectiveAlpha)
    } else baseFill

    val shadowMod = when {
        variant == GlassVariant.Prominent -> Modifier.shadow(
            elevation = if (isLight) 12.dp else 16.dp,
            shape = shape,
            ambientColor = effectiveAccent.copy(alpha = if (isLight) 0.30f else 0.38f),
            spotColor = effectiveAccent.copy(alpha = if (isLight) 0.38f else 0.48f),
        )
        elevated -> Modifier.shadow(
            elevation = if (isLight) 16.dp else 24.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = if (isLight) 0.14f else 0.52f),
            spotColor = Color.Black.copy(alpha = if (isLight) 0.18f else 0.64f),
        )
        else -> Modifier
    }

    val backingMod = if (hazeState != null && variant != GlassVariant.Prominent) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = if (isLight) Color(0xFFF6F7FB) else Color(0xFF111218),
                tint = HazeTint(baseFill),
                blurRadius = if (variant == GlassVariant.Clear) 16.dp else blurRadius,
                noiseFactor = 0.025f,
            ),
        )
    } else if (variant == GlassVariant.Prominent) {
        Modifier.background(Brush.verticalGradient(listOf(baseFill, prominentBottom)))
    } else {
        Modifier.background(baseFill)
    }

    val sheenModifier = if (luminousSheen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { runCatching { RuntimeShader(OPTICAL_SHEEN_AGSL) }.getOrNull() }
        if (shader != null) {
            Modifier.graphicsLayer {
                if (size.width > 1f && size.height > 1f) {
                    runCatching {
                        shader.setFloatUniform("resolution", size.width, size.height)
                        shader.setFloatUniform("strength", if (isLight) 0.35f else 0.55f)
                        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
                            .asComposeRenderEffect()
                    }
                }
            }
        } else Modifier
    } else Modifier

    val rimWidthDp = if (variant == GlassVariant.Prominent || elevated) 1.0.dp else 0.85.dp
    val topLeftRimAlpha = when {
        variant == GlassVariant.Prominent -> 0.58f
        isLight -> 0.96f
        elevated -> 0.46f
        else -> 0.30f
    }
    val bottomRightRimAlpha = when {
        variant == GlassVariant.Prominent -> 0.24f
        isLight -> 0.62f
        elevated -> 0.22f
        else -> 0.14f
    }
    val midRimAlpha = when {
        variant == GlassVariant.Prominent -> 0.14f
        isLight -> 0.24f
        else -> 0.05f
    }
    val midRimColor = if (isLight && variant != GlassVariant.Prominent) colors.hairline else Color.White
    val innerSheenAlpha = when {
        variant == GlassVariant.Prominent -> 0.18f
        isLight -> 0.36f
        else -> 0.07f
    }

    val opticalOverlayMod = Modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val rimStroke = Stroke(width = rimWidthDp.toPx())
        val rimBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = topLeftRimAlpha),
                0.30f to midRimColor.copy(alpha = midRimAlpha),
                0.70f to midRimColor.copy(alpha = midRimAlpha * 0.8f),
                1.0f to Color.White.copy(alpha = bottomRightRimAlpha),
            ),
            start = Offset.Zero,
            end = Offset(w, h),
        )
        val innerSheenBrush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = innerSheenAlpha),
                0.36f to Color.Transparent,
            ),
            startY = 0f,
            endY = h,
        )
        val outline = shape.createOutline(size, layoutDirection, this)
        val clipPath = when (outline) {
            is Outline.Generic -> outline.path
            is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
            is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
        }
        onDrawWithContent {
            drawContent()
            // Subtle top convex glass sheen
            drawPath(path = clipPath, brush = innerSheenBrush)
            // 45° dual-corner Fresnel specular rim
            drawOutline(outline = outline, brush = rimBrush, style = rimStroke)
        }
    }

    this
        .then(shadowMod)
        .clip(shape)
        .then(backingMod)
        .then(sheenModifier)
        .then(opticalOverlayMod)
}

/**
 * Immediate iOS 26 spring press bounce + soft specular glass illumination + crisp haptic/SFX cue.
 * Runs purely on the GPU `graphicsLayer` with zero relayout overhead.
 */
fun Modifier.tactilePress(
    enabled: Boolean = true,
    scaleDown: Float = 0.94f,
    hapticOnClick: Boolean = true,
    cue: FeedbackCue = FeedbackCue.SOFT_TICK,
    showBloom: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val isLight = BrowserTheme.colors.isLight
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 540f),
        label = "tactile_scale",
    )
    val bloomAlpha by animateFloatAsState(
        targetValue = if (pressed && enabled && showBloom) (if (isLight) 0.16f else 0.12f) else 0f,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 620f),
        label = "tactile_bloom",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .drawWithContent {
            drawContent()
            if (bloomAlpha > 0.004f) {
                val r = maxOf(size.width, size.height) * 0.75f
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = bloomAlpha), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.42f),
                        radius = r.coerceAtLeast(1f),
                    ),
                )
            }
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
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 540f),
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
 * - Resting: translucent frosted glass lens pill with 45° Fresnel specular rim.
 * - Dragging: lens swells into a **crystal-clear magnifying Liquid Glass droplet**
 *   (`scaleX = 1.16f, scaleY = 1.12f`), center clears to reveal content beneath,
 *   luminous white dual-angle Fresnel ring (`1.4.dp`) + ambient accent shadow,
 *   firing crisp detents on every segment crossing.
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

    val trackModifier = if (!elevated && !useBackdropBlur && isLight) {
        // iOS 26 grouped light segmented track so the crisp white pill pops inside white cards.
        modifier
            .height(height)
            .clip(pillShape)
            .background(Color(0xFF767680).copy(alpha = 0.12f))
            .border(0.75.dp, Color.Black.copy(alpha = 0.06f), pillShape)
            .padding(4.dp)
    } else {
        modifier
            .height(height)
            .liquidGlass(
                shape = pillShape,
                elevated = elevated,
                surfaceAlpha = if (elevated) (if (isLight) 0.74f else 0.58f) else 0.72f,
                useBackdropBlur = useBackdropBlur,
                luminousSheen = elevated,
            )
            .padding(4.dp)
    }

    BoxWithConstraints(modifier = trackModifier) {
        val segmentWidth = maxWidth / items.size
        val segmentWidthPx = with(density) { segmentWidth.toPx() }.coerceAtLeast(1f)
        val maxOffsetPx = segmentWidthPx * (items.size - 1).coerceAtLeast(0)

        val restingOffsetDp by animateDpAsState(
            targetValue = segmentWidth * safeIndex,
            animationSpec = spring(dampingRatio = 0.76f, stiffness = 420f),
            label = "glass_pill_slide",
        )
        val restingOffsetPx = with(density) { restingOffsetDp.toPx() }
        val pillScaleX by animateFloatAsState(
            targetValue = if (isDragging) 1.16f else 1f,
            animationSpec = spring(dampingRatio = 0.58f, stiffness = 440f),
            label = "glass_pill_scale_x",
        )
        val pillScaleY by animateFloatAsState(
            targetValue = if (isDragging) 1.12f else 1f,
            animationSpec = spring(dampingRatio = 0.58f, stiffness = 440f),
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

        // Resting frosted lens -> crystal-clear magnifying Liquid Glass droplet while dragging!
        val lensFill = Brush.verticalGradient(
            if (isLight) {
                when {
                    isDragging -> listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0.14f),
                    )
                    !elevated -> listOf(
                        Color.White.copy(alpha = 0.98f),
                        Color.White.copy(alpha = 0.94f),
                    )
                    else -> listOf(
                        Color.White.copy(alpha = 0.88f),
                        Color.White.copy(alpha = 0.68f),
                    )
                }
            } else {
                listOf(
                    Color.White.copy(alpha = if (isDragging) 0.18f else 0.18f),
                    Color.White.copy(alpha = if (isDragging) 0.06f else 0.09f),
                )
            },
        )
        val lensTint = if (isDragging) colors.accent.copy(alpha = if (isLight) 0.07f else 0.10f) else Color.Transparent
        val rimW = if (isDragging) 1.4.dp else 0.85.dp

        Box(Modifier.fillMaxSize().then(unifiedGestureMod)) {
            // Sliding / swelling crystal-clear optical Liquid Glass lens droplet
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
                        elevation = if (isDragging) 14.dp else 4.dp,
                        shape = indicatorShape,
                        ambientColor = (if (isDragging) colors.accent else Color.Black).copy(alpha = if (isDragging) 0.32f else 0.18f),
                        spotColor = (if (isDragging) colors.accent else Color.Black).copy(alpha = if (isDragging) 0.42f else 0.24f),
                    )
                    .clip(indicatorShape)
                    .background(lensFill)
                    .background(lensTint)
                    .drawWithCache {
                        val outline = indicatorShape.createOutline(size, layoutDirection, this)
                        val stroke = Stroke(width = rimW.toPx())
                        val fresnel = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = if (isDragging) 0.98f else if (isLight) 0.95f else 0.44f),
                                0.38f to Color.White.copy(alpha = if (isDragging) 0.20f else if (isLight) 0.34f else 0.10f),
                                0.68f to Color.White.copy(alpha = if (isDragging) 0.18f else if (isLight) 0.26f else 0.08f),
                                1.0f to Color.White.copy(alpha = if (isDragging) 0.82f else if (isLight) 0.68f else 0.28f),
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        )
                        onDrawWithContent {
                            drawContent()
                            drawOutline(outline, fresnel, style = stroke)
                        }
                    },
            )

            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { idx, item ->
                    val selected = if (isDragging) idx == activeDragIndex else idx == safeIndex
                    val itemScale by animateFloatAsState(
                        targetValue = if (selected && isDragging) 1.07f else 1f,
                        animationSpec = spring(dampingRatio = 0.64f, stiffness = 480f),
                        label = "seg_item_pop",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer {
                                scaleX = itemScale
                                scaleY = itemScale
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        content(item, selected)
                    }
                }
            }
        }
    }
}
