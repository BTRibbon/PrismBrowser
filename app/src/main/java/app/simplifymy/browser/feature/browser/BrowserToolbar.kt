package app.simplifymy.browser.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.core.settings.ToolbarPosition
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.FeedbackCue
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.IconAction
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Motion
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.enterTween
import mozilla.components.browser.state.search.SearchEngine

@Composable
fun BrowserToolbar(
    state: BrowserUiState,
    progress: () -> Float,
    onSubmit: (String) -> Unit,
    onStop: () -> Unit,
    onReload: () -> Unit,
    onQuickSave: () -> Unit,
    savedGroupCount: Int,
    onTabs: () -> Unit,
    menu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    splitNavBar: Boolean = true,
    editing: Boolean = false,
    onEditingChange: (Boolean) -> Unit = {},
    completion: Completion? = null,
    onQueryChange: (String) -> Unit = {},
    onSelectEngine: (SearchEngine) -> Unit = {},
) {
    val context = LocalContext.current
    val top = state.position == ToolbarPosition.Top
    val canSave = state.url.isNotEmpty() && !state.private

    // Transparent container so floating Liquid Glass AddressBar pill floats directly over webpage content!
    Box(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.base, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AddressBar(
                url = state.url,
                searchIcon = state.searchIcon,
                editing = editing,
                onEditingChange = onEditingChange,
                onSubmit = onSubmit,
                completion = completion,
                onQueryChange = onQueryChange,
                modifier = Modifier.weight(1f),
                private = state.private,
                loading = state.loading,
                onStop = onStop,
                security = state.security,
                issuer = state.issuer,
                searchEngines = state.searchEngines,
                searchEngineId = state.searchEngineId,
                onSelectEngine = onSelectEngine,
                onReload = if (splitNavBar) {
                    {
                        Haptics.tick(context)
                        onReload()
                    }
                } else null,
                leadingAction = if (splitNavBar && canSave) {
                    {
                        QuickSaveButton(
                            savedGroupCount = savedGroupCount,
                            enabled = true,
                            compact = true,
                            onClick = onQuickSave,
                        )
                    }
                } else null,
                floatingAtBottom = !top,
            )
            // Only show Tabs & Menu on Address Bar when user disables the Bottom Navigation Bar.
            if (!splitNavBar) {
                QuickSaveButton(
                    savedGroupCount = savedGroupCount,
                    enabled = canSave,
                    compact = false,
                    onClick = onQuickSave,
                )
                TabCounter(state.tabs.size, onTabs)
                menu()
            }
        }
        ProgressLine(
            progress = progress,
            modifier = Modifier.align(if (top) Alignment.BottomCenter else Alignment.TopCenter),
        )
    }
}

@Composable
private fun QuickSaveButton(
    savedGroupCount: Int,
    enabled: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val active = savedGroupCount > 0
    Box(
        modifier = Modifier
            .size(if (compact) 32.dp else Space.hitTarget)
            .clip(Radius.pill)
            .tactilePress(enabled = enabled, scaleDown = 0.84f, cue = FeedbackCue.WARM_CLICK, onClick = onClick)
            .semantics { contentDescription = "Save to Tab Groups" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (active) BrowserIcons.BookmarkFilled else BrowserIcons.Bookmark,
            contentDescription = null,
            tint = when {
                !enabled -> colors.textFaint
                active -> colors.accent
                else -> colors.textMuted
            },
            modifier = Modifier.size(if (compact) 17.dp else 20.dp),
        )
        if (active) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = if (compact) 2.dp else 6.dp, end = if (compact) 1.dp else 5.dp)
                    .size(if (compact) 13.dp else 15.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (savedGroupCount > 9) "9+" else savedGroupCount.toString(),
                    style = BrowserTheme.type.meta.copy(fontSize = TextUnit(8.5f, TextUnitType.Sp)),
                    color = colors.onAccent,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun TabCounter(count: Int, onClick: () -> Unit) {
    val context = LocalContext.current
    val colors = BrowserTheme.colors
    val label = stringResource(R.string.action_tabs)
    Box(
        modifier = Modifier
            .size(Space.hitTarget)
            .clip(Radius.control)
            .tactilePress(scaleDown = 0.86f, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 22.dp, minHeight = 22.dp)
                .border(1.5.dp, colors.text, Radius.control)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (count > 99) "∞" else count.toString(), style = BrowserTheme.type.meta, color = colors.text)
        }
    }
}

@Composable
private fun ProgressLine(progress: () -> Float, modifier: Modifier = Modifier) {
    val target = progress()
    val fraction by animateFloatAsState(target, enterTween(Motion.STATE), label = "progress")
    val track = BrowserTheme.colors.hairline
    val accent = BrowserTheme.colors.accent
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        if (target > 0f) drawRect(track)
        drawRect(accent, size = size.copy(width = size.width * fraction))
    }
}

@Preview
@Composable
private fun BrowserToolbarPreview() {
    BrowserTheme {
        BrowserToolbar(
            state = BrowserUiState(url = "https://example.com", loading = true, selectedTabId = "a"),
            progress = { 0.4f },
            onSubmit = {},
            onStop = {},
            onReload = {},
            onQuickSave = {},
            savedGroupCount = 2,
            onTabs = {},
            menu = { IconAction(BrowserIcons.More, "More", {}) },
        )
    }
}
