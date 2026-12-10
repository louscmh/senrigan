package io.github.louscmh.senrigan.panel

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louscmh.senrigan.R

/** design/panel.md › Palette: dark, slightly blue-tinted greys. */
object PanelColors {
    /** Panel background; drawn at 95% opacity over the frozen screen. */
    val Background = Color(0xFF16171C)
    val BackgroundAlpha = 0.95f
    val Surface = Color(0xFF20222A)
    val SurfaceLow = Color(0xFF1D1E24)
    val Button = Color(0xFF2A2C35)
    val Tag = Color(0xFF3B3D48)
    val Border = Color(0xFF2F313B)
    val Snackbar = Color(0xFF2F3240)

    val Text = Color(0xFFECECF1)
    val TextSecondary = Color(0xFFC7C9D3)
    val TextMuted = Color(0xFF9A9CAA)
    val Reading = Color(0xFFB8BAC6)
    val Gloss = Color(0xFFE4E5EA)

    val Mined = Color(0xFF8FE39B)
    val MinedBg = Color(0xFF1E3427)
    val Jpdb = Color(0xFFF0D48A)
    val JpdbBg = Color(0xFF3A3420)
    val Link = Color(0xFF8AB4FF)
    val Keyword = Color(0xFF7DDC8A)
    val Handle = Color(0xFF4A4C57)
}

object PanelDimens {
    /** Default landscape panel width (design/panel.md › Palette). */
    val PanelWidth = 330.dp
    val Radius = 18.dp
    val SheetRadius = 22.dp
    val ButtonSize = 44.dp
}

/**
 * Fonts: Inter for UI text, downloaded through Google Play services (cached after the first use;
 * the system font until then and in JVM tests). Japanese uses the system font (Noto Sans CJK on
 * every Android) with a ja locale, so kanji get Japanese glyph shapes rather than Chinese ones.
 */
object PanelFonts {
    private val provider = GoogleFont.Provider(
        providerAuthority = "com.google.android.gms.fonts",
        providerPackage = "com.google.android.gms",
        certificates = R.array.com_google_android_gms_fonts_certs,
    )
    private val inter = GoogleFont("Inter")

    val Ui: FontFamily = FontFamily(
        Font(inter, provider, FontWeight.Normal),
        Font(inter, provider, FontWeight.Medium),
        Font(inter, provider, FontWeight.SemiBold),
    )

    private val ja = LocaleList("ja-JP")

    /** Japanese text: system font, ja glyph shapes. */
    fun japanese(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = PanelColors.Text, letterSpacing: Float = 0f) =
        TextStyle(fontSize = size.sp, fontWeight = weight, color = color, localeList = ja, letterSpacing = letterSpacing.sp)

    /** UI text (Inter), also with a ja locale: mixed lines (glosses with Japanese) keep ja glyphs. */
    fun ui(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = PanelColors.Text) =
        TextStyle(fontFamily = Ui, fontSize = size.sp, fontWeight = weight, color = color, localeList = ja)
}
