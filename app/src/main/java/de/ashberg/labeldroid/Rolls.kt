package de.ashberg.labeldroid

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Bekannte Rollen: zu jedem Chip oder Barcode, den ein Drucker meldet, das von Hand gewählte Papier. Rollen derselben Sorte
 * melden beim Nelko denselben Chipinhalt und gelten damit alle als bekannt. Liegt in den Einstellungen der App, also auch in der Sicherung.
 */
class Rolls(private val prefs: SharedPreferences) {
    operator fun get(code: String): Paper? = prefs.getString(KEY + code, null)?.let(::read)
    operator fun set(code: String, p: Paper) = prefs.edit { putString(KEY + code, write(p)) }
    fun forget(code: String) = prefs.edit { remove(KEY + code) }

    companion object {
        private const val KEY = "label@"

        /** Länge und Breite, dahinter r = rund, e = Endlosband, a = Endlosband mit Länge nach Inhalt. */
        fun write(p: Paper) = "${p.lengthMm}x${p.tapeMm}" + if (p.endless) (if (p.autoLength) "xa" else "xe") else if (p.round) "xr" else ""

        fun read(s: String): Paper? {
            val m = Regex("(\\d{1,4})x(\\d{1,4})(?:x([rea]))?").matchEntire(s) ?: return null
            val (l, t, kind) = m.destructured
            return Paper(l.toInt(), t.toInt(), endless = kind == "e" || kind == "a", autoLength = kind == "a", round = kind == "r")
        }
    }
}
