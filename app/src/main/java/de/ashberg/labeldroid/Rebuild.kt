package de.ashberg.labeldroid

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Baut aus den Teilen eines gescannten Etiketts Elemente: gleiche Lage, ähnliche Schrift, Codes mit demselben Inhalt. */
class Rebuild(private val renderer: Renderer) {
    /** Schrift, die einer Zeile am ähnlichsten sieht; [h] und [w] sind die Maße der Tinte bei [REF]. */
    private class Look(val font: String, val bold: Boolean, val italic: Boolean, val score: Float, val w: Float, val h: Float)
    private class Line(val piece: Piece.Words, val looks: List<Look>)
    private class Set(val e: Element, val base: Float)

    /** Abbildung vom Scan auf das Etikett. */
    private class Place(val kx: Float, val ky: Float, val x: Float, val y: Float) {
        val k = min(kx, ky)
        fun box(a: Area) = Box(x + a.x * kx, y + a.y * ky, a.w * kx, a.h * ky)
    }

    private fun place(s: Scanned, round: Boolean, d: Doc): Place {
        val pw = d.paperW.toFloat(); val ph = d.paperH.toFloat()
        var kx = pw / s.w; var ky = ph / s.h
        if (d.round && !round) sqrt((s.w / pw) * (s.w / pw) + (s.h / ph) * (s.h / ph)).let { kx = 1 / it; ky = kx }
        // Kleine Unterschiede im Seitenverhältnis gleicht die Lage aus, sonst bleibt der Inhalt unverzerrt in der Mitte.
        else if (abs(ln(kx / ky)) > 0.2f) min(kx, ky).let { kx = it; ky = it }
        return Place(kx, ky, (d.w - s.w * kx) / 2, (d.h - s.h * ky) / 2)
    }

    /** [round]: Der Scan ist rund. [store] legt ein Bild ab und nennt seinen Namen. */
    fun elements(s: Scanned, round: Boolean, d: Doc, store: (Bitmap) -> String): List<Element> {
        val at = place(s, round, d)
        val out = ArrayList<Element>()
        fun add(e: Element) { out += e.copy(id = out.size + 1L) }
        for (p in s.pieces) when (p) {
            is Piece.Frame -> at.box(p.box).let { b -> add(Element(0, Kind.RECT, b.x, b.y, max(8f, b.w), max(8f, b.h), filled = p.filled, style = p.style, stroke = (p.stroke * at.k).roundToInt().coerceIn(2, 24).toFloat())) }
            is Piece.Rule -> at.box(p.box).let { b ->
                val t = (p.stroke * at.k).roundToInt().coerceIn(2, 24).toFloat()
                add(if (p.box.w >= p.box.h) Element(0, Kind.LINE, b.x, b.cy - t / 2, b.w, t, stroke = t) else Element(0, Kind.LINE, b.cx - t / 2, b.y, t, b.h, rot = 1, stroke = t))
            }
            is Piece.Picture -> at.box(p.box).let { b ->
                val f = min(1f, 1000f / max(p.image.w, p.image.h)); val g = if (f < 1) p.image.scaled(max(1, (p.image.w * f).toInt()), max(1, (p.image.h * f).toInt())) else p.image
                add(Element(0, Kind.IMAGE, b.x, b.y, max(8f, b.w), max(8f, b.h), image = store(Sheet.bitmap(g)), dither = false))
            }
            else -> Unit
        }
        for (e in texts(s.pieces.filterIsInstance<Piece.Words>(), at, d)) add(e)
        val others = out.filter { it.kind != Kind.RECT }.map { it.box }
        for (p in s.pieces.filterIsInstance<Piece.Symbol>()) add(code(p, at.box(p.box), d, others))
        return out
    }

    // ---- Codes ---------------------------------------------------------------------------------

