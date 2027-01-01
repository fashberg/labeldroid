package de.ashberg.labeldroid

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 100 Vorlagen für breite und 50 für runde Etiketten. Anders als bei schmalen stehen die Zeilen untereinander;
 * auf flachen Etiketten rückt das Symbol nach links. In einer Rundung richtet sich jede Zeile nach der Breite an ihrer Stelle.
 */
internal class TemplatesLarge(private val b: Templates.Builder) {
    private class Row(val text: String, val font: String, val weight: Float, val bold: Boolean = false, val symbol: Boolean = false, val bend: Float = 0f, val line: Boolean = false)

    private val round = b.base.round
    // Runde Etiketten zählen mit den unbedruckbaren Streifen, damit die Mitte stimmt.
    private val w = (if (round) b.base.paperW else b.base.w).toFloat()
    private val h = (if (round) b.base.paperH else b.base.h).toFloat()
    private val dx = if (round) (b.base.w - w) / 2 else 0f
    private val dy = if (round) (b.base.h - h) / 2 else 0f
    private val unit = min(w, h) / 100f
    /** Auf Versandetiketten würden wenige Zeilen sonst riesig: höchstens 14 mm hoch. Große Zahlen und Symbole bleiben. */
    private val most = if (TemplatesShip.fits(b.base)) h * 0.095f else Float.MAX_VALUE
    private val flat = !round && h < 0.62f * w

    /** Bereich für Zeilen; [ring] ist der Abstand zur Rundung. */
    private class Area(val x: Float, val y: Float, val w: Float, val h: Float, val ring: Float = 0f)

    private fun t(text: String, font: String, weight: Float = 1f, bold: Boolean = false) = Row(text, font, weight, bold)
    private fun s(symbol: String, weight: Float = 1.6f) = Row(symbol, SYMBOL_FONT, weight, bold = true, symbol = true)

    /** Freie Breite zwischen zwei Höhen. */
    private fun chord(y1: Float, y2: Float, ring: Float): Float {
        val a = w / 2 - ring
        val b = h / 2 - ring
        val d = max(kotlin.math.abs(y1 - h / 2), kotlin.math.abs(y2 - h / 2)) / b
        return if (d >= 1) 0f else 2 * a * sqrt(1 - d * d)
    }

    private fun fits(e: Element, ring: Float): Boolean = chord(e.box.y - dy, e.box.b - dy, ring) >= 2 * max(w / 2 - (e.box.x - dx), e.box.r - dx - w / 2) - 1

    private fun rows(area: Area, rows: List<Row>, white: Boolean = false) {
        val gap = max(4f, area.h * 0.05f)
        val free = area.h - gap * (rows.size - 1)
        val sum = rows.map { it.weight }.sum()
        var y = area.y
        val set = rows.map { r ->
            val rh = free * r.weight / sum
            val rw = if (round) min(area.w, chord(y, y + rh, area.ring)) else area.w
            val e = if (r.line) b.fitLine(r.text, rw * 0.86f, max(2f, 1.2f * unit).coerceAtMost(3f)) else b.fit(r.text, r.font, r.bold, white, max(8f, rw), if (r.symbol || r.text.startsWith("~#") || r.bend != 0f) rh else min(rh, most), r.bend)
            (e to y + rh / 2).also { y += rh + gap }
        }
        // Übriger Platz verteilt sich gleichmäßig, statt einzelne Zeilen zu trennen.
        val used = set.map { it.first.h }.sum()
        val space = min((area.h - used) / (rows.size + 1), max(gap, 0.12f * area.h))
        var top = area.y + (area.h - used - space * (rows.size - 1)) / 2
        val x = area.x + area.w / 2
        val even = set.map { (e, _) -> e.copy(x = dx + x - e.w / 2, y = dy + top).also { top += e.h + space } }
        val ok = !round || even.all { fits(it, area.ring) }
        for ((i, p) in set.withIndex()) b.put(if (ok) even[i] else p.first.copy(x = dx + x - p.first.w / 2, y = dy + p.second - p.first.h / 2))
    }

    private fun inner(frame: String?) = (when (frame) { null -> 5f; "" -> 9f; "curls", "deco", "vintage", "seal", "circle2", "ticket" -> 13f; else -> 11f } * unit).coerceAtLeast(8f)

    private fun area(frame: String?): Area = inner(frame).let { m ->
        if (round) Area(m, m + h * 0.05f, w - 2 * m, h - 2 * m - h * 0.1f, m) else Area(m, m, w - 2 * m, h - 2 * m)
    }

    private fun frame(style: String) = b.put(Decor.around(b.base, style).let {
        if (round) it.copy(stroke = 3f) else it.copy(x = 4f, y = 4f, w = w - 8f, h = h - 8f, stroke = 3f)
    })

    private fun black(x: Float, y: Float, w: Float, h: Float) = b.put(Element(0, Kind.RECT, x + dx, y + dy, w, h, filled = true))

    /** Symbol und Zeilen in [area]. */
    private fun content(area: Area, rows: List<Row>, white: Boolean = false) {
        val first = rows.first()
        if (!flat || !first.symbol) return rows(area, rows, white)
        val k = min(area.h * 0.8f, area.w * 0.27f)
        rows(Area(area.x, area.y, k, area.h), listOf(first), white)
        rows(Area(area.x + k + 6 * unit, area.y, area.w - k - 6 * unit, area.h), rows.drop(1), white)
    }

    private fun card(name: String, frame: String?, vararg rows: Row) = b.template(name) {
        if (frame != null) frame(frame)
        content(area(frame), rows.toList())
    }

