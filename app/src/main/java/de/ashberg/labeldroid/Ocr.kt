package de.ashberg.labeldroid

import android.content.Context
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.IOException

/**
 * Texterkennung mit Tesseract, ganz auf dem Gerät. Die Sprachdaten liegen in `assets/tessdata` (ohne Wortlisten, siehe
 * `tools/tessdata.py`) und müssen als Dateien vorliegen; kopiert werden nur die gebrauchten.
 */
class Ocr(ctx: Context) : AutoCloseable {
    private val api = TessBaseAPI()

    init {
        // Nicht gesichert, sonst ginge Platz für Etiketten verloren.
        val root = File(ctx.noBackupFilesDir, "ocr"); val dir = File(root, "tessdata").apply { mkdirs() }
        val wanted = languages(ctx)
        for (l in wanted) {
            val f = File(dir, "$l.traineddata"); val size = ctx.assets.open("tessdata/$l.traineddata").use { it.available().toLong() }
            if (f.length() == size) continue
            val part = File(dir, "$l.part")
            ctx.assets.open("tessdata/$l.traineddata").use { s -> part.outputStream().use { s.copyTo(it) } }
            if (!part.renameTo(f)) throw IOException("Sprachdaten")
        }
        if (!api.init(root.path, wanted.joinToString("+"), TessBaseAPI.OEM_LSTM_ONLY)) { api.recycle(); throw IOException("Tesseract") }
        api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
        api.setVariable("user_defined_dpi", "300")
    }

    fun read(g: Gray): Read {
        api.setImage(g.px, g.w, g.h, 1, g.w)
        val text = api.utF8Text.orEmpty()
        return Read(text, if (text.isBlank()) 0 else api.meanConfidence())
    }

    override fun close() = api.recycle()

    companion object {
        private val DATA = mapOf("bg" to "bul", "de" to "deu", "en" to "eng", "fi" to "fin", "fr" to "fra", "hr" to "hrv", "hu" to "hun", "it" to "ita", "nb" to "nor", "no" to "nor", "nn" to "nor", "pl" to "pol", "es" to "spa", "sv" to "swe")

        /** Die Sprachen der App und des Geräts, dazu immer Englisch und bis zur dritten Deutsch und Französisch: Sie bringen die häufigsten Umlaute und Akzente mit. Englisch steht nie vorn, sonst würde aus ü leicht ii. */
        fun languages(ctx: Context): List<String> {
            val l = ctx.resources.configuration.locales
            val system = android.content.res.Resources.getSystem().configuration.locales
            val all = (0 until l.size()).map { l[it].language } + (0 until system.size()).map { system[it].language }
            return (all.mapNotNull { DATA[it] }.distinct().filter { it != "eng" }.take(2).let { own -> own + if (own.isEmpty()) listOf("deu", "eng", "fra") else listOf("eng", "deu", "fra") }).distinct().take(3)
        }
    }
}
