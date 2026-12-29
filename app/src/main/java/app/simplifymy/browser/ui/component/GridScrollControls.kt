package app.simplifymy.browser.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Right-side tactile spring-animated draggable scrollbar with floating Liquid Glass index bubble
 * (`X / Y`) + haptic/SFX detents while scrubbing + compact floating Jump Top / Bottom pill.
 */
@Composable
fun GridScrollbarAndJumpOverlay(
    gridState: LazyGridState,
    itemCount: Int,
    bottomClearance: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val canScroll by remember(gridState) {
        derivedStateOf { gridState.canScrollForward || gridState.canScrollBackward }
    }
    if (itemCount <= 0 || !canScroll) return

    val colors = BrowserTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var isDragging by remember { mutableStateOf(false) }
    var lastScrubbedItem by remember { mutableIntStateOf(-1) }
    val latestItemCount by rememberUpdatedState(itemCount)

    val thumbAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.96f else if (gridState.isScrollInProgress) 0.72f else 0.34f,
        animationSpec = tween(durationMillis = if (isDragging || gridState.isScrollInProgress) 100 else 320),
        label = "scrollbar_alpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 4.dp,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 450f),
        label = "scrollbar_width",
    )

    val scrollFraction by remember(gridState, itemCount) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val visibleCount = info.visibleItemsInfo.size.coerceAtLeast(1)
            val maxFirst = (itemCount - visibleCount).coerceAtLeast(1)
            (gridState.firstVisibleItemIndex.toFloat() / maxFirst.toFloat()).coerceIn(0f, 1f)
        }
    }

    val thumbHeightFraction by remember(gridState, itemCount) {
        derivedStateOf {
            val visibleCount = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
            (visibleCount.toFloat() / itemCount.toFloat()).coerceIn(0.09f, 0.50f)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Right-edge spring-animated draggable scrollbar + floating position bubble
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(120.dp)
                .padding(top = 8.dp, bottom = bottomClearance + 92.dp),
        ) {
            val trackHeightPx = with(density) { maxHeight.toPx() }
            val thumbHeightPx = (trackHeightPx * thumbHeightFraction).coerceAtLeast(with(density) { 36.dp.toPx() })
            val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
            val offsetY = (maxOffsetPx * scrollFraction).roundToInt()

            // Floating Liquid Glass index bubble shown smoothly while grabbing/scrubbing
            AnimatedVisibility(
                visible = isDragging,
                enter = fadeIn(tween(110)) + scaleIn(spring(0.72f, 520f), initialScale = 0.75f),
                exit = fadeOut(tween(150)) + scaleOut(tween(130), targetScale = 0.80f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 22.dp)
                    .offset {
                        val bubbleH = with(density) { 28.dp.roundToPx() }
                        val y = (offsetY + (thumbHeightPx / 2f).roundToInt() - bubbleH / 2)
                            .coerceIn(0, (trackHeightPx.roundToInt() - bubbleH).coerceAtLeast(0))
                        IntOffset(0, y)
                    },
            ) {
                Box(
                    modifier = Modifier
                        .liquidGlass(shape = Radius.pill, elevated = true, surfaceAlpha = 0.88f)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    val curIdx = (gridState.firstVisibleItemIndex + 1).coerceIn(1, itemCount)
                    Text(
                        "$curIdx / $itemCount",
                        style = BrowserTheme.type.meta,
                        color = colors.text,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // Touch strip strictly on right 26dp so card taps remain 100% unobstructed
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .width(26.dp)
                    .pointerInput(gridState) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDragging = true
                                lastScrubbedItem = gridState.firstVisibleItemIndex
                                Haptics.click(context)
                            },
                            onDragEnd = {
                                isDragging = false
                                lastScrubbedItem = -1
                            },
                            onDragCancel = {
                                isDragging = false
                                lastScrubbedItem = -1
                            },
                            onVerticalDrag = { change, _ ->
                                change.consume()
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val frac = (change.position.y / h).coerceIn(0f, 1f)
                                val exactPos = frac * (latestItemCount - 1).coerceAtLeast(0)
                                val target = floor(exactPos).toInt().coerceIn(0, (latestItemCount - 1).coerceAtLeast(0))
                                val avgItemH = gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.height ?: 240
                                val subOffsetPx = ((exactPos - target) * avgItemH).roundToInt().coerceAtLeast(0)
                                if (target != lastScrubbedItem) {
                                    lastScrubbedItem = target
                                    Haptics.scrubDetent(context)
                                }
                                scope.launch {
                                    gridState.scrollToItem(target, subOffsetPx)
                                }
                            },
                        )
                    },
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 3.dp)
                        .offset { IntOffset(0, offsetY) }
                        .width(thumbWidth)
                        .height(with(density) { thumbHeightPx.toDp() })
                        .alpha(thumbAlpha)
                        .clip(Radius.pill)
                        .background(if (isDragging) colors.accent else colors.textMuted),
                )
            }
        }

        // Compact Liquid Glass Jump Top / Bottom pill
        val canUp = gridState.canScrollBackward
        val canDown = gridState.canScrollForward
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = bottomClearance)
                .liquidGlass(shape = Radius.pill, elevated = true, surfaceAlpha = 0.78f)
                .padding(vertical = 3.dp, horizontal = 3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .tactilePress(enabled = canUp, scaleDown = 0.84f) {
                        scope.launch {
                            if (gridState.firstVisibleItemIndex > 35) {
                                gridState.scrollToItem(0)
                            } else {
                                gridState.animateScrollToItem(0)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    BrowserIcons.ArrowUp,
                    contentDescription = "Jump to top",
                    tint = if (canUp) colors.text else colors.textFaint.copy(alpha = 0.45f),
                    modifier = Modifier.size(16.dp),
                )
            }
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(1.dp)
                    .background(colors.hairline.copy(alpha = 0.55f)),
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .tactilePress(enabled = canDown, scaleDown = 0.84f) {
                        val target = (itemCount - 1).coerceAtLeast(0)
                        scope.launch {
                            if (abs(target - gridState.firstVisibleItemIndex) > 35) {
                                gridState.scrollToItem(target)
                            } else {
                                gridState.animateScrollToItem(target)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    BrowserIcons.ArrowDown,
                    contentDescription = "Jump to bottom",
                    tint = if (canDown) colors.text else colors.textFaint.copy(alpha = 0.45f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Smooth spring-animated draggable vertical scrollbar for ScrollState screens (e.g. Settings). */
@Composable
fun VerticalScrollbarOverlay(
    scrollState: ScrollState,
    bottomClearance: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val maxVal = scrollState.maxValue
    if (maxVal <= 0) return

    val colors = BrowserTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var isDragging by remember { mutableStateOf(false) }
    var lastStep by remember { mutableIntStateOf(-1) }

    val thumbAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.96f else if (scrollState.isScrollInProgress) 0.72f else 0.30f,
        animationSpec = tween(durationMillis = if (isDragging || scrollState.isScrollInProgress) 100 else 320),
        label = "vscroll_alpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 4.dp,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 450f),
        label = "vscroll_width",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(24.dp)
            .padding(top = 8.dp, bottom = bottomClearance)
            .pointerInput(scrollState, maxVal) {
                detectVerticalDragGestures(
                    onDragStart = {
                        isDragging = true
                        lastStep = scrollState.value / 140
                        Haptics.click(context)
                    },
                    onDragEnd = { isDragging = false; lastStep = -1 },
                    onDragCancel = { isDragging = false; lastStep = -1 },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val frac = (change.position.y / h).coerceIn(0f, 1f)
                        val targetPx = (frac * scrollState.maxValue).roundToInt()
                        val step = targetPx / 140
                        if (step != lastStep) {
                            lastStep = step
                            Haptics.scrubDetent(context)
                        }
                        scope.launch { scrollState.scrollTo(targetPx) }
                    },
                )
            },
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }
        val viewportFrac = (trackHeightPx / (trackHeightPx + maxVal.toFloat())).coerceIn(0.10f, 0.55f)
        val thumbHeightPx = (trackHeightPx * viewportFrac).coerceAtLeast(with(density) { 36.dp.toPx() })
        val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
        val frac = (scrollState.value.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
        val offsetY = (maxOffsetPx * frac).roundToInt()

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 3.dp)
                .offset { IntOffset(0, offsetY) }
                .width(thumbWidth)
                .height(with(density) { thumbHeightPx.toDp() })
                .alpha(thumbAlpha)
                .clip(Radius.pill)
                .background(if (isDragging) colors.accent else colors.textMuted),
        )
    }
}