    /** Ganze Druckpunkte je Modul, möglichst nah am Original; größer nur, wenn daneben Platz ist. */
    private fun code(p: Piece.Symbol, b: Box, d: Doc, others: List<Box>): Element {
        val c = p.code; val odd = p.code.rot % 2 != 0 && c.two != Code2D.DATA_MATRIX
        val w = if (odd) b.h else b.w; val h = if (odd) b.w else b.h
        val raw = if (c.one != null) Element(0, Kind.BARCODE, text = c.text, bars = c.one, caption = p.caption, above = p.above, rot = c.rot)
            else Element(0, Kind.QR, text = c.text, code = c.two!!, level = c.level, rot = c.rot)
        fun sized(w: Float): Element {
            fun fit(h: Float) = renderer.fitSize(raw.copy(w = if (odd) h else w, h = if (odd) w else h, maxW = w, maxH = if (c.two == Code2D.PDF417) max(h, w / 8) else 0f))
            // Striche dürfen kürzer werden, damit der Code aufs Etikett passt; schmaler würde er schlechter lesbar.
            val room = (if (odd) d.w else d.h).toFloat()
            var e = fit(h); val over = (if (odd) e.w else e.h) - room
            if (c.one != null && over > 0) e = fit(max(room / 3, h - over))
            // Die Lage gilt für die Striche, nicht für die Ziffer links daneben.
            val (sx, sy) = Layout.turn(-renderer.eanLead(e) / 2, 0f, e.rot * 90f)
            return e.copy(x = (b.cx + sx - e.w / 2).coerceIn(0f, max(0f, d.w - e.w)), y = (b.cy + sy - e.h / 2).coerceIn(0f, max(0f, d.h - e.h)))
        }
        val n = renderer.modules(raw) ?: return sized(w)
        fun free(e: Element) = e.x >= 0 && e.y >= 0 && e.box.r <= d.w && e.box.b <= d.h && others.none { o -> min(o.r, e.box.r) - max(o.x, e.box.x) > 1 && min(o.b, e.box.b) - max(o.y, e.box.y) > 1 && (min(o.r, b.r) - max(o.x, b.x) <= 1 || min(o.b, b.b) - max(o.y, b.y) <= 1) }
        val best = max(1, (w / n).roundToInt())
        // Unter zwei Punkten je Modul sind Codes kaum lesbar.
        return (listOf(max(2, best)) + (best downTo 1)).map { sized(renderer.codeWidth(raw.copy(w = if (odd) h else w, h = if (odd) w else h), it) ?: (it * n).toFloat()) }.let { l -> l.find(::free) ?: l.last() }.let { Layout.inside(it, d) }
    }

    // ---- Schrift -------------------------------------------------------------------------------

    private fun looks(p: Piece.Words): List<Look> {
        val h = 40; val w = (p.ink.w * h / p.ink.h.toFloat()).roundToInt().coerceIn(4, 1600)
        val want = p.ink.scaled(w, h)
        val inkWant = want.px.sumOf { 255 - (it.toInt() and 0xFF) }.toFloat()
        return CANDIDATES.flatMap { f -> listOf(false, true).map { Triple(f, it, false) } + if (f in ITALIC) listOf(Triple(f, false, true)) else emptyList() }.map { (font, bold, italic) ->
            val e = renderer.fitSize(Element(0, Kind.TEXT, text = p.text, font = font, size = REF, bold = bold, italic = italic))
            val got = Sheet.gray(renderer.picture(e).let { b -> Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { o -> android.graphics.Canvas(o).run { drawColor(android.graphics.Color.WHITE); drawBitmap(b, 0f, 0f, null) } } }).scaled(w, h)
            var diff = 0f; var ink = 0f
            for (i in got.px.indices) { val a = got.px[i].toInt() and 0xFF; diff += abs(a - (want.px[i].toInt() and 0xFF)); ink += 255 - a }
            val wide = abs(ln((e.w / e.h) / (w / h.toFloat())))
            Look(font, bold, italic, 1 - diff / max(1f, ink + inkWant) - 1.2f * wide, e.w, e.h)
        }
    }

    private fun texts(pieces: List<Piece.Words>, at: Place, d: Doc): List<Element> {
        val lines = pieces.map { Line(it, looks(it)) }
        if (lines.isEmpty()) return emptyList()
        // Auf einem Etikett steht meist nur eine Schrift. Knappe Entscheidungen fallen deshalb zugunsten der häufigsten.
        val usual = CANDIDATES.maxBy { f -> lines.sumOf { l -> (l.looks.filter { it.font == f }.maxOf { it.score } * min(20, l.piece.text.length)).toDouble() } }
        val sets = lines.map { l ->
            val top = l.looks.maxBy { it.score }; val own = l.looks.filter { it.font == usual }.maxBy { it.score }
            val look = if (own.score > top.score - 0.06f) own else top
            val b = at.box(l.piece.box); val odd = l.piece.rot % 2 != 0
            val w = if (odd) b.h else b.w; val h = if (odd) b.w else b.h
            val high = REF * h / look.h; val wide = REF * w / look.w
            val size = (if (l.piece.text.length < 4) min(high, wide * 1.1f) else min(sqrt(high * wide), wide * 1.03f)).coerceIn(6f, 400f)
            var e = renderer.fitSize(Element(0, Kind.TEXT, text = l.piece.text, font = look.font, bold = look.bold, italic = look.italic, size = size, rot = l.piece.rot, white = l.piece.white, align = HAlign.LEFT))
            e = e.copy(x = b.cx - e.w / 2, y = b.cy - e.h / 2)
            Set(e, e.y + if (odd) 0f else renderer.metrics(e).baseline)
        }
        return paragraphs(sets, d)
    }