    private fun dark(name: String, vararg rows: Row) = b.template(name) {
        if (round && b.edge > 0) b.put(Element(0, Kind.RECT, dx + b.edge, dy + b.edge, w - 2 * b.edge, h - 2 * b.edge, style = "circle", filled = true)) else black(0f, 0f, w, h)
        content(area(""), rows.toList(), true)
    }

    /** Weiße Überschrift auf Schwarz, darunter die Angaben. */
    private fun head(name: String, title: String, font: String, vararg rows: Row) = b.template(name) {
        val m = inner(null)
        val edge = b.edge
        val bar = h * 0.3f + edge * 0.6f
        black(0f, 0f, w, bar)
        rows(Area(m, edge + m * 0.6f, w - 2 * m, bar - edge - 1.2f * m), listOf(t(title, font, bold = true)), true)
        val y = bar + m * 0.8f
        content(Area(m, y, w - 2 * m, h - y - m * 0.8f), rows.toList())
    }

    /** Schwarzes Band quer durch die Mitte. */
    private fun band(name: String, top: Row, mid: Row, bottom: Row) = b.template(name) {
        val m = inner(null)
        val y = h * 0.36f
        val k = h * 0.28f
        black(0f, y, w, k)
        rows(Area(m, h * 0.1f, w - 2 * m, y - h * 0.14f, m), listOf(top))
        rows(Area(m, y + h * 0.045f, w - 2 * m, k - h * 0.09f, m), listOf(mid), true)
        rows(Area(m, y + k + h * 0.04f, w - 2 * m, h * 0.9f - y - k - h * 0.04f, m), listOf(bottom))
    }

    /** Symbole ringsum: im Kreis, sonst in den Ecken. */
    private fun around(name: String, symbol: String, n: Int, vararg rows: Row) = b.template(name) {
        val m = 4f * unit + 2
        fun at(x: Float, y: Float, k: Float) = b.fit(symbol, SYMBOL_FONT, true, false, k, k).let { b.put(it.copy(x = dx + x - it.w / 2, y = dy + y - it.h / 2)) }
        if (round) {
            val k = min(15f * unit, ((w - 2 * m - 18f * unit) * sin(PI / n) * 0.7).toFloat())
            for (i in 0 until n) (2 * PI * i / n - PI / 2).let { a -> at(w / 2 + (w / 2 - m - k * 0.6f) * cos(a).toFloat(), h / 2 + (h / 2 - m - k * 0.6f) * sin(a).toFloat(), k) }
            val ring = m + k * 1.3f
            rows(Area(ring, ring + h * 0.05f, w - 2 * ring, h - 2 * ring - h * 0.1f, ring), rows.toList())
        } else {
            val k = 20f * unit
            for (x in listOf(m + k / 2, w - m - k / 2)) for (y in listOf(m + k / 2, h - m - k / 2)) at(x, y, k)
            // Flach: zwischen den Ecken, sonst darunter und darüber.
            rows(if (flat) Area(m + k + 4 * unit, m, w - 2 * (m + k + 4 * unit), h - 2 * m) else Area(m, m + k + 2 * unit, w - 2 * m, h - 2 * (m + k + 2 * unit)), rows.toList())
        }
    }

    /** Eine Reihe kleiner Symbole oben und unten. */
    private fun strip(name: String, a: String, c: String, vararg rows: Row) = b.template(name) {
        val m = 4f * unit + 2
        val k = 15f * unit
        val n = ((w - 2 * m) / (k * 1.35f)).toInt() or 1
        for (y in listOf(m + k / 2, h - m - k / 2)) for (i in 0 until n)
            b.fit(if (i % 2 == 0) a else c, SYMBOL_FONT, true, false, k, k).let { b.put(it.copy(x = m + (w - 2 * m) * (i + 0.5f) / n - it.w / 2, y = y - it.h / 2)) }
        val y = m + k + 4 * unit
        rows(Area(m, y, w - 2 * m, h - 2 * y), rows.toList())
    }

    private fun qr(name: String, content: String, title: String, sub: String) = b.template(name) {
        val m = 5f * unit
        val wide = !round && w >= 1.3f * h
        val k = if (round) 52f * unit else if (wide) min(h - 2 * m, w * 0.5f) else min(w - 2 * m, h * 0.62f)
        val e = b.code(content, k)
        val x = if (wide) m + (k - e.w) / 2 else (w - e.w) / 2
        val y = if (round) h * 0.13f else if (wide) (h - e.h) / 2 else m
        b.put(e.copy(x = dx + x, y = dy + y))
        val lines = listOf(t(title, "montserrat", 1.3f, true), t(sub, "montserrat"))
        if (wide) rows(Area(2 * m + k, m, w - 3 * m - k, h - 2 * m), lines)
        else (y + e.h + 4 * unit).let { rows(Area(m, it, w - 2 * m, h - it - if (round) 6 * unit else m, m), if (round) lines.take(1) else lines) }
    }

    private val name = "~Name"
    private val pair = "~Name & Name"
    private val date = "~Datum"

