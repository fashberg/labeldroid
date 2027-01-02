package de.ashberg.labeldroid

import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONObject

/** 203 dpi, also 8 Druckpunkte pro Millimeter. Alle Koordinaten im Dokument sind Druckpunkte. */
const val DOTS_PER_MM = 8

/** Die Druckköpfe von D30, D11 und D110 sind 96 Punkte (12 mm) breit. */
const val HEAD_DOTS = 96

/** Die Druckköpfe von NIIMBOT B1 und B21 sowie Phomemo M110 und M120: 48 mm. */
const val WIDE_DOTS = 384

/** Der Druckkopf des Phomemo M220: 72 mm. */
const val BROAD_DOTS = 576

/** Versanddrucker Phomemo PM-241-BT, D450BT, D520-BT, PL50E und M421: 102 mm. */
const val SHIP_DOTS = 816

/** Breite des Druckkopfs, für den ein Etikett dieser Bandbreite gedacht ist. */
fun headDots(tapeMm: Int) = if (tapeMm > Layout.BROAD.last) SHIP_DOTS else if (tapeMm > Layout.WIDE.last) BROAD_DOTS else if (isWide(tapeMm)) WIDE_DOTS else HEAD_DOTS

/** Weiter lässt sich ein Text nicht biegen, sonst treffen sich Anfang und Ende. */
const val MAX_BEND = 330f

/** Etiketten über 16 mm Breite passen nur in Drucker mit breitem Kopf. */
fun isWide(tapeMm: Int) = tapeMm > Layout.NARROW.last

/** Maße, wie sie auf der Packung stehen: schmale Etiketten Länge × Breite, breite Breite × Länge. */
fun sizeText(lengthMm: Int, tapeMm: Int, round: Boolean = false) = if (round && lengthMm == tapeMm) "Ø ${Units.number(tapeMm)}" else if (isWide(tapeMm)) "${Units.number(tapeMm)} × ${Units.number(lengthMm)}" else "${Units.number(lengthMm)} × ${Units.number(tapeMm)}"
fun sizeUnit(lengthMm: Int, tapeMm: Int, round: Boolean = false) = sizeText(lengthMm, tapeMm, round) + if (Units.inches) Units.sign else " ${Units.sign}"

