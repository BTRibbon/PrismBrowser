package app.simplifymy.browser.ui.component

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    float topBand = (1.0 - smoothstep(0.0, 0.42, uv.y)) * 0.45;
    float edgeX = min(uv.x, 1.0 - uv.x);
    float edgeY = min(uv.y, 1.0 - uv.y);
    float minEdge = min(edgeX, edgeY);
    float rim = 1.0 - smoothstep(0.0, 0.16, minEdge);
    float innerBevel = (1.0 - smoothstep(0.015, 0.06, minEdge)) * smoothstep(0.0, 0.012, minEdge);
    float lum = (corner * 0.24 + topBand * 0.14 + rim * 0.28 + innerBevel * 0.18) * strength;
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
    allowTranslucentFallback: Boolean = false,
): Modifier = composed {
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val hazeState = if (useBackdropBlur) LocalHazeState.current else null

    val effectiveAlpha = when (variant) {
        GlassVariant.Prominent -> if (isLight) 0.94f else 0.90f
        GlassVariant.Clear -> if (hazeState != null) {
            if (isLight) 0.34f else 0.22f
        } else {
            if (isLight) 0.66f else 0.56f
        }
        GlassVariant.Regular -> if (hazeState != null) {
            if (isLight) surfaceAlpha.coerceIn(0.46f, 0.74f) else surfaceAlpha.coerceIn(0.38f, 0.62f)
        } else if (allowTranslucentFallback) {
            if (isLight) surfaceAlpha.coerceIn(0.62f, 0.94f) else surfaceAlpha.coerceIn(0.52f, 0.90f)
        } else {
            if (isLight) surfaceAlpha.coerceAtLeast(0.86f) else surfaceAlpha.coerceAtLeast(0.80f)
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
            elevation = if (isLight) 18.dp else 20.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = if (isLight) 0.22f else 0.50f),
            spotColor = Color.Black.copy(alpha = if (isLight) 0.30f else 0.64f),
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
                noiseFactor = 0.03f,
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
                        shader.setFloatUniform("strength", if (isLight) 0.68f else 0.86f)
                        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
                            .asComposeRenderEffect()
                    }
                }
            }
        } else Modifier
    } else Modifier

    val rimWidthDp = if (variant == GlassVariant.Prominent || elevated) 1.2.dp else 0.9.dp
    val topLeftRimAlpha = when {
        variant == GlassVariant.Prominent -> 0.70f
        isLight -> 1.0f
        elevated -> 0.62f
        else -> 0.42f
    }
    val bottomRightRimAlpha = when {
        variant == GlassVariant.Prominent -> 0.32f
        isLight -> 0.76f
        elevated -> 0.36f
        else -> 0.22f
    }
    val midRimAlpha = when {
        variant == GlassVariant.Prominent -> 0.18f
        isLight -> 0.28f
        else -> 0.10f
    }
    val midRimColor = if (isLight && variant != GlassVariant.Prominent) colors.hairline else Color.White
    val innerSheenAlpha = when {
        variant == GlassVariant.Prominent -> 0.18f
        isLight -> 0.22f
        else -> 0.10f
    }
    val bottomCausticAlpha = when {
        variant == GlassVariant.Prominent -> 0.10f
        isLight -> 0.10f
        else -> 0.05f
    }

    val opticalOverlayMod = Modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val drawLightOuterRing = isLight && elevated && variant != GlassVariant.Prominent
        val rimStroke = Stroke(width = if (drawLightOuterRing) (rimWidthDp.toPx() * 2f) else rimWidthDp.toPx())
        val outerRingStroke = Stroke(width = 1.2.dp.toPx())
        val rimBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = topLeftRimAlpha),
                0.28f to midRimColor.copy(alpha = midRimAlpha),
                0.72f to midRimColor.copy(alpha = midRimAlpha * 0.75f),
                1.0f to Color.White.copy(alpha = bottomRightRimAlpha),
            ),
            start = Offset.Zero,
            end = Offset(w, h),
        )
        val innerSheenBrush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = innerSheenAlpha),
                0.38f to Color.Transparent,
                0.78f to Color.Transparent,
                1.0f to Color.White.copy(alpha = bottomCausticAlpha),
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
            // Draw convex glass sheen BEHIND foreground content so Light-mode text is never washed out!
            drawPath(path = clipPath, brush = innerSheenBrush)
            drawContent()
            // 45° dual-corner Fresnel specular rim on outer edge only
            drawOutline(outline = outline, brush = rimBrush, style = rimStroke)
            if (drawLightOuterRing) {
                // Crisp subtle dark hairline ring so bright white capsules pop off white web pages
                drawOutline(outline = outline, color = Color(0x22000000), style = outerRingStroke)
            }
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
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val accentColor = colors.accent
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var pressOffset by remember { mutableStateOf<Offset?>(null) }
    val pulseBloom = remember { Animatable(0f) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { inter ->
            when (inter) {
                is PressInteraction.Press -> {
                    pressOffset = inter.pressPosition
                    pulseBloom.snapTo(1f)
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    // Hold peak specular bloom briefly so fast taps remain visibly illuminated at 6fps
                    delay(120L)
                    pulseBloom.animateTo(0f, tween(340))
                }
            }
        }
    }
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 520f),
        label = "tactile_scale",
    )
    val maxBloom = if (isLight) 0.56f else 0.50f
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .drawWithCache {
            val topLight = Color.White.copy(alpha = 0.38f)
            val bottomLight = if (isLight) accentColor.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.24f)
            val sheenBrush = Brush.verticalGradient(
                colorStops = arrayOf(0.0f to topLight, 0.50f to Color.Transparent, 1.0f to bottomLight),
            )
            onDrawWithContent {
                drawContent()
                val bloomFactor = if (enabled && showBloom) pulseBloom.value else 0f
                val bloomAlpha = maxBloom * bloomFactor
                if (bloomAlpha > 0.004f) {
                    val center = pressOffset?.let {
                        Offset(it.x.coerceIn(0f, size.width), it.y.coerceIn(0f, size.height))
                    } ?: Offset(size.width * 0.5f, size.height * 0.42f)
                    val r = maxOf(size.width, size.height) * 0.94f
                    val radial = if (isLight) {
                        Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = bloomAlpha * 0.72f),
                                0.38f to accentColor.copy(alpha = 0.28f * bloomFactor),
                                0.72f to accentColor.copy(alpha = 0.12f * bloomFactor),
                                1.0f to Color.Transparent,
                            ),
                            center = center,
                            radius = r.coerceAtLeast(1f),
                        )
                    } else {
                        Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = bloomAlpha),
                                0.42f to Color.White.copy(alpha = bloomAlpha * 0.52f),
                                1.0f to Color.Transparent,
                            ),
                            center = center,
                            radius = r.coerceAtLeast(1f),
                        )
                    }
                    drawRect(brush = radial)
                    drawRect(brush = sheenBrush, alpha = bloomFactor)
                }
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
 * Combined tap + long-press modifier with GPU spring bounce, distinct long-press lift scale +
 * luminous bloom cue separating hold gestures from taps, and crisp haptic cues.
 */