    /** Schmuckrahmen, Titel (wo Platz ist, im Bogen), Zierlinie und Angaben. */
    private fun ornate(o: Templates.Ornate) = b.template(o.name) {
        frame(if (round) (if (o.frame == "filigree") "seal" else "wreath") else o.frame)
        val tall = !flat || h >= 180
        val rows = listOfNotNull(
            t(o.top, o.small, 0.62f), Row(o.main, o.font, if (o.bend != 0f && tall) 1.9f else if (round) 1.5f else 1.3f, o.bold, bend = if (tall) o.bend else 0f),
            if (tall && h >= 200) Row(o.line, "", 0.55f, line = true) else null, t(o.last, o.small, 0.62f))
        // Im Bogen steht der Titel oben und die kleine Zeile darunter.
        val order = if (o.bend != 0f && tall && !round) listOf(rows[1]) + rows.drop(2).dropLast(1) + rows[0] + rows.last() else rows
        if (round) (14f * unit).let { m -> rows(Area(m, m + h * 0.03f, w - 2 * m, h - 2 * m - h * 0.06f, m), order) }
        else {
            val x = w * if (o.frame == "acanthus") 0.13f else 0.12f
            val y = h * if (o.frame == "filigree") 0.12f else 0.13f
            rows(Area(x, y, w - 2 * x, h - 2 * y), order)
        }
    }

    /** Code mit Nummer aus dem Text daneben oder darunter. */
    private fun stock(i: Templates.Stock, more: List<String> = listOf(i.below), name: String = i.name) = b.template(name) {
        val m = 6f * unit
        val wide = !round && w >= 1.3f * h
        val k = if (round) 46f * unit else if (wide) min(h - 2 * m, w * 0.42f) else min(w - 2 * m, h * 0.6f)
        val id = b.next
        val area = if (wide) Area(2 * m + k, h * 0.2f, w - 3 * m - k, h * 0.6f) else Area(m, m + k + 3 * unit, w - 2 * m, h - k - 2 * m - 3 * unit)
        val top = if (round) h * 0.1f else if (wide) (h - k) / 2 else m
        val y = if (round) top + k + 3 * unit else area.y
        val rh = if (round) 13f * unit else area.h * (if (more.size > 1) 0.4f else 0.5f)
        val rw = if (round) min(area.w, chord(y, y + rh, m)) else area.w
        val e = b.labelled(i.label, i.value, "archivonarrow", rw, rh)
        b.put(e.copy(x = dx + if (round) (w - e.w) / 2 else area.x + (area.w - e.w) / 2, y = dy + y + (rh - e.h) / 2))
        val h2 = if (round) 9f * unit else (area.h - rh) / more.size - 3 * unit
        for ((n, s) in more.withIndex()) {
            val y2 = y + rh + 3 * unit + n * (h2 + 3 * unit)
            val w2 = if (round) min(area.w, chord(y2, y2 + h2, m)) else area.w
            val f = b.fit(s, "archivonarrow", false, false, w2, h2)
            b.put(f.copy(x = dx + if (round) (w - f.w) / 2 else area.x + (area.w - f.w) / 2, y = dy + y2 + (h2 - f.h) / 2))
        }
        val q = b.lookup(i.address, id, i.label, k)
        b.put(q.copy(x = dx + if (wide) m + (k - q.w) / 2 else (w - q.w) / 2, y = dy + top + (k - q.h) / 2))
    }

    // Versandlabel: Maße als Anteile der Breite und Höhe.
    private fun put(text: String, font: String, x: Float, y: Float, fw: Float, fh: Float, bold: Boolean = false, white: Boolean = false, align: HAlign = HAlign.LEFT) {
        val e = b.fit(text, font, bold, white, fw * w, fh * h)
        val free = fw * w - e.w
        b.put(e.copy(align = align, x = x * w + if (align == HAlign.LEFT) 0f else if (align == HAlign.CENTER) free / 2 else free, y = y * h + (fh * h - e.h) / 2))
    }
    private fun rule(y: Float) = black(0.03f * w, y * h - 1.5f, 0.94f * w, 3f)
    private fun address(y: Float, k: Float, country: Boolean) {
        put("~Vor- und Nachname", "archivonarrow", 0.06f, y, 0.88f, 0.075f * k, bold = true)
        put("~Straße, Hausnr.", "archivonarrow", 0.06f, y + 0.09f * k, 0.88f, 0.065f * k)
        put("~PLZ Ort", "archivonarrow", 0.06f, y + 0.17f * k, 0.88f, 0.085f * k, bold = true)
        if (country) put("~Land", "archivonarrow", 0.06f, y + 0.27f * k, 0.88f, 0.05f * k)
    }
    private fun sender(y: Float) {
        put("Absender", "archivonarrow", 0.06f, y, 0.3f, 0.022f, bold = true)
        for ((i, s) in listOf("~Vor- und Nachname", "~Straße, Hausnr.", "~PLZ Ort").withIndex()) put(s, "archivonarrow", 0.06f, y + 0.03f + i * 0.033f, 0.55f, 0.027f)
    }
    /** Nummer im Klartext, darunter als Strichcode. */
    private fun tracking(label: String, value: String, y: Float, end: Float) {
        val id = b.next
        val e = b.labelled(label, value, "archivonarrow", 0.88f * w, 0.035f * h)
        b.put(e.copy(x = (w - e.w) / 2, y = y * h))
        val c = b.number(id, label, 0.86f * w, (end - y - 0.05f) * h)
        b.put(c.copy(x = (w - c.w) / 2, y = (y + 0.05f) * h))
    }
    private fun bar(text: String, y: Float, k: Float) {
        black(0f, y * h, w, k * h)
        val inset = if (y == 0f) b.edge / h else 0f
        put(text, "oswald", 0.08f, y + inset + 0.015f, 0.84f, k - inset - 0.03f, bold = true, white = true, align = HAlign.CENTER)
    }

