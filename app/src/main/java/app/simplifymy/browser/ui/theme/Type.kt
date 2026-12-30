@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.simplifymy.browser.ui.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.simplifymy.browser.R

private fun variable(resId: Int) = FontFamily(
    listOf(400, 500, 600, 700).map { weight ->
        Font(resId, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    },
)

enum class InterfaceFamily(val label: String, @StringRes val labelRes: Int? = null) {
    SpaceGrotesk("Space Grotesk"),
    Outfit("Outfit"),
    PlexSans("IBM Plex Sans"),
    System("System", R.string.follow_system),
    ;

    val family: FontFamily by lazy {
        when (this) {
            SpaceGrotesk -> variable(R.font.space_grotesk)
            Outfit -> variable(R.font.outfit)
            PlexSans -> variable(R.font.ibm_plex_sans)
            System -> FontFamily.SansSerif
        }
    }
}

enum class TextScale(val label: String, val factor: Float) {
    Small("S", 0.90f),
    Default("M", 1.00f),
    Large("L", 1.12f),
    Huge("XL", 1.26f),
}

private val Mono = FontFamily(
    Font(R.font.ibm_plex_mono_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_mono_medium, FontWeight.Medium),
)

@Immutable
data class BrowserType(
    val display: TextStyle,
    val headline: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val label: TextStyle,
    val value: TextStyle,
    val meta: TextStyle,
    val section: TextStyle,
)

private fun sans(
    family: FontFamily,
    size: Float,
    weight: Int,
    tracking: Float = 0f,
    tnum: Boolean = false,
    lineHeightSp: Float? = null,
) = TextStyle(
    fontFamily = family,
    fontSize = size.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.em,
    lineHeight = if (lineHeightSp != null) lineHeightSp.sp else TextStyle.Default.lineHeight,
    fontFeatureSettings = if (tnum) "tnum" else null,
)

fun browserType(family: InterfaceFamily, scale: TextScale): BrowserType {
    val ui = family.family
    val s = scale.factor
    return BrowserType(
        display = sans(ui, 26 * s, 700, -0.025f),
        headline = sans(ui, 22 * s, 700, -0.02f),
        title = sans(ui, 19.5f * s, 600, -0.02f),
        body = sans(ui, 14.5f * s, 400, lineHeightSp = 20f * s),
        label = sans(ui, 14 * s, 500, lineHeightSp = 19f * s),
        value = sans(ui, 13.5f * s, 500, tnum = true),
        meta = sans(ui, 12f * s, 400, tnum = true, lineHeightSp = 16.5f * s),
        section = sans(ui, 11.5f * s, 600, 0.06f, tnum = true),
    )
}
