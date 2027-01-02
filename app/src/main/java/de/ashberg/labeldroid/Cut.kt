package de.ashberg.labeldroid

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitArray
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.oned.Code128Reader
import com.google.zxing.oned.Code39Reader
import com.google.zxing.oned.EAN13Reader
import com.google.zxing.oned.ITFReader
import com.google.zxing.oned.OneDReader
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Graustufenbild, 0 = schwarz. */
class Gray(val w: Int, val h: Int, val px: ByteArray = ByteArray(w * h) { -1 }) {
    operator fun get(x: Int, y: Int) = px[y * w + x].toInt() and 0xFF
    operator fun set(x: Int, y: Int, v: Int) { px[y * w + x] = v.toByte() }
    fun dark(x: Int, y: Int) = this[x, y] < 128

    fun crop(b: Area) = Gray(b.w, b.h).also { o -> for (y in 0 until b.h) px.copyInto(o.px, y * b.w, (b.y + y) * w + b.x, (b.y + y) * w + b.x + b.w) }

    /** Um [quarters] Viertel im Uhrzeigersinn gedreht. */
    fun turned(quarters: Int): Gray = when (quarters.mod(4)) {
        0 -> this
        1 -> Gray(h, w).also { o -> for (y in 0 until h) for (x in 0 until w) o.px[x * h + h - 1 - y] = px[y * w + x] }
        2 -> Gray(w, h).also { o -> for (i in px.indices) o.px[px.size - 1 - i] = px[i] }
        else -> Gray(h, w).also { o -> for (y in 0 until h) for (x in 0 until w) o.px[(w - 1 - x) * h + y] = px[y * w + x] }
    }

    /** Auf [nw] × [nh] gebracht; beim Verkleinern zählt jeder Bildpunkt mit seinem Flächenanteil. */
    fun scaled(nw: Int, nh: Int): Gray {
        val mid = FloatArray(nw * h)
        fun spread(n: Int, m: Int, f: (Int, Int, Float) -> Unit) {
            val k = m.toFloat() / n
            for (i in 0 until n) {
                val a = i * k; val b = (i + 1) * k
                for (j in a.toInt()..min(m - 1, b.toInt())) (min(b, j + 1f) - max(a, j.toFloat())).let { if (it > 0) f(i, j, it / k) }
            }
        }
        spread(nw, w) { i, j, part -> for (y in 0 until h) mid[y * nw + i] += this[j, y] * part }
        val sum = FloatArray(nw * nh)
        spread(nh, h) { i, j, part -> for (x in 0 until nw) sum[i * nw + x] += mid[j * nw + x] * part }
        return Gray(nw, nh, ByteArray(nw * nh) { sum[it].roundToInt().coerceIn(0, 255).toByte() })
    }

    fun blackWhite(threshold: Int) = Gray(w, h, ByteArray(px.size) { if ((px[it].toInt() and 0xFF) < threshold) 0 else -1 })

    /** Kleinster Bereich mit allem, was nicht weiß ist; null bei leerer Fläche. */
    fun content(limit: Int = 215): Area? {
        var l = w; var r = -1; var t = h; var b = -1
        for (y in 0 until h) for (x in 0 until w) if (this[x, y] < limit) { l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y) }
        return if (r < 0) null else Area(l, t, r - l + 1, b - t + 1)
    }
}

data class Area(val x: Int, val y: Int, val w: Int, val h: Int) {
    val r get() = x + w
    val b get() = y + h
    fun holds(px: Int, py: Int) = px in x until r && py in y until b
}

/**
 * Macht aus einem Ausschnitt einer Seite ein Etikett. Beim Verkleinern würden Striche von Strichcodes auf krumme Breiten fallen und
 * unlesbar werden, deshalb werden sie erkannt und mit ganzen Druckpunkten neu gesetzt. Am Ende wird das Ergebnis noch einmal gelesen.
 */
