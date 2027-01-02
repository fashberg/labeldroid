package de.ashberg.labeldroid

import com.google.zxing.BarcodeFormat
import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.aztec.AztecReader
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.DataMatrixReader
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.oned.CodaBarReader
import com.google.zxing.oned.Code128Reader
import com.google.zxing.oned.Code39Reader
import com.google.zxing.oned.Code93Reader
import com.google.zxing.oned.ITFReader
import com.google.zxing.oned.MultiFormatUPCEANReader
import com.google.zxing.pdf417.PDF417Reader
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Gelesener Code mit allem, was zum Nachbauen nötig ist. [area]: Lage im durchsuchten Bild, [rot]: Drehung in Vierteln im Uhrzeigersinn. */
data class Code(val text: String, val one: Code1D?, val two: Code2D?, val level: Int, val area: Area, val rot: Int) {
    /** Derselbe Inhalt in derselben Art. */
    fun same(o: Code) = text == o.text && one == o.one && two == o.two
}

/** Liest Strichcodes und 2D-Codes aus Fotos. */
object CodeReader {
    private val SQUARES = mapOf(BarcodeFormat.QR_CODE to Code2D.QR, BarcodeFormat.DATA_MATRIX to Code2D.DATA_MATRIX, BarcodeFormat.AZTEC to Code2D.AZTEC, BarcodeFormat.PDF_417 to Code2D.PDF417)
    private val STRIPES = Code1D.entries.associateBy { it.format }

