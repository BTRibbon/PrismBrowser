package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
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
    val morphKey: String? = null,
    val cardCornerDp: Float = 14f,
    val resolveCardRect: () -> Rect = { cardRect },
    val fallbackTitle: String = "",
    val surfaceColor: Color = Color(0xFF0E0E11),
    val id: Long = System.nanoTime(),
)

/**
 * Samsung One UI / Apple Safari 120fps shared-element card <-> fullscreen morph overlay.
 *
 * - Waits 1 frame on OUT morph when resolving a live slot rect so cold-launch exits always
 *   shrink precisely into their real grid card slot.
 * - Dynamic `MorphClipShape` (`Outline.Rounded(RoundRect(...))`) avoids Compose relayout.
 * - `ContentScale.FillWidth` anchored at `TopCenter` locks webpage headers pixel-for-pixel
 *   to live GeckoView at handoff.
 */
@Composable
fun TabZoomOverlay(
    request: TabZoomRequest,
    onProgressChanged: (Float) -> Unit = {},
    onFinished: () -> Unit,
) {
    val progress = remember(request.id) { Animatable(if (request.expanding) 0f else 1f) }
    var activeCardRect by remember(request.id) { mutableStateOf(request.cardRect) }
    val imageBitmap = remember(request.bitmap) {
        request.bitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val density = LocalDensity.current

    LaunchedEffect(request.id) {
        if (!request.expanding) {
            // Give the newly mounted switcher grid 1-2 frames to lay out & report its real card rect.
            repeat(2) {
                withFrameNanos {}
                val updated = request.resolveCardRect()
                if (updated.width > 10f && updated.height > 10f) {
                    activeCardRect = updated
                }
            }
        } else {
            val updated = request.resolveCardRect()
            if (updated.width > 10f && updated.height > 10f) {
                activeCardRect = updated
            }
        }
        progress.animateTo(
            targetValue = if (request.expanding) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f),
        ) {
            val clamped = value.coerceIn(0f, 1f)
            if (!request.expanding) {
                val updated = request.resolveCardRect()
                if (updated.width > 10f && updated.height > 10f) activeCardRect = updated
            }
            onProgressChanged(clamped)
        }
        onProgressChanged(if (request.expanding) 1f else 0f)
        onFinished()
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f * progress.value.coerceIn(0f, 1f))),
    ) {
        val fullW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val fullH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val dst = request.targetRect?.takeIf { it.width > 10f && it.height > 10f }
            ?: Rect(0f, 0f, fullW, fullH)

        val p = progress.value.coerceIn(0f, 1f)
        val curLeft = lerp(activeCardRect.left, dst.left, p)
        val curTop = lerp(activeCardRect.top, dst.top, p)
        val curW = lerp(activeCardRect.width.coerceAtLeast(1f), dst.width, p)
        val curH = lerp(activeCardRect.height.coerceAtLeast(1f), dst.height, p)
        val cornerPx = with(density) { lerp(request.cardCornerDp, 0f, p).dp.toPx() }
        val clipShape = MorphClipShape(
            left = curLeft,
            top = curTop,
            right = curLeft + curW,
            bottom = curTop + curH,
            radiusPx = cornerPx,
        )

        val overlayAlpha = if (request.expanding) {
            if (p > 0.86f) ((1f - p) / 0.14f).coerceIn(0f, 1f) else 1f
        } else {
            if (p < 0.08f) (p / 0.08f).coerceIn(0f, 1f) else 1f
        }
        val effectiveSurface = if (imageBitmap != null) {
            request.surfaceColor
        } else if (request.fallbackTitle.isNotBlank()) {
            request.surfaceColor.copy(alpha = 0.96f)
        } else {
            request.surfaceColor.copy(alpha = 0.0f)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    shape = clipShape
                    clip = true
                    alpha = overlayAlpha
                    shadowElevation = if (imageBitmap != null || request.fallbackTitle.isNotBlank()) with(density) { (22f * (1f - p)).dp.toPx() } else 0f
                }
                .background(effectiveSurface)
                .border(
                    width = if (imageBitmap != null || request.fallbackTitle.isNotBlank()) 0.9.dp else 0.dp,
                    color = Color.White.copy(alpha = if (imageBitmap != null || request.fallbackTitle.isNotBlank()) 0.18f * (1f - p) else 0f),
                    shape = clipShape,
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            val scale = maxOf(curW / fullW, curH / fullH).coerceIn(0.08f, 1f)
            val contentLayer = Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 0f)
                scaleX = scale
                scaleY = scale
                translationX = (curLeft + curW * 0.5f) - fullW * 0.5f
                translationY = curTop
            }
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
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