    /** Neutrale Versandlabel; sie ersetzen keine Paketmarke. Nur im Hochformat ist genug Platz. */
    private fun shipping() {
        if (h < 1.2f * w) return
        b.template("Versandlabel") {
            sender(0.035f)
            put("📦", SYMBOL_FONT, 0.7f, 0.035f, 0.24f, 0.13f, bold = true, align = HAlign.RIGHT)
            rule(0.19f)
            put("Empfänger", "archivonarrow", 0.06f, 0.21f, 0.4f, 0.026f, bold = true)
            address(0.25f, 1f, true)
            rule(0.59f)
            put("~Referenz", "archivonarrow", 0.06f, 0.61f, 0.42f, 0.032f); put("~Gewicht", "archivonarrow", 0.52f, 0.61f, 0.42f, 0.032f, align = HAlign.RIGHT)
            rule(0.665f)
            tracking("Sendungsnr.:", "1234567890", 0.69f, 0.96f)
        }
        b.template("Versandlabel mit QR") {
            bar("EXPRESS", 0f, 0.13f)
            sender(0.155f)
            rule(0.305f)
            put("Empfänger", "archivonarrow", 0.06f, 0.32f, 0.4f, 0.026f, bold = true)
            address(0.36f, 0.86f, true)
            rule(0.655f)
            val id = b.next
            val e = b.labelled("Sendungsnr.:", "1234567890", "archivonarrow", 0.46f * w, 0.05f * h)
            val k = min(0.38f * w, 0.29f * h)
            b.put(e.copy(x = 0.48f * w, y = 0.69f * h))
            put("~Gewicht", "archivonarrow", 0.48f, 0.77f, 0.46f, 0.04f); put("~Referenz", "archivonarrow", 0.48f, 0.835f, 0.46f, 0.04f); put("~Paket 1 von 1", "archivonarrow", 0.48f, 0.9f, 0.46f, 0.04f)
            val q = b.lookup("https://example.com/tracking/", id, "Sendungsnr.:", k)
            b.put(q.copy(x = 0.06f * w + (k - q.w) / 2, y = 0.815f * h - q.h / 2))
        }
        b.template("Retourenlabel") {
            bar("RETOURE", 0f, 0.13f)
            sender(0.155f)
            rule(0.305f)
            put("An", "archivonarrow", 0.06f, 0.32f, 0.4f, 0.026f, bold = true)
            address(0.36f, 0.86f, false)
            put("~Grund der Rücksendung", "archivonarrow", 0.06f, 0.6f, 0.88f, 0.032f)
            rule(0.655f)
            tracking("Retouren-Nr.:", "R-1234567", 0.68f, 0.96f)
        }
        b.template("Versandlabel zerbrechlich") {
            sender(0.035f)
            rule(0.19f)
            put("Empfänger", "archivonarrow", 0.06f, 0.21f, 0.4f, 0.026f, bold = true)
            address(0.25f, 1f, true)
            bar("Vorsicht, zerbrechlich!", 0.6f, 0.12f)
            for ((i, s) in listOf("🍷", "⬆", "☂").withIndex()) put(s, SYMBOL_FONT, 0.06f + i * 0.31f, 0.755f, 0.26f, 0.2f, bold = true, align = HAlign.CENTER)
        }
    }

