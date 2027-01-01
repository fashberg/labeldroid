package de.ashberg.labeldroid

import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.min

/**
 * 56 Vorlagen für Versandetiketten um 102 × 152 mm, 36 im Hoch- und 20 im Querformat. Anders als [TemplatesLarge] füllen sie die
 * Fläche nicht mit wenigen großen Zeilen, sondern haben feste Schriftgrößen wie auf einem Formular. Alle Maße gelten für
 * 816 × 1216 Punkte, quer 1216 × 816, und wachsen mit dem Etikett. Listen und Formulare bleiben leer, zum Tippen oder
 * Ausfüllen von Hand; nur wo ohne Angabe nichts Brauchbares herauskommt, stehen Platzhalter.
 */
internal class TemplatesShip(private val b: Templates.Builder) {
    companion object {
        /** Passt das Format? Kürzere und viel längere Etiketten bekommen die Vorlagen nicht. */
        fun fits(d: Doc) = !d.round && d.tapeMm > Layout.BROAD.last && d.lengthMm in d.tapeMm * 13 / 10..d.tapeMm * 2

        private const val SANS = "archivonarrow"
        private const val HEAD = "oswald"
        private val L = HAlign.LEFT
        private val C = HAlign.CENTER
        private val R = HAlign.RIGHT
    }

    private val tall = b.base.upright
    private val fw = if (tall) 816f else 1216f
    private val fh = if (tall) 1216f else 816f
    private val kx = b.base.w / fw
    private val ky = b.base.h / fh
    private val k = min(kx, ky)

    /** Text im Kasten x/y/w/h: höchstens so hoch wie der Kasten, bei langen Texten kleiner. */
    private fun text(s: String, x: Float, y: Float, w: Float, h: Float, font: String = SANS, bold: Boolean = false, white: Boolean = false, align: HAlign = L): Long {
        val id = b.next
        // Die Serifenlose bekommt in jeder Zeile gleicher Höhe dieselbe Größe, ob mit Unterlängen oder ohne.
        val e = b.fit(s, font, bold, white, w * kx, h * ky, cap = h * ky * if (font == SANS) 1.15f else 1.6f)
        val free = w * kx - e.w
        b.put(e.copy(align = align, x = x * kx + free * align.ordinal / 2f, y = y * ky + (h * ky - e.h) / 2))
        return id
    }
    private fun sym(s: String, x: Float, y: Float, d: Float, white: Boolean = false) = text(s, x, y, d, d, SYMBOL_FONT, true, white, C)
    private fun black(x: Float, y: Float, w: Float, h: Float) = b.put(Element(0, Kind.RECT, x * kx, y * ky, w * kx, h * ky, filled = true))
    private fun rule(y: Float, x: Float = 40f, w: Float = fw - 80f, s: Float = 3f) = black(x, y, w, s)
    private fun frame(style: String, m: Float = 12f, s: Float = 4f) = rect(m, m, fw - 2 * m, fh - 2 * m, style, s)
    private fun rect(x: Float, y: Float, w: Float, h: Float, style: String = "", s: Float = 4f) = b.put(Element(0, Kind.RECT, x * kx, y * ky, w * kx, h * ky, style = style, stroke = s))

    /** Schwarzer Kopf mit weißer Schrift. */
    private fun bar(s: String, h: Float = 140f, y: Float = 0f) { black(0f, y, fw, h); text(s, 50f, y + h * 0.2f, fw - 100f, h * 0.6f, HEAD, true, true, C) }
    /** Kleine Bezeichnung, darunter die Angabe. */
    private fun field(label: String, value: String, x: Float, y: Float, w: Float, h: Float = 46f) { text(label, x, y, w, 28f); text(value, x, y + 36f, w, h, bold = true) }
    /** Bezeichnung und Linie zum Ausfüllen. */
    private fun blank(label: String, x: Float, y: Float, w: Float) { text(label, x, y, w, 28f); rule(y + 82f, x, w) }
    private fun lines(x: Float, y: Float, w: Float, n: Int, step: Float) = repeat(n) { rule(y + (it + 1) * step, x, w, 2f) }
    /** Kästchen zum Ankreuzen; ohne Text mit Linie. */
    private fun tick(s: String, x: Float, y: Float, w: Float, d: Float = 40f) {
        b.put(Element(0, Kind.RECT, x * kx, y * ky, d * k, d * k, stroke = 4f))
        if (s == "") rule(y + d - 3, x + d + 20, w - d - 20, 2f) else text(s, x + d + 20, y + 2, w - d - 20, d - 4)
    }
    private fun ticks(s: List<String>, x: Float, y: Float, w: Float, step: Float, d: Float = 40f) = s.forEachIndexed { i, t -> tick(t, x, y + i * step, w, d) }

