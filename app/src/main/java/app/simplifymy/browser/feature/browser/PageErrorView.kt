package app.simplifymy.browser.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.errors.PageError
import app.simplifymy.browser.core.errors.PageErrorKind
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.TextButton
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Space
import mozilla.components.support.ktx.kotlin.tryGetHostFromUrl

@Composable
fun PageErrorView(error: PageError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = BrowserTheme.colors
    val host = error.url.tryGetHostFromUrl()
    val offline = error.kind == PageErrorKind.Offline
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
            .padding(horizontal = Space.screen, vertical = Space.section),
        contentAlignment = if (BrowserTheme.oneHanded) Alignment.BottomCenter else Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .liquidGlass(shape = RoundedCornerShape(24.dp), elevated = true, surfaceAlpha = 0.92f, useBackdropBlur = false)
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (offline) BrowserIcons.Offline else BrowserIcons.Unreachable,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(if (offline) R.string.page_offline_title else R.string.page_unreachable_title),
                style = BrowserTheme.type.headline,
                color = colors.text,
                textAlign = TextAlign.Center,
            )
            Text(
                if (offline) stringResource(R.string.page_offline_text) else stringResource(R.string.page_unreachable_text, host),
                style = BrowserTheme.type.body,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
            )
            Text(
                error.url,
                style = BrowserTheme.type.meta,
                color = colors.textFaint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            TextButton(stringResource(R.string.page_retry), onRetry, primary = true)
        }
    }
}

@Preview
@Composable
private fun PageErrorViewPreview() {
    BrowserTheme {
        PageErrorView(PageError("https://example.invalid/path", PageErrorKind.Unreachable), onRetry = {})
    }
}
