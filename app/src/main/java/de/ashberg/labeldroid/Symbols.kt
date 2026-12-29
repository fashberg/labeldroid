package de.ashberg.labeldroid

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Eigene Zeichen, die es bei den Material-Symbolen nicht gibt. */
object Symbols {
    private fun icon(name: String, filled: List<String> = emptyList(), lines: List<String> = emptyList()) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in filled) addPath(addPathNodes(p), fill = SolidColor(Color.Black))
            for (p in lines) addPath(addPathNodes(p), stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }.build()

    val Magnet by lazy { icon("Magnet", listOf(
        "M3 8.5 V13 A9 9 0 0 0 21 13 V8.5 H15 V13 A3 3 0 0 1 9 13 V8.5 Z", "M3 3 H9 V6.5 H3 Z", "M15 3 H21 V6.5 H15 Z")) }

    /** Hochkant oder quer mit Drehpfeil. */
    val TurnUpright by lazy { icon("TurnUpright", lines = listOf("M3 7 H12 V21 H3 Z", "M13 3 A7 7 0 0 1 20 10", "M17 8 L20 11 L23 8")) }
    val TurnFlat by lazy { icon("TurnFlat", lines = listOf("M3 12 H17 V21 H3 Z", "M20 9 A6.5 6.5 0 0 0 13.5 3.5 H11", "M13.5 1 L10.8 3.5 L13.5 6")) }

    /** Zeile oder Spalte: Pluszeichen auf der Seite, auf der eine neue entsteht, oder ein Kreuz zum Löschen. */
    val RowBelow by lazy { icon("RowBelow", lines = listOf("M3 3 H21 V10 H3 Z", "M12 3 V10", "M12 14 V21", "M8.5 17.5 H15.5")) }
    val RowAbove by lazy { icon("RowAbove", lines = listOf("M3 14 H21 V21 H3 Z", "M12 14 V21", "M12 3 V10", "M8.5 6.5 H15.5")) }
    val RowDelete by lazy { icon("RowDelete", lines = listOf("M2 6 H22 V18 H2 Z", "M9 9 L15 15", "M15 9 L9 15")) }
    val ColLeft by lazy { icon("ColLeft", lines = listOf("M14 3 H21 V21 H14 Z", "M14 12 H21", "M3 12 H10", "M6.5 8.5 V15.5")) }
    val ColRight by lazy { icon("ColRight", lines = listOf("M3 3 H10 V21 H3 Z", "M3 12 H10", "M14 12 H21", "M17.5 8.5 V15.5")) }
    val ColDelete by lazy { icon("ColDelete", lines = listOf("M6 2 H18 V22 H6 Z", "M9 9 L15 15", "M15 9 L9 15")) }

    val Circle by lazy { icon("Circle", lines = listOf("M3 12 A9 9 0 1 1 21 12 A9 9 0 1 1 3 12 Z")) }
    val Oval by lazy { icon("Oval", lines = listOf("M2 12 A10 6 0 1 1 22 12 A10 6 0 1 1 2 12 Z")) }
    val Rectangle by lazy { icon("Rectangle", lines = listOf("M2 6 H22 V18 H2 Z")) }
    val Triangle by lazy { icon("Triangle", lines = listOf("M12 4 L21.5 20 H2.5 Z")) }
}