    private fun sender(x: Float, y: Float, w: Float = 440f) {
        text("Absender", x, y, w, 28f, bold = true)
        listOf("~Vor- und Nachname", "~Straße, Hausnr.", "~PLZ Ort").forEachIndexed { i, s -> text(s, x, y + 38 + i * 38, w, 34f) }
    }
    private fun receiver(x: Float, y: Float, w: Float, s: Float = 1f) {
        text("Empfänger", x, y, w, 30f, bold = true)
        text("~Vor- und Nachname", x, y + 46 * s, w, 60 * s, bold = true)
        text("~Straße, Hausnr.", x, y + 126 * s, w, 54 * s)
        text("~PLZ Ort", x, y + 204 * s, w, 74 * s, bold = true)
        text("~Land", x, y + 300 * s, w, 40 * s)
    }
    /** Nummer im Klartext, darunter als Strichcode, der ihr folgt. */
    private fun code(label: String, value: String, x: Float, y: Float, w: Float, h: Float) {
        val id = b.next
        val e = b.labelled(label, value, SANS, w * kx, 36f * ky)
        b.put(e.copy(x = x * kx + (w * kx - e.w) / 2, y = y * ky))
        val c = b.number(id, label, w * kx, (h - 52) * ky)
        b.put(c.copy(x = x * kx + (w * kx - c.w) / 2, y = (y + 52) * ky))
    }
    /** Strichcode oder QR-Code mit dem Text des Elements [id]. */
    private fun mirror(kind: Kind, text: String, x: Float, y: Float, w: Float, h: Float) {
        val c = b.mirror(kind, text, w * kx, h * ky)
        b.put(c.copy(x = x * kx + (w * kx - c.w) / 2, y = y * ky + (h * ky - c.h) / 2))
    }

    /** Tabelle; die erste Zeile ist mit [head] weiß auf schwarz, die erste Spalte mit [side] fett. Fehlende Zellen bleiben leer. */
    private fun grid(x: Float, y: Float, w: Float, h: Float, cols: List<Float>, rows: Int, cells: List<List<String>>, size: Float = 30f, head: Boolean = true, side: Boolean = false, top: Float = 0.8f) {
        val hs = List(rows) { if (it == 0 && head) top else 1f }
        val t = Table(cols.map { it / cols.sum() }, hs.map { it / hs.sum() }, (0 until rows).flatMap { r -> cols.indices.map { c ->
            val dark = head && r == 0
            Cell(r, c, text = b.word(cells.getOrNull(r)?.getOrNull(c).orEmpty()), bold = dark || side && c == 0, size = size * ky, white = dark, back = dark)
        } })
        b.put(Element(0, Kind.TABLE, x * kx, y * ky, w * kx, h * ky, font = b.letters(SANS), stroke = 3f, table = t).withGrid(t))
    }
    private fun day(d: Int, style: TextStyle) = "#" + Locale.forLanguageTag(b.lang).let { l -> DayOfWeek.of(d).getDisplayName(style, l).trimEnd('.').replaceFirstChar { it.titlecase(l) } }
    private fun days(n: Int, style: TextStyle = TextStyle.FULL_STANDALONE) = (1..n).map { day(it, style) }

    /**
     * Hinweis auf Lithium-Ionen-Akkus. Das vorgeschriebene Kennzeichen (ADR 5.2.1.9) ist rot schraffiert und mindestens 100 × 100 mm
     * groß, darum steht der Zusatz dabei. Nachgezeichnet, aber schwarz, ist es in [mark].
     */
    private fun battery(x: Float, y: Float, w: Float, h: Float) {
        black(x, y, w, h); val d = minOf(h * 0.7f, w * 0.18f); val m = (h - d) / 2
        sym("⚠", x + 30, y + m, d, true); sym("🔋", x + w - d - 30, y + m, d, true)
        text("ACHTUNG", x + d + 60, y + h * 0.14f, w - 2 * d - 120, h * 0.38f, HEAD, true, true, C); text("LITHIUM-IONEN-AKKUS", x + d + 60, y + h * 0.6f, w - 2 * d - 120, h * 0.24f, HEAD, true, true, C)
    }
    private fun notice(x: Float, y: Float, w: Float) = text("Ersetzt nicht das rote Akku-Kennzeichen", x, y, w, 28f, align = C)

    /** Das Kennzeichen selbst, d × d Punkte ab [y]: Schraffur 5 mm breit. Der Thermodruck macht sie schwarz, vorgeschrieben ist rot. */
    private fun mark(x: Float, y: Float, d: Float) {
        rect(x, y, d, d, "hatch", 40f * k); rect(x + d * 0.16f, y + d * 0.13f, d * 0.68f, d * 0.52f, "cells")
        text("#UN 3481", x + d * 0.15f, y + d * 0.74f, d * 0.7f, 130f, bold = true, align = C)
    }
    private val edge = if (b.base.tapeMm >= 102) 8f else 0f

    private fun t(name: String, f: () -> Unit) = b.template(name, f)

    fun all() = if (tall) portrait() else landscape()

