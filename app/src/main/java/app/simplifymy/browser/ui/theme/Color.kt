package app.simplifymy.browser.ui.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.simplifymy.browser.R

@Immutable
data class BrowserColors(
    val background: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val hairline: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val accent: Color,
    val onAccent: Color,
    val danger: Color,
    val isLight: Boolean,
)

enum class ThemeMode(@StringRes val labelRes: Int) {
    System(R.string.mode_auto),
    Light(R.string.mode_light),
    Dark(R.string.mode_dark),
    Black(R.string.mode_black),
}

enum class Contrast(@StringRes val labelRes: Int, val shift: Float) {
    Soft(R.string.contrast_soft, -0.12f),
    Normal(R.string.contrast_normal, 0f),
    High(R.string.contrast_high, 0.16f),
}

enum class Accent(val darkFill: Color, val lightFill: Color, val darkOnAccent: Color = Color(0xFFFFFFFF)) {
    Indigo(Color(0xFF5C82FF), Color(0xFF007AFF), Color(0xFFFFFFFF)),
    Amber(Color(0xFFE5A44C), Color(0xFF8F5A12), Color(0xFF0B0B0C)),
    Jade(Color(0xFF34C759), Color(0xFF1E8E4A), Color(0xFF07190E)),
    Rose(Color(0xFFFF4F79), Color(0xFFD62B5A), Color(0xFFFFFFFF)),
    Violet(Color(0xFF9F7BFF), Color(0xFF6B3EE8), Color(0xFFFFFFFF)),
}

private val LightInk = Color(0xFFFFFFFF)

private val Dark = BrowserColors(
    background = Color(0xFF0A0A0D),
    surface = Color(0xFF16171D),
    surfaceAlt = Color(0xFF22242D),
    hairline = Color(0xFF323440),
    text = Color(0xFFF5F6FA),
    textMuted = Color(0xFF9A9CA6),
    textFaint = Color(0xFF70737E),
    accent = Accent.Indigo.darkFill,
    onAccent = LightInk,
    danger = Color(0xFFFF453A),
    isLight = false,
)

private val Black = Dark.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF0E0E11),
    surfaceAlt = Color(0xFF1A1B20),
    hairline = Color(0xFF26272E),
)

private val Light = BrowserColors(
    background = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFE9EAEF),
    hairline = Color(0xFFD8D9E0),
    text = Color(0xFF111216),
    textMuted = Color(0xFF5C5E68),
    textFaint = Color(0xFF7A7D88),
    accent = Accent.Indigo.lightFill,
    onAccent = LightInk,
    danger = Color(0xFFFF3B30),
    isLight = true,
)

private fun Color.shifted(colors: BrowserColors, amount: Float): Color = when {
    amount == 0f -> this
    amount < 0f -> lerp(this, colors.background, -amount)
    else -> lerp(this, if (colors.isLight) Color.Black else Color.White, amount)
}

fun browserColors(dark: Boolean, black: Boolean, accent: Accent, contrast: Contrast): BrowserColors {
    val base = if (!dark) Light else if (black) Black else Dark
    val accentColor = if (base.isLight) accent.lightFill else accent.darkFill
    val onAccentColor = if (base.isLight) LightInk else accent.darkOnAccent
    val themed = base.copy(accent = accentColor, onAccent = onAccentColor)
    return themed.copy(
        text = themed.text.shifted(themed, contrast.shift),
        textMuted = themed.textMuted.shifted(themed, contrast.shift),
        textFaint = themed.textFaint.shifted(themed, contrast.shift),
    )
}