object Cut {
    /** Gefundener Strichcode, Lage im durchsuchten Bild. */
    class Bars(val text: String, val kind: OneDReader, val area: Area, val row: Int, val hits: Int, val format: BarcodeFormat = BarcodeFormat.CODE_128)

    /** [codes]: gefundene Codes, [readable]: davon auf dem Etikett noch lesbar, [turn]: Drehung in Vierteln. */
    class Result(val image: Gray, val codes: Int, val readable: Int, val turn: Int)

    /** Nicht gemeinsam benutzbar: Die Leser merken sich Zwischenstände, und gesucht wird in mehreren Threads. */
    private fun readers() = listOf(Code128Reader(), ITFReader(), Code39Reader(), EAN13Reader())

    /** Führt [f] für 0 bis [n] - 1 gleichzeitig aus. */
    fun <T> parallel(n: Int, f: (Int) -> T): List<T> = java.util.stream.IntStream.range(0, n).parallel().mapToObj { java.util.Optional.of(f(it) as Any) }
        .collect(java.util.stream.Collectors.toList()).map { @Suppress("UNCHECKED_CAST") (it.get() as T) }

    /** Durchsuchter Ausschnitt: je Vierteldrehung die Strichcodes, dazu die Texte der QR-Codes. Drehen und andere Etikettgrößen brauchen keine neue Suche. */
    class Found(val image: Gray, val codes: List<List<Bars>>, val qr: Set<String>)

    /** Sucht im Ausschnitt [src]; null, wenn er leer ist. */
    fun search(src: Gray): Found? {
        val g = src.content()?.let { src.crop(it) } ?: return null
        val all = parallel(5) { if (it < 4) scan(g.turned(it)) else squares(g) }
        @Suppress("UNCHECKED_CAST")
        return Found(g, all.take(4) as List<List<Bars>>, all[4] as Set<String>)
    }

    private fun runs(g: Gray, y: Int, from: Int = 0, to: Int = g.w): List<IntArray> {
        val out = ArrayList<IntArray>()
        var x = from
        while (x < to) {
            val start = x; val d = g.dark(x, y)
            while (x < to && g.dark(x, y) == d) x++
            out += intArrayOf(start, x - start, if (d) 1 else 0)
        }
        return out
    }

