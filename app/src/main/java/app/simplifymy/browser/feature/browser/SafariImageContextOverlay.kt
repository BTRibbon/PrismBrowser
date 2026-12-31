package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.viewinterop.AndroidView
import app.simplifymy.browser.R
import app.simplifymy.browser.components
import app.simplifymy.browser.core.media.ContextTargetKind
import app.simplifymy.browser.core.media.ImageContextRequest
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Favicon
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.engine.EngineSession
import mozilla.components.support.ktx.kotlin.tryGetHostFromUrl
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Unified Apple iOS 26 / Safari (`UIContextMenuInteraction`) Peek & Pop overlay.
 * Handles:
 *   - Web Links (`LINK`): live offscreen-rendered webpage preview + Safari chrome header + tap-to-open + actions
 *   - Linked Images (`LINKED_IMAGE`): dual `Web / Image` preview toggle + combined link & image actions
 *   - Standalone Images (`IMAGE`): spring-lifted image preview card + Download pinned #1
 *   - Email / Phone / Media: compact Liquid Glass header platter + actions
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
    onOpenLink: (String) -> Unit = {},
    onOpenLinkNewTab: (String) -> Unit = {},
    onOpenLinkBackground: (String) -> Unit = {},
    onOpenLinkPrivate: (String) -> Unit = {},
    onSaveLinkToGroup: (url: String, title: String, previewBitmap: Bitmap?) -> Unit = { _, _, _ -> },
    onCopyUrl: (String) -> Unit = {},
    onShareUrl: (String, String) -> Unit = { _, _ -> },
    onOpenExternal: (String) -> Unit = {},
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
    var showWebOnLinkedImage by remember(request.id) { mutableStateOf(true) }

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

    val isWebTarget = (request.kind == ContextTargetKind.LINK || request.kind == ContextTargetKind.LINKED_IMAGE) &&
        request.linkUrl.startsWith("http", ignoreCase = true)

    // Mount silent offscreen live webpage preview renderer while a Link / LinkedImage Peek is open.
    if (isWebTarget && !dismissing) {
        LiveLinkPreviewCapturer(request = request)
    }

    val bestTitle = request.resolvedTitle.ifBlank { request.linkText }.ifBlank {
        request.linkUrl.tryGetHostFromUrl().ifBlank { request.linkUrl }
    }
    val bestPreviewBitmap = request.webPreviewBitmap?.takeUnless { it.isRecycled }
        ?: request.previewBitmap?.takeUnless { it.isRecycled }

    val actions = remember(request.id, request.kind, request.linkUrl, request.imageUrl, bestTitle, bestPreviewBitmap) {
        when (request.kind) {
            ContextTargetKind.LINK -> listOf(
                SafariActionItem(R.string.ctx_open_link, BrowserIcons.Forward, accent = true) {
                    animateDismiss { onOpenLink(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_open_new_tab, BrowserIcons.Plus) {
                    animateDismiss { onOpenLinkNewTab(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_open_bg_tab, BrowserIcons.Layers) {
                    animateDismiss { onOpenLinkBackground(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_open_private_tab, BrowserIcons.Private) {
                    animateDismiss { onOpenLinkPrivate(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_save_to_group, BrowserIcons.Folder) {
                    animateDismiss { onSaveLinkToGroup(request.linkUrl, bestTitle, bestPreviewBitmap) }
                },
                SafariActionItem(R.string.ctx_copy_link, BrowserIcons.Copy) {
                    animateDismiss { onCopyUrl(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_share_link, BrowserIcons.Share) {
                    animateDismiss { onShareUrl(request.linkUrl, bestTitle) }
                },
            )
            ContextTargetKind.LINKED_IMAGE -> listOf(
                SafariActionItem(R.string.ctx_open_link, BrowserIcons.Forward, accent = true) {
                    animateDismiss { onOpenLink(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_open_new_tab, BrowserIcons.Plus) {
                    animateDismiss { onOpenLinkNewTab(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_open_bg_tab, BrowserIcons.Layers) {
                    animateDismiss { onOpenLinkBackground(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_save_to_group, BrowserIcons.Folder) {
                    animateDismiss { onSaveLinkToGroup(request.linkUrl, bestTitle, bestPreviewBitmap) }
                },
                SafariActionItem(R.string.ctx_copy_link, BrowserIcons.Copy) {
                    animateDismiss { onCopyUrl(request.linkUrl) }
                },
                SafariActionItem(R.string.img_menu_download, BrowserIcons.Download) { animateDismiss(onDownload) },
                SafariActionItem(R.string.img_menu_copy, BrowserIcons.Photo) { animateDismiss(onCopyImage) },
            )
            ContextTargetKind.EMAIL, ContextTargetKind.PHONE -> listOf(
                SafariActionItem(R.string.ctx_open_app, BrowserIcons.Forward, accent = true) {
                    animateDismiss { onOpenExternal(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_copy_text, BrowserIcons.Copy) {
                    val clean = request.linkUrl.substringAfter(":", request.linkUrl)
                    animateDismiss { onCopyUrl(clean) }
                },
                SafariActionItem(R.string.ctx_share_link, BrowserIcons.Share) {
                    val clean = request.linkUrl.substringAfter(":", request.linkUrl)
                    animateDismiss { onShareUrl(clean, "") }
                },
            )
            ContextTargetKind.MEDIA -> listOf(
                SafariActionItem(R.string.ctx_open_new_tab, BrowserIcons.Plus, accent = true) {
                    animateDismiss { onOpenLinkNewTab(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_copy_link, BrowserIcons.Copy) {
                    animateDismiss { onCopyUrl(request.linkUrl) }
                },
                SafariActionItem(R.string.ctx_share_link, BrowserIcons.Share) {
                    animateDismiss { onShareUrl(request.linkUrl, bestTitle) }
                },
            )
            ContextTargetKind.IMAGE -> listOf(
                SafariActionItem(R.string.img_menu_download, BrowserIcons.Download, accent = true) { animateDismiss(onDownload) },
                SafariActionItem(R.string.img_menu_copy, BrowserIcons.Photo) { animateDismiss(onCopyImage) },
                SafariActionItem(R.string.img_menu_copy_link, BrowserIcons.Copy) { animateDismiss(onCopyLink) },
                SafariActionItem(R.string.img_menu_open_new_tab, BrowserIcons.Plus) { animateDismiss(onOpenNewTab) },
                SafariActionItem(R.string.img_menu_share, BrowserIcons.Share) { animateDismiss(onShare) },
                SafariActionItem(R.string.img_menu_translate_manga, BrowserIcons.Translate) { animateDismiss(onTranslateManga) },
            )
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val p = progress.value.coerceIn(0f, 1.08f)
        val mp = menuProgress.value.coerceIn(0f, 1.08f)

        // Backdrop dim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = (0.60f * p).coerceIn(0f, 0.66f)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        Haptics.tick(context)
                        animateDismiss {}
                    },
                ),
        )

        val base = pageBounds ?: Rect(0f, 0f, screenW, screenH)
        val srcLeft = base.left + request.leftNorm * base.width
        val srcTop = base.top + request.topNorm * base.height
        val srcW = (request.widthNorm * base.width).coerceIn(72f, screenW)
        val srcH = (request.heightNorm * base.height).coerceIn(48f, screenH)

        val isCompactInfo = request.kind == ContextTargetKind.EMAIL ||
            request.kind == ContextTargetKind.PHONE ||
            request.kind == ContextTargetKind.MEDIA

        val isLandscapeLayout = screenW > screenH * 1.15f
        val hPad = with(density) { 18.dp.toPx() }
        val gapPx = with(density) { 14.dp.toPx() }
        val topSafe = with(density) { 52.dp.toPx() }
        val bottomSafe = with(density) { 26.dp.toPx() }
        val platterWidthDp = 272.dp
        val platterWidthPx = with(density) { platterWidthDp.toPx() }
        val rowHeightDp = if (actions.size >= 7) 44.dp else 46.dp
        val menuHeightPx = with(density) { (actions.size * rowHeightDp.value + 12f).dp.toPx() }

        val maxCardW: Float
        val maxCardH: Float
        if (isLandscapeLayout) {
            maxCardW = (screenW - platterWidthPx - hPad * 2f - gapPx).coerceAtLeast(220f)
            maxCardH = (screenH - topSafe - bottomSafe).coerceAtLeast(180f)
        } else {
            maxCardW = (screenW - hPad * 2f).coerceAtLeast(160f)
            maxCardH = (screenH - topSafe - menuHeightPx - bottomSafe - with(density) { 28.dp.toPx() })
                .coerceIn(screenH * 0.24f, screenH * 0.50f)
        }

        val tgtW: Float
        val tgtH: Float
        if (isCompactInfo) {
            tgtW = maxCardW.coerceAtMost(with(density) { 340.dp.toPx() })
            tgtH = with(density) { 84.dp.toPx() }
        } else if (isWebTarget) {
            val wCandidate = maxCardW.coerceAtMost(with(density) { 420.dp.toPx() })
            val hCandidate = (wCandidate * 1.02f).coerceAtMost(maxCardH)
            tgtW = wCandidate
            tgtH = hCandidate.coerceAtLeast(with(density) { 190.dp.toPx() })
        } else {
            val natAspect = when {
                request.previewBitmap != null && request.previewBitmap.height > 0 ->
                    request.previewBitmap.width.toFloat() / request.previewBitmap.height.toFloat()
                request.naturalWidth > 0 && request.naturalHeight > 0 ->
                    request.naturalWidth.toFloat() / request.naturalHeight.toFloat()
                else -> (srcW / srcH)
            }.coerceIn(0.32f, 3.0f)
            var cw = maxCardW
            var ch = cw / natAspect
            if (ch > maxCardH) {
                ch = maxCardH
                cw = ch * natAspect
            }
            tgtW = cw
            tgtH = ch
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
        val cornerDp = lerp(if (isWebTarget) 8f else 0f, 20f, p).coerceAtLeast(0f).dp
        val cardShape = RoundedCornerShape(cornerDp)
        val dismissThresholdPx = with(density) { 90.dp.toPx() }
        val dragScale = (1f - (abs(dragOffsetY) / 900f)).coerceIn(0.92f, 1f)

        val cardBg = if (colors.isLight) Color(0xFFF6F7FA) else Color(0xFF181920)
        val borderBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = (if (colors.isLight) 0.90f else 0.44f) * p.coerceIn(0f, 1f)),
                0.42f to Color.White.copy(alpha = (if (colors.isLight) 0.14f else 0.08f) * p.coerceIn(0f, 1f)),
                1.0f to Color.White.copy(alpha = (if (colors.isLight) 0.56f else 0.24f) * p.coerceIn(0f, 1f)),
            ),
        )

        // 1. Lifted Hero Preview Card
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
                .background(cardBg)
                .border(0.9.dp, borderBrush, cardShape)
                .pointerInput(request.id) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            val shouldDismiss = abs(dragOffsetY) > dismissThresholdPx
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
                            val nowCrossed = abs(dragOffsetY) > dismissThresholdPx
                            if (nowCrossed != crossedDismissThreshold) {
                                crossedDismissThreshold = nowCrossed
                                Haptics.tick(context)
                            }
                        },
                    )
                }
                .then(
                    if (isWebTarget) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            Haptics.click(context)
                            animateDismiss { onOpenLink(request.linkUrl) }
                        }
                    } else if (isCompactInfo) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            Haptics.click(context)
                            if (request.kind == ContextTargetKind.MEDIA) {
                                animateDismiss { onOpenLinkNewTab(request.linkUrl) }
                            } else {
                                animateDismiss { onOpenExternal(request.linkUrl) }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isCompactInfo -> CompactInfoCardBody(request)
                isWebTarget -> WebLinkPeekCardBody(
                    request = request,
                    title = bestTitle,
                    showWebPreview = request.kind != ContextTargetKind.LINKED_IMAGE || showWebOnLinkedImage,
                    onToggleMode = {
                        Haptics.tick(context)
                        showWebOnLinkedImage = !showWebOnLinkedImage
                    },
                )
                else -> {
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
                            color = colors.accent,
                        )
                    }
                }
            }
        }

        // 2. Staggered Liquid Glass Action Platter
        val platterTop = (platterTopBase + dragOffsetY * 0.65f)
            .coerceAtMost((screenH - menuHeightPx - bottomSafe).coerceAtLeast(topSafe * 0.6f))
        val platterBg = if (colors.isLight) Color(0xF6F7F7FA) else Color(0xF61C1D24)
        val platterText = if (colors.isLight) Color(0xFF111216) else Color(0xFFF5F6FA)
        val dividerCol = if (colors.isLight) Color.Black.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.11f)

        Column(
            modifier = Modifier
                .offset { IntOffset(platterLeft.roundToInt(), platterTop.roundToInt()) }
                .width(platterWidthDp)
                .graphicsLayer {
                    val s = lerp(0.82f, 1f, mp)
                    val dragFade = (1f - (abs(dragOffsetY) / 360f)).coerceIn(0.25f, 1f)
                    scaleX = s
                    scaleY = s
                    alpha = (mp * dragFade).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .shadow(24.dp, RoundedCornerShape(22.dp), clip = false)
                .clip(RoundedCornerShape(22.dp))
                .background(platterBg)
                .border(
                    0.95.dp,
                    Brush.linearGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = if (colors.isLight) 0.92f else 0.44f),
                            0.45f to Color.White.copy(alpha = if (colors.isLight) 0.18f else 0.06f),
                            1.0f to Color.White.copy(alpha = if (colors.isLight) 0.55f else 0.22f),
                        ),
                    ),
                    RoundedCornerShape(22.dp),
                ),
        ) {
            actions.forEachIndexed { idx, item ->
                val itemTint = if (item.accent) colors.accent else platterText
                val reveal = ((mp - idx * 0.04f) / 0.72f).coerceIn(0f, 1f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeightDp)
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
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (idx < actions.lastIndex) {
                    HorizontalDivider(thickness = 0.5.dp, color = dividerCol)
                }
            }
        }
    }
}

@Composable
private fun WebLinkPeekCardBody(
    request: ImageContextRequest,
    title: String,
    showWebPreview: Boolean,
    onToggleMode: () -> Unit,
) {
    val colors = BrowserTheme.colors
    val domain = remember(request.linkUrl) {
        request.linkUrl.tryGetHostFromUrl().removePrefix("www.").ifBlank { request.linkUrl }
    }
    val isHttps = request.linkUrl.startsWith("https://", ignoreCase = true)
    val headerBg = if (colors.isLight) Color(0xFFFFFFFF) else Color(0xFF20222A)
    val animProgress by animateFloatAsState(
        targetValue = if (request.isLoadingWebPreview) (request.webLoadProgress.coerceIn(10, 95) / 100f) else 1f,
        animationSpec = tween(220),
        label = "peek_prog",
    )

    Column(Modifier.fillMaxSize()) {
        // Safari Peek Chrome Strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerBg),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Favicon(url = request.linkUrl, size = 18.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = BrowserTheme.type.label.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (isHttps) BrowserIcons.Secure else BrowserIcons.Insecure,
                            contentDescription = null,
                            tint = if (isHttps) Color(0xFF22C55E) else colors.textFaint,
                            modifier = Modifier.size(11.dp),
                        )
                        Text(
                            text = domain,
                            style = BrowserTheme.type.meta,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(colors.hairline.copy(alpha = 0.25f)),
            ) {
                if (request.isLoadingWebPreview) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animProgress)
                            .background(colors.accent),
                    )
                }
            }
        }

        // Preview Body with Crossfade (Web live snapshot / OG / Skeleton / Linked Image)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(if (colors.isLight) Color(0xFFECEEF3) else Color(0xFF121318)),
        ) {
            val activeBitmap = if (showWebPreview) {
                request.webPreviewBitmap?.takeUnless { it.isRecycled }
            } else {
                request.previewBitmap?.takeUnless { it.isRecycled }
            }
            val displayState = when {
                activeBitmap != null -> 2
                !showWebPreview && request.previewBitmap != null -> 2
                else -> 1
            }

            Crossfade(
                targetState = displayState to activeBitmap,
                animationSpec = tween(220),
                label = "peek_body_fade",
            ) { (state, bmp) ->
                if (state == 2 && bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    PeekSkeletonPlaceholder(
                        domain = domain,
                        description = request.previewDescription,
                        loading = request.isLoadingWebPreview,
                    )
                }
            }

            // Linked Image dual-view toggle pill (Web / Ảnh)
            if (request.kind == ContextTargetKind.LINKED_IMAGE && request.previewBitmap != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.68f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                        .tactilePress(scaleDown = 0.92f, hapticOnClick = false, onClick = onToggleMode)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (showWebPreview) BrowserIcons.Photo else BrowserIcons.Unreachable,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(if (showWebPreview) R.string.ctx_tab_image else R.string.ctx_tab_web),
                        style = BrowserTheme.type.meta.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun PeekSkeletonPlaceholder(
    domain: String,
    description: String,
    loading: Boolean,
) {
    val colors = BrowserTheme.colors
    val transition = rememberInfiniteTransition(label = "peek_shimmer")
    val shift by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer_x",
    )
    val base = if (colors.isLight) Color(0xFFDDE1E8) else Color(0xFF23252E)
    val hi = if (colors.isLight) Color(0xFFECEFF4) else Color(0xFF303340)
    val shimmerBrush = Brush.linearGradient(
        colors = listOf(base, hi, base),
        start = Offset(shift, 0f),
        end = Offset(shift + 240f, 180f),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (loading) shimmerBrush else Brush.linearGradient(listOf(base, base))),
        )
        Box(
            Modifier
                .fillMaxWidth(0.72f)
                .height(14.dp)
                .clip(CircleShape)
                .background(if (loading) shimmerBrush else Brush.linearGradient(listOf(base, base))),
        )
        if (description.isNotBlank()) {
            Text(
                text = description,
                style = BrowserTheme.type.meta,
                color = colors.textMuted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth(0.92f)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(if (loading) shimmerBrush else Brush.linearGradient(listOf(base, base))),
            )
            Box(
                Modifier
                    .fillMaxWidth(0.55f)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(if (loading) shimmerBrush else Brush.linearGradient(listOf(base, base))),
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = colors.accent,
                )
                Text(
                    text = stringResource(R.string.ctx_loading_preview),
                    style = BrowserTheme.type.meta,
                    color = colors.textFaint,
                    maxLines = 1,
                )
            } else {
                Text(
                    text = domain,
                    style = BrowserTheme.type.meta,
                    color = colors.textFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CompactInfoCardBody(request: ImageContextRequest) {
    val colors = BrowserTheme.colors
    val value = when (request.kind) {
        ContextTargetKind.EMAIL, ContextTargetKind.PHONE -> request.linkUrl.substringAfter(":", request.linkUrl)
        else -> request.linkUrl.tryGetHostFromUrl().ifBlank { request.linkUrl }
    }
    val subtitleRes = when (request.kind) {
        ContextTargetKind.EMAIL -> R.string.ctx_email_label
        ContextTargetKind.PHONE -> R.string.ctx_phone_label
        else -> R.string.ctx_media_label
    }
    val icon = when (request.kind) {
        ContextTargetKind.EMAIL -> BrowserIcons.Share
        ContextTargetKind.PHONE -> BrowserIcons.Mobile
        else -> BrowserIcons.Play
    }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(colors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = value,
                style = BrowserTheme.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(subtitleRes),
                style = BrowserTheme.type.meta,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Silent offscreen GeckoView renderer mounted ONLY while a Link Peek card is displayed.
 * Strictly demotes SurfaceView Z-order, disables focus/clicks, streams title/progress/bitmap
 * into `ImageContextMenuController`, and releases 100% RAM immediately on dismiss.
 */
@Composable
private fun LiveLinkPreviewCapturer(request: ImageContextRequest) {
    val context = LocalContext.current
    val components = context.components
    val engineView = remember(request.id) { components.engine.createView(context) }
    val session = remember(request.id) {
        components.engine.createSession(private = request.isPrivate).apply {
            runCatching {
                settings.mediaPlaybackRequiresUserGesture = true
                settings.suspendMediaWhenInactive = true
                settings.javaScriptCanOpenWindowsAutomatically = false
            }
        }
    }
    val scope = rememberCoroutineScope()

    DisposableEffect(request.id) {
        var firstPainted = false
        val observer = object : EngineSession.Observer {
            override fun onTitleChange(title: String) {
                components.imageContextMenu.updateLiveWebPreview(request.id, title = title)
            }

            override fun onProgress(progress: Int) {
                components.imageContextMenu.updateLiveWebPreview(request.id, progress = progress)
                if (!firstPainted && progress >= 75) {
                    firstPainted = true
                    scope.launch {
                        val bmp = withTimeoutOrNull(1_800L) {
                            suspendCancellableCoroutine<Bitmap?> { cont ->
                                engineView.captureThumbnail { b -> if (cont.isActive) cont.resume(b) }
                            }
                        }
                        if (bmp != null && !bmp.isRecycled) {
                            components.imageContextMenu.updateLiveWebPreview(request.id, bitmap = bmp)
                        }
                    }
                }
            }

            override fun onLoadingStateChange(loading: Boolean) {
                if (!loading) {
                    scope.launch {
                        delay(350L)
                        val bmp = withTimeoutOrNull(2_000L) {
                            suspendCancellableCoroutine<Bitmap?> { cont ->
                                engineView.captureThumbnail { b -> if (cont.isActive) cont.resume(b) }
                            }
                        }
                        components.imageContextMenu.updateLiveWebPreview(
                            request.id,
                            bitmap = bmp,
                            progress = 100,
                            done = true,
                        )
                    }
                }
            }
        }
        session.register(observer)
        engineView.render(session)
        session.loadUrl(request.linkUrl)

        onDispose {
            runCatching { session.unregister(observer) }
            runCatching { session.stopLoading() }
            runCatching { engineView.release() }
            runCatching { session.close() }
        }
    }

    Box(
        modifier = Modifier
            .size(width = 390.dp, height = 520.dp)
            .offset(x = (-4000).dp, y = (-4000).dp)
            .alpha(0f),
    ) {
        AndroidView(
            factory = {
                engineView.asView().apply {
                    translationX = -10_000f
                    translationY = -10_000f
                    isClickable = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    setOnTouchListener { _, _ -> false }
                    demotePreviewSurfaceViews(this)
                }
            },
            update = { view ->
                view.translationX = -10_000f
                view.translationY = -10_000f
                demotePreviewSurfaceViews(view)
            },
            modifier = Modifier.size(width = 390.dp, height = 520.dp),
        )
    }
}

private fun demotePreviewSurfaceViews(view: View) {
    if (view is SurfaceView) {
        view.setZOrderOnTop(false)
        view.setZOrderMediaOverlay(false)
    }
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            demotePreviewSurfaceViews(view.getChildAt(i))
        }
    }
}

private data class SafariActionItem(
    val labelRes: Int,
    val icon: ImageVector,
    val accent: Boolean = false,
    val onClick: () -> Unit,
)
