package app.simplifymy.browser.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Motion
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States
import app.simplifymy.browser.ui.theme.enterTween
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = BrowserTheme.colors.text,
    enabled: Boolean = true,
    glass: Boolean = false,
) {
    val sizeDp = if (glass) 40.dp else Space.hitTarget
    val base = modifier
        .size(sizeDp)
        .alpha(if (enabled) 1f else States.DISABLED)
    Box(
        modifier = (if (glass) {
            base.liquidGlass(
                shape = CircleShape,
                elevated = true,
                surfaceAlpha = if (BrowserTheme.colors.isLight) 0.66f else 0.56f,
                useBackdropBlur = true,
                luminousSheen = true,
                allowTranslucentFallback = true,
            )
        } else {
            base.clip(CircleShape)
        }).tactilePress(enabled = enabled, scaleDown = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(Sizes.icon))
    }
}

/**
 * Apple iOS 26 Liquid Glass Pill Toggle Switch (modeled directly on WWDC25 `sheet_details.jpg`):
 * - Track: `54.dp × 30.dp` capsule (`#34C759` or accent tint when ON, smoked glass track when OFF).
 * - Thumb: Elongated horizontal capsule (`30.dp × 24.dp`) that stretches & transforms into a
 *   **crystal-clear magnifying Liquid Glass droplet** (`38.dp × 27.dp`, translucent interior +
 *   bright diagonal white Fresnel rim) while pressed or dragged horizontally!
 */
