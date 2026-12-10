package io.github.louscmh.senrigan.panel

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The panel's stroke icons, drawn from the mockups' 24×24 SVG paths (design canvas). */
enum class PanelIcons(vararg val paths: String) {
    Close("M6 6l12 12M18 6L6 18"),
    Plus("M12 5v14M5 12h14"),
    /** Stacked cards with a plus: quick add to Anki. */
    QuickAdd(CARD, "M4 8v11a2 2 0 0 0 2 2h11M14.5 6.5v6M11.5 9.5h6"),
    /** Stacked cards with a check: already mined. */
    QuickAddMined(CARD, "M4 8v11a2 2 0 0 0 2 2h11M11.5 9.5l2.2 2.2 4-4.2"),
    ChevronRight("M9 6l6 6-6 6"),
    ChevronDown("M6 9l6 6 6-6"),
    ChevronLeft("M15 6l-6 6 6 6"),
    Check("M5 12.5l4.5 4.5L19 7.5"),
    /** Speaker with sound waves: word audio. */
    Speaker("M11 5L6 9H3v6h3l5 4V5z", "M15.5 8.5a5 5 0 0 1 0 7", "M18.5 5.5a9 9 0 0 1 0 13"),
    /** Speaker with a cross: no clip for this word. */
    SpeakerOff("M11 5L6 9H3v6h3l5 4V5z", "M16 9.5l5 5M21 9.5l-5 5"),
    Stop("M8 8h8v8H8z"),
    Eye("M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z", "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6"),
    /** Drag handle (two columns of dots; round caps draw each zero-length segment as a dot). */
    Grip("M9 6h.01M15 6h.01M9 12h.01M15 12h.01M9 18h.01M15 18h.01"),
    More("M12 5h.01M12 12h.01M12 19h.01"),
    /** Onboarding steps (the "First-run setup" mockup). */
    Access("M12 4a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3", "M5 9l7 1.5L19 9M12 10.5V15l-3 5M12 15l3 5"),
    Battery("M3 8h15a1 1 0 0 1 1 1v6a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1z", "M22 11v2M6 11h6"),
    Book("M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2z", "M4 19V5M8 7h7"),
    Cards("M8 3h12v12H8z", "M4 8v12h12M14 6.5v6M11 9.5h6"),
    Offline("M2 8.5a15 15 0 0 1 20 0M5.5 12a10 10 0 0 1 13 0M9 15.5a5 5 0 0 1 6 0M3 3l18 18"),
    /** Home tiles and the mining log (the "Home: FINAL" mockup). */
    Deck(CARD, "M4 8v11a2 2 0 0 0 2 2h11"),
    PanelLayout("M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M14 4v16"),
    Pickaxe("M10.3 2.3Q18.8 5.2 21.7 13.7", "M16.6 7.4L4.2 19.8"),
    /** Circled "i": the home title row's Setup & about button. */
    Info("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18", "M12 11v5.5M12 7.5h.01"),
    ;

    val vector: ImageVector by lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (d in paths) addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
    }
}

/** `rect x=8 y=3 w=13 h=13 rx=2` from the mockup, as a path. */
private const val CARD = "M10 3h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2z"

@Composable
fun PanelIcon(icon: PanelIcons, color: Color, sizeDp: Int, modifier: Modifier = Modifier) {
    Image(icon.vector, contentDescription = null, modifier.size(sizeDp.dp), colorFilter = ColorFilter.tint(color))
}
