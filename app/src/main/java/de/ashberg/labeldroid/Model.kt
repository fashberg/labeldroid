package de.ashberg.labeldroid

import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONObject

/** 203 dpi, also 8 Druckpunkte pro Millimeter. Alle Koordinaten im Dokument sind Druckpunkte. */
const val DOTS_PER_MM = 8

/** Die Druckköpfe von D30, D11 und D110 sind 96 Punkte (12 mm) breit. */
const val HEAD_DOTS = 96

enum class Kind(@param:StringRes val label: Int) {
    TEXT(R.string.kind_text), QR(R.string.kind_qr), BARCODE(R.string.kind_barcode), IMAGE(R.string.kind_image), LINE(R.string.kind_line), RECT(R.string.kind_rect)
}

const val SYMBOL_FONT = "notoemoji"

enum class HAlign { LEFT, CENTER, RIGHT }
enum class VAlign { TOP, CENTER, BOTTOM }

data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val r get() = x + w
    val b get() = y + h
    val cx get() = x + w / 2
    val cy get() = y + h / 2
}

/**
 * x/y/w/h beschreiben die Box nach der Drehung um [rot] Viertel im Uhrzeigersinn. [tilt] dreht sie danach noch um ihre Mitte;
 * den sichtbaren Umriss liefert [box].
 */
data class Element(
    val id: Long,
    val kind: Kind,
    val x: Float = 0f,
    val y: Float = 0f,
    val w: Float = 0f,
    val h: Float = 0f,
    val rot: Int = 0,
    /** Zusätzliche Drehung in Grad im Uhrzeigersinn, -45 bis 45. */
    val tilt: Float = 0f,
    val text: String = "",
    val font: String = "sans",
    val size: Float = 40f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val align: HAlign = HAlign.CENTER,
    /** Weiß statt schwarz; bei Bildern: Weiße Stellen decken, statt durchsichtig zu sein. */
    val white: Boolean = false,
    val filled: Boolean = false,
    val stroke: Float = 3f,
    val ean: Boolean = false,
    val caption: Boolean = true,
    val image: String = "",
    val dither: Boolean = true,
    val threshold: Int = 128,
    /** Zierstil für Rahmen und Linien, siehe [Decor]. */
    val style: String = "",
    /** Unveränderter Vorlagentext: wird hervorgehoben und sperrt den Druck. */
    val placeholder: Boolean = false,
    /** Platz für den Inhalt. Texte mit maxH > 0 werden bei Änderungen automatisch eingepasst. */
    val maxW: Float = 0f,
    val maxH: Float = 0f,
    val maxSize: Float = 0f,
    /** Zeilenabstand als Vielfaches der Schriftgröße, 0 = wie es die Schrift vorsieht. */
    val lineGap: Float = 0f,
    /** Textkasten: w/h bestimmt der Benutzer, der Text bricht darin um und wird bis [maxSize] so groß wie möglich. */
    val boxed: Boolean = false,
    /** Lage des Textes im Textkasten. */
    val valign: VAlign = VAlign.CENTER,
    /** Texte der Elemente, auf die [text] verweist. Abgeleitet, siehe [Renderer.relink]; wird nicht gespeichert. */
    val refs: Map<Long, String> = emptyMap(),
) {
    /** Text mit eingesetzten Feldern und Verweisen. */
    fun expanded(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(), step: Int = 0) = Fields.expand(text, now, step, refs)
    val isSymbol get() = kind == Kind.TEXT && font == SYMBOL_FONT
    /** Lage ohne [tilt]. */
    val frame get() = Box(x, y, w, h)
    /** Umriss mit [tilt], an dem ausgerichtet und eingerastet wird. */
    val box: Box get() {
        if (tilt == 0f) return frame
        val a = Math.toRadians(tilt.toDouble())
        val c = kotlin.math.abs(kotlin.math.cos(a)).toFloat()
        val s = kotlin.math.abs(kotlin.math.sin(a)).toFloat()
        val bw = w * c + h * s
        val bh = w * s + h * c
        return Box(x + (w - bw) / 2, y + (h - bh) / 2, bw, bh)
    }
}

/** Papier im Drucker: einzelne Etiketten mit Lücken oder Endlosband, dessen Länge sich nach dem Inhalt richten kann. */
data class Paper(val lengthMm: Int, val tapeMm: Int, val endless: Boolean = false, val autoLength: Boolean = false)