enum class Kind(@param:StringRes val label: Int) {
    TEXT(R.string.kind_text), QR(R.string.kind_qr), BARCODE(R.string.kind_barcode), IMAGE(R.string.kind_image), LINE(R.string.kind_line), RECT(R.string.kind_rect), TABLE(R.string.kind_table)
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
    /** Schwarzer Hintergrund bei Texten, [BACK] Punkte größer als der Text; sonst sind sie durchsichtig. In Tabellen gilt [Cell.back]. */
    val back: Boolean = false,
    val filled: Boolean = false,
    val stroke: Float = 3f,
    /** Bei [Kind.BARCODE]: Art der Striche. */
    val bars: Code1D = Code1D.CODE_128,
    val caption: Boolean = true,
    /** Die Nummer steht über statt unter den Strichen. */
    val above: Boolean = false,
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
    /** Bei [Kind.QR]: Art des Codes und Stärke der Fehlerkorrektur, -1 = automatisch, siehe [Code2D]. */
    val code: Code2D = Code2D.QR,
    val level: Int = -1,
    /** Bogenschrift: Winkel in Grad, den die längste Zeile überspannt. Über 0 wölbt sie sich nach oben, unter 0 nach unten. */
    val bend: Float = 0f,
    /** Unterstrichene und durchgestrichene Stellen in [text]. */
    val underline: List<Span> = emptyList(),
    val strike: List<Span> = emptyList(),
    /** Fette und kursive Stellen, solange nicht der ganze Text [bold] oder [italic] ist. */
    val boldIn: List<Span> = emptyList(),
    val italicIn: List<Span> = emptyList(),
    val superscript: List<Span> = emptyList(),
    val subscript: List<Span> = emptyList(),
    /** Aufbau bei [Kind.TABLE]; die Texte der Zellen stehen in [text], siehe [grid]. */
    val table: Table? = null,
) {
    /** Stellen mit dem Merkmal [m]. */
    fun marks(m: Mark): List<Span> {
        fun all() = if (text.isEmpty()) emptyList() else listOf(Span(0, text.length))
        return when (m) {
            Mark.BOLD -> if (bold) all() else boldIn
            Mark.ITALIC -> if (italic) all() else italicIn
            Mark.UNDERLINE -> underline
            Mark.STRIKE -> strike
            Mark.SUPER -> superscript
            Mark.SUB -> subscript
        }
    }

    fun withMarks(m: Mark, marks: List<Span>): Element {
        val all = Marks.covers(marks, 0, text.length)
        return when (m) {
            Mark.BOLD -> copy(bold = all, boldIn = if (all) emptyList() else marks)
            Mark.ITALIC -> copy(italic = all, italicIn = if (all) emptyList() else marks)
            Mark.UNDERLINE -> copy(underline = marks)
            Mark.STRIKE -> copy(strike = marks)
            Mark.SUPER -> copy(superscript = marks)
            Mark.SUB -> copy(subscript = marks)
        }
    }

    private val spans get() = listOf(underline, strike, boldIn, italicIn, superscript, subscript)
    fun sameMarks(o: Element) = spans == o.spans
    /** Ob ein Teil des Textes anders gesetzt wird als der Rest. */
    val mixed get() = boldIn.isNotEmpty() || italicIn.isNotEmpty() || superscript.isNotEmpty() || subscript.isNotEmpty()

    fun mapMarks(f: (List<Span>) -> List<Span>) = if (spans.all { it.isEmpty() }) this else
        copy(underline = f(underline), strike = f(strike), boldIn = f(boldIn), italicIn = f(italicIn), superscript = f(superscript), subscript = f(subscript))

    /** Text mit eingesetzten Feldern und Verweisen. */
    fun expanded(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(), step: Int = 0) = Fields.expand(text, now, step, refs)
    val ean get() = bars == Code1D.EAN_13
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
data class Paper(
    val lengthMm: Int, val tapeMm: Int, val endless: Boolean = false, val autoLength: Boolean = false,
    /** Leserichtung quer zum Band, siehe [Doc.upright]. */
    val upright: Boolean = isWide(tapeMm),
    val round: Boolean = false,
)

data class Doc(
    val lengthMm: Int = 40,
    val tapeMm: Int = 12,
    val marginDots: Int = 8,
    val elements: List<Element> = emptyList(),
    val endless: Boolean = false,
    /** Nur bei Endlosband: Die Länge folgt dem Inhalt, siehe [Layout.fitLength]. */
    val autoLength: Boolean = false,
    /**
     * Gelesen wird quer zum Band: x läuft über die Bandbreite, y in Vorschubrichtung. Alle Maße und Koordinaten gelten in
     * Leserichtung; erst [Renderer.raster] dreht das Bild für den Drucker.
     */
    val upright: Boolean = false,
    /** Rund, bei ungleichen Maßen oval. Gedruckt wird nur innerhalb der Rundung. */
    val round: Boolean = false,
    /** Auf dem Kopf gelesen: Ansicht und Koordinaten sind um 180° gedreht, [Renderer.raster] macht es rückgängig. */
    val flipped: Boolean = false,
) {
    val paper get() = Paper(lengthMm, tapeMm, endless, autoLength, upright, round)
    val wide get() = isWide(tapeMm)

    /** Breite des Druckkopfs, für den das Etikett gedacht ist. */
    val head get() = headDots(tapeMm)
    private val lengthDots get() = lengthMm * DOTS_PER_MM
    /** Quer zum Band bedruckbar: höchstens so breit wie der Druckkopf. */
    private val across get() = minOf(tapeMm * DOTS_PER_MM, head)

    /** Bedruckbare Fläche in Leserichtung. */
    val w get() = if (upright) across else lengthDots
    val h get() = if (upright) lengthDots else across
    /** Das ganze Etikett samt Streifen, die der Druckkopf nicht erreicht. */
    val paperW get() = if (upright) tapeMm * DOTS_PER_MM else w
    val paperH get() = if (upright) h else tapeMm * DOTS_PER_MM

    /** In Vorschubrichtung 1 mm mehr Rand als quer dazu, weil der Vorschub ungenauer ist als der Druckkopf. */
    private val feedMargin get() = if (marginDots == 0) 0 else marginDots + DOTS_PER_MM
    val marginX get() = if (upright) marginDots else feedMargin
    val marginY get() = if (upright) feedMargin else marginDots

    /** Dasselbe Etikett auf dem Kopf gelesen: Der Ausdruck bleibt gleich, nur die Ansicht dreht sich um 180°. */
    fun overhead(to: Boolean): Doc =
        if (to == flipped) this else copy(flipped = to, elements = elements.map { it.copy(x = w - it.x - it.w, y = h - it.y - it.h, rot = (it.rot + 2) % 4) })

    /** Wie [overhead] ohne Änderung des Ausdrucks, aber um 90°: quer oder hoch gelesen. */
    fun turned(to: Boolean): Doc {
        if (to == upright) return this
        return copy(upright = to, elements = elements.map { e ->
            if (to) e.copy(x = h - e.y - e.h, y = e.x, w = e.h, h = e.w, rot = (e.rot + 1) % 4)
            else e.copy(x = e.y, y = w - e.x - e.w, w = e.h, h = e.w, rot = (e.rot + 3) % 4)
        })
    }
}

/**
 * Nummer für ein neues Element. Nummern gelöschter Elemente, auf die noch verwiesen wird, bleiben gesperrt: Sonst zeigte
 * der Verweis plötzlich auf etwas anderes.
 */
fun Doc.nextId(): Long = maxOf(elements.maxOfOrNull { it.id } ?: 0, elements.flatMap { Fields.find(it.text) }.mapNotNull { it.link?.first }.filter { it < 1_000_000_000L }.maxOrNull() ?: 0) + 1

/** Trägt bei allen Elementen ein, worauf sie verweisen, ohne ihre Größe zu ändern. */
fun Doc.linked(): Doc {
    val texts = elements.associate { it.id to it.text }
    return copy(elements = elements.map { e -> Fields.links(e.text, texts).let { if (it == e.refs) e else e.copy(refs = it) } })
}

fun Doc.toJson(): String = JSONObject()
    .put("version", 1).put("lengthMm", lengthMm).put("tapeMm", tapeMm).put("marginDots", marginDots)
    .put("endless", endless).put("autoLength", autoLength).put("upright", upright).put("round", round).apply { if (flipped) put("flipped", true) }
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
            .apply {
                if (e.back) put("back", true)
                if (e.above) put("above", true)
                // „ean“ bleibt für ältere Fassungen der App.
                if (e.bars != Code1D.CODE_128 && !e.ean) put("bars", e.bars.name)
                if (e.table != null) put("table", e.table.toJson())
                if (e.code != Code2D.QR) put("code", e.code.name)
                if (e.level >= 0) put("level", e.level)
                if (e.bend != 0f) put("bend", e.bend.toDouble())
                if (e.underline.isNotEmpty()) put("underline", Marks.toJson(e.underline))
                if (e.strike.isNotEmpty()) put("strike", Marks.toJson(e.strike))
                if (e.boldIn.isNotEmpty()) put("boldIn", Marks.toJson(e.boldIn))
                if (e.italicIn.isNotEmpty()) put("italicIn", Marks.toJson(e.italicIn))
                if (e.superscript.isNotEmpty()) put("superscript", Marks.toJson(e.superscript))
                if (e.subscript.isNotEmpty()) put("subscript", Marks.toJson(e.subscript))
            }
    })).toString()

