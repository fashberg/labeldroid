package de.ashberg.labeldroid

import kotlin.math.max

/** Eingebaute Vorlage. */
class Template(val name: String, val category: Int, val doc: Doc)

/**
 * 100 Vorlagen, die für jede Etikettgröße eigens gesetzt werden: Schmale Etiketten bekommen einen anderen Aufbau
 * als breite, Ornamente behalten ihre Form. Was auf einer Größe nicht lesbar wäre, wird dort weggelassen.
 * Texte, die mit „~“ beginnen, sind Platzhalter und müssen vor dem Drucken geändert werden; „#“ heißt: nicht übersetzen.
 */
object Templates {
    val OFFICE = R.string.cat_office
    val PARTY = R.string.cat_party
    val PERSONAL = R.string.cat_personal
    val XMAS = R.string.cat_xmas
    val JAR = R.string.cat_jar
    val CABLE = R.string.cat_cable
    /** Nur für breite Etiketten. */
    val SHIPPING = R.string.cat_shipping
    val CATEGORIES = listOf(SHIPPING, OFFICE, CABLE, PERSONAL, PARTY, XMAS, JAR)

    fun build(r: Renderer, lang: String, lengthMm: Int, tapeMm: Int, round: Boolean = false): List<Template> =
        Doc(lengthMm, tapeMm, upright = isWide(tapeMm), round = round).let { d -> special(r, lang, d).flatMap { it.out } + Builder(r, lang, d).apply { all() }.out }

    /** Vorlagen für Versandetiketten, hoch und quer. */
    private fun special(r: Renderer, lang: String, d: Doc) =
        if (TemplatesShip.fits(d)) listOf(true, false).map { up -> Builder(r, lang, d.copy(upright = up)).apply { TemplatesShip(this).all() } } else emptyList()

    /** Vorlagentexte ohne Übersetzung; der Gerätetest erwartet eine leere Liste. */
    fun untranslated(r: Renderer, lang: String = "en"): Set<String> =
        listOf(Doc(), Doc(50, 50, upright = true), Doc(50, 50, upright = true, round = true)).flatMapTo(mutableSetOf()) { d -> Builder(r, lang, d).apply { all() }.missing } +
            special(r, lang, Doc(152, 102, upright = true)).flatMap { it.missing }