    fun rectangular() {
        b.cat = Templates.PERSONAL
        card("Dieses Buch gehört", "curls", s("📚"), t("Dieses Buch gehört", "dancingscript"), t(name, "playfairdisplay", 1.2f, true))
        card("#Ex Libris", "double", s("🦉", 1.8f), t("#EX LIBRIS", "cinzel"), t(name, "cinzel", 0.8f))
        card("Dies gehört", "round", s("⭐", 1.2f), t("Dies gehört", "fredoka"), t(name, "fredoka", 1.5f, true))
        head("Eigentum von", "Eigentum von", "oswald", t(name, "oswald", 1.5f, true), t("~Telefon", "archivonarrow"))
        card("Bitte zurück an", "dash", s("🔑", 1.3f), t("Bitte zurück an", "quicksand"), t(name, "quicksand", 1.2f, true), t("~Telefon", "quicksand"))
        card("Handgemacht von", "scallop", s("🧶", 1.4f), t("Handgemacht von", "satisfy"), t(name, "satisfy", 1.2f))
        card("Mit Liebe genäht", "dash", s("🧵", 1.4f), t("Mit Liebe genäht", "pacifico"), t("~von Name", "pacifico"))
        card("Selbst gestrickt", "zigzag", s("🐑", 1.4f), t("Selbst gestrickt", "bubblegumsans"), t("~von Name", "bubblegumsans"))
        card("Schulheft", "round", t(name, "patrickhand", 1.6f, true), t("~Klasse", "patrickhand"), t("~Fach", "patrickhand"))
        card("Brotdose", "dots", s("🍎", 1.4f), t("Brotdose von", "sniglet"), t(name, "sniglet", 1.4f, true))
        card("Trinkflasche", "wave".takeIf { it in Decor.FRAMES.map { f -> f.first } } ?: "round", s("💧", 1.4f), t("Trinkflasche von", "comfortaa"), t(name, "comfortaa", 1.4f, true))
        around("Kindergarten", "⭐", 8, t(name, "chewy", 1.6f), t("~Gruppe", "chewy"))
        card("Kinderzimmer", "candy", s("👑", 1.3f), t("Hier wohnt", "bubblegumsans"), t(name, "chewy", 1.5f))
        card("Familie", "vintage", s("🏠", 1.2f), t("Familie", "parisienne"), t("~Nachname", "playfairdisplay", 1.2f, true))
        dark("Briefkasten", t("~Nachname", "josefinsans", 1.6f, true), t("Bitte keine Werbung", "josefinsans", 0.8f))
        card("Adressaufkleber", "corners", t("~Vor- und Nachname", "librebaskerville", 1.2f, true), t("~Straße, PLZ Ort", "librebaskerville"), t("~Telefon", "librebaskerville", 0.8f))
        head("Reisegepäck", "GEPÄCK", "bebasneue", s("✈", 1.4f), t(name, "oswald", 1.2f, true), t("~Telefon", "oswald"))
        around("Haustier", "🐾", 8, t("Ich heiße", "fredoka", 0.8f), t(name, "fredoka", 1.4f, true), t("~Telefon", "fredoka", 0.8f))
        head("Notfallkontakt", "IM NOTFALL ANRUFEN", "oswald", t(name, "oswald", 1.1f, true), t("~Telefon", "oswald", 1.2f))
        head("Allergie", "ALLERGIE", "anton", s("⚠", 1.4f), t("~wogegen?", "oswald", 1.1f, true), t(name, "oswald", 0.9f))
        head("Umzugskarton", "~Raum", "staatliches", s("📦", 1.4f), t("~Inhalt", "archivonarrow", 1.1f, true))
        card("Sportbeutel", "round", s("⚽", 1.4f), t("Sportsachen von", "staatliches"), t(name, "staatliches", 1.4f))
        card("Fahrrad", "corners", s("🚲", 1.4f), t("Fahrrad von", "righteous"), t(name, "righteous", 1.1f), t("~Telefon", "righteous", 0.8f))
        card("Spielzeugkiste", "scallop", s("🧸", 1.6f), t("Spielzeug von", "chewy"), t(name, "chewy", 1.3f))

        b.cat = Templates.PARTY
        strip("Valentinstag", "❤", "💕", t("Alles Liebe zum Valentinstag", "dancingscript", 0.9f, true), t(name, "greatvibes", 1.2f))
        around("Ich liebe dich", "❤", 10, t("Ich liebe dich", "pacifico", 1.3f), t(name, "pacifico"))
        card("Großes Herz", null, s("💖", 2.4f), t("Für dich", "satisfy", 0.8f), t(name, "satisfy"))
        dark("Für immer", s("❤", 1.4f), t("Für immer", "greatvibes", 1.2f), t(pair, "cinzel", 0.8f))
        card("Lieblingsmensch", "dots", s("💕", 1.3f), t("Lieblingsmensch", "lobster", 1.1f), t(name, "lobster"))
        card("Kuss", "scallop", s("💋", 1.5f), t("Küsse von", "sacramento"), t(name, "sacramento", 1.2f))
        card("Du & ich", "round", s("💑", 1.5f), t("Du & ich", "caveat", 1.3f, true), t(date, "caveat", 0.8f))
        card("In Liebe", "curls", s("💌", 1.3f), t("In Liebe", "alexbrush", 1.2f), t(name, "alexbrush"))
        card("Jahrestag", "deco", s("🥂", 1.2f), t("Zum Jahrestag", "limelight"), t(pair, "poiretone", 1f, true), t(date, "poiretone", 0.8f))
        around("Silberhochzeit", "✨", 10, t("~#25", "cinzel", 1.7f, true), t("Silberhochzeit", "greatvibes"), t(pair, "cinzel", 0.8f))
        card("Goldene Hochzeit", "vintage", t("~#50", "playfairdisplay", 1.8f, true), t("Goldene Hochzeit", "parisienne"), t(pair, "playfairdisplay", 0.8f))
        card("Zusammen seit", "round", s("💞", 1.3f), t("Zusammen seit", "quicksand", 0.8f), t(date, "quicksand", 1.1f, true), t(pair, "quicksand", 0.8f))
        card("Hochzeit", "curls", s("💍", 1.2f), t(pair, "greatvibes", 1.4f), t(date, "cinzel", 0.7f))
        card("#Save the Date", "double", t("#Save the Date", "allura", 1.4f), t(pair, "josefinsans"), t(date, "josefinsans", 0.8f, true))
        strip("Wir heiraten", "❤", "🕊", t("Wir heiraten", "lobster", 1.2f), t(pair, "josefinsans"), t(date, "josefinsans", 0.8f))
        card("Gastgeschenk", "scallop", s("🕊", 1.2f), t("Danke, dass ihr da wart", "dancingscript"), t(pair, "dancingscript"))
        dark("Das Brautpaar", s("💒", 1.4f), t("Das Brautpaar", "alexbrush", 1.1f), t(pair, "cinzel", 0.8f))
        card("Tischnummer", "deco", t("Tisch", "cinzeldecorative", 0.7f), t("~#1", "cinzeldecorative", 2f, true))
        card("Menü", "corners", t("Menü", "greatvibes", 1.3f), t("~Vorspeise", "josefinsans", 0.7f), t("~Hauptgang", "josefinsans", 0.7f), t("~Dessert", "josefinsans", 0.7f))
        card("Sektempfang", "dots", s("🍾", 1.4f), t("Sektempfang", "niconne", 1.1f), t("~Datum und Uhrzeit", "niconne", 0.9f))
        card("Taufe", "curls", s("🕊", 1.2f), t("Zur Taufe", "petitformalscript"), t(name, "petitformalscript", 1.1f), t(date, "petitformalscript", 0.7f))
        card("Kommunion", "vintage", s("✝", 1.2f), t("Zur Kommunion", "parisienne"), t(name, "parisienne", 1.1f), t(date, "playfairdisplay", 0.7f))
        card("Konfirmation", "double", s("✝", 1.2f), t("Zur Konfirmation", "cinzel", 0.9f), t(name, "cinzel", 1.1f), t(date, "cinzel", 0.7f))
        card("Geburt", "scallop", s("👶", 1.3f), t("Willkommen", "bubblegumsans", 0.9f), t(name, "bubblegumsans", 1.2f), t(date, "bubblegumsans", 0.7f))
        around("Babyparty", "🍼", 8, t("Babyparty für", "fredoka"), t(name, "fredoka", 1.3f, true))
        card("Einschulung", "candy", s("🎒", 1.4f), t("Zum Schulanfang", "patrickhand"), t(name, "patrickhand", 1.3f, true))
        head("Schulabschluss", "GESCHAFFT!", "bebasneue", s("🎓", 1.4f), t(name, "oswald", 1.1f), t("~Jahr", "oswald", 0.8f))
        card("Muttertag", "dots", s("💐", 1.4f), t("Beste Mama", "pacifico", 1.1f), t("~von Name", "pacifico", 0.8f))
        card("Vatertag", "corners", s("🏆", 1.3f), t("Bester Papa", "bangers", 1.2f), t("~von Name", "bangers", 0.8f))
        around("Runder Geburtstag", "🎈", 8, t("~#30", "chewy", 1.8f), t("Alles Gute", "chewy"), t(name, "chewy", 0.9f))
        strip("Geburtstagstorte", "🎂", "🎉", t("Zum Geburtstag", "lobster"), t(name, "lobster", 1.1f))
        dark("Party", s("🎉", 1.2f), t("PARTY", "bangers", 1.5f), t("~Datum und Uhrzeit", "bangers", 0.8f))
        card("Dankeschön", "scallop", s("🌸", 1.2f), t("Danke!", "pacifico", 1.4f), t(name, "pacifico", 0.8f))
        card("Einzug", "ticket", s("🏡", 1.4f), t("Zum Einzug", "kalam"), t(name, "kalam", 1.1f, true))

        b.cat = Templates.XMAS
        strip("Weihnachtsgruß", "🎄", "⭐", t("Frohe Weihnachten", "mountainsofchristmas", 1.2f, true), t(name, "mountainsofchristmas", 1f, true))
        around("Geschenkaufkleber", "❄", 10, t("Für", "mountainsofchristmas", 0.7f), t(name, "mountainsofchristmas", 1.1f, true), t("~von Name", "mountainsofchristmas", 0.8f))
        head("Weihnachtspost", "WEIHNACHTSPOST", "rye", s("🦌", 1.4f), t(name, "specialelite", 1.1f))
        dark("Sternennacht", s("🌟", 1.2f), t("Stille Nacht", "alexbrush", 1.3f), t(name, "cinzel", 0.8f))
        card("Plätzchendose", "scallop", s("🍪", 1.3f), t("Plätzchen", "pacifico", 1.1f), t("~Sorte", "merienda", 0.8f), t("~gebacken am", "merienda", 0.6f))
        card("Wichtelgeschenk", "candy", s("🎁", 1.4f), t("Wichtelgeschenk für", "kaushanscript", 0.9f), t(name, "kaushanscript", 1.2f))
        around("Adventszahl", "⭐", 8, t("~#24", "mountainsofchristmas", 2f, true), t("Dezember", "mountainsofchristmas", 0.8f, true))
        dark("Silvester", s("🎆", 1.4f), t("Guten Rutsch", "righteous", 1.1f), t("~wünscht Name", "righteous", 0.8f))
        card("Neujahr", "dots", s("🍀", 1.4f), t("Viel Glück im neuen Jahr", "grandhotel"), t(name, "grandhotel", 1.1f))
        card("Weihnachtsessen", "curls", s("🍽", 1.1f), t("Weihnachtsessen", "greatvibes"), t("~Gericht", "josefinsans", 0.8f), t("~Datum und Uhrzeit", "josefinsans", 0.6f))

        b.cat = Templates.JAR
        Templates.ORNATE.forEach(::ornate)
        jars()
        head("Vorratsglas", "~Inhalt", "alfaslabone", t("haltbar bis", "zillaslab", 0.7f), t(date, "zillaslab", 1.2f, true))
        head("Gefriergut", "TIEFGEKÜHLT", "staatliches", s("❄", 1.1f), t("~Gericht", "oswald", 1.1f, true), t("~eingefroren am", "oswald", 0.8f))
        strip("Kuchenschild", "🍰", "🍓", t("~Kuchen", "courgette", 1.4f), t("~Allergene", "raleway", 0.8f))
        card("Vorgekocht", "round", t("~Gericht", "poppins", 1.4f, true), t("~gekocht am", "poppins", 0.8f), t("~haltbar bis", "poppins", 0.8f))

        b.cat = Templates.SHIPPING
        shipping()
        card("Versandetikett", "", t("~Absender", "archivonarrow", 0.6f), t("An", "archivonarrow", 0.6f, true), t("~Vor- und Nachname", "archivonarrow", 1.2f, true), t("~Straße, PLZ Ort", "archivonarrow", 1.1f, true))
        head("Vorsicht Glas", "VORSICHT GLAS", "bebasneue", s("🍷", 1.8f), t("~Inhalt", "oswald"))
        card("Diese Seite oben", "", s("⬆", 1.8f), t("DIESE SEITE OBEN", "anton"), t("~Inhalt", "oswald", 0.7f))
        head("Nicht stapeln", "NICHT STAPELN", "anton", s("🚫", 1.6f), t("~Inhalt", "oswald"))
        b.cat = Templates.OFFICE
        head("Ordner groß", "~Ordnername", "oswald", s("📁", 1.2f), t("~Thema", "archivonarrow"), t("~#2026", "oswald", 1.1f, true))
        head("Besucherausweis", "BESUCHER", "montserrat", t("~Vor- und Nachname", "montserrat", 1.3f, true), t("~Firma", "montserrat", 0.9f))
        card("Mitarbeiterausweis", "round", s("👤", 1.3f), t("~Vor- und Nachname", "poppins", 1.1f, true), t("~Abteilung", "poppins", 0.8f))
        card("WLAN groß", "round", s("📶", 1.2f), t("~Netzname", "barlowcondensed", 1.1f, true), t("~Passwort", "courierprime"))
        qr("QR-Code groß", "https://…", "~Titel", "Hier scannen")
        for (i in Templates.STOCK) { stock(i); if (!round) stock(i, listOf(i.below, i.third), b.variant(i.name, "3 Zeilen")) }
        card("Preisschild", "ticket", t("~Artikel", "oswald", 0.8f), t("~#9,99 €", "anton", 1.8f))
        dark("Angebot", t("ANGEBOT", "bangers", 1.1f), t("~#9,99 €", "anton", 1.6f), t("~Artikel", "oswald", 0.7f))
        card("Geprüft", "double", s("✅", 1.3f), t("Geprüft", "oswald", 1f, true), t(date, "oswald"))
        head("Defekt", "DEFEKT", "anton", s("⚠", 1.4f), t("~Grund", "oswald", 1f, true), t(date, "oswald", 0.8f))
        card("Regalfach", "", t("~#A-01", "anton", 2f), t("~Inhalt", "archivonarrow", 0.8f))

        b.cat = Templates.CABLE
        card("Sicherungskasten", "", s("⚡", 1.2f), t("~#F12", "anton", 1.5f), t("~Raum", "archivonarrow", 0.8f))
        head("Server", "SERVER", "oswald", t("~Gerät", "hack", 1.3f, true), t("~#192.168.1.10", "hack"))
        card("Netzwerkdose", "round", s("🌐", 1.2f), t("~#2.14-A", "oswald", 1.4f, true), t("~#Switch 1 · Port 24", "archivonarrow", 0.8f))
        dark("Hauptschalter", s("🔌", 1.3f), t("NICHT AUSSCHALTEN", "bebasneue", 1.2f), t("~Gerät", "archivonarrow", 0.9f))
    }

