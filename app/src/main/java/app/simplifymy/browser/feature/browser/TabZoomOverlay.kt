package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.simplifymy.browser.ui.theme.BrowserTheme

data class TabZoomRequest(
    val bitmap: Bitmap?,
    val cardRect: Rect,
    val expanding: Boolean,
    val targetRect: Rect? = null,
    val fallbackTitle: String = "",
    val surfaceColor: Color = Color(0xFF0E0E11),
    val holdBeforeFadeMs: Long = 0L,
    val id: Long = System.nanoTime(),
)

/**
 * Samsung Internet / Apple Safari 120fps shared-element morphing overlay.
 *
 * - Interpolates directly between the exact thumbnail `cardRect` and exact `pageView` `targetRect`.
 * - Dynamic `MorphClipShape` (`Outline.Rounded(RoundRect(...))`) ensures zero Compose relayout.
 * - Uniform `scale = maxOf(curW / targetW, curH / targetH)` + `ContentScale.FillWidth` anchored
 *   at `TopCenter` locks the webpage header to the exact same pixel when cross-fading into GeckoView.
 */
@Composable
fun TabZoomOverlay(
    request: TabZoomRequest,
    onProgressChanged: (Float) -> Unit = {},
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
            animationSpec = spring(dampingRatio = 0.90f, stiffness = 310f),
        ) {
            onProgressChanged(value.coerceIn(0f, 1f))
        }
        onProgressChanged(if (request.expanding) 1f else 0f)
        onFinished()
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.28f * progress.value.coerceIn(0f, 1f))),
    ) {
        val fullW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val fullH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val dst = request.targetRect?.takeIf { it.width > 10f && it.height > 10f }
            ?: Rect(0f, 0f, fullW, fullH)

        val p = progress.value.coerceIn(0f, 1f)
        val curLeft = lerp(request.cardRect.left, dst.left, p)
        val curTop = lerp(request.cardRect.top, dst.top, p)
        val curW = lerp(request.cardRect.width.coerceAtLeast(1f), dst.width, p)
        val curH = lerp(request.cardRect.height.coerceAtLeast(1f), dst.height, p)
        val cornerPx = with(density) { lerp(14f, 0f, p).dp.toPx() }
        val clipShape = MorphClipShape(
            left = curLeft,
            top = curTop,
            right = curLeft + curW,
            bottom = curTop + curH,
            radiusPx = cornerPx,
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    shape = clipShape
                    clip = true
                    alpha = if (request.expanding) {
                        if (p > 0.80f) ((1f - p) / 0.20f).coerceIn(0f, 1f) else 1f
                    } else {
                        if (p < 0.18f) (p / 0.18f).coerceIn(0f, 1f) else 1f
                    }
                    shadowElevation = with(density) { (16f * (1f - p)).dp.toPx() }
                }
                .background(request.surfaceColor),
            contentAlignment = Alignment.TopCenter,
        ) {
            val scale = maxOf(curW / fullW, curH / fullH).coerceIn(0.1f, 1f)
            val contentLayer = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = (curLeft + curW * 0.5f) - fullW * 0.5f
                translationY = (curTop + curH * 0.5f) - fullH * 0.5f
            }
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.FillWidth,
                    alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().then(contentLayer),
                )
            } else if (request.fallbackTitle.isNotBlank()) {
                Box(Modifier.fillMaxSize().then(contentLayer), contentAlignment = Alignment.Center) {
                    Text(
                        request.fallbackTitle,
                        style = BrowserTheme.type.title,
                        color = BrowserTheme.colors.textMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(32.dp),
                    )
                }
            }
        }
    }
}

private data class MorphClipShape(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val radiusPx: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(
            RoundRect(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            ),
        )
}
