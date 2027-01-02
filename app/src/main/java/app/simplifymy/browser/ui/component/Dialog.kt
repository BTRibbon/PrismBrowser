package app.simplifymy.browser.ui.component

import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Space
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun BrowserDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String? = null,
    destructiveConfirm: Boolean = false,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val gravity = if (BrowserTheme.oneHanded) Gravity.BOTTOM else Gravity.CENTER
        SideEffect {
            window?.setGravity(gravity)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && window != null) {
                if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) == 0) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                }
                if (window.attributes.blurBehindRadius != 32) {
                    window.attributes = window.attributes.apply { blurBehindRadius = 32 }
                }
            }
        }
        val pop = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            pop.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 460f))
        }
        Box(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .graphicsLayer {
                    val v = pop.value
                    scaleX = 0.92f + 0.08f * v
                    scaleY = 0.92f + 0.08f * v
                    alpha = v.coerceIn(0f, 1f)
                },
        ) {
            DialogCard(title, onDismiss, confirmLabel, onConfirm, dismissLabel, destructiveConfirm, content)
        }
    }
}

@Composable
private fun DialogCard(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String?,
    destructiveConfirm: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    val isLight = BrowserTheme.colors.isLight
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxDialogHeight)
            .liquidGlass(
                shape = RoundedCornerShape(28.dp),
                elevated = true,
                surfaceAlpha = if (isLight) 0.985f else 0.955f,
                useBackdropBlur = false,
                luminousSheen = true,
                allowTranslucentFallback = false,
            )
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            title,
            style = BrowserTheme.type.title.copy(fontWeight = FontWeight.SemiBold),
            color = BrowserTheme.colors.text,
        )
        Box(modifier = Modifier.weight(1f, fill = false)) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                content()
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.base, Alignment.End),
        ) {
            if (dismissLabel != null) TextButton(dismissLabel, onDismiss)
            TextButton(confirmLabel, onConfirm, primary = !destructiveConfirm, destructive = destructiveConfirm)
        }
    }
}

/**
 * Adaptive Apple iOS 26 / iPadOS 26 Liquid Glass modal bottom sheet:
 * - Full-screen edge-to-edge Dialog (zero z-order bugs over floating island bars!)
 * - Phone (`< 600dp`): anchored `28.dp` top corners + `navigationBarsPadding()`
 * - Tablet (`Tab S9`, `>= 600dp`): **floating concentric `28.dp` all-around Liquid Glass card**
 *   hovering cleanly above the bottom edge (exact iPadOS 26 aesthetic!)
 * - Interactive drag-down handle with rubber-band damping & detent haptic
 */
@Composable
fun LiquidGlassBottomSheet(
    onDismiss: () -> Unit,
    showHandle: Boolean = true,
    content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val colors = BrowserTheme.colors

    val enter = remember { Animatable(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var crossed by remember { mutableStateOf(false) }
    var dismissing by remember { mutableStateOf(false) }
    val thresholdPx = with(density) { 90.dp.toPx() }
    val maxSlidePx = with(density) { 420.dp.toPx() }

    val animateClose: () -> Unit = {
        if (!dismissing) {
            dismissing = true
            scope.launch {
                enter.animateTo(0f, tween(160))
                onDismiss()
            }
        }
    }

    LaunchedEffect(Unit) {
        enter.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 400f))
    }

    BackHandler(onBack = animateClose)

    Dialog(
        onDismissRequest = animateClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0f)
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && window != null) {
                if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) == 0) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                }
                if (window.attributes.blurBehindRadius != 32) {
                    window.attributes = window.attributes.apply { blurBehindRadius = 32 }
                }
            }
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val isTablet = maxWidth >= 600.dp
            val shape = if (isTablet) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

            // Layer 0: Backdrop dim + ripple-free tap-to-dismiss
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (0.54f * enter.value).coerceIn(0f, 0.60f)))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            Haptics.tick(context)
                            animateClose()
                        },
                    ),
            )

            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .then(if (isTablet) Modifier.padding(horizontal = 24.dp, vertical = 20.dp) else Modifier)
                    .widthIn(max = if (isTablet) 520.dp else 540.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val slide = (1f - enter.value) * maxSlidePx
                        translationY = (slide + dragY).coerceAtLeast(0f)
                        if (isTablet) {
                            val s = 0.96f + 0.04f * enter.value.coerceIn(0f, 1f)
                            scaleX = s
                            scaleY = s
                        }
                    }
                    .liquidGlass(
                        shape = shape,
                        elevated = true,
                        surfaceAlpha = if (colors.isLight) 0.98f else 0.95f,
                        useBackdropBlur = false,
                        luminousSheen = true,
                        allowTranslucentFallback = false,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                if (showHandle) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        val shouldClose = dragY > thresholdPx
                                        crossed = false
                                        if (shouldClose) {
                                            animateClose()
                                        } else {
                                            scope.launch {
                                                Animatable(dragY).animateTo(
                                                    0f,
                                                    spring(dampingRatio = 0.72f, stiffness = 420f),
                                                ) { dragY = value }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        crossed = false
                                        dragY = 0f
                                    },
                                    onVerticalDrag = { _, delta ->
                                        val next = (dragY + delta * 0.85f).coerceAtLeast(0f)
                                        dragY = next
                                        val nowCrossed = abs(next) > thresholdPx
                                        if (nowCrossed != crossed) {
                                            crossed = nowCrossed
                                            Haptics.tick(context)
                                        }
                                    },
                                )
                            }
                            .padding(top = 10.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(width = 40.dp, height = 5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (colors.isLight) Color.Black.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.34f),
                                ),
                        )
                    }
                }
                content(animateClose)
            }
        }
    }
}

@Preview
@Composable
private fun DialogPreview() {
    BrowserTheme {
        DialogCard("Add uBlock Origin?", {}, "Add", {}, "Cancel", false) {
            Text("Access your data for all websites", style = BrowserTheme.type.body, color = BrowserTheme.colors.textMuted)
        }
    }
}
