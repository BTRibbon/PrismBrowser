package app.simplifymy.browser.feature.tabgroups

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.FeedbackCue
import app.simplifymy.browser.ui.component.GlassVariant
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.component.touchThroughBarrier
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Space
import kotlin.math.abs

private enum class CropAspect(@StringRes val labelRes: Int, val ratio: Float?) {
    CARD(R.string.crop_aspect_card, 0.8f),
    SQUARE(R.string.crop_aspect_square, 1.0f),
    WIDE(R.string.crop_aspect_wide, 1.6f),
    FREE(R.string.crop_aspect_free, null),
}

private enum class DragMode { NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/**
 * Interactive dark glass crop overlay letting the user pick ANY specific region
 * of a webpage capture as the permanent custom preview for a tab across all Tab Groups.
 */
@Composable
fun CustomPreviewCropOverlay(
    bitmap: Bitmap,
    title: String,
    onSave: (leftNorm: Float, topNorm: Float, rightNorm: Float, bottomNorm: Float) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    var aspect by remember { mutableStateOf(CropAspect.CARD) }
    var left by remember { mutableFloatStateOf(0.08f) }
    var top by remember { mutableFloatStateOf(0.08f) }
    var right by remember { mutableFloatStateOf(0.92f) }
    var bottom by remember { mutableFloatStateOf(0.68f) }
    var imageSize by remember { mutableStateOf(IntSize.Zero) }
    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val bitmapAspect = remember(bitmap) { bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat() }

    fun applyAspect(target: CropAspect) {
        aspect = target
        val targetRatio = target.ratio ?: return
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        // Convert target pixel ratio (w/h) into normalized image coordinates.
        var wNorm = (right - left).coerceIn(0.25f, 0.92f)
        var hNorm = (wNorm * bitmapAspect) / targetRatio
        if (hNorm > 0.92f) {
            hNorm = 0.92f
            wNorm = (hNorm * targetRatio) / bitmapAspect
        }
        wNorm = wNorm.coerceIn(0.18f, 0.96f)
        hNorm = hNorm.coerceIn(0.18f, 0.96f)
        left = (cx - wNorm / 2f).coerceIn(0f, 1f - wNorm)
        top = (cy - hNorm / 2f).coerceIn(0f, 1f - hNorm)
        right = left + wNorm
        bottom = top + hNorm
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF5000000))
            .touchThroughBarrier()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Space.gutter, vertical = Space.base),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(BrowserIcons.Close, stringResource(R.string.action_cancel), onCancel, tint = Color.White, glass = true)
                Column(Modifier.weight(1f).padding(horizontal = Space.base)) {
                    Text(
                        stringResource(R.string.crop_title),
                        style = BrowserTheme.type.title,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (title.isNotBlank()) {
                        Text(
                            title,
                            style = BrowserTheme.type.meta,
                            color = Color(0xFFB0B0B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Image & Crop Canvas
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
                val displayModifier = if (bitmapAspect > containerAspect) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier.fillMaxSize()
                }
                Box(
                    modifier = displayModifier
                        .clip(RoundedCornerShape(10.dp))
                        .onSizeChanged { imageSize = it },
                ) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(imageSize) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        if (imageSize.width <= 0 || imageSize.height <= 0) return@detectDragGestures
                                        val nx = start.x / imageSize.width
                                        val ny = start.y / imageSize.height
                                        val tol = 0.09f
                                        dragMode = when {
                                            abs(nx - left) < tol && abs(ny - top) < tol -> DragMode.TOP_LEFT
                                            abs(nx - right) < tol && abs(ny - top) < tol -> DragMode.TOP_RIGHT
                                            abs(nx - left) < tol && abs(ny - bottom) < tol -> DragMode.BOTTOM_LEFT
                                            abs(nx - right) < tol && abs(ny - bottom) < tol -> DragMode.BOTTOM_RIGHT
                                            nx in left..right && ny in top..bottom -> DragMode.MOVE
                                            else -> DragMode.NONE
                                        }
                                        if (dragMode != DragMode.NONE) Haptics.tick(context)
                                    },
                                    onDragEnd = { dragMode = DragMode.NONE },
                                    onDragCancel = { dragMode = DragMode.NONE },
                                    onDrag = { change, amount ->
                                        if (imageSize.width <= 0 || imageSize.height <= 0 || dragMode == DragMode.NONE) return@detectDragGestures
                                        change.consume()
                                        val dx = amount.x / imageSize.width
                                        val dy = amount.y / imageSize.height
                                        val minSpan = 0.16f
                                        when (dragMode) {
                                            DragMode.MOVE -> {
                                                val w = right - left
                                                val h = bottom - top
                                                left = (left + dx).coerceIn(0f, 1f - w)
                                                top = (top + dy).coerceIn(0f, 1f - h)
                                                right = left + w
                                                bottom = top + h
                                            }
                                            DragMode.TOP_LEFT -> {
                                                left = (left + dx).coerceIn(0f, right - minSpan)
                                                top = (top + dy).coerceIn(0f, bottom - minSpan)
                                            }
                                            DragMode.TOP_RIGHT -> {
                                                right = (right + dx).coerceIn(left + minSpan, 1f)
                                                top = (top + dy).coerceIn(0f, bottom - minSpan)
                                            }
                                            DragMode.BOTTOM_LEFT -> {
                                                left = (left + dx).coerceIn(0f, right - minSpan)
                                                bottom = (bottom + dy).coerceIn(top + minSpan, 1f)
                                            }
                                            DragMode.BOTTOM_RIGHT -> {
                                                right = (right + dx).coerceIn(left + minSpan, 1f)
                                                bottom = (bottom + dy).coerceIn(top + minSpan, 1f)
                                            }
                                            DragMode.NONE -> Unit
                                        }
                                    },
                                )
                            },
                    ) {
                        val l = left * size.width
                        val t = top * size.height
                        val r = right * size.width
                        val b = bottom * size.height
                        val dim = Color(0xAA000000)

                        // Dim outside crop rectangle
                        drawRect(dim, Offset.Zero, Size(size.width, t))
                        drawRect(dim, Offset(0f, b), Size(size.width, size.height - b))
                        drawRect(dim, Offset(0f, t), Size(l, b - t))
                        drawRect(dim, Offset(r, t), Size(size.width - r, b - t))

                        // Subtle rule-of-thirds grid
                        val thirdW = (r - l) / 3f
                        val thirdH = (b - t) / 3f
                        val gridColor = Color(0x55FFFFFF)
                        drawLine(gridColor, Offset(l + thirdW, t), Offset(l + thirdW, b), 1.dp.toPx())
                        drawLine(gridColor, Offset(l + thirdW * 2f, t), Offset(l + thirdW * 2f, b), 1.dp.toPx())
                        drawLine(gridColor, Offset(l, t + thirdH), Offset(r, t + thirdH), 1.dp.toPx())
                        drawLine(gridColor, Offset(l, t + thirdH * 2f), Offset(r, t + thirdH * 2f), 1.dp.toPx())

                        // Crisp border
                        drawRect(
                            color = colors.accent,
                            topLeft = Offset(l, t),
                            size = Size(r - l, b - t),
                            style = Stroke(width = 2.dp.toPx()),
                        )

                        // Corner handles
                        val handleR = 8.dp.toPx()
                        listOf(
                            Offset(l, t),
                            Offset(r, t),
                            Offset(l, b),
                            Offset(r, b),
                        ).forEach { corner ->
                            drawCircle(Color.White, radius = handleR, center = corner)
                            drawCircle(colors.accent, radius = handleR - 2.dp.toPx(), center = corner)
                        }
                    }
                }
            }

            // Floating concentric Liquid Glass bottom panel
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = RoundedCornerShape(24.dp),
                            elevated = true,
                            surfaceAlpha = 0.88f,
                            useBackdropBlur = false,
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CropAspect.entries.forEach { preset ->
                            val active = preset == aspect
                            Box(
                                modifier = Modifier
                                    .liquidGlass(
                                        shape = CircleShape,
                                        elevated = false,
                                        accentTint = if (active) colors.accent else null,
                                        variant = if (active) GlassVariant.Prominent else GlassVariant.Regular,
                                        useBackdropBlur = false,
                                    )
                                    .tactilePress(scaleDown = 0.92f) {
                                        applyAspect(preset)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(preset.labelRes),
                                    style = BrowserTheme.type.label,
                                    color = if (active) colors.onAccent else colors.text,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .liquidGlass(shape = CircleShape, elevated = false, variant = GlassVariant.Regular, useBackdropBlur = false)
                                .tactilePress(scaleDown = 0.94f, onClick = onCancel)
                                .padding(vertical = 13.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(R.string.action_cancel),
                                style = BrowserTheme.type.label,
                                color = colors.text,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1.4f)
                                .liquidGlass(
                                    shape = CircleShape,
                                    elevated = true,
                                    accentTint = colors.accent,
                                    variant = GlassVariant.Prominent,
                                    useBackdropBlur = false,
                                )
                                .tactilePress(scaleDown = 0.94f, cue = FeedbackCue.GENTLE_CONFIRM) {
                                    onSave(left, top, right, bottom)
                                }
                                .padding(vertical = 13.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(R.string.crop_save),
                                style = BrowserTheme.type.label,
                                color = colors.onAccent,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