    /** Zehn Aufkleber für Gläser, Dosen und Flaschen, eckig und rund. */
    private fun jars() {
        fun f(square: String, circle: String) = if (round) circle else square
        card("Marmeladenglas", f("vintage", "circle2"), s("🍓", 1.2f), t("Hausgemacht", "parisienne", 0.8f), t("~Sorte", "berkshireswash", 1.2f), t(date, "merienda", 0.6f))
        card("Soße im Glas", f("round", "circledash"), s("🍅", 1.3f), t("~Sorte", "caveat", 1.3f, true), t("~gekocht am", "caveat", 0.8f))
        around("Honigglas", "🐝", 8, t("Honig", "berkshireswash", 1.4f), t("~Imker / Jahr", "zillaslab", 0.8f))
        dark("Kaffeedose", s("☕", 1.3f), t("Kaffee", "lobster", 1.3f), t("~Sorte", "specialelite", 0.7f), t("~haltbar bis", "specialelite", 0.6f))
        card("Teedose", f("curls", "circle"), s("🍵", 1.3f), t("Tee", "greatvibes", 1.3f), t("~Sorte", "raleway", 0.8f))
        card("Gewürzglas", f("double", "circle2"), t("~Gewürz", "playfairdisplay", 1.4f, true), t("~haltbar bis", "raleway", 0.7f))
        card("Frisch gebacken", f("scallop", "seal"), s("🍞", 1.3f), t("Frisch gebacken", "courgette", 1.1f), t("~Sorte", "courgette", 0.8f))
        card("Kräuteröl", f("corners", "circle"), s("🌿", 1.3f), t("Kräuteröl", "sacramento", 1.2f), t("~Kräuter", "raleway", 0.7f))
        card("Wein", f("deco", "seal"), s("🍇", 1.2f), t("~Wein", "limelight", 1.2f), t("~Jahrgang", "poiretone", 0.8f, true))
        card("Selbst gebraut", f("ticket", "circle2"), s("🍺", 1.3f), t("Selbst gebraut", "rye", 1f), t("~Sorte", "specialelite", 0.8f), t("~abgefüllt am", "specialelite", 0.6f))
    }

