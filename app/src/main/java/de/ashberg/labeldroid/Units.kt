package de.ashberg.labeldroid

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/** Anzeige und Eingabe von Maßen in Millimetern oder Zoll. Gerechnet und gespeichert wird immer in Millimetern. */
object Units {
    var inches by mutableStateOf(false)
    val sign get() = if (inches) "″" else "mm"

    /** Zahl ohne Einheit; zwei Stellen Zoll genügen, um den Millimeter wiederzufinden. 102 mm sind als 4 Zoll gemeint, nicht 4,02. */
    fun number(mm: Int): String {
        if (!inches) return "$mm"
        val whole = (mm / 25.4f).roundToInt()
        return if (whole > 0 && (whole * 25.4f).roundToInt() == mm) "$whole" else "%.2f".format(mm / 25.4f)
    }
    fun length(mm: Int) = if (inches) "${number(mm)}″" else "$mm mm"
    fun length(mm: Float, digits: Int = 1) = if (inches) "%.${maxOf(2, digits)}f″".format(mm / 25.4f) else "%.${digits}f mm".format(mm)

    /** Eingabe in ganzen Millimetern. */
    fun parse(text: String): Int? =
        if (inches) text.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }?.let { (it * 25.4f).roundToInt() } else text.toIntOrNull()
}
