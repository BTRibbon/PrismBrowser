package app.simplifymy.browser.feature.browser

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import app.simplifymy.browser.ui.component.LiquidGlassDropdownMenu
import app.simplifymy.browser.ui.component.MenuRow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.ui.component.BitmapImage
import app.simplifymy.browser.ui.component.BrowserIcons
import app.simplifymy.browser.ui.component.Haptics
import app.simplifymy.browser.ui.component.MenuRow
import app.simplifymy.browser.ui.component.liquidGlass
import app.simplifymy.browser.ui.component.tactilePress
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Radius
import app.simplifymy.browser.ui.theme.Sizes
import app.simplifymy.browser.ui.theme.Space
import app.simplifymy.browser.ui.theme.States
import mozilla.components.browser.state.search.SearchEngine
import mozilla.components.support.ktx.kotlin.tryGetHostFromUrl

@Composable
fun AddressBar(
    url: String,
    searchIcon: Bitmap?,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    completion: Completion? = null,
    onQueryChange: (String) -> Unit = {},
    private: Boolean = false,
    loading: Boolean = false,
    onStop: () -> Unit = {},
    security: Security = Security.Unknown,
    issuer: String = "",
    searchEngines: List<SearchEngine> = emptyList(),
    searchEngineId: String? = null,
    onSelectEngine: (SearchEngine) -> Unit = {},
    onReload: (() -> Unit)? = null,
    leadingAction: (@Composable () -> Unit)? = null,
    floatingAtBottom: Boolean = false,
) {
    val colors = BrowserTheme.colors
    val focusBorder by animateColorAsState(
        targetValue = if (editing) colors.accent.copy(alpha = 0.72f) else Color.Transparent,
        label = "addr_focus_rim",
    )
    val editingTapBarrier = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .height(40.dp)
                .liquidGlass(
                    shape = CircleShape,
                    elevated = true,
                    surfaceAlpha = when {
                        floatingAtBottom -> if (colors.isLight) 0.995f else 0.975f
                        else -> if (colors.isLight) 0.94f else 0.90f
                    },
                    useBackdropBlur = false,
                    luminousSheen = false,
                    allowTranslucentFallback = false,
                )
                .then(if (editing) Modifier.border(1.4.dp, focusBorder, CircleShape) else Modifier)
                .tactilePress(enabled = !editing, scaleDown = 0.985f) {
                    onEditingChange(true)
                }
                .then(
                    if (editing) {
                        Modifier.clickable(
                            interactionSource = editingTapBarrier,
                            indication = null,
                            onClick = {},
                        )
                    } else Modifier,
                )
                .padding(start = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!editing && leadingAction != null) {
                leadingAction()
            }
            if (editing || url.isEmpty()) {
                SearchEnginePicker(searchIcon, searchEngines, searchEngineId, onSelectEngine)
            } else {
                SecurityBadge(security, issuer, url.tryGetHostFromUrl())
            }
            if (editing) {
                UrlField(url, completion, onQueryChange, onSubmit, onClose = { onEditingChange(false) }, Modifier.weight(1f))
            } else {
                if (private) {
                    Text(stringResource(R.string.private_label).uppercase(), style = BrowserTheme.type.section, color = colors.textMuted)
                }
                UrlLabel(url, Modifier.weight(1f))
                if (loading) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .tactilePress(scaleDown = 0.88f, onClick = onStop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            BrowserIcons.Close,
                            contentDescription = stringResource(R.string.action_stop),
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else if (url.isNotEmpty() && onReload != null) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .tactilePress(scaleDown = 0.88f, onClick = onReload),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            BrowserIcons.Reload,
                            contentDescription = stringResource(R.string.action_reload),
                            tint = colors.textMuted,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UrlLabel(url: String, modifier: Modifier) {
    val colors = BrowserTheme.colors
    val empty = url.isEmpty()
    val host = colors.text
    val path = colors.textMuted
    val display = remember(url, host, path) { displayUrl(url, host, path) }
    Text(
        text = if (empty) AnnotatedString(stringResource(R.string.address_hint)) else display,
        style = if (empty) BrowserTheme.type.body else BrowserTheme.type.value,
        color = if (empty) colors.textFaint else colors.text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

private fun displayUrl(url: String, host: Color, path: Color): AnnotatedString {
    val bare = url.substringAfter("://").removePrefix("www.").removeSuffix("/")
    val split = bare.indexOf('/').takeIf { it >= 0 } ?: bare.length
    return buildAnnotatedString {
        withStyle(SpanStyle(color = host, fontWeight = FontWeight.Medium)) { append(bare.take(split)) }
        withStyle(SpanStyle(color = path.copy(alpha = 0.78f), fontWeight = FontWeight.Normal)) { append(bare.drop(split)) }
    }
}

@Composable
private fun LeadingMenu(
    label: String,
    enabled: Boolean,
    icon: @Composable () -> Unit,
    menu: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .size(Space.hitTarget - Space.base)
                .clip(Radius.control)
                .tactilePress(enabled = enabled, scaleDown = 0.86f) { open = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        LiquidGlassDropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
        ) {
            menu { open = false }
        }
    }
}

@Composable
private fun SecurityBadge(security: Security, issuer: String, host: String) {
    val colors = BrowserTheme.colors
    val title = stringResource(if (security == Security.Secure) R.string.security_secure else R.string.security_insecure)
    LeadingMenu(
        label = title,
        enabled = security != Security.Unknown,
        icon = {
            Icon(
                imageVector = when (security) {
                    Security.Secure -> BrowserIcons.Secure
                    Security.Insecure -> BrowserIcons.Insecure
                    Security.Unknown -> BrowserIcons.Info
                },
                contentDescription = null,
                tint = if (security == Security.Secure) colors.text else colors.textMuted,
                modifier = Modifier.size(Sizes.icon),
            )
        },
    ) {
        Column(Modifier.widthIn(min = 240.dp).padding(horizontal = Space.screen, vertical = Space.toolbarInset)) {
            Text(host, style = BrowserTheme.type.label, color = colors.text)
            Text(title, style = BrowserTheme.type.body, color = colors.textMuted, modifier = Modifier.padding(top = Space.gutter))
            if (security == Security.Secure && issuer.isNotEmpty()) {
                Text(stringResource(R.string.security_issuer, issuer), style = BrowserTheme.type.meta, color = colors.textFaint)
            }
        }
    }
}

@Composable
private fun UrlField(
    url: String,
    completion: Completion?,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val colors = BrowserTheme.colors
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var input by remember { mutableStateOf(TextFieldValue(url, TextRange(0, url.length))) }
    var autocomplete by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val suffix = completionSuffix(input, completion).takeIf { autocomplete }
    val highlight = colors.accent.copy(alpha = States.SELECTED)
    val transformation = remember(suffix, highlight) { suffix?.let { CompletionTransformation(it, highlight) } ?: VisualTransformation.None }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    BackHandler(onBack = onClose)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = input,
            onValueChange = { value ->
                if (value.text != input.text) {
                    autocomplete = value.text.length > input.text.length
                    onQueryChange(value.text)
                }
                input = value
            },
            singleLine = true,
            textStyle = BrowserTheme.type.value.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = {
                onSubmit(input.text + suffix.orEmpty())
                onClose()
            }),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged {
                    if (focused && !it.isFocused) onClose()
                    focused = it.isFocused
                },
        )
        if (input.text.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .tactilePress(scaleDown = 0.85f) {
                        input = TextFieldValue("")
                        autocomplete = false
                        onQueryChange("")
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.textFaint.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(BrowserIcons.Close, contentDescription = null, tint = colors.text, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

private fun completionSuffix(input: TextFieldValue, completion: Completion?): String? {
    val text = completion?.text ?: return null
    val typed = input.text
    val atEnd = input.selection.collapsed && input.selection.end == typed.length
    if (!atEnd || completion.input != typed || text.length <= typed.length || !text.startsWith(typed, ignoreCase = true)) return null
    return text.drop(typed.length)
}

private class CompletionTransformation(private val suffix: String, private val highlight: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val length = text.length
        val shown = buildAnnotatedString {
            append(text)
            withStyle(SpanStyle(background = highlight)) { append(suffix) }
        }
        return TransformedText(shown, object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset
            override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(length)
        })
    }
}

@Composable
private fun SearchEnginePicker(
    icon: Bitmap?,
    engines: List<SearchEngine>,
    selectedId: String?,
    onSelect: (SearchEngine) -> Unit,
) {
    LeadingMenu(
        label = stringResource(R.string.setting_search_engine),
        enabled = engines.isNotEmpty(),
        icon = { SearchEngineIcon(icon) },
    ) { dismiss ->
        engines.forEach { engine ->
            MenuRow(
                label = engine.name,
                onClick = { onSelect(engine); dismiss() },
                leading = { SearchEngineIcon(engine.icon) },
                value = if (engine.id == selectedId) "✓" else null,
            )
        }
    }
}

@Composable
private fun SearchEngineIcon(icon: Bitmap?) {
    val modifier = Modifier.size(Sizes.icon)
    if (icon == null) {
        Icon(BrowserIcons.Search, contentDescription = null, tint = BrowserTheme.colors.textMuted, modifier = modifier)
    } else {
        BitmapImage(icon, modifier.clip(Radius.control))
    }
}

@Preview
@Composable
private fun AddressBarPreview() {
    BrowserTheme {
        AddressBar(url = "https://example.com/page", searchIcon = null, editing = false, onEditingChange = {}, onSubmit = {}, modifier = Modifier.fillMaxWidth())
    }
}

@Preview
@Composable
private fun AddressBarPrivatePreview() {
    BrowserTheme {
        AddressBar(url = "", searchIcon = null, editing = false, onEditingChange = {}, onSubmit = {}, modifier = Modifier.fillMaxWidth(), private = true, loading = true)
    }
}