    /** Fasst untereinander stehende Zeilen gleicher Schrift zu einem Text zusammen; er lässt sich dann im Ganzen bearbeiten. */
    private fun paragraphs(sets: List<Set>, d: Doc): List<Element> {
        val out = ArrayList<Element>(); val left = sets.sortedBy { it.e.y }.toMutableList()
        while (left.isNotEmpty()) {
            val group = mutableListOf(left.removeAt(0))
            fun same(a: Float, b: Float, tol: Float) = abs(a - b) < tol
            fun aligned(l: List<Set>): HAlign? {
                val tol = l[0].e.size * 0.35f
                return listOf(HAlign.LEFT to { e: Element -> e.x }, HAlign.CENTER to { e: Element -> e.x + e.w / 2 }, HAlign.RIGHT to { e: Element -> e.x + e.w })
                    .map { (a, f) -> a to l.maxOf { f(it.e) } - l.minOf { f(it.e) } }.filter { it.second < tol }.minByOrNull { it.second }?.first
            }
            if (group[0].e.rot == 0) while (true) {
                val a = group.last()
                val gap = if (group.size > 1) a.base - group[group.size - 2].base else 0f
                val next = left.filter { b ->
                    b.e.rot == 0 && b.e.white == a.e.white && b.e.font == a.e.font && b.e.bold == a.e.bold && b.e.italic == a.e.italic && same(b.e.size, a.e.size, a.e.size * 0.15f) &&
                        b.base - a.base in a.e.size * 0.9f..a.e.size * 1.9f && (gap == 0f || same(b.base - a.base, gap, a.e.size * 0.2f)) && aligned(group + b) != null
                }.minByOrNull { it.base } ?: break
                // Steht etwas anderes dazwischen oder daneben, bleiben die Zeilen für sich.
                if (left.any { it !== next && abs(it.base - next.base) < next.e.size * 0.5f && it.e.rot == 0 }) break
                group += next; left -= next
            }
            val first = group[0].e
            val x = group.minOf { it.e.x }; val r = group.maxOf { it.e.x + it.e.w }; val y = group.minOf { it.e.y }; val b = group.maxOf { it.e.y + it.e.h }
            val align = if (group.size > 1) aligned(group)!! else if (abs(first.x + first.w / 2 - d.w / 2f) < max(4f, d.w * 0.02f)) HAlign.CENTER
                else if (d.w - first.x - first.w < first.x / 2) HAlign.RIGHT else HAlign.LEFT
            var e = first
            if (group.size > 1) {
                val size = group.map { it.e.size }.average().toFloat()
                e = renderer.fitSize(first.copy(text = group.joinToString("\n") { it.e.text }, size = size, lineGap = (group.last().base - group[0].base) / (group.size - 1) / size))
            }
            if (e.w > d.w || e.h > d.h) e = renderer.fitInto(e, d.w.toFloat(), d.h.toFloat(), e.size)
            val px = when (align) { HAlign.LEFT -> x; HAlign.CENTER -> (x + r - e.w) / 2; HAlign.RIGHT -> r - e.w }
            out += e.copy(align = align, x = px.coerceIn(0f, max(0f, d.w - e.w)), y = ((y + b - e.h) / 2).coerceIn(0f, max(0f, d.h - e.h)))
        }
        return out
    }

    companion object {
        private const val REF = 60f
        private val CANDIDATES = listOf("sans", "sans-condensed", "serif", "monospace", "lato", "montserrat", "poppins", "oswald", "barlowcondensed", "bebasneue", "zillaslab", "playfairdisplay", "courierprime", "caveat")
        private val ITALIC = setOf("sans", "serif")

        /**
         * Papier für ein Etikett mit dem Seitenverhältnis [ratio] (Breite durch Höhe): die eingelegte Rolle [roll], wenn sie ungefähr
         * passt, sonst die ähnlichste übliche Größe.
         */
        fun paper(ratio: Float, round: Boolean, roll: Paper): Paper {
            fun off(p: Paper) = abs(ln(max(p.lengthMm, p.tapeMm) / min(p.lengthMm, p.tapeMm).toFloat()) - abs(ln(ratio)))
            if (roll.endless && !round) return facing(roll.copy(lengthMm = (roll.tapeMm * if (ratio > 1) ratio else 1 / ratio).roundToInt().coerceIn(Layout.LENGTHS)), ratio)
            if (roll.round == round && off(roll) < 0.16f) return facing(roll, ratio)
            val all = if (round) listOf(20, 25, 30, 40, 50, 60, 70, 100).map { Paper(it, it, round = true) } else (PRESETS + WIDE_PRESETS + BROAD_PRESETS + SHIP_PRESETS).distinct().map { (l, t) -> Paper(l, t) }
            // Gleich gute Größen: die für den Drucker mit demselben Kopf und der ähnlichsten Breite.
            return facing(all.minBy { off(it) + (if (headDots(it.tapeMm) == headDots(roll.tapeMm)) 0f else 0.25f) + abs(it.tapeMm - roll.tapeMm) * 0.002f }, ratio)
        }

        /** Dreht die Leserichtung so, dass Quer- oder Hochformat zu [ratio] passt. */
        fun facing(p: Paper, ratio: Float) = if (p.lengthMm == p.tapeMm || ratio in 0.95f..1.05f) p else p.copy(upright = (ratio > 1) == (p.tapeMm > p.lengthMm))
    }
}
