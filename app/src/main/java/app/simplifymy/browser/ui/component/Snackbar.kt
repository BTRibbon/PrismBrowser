package app.simplifymy.browser.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SNACKBAR_MS = 3_000L

@Composable
fun Snackbar(text: String, onDone: () -> Unit, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val yOffset = remember(text) { Animatable(36f) }
    val alphaAnim = remember(text) { Animatable(0f) }

    LaunchedEffect(text) {
        launch { yOffset.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 460f)) }
        launch { alphaAnim.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 520f)) }
        delay(SNACKBAR_MS)
        launch { yOffset.animateTo(20f, spring(dampingRatio = 0.90f, stiffness = 420f)) }
        alphaAnim.animateTo(0f, spring(dampingRatio = 0.90f, stiffness = 480f))
        onDone()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = Space.base)
            .graphicsLayer {
                translationY = yOffset.value
                alpha = alphaAnim.value
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .liquidGlass(shape = CircleShape, elevated = true, surfaceAlpha = 0.94f, useBackdropBlur = false)
                .then(
                    if (onClick != null) {
                        Modifier.tactilePress(scaleDown = 0.95f) {
                            onClick()
                            onDone()
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(BrowserTheme.colors.accent),
            )
            Text(
                text,
                style = BrowserTheme.type.label.copy(fontWeight = FontWeight.Medium),
                color = BrowserTheme.colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview
@Composable
private fun SnackbarPreview() {
    BrowserTheme { Snackbar("uBlock Origin was added", {}) }
}