    private fun portrait() {
        b.cat = Templates.SHIPPING
        t("Adressetikett groß") {
            text("~Absender", 50f, 46f, 716f, 32f); rule(100f)
            text("An", 50f, 180f, 200f, 44f, bold = true)
            text("~Vor- und Nachname", 50f, 270f, 716f, 76f, bold = true); text("~Firma", 50f, 380f, 716f, 56f)
            text("~Straße, Hausnr.", 50f, 470f, 716f, 68f); text("~PLZ Ort", 50f, 580f, 716f, 96f, bold = true); text("~Land", 50f, 714f, 716f, 50f)
            rule(960f); text("~Referenz", 50f, 1060f, 460f, 40f); sym("📦", 580f, 990f, 180f)
        }
        t("Versandlabel mit Packliste") {
            sender(50f, 40f); sym("📦", 620f, 40f, 140f); rule(212f); receiver(50f, 232f, 716f, 0.9f); rule(566f)
            text("Inhalt", 50f, 586f, 400f, 34f, bold = true)
            grid(50f, 640f, 716f, 530f, listOf(1.2f, 3.6f, 1.6f), 8, listOf(listOf("Menge", "Artikel", "Artikelnr.")))
        }
        t("Versandlabel zum Ausfüllen") {
            text("Absender", 50f, 46f, 400f, 30f, bold = true); lines(50f, 76f, 500f, 3, 66f); sym("📦", 600f, 70f, 170f)
            rule(330f, 0f, 816f, 6f)
            text("Empfänger", 50f, 370f, 500f, 42f, bold = true); lines(50f, 420f, 716f, 5, 118f)
            text("Gewicht", 50f, 1100f, 200f, 30f); rule(1164f, 50f, 320f, 2f); text("Paket-Nr.", 446f, 1100f, 320f, 30f); rule(1164f, 446f, 320f, 2f)
        }
        t("Expressversand") {
            bar("EXPRESS"); field("Zustellung bis", "~Datum und Uhrzeit", 50f, 170f, 716f, 56f); rule(286f)
            sender(50f, 306f); rule(474f); receiver(50f, 496f, 716f); rule(864f); code("Sendungsnr.:", "1234567890", 50f, 890f, 716f, 280f)
        }
        t("Paket von mehreren") {
            bar("SENDUNG IN TEILEN", 120f); text("Paket", 50f, 160f, 716f, 50f, align = C)
            text("#{counter:1}", 60f, 240f, 250f, 220f, HEAD, true, align = C); text("von", 330f, 330f, 156f, 60f, align = C); text("~#3", 506f, 240f, 250f, 220f, HEAD, true, align = C)
            rule(510f); receiver(50f, 540f, 716f, 1.05f); rule(930f); text("~Referenz", 50f, 970f, 500f, 40f); text("~Absender", 50f, 1060f, 500f, 40f); sym("📦", 600f, 960f, 170f)
        }
        t("Palettenschein") {
            bar("PALETTE")
            grid(50f, 180f, 716f, 650f, listOf(1.1f, 2.4f), 7, listOf("Absender", "Empfänger", "Inhalt", "Kartons", "Gewicht", "Höhe", "Datum").map { listOf(it) }, 34f, head = false, side = true)
            code("Palettennr.:", "P-00123", 50f, 880f, 716f, 290f)
        }
        t("Vorsicht Glas, Paket") {
            bar("VORSICHT GLAS", 220f); sym("🍷", 178f, 290f, 460f); rule(810f); text("Nicht werfen", 50f, 850f, 716f, 80f, bold = true, align = C); text("Nicht stapeln", 50f, 960f, 716f, 80f, bold = true, align = C)
            black(0f, 1116f, 816f, 100f)
        }
        t("Handhabung") {
            for ((i, s) in listOf("🍷" to "Zerbrechlich", "⬆" to "Diese Seite oben", "☂" to "Vor Nässe schützen", "🚫" to "Nicht stapeln").withIndex()) {
                val x = 30f + i % 2 * 386; val y = 30f + i / 2 * 586
                rect(x, y, 370f, 570f, "round", 6f); sym(s.first, x + 55, y + 70, 260f); text(s.second, x + 20, y + 440, 330f, 56f, bold = true, align = C)
            }
        }
        t("Schweres Paket") {
            bar("SCHWER", 260f); sym("🏋", 228f, 310f, 360f); text("~#25 kg", 50f, 720f, 716f, 170f, HEAD, true, align = C); rule(940f); text("Bitte zu zweit tragen", 50f, 1000f, 716f, 80f, bold = true, align = C)
        }
        t("Kühl lagern") {
            frame("double", 16f); sym("❄", 218f, 90f, 380f); text("KÜHL LAGERN", 70f, 520f, 676f, 120f, HEAD, true, align = C); text("~#2–8 °C", 70f, 690f, 676f, 150f, HEAD, true, align = C)
            rule(890f, 100f, 616f); text("Sofort auspacken", 70f, 930f, 676f, 60f, bold = true, align = C); text("~Inhalt", 70f, 1040f, 676f, 48f, align = C)
        }
        t("Versandlabel Lithium-Akkus") {
            sender(50f, 40f); sym("📦", 620f, 40f, 140f); rule(212f); receiver(50f, 232f, 716f, 0.95f); battery(0f, 590f, 816f, 210f)
            text("#UN 3481", 50f, 826f, 716f, 56f, HEAD, true, align = C); notice(50f, 894f, 716f); rule(940f); code("Sendungsnr.:", "1234567890", 50f, 960f, 716f, 220f)
        }
        t("Akku-Kennzeichen UN 3481") {
            text("~Vor- und Nachname", 40f, 40f, 736f, 64f, bold = true); text("~Straße, Hausnr.", 40f, 128f, 736f, 54f); text("~PLZ Ort", 40f, 204f, 736f, 74f, bold = true); text("~Land", 40f, 306f, 260f, 40f)
            text("Nur mit roter Schraffur gültig", 320f, 312f, 456f, 30f, align = R); mark(edge, 400f + edge, 816f - 2 * edge)
        }
        t("Lithium-Akkus mit Kennzeichenfeld") {
            text("~Absender", 30f, 24f, 756f, 30f); rule(66f, 30f, 756f); text("~Vor- und Nachname", 30f, 86f, 756f, 62f, bold = true); text("~Straße, Hausnr.", 30f, 166f, 756f, 52f); text("~PLZ Ort", 30f, 240f, 756f, 72f, bold = true); text("~Land", 30f, 336f, 756f, 40f)
            rect(8f, 408f, 800f, 800f, "dash", 4f); sym("🔋", 308f, 560f, 200f); text("Hier rotes Akku-Kennzeichen aufkleben", 60f, 810f, 696f, 50f, bold = true, align = C); text("#100 × 100 mm", 60f, 890f, 696f, 44f, align = C)
        }
        t("Achtung Lithium-Akkus") {
            battery(0f, 0f, 816f, 280f); text("#UN 3481", 50f, 316f, 716f, 90f, HEAD, true, align = C)
            for ((i, s) in listOf("Nicht beschädigen oder quetschen", "Vor Hitze und Nässe schützen", "Bei Schäden nicht befördern").withIndex()) text(s, 50f, 444f + i * 72, 716f, 48f, bold = true, align = C)
            notice(50f, 664f, 716f); rule(716f); receiver(50f, 740f, 716f, 1.1f)
        }
        t("Zur Abholung") {
            bar("ABHOLUNG"); text("~Vor- und Nachname", 50f, 200f, 716f, 84f, bold = true); rule(330f)
            field("Telefon", "~#0123 456789", 50f, 360f, 716f, 54f); field("Abholen bis", "~Datum", 50f, 490f, 340f, 54f); field("Anzahl", "~#1", 426f, 490f, 340f, 54f)
            rule(620f); text("Bezahlt", 50f, 660f, 300f, 28f); tick("Ja", 50f, 700f, 200f, 50f); tick("Nein", 300f, 700f, 240f, 50f)
            rule(800f); code("Auftragsnr.:", "A-10042", 50f, 840f, 716f, 330f)
        }
        t("Rücksendeschein") {
            bar("RÜCKSENDUNG"); blank("Vor- und Nachname", 50f, 180f, 716f); blank("Bestellnr.", 50f, 300f, 340f); blank("Datum", 426f, 300f, 340f)
            text("Grund der Rücksendung", 50f, 440f, 716f, 38f, bold = true); ticks(listOf("Passt nicht", "Gefällt nicht", "Beschädigt", "Falscher Artikel", "Anderer Grund"), 50f, 500f, 716f, 66f)
            rule(850f); text("Ich möchte", 50f, 880f, 716f, 38f, bold = true); tick("Geld zurück", 50f, 940f, 340f); tick("Umtausch", 426f, 940f, 340f)
            text("Bemerkung", 50f, 1020f, 716f, 28f); lines(50f, 1040f, 716f, 2, 64f)
        }
        t("Packliste") { bar("PACKLISTE"); ticks(List(13) { "" }, 50f, 190f, 716f, 76f, 44f) }
        t("Lagerplatz groß") {
            val id = text("~#A-01-03", 40f, 60f, 736f, 230f, HEAD, true, align = C); mirror(Kind.BARCODE, "{field:$id}", 60f, 340f, 696f, 300f)
            rule(690f); field("Inhalt", "~Inhalt", 50f, 720f, 716f, 72f); field("Höchstlast", "~#500 kg", 50f, 880f, 716f, 72f); rule(1030f); sym("⬆", 338f, 1050f, 140f)
        }
        t("Wareneingang") {
            bar("WARENEINGANG"); grid(50f, 180f, 716f, 640f, listOf(1.1f, 2.2f), 7, listOf("Datum", "Lieferant", "Bestellnr.", "Artikel", "Menge", "Charge", "Lagerplatz").map { listOf(it) }, 34f, head = false, side = true)
            tick("Vollständig", 50f, 870f, 340f, 50f); tick("Beschädigt", 426f, 870f, 340f, 50f); blank("Bemerkung", 50f, 960f, 716f); blank("Geprüft von", 50f, 1080f, 716f)
        }
        t("Kommissionierung") {
            bar("KOMMISSIONIERUNG", 120f); blank("Auftragsnr.", 50f, 150f, 340f); blank("Kunde", 426f, 150f, 340f)
            grid(50f, 270f, 716f, 800f, listOf(1.4f, 3f, 1.1f, 0.6f), 12, listOf(listOf("Lagerplatz", "Artikel", "Menge", "#✓"))); blank("Gepackt von", 50f, 1092f, 716f)
        }
        t("Ware gesperrt") {
            bar("GESPERRT", 240f); sym("🚫", 248f, 280f, 320f); rule(640f); field("Grund", "~Grund", 50f, 670f, 716f, 64f); field("Artikel", "~Artikel", 50f, 810f, 716f, 64f)
            blank("Datum", 50f, 960f, 340f); blank("Vor- und Nachname", 426f, 960f, 340f); text("Nicht verwenden", 50f, 1100f, 716f, 64f, bold = true, align = C)
        }
        t("Artikelkarton") {
            text("~Artikel", 50f, 50f, 716f, 100f, bold = true); text("~Beschreibung", 50f, 180f, 716f, 46f); rule(260f)
            field("Menge", "~#24", 50f, 290f, 340f, 110f); field("Gewicht", "~#12 kg", 426f, 290f, 340f, 110f); rule(470f)
            field("Charge", "~#L2027-01", 50f, 500f, 340f, 50f); field("haltbar bis", "~Datum", 426f, 500f, 340f, 50f); rule(620f); code("Artikelnr.:", "4711-0815", 50f, 670f, 716f, 490f)
        }
        t("Reparaturauftrag") {
            bar("REPARATUR"); blank("Kunde", 50f, 170f, 716f); blank("Telefon", 50f, 280f, 340f); blank("Datum", 426f, 280f, 340f); blank("Gerät", 50f, 390f, 716f); blank("Seriennr.", 50f, 500f, 716f)
            text("Fehler", 50f, 620f, 716f, 28f); lines(50f, 640f, 716f, 4, 66f); text("Zubehör", 50f, 930f, 716f, 28f); lines(50f, 950f, 716f, 1, 50f)
            rule(1040f); tick("Kostenvoranschlag", 50f, 1070f, 716f); tick("Garantie", 50f, 1130f, 716f)
        }

        b.cat = Templates.PERSONAL
        t("Umzugskarton mit Inhalt") {
            bar("~Raum", 200f); text("Inhalt", 50f, 230f, 716f, 36f, bold = true); lines(50f, 260f, 716f, 8, 72f)
            rule(880f); ticks(listOf("Zerbrechlich", "Schwer", "Zuerst auspacken"), 50f, 910f, 480f, 86f, 54f); sym("📦", 560f, 920f, 200f)
        }
        t("Umzugskarton zum Ankreuzen") {
            bar("UMZUG", 150f); ticks(listOf("Küche", "Wohnzimmer", "Schlafzimmer", "Kinderzimmer", "Badezimmer"), 50f, 200f, 340f, 110f, 50f); ticks(listOf("Büro", "Flur", "Keller", "Garage", "Dachboden"), 430f, 200f, 340f, 110f, 50f)
            rule(760f); text("Inhalt", 50f, 790f, 300f, 30f); lines(50f, 800f, 716f, 2, 84f); rule(1020f)
            text("Karton-Nr.", 50f, 1070f, 300f, 54f); text("#{counter:1}", 420f, 1044f, 340f, 120f, HEAD, true)
        }
        t("Haustier vermisst") {
            black(0f, 0f, 816f, 210f); text("VERMISST", 60f, 40f, 696f, 130f, HEAD, true, true, C); rect(128f, 250f, 560f, 440f, "", 5f); sym("🐈", 258f, 320f, 300f)
            text("~Name", 50f, 720f, 716f, 96f, bold = true, align = C); text("~Aussehen und Merkmale", 50f, 840f, 716f, 46f, align = C); text("~Zuletzt gesehen", 50f, 906f, 716f, 46f, align = C)
            rule(980f); text("Bitte anrufen", 50f, 1000f, 716f, 40f, align = C); text("~Telefon", 50f, 1060f, 716f, 100f, bold = true, align = C)
        }
        t("Medikamentenplan") {
            text("Medikamentenplan", 50f, 40f, 716f, 60f, bold = true); blank("Vor- und Nachname", 50f, 120f, 340f); blank("Ab", 426f, 120f, 340f)
            grid(50f, 240f, 716f, 930f, listOf(2.6f, 1f, 1f, 1f, 1f), 12, listOf(listOf("Mittel", "Früh", "Mittag", "Abend", "Nacht")))
        }
        t("Putzplan") {
            text("🧹", 50f, 40f, 90f, 90f, SYMBOL_FONT, true); text("Putzplan", 160f, 46f, 600f, 76f, bold = true)
            grid(50f, 160f, 716f, 1010f, listOf(2.4f) + List(7) { 1f }, 11, listOf(listOf("") + days(7, TextStyle.SHORT_STANDALONE), listOf("Bad"), listOf("Küche"), listOf("Staubsaugen"), listOf("Wischen"), listOf("Müll"), listOf("Wäsche"), listOf("Fenster")), 32f)
        }
        t("Einkaufsliste") {
            frame("round"); text("🛒", 60f, 50f, 90f, 90f, SYMBOL_FONT, true); text("Einkaufsliste", 180f, 50f, 570f, 84f, "patrickhand", true); rule(160f, 50f, 716f)
            for (x in listOf(50f, 426f)) ticks(List(13) { "" }, x, 200f, 340f, 74f)
        }
        t("Belohnungstafel") {
            frame("stars", 10f); text("Sternesammler", 90f, 90f, 636f, 84f, "chewy", align = C); text("~Name", 90f, 196f, 636f, 76f, "fredoka", true, align = C)
            for (i in 0 until 20) b.put(Element(0, Kind.RECT, (108f + i % 4 * 158) * kx + 63 * (kx - k), (310f + i / 4 * 136) * ky, 126 * k, 126 * k, style = "circle", stroke = 4f))
            text("Meine Belohnung", 90f, 1010f, 636f, 34f, "fredoka", align = C); text("~wofür?", 90f, 1054f, 636f, 62f, "fredoka", true, align = C)
        }

        b.cat = Templates.PARTY
        t("Einladungskarte") {
            frame("vintage", 14f); text("Einladung", 110f, 120f, 596f, 130f, "greatvibes", align = C); line("swirl", 268f, 280f, 280f)
            text("~Anlass", 110f, 370f, 596f, 80f, "playfairdisplay", true, align = C); text("~Vor- und Nachname", 110f, 490f, 596f, 50f, "playfairdisplay", align = C)
            field2("Wann", "~Datum und Uhrzeit", 600f); field2("Wo", "~Ort", 760f); field2("Zusagen bis", "~Datum", 920f)
        }
        t("Menükarte") {
            frame("deco", 14f); text("Menü", 110f, 110f, 596f, 120f, "greatvibes", align = C); line("diamond", 268f, 260f, 280f)
            for ((i, s) in listOf("Vorspeise", "Hauptgang", "Dessert", "Getränke").withIndex()) { val y = 340f + i * 190; text(s, 110f, y, 596f, 34f, "josefinsans", align = C); text("~" + listOf("Vorspeise", "Gericht", "Dessert", "Getränke")[i], 110f, y + 56, 596f, 56f, "playfairdisplay", true, align = C) }
        }
        t("Geburtstagskarte") {
            frame("bunting", 10f); sym("🎂", 268f, 150f, 280f); text("Alles Gute zum Geburtstag", 90f, 470f, 636f, 110f, "lobster", align = C); text("~Name", 90f, 620f, 636f, 130f, "pacifico", align = C)
            lines(120f, 780f, 576f, 4, 76f)
        }
        b.cat = Templates.XMAS
        t("Wunschzettel") {
            frame("snow", 10f); text("Mein Wunschzettel", 100f, 110f, 616f, 90f, "mountainsofchristmas", true, align = C); sym("🎅", 318f, 220f, 180f)
            lines(110f, 420f, 596f, 7, 80f); text("~von Name", 110f, 1030f, 596f, 66f, "mountainsofchristmas", true, align = C)
        }
        b.cat = Templates.JAR
        t("Weinetikett groß") {
            frame("victorian", 14f); sym("🍇", 308f, 150f, 200f); text("~Weingut", 130f, 390f, 556f, 48f, "josefinsans", align = C); text("~Wein", 130f, 480f, 556f, 140f, "greatvibes", align = C)
            line("leaf", 248f, 670f, 320f); text("~Jahrgang", 130f, 760f, 556f, 80f, "playfairdisplay", true, align = C); text("~Rebsorte und Lage", 130f, 890f, 556f, 40f, "josefinsans", align = C); text("~#0,75 l · 12,5 % vol", 130f, 970f, 556f, 34f, "josefinsans", align = C)
        }
        b.cat = Templates.OFFICE
        t("Öffnungszeiten") {
            bar("ÖFFNUNGSZEITEN", 160f); val d = days(7)
            grid(50f, 210f, 716f, 760f, listOf(1.3f, 1.6f), 7, d.mapIndexed { i, s -> listOf(s, if (i < 5) "#9:00 – 18:00" else if (i == 5) "#9:00 – 13:00" else "geschlossen") }, 42f, head = false, side = true)
            text("~Firma", 50f, 1010f, 716f, 64f, bold = true, align = C); text("~Telefon", 50f, 1100f, 716f, 48f, align = C)
        }
    }

