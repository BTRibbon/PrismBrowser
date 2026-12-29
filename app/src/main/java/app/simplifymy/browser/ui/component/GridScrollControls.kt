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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import app.simplifymy.browser.core.tabgroups.ScrollbarMath
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 120fps right-side draggable scrollbar with row-aligned math, single conflated scroll collector
 * (zero coroutine spam), 1:1 finger-locked thumb while dragging, floating Liquid Glass index
 * bubble (`X / Y`), row-crossing haptic detents, and compact Jump Top / Bottom pill.
 */
@Composable
fun GridScrollbarAndJumpOverlay(
    gridState: LazyGridState,
    itemCount: Int,
    columns: Int,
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

    val safeCols = columns.coerceAtLeast(1)
    var cachedRowStridePx by remember { mutableIntStateOf(with(density) { 180.dp.roundToPx() }) }
    val latestItemCount by rememberUpdatedState(itemCount)
    val latestCols by rememberUpdatedState(safeCols)

    // Keep rowStridePx updated stably from actual layout info without oscillating on empty frames.
    val liveRowStridePx by remember(gridState) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val h = info.visibleItemsInfo.firstOrNull()?.size?.height ?: 0
            if (h > 0) h + info.mainAxisItemSpacing else 0
        }
    }
    if (liveRowStridePx > 0 && abs(liveRowStridePx - cachedRowStridePx) > 2) {
        cachedRowStridePx = liveRowStridePx
    }
    val latestRowStridePx by rememberUpdatedState(cachedRowStridePx)

    val viewportHeightPx by remember(gridState) {
        derivedStateOf {
            val info = gridState.layoutInfo
            (info.viewportEndOffset - info.viewportStartOffset - info.beforeContentPadding - info.afterContentPadding)
                .coerceAtLeast(1)
        }
    }
    val latestViewportHeightPx by rememberUpdatedState(viewportHeightPx)

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var dragDisplayIndex by remember { mutableIntStateOf(1) }
    var lastDetentBucket by remember { mutableIntStateOf(-1) }
    val scrubFlow = remember(gridState) { MutableStateFlow<Float?>(null) }

    // Single conflated collector prevents 60-120 competing scrollToItem coroutines per second.
    LaunchedEffect(gridState) {
        scrubFlow
            .filterNotNull()
            .collectLatest { frac ->
                val target = ScrollbarMath.targetFromFraction(
                    fraction = frac,
                    itemCount = latestItemCount,
                    columns = latestCols,
                    rowStridePx = latestRowStridePx,
                    viewportHeightPx = latestViewportHeightPx,
                )
                gridState.scrollToItem(target.itemIndex, target.subOffsetPx)
            }
    }

    val gridFraction by remember(gridState, itemCount, safeCols) {
        derivedStateOf {
            ScrollbarMath.fractionFromGrid(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                columns = safeCols,
                itemCount = itemCount,
                rowStridePx = cachedRowStridePx,
                viewportHeightPx = viewportHeightPx,
            )
        }
    }

    val thumbHeightFraction by remember(gridState, itemCount, safeCols) {
        derivedStateOf {
            val metrics = ScrollbarMath.computeGridMetrics(
                itemCount = itemCount,
                columns = safeCols,
                rowStridePx = cachedRowStridePx,
                viewportHeightPx = viewportHeightPx,
            )
            if (metrics.totalContentPx <= 0) 0.25f
            else (viewportHeightPx.toFloat() / metrics.totalContentPx.toFloat()).coerceIn(0.08f, 0.48f)
        }
    }

    val displayFraction = if (isDragging) dragFraction else gridFraction
    val latestDisplayFraction by rememberUpdatedState(displayFraction)

    val thumbAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.98f else if (gridState.isScrollInProgress) 0.78f else 0.36f,
        animationSpec = tween(durationMillis = if (isDragging || gridState.isScrollInProgress) 90 else 320),
        label = "scrollbar_alpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 4.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
        label = "scrollbar_width",
    )

    Box(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(128.dp)
                .padding(top = 8.dp, bottom = bottomClearance + 92.dp),
        ) {
            val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            val thumbHeightPx = (trackHeightPx * thumbHeightFraction).coerceAtLeast(with(density) { 40.dp.toPx() })
            val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
            val offsetY = (maxOffsetPx * displayFraction).roundToInt()

            val latestThumbHeightPx by rememberUpdatedState(thumbHeightPx)
            val latestMaxOffsetPx by rememberUpdatedState(maxOffsetPx)

            // Floating Liquid Glass index bubble locked 1:1 to thumb center while scrubbing
            AnimatedVisibility(
                visible = isDragging,
                enter = fadeIn(tween(90)) + scaleIn(spring(0.72f, 540f), initialScale = 0.78f),
                exit = fadeOut(tween(150)) + scaleOut(tween(130), targetScale = 0.82f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 26.dp)
                    .offset {
                        val bubbleH = with(density) { 30.dp.roundToPx() }
                        val y = (offsetY + (thumbHeightPx / 2f).roundToInt() - bubbleH / 2)
                            .coerceIn(0, (trackHeightPx.roundToInt() - bubbleH).coerceAtLeast(0))
                        IntOffset(0, y)
                    },
            ) {
                Box(
                    modifier = Modifier
                        .liquidGlass(shape = Radius.pill, elevated = true, surfaceAlpha = 0.88f)
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                ) {
                    Text(
                        "$dragDisplayIndex / $itemCount",
                        style = BrowserTheme.type.meta,
                        color = colors.text,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // Right-edge 30dp zero-slop gesture track (card taps left of it stay 100% unobstructed)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .width(30.dp)
                    .pointerInput(gridState) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()

                            val curThumbH = latestThumbHeightPx
                            val curMaxOff = latestMaxOffsetPx
                            val curThumbTop = latestDisplayFraction * curMaxOff
                            val grabOffset = if (down.position.y in curThumbTop..(curThumbTop + curThumbH)) {
                                down.position.y - curThumbTop
                            } else {
                                curThumbH * 0.5f
                            }

                            fun applyFingerY(pointerY: Float, fireHaptic: Boolean) {
                                val nextFrac = ((pointerY - grabOffset) / curMaxOff).coerceIn(0f, 1f)
                                dragFraction = nextFrac
                                val metrics = ScrollbarMath.computeGridMetrics(
                                    itemCount = latestItemCount,
                                    columns = latestCols,
                                    rowStridePx = latestRowStridePx,
                                    viewportHeightPx = latestViewportHeightPx,
                                )
                                val target = ScrollbarMath.targetFromFraction(
                                    fraction = nextFrac,
                                    itemCount = latestItemCount,
                                    columns = latestCols,
                                    rowStridePx = latestRowStridePx,
                                    viewportHeightPx = latestViewportHeightPx,
                                )
                                dragDisplayIndex = target.displayItemNumber
                                val stride = ScrollbarMath.detentRowStride(metrics.totalRows)
                                val bucket = target.rowIndex / stride
                                if (fireHaptic && bucket != lastDetentBucket) {
                                    lastDetentBucket = bucket
                                    Haptics.scrubDetent(context)
                                } else if (!fireHaptic) {
                                    lastDetentBucket = bucket
                                }
                                scrubFlow.value = nextFrac
                            }

                            isDragging = true
                            Haptics.click(context)
                            applyFingerY(down.position.y, fireHaptic = false)

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                if (change == null || !change.pressed) break
                                change.consume()
                                applyFingerY(change.position.y, fireHaptic = true)
                            }

                            isDragging = false
                            lastDetentBucket = -1
                            scrubFlow.value = null
                        }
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

/**
 * 120fps spring-animated draggable vertical scrollbar for ScrollState screens (e.g. Settings)
 * with zero-slop finger tracking, single conflated scroll collector, and floating % bubble.
 */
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
    val density = LocalDensity.current
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var lastStep by remember { mutableIntStateOf(-1) }
    val scrubFlow = remember(scrollState) { MutableStateFlow<Float?>(null) }

    LaunchedEffect(scrollState) {
        scrubFlow
            .filterNotNull()
            .collectLatest { frac ->
                val targetPx = (frac.coerceIn(0f, 1f) * scrollState.maxValue).roundToInt()
                scrollState.scrollTo(targetPx)
            }
    }

    val scrollFraction = (scrollState.value.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
    val displayFraction = if (isDragging) dragFraction else scrollFraction
    val latestDisplayFraction by rememberUpdatedState(displayFraction)

    val thumbAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.98f else if (scrollState.isScrollInProgress) 0.78f else 0.32f,
        animationSpec = tween(durationMillis = if (isDragging || scrollState.isScrollInProgress) 90 else 320),
        label = "vscroll_alpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 4.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
        label = "vscroll_width",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(92.dp)
            .padding(top = 8.dp, bottom = bottomClearance),
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val viewportFrac = (trackHeightPx / (trackHeightPx + maxVal.toFloat())).coerceIn(0.10f, 0.55f)
        val thumbHeightPx = (trackHeightPx * viewportFrac).coerceAtLeast(with(density) { 40.dp.toPx() })
        val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val offsetY = (maxOffsetPx * displayFraction).roundToInt()
        val latestThumbHeightPx by rememberUpdatedState(thumbHeightPx)
        val latestMaxOffsetPx by rememberUpdatedState(maxOffsetPx)

        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(tween(90)) + scaleIn(spring(0.72f, 540f), initialScale = 0.78f),
            exit = fadeOut(tween(150)) + scaleOut(tween(130), targetScale = 0.82f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 24.dp)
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
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    "${(displayFraction * 100f).roundToInt()}%",
                    style = BrowserTheme.type.meta,
                    color = colors.text,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(28.dp)
                .pointerInput(scrollState) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val curThumbH = latestThumbHeightPx
                        val curMaxOff = latestMaxOffsetPx
                        val curThumbTop = latestDisplayFraction * curMaxOff
                        val grabOffset = if (down.position.y in curThumbTop..(curThumbTop + curThumbH)) {
                            down.position.y - curThumbTop
                        } else {
                            curThumbH * 0.5f
                        }

                        fun applyFingerY(pointerY: Float, fireHaptic: Boolean) {
                            val nextFrac = ((pointerY - grabOffset) / curMaxOff).coerceIn(0f, 1f)
                            dragFraction = nextFrac
                            val step = (nextFrac * 20f).toInt()
                            if (fireHaptic && step != lastStep) {
                                lastStep = step
                                Haptics.scrubDetent(context)
                            } else if (!fireHaptic) {
                                lastStep = step
                            }
                            scrubFlow.value = nextFrac
                        }

                        isDragging = true
                        Haptics.click(context)
                        applyFingerY(down.position.y, fireHaptic = false)

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) break
                            change.consume()
                            applyFingerY(change.position.y, fireHaptic = true)
                        }

                        isDragging = false
                        lastStep = -1
                        scrubFlow.value = null
                    }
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
}
