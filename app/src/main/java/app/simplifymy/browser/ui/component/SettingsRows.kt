package app.simplifymy.browser.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.simplifymy.browser.R
import app.simplifymy.browser.ui.theme.AppIcon
import app.simplifymy.browser.ui.theme.BrowserTheme
import app.simplifymy.browser.ui.theme.Space

/**
 * Apple iOS 26 / iPadOS 26 inset grouped settings card (`24.dp` concentric Liquid Glass),
 * automatically centered inside `widthIn(max = 720.dp)` for tailored Galaxy Tab S9 landscape!
 */
@Composable
fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = BrowserTheme.colors
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                title.uppercase(),
                style = BrowserTheme.type.section,
                color = colors.textMuted,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        shape = RoundedCornerShape(24.dp),
                        elevated = false,
                        surfaceAlpha = if (colors.isLight) 0.96f else 0.90f,
                        useBackdropBlur = false,
                        allowTranslucentFallback = false,
                    )
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun SettingRow(
    label: String,
    hint: String? = null,
    onClick: (() -> Unit)? = null,
    control: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Space.hitTarget + 6.dp)
                .then(
                    if (onClick != null) {
                        Modifier.tactilePress(scaleDown = 0.985f, onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.toolbarInset),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = BrowserTheme.type.body, color = BrowserTheme.colors.text)
                if (hint != null) Text(hint, style = BrowserTheme.type.meta, color = BrowserTheme.colors.textFaint)
            }
            control()
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(0.5.dp)
                .background(BrowserTheme.colors.hairline.copy(alpha = 0.40f)),
        )
    }
}

@Composable
fun PickerSetting(label: String, control: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                label,
                style = BrowserTheme.type.body,
                color = BrowserTheme.colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            control()
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(0.5.dp)
                .background(BrowserTheme.colors.hairline.copy(alpha = 0.40f)),
        )
    }
}

@Composable
fun ToggleSetting(label: String, checked: Boolean, onChange: (Boolean) -> Unit, hint: String? = null) =
    SettingRow(label, hint, onClick = { onChange(!checked) }) { Toggle(checked, onChange) }

@Composable
fun LinkSetting(label: String, onClick: () -> Unit, hint: String? = null) =
    SettingRow(label, hint, onClick) {
        Icon(BrowserIcons.Forward, contentDescription = null, tint = BrowserTheme.colors.textMuted, modifier = Modifier.size(16.dp))
    }

@Composable
fun ValueSetting(label: String, value: String, hint: String? = null, onClick: (() -> Unit)? = null) = SettingRow(label, hint, onClick) {
    Text(value, style = BrowserTheme.type.value, color = BrowserTheme.colors.textMuted)
}

@Composable
fun StepperSetting(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) = SettingRow(label) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.base)) {
        StepButton("−", value > range.first) { onChange(value - 1) }
        Text(value.toString(), style = BrowserTheme.type.value.copy(fontWeight = FontWeight.SemiBold), color = BrowserTheme.colors.text)
        StepButton("+", value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepButton(glyph: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .liquidGlass(shape = CircleShape, elevated = false, useBackdropBlur = false)
            .tactilePress(enabled = enabled, scaleDown = 0.86f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = BrowserTheme.type.label, color = if (enabled) BrowserTheme.colors.text else BrowserTheme.colors.textFaint)
    }
}

@Composable
fun <T> DropdownSetting(
    label: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    hint: String? = null,
    optionLabel: @Composable (T) -> String,
) {
    var open by remember { mutableStateOf(false) }
    val colors = BrowserTheme.colors
    val selectedLabel = optionLabel(selected)
    val stacked = hint != null || selectedLabel.length > 14 || label.length > 12
    if (stacked) {
        Column(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(label, style = BrowserTheme.type.body, color = colors.text)
                if (hint != null) {
                    Text(hint, style = BrowserTheme.type.meta, color = colors.textFaint)
                }
                Box(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(
                                shape = RoundedCornerShape(18.dp),
                                elevated = false,
                                surfaceAlpha = if (colors.isLight) 0.84f else 0.68f,
                                useBackdropBlur = false,
                                allowTranslucentFallback = true,
                            )
                            .tactilePress(scaleDown = 0.96f) { open = true }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            selectedLabel,
                            style = BrowserTheme.type.label,
                            color = colors.text,
                            maxLines = 2,
                            softWrap = true,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            BrowserIcons.Forward,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(14.dp).rotate(90f),
                        )
                    }
                    LiquidGlassDropdownMenu(
                        expanded = open,
                        onDismissRequest = { open = false },
                    ) {
                        options.forEach { option ->
                            MenuRow(optionLabel(option), { onSelect(option); open = false }, value = if (option == selected) "✓" else null)
                        }
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .height(0.5.dp)
                    .background(colors.hairline.copy(alpha = 0.40f)),
            )
        }
    } else {
        SettingRow(label, hint) {
            Box {
                Row(
                    modifier = Modifier
                        .widthIn(max = 178.dp)
                        .liquidGlass(shape = CircleShape, elevated = false, surfaceAlpha = if (colors.isLight) 0.90f else 0.72f, useBackdropBlur = false)
                        .tactilePress(scaleDown = 0.92f) { open = true }
                        .padding(start = 13.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        selectedLabel,
                        style = BrowserTheme.type.label,
                        color = colors.text,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(BrowserIcons.Forward, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(13.dp).rotate(90f))
                }
                LiquidGlassDropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                ) {
                    options.forEach { option ->
                        MenuRow(optionLabel(option), { onSelect(option); open = false }, value = if (option == selected) "✓" else null)
                    }
                }
            }
        }
    }
}