    private fun line(style: String, x: Float, y: Float, w: Float) { val e = b.fitLine(style, w * kx, 3f); b.put(e.copy(x = x * kx, y = y * ky)) }
    private fun field2(label: String, value: String, y: Float) { text(label, 110f, y, 596f, 36f, "josefinsans", align = C); text(value, 110f, y + 50, 596f, 56f, "playfairdisplay", true, align = C) }

    private fun landscape() {
        b.cat = Templates.SHIPPING
        t("Versandlabel quer") {
            sender(50f, 40f, 420f); field("Referenz", "~Referenz", 50f, 230f, 420f, 40f); field("Gewicht", "~Gewicht", 50f, 330f, 420f, 40f); black(500f, 40f, 3f, 390f)
            receiver(540f, 40f, 626f, 1.1f); rule(450f); code("Sendungsnr.:", "1234567890", 50f, 480f, 1116f, 290f)
        }
        t("Lithium-Akkus quer") {
            battery(0f, 0f, 1216f, 230f); sender(50f, 260f, 400f); black(480f, 260f, 3f, 510f); receiver(520f, 260f, 646f, 1.1f); rule(440f, 50f, 400f)
            for ((i, s) in listOf("Akkus im Gerät" to "#UN 3481", "Akkus beim Gerät" to "#UN 3481", "Nur Akkus" to "#UN 3480").withIndex()) { tick(s.first, 50f, 474f + i * 80, 290f, 44f); text(s.second, 350f, 476f + i * 80, 110f, 36f, bold = true) }
            notice(50f, 736f, 410f); rule(650f, 520f, 646f); text("~Referenz", 520f, 680f, 400f, 44f); sym("📦", 1040f, 670f, 120f)
        }
        t("Akku-Kennzeichen UN 3481 quer") {
            mark(edge, edge, 816f - 2 * edge)
            sender(846f, 40f, 340f); rule(210f, 846f, 340f); receiver(846f, 240f, 340f, 1.1f); text("Nur mit roter Schraffur gültig", 846f, 740f, 340f, 30f)
        }
        t("Zerbrechlich quer") {
            bar("VORSICHT, ZERBRECHLICH!", 200f); for ((i, s) in listOf("🍷" to "Zerbrechlich", "⬆" to "Diese Seite oben", "☂" to "Vor Nässe schützen").withIndex()) { sym(s.first, 110f + i * 368, 260f, 260f); text(s.second, 75f + i * 368, 570f, 330f, 54f, bold = true, align = C) }
            black(0f, 696f, 1216f, 120f)
        }
        t("Lagerplatz quer") {
            val id = text("~#A-01-03", 50f, 50f, 760f, 250f, HEAD, true); mirror(Kind.QR, "{field:$id}", 840f, 40f, 330f, 330f); rule(420f, 50f, 1116f)
            field("Inhalt", "~Inhalt", 50f, 450f, 740f, 80f); field("Höchstlast", "~#500 kg", 830f, 450f, 336f, 80f); mirror(Kind.BARCODE, "{field:$id}", 50f, 600f, 1116f, 170f)
        }
        t("Umzugskarton quer") {
            black(0f, 0f, 1216f, 170f); text("~Raum", 50f, 32f, 760f, 106f, HEAD, true, true); text("#{counter:1}", 966f, 32f, 200f, 106f, HEAD, true, true, R)
            text("Inhalt", 50f, 200f, 600f, 34f, bold = true); lines(50f, 220f, 680f, 7, 76f); ticks(listOf("Zerbrechlich", "Schwer", "Zuerst auspacken"), 790f, 220f, 380f, 90f, 54f); sym("📦", 860f, 520f, 240f)
        }
        t("Inventurliste") {
            text("Inventur", 50f, 36f, 400f, 64f, bold = true); blank("Datum", 560f, 30f, 280f); blank("Vor- und Nachname", 880f, 30f, 286f)
            grid(50f, 150f, 1116f, 620f, listOf(1.4f, 3.4f, 1f, 1f, 2f), 10, listOf(listOf("Lagerplatz", "Artikel", "Soll", "Ist", "Bemerkung")))
        }
        b.cat = Templates.PERSONAL
        t("Wochenplan") {
            text("Wochenplan", 50f, 34f, 700f, 70f, bold = true); blank("Woche", 880f, 30f, 286f)
            grid(30f, 140f, 1156f, 640f, List(7) { 1f }, 2, listOf(days(7, TextStyle.SHORT_STANDALONE)), 36f, top = 0.12f)
        }
        t("Stundenplan") {
            text("🎒", 50f, 26f, 84f, 84f, SYMBOL_FONT, true); text("Stundenplan", 160f, 30f, 480f, 76f, "patrickhand", true); blank("Vor- und Nachname", 680f, 26f, 260f); blank("Klasse", 970f, 26f, 196f)
            grid(30f, 140f, 1156f, 640f, listOf(0.5f) + List(5) { 1f }, 9, listOf(listOf("") + days(5)) + (1..8).map { listOf("#$it") }, 32f, side = true)
        }
        t("Zu verkaufen") {
            bar("ZU VERKAUFEN", 180f); text("~Artikel", 50f, 220f, 1116f, 110f, bold = true, align = C); text("~Beschreibung", 50f, 360f, 1116f, 54f, align = C)
            text("~#150 €", 50f, 460f, 1116f, 150f, HEAD, true, align = C); rule(660f); text("~Telefon", 50f, 690f, 1116f, 80f, bold = true, align = C)
        }
        b.cat = Templates.PARTY
        t("Reserviert") {
            frame("double", 16f); text("Reserviert", 100f, 130f, 1016f, 230f, "greatvibes", align = C); line("swirl", 448f, 410f, 320f)
            text("~für Name", 100f, 500f, 1016f, 90f, "playfairdisplay", true, align = C); text("~Datum und Uhrzeit", 100f, 630f, 1016f, 54f, "playfairdisplay", align = C)
        }
        t("Buffetschild") {
            frame("curls", 14f); text("~Gericht", 130f, 150f, 956f, 150f, "courgette", align = C); text("~Beschreibung", 130f, 340f, 956f, 56f, "raleway", align = C); rule(450f, 258f, 700f)
            tick("Vegetarisch", 180f, 500f, 400f, 50f); tick("Vegan", 660f, 500f, 400f, 50f); text("Allergene", 180f, 600f, 200f, 36f, bold = true); rule(638f, 400f, 636f, 2f)
        }
        t("Gutschein groß") {
            frame("ticket", 14f); text("Gutschein", 120f, 100f, 976f, 180f, "lobster", align = C); text("~wofür?", 120f, 330f, 976f, 100f, "playfairdisplay", true, align = C); rule(480f, 308f, 600f)
            field3("Für", "~Name", 120f); field3("Von", "~Name", 458f); field3("Gültig bis", "~Datum", 796f)
        }
        t("Urkunde") {
            frame("acanthus", 12f); text("Urkunde", 170f, 110f, 876f, 130f, "cinzel", true, align = C); text("~Vor- und Nachname", 170f, 290f, 876f, 110f, "greatvibes", align = C)
            text("~wofür?", 170f, 440f, 876f, 54f, "playfairdisplay", align = C); sym("🏆", 538f, 530f, 140f); rule(640f, 180f, 280f); text("Datum", 180f, 656f, 280f, 30f, align = C); rule(640f, 756f, 280f); text("Unterschrift", 756f, 656f, 280f, 30f, align = C)
        }
        b.cat = Templates.XMAS
        t("Weihnachtskarte") {
            frame("lights", 10f); sym("🎄", 110f, 180f, 340f); text("Frohe Weihnachten", 490f, 170f, 610f, 130f, "mountainsofchristmas", true, align = C); text("und ein gutes neues Jahr", 490f, 330f, 610f, 54f, "mountainsofchristmas", true, align = C)
            lines(500f, 400f, 590f, 2, 72f); text("~wünscht Name", 490f, 580f, 610f, 80f, "greatvibes", align = C)
        }
        b.cat = Templates.JAR
        t("Rezeptkarte") {
            frame("round"); text("~Gericht", 60f, 50f, 760f, 90f, "courgette"); field("Portionen", "~#4", 860f, 46f, 130f, 50f); field("Minuten", "~#30", 1020f, 46f, 140f, 50f); rule(170f, 50f, 1116f)
            text("Zutaten", 60f, 196f, 360f, 42f, "courgette"); lines(60f, 236f, 360f, 8, 64f); black(450f, 196f, 3f, 556f); text("Zubereitung", 484f, 196f, 670f, 42f, "courgette"); lines(484f, 236f, 670f, 8, 64f)
        }
        b.cat = Templates.OFFICE
        t("Gäste-WLAN") {
            frame("round", 14f, 5f); text("📶", 70f, 60f, 110f, 110f, SYMBOL_FONT, true); text("Gäste-WLAN", 210f, 70f, 470f, 90f, bold = true)
            text("Netzname", 70f, 270f, 600f, 34f); val n = text("~Netzname", 70f, 320f, 600f, 80f, bold = true); text("Passwort", 70f, 480f, 600f, 34f); val p = text("~Passwort", 70f, 530f, 600f, 80f, "courierprime", true)
            mirror(Kind.QR, "WIFI:T:WPA;S:{field:$n};P:{field:$p};;", 730f, 150f, 420f, 420f); text("Hier scannen", 730f, 610f, 420f, 46f, align = C)
        }
        t("Besprechungsraum") {
            bar("~Raum", 170f); text("👥", 50f, 200f, 70f, 70f, SYMBOL_FONT, true); text("Besprechung", 140f, 204f, 500f, 60f, bold = true); blank("Datum", 880f, 186f, 286f)
            grid(50f, 300f, 1116f, 470f, listOf(1f, 1f, 3.4f, 2f), 7, listOf(listOf("Von", "Bis", "Thema", "Bemerkung")), 34f)
        }
        b.cat = Templates.CABLE
        t("Sicherungsplan") {
            text("⚡", 50f, 30f, 80f, 80f, SYMBOL_FONT, true); text("Sicherungsplan", 150f, 36f, 620f, 66f, bold = true); blank("Verteiler", 860f, 26f, 306f)
            val rows = (1..8).map { listOf("#F$it", "", "", "#F${it + 8}", "", "") }
            grid(30f, 140f, 1156f, 640f, listOf(0.6f, 2.6f, 0.8f, 0.6f, 2.6f, 0.8f), 9, listOf(listOf("##", "Raum", "#A", "##", "Raum", "#A")) + rows, 32f)
        }
        t("Patchfeld") {
            text("🌐", 50f, 30f, 80f, 80f, SYMBOL_FONT, true); text("Patchfeld", 150f, 36f, 500f, 66f, bold = true); blank("Schrank", 860f, 26f, 306f)
            grid(30f, 140f, 1156f, 640f, listOf(0.6f, 2f, 0.6f, 2f, 0.6f, 2f), 9, listOf(listOf("#Port", "Ziel", "#Port", "Ziel", "#Port", "Ziel")) + (1..8).map { listOf("#$it", "", "#${it + 8}", "", "#${it + 16}", "") }, 32f)
        }
    }
    private fun field3(label: String, value: String, x: Float) { text(label, x, 560f, 300f, 34f, align = C); text(value, x, 610f, 300f, 60f, "playfairdisplay", true, align = C) }
}