@Composable
fun Toggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val colors = BrowserTheme.colors
    val isLight = colors.isLight
    val latestChecked by rememberUpdatedState(checked)
    val latestOnChange by rememberUpdatedState(onCheckedChange)

    val trackWidthDp = 54.dp
    val trackHeightDp = 30.dp
    val thumbRestW = 30.dp
    val thumbDragW = 38.dp
    val thumbRestH = 24.dp
    val thumbDragH = 27.dp
    val padDp = 3.dp

    var pressing by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }
    val dropletPulse = remember { Animatable(0f) }
    var prevChecked by remember { mutableStateOf(checked) }
    LaunchedEffect(checked) {
        if (checked != prevChecked) {
            prevChecked = checked
            dropletPulse.snapTo(1f)
            dropletPulse.animateTo(0f, tween(320))
        }
    }

    val effectiveChecked = if (dragging) dragFraction >= 0.5f else checked
    val trackColor by animateColorAsState(
        targetValue = if (effectiveChecked) {
            if (isLight) Color(0xFF34C759) else Color(0xFF30D158)
        } else {
            if (isLight) Color(0xFFD6D8DE) else Color(0xFF2D303A)
        },
        animationSpec = enterTween(Motion.STATE),
        label = "toggle_track",
    )

    val dropletActive = pressing || dragging || dropletPulse.value > 0.08f
    val targetW = if (dropletActive) thumbDragW else thumbRestW
    val targetH = if (dropletActive) 28.dp else thumbRestH
    val thumbW by animateDpAsState(targetW, spring(dampingRatio = 0.58f, stiffness = 460f), label = "thumb_w")
    val thumbH by animateDpAsState(targetH, spring(dampingRatio = 0.58f, stiffness = 460f), label = "thumb_h")
    val glassAlpha by animateFloatAsState(
        targetValue = if (dropletActive) 0.18f else 0.88f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 440f),
        label = "thumb_glass",
    )

    val maxTravelPx = with(density) { (trackWidthDp - thumbW - padDp * 2).toPx() }.coerceAtLeast(1f)
    val restFraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.66f, stiffness = 500f),
        label = "toggle_frac",
    )
    val activeFraction = if (dragging) dragFraction else restFraction

    val trackWidthPx = with(density) { trackWidthDp.toPx() }.coerceAtLeast(1f)
    val dragSlopPx = with(density) { 4.dp.toPx() }

    Box(
        modifier = modifier
            .size(width = trackWidthDp, height = trackHeightDp)
            .clip(CircleShape)
            .background(trackColor)
            .drawWithCache {
                val outline = CircleShape.createOutline(size, layoutDirection, this)
                val stroke = Stroke(width = 0.7.dp.toPx())
                val rim = Brush.linearGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = if (isLight) 0.08f else 0.30f),
                        Color.White.copy(alpha = if (isLight) 0.25f else 0.14f),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                )
                onDrawWithContent {
                    drawContent()
                    drawOutline(outline, rim, style = stroke)
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    pressing = true
                    var didDrag = false
                    var lastMidState = latestChecked
                    dragFraction = if (latestChecked) 1f else 0f

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null) break
                            if (!change.pressed) {
                                if (didDrag) {
                                    val next = dragFraction >= 0.5f
                                    if (next != latestChecked) {
                                        Haptics.toggle(context, next)
                                        latestOnChange(next)
                                    }
                                } else {
                                    val next = !latestChecked
                                    Haptics.toggle(context, next)
                                    latestOnChange(next)
                                }
                                break
                            }
                            val dx = change.position.x - startX
                            if (!didDrag && abs(dx) > dragSlopPx) {
                                didDrag = true
                                dragging = true
                            }
                            if (didDrag) {
                                change.consume()
                                val f = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                                dragFraction = f
                                val nowMid = f >= 0.5f
                                if (nowMid != lastMidState) {
                                    lastMidState = nowMid
                                    Haptics.scrubDetent(context)
                                }
                            }
                        }
                    } finally {
                        dragging = false
                        pressing = false
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val xOffsetPx = with(density) { padDp.toPx() } + activeFraction * maxTravelPx
        val isDroplet = dropletActive

        Box(
            modifier = Modifier
                .offset { IntOffset(xOffsetPx.roundToInt(), 0) }
                .size(width = thumbW, height = thumbH)
                .shadow(
                    elevation = if (isDroplet) 10.dp else 4.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = if (isDroplet) 0.30f else 0.22f),
                    spotColor = Color.Black.copy(alpha = if (isDroplet) 0.38f else 0.28f),
                )
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        if (isDroplet) {
                            listOf(
                                Color.White.copy(alpha = glassAlpha + 0.12f),
                                Color.White.copy(alpha = 0.04f),
                                Color.White.copy(alpha = glassAlpha + 0.06f),
                            )
                        } else {
                            listOf(
                                Color.White.copy(alpha = glassAlpha),
                                Color.White.copy(alpha = (glassAlpha - 0.10f).coerceAtLeast(0.68f)),
                            )
                        },
                    ),
                )
                .drawWithCache {
                    val outline = CircleShape.createOutline(size, layoutDirection, this)
                    val stroke = Stroke(width = (if (isDroplet) 1.6.dp else 0.95.dp).toPx())
                    val fresnel = Brush.linearGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 1.0f),
                            0.38f to Color.White.copy(alpha = if (isDroplet) 0.30f else 0.42f),
                            0.72f to Color.White.copy(alpha = if (isDroplet) 0.22f else 0.24f),
                            1.0f to Color.White.copy(alpha = if (isDroplet) 0.94f else 0.78f),
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                    val innerGlint = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = if (isDroplet) 0.55f else 0.36f),
                            0.36f to Color.Transparent,
                        ),
                        startY = 0f,
                        endY = size.height,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawOutline(outline, innerGlint)
                        drawOutline(outline, fresnel, style = stroke)
                    }
                },
        )
    }
}

@Composable
fun TextButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val useProminent = primary || destructive
    val tint = when {
        destructive -> colors.danger
        primary -> colors.accent
        else -> null
    }
    val textColor = when {
        destructive -> Color.White
        primary -> colors.onAccent
        else -> colors.text
    }
    Box(
        modifier = modifier
            .sizeIn(minHeight = Sizes.button)
            .alpha(if (enabled) 1f else States.DISABLED)
            .liquidGlass(
                shape = CircleShape,
                elevated = false,
                accentTint = tint,
                surfaceAlpha = if (BrowserTheme.colors.isLight) 0.78f else 0.68f,
                variant = if (useProminent) GlassVariant.Prominent else GlassVariant.Regular,
                useBackdropBlur = false,
                allowTranslucentFallback = true,
            )
            .tactilePress(enabled = enabled, scaleDown = 0.94f, hapticOnClick = false) {
                Haptics.click(context)
                onClick()
            }
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = BrowserTheme.type.label.copy(fontWeight = if (useProminent) FontWeight.SemiBold else FontWeight.Medium),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ScreenHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Space.toolbarInset, vertical = Space.base),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(BrowserIcons.Back, stringResource(R.string.action_back), onBack, glass = true)
        Text(
            title,
            style = BrowserTheme.type.title.copy(fontWeight = FontWeight.SemiBold),
            color = BrowserTheme.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        actions()
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = BrowserTheme.type.section,
        color = BrowserTheme.colors.textMuted,
        modifier = modifier.padding(start = Space.screen, end = Space.screen, top = Space.section, bottom = Space.base),
    )
}

