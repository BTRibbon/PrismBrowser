package app.simplifymy.browser.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import kotlin.math.roundToInt

/**
 * Right-side thin draggable scrollbar + compact floating Jump Top / Bottom pill for LazyVerticalGrid.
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
    val latestItemCount by rememberUpdatedState(itemCount)

    val thumbAlpha by animateFloatAsState(
        targetValue = if (isDragging || gridState.isScrollInProgress) 0.72f else 0.30f,
        animationSpec = tween(durationMillis = if (isDragging || gridState.isScrollInProgress) 100 else 320),
        label = "scrollbar_alpha",
    )

    val scrollFraction by remember(gridState, itemCount) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val visibleCount = info.visibleItemsInfo.size.coerceAtLeast(1)
            val maxFirst = (itemCount - visibleCount).coerceAtLeast(1)
            val progress = gridState.firstVisibleItemIndex.toFloat() / maxFirst.toFloat()
            progress.coerceIn(0f, 1f)
        }
    }

    val thumbHeightFraction by remember(gridState, itemCount) {
        derivedStateOf {
            val visibleCount = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
            (visibleCount.toFloat() / itemCount.toFloat()).coerceIn(0.08f, 0.55f)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Right-edge subtle draggable scrollbar
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(22.dp)
                .padding(top = 8.dp, bottom = bottomClearance + 88.dp)
                .pointerInput(gridState) {
                    detectVerticalDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val frac = (change.position.y / h).coerceIn(0f, 1f)
                            val target = (frac * (latestItemCount - 1).coerceAtLeast(0)).roundToInt()
                            scope.launch {
                                gridState.scrollToItem(target)
                            }
                        },
                    )
                },
        ) {
            val trackHeightPx = with(density) { maxHeight.toPx() }
            val thumbHeightPx = (trackHeightPx * thumbHeightFraction).coerceAtLeast(with(density) { 28.dp.toPx() })
            val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
            val offsetY = (maxOffsetPx * scrollFraction).roundToInt()

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 3.dp)
                    .offset { IntOffset(0, offsetY) }
                    .width(if (isDragging) 5.dp else 3.5.dp)
                    .height(with(density) { thumbHeightPx.toDp() })
                    .alpha(thumbAlpha)
                    .clip(Radius.pill)
                    .background(if (isDragging) colors.accent else colors.textMuted),
            )
        }

        // Compact frosted Jump Top / Bottom pill
        val canUp = gridState.canScrollBackward
        val canDown = gridState.canScrollForward
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = bottomClearance)
                .clip(Radius.pill)
                .background(colors.surfaceAlt.copy(alpha = 0.92f))
                .border(1.dp, colors.hairline.copy(alpha = 0.9f), Radius.pill)
                .padding(vertical = 3.dp, horizontal = 3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canUp) {
                        Haptics.tick(context)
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
                    .background(colors.hairline.copy(alpha = 0.7f)),
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canDown) {
                        Haptics.tick(context)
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
