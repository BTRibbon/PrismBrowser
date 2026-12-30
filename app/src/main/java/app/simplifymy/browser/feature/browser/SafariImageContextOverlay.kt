package app.simplifymy.browser.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.media.ImageContextRequest
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Apple iOS Safari (`UIContextMenuInteraction`) long-press image pop-up overlay.
 * Choreographs:
 *   1. Haptic pop + frosted dark dim backdrop (0 -> 0.56 alpha)
 *   2. Spring-lifted image preview card from exact webpage rect -> centered hero card
 *      (corner radius 0dp -> 18dp, soft shadow 24dp, damping 0.80f / stiffness 380f)
 *   3. Staggered Liquid Glass action platter with Download at #1 top position
 *   4. Interactive vertical drag-to-dismiss with rubber-band damping + spring-back
 */
@Composable
fun SafariImageContextOverlay(
    request: ImageContextRequest,
    pageBounds: Rect?,
    onDownload: () -> Unit,
    onCopyImage: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenNewTab: () -> Unit,
    onShare: () -> Unit,
    onTranslateManga: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val colors = BrowserTheme.colors

    val progress = remember(request.id) { Animatable(0f) }
    val menuProgress = remember(request.id) { Animatable(0f) }
    var dragOffsetY by remember(request.id) { mutableFloatStateOf(0f) }
    var crossedDismissThreshold by remember(request.id) { mutableStateOf(false) }
    var dismissing by remember(request.id) { mutableStateOf(false) }

    val animateDismiss: (() -> Unit) -> Unit = { after ->
        if (!dismissing) {
            dismissing = true
            scope.launch {
                launch { menuProgress.animateTo(0f, tween(130)) }
                progress.animateTo(0f, spring(dampingRatio = 0.88f, stiffness = 500f))
                onDismiss()
                after()
            }
        }
    }

    LaunchedEffect(request.id) {
        Haptics.click(context)
        launch {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
            )
        }
        delay(35L)
        menuProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
        )
    }

    BackHandler { animateDismiss {} }

    val actions = remember(request.id) {
        listOf(
            SafariActionItem(R.string.img_menu_download, BrowserIcons.Download, accent = true) { animateDismiss(onDownload) },
            SafariActionItem(R.string.img_menu_copy, BrowserIcons.Photo) { animateDismiss(onCopyImage) },
            SafariActionItem(R.string.img_menu_copy_link, BrowserIcons.Edit) { animateDismiss(onCopyLink) },
            SafariActionItem(R.string.img_menu_open_new_tab, BrowserIcons.Plus) { animateDismiss(onOpenNewTab) },
            SafariActionItem(R.string.img_menu_share, BrowserIcons.Share) { animateDismiss(onShare) },
            SafariActionItem(R.string.img_menu_translate_manga, BrowserIcons.Translate) { animateDismiss(onTranslateManga) },
        )
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        val screenW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val p = progress.value.coerceIn(0f, 1.08f)
        val mp = menuProgress.value.coerceIn(0f, 1.08f)

        // Backdrop dim (iOS Safari frosted platter)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = (0.58f * p).coerceIn(0f, 0.65f)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        Haptics.tick(context)
                        animateDismiss {}
                    },
                ),
        )

        // Compute source rect mapped from webpage viewport into screen root coordinates
        val base = pageBounds ?: Rect(0f, 0f, screenW, screenH)
        val srcLeft = base.left + request.leftNorm * base.width
        val srcTop = base.top + request.topNorm * base.height
        val srcW = (request.widthNorm * base.width).coerceIn(60f, screenW)
        val srcH = (request.heightNorm * base.height).coerceIn(60f, screenH)

        val natAspect = when {
            request.previewBitmap != null && request.previewBitmap.height > 0 ->
                request.previewBitmap.width.toFloat() / request.previewBitmap.height.toFloat()
            request.naturalWidth > 0 && request.naturalHeight > 0 ->
                request.naturalWidth.toFloat() / request.naturalHeight.toFloat()
            else -> (srcW / srcH)
        }.coerceIn(0.32f, 3.0f)

        val isLandscapeLayout = screenW > screenH * 1.15f
        val hPad = with(density) { 20.dp.toPx() }
        val gapPx = with(density) { 16.dp.toPx() }
        val topSafe = with(density) { 56.dp.toPx() }
        val platterWidthDp = 264.dp
        val platterWidthPx = with(density) { platterWidthDp.toPx() }
        val menuHeightPx = with(density) { (actions.size * 47 + 16).dp.toPx() }

        val maxCardW: Float
        val maxCardH: Float
        if (isLandscapeLayout) {
            maxCardW = (screenW - platterWidthPx - hPad * 2f - gapPx).coerceAtLeast(180f)
            maxCardH = (screenH - topSafe * 1.5f).coerceAtLeast(180f)
        } else {
            maxCardW = (screenW - hPad * 2f).coerceAtLeast(120f)
            maxCardH = (screenH - topSafe - menuHeightPx - with(density) { 60.dp.toPx() }).coerceIn(screenH * 0.28f, screenH * 0.54f)
        }

        var tgtW = maxCardW
        var tgtH = tgtW / natAspect
        if (tgtH > maxCardH) {
            tgtH = maxCardH
            tgtW = tgtH * natAspect
        }
        val tgtLeft: Float
        val tgtTop: Float
        val platterLeft: Float
        val platterTopBase: Float
        if (isLandscapeLayout) {
            val totalRowW = tgtW + gapPx + platterWidthPx
            tgtLeft = ((screenW - totalRowW) * 0.5f).coerceAtLeast(hPad)
            tgtTop = ((screenH - tgtH) * 0.5f).coerceAtLeast(topSafe * 0.6f)
            platterLeft = (tgtLeft + tgtW + gapPx).coerceAtMost((screenW - platterWidthPx - hPad).coerceAtLeast(hPad))
            platterTopBase = ((screenH - menuHeightPx) * 0.5f).coerceAtLeast(topSafe * 0.6f)
        } else {
            tgtLeft = (screenW - tgtW) * 0.5f
            val totalGroupH = tgtH + with(density) { 12.dp.toPx() } + menuHeightPx
            tgtTop = ((screenH - totalGroupH) * 0.46f).coerceAtLeast(topSafe)
            platterLeft = ((tgtLeft + tgtW * 0.5f) - platterWidthPx * 0.5f)
                .coerceIn(with(density) { 16.dp.toPx() }, (screenW - platterWidthPx - with(density) { 16.dp.toPx() }).coerceAtLeast(16f))
            platterTopBase = tgtTop + tgtH + with(density) { 12.dp.toPx() }
        }

        val curLeft = lerp(srcLeft, tgtLeft, p)
        val curTop = lerp(srcTop, tgtTop, p) + dragOffsetY
        val curW = lerp(srcW, tgtW, p).coerceAtLeast(1f)
        val curH = lerp(srcH, tgtH, p).coerceAtLeast(1f)
        val cornerDp = lerp(0f, 20f, p).coerceAtLeast(0f).dp
        val cardShape = RoundedCornerShape(cornerDp)

        val dismissThresholdPx = with(density) { 90.dp.toPx() }

        // 1. Lifted Image Preview Card
        val dragScale = (1f - (kotlin.math.abs(dragOffsetY) / 900f)).coerceIn(0.92f, 1f)
        Box(
            modifier = Modifier
                .offset { IntOffset(curLeft.roundToInt(), curTop.roundToInt()) }
                .size(
                    width = with(density) { curW.toDp() },
                    height = with(density) { curH.toDp() },
                )
                .graphicsLayer {
                    scaleX = dragScale
                    scaleY = dragScale
                }
                .shadow(
                    elevation = (24f * p).coerceAtLeast(0f).dp,
                    shape = cardShape,
                    clip = false,
                )
                .clip(cardShape)
                .background(Color(0xFF181920))
                .border(
                    0.75.dp,
                    if (colors.isLight) Color.Black.copy(alpha = 0.08f * p.coerceIn(0f, 1f))
                    else Color.White.copy(alpha = 0.22f * p.coerceIn(0f, 1f)),
                    cardShape,
                )
                .pointerInput(request.id) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            val shouldDismiss = kotlin.math.abs(dragOffsetY) > dismissThresholdPx
                            crossedDismissThreshold = false
                            if (shouldDismiss) {
                                animateDismiss {}
                            } else {
                                scope.launch {
                                    Animatable(dragOffsetY).animateTo(
                                        0f,
                                        spring(dampingRatio = 0.72f, stiffness = 420f),
                                    ) { dragOffsetY = value }
                                }
                            }
                        },
                        onDragCancel = {
                            crossedDismissThreshold = false
                            dragOffsetY = 0f
                        },
                        onVerticalDrag = { _, delta ->
                            dragOffsetY += delta * 0.45f
                            val nowCrossed = kotlin.math.abs(dragOffsetY) > dismissThresholdPx
                            if (nowCrossed != crossedDismissThreshold) {
                                crossedDismissThreshold = nowCrossed
                                Haptics.tick(context)
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            val bmp = request.previewBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = request.alt.ifBlank { "Image preview" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = Color.White.copy(alpha = 0.8f),
                )
            }
        }

        // 2. iOS / iPadOS Liquid Glass Action Menu Platter (Download pinned at #1 top!)
        val platterTop = (platterTopBase + dragOffsetY * 0.65f)
            .coerceAtMost((screenH - menuHeightPx - with(density) { 24.dp.toPx() }).coerceAtLeast(topSafe * 0.6f))

        val platterBg = if (colors.isLight) Color(0xF0F7F7FA) else Color(0xEB1E1F26)
        val platterText = if (colors.isLight) Color(0xFF111216) else Color(0xFFF5F6FA)
        val dividerCol = if (colors.isLight) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.12f)

        Column(
            modifier = Modifier
                .offset { IntOffset(platterLeft.roundToInt(), platterTop.roundToInt()) }
                .width(platterWidthDp)
                .graphicsLayer {
                    val s = lerp(0.82f, 1f, mp)
                    val dragFade = (1f - (kotlin.math.abs(dragOffsetY) / 360f)).coerceIn(0.25f, 1f)
                    scaleX = s
                    scaleY = s
                    alpha = (mp * dragFade).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .shadow(20.dp, RoundedCornerShape(16.dp), clip = false)
                .clip(RoundedCornerShape(16.dp))
                .background(platterBg)
                .border(
                    0.75.dp,
                    if (colors.isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.16f),
                    RoundedCornerShape(16.dp),
                ),
        ) {
            actions.forEachIndexed { idx, item ->
                val itemTint = if (item.accent) colors.accent else platterText
                val reveal = ((mp - idx * 0.045f) / 0.72f).coerceIn(0f, 1f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(47.dp)
                        .graphicsLayer {
                            alpha = reveal
                            translationY = (1f - reveal) * 8f
                        }
                        .tactilePress(scaleDown = 0.97f, hapticOnClick = false) {
                            if (item.accent) Haptics.click(context) else Haptics.tick(context)
                            item.onClick()
                        }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(item.labelRes),
                        style = BrowserTheme.type.body.copy(
                            fontWeight = if (item.accent) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = itemTint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = itemTint,
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (idx < actions.lastIndex) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = dividerCol,
                    )
                }
            }
        }
    }
}

private data class SafariActionItem(
    val labelRes: Int,
    val icon: ImageVector,
    val accent: Boolean = false,
    val onClick: () -> Unit,
)
