package app.simplifymy.browser.ui.component

import android.view.Gravity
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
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
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val gravity = if (BrowserTheme.oneHanded) Gravity.BOTTOM else Gravity.CENTER
        SideEffect { window?.setGravity(gravity) }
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
            DialogCard(title, onDismiss, confirmLabel, onConfirm, dismissLabel, content)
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
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(shape = Radius.card, elevated = true, surfaceAlpha = 0.94f, useBackdropBlur = false)
            .padding(Space.screen),
        verticalArrangement = Arrangement.spacedBy(Space.toolbarInset),
    ) {
        Text(title, style = BrowserTheme.type.title, color = BrowserTheme.colors.text)
        content()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.base, Alignment.End)) {
            if (dismissLabel != null) TextButton(dismissLabel, onDismiss)
            TextButton(confirmLabel, onConfirm, primary = true)
        }
    }
}

/**
 * Reusable Apple iOS 26 Liquid Glass modal bottom sheet with:
 * - Spring slide-up entrance & smooth animated exit (no abrupt disappear!)
 * - Clean dark backdrop with ZERO ripple flash on outside tap
 * - Interactive drag-down-to-dismiss with rubber-band damping & detent haptic
 * - Sibling Layer 0 touch barrier so taps never bleed through to GeckoView
 * - Centered tablet max-width (`540.dp`), built-in drag handle, `navigationBarsPadding()`, `imePadding()`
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
        }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            // Layer 0: Backdrop dim + touch-through barrier + ripple-free tap-to-dismiss
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (0.56f * enter.value).coerceIn(0f, 0.62f)))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            Haptics.tick(context)
                            animateClose()
                        },
                    ),
            )

            val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            Column(
                modifier = Modifier
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val slide = (1f - enter.value) * maxSlidePx
                        translationY = (slide + dragY).coerceAtLeast(0f)
                    }
                    .liquidGlass(shape = shape, elevated = true, surfaceAlpha = 0.96f, useBackdropBlur = false)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .navigationBarsPadding()
                    .imePadding(),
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
                                .size(width = 36.dp, height = 4.dp)
                                .clip(Radius.pill)
                                .background(colors.hairline.copy(alpha = 0.75f)),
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
        DialogCard("Add uBlock Origin?", {}, "Add", {}, "Cancel") {
            Text("Access your data for all websites", style = BrowserTheme.type.body, color = BrowserTheme.colors.textMuted)
        }
    }
}