    private fun hints(formats: Collection<BarcodeFormat>) = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to formats.toList(), DecodeHintType.TRY_HARDER to true,
        // Nur so unterscheidet ZXing GS1-Codes von gewöhnlichem Code 128.
        DecodeHintType.ASSUME_GS1 to true,
        DecodeHintType.RETURN_CODABAR_START_END to true)

    private fun convert(r: Result, area: Area, rot: Int): Code? {
        if (r.text.isNullOrEmpty()) return null
        STRIPES[r.barcodeFormat]?.let { return Code(content(r.text, it.format), it, null, -1, area, rot) }
        val two = SQUARES[r.barcodeFormat] ?: return null
        val level = if (two == Code2D.QR) "LMQH".indexOf(r.resultMetadata?.get(ResultMetadataType.ERROR_CORRECTION_LEVEL)?.toString() ?: "-") else -1
        return Code(r.text, null, two, level, area, rot)
    }

    /** GS1-Codes beginnen mit FNC1; ohne dieses Zeichen wäre der nachgebaute Code ein anderer. */
    private fun content(text: String, format: BarcodeFormat) =
        if (format == BarcodeFormat.CODE_128) (if (text.startsWith("]C1")) FNC1 + text.substring(3) else text).replace('\u001d', FNC1) else text

    /** Lage nach [q] Vierteldrehungen des Bildes ([w] × [h]) im Uhrzeigersinn. */
    fun turn(a: Area, w: Int, h: Int, q: Int) = when (q.mod(4)) {
        1 -> Area(h - a.b, a.x, a.h, a.w)
        2 -> Area(w - a.r, h - a.b, a.w, a.h)
        3 -> Area(a.y, w - a.r, a.h, a.w)
        else -> a
    }

    // ---- Alle Codes eines entzerrten Etiketts ------------------------------------------------------

    fun all(g: Gray): List<Code> {
        val found = Cut.parallel(5) { if (it < 4) stripes(g, it) else squares(g) }.flatten()
        // Zweidimensionale Codes sind durch ihre Prüfzeichen sicher, in ihnen „gefundene“ Striche nicht.
        val out = ArrayList<Code>()
        for (c in found.sortedByDescending { it.two != null }) if (out.none { touch(it.area, c.area) }) out += c
        return out
    }

    private fun touch(a: Area, b: Area) = min(a.r, b.r) > max(a.x, b.x) && min(a.b, b.b) > max(a.y, b.y)

    private fun stripes(g: Gray, q: Int): List<Code> {
        val t = g.turned(q)
        val upc = listOf(BarcodeFormat.EAN_13, BarcodeFormat.UPC_A, BarcodeFormat.EAN_8, BarcodeFormat.UPC_E)
        val readers = listOf(Code128Reader(), MultiFormatUPCEANReader(mapOf(DecodeHintType.POSSIBLE_FORMATS to upc)), Code39Reader(), ITFReader(), Code93Reader(), CodaBarReader())
        return Cut.scan(t, readers, hints(STRIPES.keys)).mapNotNull { b ->
            val one = STRIPES[b.format] ?: return@mapNotNull null
            // Kurze Codes ohne Prüfzeichen lassen sich leicht aus Schrift herauslesen.
            if (one in setOf(Code1D.ITF, Code1D.CODABAR, Code1D.CODE_39, Code1D.UPC_E) && (b.hits < 6 || b.area.h < b.area.w / 20)) return@mapNotNull null
            Code(content(b.text, b.format), one, null, -1, turn(follow(t, b), t.w, t.h, -q), (4 - q) % 4)
        }
    }

    /**
     * Ganze Fläche eines Strichcodes: Auf gewölbten Flaschen und bei ungenauen Ecken laufen die Striche schräg. Jede Zeile wird deshalb
     * mit ihrer Nachbarin verglichen und nicht mit der Mitte.
     */
    private fun follow(g: Gray, b: Cut.Bars): Area {
        var x0 = b.area.x; var x1 = b.area.r; var y0 = b.area.y; var y1 = b.area.b
        fun edges(y: Int, l: Int, r: Int): Int { var n = 0; for (x in max(1, l) until min(g.w, r)) if (g.dark(x, y) != g.dark(x - 1, y)) n++; return n }
        val usual = edges(b.row, b.area.x - 2, b.area.r + 2)
        for (step in listOf(-1, 1)) {
            var l = b.area.x; var r = b.area.r; var y = b.row
            while (y + step in 0 until g.h) {
                val n = y + step; var bad = 0
                for (x in max(0, l - 2) until min(g.w, r + 2)) if (g.dark(x, n) != g.dark(x, y)) bad++
                if (bad * 8 > r - l || edges(n, l - 2, r + 2) < usual * 0.75f) break
                (max(0, l - 3)..min(g.w - 1, l + 3)).firstOrNull { g.dark(it, n) }?.let { l = it }
                (min(g.w - 1, r + 2) downTo max(0, r - 4)).firstOrNull { g.dark(it, n) }?.let { r = it + 1 }
                y = n; x0 = min(x0, l); x1 = max(x1, r)
            }
            y0 = min(y0, y); y1 = max(y1, y + 1)
        }
        return Area(x0, y0, x1 - x0, y1 - y0)
    }

    private fun <T> quiet(f: () -> T): T? = try { f() } catch (_: ReaderException) { null } catch (_: RuntimeException) { null }

    private fun points(r: Result): List<Spot> = r.resultPoints.orEmpty().filterNotNull().map { Spot(it.x, it.y) }

    private fun bounds(p: List<Spot>, g: Gray): Area {
        val x = p.minOf { it.x }.roundToInt().coerceIn(0, g.w - 1); val y = p.minOf { it.y }.roundToInt().coerceIn(0, g.h - 1)
        return Area(x, y, max(1, p.maxOf { it.x }.roundToInt().coerceAtMost(g.w) - x), max(1, p.maxOf { it.y }.roundToInt().coerceAtMost(g.h) - y))
    }

    /** Drehung aus der Oberkante des Codes. */
    private fun quarters(from: Spot, to: Spot) = (Math.toDegrees(atan2((to.y - from.y).toDouble(), (to.x - from.x).toDouble())) / 90).roundToInt().mod(4)

    private fun squares(g: Gray): List<Code> {
        val out = ArrayList<Code>()
        fun add(c: Code?) { if (c != null && out.none { touch(it.area, c.area) }) out += c }
        val image = { BinaryBitmap(HybridBinarizer(Cut.Source(g))) }
        quiet { QRCodeMultiReader().decodeMultiple(image(), hints(listOf(BarcodeFormat.QR_CODE))) }?.forEach { r ->
            val p = points(r).take(3)
            if (p.size == 3) add(convert(r, grow(g, bounds(p, g)), quarters(p[1], p[2])))
        }
        quiet { PDF417Reader().decodeMultiple(image(), hints(listOf(BarcodeFormat.PDF_417))) }?.forEach { r ->
            val p = points(r)
            if (p.size >= 4) add(convert(r, grow(g, bounds(p, g)), if (bounds(p, g).let { it.h > it.w }) 1 else 0))
        }
        // Feines Raster zuerst; ein grobes überbrückt die hellen Lücken zwischen den Inseln eines Codes.
        for (a in listOf(200, 110, 60).flatMap { clusters(g, it) }.distinct()) {
            if (out.any { touch(it.area, a) }) continue
            grid(g, a)?.let { add(Code(it, null, Code2D.DATA_MATRIX, -1, a, 0)); continue }
            val pad = max(4, a.w / 12)
            val x = max(0, a.x - pad); val y = max(0, a.y - pad)
            val part = g.crop(Area(x, y, min(g.w, a.r + pad) - x, min(g.h, a.b + pad) - y))
            for (reader in listOf(DataMatrixReader(), AztecReader(), com.google.zxing.qrcode.QRCodeReader())) {
                val r = quiet { reader.decode(BinaryBitmap(HybridBinarizer(Cut.Source(part))), hints(SQUARES.keys)) }
                    ?: quiet { reader.reset(); reader.decode(BinaryBitmap(GlobalHistogramBinarizer(Cut.Source(part))), hints(SQUARES.keys)) } ?: continue
                // Aztec hat keinen Rand, seine Ecken nennt der Leser genauer als der Fleck.
                val p = points(r)
                val exact = if (r.barcodeFormat == BarcodeFormat.AZTEC && p.size == 4) bounds(p, part).let { it.copy(x = it.x + x, y = it.y + y) } else a
                add(convert(r, exact, 0)); break
            }
        }
        return out
    }

    /**
     * Liest einen Data-Matrix-Code, der genau in [a] liegt: Auf dem entzerrten Etikett steht sein Raster fest, es muss nur die Zahl der
     * Module gefunden werden. Der Sucher von ZXing scheitert an leicht unscharfen Fotos oft.
     */
    private fun grid(g: Gray, a: Area): String? {
        for (q in 0..3) {
            val t = g.crop(a).turned(q)
            for (n in listOf(10, 12, 14, 16, 18, 20, 22, 24, 26, 32, 36, 40, 44, 48, 52, 64, 72)) {
                val mw = t.w / n.toFloat(); val mh = t.h / n.toFloat()
                if (min(mw, mh) < 2) break
                fun dark(x: Int, y: Int): Boolean {
                    var sum = 0; var c = 0
                    for (py in ((y + 0.25f) * mh).toInt()..((y + 0.75f) * mh).toInt()) for (px in ((x + 0.25f) * mw).toInt()..((x + 0.75f) * mw).toInt()) if (px < t.w && py < t.h) { sum += t[px, py]; c++ }
                    return sum < 128 * c
                }
                // Links und unten durchgehend schwarz, oben und rechts abwechselnd.
                val wrong = (0 until n).sumOf { i -> (if (dark(0, i)) 0 else 1) + (if (dark(i, n - 1)) 0 else 1) + (if (dark(i, 0) == (i % 2 == 0)) 0 else 1) + (if (dark(n - 1, i) == (i % 2 == 1)) 0 else 1) }
                if (wrong > n / 4) continue
                val m = com.google.zxing.common.BitMatrix(n); for (y in 0 until n) for (x in 0 until n) if (dark(x, y)) m.set(x, y)
                quiet { com.google.zxing.datamatrix.decoder.Decoder().decode(m).text }?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    /** Erweitert [a], bis ringsum kein Strich mehr angeschnitten ist. */
    private fun grow(g: Gray, a: Area): Area {
        var l = a.x; var t = a.y; var r = min(g.w - 1, a.r); var b = min(g.h - 1, a.b)
        fun column(x: Int) = (t..b).any { g.dark(x, it) }
        fun row(y: Int) = (l..r).any { g.dark(it, y) }
        do {
            val old = listOf(l, t, r, b)
            while (l > 0 && column(l)) l--
            while (r < g.w - 1 && column(r)) r++
            while (t > 0 && row(t)) t--
            while (b < g.h - 1 && row(b)) b++
        } while (old != listOf(l, t, r, b))
        return Area(l + 1, t + 1, max(1, r - l - 1), max(1, b - t - 1))
    }

    /** Ungefähr quadratische, dichte Flecken, in denen ein Data-Matrix- oder Aztec-Code stecken kann. */
    private fun clusters(g: Gray, parts: Int): List<Area> {
        val cell = max(2, max(g.w, g.h) / parts); val cw = g.w / cell + 1; val ch = g.h / cell + 1
        val ink = BooleanArray(cw * ch)
        for (y in 0 until g.h) for (x in 0 until g.w) if (g.dark(x, y)) ink[y / cell * cw + x / cell] = true
        val all = ink.copyOf()
        val out = ArrayList<Area>(); val todo = ArrayDeque<Int>()
        for (s in ink.indices) {
            if (!ink[s]) continue
            var l = cw; var r = 0; var t = ch; var b = 0
            todo += s; ink[s] = false
            while (todo.isNotEmpty()) {
                val i = todo.removeLast(); val x = i % cw; val y = i / cw
                l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y)
                for (j in -1..1) for (k in -1..1) if (x + k in 0 until cw && y + j in 0 until ch) ((y + j) * cw + x + k).let { if (ink[it]) { ink[it] = false; todo += it } }
            }
            val w = r - l + 1; val h = b - t + 1
            if (min(w, h) < 5 || abs(w - h) > max(w, h) / 4) continue
            // Lose Inseln im Inneren zählen mit, sonst wirkte ein Code zu dünn besetzt.
            var n = 0; for (y in t..b) for (x in l..r) if (all[y * cw + x]) n++
            if (n < w * h * 0.5f) continue
            // Auf den Punkt genau, sonst wäre der nachgebaute Code zu groß.
            val x = l * cell; val y = t * cell
            val part = g.crop(Area(x, y, min(g.w, (r + 1) * cell) - x, min(g.h, (b + 1) * cell) - y))
            part.content(128)?.let { out += Area(x + it.x, y + it.y, it.w, it.h) }
        }
        return out
    }

    // ---- Ein einzelner Code ------------------------------------------------------------------------

    /** Sucht einen Code im Kamerabild oder Foto: einen zweidimensionalen ([square]) oder einen Strichcode. [hard] probiert mehr und dauert länger. */
    fun one(g: Gray, square: Boolean, hard: Boolean = false): Code? {
        val formats = if (square) SQUARES.keys else STRIPES.keys
        val reader = MultiFormatReader().apply { setHints(hints(formats)) }
        fun attempt(g: Gray, q: Int, make: (LuminanceSource) -> Binarizer): Code? {
            val t = g.turned(q)
            val r = try { reader.decodeWithState(BinaryBitmap(make(Cut.Source(t)))) } catch (_: ReaderException) { return null } catch (_: RuntimeException) { return null } finally { reader.reset() }
            val p = points(r).ifEmpty { listOf(Spot(0f, 0f), Spot(t.w.toFloat(), t.h.toFloat())) }
            return convert(r, turn(bounds(p, t), t.w, t.h, -q), (4 - q) % 4)
        }
        val turns = if (square) listOf(0) else listOf(0, 1)
        for (q in turns) attempt(g, q, ::HybridBinarizer)?.let { return it }
        if (!hard) return null
        for (q in turns) attempt(g, q, ::GlobalHistogramBinarizer)?.let { return it }
        // Auf großen Fotos ist der Code oft nur klein oder unscharf: verkleinert und in Ausschnitten versuchen.
        for (k in listOf(2, 3)) if (min(g.w, g.h) / k > 200) g.scaled(g.w / k, g.h / k).let { s ->
            for (q in turns) attempt(s, q, ::HybridBinarizer)?.let { c -> return c.copy(area = c.area.let { Area(it.x * k, it.y * k, it.w * k, it.h * k) }) }
        }
        val w = g.w / 2; val h = g.h / 2
        for ((x, y) in listOf(w / 2 to h / 2, 0 to 0, w to 0, 0 to h, w to h)) for (q in turns)
            attempt(g.crop(Area(x, y, w, h)), q, ::HybridBinarizer)?.let { c -> return c.copy(area = c.area.copy(x = c.area.x + x, y = c.area.y + y)) }
        // Zuletzt das Etikett entzerren: Auf gleichmäßigem Weiß gelingen auch Arten, die der Untergrund stört. Die Lage gilt dann nur auf dem Etikett.
        val o = Finder.find(g) ?: return null
        val ratio = o.ratio(g.w, g.h); val long = o.size(g.w, g.h).coerceIn(900f, 2400f)
        val flat = Finder.flatten(g, o, max(64, (if (ratio >= 1) long else long * ratio).roundToInt()), max(64, (if (ratio >= 1) long / ratio else long).roundToInt()))
        return all(Scanner.clean(flat)).filter { (it.two != null) == square }.maxByOrNull { it.area.w * it.area.h }
    }
}