fun Modifier.tactileCombinedPress(
    enabled: Boolean = true,
    scaleDown: Float = 0.965f,
    hapticOnClick: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val isLight = BrowserTheme.colors.isLight
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var longLifted by remember { mutableStateOf(false) }
    var pressOffset by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { inter ->
            when (inter) {
                is PressInteraction.Press -> pressOffset = inter.pressPosition
                is PressInteraction.Release, is PressInteraction.Cancel -> longLifted = false
            }
        }
    }
    LaunchedEffect(pressed, onLongClick) {
        if (pressed && onLongClick != null) {
            kotlinx.coroutines.delay(180L)
            longLifted = true
        } else {
            longLifted = false
        }
    }
    val targetScale = when {
        !enabled -> 1f
        longLifted -> 1.045f
        pressed -> scaleDown
        else -> 1f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 480f),
        label = "tactile_combined_scale",
    )
    val liftShadow by animateDpAsState(
        targetValue = if (longLifted && enabled) 12.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 460f),
        label = "tactile_combined_shadow",
    )
    val bloomAlpha by animateFloatAsState(
        targetValue = when {
            !enabled -> 0f
            longLifted -> if (isLight) 0.40f else 0.30f
            pressed -> if (isLight) 0.24f else 0.18f
            else -> 0f
        },
        animationSpec = spring(dampingRatio = 0.76f, stiffness = 500f),
        label = "tactile_combined_bloom",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            shadowElevation = liftShadow.toPx()
        }
        .drawWithContent {
            drawContent()
            if (bloomAlpha > 0.004f) {
                val center = pressOffset?.let {
                    Offset(it.x.coerceIn(0f, size.width), it.y.coerceIn(0f, size.height))
                } ?: Offset(size.width * 0.5f, size.height * 0.45f)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = bloomAlpha), Color.Transparent),
                        center = center,
                        radius = (maxOf(size.width, size.height) * 0.8f).coerceAtLeast(1f),
                    ),
                )
                if (longLifted) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = 0.28f),
                                0.5f to Color.Transparent,
                                1.0f to Color.White.copy(alpha = 0.16f),
                            ),
                        ),
                    )
                }
            }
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

    val trackBgModifier = if (!elevated && !useBackdropBlur && isLight) {
        // iOS 26 grouped light segmented track so the crisp white pill pops inside white cards.
        Modifier
            .clip(pillShape)
            .background(Color(0xFF767680).copy(alpha = 0.12f))
            .border(0.75.dp, Color.Black.copy(alpha = 0.06f), pillShape)
    } else {
        Modifier.liquidGlass(
            shape = pillShape,
            elevated = elevated,
            surfaceAlpha = if (elevated) (if (isLight) 0.74f else 0.58f) else 0.72f,
            useBackdropBlur = useBackdropBlur,
            luminousSheen = elevated,
        )
    }

    val scope = rememberCoroutineScope()
    var tapBloomPos by remember { mutableStateOf<Offset?>(null) }
    val tapBloomAnim = remember { Animatable(0f) }
    var tapBloomFadeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    // Keep track background as an unclipped sibling behind BoxWithConstraints so the
    // swelling crystal-clear magnifying droplet genuinely bulges outside the pill bar!
    Box(modifier = modifier.height(height)) {
        Box(Modifier.matchParentSize().then(trackBgModifier))
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            val segmentWidth = maxWidth / items.size
            val segmentWidthPx = with(density) { segmentWidth.toPx() }.coerceAtLeast(1f)
            val maxOffsetPx = segmentWidthPx * (items.size - 1).coerceAtLeast(0)

            val switchLensPulse = remember { Animatable(0f) }
            var prevSafeIdx by remember { mutableIntStateOf(safeIndex) }
            LaunchedEffect(safeIndex) {
                if (safeIndex != prevSafeIdx) {
                    prevSafeIdx = safeIndex
                    switchLensPulse.snapTo(1f)
                    delay(140L)
                    switchLensPulse.animateTo(0f, tween(420))
                }
            }
            val restingOffsetDp by animateDpAsState(
                targetValue = segmentWidth * safeIndex,
                animationSpec = spring(dampingRatio = 0.70f, stiffness = 200f),
                label = "glass_pill_slide",
            )
            val restingOffsetPx = with(density) { restingOffsetDp.toPx() }

            val innerRadius = (height / 2) - 4.dp
            val indicatorShape = RoundedCornerShape(innerRadius.coerceAtLeast(10.dp))

            val unifiedGestureMod = Modifier.pointerInput(items.size, segmentWidthPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    tapBloomPos = down.position
                    tapBloomFadeJob?.cancel()
                    scope.launch { tapBloomAnim.snapTo(1f) }
                    var dragged = false
                    var lastIdx = (startX / segmentWidthPx).toInt().coerceIn(0, latestItems.lastIndex)

                    try {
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
                            tapBloomPos = change.position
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
                    } finally {
                        isDragging = false
                        tapBloomFadeJob?.cancel()
                        tapBloomFadeJob = scope.launch {
                            delay(120L)
                            tapBloomAnim.animateTo(0f, tween(340))
                        }
                    }
                }
            }

            // Solid frosted capsule pill drawn BEHIND labels so Light-mode text ALWAYS stays crisp!
            val restPillBrush = remember(isLight, elevated) {
                Brush.verticalGradient(
                    if (isLight) {
                        if (!elevated) listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.90f))
                        else listOf(Color.White.copy(alpha = 0.88f), Color.White.copy(alpha = 0.72f))
                    } else {
                        listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.09f))
                    },
                )
            }

            Box(Modifier.fillMaxSize().then(unifiedGestureMod)) {
                // Layer 1 (BEHIND labels): Resting pill backing so text contrast is 100% razor sharp!
                Box(
                    modifier = Modifier
                        .offset {
                            val xPx = if (isDragging) dragOffsetPx else restingOffsetPx
                            IntOffset(xPx.roundToInt(), 0)
                        }
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val lensAmount = if (isDragging) 1f else switchLensPulse.value
                            scaleX = 1f + 0.24f * lensAmount
                            scaleY = 1f + 0.22f * lensAmount
                            alpha = (1f - 0.82f * lensAmount).coerceIn(0.14f, 1f)
                        }
                        .shadow(
                            elevation = 4.dp,
                            shape = indicatorShape,
                            ambientColor = Color.Black.copy(alpha = if (isLight) 0.14f else 0.30f),
                            spotColor = Color.Black.copy(alpha = if (isLight) 0.20f else 0.38f),
                        )
                        .clip(indicatorShape)
                        .background(restPillBrush),
                )

                // Layer 2: Crisp icons & labels (never bleached by opaque pill fill!)
                Row(Modifier.fillMaxSize()) {
                    items.forEachIndexed { idx, item ->
                        val selected = if (isDragging) idx == activeDragIndex else idx == safeIndex
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    val lensAmount = if (isDragging) 1f else switchLensPulse.value
                                    val s = if (selected) 1f + 0.09f * lensAmount else 1f
                                    scaleX = s
                                    scaleY = s
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            content(item, selected)
                        }
                    }
                }

                // Layer 3: Localized touch-point radial press bloom (reads Animatable ONLY inside draw phase!)
                Box(
                    Modifier
                        .matchParentSize()
                        .drawWithContent {
                            val bFactor = tapBloomAnim.value
                            if (bFactor > 0.005f) {
                                val c = tapBloomPos?.let {
                                    Offset(it.x.coerceIn(0f, size.width), it.y.coerceIn(0f, size.height))
                                } ?: Offset(size.width * 0.5f, size.height * 0.5f)
                                drawRect(
                                    brush = Brush.radialGradient(
                                        colorStops = arrayOf(
                                            0.0f to Color.White.copy(alpha = (if (isLight) 0.36f else 0.44f) * bFactor),
                                            0.42f to colors.accent.copy(alpha = (if (isLight) 0.24f else 0.20f) * bFactor),
                                            1.0f to Color.Transparent,
                                        ),
                                        center = c,
                                        radius = (size.height * 1.35f).coerceAtLeast(1f),
                                    ),
                                )
                            }
                        },
                )

                // Layer 4 (UNCLIPPED rim + faint caustic ONLY): zero opaque wash over labels!
                Box(
                    modifier = Modifier
                        .offset {
                            val xPx = if (isDragging) dragOffsetPx else restingOffsetPx
                            IntOffset(xPx.roundToInt(), 0)
                        }
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val lensAmount = if (isDragging) 1f else switchLensPulse.value
                            scaleX = 1f + 0.24f * lensAmount
                            scaleY = 1f + 0.22f * lensAmount
                        }
                        .drawWithCache {
                            val outline = indicatorShape.createOutline(size, layoutDirection, this)
                            val strokeActive = Stroke(width = 2.2.dp.toPx())
                            val strokeRest = Stroke(width = 1.05.dp.toPx())
                            val fresnelActive = Brush.linearGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.White.copy(alpha = 0.98f),
                                    0.32f to colors.accent.copy(alpha = if (isLight) 0.38f else 0.28f),
                                    0.72f to colors.accent.copy(alpha = if (isLight) 0.26f else 0.20f),
                                    1.0f to Color.White.copy(alpha = 0.96f),
                                ),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            )
                            val fresnelRest = Brush.linearGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.White.copy(alpha = if (isLight) 0.98f else 0.56f),
                                    0.5f to (if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)),
                                    1.0f to Color.White.copy(alpha = if (isLight) 0.78f else 0.36f),
                                ),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            )
                            val glintBrush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.White.copy(alpha = 0.22f),
                                    0.28f to Color.Transparent,
                                    0.86f to Color.Transparent,
                                    1.0f to colors.accent.copy(alpha = 0.12f),
                                ),
                                startY = 0f,
                                endY = size.height,
                            )
                            onDrawWithContent {
                                val lensAmount = if (isDragging) 1f else switchLensPulse.value
                                if (lensAmount > 0.06f) {
                                    drawOutline(outline, glintBrush, alpha = lensAmount)
                                    drawOutline(outline, fresnelActive, style = strokeActive, alpha = lensAmount)
                                } else {
                                    drawOutline(outline, fresnelRest, style = strokeRest)
                                }
                            }
                        },
                )
            }
        }
    }
}