    /** Strichcodes, die von links nach rechts gelesen werden. */
    fun scan(g: Gray, readers: List<OneDReader> = readers(), hints: Map<DecodeHintType, *>? = null): List<Bars> {
        val step = max(2, g.h / 260)
        class Hit(val text: String, val format: BarcodeFormat, val kind: OneDReader, val x: Int, val r: Int, val y: Int)
        val hits = ArrayList<Hit>()
        for (y in 0 until g.h step step) {
            val all by lazy(LazyThreadSafetyMode.NONE) { runs(g, y) }
            var ink = 0
            for (x in 1 until g.w) if (g.dark(x, y) != g.dark(x - 1, y)) ink++
            if (ink < 20) continue
            for (kind in readers) {
                val row = BitArray(g.w)
                for (x in 0 until g.w) if (g.dark(x, y)) row.set(x)
                for (n in 0 until 6) {
                    val r = try { kind.decodeRow(y, row, hints) } catch (_: ReaderException) { break } catch (_: RuntimeException) { break }
                    val p = r.resultPoints.map { it.x.toInt() }
                    val a = all.indexOfFirst { it[0] + it[1] > p.min() }; var b = all.indexOfFirst { it[0] + it[1] >= p.max() }
                    if (a < 0 || b < a) break
                    val m = all.subList(a, b + 1).map { it[1] }.sorted().let { it[it.size / 10] }
                    var i = a
                    while (i > 0 && (all[i - 1][2] == 1 || all[i - 1][1] <= 5 * m)) i--
                    while (b < all.size - 1 && (all[b + 1][2] == 1 || all[b + 1][1] <= 5 * m)) b++
                    if (all[i][2] == 0) i++
                    if (all[b][2] == 0) b--
                    if (b < i) break
                    val x0 = all[i][0]; val x1 = all[b][0] + all[b][1]
                    hits += Hit(r.text, r.barcodeFormat, kind, x0, x1, y)
                    // Den gefundenen Code ausblenden und rechts wie links davon weitersuchen.
                    for (x in x0 until x1) if (row[x]) row.flip(x)
                }
            }
        }
        val found = ArrayList<Bars>()
        for ((_, same) in hits.groupBy { it.text to it.kind }) {
            val left = same.sortedBy { it.y }.toMutableList()
            while (left.isNotEmpty()) {
                // Gleicher Inhalt an anderer Stelle ist ein eigener Strichcode.
                val first = left[0]
                val group = ArrayList<Hit>()
                for (h in left) if (abs(h.x - first.x) < g.w / 40 && abs(h.r - first.r) < g.w / 40 && h.y - (group.lastOrNull()?.y ?: h.y) <= 12 * step) group += h
                left -= group.toSet()
                if (group.size < 3) continue
                val mid = group[group.size / 2]
                fun like(y: Int): Boolean { var bad = 0; for (x in mid.x until mid.r) if (g.dark(x, y) != g.dark(x, mid.y)) bad++; return bad * 12 < mid.r - mid.x }
                var t = mid.y; while (t > 0 && like(t - 1)) t--
                var b = mid.y; while (b < g.h - 1 && like(b + 1)) b++
                found += Bars(first.text, first.kind, Area(mid.x, t, mid.r - mid.x, b - t + 1), mid.y, group.size, first.format)
            }
        }
        // Teile eines Codes sehen manchmal wie ein anderer aus.
        return found.filter { a -> found.none { b -> b !== a && b.hits * b.area.w > a.hits * a.area.w && min(a.area.r, b.area.r) > max(a.area.x, b.area.x) && min(a.area.b, b.area.b) > max(a.area.y, b.area.y) } }
    }

