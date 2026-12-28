package de.ashberg.labeldroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import java.io.File
import java.time.ZonedDateTime
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Zeichnet das Dokument 1:1 in Druckpunkten. Vorschau und Druck benutzen dasselbe Schwarzweißbild. */
class Renderer(ctx: Context, private val fonts: Fonts) {
    val assets = ctx.assets!!
    val imageDir = File(ctx.filesDir, "images").apply { mkdirs() }
    private val dithered = LruCache<String, Bitmap>(16)
    private val codes = LruCache<String, Result<BitMatrix>>(32)

    // ---- Text -------------------------------------------------------------------------------

    private class Line(val text: String, val ink: Rect, val baseline: Float)
    private class TextLayout(val lines: List<Line>, val w: Float, val top: Float, val h: Float)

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
        const val MAX_TEXT = 400f
        val WORDS = Regex("""(?:\{[^{}]*\}|\S)+""")
        val HAIRLINE = setOf(
            "greatvibes", "allura", "alexbrush", "parisienne", "tangerine", "petitformalscript", "sacramento", "niconne",
            "dancingscript", "poiretone", "amaticsc", "mountainsofchristmas", "playfairdisplay", "cinzel", "cinzeldecorative",
            "raleway", "quicksand", "librebaskerville",
        )
    }

    /** Bricht an Leerzeichen um. Ein Wort, das allein zu breit ist, bleibt ganz; dann passt erst eine kleinere Schrift. */
    private fun wrap(text: String, p: Paint, width: Float): List<String> = text.split("\n").flatMap { line ->
        val r = Rect()
        val out = mutableListOf<String>()
        for (word in line.split(' ').filter { it.isNotEmpty() }) {
            val longer = out.lastOrNull()?.let { "$it $word" }
            if (longer != null) p.getTextBounds(longer, 0, longer.length, r)
            if (longer != null && r.width() <= width) out[out.lastIndex] = longer else out += word
        }
        out.ifEmpty { listOf("") }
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
        val lines = wrap(e.expanded(), paint(e), if (e.rot % 2 == 0) e.w else e.h)
        // Felder sollen Felder bleiben, wenn sich der Umbruch auf den ursprünglichen Text übertragen lässt.
        val words = WORDS.findAll(e.text).map { it.value }.toList()
        val text = if (Fields.find(e.text).isEmpty()) lines.joinToString("\n")
            else if (words.size == lines.sumOf { l -> l.split(' ').count { it.isNotEmpty() } }) words.iterator().let { w ->
                lines.joinToString("\n") { l -> l.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { _ -> w.next() } }
            } else if (lines.size == 1) e.text else lines.joinToString("\n")
        return Layout.pin(e, fitSize(e.copy(text = text, boxed = false, maxSize = 0f)), e.align.ordinal / 2f, e.valign.ordinal / 2f)
    }

    /** Misst die tatsächliche Tinte statt der Schriftmetrik, damit „bündig“ wirklich bündig ist. */
    private fun layout(e: Element, p: Paint): TextLayout {
        val spacing = if (e.lineGap > 0) e.size * e.lineGap else p.fontSpacing
        val lines = (if (e.boxed) wrap(e.expanded(), p, if (e.rot % 2 == 0) e.w else e.h) else e.expanded().split("\n")).mapIndexed { i, s ->
            Line(s, Rect().also { p.getTextBounds(s, 0, s.length, it) }, i * spacing)
        }.filter { !it.ink.isEmpty }
        if (lines.isEmpty()) return TextLayout(lines, e.size, 0f, e.size)
        val top = lines.minOf { it.baseline + it.ink.top }
        val bottom = lines.maxOf { it.baseline + it.ink.bottom }
        return TextLayout(lines, lines.maxOf { it.ink.width() }.toFloat(), top, ceil(bottom - top))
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
            widest?.let { p.measureText(it.text) } ?: 0f)
    }

    fun textPaint(e: Element) = paint(e)

    /** Ein einzelnes Element, wie es gedruckt wird, auf durchsichtigem Grund. */
    fun picture(raw: Element): Bitmap {
        val e = raw.copy(x = 0f, y = 0f, tilt = 0f, text = raw.expanded(), refs = emptyMap())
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
        val key = "${e.kind}|${e.ean}|$text"
        return codes[key] ?: runCatching {
            val format = when {
                e.kind == Kind.QR -> BarcodeFormat.QR_CODE
                e.ean -> BarcodeFormat.EAN_13
                else -> BarcodeFormat.CODE_128
            }
            val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.MARGIN to 0)
            if (e.kind == Kind.QR) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            MultiFormatWriter().encode(text, format, 0, if (e.kind == Kind.QR) 0 else 1, hints)
        }.also { codes.put(key, it) }
    }

    fun problem(e: Element): Int? = Fields.find(e.text).find { !Fields.valid(it, e.refs) }?.let { if (it.type == Fields.Type.LINK) R.string.link_missing else R.string.field_invalid } ?: when (e.kind) {
        Kind.QR -> if (code(e).isFailure) R.string.qr_invalid else null
        Kind.BARCODE -> when {
            code(e).isSuccess -> null
            e.ean -> R.string.ean_invalid
            else -> R.string.code128_invalid
        }
        Kind.IMAGE -> if (!File(imageDir, e.image).isFile) R.string.image_missing else null
        else -> null
    }

    /** Punkte pro Modul; bei 1 sind Codes am D30 kaum noch lesbar. */
    fun moduleDots(e: Element): Int? = code(e).getOrNull()?.let { m ->
        ((if (e.rot % 2 == 0) e.w else e.h) / m.width).roundToInt()
    }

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
                val s = max(1, (room / m.width).toInt()) * m.width.toFloat(); s to s
            } ?: (max(16f, iw) to max(16f, iw))
            Kind.BARCODE -> (code(e).getOrNull()?.let { m ->
                max(1, (room / m.width).toInt()) * m.width.toFloat()
            } ?: max(16f, iw)) to max(16f, ih)
            Kind.LINE -> max(4f, iw) to Decor.lineHeight(e.style, e.stroke) // senkrecht über rot
            Kind.IMAGE, Kind.RECT -> max(8f, iw) to max(8f, ih)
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
        return refit(e, e.copy(text = text), d)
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
        else d.copy(elements = d.elements.map { retext(it, it.expanded(now, step), d).copy(refs = emptyMap()) })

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
     */
    fun adapt(doc: Doc, lengthMm: Int, tapeMm: Int): Doc {
        val n = doc.copy(lengthMm = lengthMm, tapeMm = tapeMm)
        if (n.w == doc.w && n.h == doc.h || doc.elements.isEmpty()) return n
        val ow = doc.w.toFloat(); val oh = doc.h.toFloat()
        val nw = n.w.toFloat(); val nh = n.h.toFloat()

        fun shape(e: Element) = (e.kind == Kind.RECT || e.kind == Kind.LINE) && e.tilt == 0f
        fun fillsX(e: Element) = shape(e) && e.w >= 0.8f * ow
        fun fillsY(e: Element) = e.kind == Kind.RECT && e.tilt == 0f && e.h >= 0.8f * oh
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
        val keep = rigid.isNotEmpty() && b.w - rigidW > 1 && even < tall * 0.99f && squeeze >= 0.35f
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
                val y = if (fillsY(e)) e.y else if (fillsX(e) && e.kind == Kind.RECT) e.y * nh / oh else by + (e.y - b.y) * fy
                val w = if (fillsX(e)) nw - (ow - e.w) else toX(e.x + e.w) - toX(e.x)
                val h = if (fillsY(e)) nh - (oh - e.h) else if (fillsX(e)) e.h * nh / oh else e.h * fy
                val edge = if (fillsY(e) && e.x <= 1f) e.x to e.box.r * nw / ow - e.x else x to w
                val f = fitSize(e.copy(w = max(1f, edge.second), h = max(1f, h)))
                val cy = if (e.kind == Kind.LINE && !odd) by + (e.box.cy - b.y) * fy - f.h / 2 else y
                val cx = if (e.kind == Kind.LINE && odd) toX(e.box.cx) - f.w / 2 else edge.first
                return@map f.copy(x = cx, y = cy)
            }
            val s = if (keep && e in rigid) tall else k
            val f = when (e.kind) {
                Kind.TEXT -> fitSize(e.copy(size = (e.size * s).coerceIn(6f, 400f)))
                // Der gemerkte Platz kann größer sein als der Code gerade ist, aber nicht höher als das Etikett.
                Kind.QR -> fitSize(e.copy(w = e.w * s, h = e.h * s, maxW = min(e.maxW * s, max(e.w * s, nh - 2 * gap))))
                else -> fitSize(e.copy(w = e.w * s, h = e.h * s, maxW = e.maxW * s))
            }
            f.copy(x = if (keep) f.x + toX(e.box.x) - f.box.x else place(e.x, e.w, b.x, b.w, bx, bw, f.w), y = place(e.y, e.h, b.y, b.h, by, bh, f.h))
                .let { if (e.kind == Kind.QR) Layout.inside(it, n) else it }
        })
    }

    // ---- Zeichnen ---------------------------------------------------------------------------

    fun render(raw: Doc): Bitmap {
        val doc = resolve(raw)
        val bmp = Bitmap.createBitmap(doc.w, doc.h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        doc.elements.forEach { draw(c, it) }
        val px = IntArray(doc.w * doc.h)
        bmp.getPixels(px, 0, doc.w, 0, 0, doc.w, doc.h)
        for (i in px.indices) px[i] = if (Color.green(px[i]) < 128) Color.BLACK else Color.WHITE
        bmp.setPixels(px, 0, doc.w, 0, 0, doc.w, doc.h)
        return bmp
    }

    fun raster(doc: Doc, rotate180: Boolean, offsetX: Int, offsetY: Int, skew: Int, tail: Int = 0): ByteArray {
        val bmp = render(doc)
        val px = IntArray(doc.w * doc.h)
        bmp.getPixels(px, 0, doc.w, 0, 0, doc.w, doc.h)
        return PrintEncoder.raster(doc.w, doc.h, rotate180, offsetX, offsetY, skew, tail) { x, y ->
            px[y * doc.w + x] == Color.BLACK
        }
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
                val p = paint(e)
                val l = layout(e, p)
                val room = if (e.boxed) iw else l.w
                val down = if (e.boxed) (ih - l.h) * e.valign.ordinal / 2 else 0f
                for (line in l.lines) {
                    val free = room - line.ink.width()
                    val lx = when (e.align) { HAlign.LEFT -> 0f; HAlign.CENTER -> free / 2; HAlign.RIGHT -> free }
                    c.drawText(line.text, lx - line.ink.left, line.baseline - l.top + down, p)
                }
            }
            Kind.LINE -> Decor.line(c, iw, ih, e.style, e.stroke, solid)
            Kind.RECT -> if (e.filled) c.drawRect(0f, 0f, iw, ih, solid) else {
                Decor.frame(c, iw, ih, e.style, minOf(e.stroke, iw / 2, ih / 2), solid)
            }
            Kind.QR, Kind.BARCODE -> drawCode(c, e, iw, ih, solid)
            Kind.IMAGE -> image(e, iw.roundToInt(), ih.roundToInt())?.let { c.drawBitmap(it, 0f, 0f, null) }
                ?: placeholder(c, iw, ih)
        }
        c.restore()
    }

    private fun drawCode(c: Canvas, e: Element, w: Float, h: Float, p: Paint) {
        val m = code(e).getOrNull() ?: return placeholder(c, w, h)
        val s = w / m.width
        if (e.kind == Kind.QR) {
            for (my in 0 until m.height) for (mx in 0 until m.width)
                if (m[mx, my]) c.drawRect(mx * s, my * s, (mx + 1) * s, (my + 1) * s, p)
            return
        }
        val textH = if (e.caption) minOf(18f, h / 2) else 0f
        for (mx in 0 until m.width) if (m[mx, 0]) c.drawRect(mx * s, 0f, (mx + 1) * s, h - textH, p)
        if (e.caption) {
            val text = e.expanded()
            val t = paint(e.copy(font = "sans", bold = false, italic = false, size = textH)).apply {
                textAlign = Paint.Align.CENTER
                val tw = measureText(text)
                if (tw > w) textSize *= w / tw
            }
            c.drawText(text, w / 2, h - 2f, t)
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
