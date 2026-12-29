package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.simplifymy.browser.ui.theme.BrowserTheme
import kotlin.math.roundToInt

data class TabZoomRequest(
    val bitmap: Bitmap?,
    val cardRect: Rect,
    val expanding: Boolean,
    val fallbackTitle: String = "",
    val surfaceColor: Color = Color(0xFF1C1C1F),
    val id: Long = System.nanoTime(),
)

/**
 * Samsung Internet / Safari style 120fps card <-> fullscreen morphing overlay.
 * Works symmetrically for BOTH opening (card -> fullscreen) and closing (fullscreen -> card),
 * even when a tab has no cached bitmap yet.
 */
@Composable
fun TabZoomOverlay(
    request: TabZoomRequest,
    onFinished: () -> Unit,
) {
    val progress = remember(request.id) { Animatable(if (request.expanding) 0f else 1f) }
    val imageBitmap = remember(request.bitmap) {
        request.bitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val density = LocalDensity.current

    LaunchedEffect(request.id) {
        progress.animateTo(
            targetValue = if (request.expanding) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = 340f),
        )
        onFinished()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val fullH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val p = progress.value.coerceIn(0f, 1f)

        val curLeft = lerp(request.cardRect.left, 0f, p)
        val curTop = lerp(request.cardRect.top, 0f, p)
        val curW = lerp(request.cardRect.width.coerceAtLeast(1f), fullW, p)
        val curH = lerp(request.cardRect.height.coerceAtLeast(1f), fullH, p)
        val cornerDp = lerp(16f, 0f, p).dp
        val fadeAlpha = if (request.expanding) {
            if (p > 0.86f) ((1f - p) / 0.14f).coerceIn(0f, 1f) else 1f
        } else {
            if (p < 0.14f) (p / 0.14f).coerceIn(0f, 1f) else 1f
        }

        val wDp = with(density) { curW.toDp() }
        val hDp = with(density) { curH.toDp() }
        val shape = RoundedCornerShape(cornerDp)

        Box(
            modifier = Modifier
                .offset { IntOffset(curLeft.roundToInt(), curTop.roundToInt()) }
                .size(width = wDp, height = hDp)
                .graphicsLayer { alpha = fadeAlpha }
                .shadow(elevation = (12f * (1f - p)).dp, shape = shape)
                .clip(shape)
                .background(request.surfaceColor),
            contentAlignment = Alignment.Center,
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (request.fallbackTitle.isNotBlank()) {
                Text(
                    request.fallbackTitle,
                    style = BrowserTheme.type.label,
                    color = BrowserTheme.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}