    class Source(val g: Gray) : LuminanceSource(g.w, g.h) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray = (row?.takeIf { it.size >= width } ?: ByteArray(width)).also { g.px.copyInto(it, 0, y * width, (y + 1) * width) }
        override fun getMatrix(): ByteArray = g.px
    }

    private fun squares(g: Gray): Set<String> =
        try { QRCodeMultiReader().decodeMultiple(BinaryBitmap(HybridBinarizer(Source(g)))).map { it.text }.toSet() }
        catch (_: ReaderException) { emptySet() } catch (_: RuntimeException) { emptySet() }

    /** Strichbreiten in ganzen Druckpunkten bei [u] Punkten für den schmalsten Strich; null, wenn die Striche nicht zum Code passen. */
    private fun widths(kind: OneDReader, runs: List<Int>, u: Int): List<Int>? {
        val n = runs.size; val total = runs.sum()
        if (kind is ITFReader || kind is Code39Reader) {
            val sorted = runs.sorted()
            val narrow = sorted[n / 4]
            val (wide, thin) = runs.partition { it > narrow * 1.7f }
            if (wide.isEmpty() || thin.isEmpty()) return null
            val ratio = (wide.average() / thin.average()).coerceIn(2.3, 3.0)
            return runs.map { if (it > narrow * 1.7f) max(u + 2, (u * ratio).roundToInt()) else u }
        }
        val modules = if (kind is EAN13Reader) 95.takeIf { n == 59 } else ((n - 7) / 6 * 11 + 13).takeIf { n >= 19 && (n - 7) % 6 == 0 }
        if (modules == null) return null
        return runs.map { (it * modules.toFloat() / total).roundToInt().coerceIn(1, 4) }.takeIf { it.sum() == modules }?.map { it * u }
    }

    private fun modules(kind: OneDReader, runs: List<Int>) = widths(kind, runs, 10)?.let { it.sum() / 10f }

    /** Setzt den Code [c] aus [src] in [out] neu, das um [k] kleiner ist. Liefert das neue Bild oder null, wenn es nicht besser geht. */
    private fun redraw(src: Gray, out: Gray, c: Bars, k: Float): Gray? {
        val runs = runs(src, c.row, c.area.x, c.area.r).map { it[1] }
        val unit = c.area.w * k / (modules(c.kind, runs) ?: return null)
        val x0 = (c.area.x * k).toInt(); val x1 = min(out.w, (c.area.r * k).roundToInt() + 1)
        val y0 = (c.area.y * k).roundToInt().coerceIn(0, out.h - 1); val y1 = (c.area.b * k).roundToInt().coerceIn(y0 + 1, out.h)
        // Breiter ist besser lesbar, wenn daneben genug Platz bleibt.
        for (u in (unit + 0.95f).toInt() downTo (unit - 0.9f).toInt()) {
            if (u < 2) continue
            val w = widths(c.kind, runs, u) ?: return null
            val sum = w.sum()
            val x = (x0 + x1 - sum) / 2
            if (sum > x1 - x0) {
                if (x < 0 || x + sum > out.w) continue
                val near = (max(0, x - 9 * u) until x0) + (x1 until min(out.w, x + sum + 9 * u))
                if ((y0 until y1 step 2).any { y -> near.any { out.dark(it, y) } }) continue
            }
            val n = Gray(out.w, out.h, out.px.copyOf())
            for (y in max(0, y0 - 1)..min(out.h - 1, y1)) for (i in x0 until x1) n[i, y] = 255
            var at = x
            w.forEachIndexed { i, d -> if (i % 2 == 0) for (y in y0 until y1) for (j in at until at + d) n[j, y] = 0; at += d }
            // Nur im Streifen des Codes nachsehen, das spart den größten Teil der Zeit.
            if (scan(n.crop(Area(0, y0, n.w, y1 - y0))).any { it.text == c.text }) return n
        }
        return null
    }

    fun make(src: Gray, w: Int, h: Int, turn: Int? = null): Result? = search(src)?.let { make(it, w, h, turn) }

    /** [src]: der Ausschnitt, möglichst fein. Das Ergebnis passt in [w] × [h] Druckpunkte. [turn] = null wählt die Drehung selbst. [live] wirft, wenn das Ergebnis nicht mehr gebraucht wird. */
    fun make(src: Found, w: Int, h: Int, turn: Int? = null, live: () -> Unit = {}): Result {
        val g = src.image
        val flat = min(w.toFloat() / g.w, h.toFloat() / g.h); val tall = min(w.toFloat() / g.h, h.toFloat() / g.w)
        val codes = src.codes
        val t = turn ?: (if (abs(flat - tall) < 0.03f * flat) listOf(0, 1, 3, 2) else if (tall > flat) listOf(1, 3) else listOf(0, 2)).maxBy { codes[it].size }
        val k = if (t % 2 == 0) flat else tall
        val r = g.turned(t)
        var out = r.scaled(max(1, (r.w * k).roundToInt()), max(1, (r.h * k).roundToInt())).blackWhite(140)
        var readable = 0
        for (q in 0..3) {
            val list = codes[(t + q) % 4]
            if (list.isEmpty()) continue
            val s = r.turned(q)
            var o = out.turned(q)
            for (c in list) { live(); redraw(s, o, c, k)?.let { o = it } }
            val left = scan(o).map { it.text }.toMutableList()
            readable += list.count { left.remove(it.text) }
            out = o.turned(-q)
        }
        live()
        val qr = src.qr
        if (qr.isNotEmpty()) readable += (squares(out) intersect qr).size
        return Result(out, codes.sumOf { it.size } + qr.size, readable, t)
    }

    /** Waagrechte Linien, auch gestrichelte: y, x, Ende. */
    private fun lines(g: Gray, mm: Float): List<IntArray> {
        val gap = (2.6f * mm).toInt(); val thick = max(3, (0.9f * mm).toInt())
        val out = ArrayList<IntArray>()
        for (y in 0 until g.h) {
            var start = -1; var last = -1; var ink = 0
            fun end() {
                if (start >= 0 && last - start > 30 * mm && ink > 0.45f * (last - start) && out.none { abs(it[0] - y) <= thick && abs(it[1] - start) < 2 * mm && abs(it[2] - last) < 2 * mm })
                    out += intArrayOf(y, start, last)
                start = -1; ink = 0
            }
            for (x in 0 until g.w) {
                if (g[x, y] >= 215 || y >= thick && g[x, y - thick] < 215 || y + thick < g.h && g[x, y + thick] < 215) continue
                if (start >= 0 && x - last > gap) end()
                if (start < 0) start = x
                last = x; ink++
            }
            end()
        }
        return out
    }

    /** Schlägt vor, wo auf der Seite das Etikett liegt. [mm]: Bildpunkte je Millimeter. */
    fun suggest(g: Gray, mm: Float): Area {
        val whole = g.content() ?: return Area(0, 0, g.w, g.h)
        if (min(g.w, g.h) <= 120 * mm) return whole
        val found = parallel(4) { scan(g.turned(it)) }
        val codes = (0..3).flatMap { q -> found[q].map { c ->
            val x = c.area.x + c.area.w / 2; val y = c.area.y + c.area.h / 2
            when (q) { 0 -> x to y; 1 -> y to g.h - 1 - x; 2 -> g.w - 1 - x to g.h - 1 - y; else -> g.w - 1 - y to x }
        } }
        val across = lines(g, mm); val down = lines(g.turned(3), mm).map { intArrayOf(g.w - 1 - it[0], it[1], it[2]) }
        val near = 4 * mm
        val frames = across.flatMap { a -> across.filter { b -> b[0] - a[0] > 30 * mm && abs(a[1] - b[1]) < near && abs(a[2] - b[2]) < near }.map { b -> Area(a[1], a[0], a[2] - a[1] + 1, b[0] - a[0] + 1) } }
            .filter { f -> listOf(f.x, f.r).all { x -> down.any { abs(it[0] - x) < near && it[1] < f.y + near && it[2] > f.b - near } } }
        fun inside(f: Area) = codes.count { (x, y) -> f.holds(x, y) }
        val best = frames.maxOfOrNull(::inside) ?: 0
        val frame = if (best > 0) frames.filter { inside(it) == best }.minBy { it.w.toLong() * it.h } else if (codes.isEmpty()) frames.maxByOrNull { it.w.toLong() * it.h } else null
        // Der Rahmen selbst ist die Schnittlinie und gehört nicht aufs Etikett.
        if (frame != null) { val i = (1.2f * mm).toInt(); return Area(frame.x + i, frame.y + i, frame.w - 2 * i, frame.h - 2 * i) }
        if (codes.isEmpty()) return whole
        // Ohne Rahmen: die Strichcodes und alles, was mit höchstens etwa 1 cm Abstand daran hängt.
        val cell = max(1, (5 * mm).toInt()); val cw = g.w / cell + 1; val ch = g.h / cell + 1
        val ink = BooleanArray(cw * ch)
        for (y in 0 until g.h) for (x in 0 until g.w) if (g[x, y] < 215) ink[y / cell * cw + x / cell] = true
        var l = codes.minOf { it.first } / cell; var r = codes.maxOf { it.first } / cell; var t = codes.minOf { it.second } / cell; var b = codes.maxOf { it.second } / cell
        do {
            val before = listOf(l, r, t, b)
            for (y in max(0, before[2] - 2)..min(ch - 1, before[3] + 2)) for (x in max(0, before[0] - 2)..min(cw - 1, before[1] + 2))
                if (ink[y * cw + x]) { l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y) }
        } while (listOf(l, r, t, b) != before)
        return Area(l * cell, t * cell, min(g.w, (r + 1) * cell) - l * cell, min(g.h, (b + 1) * cell) - t * cell)
    }
}