@Composable
fun SwatchSetting(label: String, swatches: List<Color>, selected: Int, onSelect: (Int) -> Unit) = SettingRow(label) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.base), verticalAlignment = Alignment.CenterVertically) {
        swatches.forEachIndexed { index, color ->
            val chosen = index == selected
            val swatchSize by animateDpAsState(if (chosen) 28.dp else 23.dp, label = "set_swatch")
            Box(
                Modifier
                    .size(swatchSize)
                    .clip(CircleShape)
                    .background(color)
                    .border(2.dp, if (chosen) BrowserTheme.colors.text else Color.Transparent, CircleShape)
                    .tactilePress(scaleDown = 0.84f) {
                        onSelect(index)
                    },
            )
        }
    }
}

@Composable
fun AppIconSetting(selected: AppIcon, hint: String, onSelect: (AppIcon) -> Unit) {
    val colors = BrowserTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AppIconPreview(selected)
            Column(Modifier.weight(1f)) {
                Text(stringResource(selected.labelRes), style = BrowserTheme.type.body, color = colors.text)
                Text(hint, style = BrowserTheme.type.meta, color = colors.textFaint)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon.entries.forEach { icon ->
                val chosen = icon == selected
                val iconSize by animateDpAsState(if (chosen) 28.dp else 23.dp, label = "app_icon_swatch")
                val borderColor = if (chosen) {
                    colors.text
                } else if (colors.isLight) {
                    Color.Black.copy(alpha = 0.16f)
                } else {
                    Color.White.copy(alpha = 0.36f)
                }
                Box(
                    Modifier
                        .size(iconSize)
                        .clip(CircleShape)
                        .background(icon.background)
                        .border(if (chosen) 2.2.dp else 1.1.dp, borderColor, CircleShape)
                        .tactilePress(scaleDown = 0.84f) { onSelect(icon) },
                )
            }
        }
    }
}

@Composable
private fun AppIconPreview(icon: AppIcon) {
    Box(
        modifier = Modifier
            .size(54.dp)
            .clip(APP_ICON_SHAPE)
            .background(icon.background)
            .border(1.dp, BrowserTheme.colors.hairline, APP_ICON_SHAPE),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.requiredSize(80.dp),
        )
    }
}

private val APP_ICON_SHAPE = RoundedCornerShape(16.dp)

@Preview
@Composable
private fun SettingsRowsPreview() {
    BrowserTheme {
        Screen {
            SettingsSection("Theme") {
                DropdownSetting("Mode", listOf("Auto", "Light"), "Auto", {}) { it }
                SwatchSetting("Accent", listOf(Color.Blue, Color.Yellow, Color.Green), 0, {})
                AppIconSetting(AppIcon.Blue, "Applied when you leave the app", {})
                ToggleSetting("Cookies", true, {}, hint = "Clears on exit")
                LinkSetting("Licenses", {})
                ValueSetting("Version", "3.0.0")
            }
        }
    }
}