    /** Englisch steht im Programm, die übrigen Sprachen in assets/templates: je Zeile der deutsche Text, ein Tabulator, die Übersetzung. */
    private fun texts(r: Renderer, lang: String): Map<String, String> = if (lang == "en") TemplatesEn.TEXTS else
        r.assets.open("templates/$lang.txt").bufferedReader().useLines { l -> l.filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') } }

    /** Ersatz für Schriften ohne Buchstaben wie ć, ł oder ő; sonst mischt Android Zeichen einer anderen Schrift hinein. */
    private val CENTRAL = mapOf(
        "bubblegumsans" to "patrickhand", "schoolbell" to "patrickhand", "chewy" to "bangers", "fredoka" to "comfortaa", "sniglet" to "comfortaa",
        "mountainsofchristmas" to "merienda", "niconne" to "courgette", "satisfy" to "courgette", "permanentmarker" to "kalam",
        "rye" to "alfaslabone", "tangerine" to "greatvibes",
    )

    /** Dasselbe für Kyrillisch, das nur wenige der Schriften haben. */
    private val CYRILLIC = listOf(
        "greatvibes" to "allura alexbrush parisienne tangerine petitformalscript sacramento dancingscript",
        "lobster" to "satisfy courgette kaushanscript grandhotel niconne yesteryear berkshireswash merienda",
        "caveat" to "patrickhand kalam indieflower schoolbell permanentmarker",
        "pacifico" to "chewy bubblegumsans bangers",
        "amaticsc" to "mountainsofchristmas",
        "comfortaa" to "fredoka sniglet righteous monoton",
        "playfairdisplay" to "librebaskerville cinzel cinzeldecorative abrilfatface limelight uncialantiqua zillaslab rye alfaslabone",
        "hack" to "specialelite courierprime",
        "pressstart2p" to "vt323",
        "montserrat" to "poppins josefinsans quicksand",
        "oswald" to "archivonarrow barlowcondensed bebasneue anton staatliches",
    ).flatMap { (to, from) -> from.split(" ").map { it to to } }.toMap()

    /** Kleinste Schrift in Punkten, die gedruckt noch gut lesbar ist (gut 1,3 mm). */
    const val MIN_SIZE = 11f

    /** Inventarvorlage: „[label] [value]“ steht als Text da, der Code hängt den Wert an [address]. */
    internal class Stock(val name: String, val label: String, val value: String, val below: String, val third: String, val address: String)
    internal val STOCK = listOf(
        Stock("Produkt mit QR", "Produkt:", "4711", "~Bezeichnung", "~Hersteller", "https://example.com/product/"),
        Stock("Inventar mit QR", "Inventar-Nr.:", "{counter:0001}", "~Eigentum von …", "~Standort", "https://example.com/inventory/"),
        Stock("Gerät mit QR", "Seriennr.:", "SN-12345", "~Gerät", "~Standort", "https://example.com/device/"),
        Stock("Lagerplatz mit QR", "Lagerplatz:", "A-01-03", "~Inhalt", "~Menge", "https://example.com/storage/"),
    )

    /** Kunstvolle Etiketten; [bend] und [line] gelten nur, wo genug Platz ist. */
    internal class Ornate(val name: String, val frame: String, val top: String, val main: String, val last: String, val font: String, val small: String,
        val line: String, val bend: Float = 0f, val bold: Boolean = false)
    internal val ORNATE = listOf(
        Ornate("Feigensenf", "filigree", "Hausgemacht", "Feigensenf", "~Füllmenge", "berkshireswash", "zillaslab", "knot"),
        Ornate("Rosmarin", "acanthus", "Getrocknete Kräuter", "Rosmarin", "~Füllmenge", "cinzel", "josefinsans", "leaf", 70f, true),
        Ornate("Olivenöl", "victorian", "Kalt gepresst", "Olivenöl", "~Füllmenge", "limelight", "poiretone", "leaf", 55f),
        Ornate("Lavendelseife", "acanthus", "Handgemachte Seife", "Lavendel", "~Datum", "greatvibes", "cinzel", "swirl"),
        Ornate("Duftkerze", "filigree", "Duftkerze", "Vanille & Zimt", "~Brenndauer", "cinzeldecorative", "josefinsans", "diamond", 0f, true),
        Ornate("Rosen-Badesalz", "victorian", "Badesalz", "Rosenblüten", "~Füllmenge", "parisienne", "playfairdisplay", "knot"),
        Ornate("Meersalz", "filigree", "Grobes", "Meersalz", "~Füllmenge", "uncialantiqua", "zillaslab", "knot", 45f),
        Ornate("Trinkschokolade", "acanthus", "Feine", "Trinkschokolade", "~Füllmenge", "lobster", "raleway", "swirl"),
        Ornate("Hauslikör", "victorian", "Nach altem Rezept", "Hauslikör", "~Jahrgang", "rye", "specialelite", "diamond", 50f),
        Ornate("Aus eigener Ernte", "acanthus", "Aus eigener Ernte", "~Sorte", "~Jahrgang", "abrilfatface", "courgette", "leaf"),
    )
    private const val INSET = 4f

    internal class Builder(val r: Renderer, val lang: String, val base: Doc) {
        /** Seitlicher Rand; alle x-Werte zählen ab dort. */
        private val side = if (base.w < 220) 5 else 9
        private val W = base.w - 2 * side
        private val v = base.h / 96f
        private val narrow = base.w < 220
        private val short = base.w < 280
        private val wide = base.w >= 480

        val missing = mutableSetOf<String>()
        private val letters = when (lang) { "bg" -> CYRILLIC; "hr", "hu", "pl" -> CENTRAL; else -> emptyMap() }
        private val texts = if (lang == "de") emptyMap() else texts(r, lang)

        private fun tr(s: String): String {
            if (s.startsWith("#")) return s.drop(1)
            if (lang == "de" || Fields.hasLink(s)) return s
            texts[s]?.let { return it }
            if (s.any { it.isLetter() }) missing += s
            return s
        }

        val out = mutableListOf<Template>()
        var cat = 0
        private val els = mutableListOf<Element>()

        private fun add(e: Element) {
            var x = e.x + side
            var w = e.w
            if (e.filled) { // Schwarze Flächen am Rand laufen bis zur Etikettkante durch.
                if (e.x <= 0f) { x = 0f; w += side }
                if (e.x + e.w >= W) w += side
            }
            els += framed(e.copy(id = els.size + 1L, x = x, w = w))
        }

        fun t(name: String, frame: String? = null, stroke: Float = 3f, f: () -> Unit) {
            els.clear()
            if (frame != null) add(Element(0, Kind.RECT, 3f, 3f, W - 6f, base.h - 6f, style = frame, stroke = stroke))
            f()
            val legible = els.all {
                (it.kind != Kind.TEXT || it.size >= MIN_SIZE) &&
                    ((it.kind != Kind.QR && it.kind != Kind.BARCODE) || (r.moduleDots(it) ?: 0) >= 2)
            }
            val title = tr(name)
            if (legible) out += Template(title, cat, base.copy(elements = els.toList()))
        }

        /** Text, so groß wie möglich in den Kasten x/y/w/h gesetzt. Höhen beziehen sich auf 96 Punkte. */
        fun txt(
            s: String, font: String, x: Int, y: Int, w: Int, h: Int,
            align: HAlign = HAlign.CENTER, bold: Boolean = false, white: Boolean = false, rot: Int = 0,
        ) {
            val bh = h * v
            val text = tr(s.removePrefix("~"))
            val e = r.fitInto(
                Element(0, Kind.TEXT, text = text, refs = links(text), rot = rot, font = letters[font] ?: font, bold = bold, white = white, align = align),
                w.toFloat(), bh, max(90f, 90 * v))
            add(e.copy(
                x = when (align) { HAlign.LEFT -> x.toFloat(); HAlign.CENTER -> x + (w - e.w) / 2; HAlign.RIGHT -> x + w - e.w },
                y = y * v + (bh - e.h) / 2,
                placeholder = s.startsWith("~"), maxW = w.toFloat(), maxH = bh, maxSize = e.size))
        }

        /** Bausteine für [TemplatesLarge]: Text und Code in passender Größe, noch ohne Platz. */
        fun fit(s: String, font: String, bold: Boolean, white: Boolean, w: Float, h: Float, bend: Float = 0f, cap: Float = h * 1.6f): Element {
            val text = tr(s.removePrefix("~"))
            val e = r.fitInto(Element(0, Kind.TEXT, text = text, bend = bend, font = letters[font] ?: font, bold = bold, white = white), w, h, cap)
            return e.copy(placeholder = s.startsWith("~"), maxW = w, maxH = h, maxSize = e.size)
        }
        /** Text aus übersetzter Bezeichnung und Beispielwert: „Produkt: 4711“. */
        fun labelled(label: String, value: String, font: String, w: Float, h: Float): Element {
            val e = r.fitInto(Element(0, Kind.TEXT, text = "${tr(label)} $value", font = letters[font] ?: font, bold = true), w, h, h * 1.6f)
            return e.copy(maxW = w, maxH = h, maxSize = e.size)
        }
        /** Code mit einer Adresse, die das hinter der Bezeichnung [label] Stehende aus dem Element [id] übernimmt. */
        fun lookup(address: String, id: Long, label: String, k: Float): Element {
            val text = address + "{field:$id,${tr(label).length + 2}}"
            return r.fitSize(Element(0, Kind.QR, w = k, h = k, text = text, refs = links(text), maxW = k))
        }
        /** Strichcode mit der Nummer, die im Element [id] hinter [label] steht. */
        fun number(id: Long, label: String, w: Float, h: Float): Element {
            val text = "{field:$id,${tr(label).length + 2}}"
            return r.fitSize(Element(0, Kind.BARCODE, w = w, h = h, text = text, refs = links(text), maxW = w, caption = false))
        }
        /** Code mit [text], der auf andere Elemente verweist. */
        fun mirror(kind: Kind, text: String, w: Float, h: Float): Element =
            r.fitSize(Element(0, kind, w = w, h = h, text = text, refs = links(text), maxW = w, maxH = if (kind == Kind.QR) h else 0f, caption = false))
        fun word(s: String) = tr(s)
        fun letters(font: String) = letters[font] ?: font
        val next get() = els.size + 1L
        fun fitLine(style: String, w: Float, stroke: Float) = r.fitSize(Element(0, Kind.LINE, w = w, style = style, stroke = stroke))

        fun code(content: String, k: Float) = r.fitSize(Element(0, Kind.QR, w = k, h = k, text = content, placeholder = true, maxW = k))
        fun put(e: Element) { els += framed(e.copy(id = els.size + 1L)) }

        /** Erreicht der Kopf die Seitenränder nicht, bekommen schwarze Flächen ringsum denselben weißen Rand. */
        val edge = if (base.wide && base.paperW > base.w) INSET + (base.paperW - base.w) / 2f else 0f
        private fun framed(e: Element): Element {
            if (edge == 0f || e.kind != Kind.RECT || !e.filled || e.style != "") return e
            var (x, y, r, b) = listOf(max(e.x, INSET), max(e.y, edge), minOf(e.x + e.w, base.w - INSET), minOf(e.y + e.h, base.h - edge))
            if (base.round) {
                // Ein Band endet dort, wo es den weißen Ring erreicht.
                val d = max(kotlin.math.abs(y - base.h / 2f), kotlin.math.abs(b - base.h / 2f)) / (base.h / 2f - edge)
                val half = (base.paperW / 2f - edge) * kotlin.math.sqrt(max(0f, 1 - d * d))
                x = max(x, base.w / 2f - half); r = minOf(r, base.w / 2f + half)
            }
            return e.copy(x = x, y = y, w = r - x, h = b - y)
        }
        fun template(name: String, f: () -> Unit) = t(name, null, f = f)

        fun all() {
            if (base.round) return TemplatesLarge(this).circular()
            if (base.wide) TemplatesLarge(this).rectangular() else small()
            // Für Versandetiketten passt das für schmales Band Entworfene nicht, dafür gibt es TemplatesShip.
            if (TemplatesShip.fits(base)) return
            if (!base.wide) { inventory(); ornate() }
            office(); cables(); party(); xmas(); jars()
        }

        /** Inventar für schmale Etiketten: Der Code öffnet die Adresse mit der Nummer, die daneben steht. */
        private fun inventory() {
            cat = OFFICE
            for (i in STOCK) {
                t(i.name) { stock(i, full, listOf(i.below)) }
                t(variant(i.name, "3 Zeilen")) { stock(i, full, listOf(i.below, i.third)) }
                t(variant(i.name, "klein")) { stock(i, 78 * v, listOf(i.below)) }
            }
        }

        /** Seitenlänge eines Codes, der die ganze Höhe des Etiketts nutzt. */
        private val full = base.h - 8f
        fun variant(name: String, kind: String) = "#${tr(name)}, ${tr(kind)}"

        private fun stock(i: Stock, k: Float, more: List<String>) {
            val big = k == full
            val x = k + if (narrow) 6 else if (big) 14 else 20
            val tw = W - x - if (narrow) 0 else 4
            val rows = if (more.size == 1) listOf(10f to 38f, 56f to 28f) else listOf(6f to 32f, 41f to 23f, 68f to 22f)
            val (y, h) = rows[0]
            val e = labelled(i.label, i.value, "archivonarrow", tw, h * v)
            add(e.copy(x = x, y = y * v + (h * v - e.h) / 2, align = HAlign.LEFT))
            val id = els.size.toLong()
            for ((n, s) in more.withIndex()) txt(s, "archivonarrow", x.toInt(), rows[n + 1].first.toInt(), tw.toInt(), rows[n + 1].second.toInt(), HAlign.LEFT)
            val q = lookup(i.address, id, i.label, k)
            add(q.copy(x = (if (big) 0 else 4) + (k - q.w) / 2, y = (base.h - q.h) / 2))
        }

        /** Schmuckrahmen für schmale Etiketten. */
        private fun ornate() {
            cat = JAR
            for (o in ORNATE) t(o.name, o.frame, 2f) {
                val m = if (o.frame == "filigree") 38 else 46
                if (narrow) { ptxt(o.main, o.font, 48, 22, 224, 32, bold = o.bold); ptxt(o.last, o.small, 60, 60, 200, 17) }
                else { ptxt(o.top, o.small, m + 12, 13, 296 - 2 * m, 16); ptxt(o.main, o.font, m, 33, 320 - 2 * m, 30, bold = o.bold); ptxt(o.last, o.small, m + 12, 67, 296 - 2 * m, 16) }
            }
        }

        /** Persönliches und Herzliches für schmale Etiketten; breite haben dafür eigene Entwürfe. */
        private fun small() {
            cat = PERSONAL
            t("Dieses Buch gehört", "curls") { left("📚", "Dieses Buch gehört", "~Name", "dancingscript", "playfairdisplay") }
            t("Dies gehört", "round") { left("⭐", "Dies gehört", "~Name", "fredoka") }
            t("Eigentum von") { band("Eigentum von", "~Name", "oswald") }
            t("Handgemacht von", "scallop") { left("🧶", "Handgemacht von", "~Name", "satisfy") }
            t("Schulheft", "round") { split("~Name", "~Fach", "", "patrickhand") }
            t("Brotdose", "dots") { left("🍎", "Brotdose von", "~Name", "sniglet") }
            t("Fahrrad", "corners") { left("🚲", "Fahrrad von", "~Name", "righteous") }
            t("Haustier", "round") { both("🐾", "🐾", "~Name", "~Telefon", "fredoka") }
            cat = PARTY
            t("Valentinstag", "dots") { both("❤", "❤", "Alles Liebe", "~Name", "dancingscript") }
            t("Ich liebe dich") { block("❤", "Ich liebe dich", "~Name", "pacifico") }
            t("Jahrestag", "deco") { both("🥂", "❤", "Zum Jahrestag", "~Name & Name", "limelight", "poiretone") }
            t("Hochzeit", "curls") { both("💍", "💍", "~Name & Name", "~Datum", "greatvibes", "cinzel") }
            t("Geburt", "scallop") { left("👶", "Willkommen", "~Name", "bubblegumsans") }
            t("Taufe", "vintage") { split("Zur Taufe", "~Name", "swirl", "petitformalscript") }
            t("Dankeschön", "scallop") { left("🌸", "Danke!", "~Name", "pacifico") }
        }

        private fun links(text: String) = Fields.links(text, els.associate { it.id to it.text })

        fun sym(s: String, x: Int, y: Int, w: Int, h: Int, white: Boolean = false) =
            txt(s, SYMBOL_FONT, x, y, w, h, bold = true, white = white)

        /** Zierlinie, mittig auf dem Etikett. */
        fun line(style: String, y: Int, w: Int) {
            val e = r.fitSize(Element(0, Kind.LINE, w = w.toFloat(), style = style, stroke = 2f))
            add(e.copy(x = (W - e.w) / 2, y = y * v - e.h / 2))
        }

        fun black(x: Int, y: Int, w: Int, h: Int) =
            add(Element(0, Kind.RECT, x.toFloat(), y * v, w.toFloat(), h * v, filled = true))

        // Für frei gesetzte Vorlagen: x und w gelten für 320 Punkte Länge und werden anteilig umgerechnet.
        private fun p(x: Int) = x * W / 320

        fun ptxt(
            s: String, font: String, x: Int, y: Int, w: Int, h: Int,
            align: HAlign = HAlign.CENTER, bold: Boolean = false, white: Boolean = false,
        ) = txt(s, font, p(x), y, p(w), h, align, bold, white)

        fun psym(s: String, x: Int, y: Int, w: Int, h: Int, white: Boolean = false) = sym(s, p(x), y, p(w), h, white)

        // Grundlayouts. f1 ist die Schrift der ersten, f2 die der zweiten Zeile.

        /** Symbol links, zwei Zeilen linksbündig daneben. Schmal: Überschrift oben, Symbol klein. Breit: Symbol auf beiden Seiten. */
        fun left(s: String, a: String, b: String, f1: String, f2: String = f1) = when {
            narrow -> {
                txt(a, f1, 18, 13, W - 36, 27); sym(s, 18, 45, 34, 34); txt(b, f2, 58, 47, W - 76, 31, HAlign.LEFT)
            }
            wide -> both(s, s, a, b, f1, f2)
            short -> { sym(s, 14, 24, 48, 48); txt(a, f1, 68, 16, W - 84, 27, HAlign.LEFT); txt(b, f2, 68, 48, W - 84, 32, HAlign.LEFT) }
            else -> { sym(s, 18, 18, 60, 60); txt(a, f1, 86, 16, W - 120, 25, HAlign.LEFT); txt(b, f2, 86, 47, W - 120, 33, HAlign.LEFT) }
        }

        /** Symbole auf beiden Seiten; auf kurzen Etiketten nur eines. */
        fun both(s1: String, s2: String, a: String, b: String, f1: String, f2: String = f1) {
            if (short) return left(s1, a, b, f1, f2)
            val k = if (wide) 58 else 48
            val x = if (wide) 26 else 16
            val t = x + k + 8
            sym(s1, x, (96 - k) / 2, k, k); sym(s2, W - x - k, (96 - k) / 2, k, k)
            txt(a, f1, t, 15, W - 2 * t, 29); txt(b, f2, t, 50, W - 2 * t, 30)
        }

        /** Drei Zeilen, die mittlere groß. */
        fun three(a: String, b: String, c: String, f1: String, f2: String) {
            val x = if (narrow) 20 else 28
            txt(a, f1, x, 14, W - 2 * x, 15); txt(b, f2, x, 33, W - 2 * x, 31); txt(c, f1, x, 68, W - 2 * x, 14)
        }

        /** Zwei Zeilen mit Zierlinie dazwischen. */
        fun split(a: String, b: String, style: String, f1: String, f2: String = f1) {
            val x = if (narrow) 20 else 30
            txt(a, f1, x, 13, W - 2 * x, 27); line(if (v < 0.8f) "" else style, 48, minOf(W - 60, if (wide) 280 else 200)); txt(b, f2, x, 57, W - 2 * x, 24)
        }

        /** Schwarzes Feld links mit weißem Symbol. */
        fun block(s: String, a: String, b: String, f1: String, f2: String = f1) {
            val bw = if (narrow) 54 else 88
            val k = if (narrow) 40 else 60
            black(0, 0, bw, 96); sym(s, (bw - k) / 2, (96 - k) / 2, k, k, white = true)
            txt(a, f1, bw + 10, 12, W - bw - 20, 28, HAlign.LEFT); txt(b, f2, bw + 10, 50, W - bw - 20, 34, HAlign.LEFT)
        }

        /** Schwarzer Balken oben mit weißer Überschrift. */
        fun band(a: String, b: String, f1: String, f2: String = f1) {
            black(0, 0, W, 36); txt(a, f1, 12, 7, W - 24, 22, white = true); txt(b, f2, 12, 46, W - 24, 40)
        }

        fun qr(content: String, a: String, b: String, f1: String) {
            val k = full
            val e = r.fitSize(Element(0, Kind.QR, w = k, h = k, text = content, placeholder = true, maxW = k))
            add(e.copy(x = 2 + (k - e.w) / 2, y = (base.h - e.h) / 2))
            val x = (k + if (narrow) 10 else 20).toInt()
            txt(a, f1, x, 16, W - x - 8, 26, HAlign.LEFT, bold = true); txt(b, f1, x, 52, W - x - 8, 26, HAlign.LEFT)
        }

        /** Beide Hälften gleich, die rechte verweist auf die linke; die Strichlinie ist die Mitte am Kabel. */
        fun flag(a: String, b: String, f1: String, f2: String) {
            val g = if (narrow) 8 else 12
            val w = W / 2 - g
            txt(a, f1, 0, 12, w, 42, bold = true); txt(b, f2, 0, 60, w, 24)
            txt("{field:1}", f1, W / 2 + g, 12, w, 42, bold = true); txt("{field:2}", f2, W / 2 + g, 60, w, 24)
            for (i in 0..5) black(W / 2 - 1, 6 + i * 15, 2, 8)
        }

        fun fromTo(a: String, b: String, f1: String, f2: String) {
            val k = if (narrow) 32 else 50
            val x = k + if (narrow) 14 else 22
            black(0, 0, k + 12, 48); black(0, 47, W, 2)
            txt("VON", f1, 4, 12, k, 24, white = true); txt(a, f2, x, 8, W - x - 6, 32, HAlign.LEFT, bold = true)
            txt("NACH", f1, 4, 60, k, 24); txt(b, f2, x, 56, W - x - 6, 32, HAlign.LEFT, bold = true)
        }

        /** Quer zum Etikett und so oft wiederholt, dass rund ums Kabel immer eine Nummer zu sehen ist. */
        fun wrap(a: String, f: String) {
            val n = maxOf(2, W / 62)
            for (i in 0 until n) txt(if (i == 0) a else "{field:1}", f, i * W / n + (W / n - 48) / 2, 6, 48, 84, bold = true, rot = 3)
        }

        /** Der Code enthält die Nummer daneben; davor lässt sich eine Adresse setzen. */
        fun coded(a: String, b: String, f1: String, f2: String) {
            val k = full
            val x = (k + if (narrow) 8 else 18).toInt()
            txt(a, f1, x, 8, W - x - 6, 44, HAlign.LEFT, bold = true); txt(b, f2, x, 60, W - x - 6, 26, HAlign.LEFT)
            val e = r.fitSize(Element(0, Kind.QR, w = k, h = k, text = "{field:1}", refs = links("{field:1}"), maxW = k))
            add(e.copy(x = (k - e.w) / 2, y = (base.h - e.h) / 2))
        }

        fun port(a: String, b: String, c: String, f1: String, f2: String, f3: String) {
            val k = if (narrow) 54 else 92
            black(0, 0, k, 96); txt(a, f1, 4, 14, k - 8, 68, white = true)
            txt(b, f2, k + 10, 10, W - k - 16, 38, HAlign.LEFT, bold = true); txt(c, f3, k + 10, 56, W - k - 16, 28, HAlign.LEFT)
        }

        fun cables() {
            cat = CABLE
            t("Kabelfahne") { flag("~#SW1-24", "~Raum 2.14", "oswald", "archivonarrow") }
            t("Kabel von/nach") { fromTo("~SW1 / Port 24", "~Patchfeld A / 12", "oswald", "archivonarrow") }
            t("Kabel zum Wickeln") { wrap("~#A-024", "oswald") }
            t("Kabelnummer mit QR") { coded("~#K-0815", "~#Uplink · Cat 6A", "oswald", "archivonarrow") }
            t("Port und VLAN") { port("~#24", "~#VLAN 20 · VoIP", "~#Switch 1 · Rack A", "anton", "oswald", "archivonarrow") }
        }

        fun office() {
            cat = OFFICE
            t("Ordnerrücken") { block("📁", "~Ordnername", "~2026", "oswald") }
            t("Ablage", "round") { left("📂", "Ablage", "~Thema", "montserrat") }
            t("Rechnungen") { band("RECHNUNGEN", "~2026 / Quartal", "oswald") }
            t("Steuer") { band("STEUER", "~Jahr", "bebasneue") }
            t("Verträge", "double") { split("Verträge", "~Firma", "", "playfairdisplay") }
            t("Namensschild", "round") { ptxt("Hallo, ich bin", "poppins", 30, 14, 260, 18); ptxt("~Vorname", "poppins", 30, 39, 260, 42, bold = true) }
            t("Türschild", "double") { three("BÜRO", "~Name", "Bitte anklopfen", "josefinsans", "josefinsans") }
            t("Inventar") {
                val e = r.fitSize(Element(0, Kind.BARCODE, w = W - 24f, h = 58f * v, text = "INV-0001", placeholder = true, maxW = W - 24f))
                ptxt("~Eigentum von …", "archivonarrow", 12, 8, 296, 18, bold = true); add(e.copy(x = (W - e.w) / 2, y = 32f * v))
            }
            t("WLAN-Zugang") { block("📶", "~Netzname", "~Passwort", "barlowcondensed", "courierprime") }
            t("Link als QR") { qr("https://…", "~Titel", "Hier scannen", "montserrat") }
            t("Kontakt als QR") { qr("tel:+49…", "~Name", "~Telefon", "lato") }
            t("Netzteil") { block("🔌", "~Gerät", "~12 V / 2 A", "barlowcondensed") }
            t("Kabel", "dash") { left("🔌", "Kabel", "~Von → Nach", "archivonarrow") }
            t("Schlüssel", "ticket") { left("🔑", "Schlüssel", "~Raum", "zillaslab") }
            t("Vertraulich") { band("VERTRAULICH", "~Empfänger", "staatliches", "specialelite") }
            t("Dringend", "candy") { ptxt("DRINGEND", "anton", 30, 16, 260, 34); ptxt("~bis Datum", "oswald", 30, 57, 260, 22) }
            t("Erledigt", "round") { left("✅", "Erledigt am", "~Datum", "quicksand") }
            t("Zerbrechlich") { block("🍷", "ZERBRECHLICH", "~Inhalt", "bebasneue", "oswald") }
            t("Paket", "corners") { left("📦", "Paket für", "~Name", "poppins") }
            t("Absender", "round") { three("Absender", "~Vor- und Nachname", "~Straße, PLZ Ort", "lato", "lato") }
            t("Datenträger", "round") { left("💾", "Backup", "~Datum", "hack") }
            t("Batterie gewechselt", "dash") { left("🔋", "Gewechselt am", "~Datum", "quicksand") }
            t("Kaffeekasse", "vintage") { both("☕", "☕", "Kaffeekasse", "~Betrag", "lobster", "specialelite") }
            t("Leihgabe", "ticket") { split("Leihgabe von", "~Name", "dots", "specialelite") }
            t("Nächste Prüfung", "double") { left("🔧", "Nächste Prüfung", "~MM / JJJJ", "oswald") }
        }

        fun party() {
            cat = PARTY
            t("Alles Gute", "scallop") { both("🎂", "🎁", "Alles Gute", "~Name", "lobster") }
            t("Happy Birthday", "dots") { both("🎈", "🎈", "Happy Birthday", "~Name", "pacifico", "fredoka") }
            t("Zahl groß", "round") { psym("🎉", 16, 20, 56, 56); ptxt("~30", "chewy", 82, 14, 100, 68); ptxt("Alles Gute!", "chewy", 192, 32, 110, 32, HAlign.LEFT) }
            t("Schnörkel elegant", "curls") { split("Zum Geburtstag", "~Name", "swirl", "greatvibes", "cinzel") }
            t("Geschenkanhänger", "ticket") { left("🎁", "Für", "~Name", "satisfy") }
            t("Von mir für dich", "dash") { ptxt("Für", "amaticsc", 22, 18, 50, 26, HAlign.RIGHT, bold = true); ptxt("~Name", "kalam", 80, 15, 216, 30, HAlign.LEFT); ptxt("Von", "amaticsc", 22, 53, 50, 26, HAlign.RIGHT, bold = true); ptxt("~Name", "kalam", 80, 51, 216, 30, HAlign.LEFT) }
            t("Kindergeburtstag", "zigzag") { both("🎈", "🍭", "Party bei", "~Name", "bubblegumsans", "chewy") }
            t("Mitgebsel", "scallop") { left("🍬", "Danke, dass du da warst,", "~Name", "sniglet") }
            t("Einladung", "vintage") { three("Einladung zum Fest", "~Name wird 40", "~Datum und Uhrzeit", "josefinsans", "dancingscript") }
            t("Superheld") { block("⚡", "HAPPY BIRTHDAY", "~Name", "bangers") }
            t("Königin", "deco") { left("👑", "Heute regiert", "~Name", "limelight") }
            t("Retro-Party", "deco") { split("PARTY TIME", "~Name wird 50", "diamond", "righteous") }
            t("Neon") { black(0, 0, W, 96); ptxt("PARTY", "monoton", 16, 12, 288, 40, white = true); ptxt("~Name", "righteous", 16, 60, 288, 24, white = true) }
            t("Kuchenbuffet", "scallop") { left("🍰", "Kuchen von", "~Name", "courgette") }
            t("Zum Anstoßen", "curls") { both("🥂", "🍾", "Prost auf", "~Name", "niconne", "playfairdisplay") }
            t("Gästebuch", "corners") { left("📚", "Gästebuch", "~Name und Datum", "yesteryear", "josefinsans") }
            t("Tischkarte", "curls") { ptxt("~Gast", "alexbrush", 34, 16, 252, 48); line("swirl", 74, minOf(W - 60, 200)) }
            t("Pfote & Party", "dots") { both("🐶", "🐾", "Wuff! Alles Gute", "~Name", "bubblegumsans") }
            t("Fußballfan", "round") { left("⚽", "Anpfiff für", "~Name", "staatliches") }
            t("Gutschein", "ticket") { split("Gutschein", "~wofür?", "diamond", "abrilfatface", "courgette") }
        }

        fun xmas() {
            cat = XMAS
            t("Frohe Weihnachten", "scallop") { both("🎄", "⭐", "Frohe Weihnachten", "~Name", "mountainsofchristmas") }
            t("Merry Christmas", "candy") { both("🎅", "🎁", "Merry Christmas", "~Name", "lobster", "mountainsofchristmas") }
            t("Frohes Fest", "curls") { split("Frohes Fest", "~wünscht Familie …", "swirl", "greatvibes", "petitformalscript") }
            t("Geschenk für", "candy") { left("🎁", "Für", "~Name", "mountainsofchristmas") }
            t("Vom Christkind", "vintage") { left("👼", "Vom Christkind für", "~Name", "parisienne", "berkshireswash") }
            t("Vom Weihnachtsmann", "round") { left("🎅", "Vom Weihnachtsmann für", "~Name", "kaushanscript") }
            t("Nordpol-Express", "ticket") { three("NORDPOL EXPRESS", "~Name", "Erst am 24.12. öffnen!", "rye", "specialelite") }
            t("Nicht vor dem 24.") { band("NICHT VOR DEM 24. ÖFFNEN", "~Name", "staatliches", "mountainsofchristmas") }
            t("Schneemann", "dots") { both("⛄", "❄", "Winterzauber", "~Name", "sacramento", "quicksand") }
            t("Schneeflocken") { block("❄", "Let it snow", "~Name", "grandhotel") }
            t("Rentierpost", "dash") { left("🦌", "Rentierpost für", "~Name", "amaticsc", "kalam") }
            t("Sternenglanz", "deco") { both("🌟", "🌟", "Frohes Fest", "~Name", "cinzeldecorative", "cinzel") }
            t("Stille Nacht") { black(0, 0, W, 96); psym("🌙", 14, 20, 54, 54, white = true); ptxt("Stille Nacht", "alexbrush", 80, 12, 226, 40, HAlign.LEFT, white = true); ptxt("~Name", "cinzel", 80, 60, 226, 22, HAlign.LEFT, white = true) }
            t("Plätzchen", "scallop") { left("🍪", "Plätzchen", "~Sorte", "pacifico", "merienda") }
            t("Gebrannte Mandeln", "vintage") { split("Gebrannte Mandeln", "~von Name", "diamond", "berkshireswash", "courgette") }
            t("Glühwein", "curls") { left("🍷", "Glühwein", "~Jahrgang", "lobster", "specialelite") }
            t("Lebkuchen", "zigzag") { left("🍪", "Lebkuchen", "~gebacken am", "mountainsofchristmas") }
            t("Adventskalender", "round") { psym("🌟", 16, 20, 56, 56); ptxt("~1", "mountainsofchristmas", 82, 12, 90, 72, bold = true); ptxt("Dezember", "mountainsofchristmas", 182, 32, 122, 32, HAlign.LEFT) }
            t("Nikolaus", "candy") { left("👢", "Vom Nikolaus für", "~Name", "chewy") }
            t("Christbaumkugeln", "round") { left("🎄", "Baumschmuck", "~Farbe / Inhalt", "josefinsans") }
            t("Lichterkette", "dash") { left("💡", "Lichterkette", "~Raum / Länge", "quicksand") }
            t("Weihnachtsdeko") { band("WEIHNACHTSDEKO", "~Kisteninhalt", "oswald") }
            t("Engelsgruß", "curls") { both("👼", "🕊", "Engelsgruß", "~Name", "tangerine", "alexbrush") }
            t("Glöckchen", "double") { both("🔔", "🔔", "Kling, Glöckchen", "~Name", "niconne") }
            t("Guten Rutsch", "dots") { both("🍾", "🍀", "Guten Rutsch", "~wünscht Name", "righteous", "comfortaa") }
        }

        fun jars() {
            cat = JAR
            t("Erdbeermarmelade", "scallop") { left("🍓", "Erdbeermarmelade", "~Datum", "pacifico", "patrickhand") }
            t("Himbeere-Vanille", "vintage") { three("Hausgemacht", "Himbeere-Vanille", "~abgefüllt am", "josefinsans", "dancingscript") }
            t("Kirschkonfitüre", "curls") { both("🍒", "🍒", "Kirschkonfitüre", "~Datum", "courgette") }
            t("Aprikose", "round") { left("🍑", "Aprikose", "~Datum", "lobster", "kalam") }
            t("Pflaumenmus", "deco") { split("Pflaumenmus", "~nach Omas Rezept, Jahr", "swirl", "berkshireswash", "merienda") }
            t("Blaubeere", "dots") { left("🫐", "Blaubeere", "~Datum", "grandhotel", "quicksand") }
            t("Apfelgelee", "ticket") { left("🍎", "Apfelgelee", "~Datum", "yesteryear", "specialelite") }
            t("Quittengelee", "vintage") { split("Quittengelee", "~Jahr", "diamond", "petitformalscript", "playfairdisplay") }
            t("Orangenmarmelade", "double") { both("🍊", "🍊", "Orange", "~Datum", "abrilfatface", "librebaskerville") }
            t("Zitronencurd", "round") { left("🍋", "Lemon Curd", "~haltbar bis", "satisfy") }
            t("Traubengelee", "curls") { left("🍇", "Traubengelee", "~Datum", "niconne", "playfairdisplay") }
            t("Birne-Zimt", "dash") { left("🍐", "Birne-Zimt", "~Datum", "indieflower") }
            t("Eigene Sorte", "scallop") { three("mit Liebe gemacht", "~Sorte", "~Datum", "quicksand", "lobster") }
            t("Omas Küche", "corners") { split("Aus Omas Küche", "~Sorte und Jahr", "wave", "parisienne", "courgette") }
            t("Selbstgemacht von") { block("🥄", "Selbstgemacht von", "~Name", "kaushanscript") }
            t("Honig", "deco") { both("🐝", "🍯", "Honig", "~Imker / Jahr", "uncialantiqua", "zillaslab") }
            t("Chutney", "ticket") { left("🌶", "Chutney", "~Sorte", "rye", "specialelite") }
            t("Scharfe Soße") { block("🔥", "SCHARF!", "~Schärfegrad", "bangers", "permanentmarker") }
            t("Essiggurken", "round") { left("🥒", "Essiggurken", "~eingelegt am", "amaticsc", "patrickhand") }
            t("Tomatensoße", "dash") { left("🍅", "Tomatensoße", "~gekocht am", "caveat") }
            t("Pesto", "corners") { left("🌿", "Pesto", "~haltbar bis", "sacramento", "raleway") }
            t("Kräutersalz", "vintage") { split("Kräutersalz", "~Kräuter", "dots", "cinzel", "josefinsans") }
            t("Gewürz") { band("~Gewürz", "~haltbar bis", "playfairdisplay", "raleway") }
            t("Likör", "deco") { split("~Likörsorte", "~20 % Vol. · Jahr", "diamond", "limelight", "poiretone") }
            t("Sirup", "scallop") { left("🌸", "Holunderblütensirup", "~Datum", "allura", "raleway") }
            t("Tee", "curls") { left("🍵", "Teemischung", "~Sorte", "greatvibes", "raleway") }
            t("Mehl & Co.", "double") { ptxt("~Mehl Type 550", "alfaslabone", 26, 18, 268, 36); ptxt("~haltbar bis", "zillaslab", 26, 61, 268, 18) }
            t("Tiefgekühlt") { block("❄", "~Gericht", "~eingefroren am", "fredoka") }
            t("Backmischung", "zigzag") { left("🧁", "Backmischung", "~Rezept", "bubblegumsans", "patrickhand") }
            t("Süße Grüße", "dots") { both("❤", "🍯", "Süße Grüße", "~von Name", "dancingscript", "courgette") }
        }
    }
}
