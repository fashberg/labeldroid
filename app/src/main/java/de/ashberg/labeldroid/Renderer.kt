package de.ashberg.labeldroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import java.io.File
import java.time.ZonedDateTime
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.min
import kotlin.math.roundToInt

/** Zeichnet das Dokument 1:1 in Druckpunkten. Vorschau und Druck benutzen dasselbe Schwarzweißbild. */
class Renderer(ctx: Context, private val fonts: Fonts) {
    val assets = ctx.assets!!
    val imageDir = File(ctx.filesDir, "images").apply { mkdirs() }
    private val dithered = LruCache<String, Bitmap>(16)
    private val codes = LruCache<String, Result<BitMatrix>>(32)

    // ---- Text -------------------------------------------------------------------------------

    /** Ausschnitt eines Textes; [at] nennt für jedes Zeichen seine Stelle im ganzen Text. */
    private class Part(val text: String, val at: IntArray)
    /** Stück einer Zeile in einer Schriftart; [x] und [dy] zählen ab Schreibanfang und Grundlinie. */
    private class Run(val from: Int, val text: String, val x: Float, val dy: Float, val paint: Paint) {
        val end get() = from + text.length
        fun left(i: Int) = x + if (i == from) 0f else paint.measureText(text, 0, i - from)
    }
    private class Line(val text: String, val ink: Rect, val baseline: Float, val at: IntArray, val runs: List<Run>) {
        val advance get() = runs.last().let { it.left(it.end) }
    }

    /** Zerlegt Zeilen in Stücke gleicher Schriftart. Ohne ausgezeichnete Stellen bleibt jede Zeile ein Stück. */
    private inner class Typeset(private val e: Element, private val base: Paint) {
        private val length = if (e.mixed) e.expanded().length else 0
        private fun flags(m: Mark) = Marks.flags(shown(e, e.marks(m)), length)
        private val bold = flags(Mark.BOLD)
        private val italic = flags(Mark.ITALIC)
        private val high = flags(Mark.SUPER)
        private val low = flags(Mark.SUB)
        private val paints = HashMap<Int, Paint>()

        private fun style(i: Int) = (if (bold[i]) 1 else 0) + (if (italic[i]) 2 else 0) + if (high[i]) 4 else if (low[i]) 8 else 0

        fun runs(part: Part): List<Run> {
            if (!e.mixed || part.text.isEmpty()) return listOf(Run(0, part.text, 0f, 0f, base))
            val out = mutableListOf<Run>()
            var from = 0
            var x = 0f
            while (from < part.text.length) {
                val s = style(part.at[from])
                var to = from
                while (to < part.text.length && style(part.at[to]) == s) to++
                val p = paints.getOrPut(s) { paint(e.copy(bold = s and 1 != 0, italic = s and 2 != 0, size = if (s >= 4) e.size * SCRIPT else e.size)) }
                val r = Run(from, part.text.substring(from, to), x, if (s and 4 != 0) -e.size * RAISE else if (s and 8 != 0) e.size * LOWER else 0f, p)
                out += r
                x = r.left(to)
                from = to
            }
            return out
        }

        fun ink(runs: List<Run>): Rect {
            val b = Rect()
            if (runs.size == 1 && runs[0].dy == 0f) return b.also { runs[0].paint.getTextBounds(runs[0].text, 0, runs[0].text.length, it) }
            val all = Rect()
            for (r in runs) {
                r.paint.getTextBounds(r.text, 0, r.text.length, b)
                if (!b.isEmpty) all.union(floor(b.left + r.x).toInt(), floor(b.top + r.dy).toInt(), ceil(b.right + r.x).toInt(), ceil(b.bottom + r.dy).toInt())
            }
            return all
        }
    }
    private class TextLayout(val lines: List<Line>, val w: Float, val top: Float, val h: Float, val arc: List<Glyph> = emptyList())
    /** Zeichen einer Bogenschrift: Stelle [from] bis [to] in [run], gedreht um [deg] mit der Mitte seiner Grundlinie bei ([x], [y]). */
    private class Glyph(val line: Line, val run: Run, val from: Int, val to: Int, val x: Float, val y: Float, val deg: Float) {
        val half = (run.left(to) - run.left(from)) / 2
        val text get() = run.text.substring(from - run.from, to - run.from)
    }

    /**
     * Legt die Zeilen um einen gemeinsamen Mittelpunkt; die längste überspannt [Element.bend] Grad. Jedes Zeichen wird im Ganzen
     * gedreht, nicht verbogen.
     */
    private fun arc(e: Element, lines: List<Line>): TextLayout {
        val up = if (e.bend > 0) 1f else -1f
        val radius = max(e.size, lines.maxOf { it.advance } / Math.toRadians(kotlin.math.abs(e.bend).toDouble()).toFloat())
        val ink = Rect()
        val box = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        val m = android.graphics.Matrix()
        val under = shown(e, e.underline)
        val glyphs = lines.flatMap { line ->
            // Innere Zeilen laufen auf einem engeren Kreis.
            val r = max(e.size * 0.8f, radius - up * line.baseline)
            line.runs.flatMap { run ->
                val stops = java.text.BreakIterator.getCharacterInstance().run { setText(run.text); generateSequence(first()) { next().takeIf { it >= 0 } }.toList() }
                stops.zipWithNext { a, b ->
                    val from = run.from + a; val to = run.from + b
                    val angle = up * ((run.left(from) + run.left(to)) / 2 - line.advance / 2) / r
                    val g = Glyph(line, run, from, to, up * r * sin(angle), up * (radius - r * cos(angle)), Math.toDegrees(angle.toDouble()).toFloat())
                    run.paint.getTextBounds(run.text, a, b, ink)
                    if (!ink.isEmpty) {
                        m.setRotate(g.deg); m.postTranslate(g.x, g.y)
                        val all = RectF(ink).apply { offset(-g.half, run.dy) }
                        if (under.any { line.at[from] in it.from until it.to }) all.union(RectF(-g.half - 0.5f, 0f, g.half + 0.5f, underlineTop(e.size) + barHeight(e.size)))
                        m.mapRect(all); box.union(all)
                    }
                    g
                }
            }
        }
        // Von der linken oberen Ecke der Tinte aus zählen.
        return TextLayout(lines, ceil(box.width()), 0f, ceil(box.height()), glyphs.map { Glyph(it.line, it.run, it.from, it.to, it.x - box.left, it.y - box.top, it.deg) })
    }