    fun circular() {
        b.cat = Templates.PERSONAL
        card("Dieses Buch gehört", "circle", s("📚", 1.3f), t("Dieses Buch gehört", "dancingscript", 0.9f, true), t(name, "playfairdisplay", 1.1f, true))
        around("Dies gehört", "⭐", 10, t("Dies gehört", "fredoka", 0.8f), t(name, "fredoka", 1.3f, true))
        card("Handgemacht von", "seal", s("🧶", 1.3f), t("Handgemacht von", "satisfy"), t(name, "satisfy", 1.1f))
        card("Mit Liebe genäht", "circledash", s("🧵", 1.3f), t("Mit Liebe genäht", "pacifico"), t("~von Name", "pacifico", 0.9f))
        card("Familie", "circle2", s("🏠", 1.1f), t("Familie", "parisienne"), t("~Nachname", "playfairdisplay", 1.1f, true))
        card("Kinderzimmer", "circle", s("👑", 1.2f), t("Hier wohnt", "bubblegumsans", 0.9f), t(name, "chewy", 1.3f))
        around("Haustier", "🐾", 9, t(name, "fredoka", 1.4f, true), t("~Telefon", "fredoka", 0.9f))
        card("Brotdose", "circledash", s("🍎", 1.3f), t("Brotdose von", "sniglet"), t(name, "sniglet", 1.3f, true))
        card("#Ex Libris", "seal", s("🦉", 1.4f), t("#EX LIBRIS", "cinzel", 1f, true), t(name, "cinzel", 0.8f))
        band("Eigentum von", t("Eigentum von", "oswald"), t(name, "oswald", 1f, true), t("~Telefon", "archivonarrow"))

        b.cat = Templates.PARTY
        around("Valentinstag", "❤", 12, t("Für dich", "satisfy", 0.9f), t(name, "greatvibes", 1.3f))
        dark("Ich liebe dich", s("❤", 1.6f), t("Ich liebe dich", "pacifico", 1.1f), t(name, "pacifico", 0.8f))
        card("Für immer", "circle2", s("💞", 1.3f), t("Für immer", "greatvibes", 1.2f), t(pair, "cinzel", 0.8f))
        around("Lieblingsmensch", "💕", 10, t("Lieblingsmensch", "lobster"), t(name, "lobster", 1.1f))
        card("In Liebe", "circledash", s("💌", 1.3f), t("In Liebe", "alexbrush", 1.2f), t(name, "alexbrush"))
        card("Jahrestag", "seal", s("🥂", 1.2f), t("Zum Jahrestag", "limelight", 0.9f), t(pair, "poiretone", 0.9f, true), t(date, "poiretone", 0.7f, true))
        around("Silberhochzeit", "✨", 12, t("~#25", "cinzel", 1.6f, true), t("Silberhochzeit", "greatvibes"), t(pair, "cinzel", 0.7f))
        card("Goldene Hochzeit", "seal", t("~#50", "playfairdisplay", 1.6f, true), t("Goldene Hochzeit", "parisienne"), t(pair, "playfairdisplay", 0.8f))
        card("Hochzeit", "circle2", s("💍", 1.2f), t(pair, "greatvibes", 1.2f), t(date, "cinzel", 0.7f))
        band("Wir heiraten", s("❤"), t("Wir heiraten", "lobster"), t(pair, "josefinsans", 1f, true))
        dark("#Save the Date", t("#Save the Date", "allura", 1.3f), t(pair, "josefinsans"), t(date, "josefinsans", 0.8f))
        card("Gastgeschenk", "circledash", s("🕊", 1.2f), t("Danke, dass ihr da wart", "dancingscript", 1f, true), t(pair, "dancingscript", 0.9f, true))
        card("Taufe", "circle", s("🕊", 1.2f), t("Zur Taufe", "petitformalscript"), t(name, "petitformalscript", 1f), t(date, "petitformalscript", 0.7f))
        card("Geburt", "circledash", s("👶", 1.2f), t("Willkommen", "bubblegumsans", 0.9f), t(name, "bubblegumsans", 1.1f), t(date, "bubblegumsans", 0.7f))
        card("Dankeschön", "seal", s("🌸", 1.2f), t("Danke!", "pacifico", 1.3f), t(name, "pacifico", 0.8f))
        around("Runder Geburtstag", "🎈", 9, t("~#30", "chewy", 1.7f), t("Alles Gute", "chewy", 0.9f))
        card("Einschulung", "circledash", s("🎒", 1.3f), t("Zum Schulanfang", "patrickhand", 1f, true), t(name, "patrickhand", 1.2f, true))
        card("Muttertag", "circle", s("💐", 1.4f), t("Beste Mama", "pacifico", 1.1f), t("~von Name", "pacifico", 0.8f))

        b.cat = Templates.XMAS
        around("Weihnachtsgruß", "⭐", 12, t("Frohe Weihnachten", "mountainsofchristmas", 1f, true), t(name, "mountainsofchristmas", 1.1f, true))
        card("Geschenkaufkleber", "seal", s("🎁", 1.3f), t("Für", "mountainsofchristmas", 0.7f, true), t(name, "mountainsofchristmas", 1.2f, true))
        dark("Sternennacht", s("🌟", 1.2f), t("Stille Nacht", "alexbrush", 1.3f), t(name, "cinzel", 0.8f))
        card("Plätzchendose", "circledash", s("🍪", 1.3f), t("Plätzchen", "pacifico", 1.1f), t("~Sorte", "merienda", 0.8f))
        around("Adventszahl", "❄", 12, t("~#24", "mountainsofchristmas", 1f, true))
        card("Wichtelgeschenk", "circle", s("🎅", 1.4f), t("Wichtelgeschenk für", "kaushanscript", 0.9f), t(name, "kaushanscript", 1.1f))
        dark("Silvester", s("🎆", 1.4f), t("Guten Rutsch", "righteous", 1.1f), t("~wünscht Name", "righteous", 0.8f))

        b.cat = Templates.JAR
        Templates.ORNATE.forEach(::ornate)
        jars()

        b.cat = Templates.OFFICE
        band("Preisschild", t("~Artikel", "oswald"), t("~#9,99 €", "anton"), s("🏷"))
        dark("Angebot", t("ANGEBOT", "bangers", 0.9f), t("~#9,99 €", "anton", 1.4f), t("~Artikel", "oswald", 0.6f))
        card("Geprüft", "circle2", s("✅", 1.4f), t("Geprüft", "oswald", 1f, true), t(date, "oswald", 0.9f))
        card("Regalfach", "circle", t("~#A-01", "anton", 1.6f), t("~Inhalt", "archivonarrow", 0.7f, true))
        qr("QR-Code groß", "https://…", "~Titel", "Hier scannen")
        for (i in Templates.STOCK) { stock(i); if (!round) stock(i, listOf(i.below, i.third), b.variant(i.name, "3 Zeilen")) }
    }
}