/** Rand des schwarzen Hintergrunds um einen Text. */
const val BACK = 4f

fun docFromJson(json: String): Doc {
    val o = JSONObject(json)
    val list = o.getJSONArray("elements")
    return Doc(
        lengthMm = o.getInt("lengthMm"), tapeMm = o.getInt("tapeMm"), marginDots = o.getInt("marginDots"),
        endless = o.optBoolean("endless"), autoLength = o.optBoolean("autoLength"),
        upright = o.optBoolean("upright"), round = o.optBoolean("round"), flipped = o.optBoolean("flipped"),
        elements = (0 until list.length()).map { i ->
            val e = list.getJSONObject(i)
            fun f(key: String) = e.getDouble(key).toFloat()
            Element(
                id = e.getLong("id"), kind = Kind.valueOf(e.getString("kind")),
                x = f("x"), y = f("y"), w = f("w"), h = f("h"),
                rot = e.getInt("rot"), text = e.getString("text"), font = e.getString("font"), size = f("size"),
                bold = e.getBoolean("bold"), italic = e.getBoolean("italic"),
                align = HAlign.valueOf(e.getString("align")),
                white = e.getBoolean("white"), back = e.optBoolean("back"), filled = e.getBoolean("filled"), stroke = f("stroke"),
                bars = if (e.getBoolean("ean")) Code1D.EAN_13 else Code1D.valueOf(e.optString("bars", Code1D.CODE_128.name)), caption = e.getBoolean("caption"), above = e.optBoolean("above"),
                image = e.getString("image"), dither = e.getBoolean("dither"), threshold = e.getInt("threshold"),
                style = e.optString("style"), placeholder = e.optBoolean("placeholder"),
                maxW = e.optDouble("maxW", 0.0).toFloat(), maxH = e.optDouble("maxH", 0.0).toFloat(),
                maxSize = e.optDouble("maxSize", 0.0).toFloat(), lineGap = e.optDouble("lineGap", 0.0).toFloat(),
                tilt = e.optDouble("tilt", 0.0).toFloat(), boxed = e.optBoolean("boxed"),
                valign = VAlign.valueOf(e.optString("valign", VAlign.CENTER.name)),
                code = Code2D.valueOf(e.optString("code", Code2D.QR.name)), level = e.optInt("level", -1), bend = e.optDouble("bend", 0.0).toFloat(),
                underline = Marks.fromJson(e.optJSONArray("underline"), e.getString("text").length),
                strike = Marks.fromJson(e.optJSONArray("strike"), e.getString("text").length),
                boldIn = Marks.fromJson(e.optJSONArray("boldIn"), e.getString("text").length),
                italicIn = Marks.fromJson(e.optJSONArray("italicIn"), e.getString("text").length),
                superscript = Marks.fromJson(e.optJSONArray("superscript"), e.getString("text").length),
                subscript = Marks.fromJson(e.optJSONArray("subscript"), e.getString("text").length),
                table = e.optJSONObject("table")?.let(Table::fromJson),
            )
        },
    ).linked()
}