    private fun paint(e: Element) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        val (tf, fakeBold) = fonts.typeface(e.font, e.bold)
        typeface = tf
        isFakeBoldText = fakeBold
        textSize = e.size
        textSkewX = if (e.italic) -0.22f else 0f
        color = if (e.white) Color.WHITE else Color.BLACK
        // Haarlinien würden in reinem Schwarzweiß zerreißen, daher etwas kräftiger zeichnen.
        if (e.font in HAIRLINE) { style = Paint.Style.FILL_AND_STROKE; strokeWidth = 1f; strokeJoin = Paint.Join.ROUND }
    }

    private companion object {
        /** Module eines EAN-13. */
        private const val EAN = 95f
        /** Breite einer Ziffer im Verhältnis zur Schriftgröße. */
        private const val DIGIT = 0.572f

        const val MAX_TEXT = 400f
        const val BLEED = 16
        /** Größe und Versatz von Hoch- und Tiefgestelltem als Teil der Schriftgröße. */
        const val SCRIPT = 0.6f
        const val RAISE = 0.36f
        const val LOWER = 0.16f
        val WORDS = Regex("""(?:\{[^{}]*\}|\S)+""")
        val WORD = Regex("[^ ]+")
        val HAIRLINE = setOf(
            "greatvibes", "allura", "alexbrush", "parisienne", "tangerine", "petitformalscript", "sacramento", "niconne",
            "dancingscript", "poiretone", "amaticsc", "mountainsofchristmas", "playfairdisplay", "cinzel", "cinzeldecorative",
            "raleway", "quicksand", "librebaskerville",
        )
    }

    /** Bricht an Leerzeichen um. Ein Wort, das allein zu breit ist, bleibt ganz; dann passt erst eine kleinere Schrift. */
    private fun wrap(text: String, set: Typeset, width: Float): List<Part> = lines(text).flatMap { line ->
        val out = mutableListOf<Part>()
        for (m in WORD.findAll(line.text)) {
            val word = m.value
            val at = IntArray(word.length) { line.at[m.range.first + it] }
            val last = out.lastOrNull()
            val longer = last?.let { Part("${it.text} $word", it.at + intArrayOf(at[0] - 1) + at) }
            if (longer != null && set.ink(set.runs(longer)).width() <= width) out[out.lastIndex] = longer else out += Part(word, at)
        }
        out.ifEmpty { listOf(Part("", IntArray(0))) }
    }

    private fun lines(text: String): List<Part> {
        var from = 0
        return text.split("\n").map { l -> Part(l, IntArray(l.length) { from + it }).also { from += l.length + 1 } }
    }

    /** Größte Schrift, mit der der umbrochene Text in seinen Kasten passt. */
    private fun fitBox(e: Element): Element {
        val iw = if (e.rot % 2 == 0) e.w else e.h
        val ih = if (e.rot % 2 == 0) e.h else e.w
        fun fits(size: Float) = e.copy(size = size).let { layout(it, paint(it)) }.let { it.w <= iw && it.h <= ih }
        var lo = 6f
        var hi = if (e.maxSize > 0) max(lo, e.maxSize) else MAX_TEXT
        if (fits(hi)) return e.copy(size = hi)
        repeat(10) { val mid = (lo + hi) / 2; if (fits(mid)) lo = mid else hi = mid }
        return e.copy(size = lo)
    }

    /** Macht aus einem Text einen Textkasten gleicher Lage. Was über das Etikett hinausragt, wird schmaler. */
    fun toBox(e: Element, d: Doc): Element {
        if (e.boxed || e.kind != Kind.TEXT) return e
        val b = Layout.textBox(e)
        var n = if (e.rot % 2 == 0) e.copy(x = b.x, w = b.w) else e.copy(y = b.y, h = b.h)
        if (e.rot == 0 && e.tilt == 0f && (n.x < 0 || n.x + n.w > d.w)) {
            val x = n.x.coerceIn(d.marginX.toFloat(), d.w / 2f)
            n = n.copy(x = x, w = min(n.w, d.w - d.marginX - x))
        }
        return n.copy(boxed = true, valign = VAlign.CENTER, maxW = 0f, maxH = 0f, maxSize = MAX_TEXT)
    }

    /** Höhe, die der Text in Schriftgröße [size] braucht, wenn er in der Breite des Kastens umbricht. */
    fun wrappedHeight(box: Element, size: Float): Float = box.copy(size = size).let { layout(it, paint(it)).h }

    /** Gegenstück zu [toBox]: freier Text mit festen Zeilenumbrüchen, der genauso aussieht. */
    fun unbox(e: Element): Element {
        if (!e.boxed) return e
        val lines = wrap(e.expanded(), Typeset(e, paint(e)), if (e.rot % 2 == 0) e.w else e.h).map { it.text }
        // Felder sollen Felder bleiben, wenn sich der Umbruch auf den ursprünglichen Text übertragen lässt.
        val words = WORDS.findAll(e.text).map { it.value }.toList()
        val text = if (Fields.find(e.text).isEmpty()) lines.joinToString("\n")
            else if (words.size == lines.sumOf { l -> l.split(' ').count { it.isNotEmpty() } }) words.iterator().let { w ->
                lines.joinToString("\n") { l -> l.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { _ -> w.next() } }
            } else if (lines.size == 1) e.text else lines.joinToString("\n")
        val free = e.copy(text = text, boxed = false, maxSize = 0f).mapMarks { Marks.shift(it, e.text, text) }
        return Layout.pin(e, fitSize(free), e.align.ordinal / 2f, e.valign.ordinal / 2f)
    }

    /** Misst die tatsächliche Tinte statt der Schriftmetrik, damit „bündig“ wirklich bündig ist. */
    private fun layout(e: Element, p: Paint): TextLayout {
        val spacing = if (e.lineGap > 0) e.size * e.lineGap else p.fontSpacing
        val set = Typeset(e, p)
        val lines = (if (e.boxed) wrap(e.expanded(), set, if (e.rot % 2 == 0) e.w else e.h) else lines(e.expanded())).mapIndexed { i, s ->
            val runs = set.runs(s)
            Line(s.text, set.ink(runs), i * spacing, s.at, runs)
        }.filter { !it.ink.isEmpty }
        if (lines.isEmpty()) return TextLayout(lines, e.size, 0f, e.size)
        if (e.bend != 0f) return arc(e, lines)
        val top = lines.minOf { it.baseline + it.ink.top }
        val under = shown(e, e.underline)
        val bar = underlineTop(e.size) + barHeight(e.size)
        val bottom = lines.maxOf { l -> l.baseline + max(l.ink.bottom.toFloat(), if (l.at.any { i -> under.any { m -> i in m.from until m.to } }) bar else Float.NEGATIVE_INFINITY) }
        return TextLayout(lines, lines.maxOf { it.ink.width() }.toFloat(), top, ceil(bottom - top))
    }

    /** Markierungen, bezogen auf den Text mit eingesetzten Feldern. */
    private fun shown(e: Element, marks: List<Span>) = Marks.expand(marks, e.text) { Fields.expand(it, refs = e.refs) }

    private fun barHeight(size: Float) = max(2f, (size / 14).roundToInt().toFloat())
    /** Abstand der Unterstreichung von der Grundlinie. */
    private fun underlineTop(size: Float) = max(2f, (size * 0.09f).roundToInt().toFloat())

    /** Zieht Striche unter oder durch die markierten Zeichen einer Zeile; [x] ist der Schreibanfang, [top] die Oberkante des Strichs. */
    private fun bars(c: Canvas, line: Line, marks: List<Span>, x: Float, height: Float, solid: Paint, top: (Run) -> Float) {
        for (m in marks) for (r in line.runs) {
            val on = (r.from until r.end).filter { line.at[it] >= m.from && line.at[it] < m.to }
            if (on.isEmpty()) continue
            val from = on.first()
            val to = on.last() + 1
            // Am Zeilenrand endet der Strich mit der Tinte, damit „bündig“ bündig bleibt.
            val left = if (from == 0) line.ink.left.toFloat() else r.left(from)
            val right = if (to == line.text.length) line.ink.right.toFloat() else r.left(to)
            val y = top(r)
            c.drawRect(x + left, y, x + right, y + height, solid)
        }
    }

    /**
     * Lage der Schrift im Kasten eines ungedrehten Textes: Grundlinie der ersten Zeile, Zeilenabstand und für die breiteste
     * Zeile der Beginn der Tinte sowie die Laufweite.
     */
    class Metrics(val baseline: Float, val spacing: Float, val inkLeft: Float, val advance: Float)

    fun metrics(e: Element): Metrics {
        val p = paint(e)
        val l = layout(e, p)
        val widest = l.lines.maxByOrNull { it.ink.width() }
        return Metrics(-l.top, if (e.lineGap > 0) e.size * e.lineGap else p.fontSpacing, widest?.ink?.left?.toFloat() ?: 0f,
            widest?.advance ?: 0f)
    }

    fun textPaint(e: Element) = paint(e)

    /** Ein einzelnes Element, wie es gedruckt wird, auf durchsichtigem Grund. */
    fun picture(raw: Element): Bitmap {
        val e = raw.mapMarks { shown(raw, it) }.copy(x = 0f, y = 0f, tilt = 0f, text = raw.expanded(), refs = emptyMap())
        val b = Bitmap.createBitmap(max(1, ceil(e.w).toInt()), max(1, ceil(e.h).toInt()), Bitmap.Config.ARGB_8888)
        draw(Canvas(b), e)
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in px.indices) px[i] = if (Color.alpha(px[i]) < 128) Color.TRANSPARENT else if (Color.green(px[i]) < 128) Color.BLACK else Color.WHITE
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return b
    }

    // ---- Codes ------------------------------------------------------------------------------

    private fun code(e: Element): Result<BitMatrix> {
        val text = e.expanded()
        val key = "${e.kind}|${e.bars}|${e.code}|${e.level}|$text"
        return codes[key] ?: runCatching {
            if (e.kind == Kind.QR) Codes.matrix(e.code, e.level, text, assets)
            else MultiFormatWriter().encode(text, e.bars.format, 0, 1, mapOf(EncodeHintType.MARGIN to 0))
        }.also { codes.put(key, it) }
    }

    fun problem(e: Element): Int? = Fields.find(e.text).find { !Fields.valid(it, e.refs) }?.let { if (it.type == Fields.Type.LINK) R.string.link_missing else R.string.field_invalid } ?: when (e.kind) {
        Kind.QR -> if (code(e).isFailure) (if (e.code == Code2D.ARUCO) R.string.aruco_invalid else R.string.qr_invalid) else null
        Kind.BARCODE -> when {
            code(e).isSuccess -> null
            e.ean -> R.string.ean_invalid
            e.bars == Code1D.CODE_128 -> R.string.code128_invalid
            else -> R.string.bars_invalid
        }
        Kind.IMAGE -> if (!File(imageDir, e.image).isFile) R.string.image_missing else null
        else -> null
    }

    /** Breite des Codes in Modulen; null bei unpassendem Inhalt. */
    fun modules(e: Element): Int? = code(e).getOrNull()?.width

    /** Punkte pro Modul; bei 1 sind Codes am D30 kaum noch lesbar. */
    fun moduleDots(e: Element): Int? = code(e).getOrNull()?.let { m ->
        val w = if (e.rot % 2 == 0) e.w else e.h
        ((w - eanLead(e, w)) / m.width).roundToInt()
    }

    /** Schriftgröße der Ziffern an einem EAN-13 mit [dots] Punkten je Modul: sechs passen zwischen die langen Striche. */
    private fun eanText(h: Float, dots: Int) = min(max(12f, 9f * dots), max(h / 3, min(18f, h / 2)))

    /** Breite eines Strichcodes mit [dots] Punkten je Modul; die erste Ziffer eines EAN-13 steht links neben den Strichen. Null bei unpassendem Inhalt. */
    fun codeWidth(e: Element, dots: Int): Float? = code(e).getOrNull()?.let { m ->
        m.width * dots + if (e.ean && e.caption) ceil(eanText(if (e.rot % 2 == 0) e.h else e.w, dots) * DIGIT) + 1 + dots else 0f
    }

    /**
     * Platz der ersten Ziffer links der Striche, wenn das Element die Breite [w] hat. 0 auch bei EAN-13 aus älteren Versionen und wenn
     * der Platz nicht reicht: Dort steht die ganze Nummer in einer Zeile.
     */
    fun eanLead(e: Element, w: Float = if (e.rot % 2 == 0) e.w else e.h): Float =
        if (e.kind != Kind.BARCODE || !e.ean || !e.caption || w < EAN) 0f else (w % EAN).let { if (it < 6 || it > EAN - 1) 0f else it }

    // ---- Größe ------------------------------------------------------------------------------

    /** Passt w/h an den Inhalt an: Text an die Schriftgröße, Codes an ganze Module. */
    fun fitSize(e: Element): Element {
        if (e.boxed) return fitBox(e)
        val odd = e.rot % 2 != 0
        val iw = if (odd) e.h else e.w
        val ih = if (odd) e.w else e.h
        // Codes merken sich ihren Platz, sonst würden sie bei jeder Eingabe weiter schrumpfen.
        val room = if (e.maxW > 0) e.maxW else iw
        val (nw, nh) = when (e.kind) {
            Kind.TEXT -> layout(e, paint(e)).let { it.w to it.h }
            Kind.QR -> code(e).getOrNull()?.let { m ->
                // Nur PDF417 ist breiter als hoch und merkt sich auch die Höhe seines Platzes.
                val s = max(1, min(room / m.width, if (e.maxH > 0) e.maxH / m.height else room / m.height).toInt()).toFloat()
                s * m.width to s * m.height
            } ?: (max(16f, iw) to max(16f, iw))
            Kind.BARCODE -> (code(e).getOrNull()?.let { m ->
                val plain = max(1, (room / m.width).toInt())
                val dots = (plain downTo 1).find { codeWidth(e, it)!! <= room + 0.01f }
                // Ein lesbarer Code ist wichtiger als die Anordnung der Ziffern.
                if (dots == null || dots == 1 && plain > 1) plain * m.width.toFloat() else codeWidth(e, dots)!!
            } ?: max(16f, iw)) to max(16f, ih)
            Kind.LINE -> max(4f, iw) to Decor.lineHeight(e.style, e.stroke) // senkrecht über rot
            Kind.IMAGE, Kind.RECT -> max(8f, iw) to max(8f, ih)
            Kind.TABLE -> max(Table.LEAST * (e.table?.cols?.size ?: 1), iw) to max(Table.LEAST * (e.table?.rows?.size ?: 1), ih)
        }
        return if (odd) e.copy(w = nh, h = nw) else e.copy(w = nw, h = nh)
    }

    /** Größte Schrift bis [cap], mit der der Text in w × h passt. */
    fun fitInto(e: Element, w: Float, h: Float, cap: Float): Element {
        fun fits(size: Float) = fitSize(e.copy(size = size)).let { it.w <= w && it.h <= h }
        var lo = 6f
        var hi = max(6f, cap)
        if (fits(hi)) return fitSize(e.copy(size = hi))
        repeat(10) { val mid = (lo + hi) / 2; if (fits(mid)) lo = mid else hi = mid }
        return fitSize(e.copy(size = lo))
    }

    /** Neuer Text an der Stelle des alten: eingepasst, wenn das Element einen festen Platz hat. */
    fun retext(e: Element, text: String, d: Doc): Element {
        if (text == e.text) return e
        return refit(e, e.mapMarks { Marks.shift(it, e.text, text) }.copy(text = text), d)
    }

    private fun refit(e: Element, n: Element, d: Doc): Element =
        Layout.refit(e, if (n.kind == Kind.TEXT && n.maxH > 0) fitInto(n, n.maxW, n.maxH, n.maxSize) else fitSize(n), d)

    /** Bringt Verweise auf den Stand der Elemente, auf die sie zeigen, und passt die Größe an. */
    fun relink(d: Doc): Doc {
        if (d.elements.none { it.refs.isNotEmpty() || Fields.hasLink(it.text) }) return d
        val texts = d.elements.associate { it.id to it.text }
        return d.copy(elements = d.elements.map { e -> Fields.links(e.text, texts).let { if (it == e.refs) e else refit(e, e.copy(refs = it), d) } })
    }

    /** Etikett mit eingesetzten Feldern, wie es als [step]-tes weiteres Exemplar gedruckt wird. */
    fun resolve(d: Doc, now: ZonedDateTime = ZonedDateTime.now(), step: Int = 0): Doc =
        if (d.elements.all { Fields.find(it.text).isEmpty() }) d
        else d.copy(elements = d.elements.map { e ->
            val text = e.expanded(now, step)
            fun marks(m: List<Span>) = Marks.expand(m, e.text) { Fields.expand(it, now, step, e.refs) }
            (if (text == e.text) e else refit(e, e.mapMarks(::marks).copy(text = text, refs = emptyMap()), d)).copy(refs = emptyMap())
        })

    /** Stellt die Zähler weiter; ohne Zähler bleibt das Etikett dasselbe. */
    fun advance(d: Doc, steps: Int = 1): Doc =
        relink(d.copy(elements = d.elements.map { retext(it, Fields.advance(it.text, steps), d) })).let { if (it == d) d else it }

    /** Überträgt neue Zählerstände auf eine andere Fassung desselben Etiketts, soweit der Text dort noch derselbe ist. */
    fun carry(d: Doc, from: Doc, to: Doc): Doc {
        val old = from.elements.associate { it.id to it.text }
        val new = to.elements.associate { it.id to it.text }
        return relink(d.copy(elements = d.elements.map { e -> if (old[e.id] == e.text) retext(e, new[e.id] ?: e.text, d) else e }))
    }

    /**
     * Überträgt ein Etikett auf andere Maße. Rahmen und Flächen folgen dem Etikett, ihre Ornamente werden neu gezeichnet.
     * Texte, Symbole, Codes und Bilder wachsen oder schrumpfen gleichmäßig, bündig bleibt bündig, mittig bleibt mittig.
     * Wird das Etikett nur kürzer, behalten hohe QR-Codes und Bilder ihre Höhe und der Rest rückt zusammen.
     * Oben bleibt oben, auch wenn das neue Etikett andersherum gelesen wird ([upright]).
     */
    fun adapt(doc: Doc, lengthMm: Int, tapeMm: Int, upright: Boolean = if (isWide(tapeMm) == doc.wide) doc.upright else isWide(tapeMm), round: Boolean = false): Doc {
        // Eckig Gestaltetes kommt in das größte passende Rechteck der Rundung.
        if (round && !doc.round && doc.elements.isNotEmpty()) return Layout.innerSize(lengthMm, tapeMm, upright).let { (l, t) ->
            Layout.onOval(adapt(doc, l, t, upright).copy(endless = false, autoLength = false), lengthMm, tapeMm)
        }
        val n = doc.copy(lengthMm = lengthMm, tapeMm = tapeMm, upright = upright, round = round)
        if (n.w == doc.w && n.h == doc.h || doc.elements.isEmpty()) return n
        val ow = doc.w.toFloat(); val oh = doc.h.toFloat()
        val nw = n.w.toFloat(); val nh = n.h.toFloat()

        fun boxy(e: Element) = e.kind == Kind.RECT || e.kind == Kind.TABLE
        fun shape(e: Element) = (e.kind == Kind.TABLE || e.kind == Kind.RECT && e.style !in Decor.ROUND || e.kind == Kind.LINE) && e.tilt == 0f
        fun fillsX(e: Element) = shape(e) && e.w >= 0.8f * ow
        fun fillsY(e: Element) = boxy(e) && shape(e) && e.tilt == 0f && e.h >= 0.8f * oh
        /** Eingepasste Texte zählen mit ihrem ganzen Kasten. */
        fun area(e: Element) = if (e.kind == Kind.TEXT && e.maxH > 0 && e.tilt == 0f) Layout.textBox(e) else e.box

        val content = doc.elements.filter { !fillsX(it) && !fillsY(it) }.ifEmpty { doc.elements }
        val b = Layout.bounds(content.map(::area))
        val gap = minOf(b.x, ow - b.r, minOf(b.y, oh - b.b)).coerceIn(0f, 16f)
        val even = minOf((nw - 2 * gap) / b.w, (nh - 2 * gap) / b.h, max(nw / ow, nh / oh))

        // Hohe Elemente, neben denen nichts anderes in derselben Spalte steht, müssen beim Kürzen nicht mitschrumpfen.
        val tall = min((nh - 2 * gap) / b.h, max(nw / ow, nh / oh))
        val free = content.filter { !shape(it) }
        val rigid = free.filter { e ->
            e.kind in setOf(Kind.QR, Kind.IMAGE) && e.box.h >= 0.6f * oh &&
                free.none { it !== e && area(it).x < e.box.r - 1 && area(it).r > e.box.x + 1 }
        }.sortedBy { it.box.x }
        val rigidW = rigid.sumOf { it.box.w.toDouble() }.toFloat()
        val room = nw - (b.x + ow - b.r) * min(1f, nw / ow)
        val squeeze = min(tall, (room - rigidW * tall) / max(1f, b.w - rigidW))
        // Eingepasste Texte vertragen schmalere Plätze als Zeichen mit fester Größe.
        val least = if (free.all { it in rigid || it.kind == Kind.TEXT && it.maxH > 0 && !it.isSymbol }) 0.15f else 0.35f
        val keep = rigid.isNotEmpty() && b.w - rigidW > 1 && even < tall * 0.99f && squeeze >= least
        /** Maßstab für alles, was nicht zu [rigid] gehört. */
        val k = if (keep) squeeze else even

        /** Lage und Ausdehnung des gesamten Inhalts auf dem neuen Etikett. */
        fun span(start: Float, size: Float, old: Float, new: Float): Pair<Float, Float> {
            val end = old - start - size
            if (start in 0f..34f && end in 0f..34f) { // füllt die Länge: Abstände beibehalten
                val f = minOf(1f, new / old)
                return start * f to new - (start + end) * f
            }
            val len = max(size * (if (keep) tall else k), minOf(size * new / old, new - 2 * gap))
            val pos = when {
                kotlin.math.abs(start - end) <= 2 -> (new - len) / 2
                start in 0f..16f -> start
                end in 0f..16f -> new - end - len
                old - size > 1 -> start / (old - size) * (new - len)
                else -> (new - len) / 2
            }
            return pos to len
        }
        val (bx, bw) = if (!keep) span(b.x, b.w, ow, nw) else {
            val len = rigidW * tall + (b.w - rigidW) * squeeze
            b.x * min(1f, nw / ow) + (room - len) * (if (ow - b.w > 1) b.x / (ow - b.w) else 0.5f) to len
        }
        val (by, bh) = span(b.y, b.h, oh, nh)

        fun toX(x: Float): Float {
            if (!keep) return bx + (x - b.x) * bw / b.w
            val inside = rigid.sumOf { (x - it.box.x).coerceIn(0f, it.box.w).toDouble() }.toFloat()
            return bx + inside * tall + (x - b.x - inside) * squeeze
        }

        /** Verhältnis im Inhalt: 0 = vorne bündig, 0,5 = mittig, 1 = hinten bündig. */
        fun place(pos: Float, size: Float, s: Float, len: Float, ns: Float, nl: Float, newSize: Float): Float {
            val t = if (len - size > 1) (pos - s) / (len - size) else 0.5f
            return ns + t * (nl - newSize)
        }

        return n.copy(elements = doc.elements.map { e ->
            val odd = e.rot % 2 != 0
            val fy = bh / b.h
            if (e.tilt != 0f) { // schräg: gleichmäßig um die Mitte
                val s = if (keep && e in rigid) tall else k
                val size = (e.size * s).coerceIn(6f, 400f)
                val f = fitSize(if (e.kind == Kind.TEXT && !e.boxed) e.copy(size = size, maxW = 0f, maxH = 0f)
                    else e.copy(w = e.w * s, h = e.h * s, maxW = e.maxW * s, maxSize = min(400f, e.maxSize * s)))
                return@map f.copy(x = toX(e.box.cx) - f.w / 2, y = by + (e.box.cy - b.y) * fy - f.h / 2)
            }
            if (e.boxed) {
                val x = toX(e.x)
                return@map fitSize(e.copy(x = x, y = by + (e.y - b.y) * fy, w = toX(e.x + e.w) - x, h = e.h * fy, maxSize = min(400f, e.maxSize * max(1f, k))))
            }
            if (e.kind == Kind.TEXT && e.maxH > 0) {
                val a = area(e)
                val w = toX(a.r) - toX(a.x); val h = a.h * fy
                val m = e.copy(maxW = if (odd) h else w, maxH = if (odd) w else h, maxSize = e.maxSize * max(1f, k))
                val f = fitInto(m, m.maxW, m.maxH, m.maxSize)
                return@map Layout.placeText(f, Box(toX(a.x), by + (a.y - b.y) * fy, w, h))
            }
            if (shape(e)) {
                // Volle Länge/Höhe behält ihren Abstand zum Etikettrand.
                val x = if (fillsX(e)) e.x else toX(e.x)
                val y = if (fillsY(e)) e.y else if (fillsX(e) && boxy(e)) e.y * nh / oh else by + (e.y - b.y) * fy
                val w = if (fillsX(e)) nw - (ow - e.w) else toX(e.x + e.w) - toX(e.x)
                val h = if (fillsY(e)) nh - (oh - e.h) else if (fillsX(e)) e.h * nh / oh else e.h * fy
                val edge = if (fillsY(e) && e.x <= 1f) e.x to e.box.r * nw / ow - e.x else x to w
                val f = fitSize(e.copy(w = max(1f, edge.second), h = max(1f, h)))
                val cy = if (e.kind == Kind.LINE && !odd) by + (e.box.cy - b.y) * fy - f.h / 2 else y
                val cx = if (e.kind == Kind.LINE && odd) toX(e.box.cx) - f.w / 2 else edge.first
                return@map f.copy(x = cx, y = cy, table = f.table?.scaled(max(1f, min(f.w / e.w, f.h / e.h)))) // Kleiner wird die Schrift beim Einpassen von selbst.
            }
            val s = if (keep && e in rigid) tall else k
            val f = when (e.kind) {
                Kind.TEXT -> fitSize(e.copy(size = (e.size * s).coerceIn(6f, 400f)))
                // Der gemerkte Platz kann größer sein als der Code gerade ist, aber nicht höher als das Etikett.
                Kind.QR -> fitSize(e.copy(w = e.w * s, h = e.h * s, maxW = if (e.code == Code2D.PDF417) e.maxW * s else min(e.maxW * s, max(e.w * s, nh - 2 * gap)), maxH = e.maxH * s))
                else -> fitSize(e.copy(w = e.w * s, h = e.h * s, maxW = e.maxW * s))
            }
            f.copy(x = if (keep) f.x + toX(e.box.x) - f.box.x else place(e.x, e.w, b.x, b.w, bx, bw, f.w), y = place(e.y, e.h, b.y, b.h, by, bh, f.h))
                .let { if (e.kind == Kind.QR) Layout.inside(it, n) else it }
        })
    }

    // ---- Zeichnen ---------------------------------------------------------------------------

    /** Zeichnet den Inhalt ohne Umwandlung in Druckpunkte. */
    fun drawInto(c: Canvas, raw: Doc) = resolve(raw).elements.forEach { draw(c, it) }

    /** Das sichtbare Etikett, bei runden auf die Rundung beschnitten. */
    fun render(raw: Doc): Bitmap = paint(resolve(raw), 0, raw.round)

    /** [bleed]: Punkte, um die schwarze Flächen am Rand quer zum Band über das Etikett hinausgehen. */
    private fun paint(doc: Doc, bleed: Int, clip: Boolean, scale: Float = 1f): Bitmap {
        val mx = if (doc.upright) bleed else 0
        val my = if (doc.upright) 0 else bleed
        val w = ((doc.w + 2 * mx) * scale).roundToInt()
        val h = ((doc.h + 2 * my) * scale).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.scale(scale, scale)
        c.translate(mx.toFloat(), my.toFloat())
        for (e in doc.elements) if (bleed > 0 && e.kind == Kind.RECT && e.filled && !Decor.shaped(e.style) && e.tilt == 0f) draw(c, bled(e, doc, mx, my)) else {
            c.save()
            c.clipRect(0, 0, doc.w, doc.h)
            draw(c, e)
            c.restore()
        }
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) px[i] = if (Color.green(px[i]) < 128 && (!clip || Layout.inOval(i % w + 0.5f, i / w + 0.5f, doc))) Color.BLACK else Color.WHITE
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    private fun bled(e: Element, d: Doc, mx: Int, my: Int): Element {
        val left = if (e.x <= 0.5f) mx else 0
        val top = if (e.y <= 0.5f) my else 0
        val right = if (e.x + e.w >= d.w - 0.5f) mx else 0
        val bottom = if (e.y + e.h >= d.h - 0.5f) my else 0
        return e.copy(x = e.x - left, y = e.y - top, w = e.w + left + right, h = e.h + top + bottom)
    }

    /**
     * [head]: Punkte je Zeile, die der Drucker erwartet. Schwarze Flächen am Rand werden überdruckt, damit bei leicht versetztem
     * Papier kein weißer Streifen bleibt: quer zum Band bis zu 2 mm, bei runden Etiketten dazu die Ecken bis zum eckigen Träger.
     * [scale]: Punkte des Druckers je Punkt des Dokuments, mehr als 1 bei 300 dpi. [head] zählt Punkte des Druckers, alles andere Punkte des Dokuments.
     */
    fun raster(doc: Doc, rotate180: Boolean, offsetX: Int, offsetY: Int, skew: Int, tail: Int = 0, head: Int = HEAD_DOTS, shift: Int? = 0, scale: Float = 1f): ByteArray {
        if (scale != 1f) return scaled(doc, rotate180, offsetX, offsetY, skew, tail, head, scale)
        val across = if (doc.upright) doc.w else doc.h
        val bleed = ((head - across) / 2).coerceIn(0, BLEED)
        // [shift]: Punkte, um die das Etikett hinter der Mitte liegt. Liegt die Rolle rechts an (null), endet das Etikett samt unbedrucktem Rand mit der Zeile.
        val top = (if (shift == null) minOf(head - across, (doc.tapeMm * DOTS_PER_MM - across) / 2) else (head - across) / 2 - shift) - bleed
        val bmp = paint(resolve(doc), bleed, false)
        val w = bmp.width
        val px = IntArray(w * bmp.height)
        bmp.getPixels(px, 0, w, 0, 0, w, bmp.height)
        if (doc.upright) return PrintEncoder.raster(doc.h, w, rotate180 != doc.flipped, offsetX, offsetY, skew, tail, head, top) { x, y ->
            px[x * w + w - 1 - y] == Color.BLACK
        }
        return PrintEncoder.raster(w, bmp.height, rotate180 != doc.flipped, offsetX, offsetY, skew, tail, head, top) { x, y ->
            px[y * w + x] == Color.BLACK
        }
    }

    /** [raster] für eine andere Auflösung: gleich in Punkten des Druckers gezeichnet, damit Schrift und Linien scharf sind. Das Etikett liegt mittig. */
    private fun scaled(doc: Doc, rotate180: Boolean, offsetX: Int, offsetY: Int, skew: Int, tail: Int, head: Int, scale: Float): ByteArray {
        fun dots(n: Int) = (n * scale).roundToInt()
        val bleed = (((head / scale).toInt() - (if (doc.upright) doc.w else doc.h)) / 2).coerceIn(0, BLEED)
        val bmp = paint(resolve(doc), bleed, false, scale)
        val w = bmp.width
        val px = IntArray(w * bmp.height)
        bmp.getPixels(px, 0, w, 0, 0, w, bmp.height)
        val turn = rotate180 != doc.flipped
        return if (doc.upright) PrintEncoder.raster(bmp.height, w, turn, dots(offsetX), dots(offsetY), dots(skew), dots(tail), head) { x, y -> px[x * w + w - 1 - y] == Color.BLACK }
        else PrintEncoder.raster(w, bmp.height, turn, dots(offsetX), dots(offsetY), dots(skew), dots(tail), head) { x, y -> px[y * w + x] == Color.BLACK }
    }

    private fun draw(c: Canvas, e: Element) {
        val x = e.x.roundToInt().toFloat()
        val y = e.y.roundToInt().toFloat()
        val iw = if (e.rot % 2 == 0) e.w else e.h
        val ih = if (e.rot % 2 == 0) e.h else e.w
        c.save()
        if (e.tilt != 0f) c.rotate(e.tilt, x + e.w / 2, y + e.h / 2)
        when (e.rot) {
            0 -> c.translate(x, y)
            1 -> c.translate(x + e.w, y)
            2 -> c.translate(x + e.w, y + e.h)
            else -> c.translate(x, y + e.h)
        }
        c.rotate(90f * e.rot)
        val solid = Paint().apply { color = if (e.white) Color.WHITE else Color.BLACK }
        when (e.kind) {
            Kind.TEXT -> {
                if (e.back) c.drawRect(-BACK, -BACK, iw + BACK, ih + BACK, Paint().apply { color = Color.BLACK })
                val p = paint(e)
                val l = layout(e, p)
                val room = if (e.boxed) iw else l.w
                val down = if (e.boxed) (ih - l.h) * e.valign.ordinal / 2 else 0f
                val under = shown(e, e.underline)
                val strike = shown(e, e.strike)
                val bar = barHeight(e.size)
                val aside = (room - l.w) * e.align.ordinal / 2
                for (g in l.arc) {
                    c.save(); c.translate(g.x + aside, g.y + down); c.rotate(g.deg)
                    c.drawText(g.text, -g.half, g.run.dy, g.run.paint)
                    fun on(marks: List<Span>) = marks.any { m -> g.line.at[g.from] in m.from until m.to }
                    if (on(under)) c.drawRect(-g.half - 0.5f, underlineTop(e.size), g.half + 0.5f, underlineTop(e.size) + bar, solid)
                    if (on(strike)) (g.run.dy - g.run.paint.textSize * 0.27f - bar / 2).let { c.drawRect(-g.half - 0.5f, it, g.half + 0.5f, it + bar, solid) }
                    c.restore()
                }
                if (l.arc.isEmpty()) for (line in l.lines) {
                    val free = room - line.ink.width()
                    val lx = when (e.align) { HAlign.LEFT -> 0f; HAlign.CENTER -> free / 2; HAlign.RIGHT -> free }
                    val at = line.baseline - l.top + down
                    val start = lx - line.ink.left
                    for (r in line.runs) c.drawText(r.text, start + r.x, at + r.dy, r.paint)
                    bars(c, line, under, start, bar, solid) { at + underlineTop(e.size) }
                    bars(c, line, strike, start, bar, solid) { r -> (at + r.dy - r.paint.textSize * 0.27f - bar / 2).roundToInt().toFloat() }
                }
            }
            Kind.LINE -> Decor.line(c, iw, ih, e.style, e.stroke, solid)
            Kind.RECT -> if (e.filled) Decor.fill(c, iw, ih, e.style, solid) else {
                Decor.frame(c, iw, ih, e.style, minOf(e.stroke, iw / 2, ih / 2), solid)
            }
            Kind.TABLE -> table(c, e, Paint().apply { color = Color.BLACK })
            Kind.QR, Kind.BARCODE -> drawCode(c, e, iw, ih, solid)
            Kind.IMAGE -> image(e, iw.roundToInt(), ih.roundToInt())?.let { c.drawBitmap(it, 0f, 0f, null) }
                ?: placeholder(c, iw, ih)
        }
        c.restore()
    }

    /** Linien auf ganzen Punkten, damit alle gleich dick werden; in jeder Zelle sitzt ein Textkasten. */
    private fun table(c: Canvas, e: Element, solid: Paint) {
        val t = e.grid ?: return
        val s = e.stroke.roundToInt().toFloat()
        for (cell in t.cells) {
            val b = e.cellBox(t, cell)
            val x = (b.x - s / 2).roundToInt().toFloat(); val r = (b.r - s / 2).roundToInt().toFloat()
            val y = (b.y - s / 2).roundToInt().toFloat(); val d = (b.b - s / 2).roundToInt().toFloat()
            if (cell.back) c.drawRect(x, y, r + s, d + s, solid)
            else if (s > 0) {
                c.drawRect(x, y, x + s, d + s, solid); c.drawRect(r, y, r + s, d + s, solid)
                c.drawRect(x, y, r + s, y + s, solid); c.drawRect(x, d, r + s, d + s, solid)
            }
            if (cell.text.isBlank()) continue
            val w = r - x - s; val h = d - y - s
            val pad = min(3f, min(w, h) / 8)
            draw(c, fitBox(Element(e.id, Kind.TEXT, x + s + pad, y + s + pad, max(1f, w - 2 * pad), max(1f, h - 2 * pad), text = cell.text, font = e.font, bold = cell.bold, italic = cell.italic,
                align = cell.align, valign = cell.valign, white = cell.white, boxed = true, maxSize = cell.size, refs = e.refs)))
        }
        if (s > 0 && t.cells.any { it.white }) whiteLines(c, e, t, s)
    }

    /** Weiß sind die Linien zwischen weißen Zellen und außen an weißen ohne schwarzen Hintergrund; auf Schwarz wären sie sonst nicht zu sehen. */
    private fun whiteLines(c: Canvas, e: Element, t: Table, s: Float) {
        val p = Paint().apply { color = Color.WHITE }
        val all = e.cellBox(t, Cell(0, 0, t.rows.size, t.cols.size))
        fun stops(l: List<Float>, from: Float, size: Float) = t.stops(l, size).map { (from + it - s / 2).roundToInt().toFloat() }
        val xs = stops(t.cols, all.x, all.w); val ys = stops(t.rows, all.y, all.h)
        val rows = t.rows.indices; val cols = t.cols.indices
        fun white(vararg at: Pair<Int, Int>): Boolean {
            val near = at.filter { (r, k) -> r in rows && k in cols }
            val cells = near.map { (r, k) -> t.at(r, k) }.toSet()
            return cells.all { it.white } && if (near.size == at.size) cells.size > 1 else cells.none { it.back }
        }
        for (i in 0..t.rows.size) for (k in 0..t.cols.size) {
            if (i in rows && white(i to k - 1, i to k)) c.drawRect(xs[k], ys[i] + s, xs[k] + s, ys[i + 1], p)
            if (k in cols && white(i - 1 to k, i to k)) c.drawRect(xs[k] + s, ys[i], xs[k + 1], ys[i] + s, p)
            if (white(i - 1 to k - 1, i - 1 to k, i to k - 1, i to k)) c.drawRect(xs[k], ys[i], xs[k] + s, ys[i] + s, p)
        }
    }

    private fun drawCode(c: Canvas, e: Element, w: Float, h: Float, p: Paint) {
        val m = code(e).getOrNull() ?: return placeholder(c, w, h)
        val s = w / m.width
        if (e.kind == Kind.QR) {
            for (my in 0 until m.height) for (mx in 0 until m.width)
                if (m[mx, my]) c.drawRect(mx * s, my * s, (mx + 1) * s, (my + 1) * s, p)
            return
        }
        val lead = eanLead(e, w)
        if (lead > 0) return drawEan(c, e, m, lead, w, h, p)
        val textH = if (e.caption) minOf(18f, h / 2) else 0f
        for (mx in 0 until m.width) if (m[mx, 0]) (if (e.above) textH else 0f).let { top -> c.drawRect(mx * s, top, (mx + 1) * s, top + h - textH, p) }
        if (e.caption) {
            val text = e.expanded().replace("$FNC1", "")
            val t = paint(e.copy(font = "sans", bold = false, italic = false, size = textH)).apply {
                textAlign = Paint.Align.CENTER
                val tw = measureText(text)
                if (tw > w) textSize *= w / tw
            }
            // Oben stehen die Ziffern am oberen Rand, damit zu den Strichen derselbe Abstand bleibt wie unten.
            c.drawText(text, w / 2, if (e.above) textH - 4f else h - 2f, t)
        }
    }

    /** EAN-13 wie auf Verpackungen: erste Ziffer links, dann zweimal sechs zwischen den längeren Strichen. */
    private fun drawEan(c: Canvas, e: Element, m: BitMatrix, lead: Float, w: Float, h: Float, p: Paint) {
        val s = (w - lead) / m.width; val size = eanText(h, s.roundToInt()); val long = (size / 2).roundToInt()
        for (x in 0 until m.width) if (m[x, 0]) {
            val more = if (x < 3 || x in 45..49 || x >= 92) long else 0
            val top = if (e.above) size - more else 0f; val bottom = if (e.above) h else h - size + more
            c.drawRect(lead + x * s, top, lead + (x + 1) * s, bottom, p)
        }
        // Zwölf Ziffern sind auch gültig, die Prüfziffer kommt dann dazu.
        val text = e.expanded().let { if (it.length == 12) it + (10 - it.mapIndexed { i, d -> (d - '0') * (if (i % 2 == 0) 1 else 3) }.sum() % 10) % 10 else it }
        val t = paint(e.copy(font = "sans", bold = false, italic = false, size = size)).apply { textAlign = Paint.Align.CENTER }
        val y = if (e.above) size - 4f else h - 2f
        text.forEachIndexed { i, d ->
            val x = if (i == 0) (lead - 1 - s) / 2 else lead + s * (if (i < 7) 3 + 7 * (i - 1) + 3.5f else 50 + 7 * (i - 7) + 3.5f)
            c.drawText(d.toString(), x, y, t)
        }
    }

    private fun placeholder(c: Canvas, w: Float, h: Float) {
        val p = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        c.drawRect(1f, 1f, w - 1, h - 1, p)
        c.drawLine(0f, 0f, w, h, p); c.drawLine(0f, h, w, 0f, p)
    }

    /** Skaliert auf Zielgröße und wandelt in Schwarzweiß (Floyd-Steinberg oder Schwellwert). */
    private fun image(e: Element, w: Int, h: Int): Bitmap? {
        val key = "${e.image}|$w|$h|${e.dither}|${e.threshold}|${e.white}"
        dithered[key]?.let { return it }
        val src = BitmapFactory.decodeFile(File(imageDir, e.image).path) ?: return null
        // Stufenweise halbieren, damit beim starken Verkleinern keine Details ausfallen.
        var cur = src
        while (cur.width / 2 >= w && cur.height / 2 >= h)
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        val small = Bitmap.createScaledBitmap(cur, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val lum = FloatArray(w * h) {
            val c = px[it]
            val a = Color.alpha(c) / 255f
            (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) * a + 255f * (1 - a)
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val black = lum[i] < e.threshold
            px[i] = if (black) Color.BLACK else if (e.white && Color.alpha(px[i]) >= 128) Color.WHITE else Color.TRANSPARENT
            if (e.dither) {
                val err = lum[i] - if (black) 0f else 255f
                if (x + 1 < w) lum[i + 1] += err * 7 / 16
                if (y + 1 < h) {
                    if (x > 0) lum[i + w - 1] += err * 3 / 16
                    lum[i + w] += err * 5 / 16
                    if (x + 1 < w) lum[i + w + 1] += err / 16
                }
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).also { dithered.put(key, it) }
    }
}