data class Doc(
    val lengthMm: Int = 40,
    val tapeMm: Int = 12,
    val marginDots: Int = 8,
    val elements: List<Element> = emptyList(),
    val endless: Boolean = false,
    /** Nur bei Endlosband: Die Länge folgt dem Inhalt, siehe [Layout.fitLength]. */
    val autoLength: Boolean = false,
) {
    val paper get() = Paper(lengthMm, tapeMm, endless, autoLength)

    val w get() = lengthMm * DOTS_PER_MM
    /** Bedruckbare Höhe: höchstens so breit wie der Druckkopf. */
    val h get() = minOf(tapeMm * DOTS_PER_MM, HEAD_DOTS)
    val tapeDots get() = tapeMm * DOTS_PER_MM
    /** Links und rechts 1 mm mehr Rand als oben und unten, weil der Vorschub ungenauer ist als der Druckkopf. */
    val marginX get() = if (marginDots == 0) 0 else marginDots + DOTS_PER_MM
}

/** Trägt bei allen Elementen ein, worauf sie verweisen, ohne ihre Größe zu ändern. */
fun Doc.linked(): Doc {
    val texts = elements.associate { it.id to it.text }
    return copy(elements = elements.map { e -> Fields.links(e.text, texts).let { if (it == e.refs) e else e.copy(refs = it) } })
}

fun Doc.toJson(): String = JSONObject()
    .put("version", 1).put("lengthMm", lengthMm).put("tapeMm", tapeMm).put("marginDots", marginDots)
    .put("endless", endless).put("autoLength", autoLength)
    .put("elements", JSONArray(elements.map { e ->
        JSONObject()
            .put("id", e.id).put("kind", e.kind.name)
            .put("x", e.x.toDouble()).put("y", e.y.toDouble()).put("w", e.w.toDouble()).put("h", e.h.toDouble())
            .put("rot", e.rot).put("text", e.text).put("font", e.font).put("size", e.size.toDouble())
            .put("bold", e.bold).put("italic", e.italic).put("align", e.align.name)
            .put("white", e.white).put("filled", e.filled).put("stroke", e.stroke.toDouble())
            .put("ean", e.ean).put("caption", e.caption)
            .put("image", e.image).put("dither", e.dither).put("threshold", e.threshold)
            .put("style", e.style).put("placeholder", e.placeholder)
            .put("maxW", e.maxW.toDouble()).put("maxH", e.maxH.toDouble()).put("maxSize", e.maxSize.toDouble())
            .put("lineGap", e.lineGap.toDouble()).put("tilt", e.tilt.toDouble()).put("boxed", e.boxed).put("valign", e.valign.name)
    })).toString()

fun docFromJson(json: String): Doc {
    val o = JSONObject(json)
    val list = o.getJSONArray("elements")
    return Doc(
        lengthMm = o.getInt("lengthMm"), tapeMm = o.getInt("tapeMm"), marginDots = o.getInt("marginDots"),
        endless = o.optBoolean("endless"), autoLength = o.optBoolean("autoLength"),
        elements = (0 until list.length()).map { i ->
            val e = list.getJSONObject(i)
            fun f(key: String) = e.getDouble(key).toFloat()
            Element(
                id = e.getLong("id"), kind = Kind.valueOf(e.getString("kind")),
                x = f("x"), y = f("y"), w = f("w"), h = f("h"),
                rot = e.getInt("rot"), text = e.getString("text"), font = e.getString("font"), size = f("size"),
                bold = e.getBoolean("bold"), italic = e.getBoolean("italic"),
                align = HAlign.valueOf(e.getString("align")),
                white = e.getBoolean("white"), filled = e.getBoolean("filled"), stroke = f("stroke"),
                ean = e.getBoolean("ean"), caption = e.getBoolean("caption"),
                image = e.getString("image"), dither = e.getBoolean("dither"), threshold = e.getInt("threshold"),
                style = e.optString("style"), placeholder = e.optBoolean("placeholder"),
                maxW = e.optDouble("maxW", 0.0).toFloat(), maxH = e.optDouble("maxH", 0.0).toFloat(),
                maxSize = e.optDouble("maxSize", 0.0).toFloat(), lineGap = e.optDouble("lineGap", 0.0).toFloat(),
                tilt = e.optDouble("tilt", 0.0).toFloat(), boxed = e.optBoolean("boxed"),
                valign = VAlign.valueOf(e.optString("valign", VAlign.CENTER.name)),
            )
        },
    ).linked()
}