@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    leading: @Composable () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Space.settingsRow)
            .then(
                if (onClick != null) {
                    Modifier.tactilePress(scaleDown = 0.985f, cue = FeedbackCue.SOFT_TICK, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(start = Space.screen, end = Space.base),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.toolbarInset),
    ) {
        leading()
        Column(Modifier.weight(1f).padding(vertical = Space.base)) {
            Text(title, style = BrowserTheme.type.body, color = BrowserTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = BrowserTheme.type.meta, color = BrowserTheme.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

@Composable
fun EmptyState(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
) {
    val colors = BrowserTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Space.screen, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .liquidGlass(shape = CircleShape, elevated = false, accentTint = colors.accent, surfaceAlpha = 0.14f, useBackdropBlur = false),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(26.dp))
            }
        }
        Text(
            text,
            style = BrowserTheme.type.body.copy(fontWeight = FontWeight.Medium),
            color = colors.textMuted,
            textAlign = TextAlign.Center,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = BrowserTheme.type.meta,
                color = colors.textFaint,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun <T> SegmentedPicker(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> String,
) {
    val colors = BrowserTheme.colors
    val selectedIdx = options.indexOf(selected).coerceAtLeast(0)
    LiquidGlassSegmentedBar(
        items = options,
        selectedIndex = selectedIdx,
        onSelect = { _, option -> onSelect(option) },
        modifier = modifier,
        height = 40.dp,
        pillShape = CircleShape,
        useBackdropBlur = false,
    ) { option, on ->
        Text(
            label(option),
            style = BrowserTheme.type.label.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
            color = if (on) colors.text else colors.textMuted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

@Composable
fun Screen(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Sibling Layer 0 touch-through barrier sits BEHIND content so empty overlay areas
    // never bleed touches to GeckoView, while NEVER intercepting child taps/scrolls.
    Box(modifier.background(BrowserTheme.colors.background)) {
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
        )
        Column(Modifier.fillMaxSize(), content = content)
    }
}

@Preview
@Composable
private fun ControlsPreview() {
    BrowserTheme {
        Screen {
            ScreenHeader("Extensions", onBack = {})
            SectionHeader("Installed")
            ListRow("uBlock Origin", subtitle = "1.62.0", trailing = { Toggle(true, {}) })
            Row(Modifier.padding(Space.screen), horizontalArrangement = Arrangement.spacedBy(Space.base)) {
                TextButton("Cancel", {})
                TextButton("Add", {}, primary = true)
            }
            SegmentedPicker(listOf("Tabs", "Private"), "Tabs", {}, Modifier.padding(Space.screen)) { it }
        }
    }
}

@Composable
fun InputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    onSubmit: (() -> Unit)? = null,
) {
    val colors = BrowserTheme.colors
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) colors.accent.copy(alpha = 0.72f) else colors.hairline.copy(alpha = 0.55f),
        animationSpec = enterTween(Motion.STATE),
        label = "input_border",
    )
    Row(
        modifier = modifier
            .heightIn(min = Sizes.dropdown)
            .clip(RoundedCornerShape(16.dp))
            .background(if (colors.isLight) Color.White.copy(alpha = 0.88f) else colors.surface)
            .border(if (focused) 1.3.dp else 0.75.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = if (value.isNotEmpty()) 6.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = BrowserTheme.type.body.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = if (onSubmit != null) ImeAction.Search else ImeAction.Default,
            ),
            keyboardActions = KeyboardActions(onSearch = { onSubmit?.invoke() }),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 10.dp)
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = BrowserTheme.type.body, color = colors.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .tactilePress(scaleDown = 0.85f) { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.textFaint.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(BrowserIcons.Close, contentDescription = null, tint = colors.text, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}
