package de.ashberg.labeldroid

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Teil eines gescannten Etiketts; [box] zählt in Punkten des entzerrten Bildes. */
sealed interface Piece {
    val box: Area

    /** Textzeile. [ink]: die Zeile aufrecht, für den Vergleich mit Schriften. */
    class Words(override val box: Area, val text: String, val rot: Int, val white: Boolean, val ink: Gray) : Piece
    /** [caption]: Die Nummer stand dabei, und zwar darunter oder, mit [above], darüber. */
    class Symbol(override val box: Area, val code: Code, val caption: Boolean, val above: Boolean) : Piece
    class Frame(override val box: Area, val stroke: Float, val style: String, val filled: Boolean = false) : Piece
    /** Waagrecht, wenn breiter als hoch. */
    class Rule(override val box: Area, val stroke: Float) : Piece
    /** Logo oder Zeichen, das keine Schrift ist. */
    class Picture(override val box: Area, val image: Gray) : Piece
}

/** Ergebnis der Texterkennung für eine Zeile; [sure] von 0 bis 100. */
class Read(val text: String, val sure: Int)

/** [turn]: So weit musste das Bild gedreht werden, damit die Schrift aufrecht steht; [w], [h] und die Lage der Teile gelten danach. */
class Scanned(val w: Int, val h: Int, val turn: Int, val pieces: List<Piece>)

/**
 * Zerlegt ein entzerrtes Foto in Codes, Rahmen, Linien, Textzeilen und Bilder. Die Zeilen findet es selbst, denn auf Etiketten stehen
 * Texte verstreut; der Texterkennung bleibt nur, eine einzelne Zeile zu lesen.
 */
object Scanner {
    /** Gleicht Licht und Schatten aus: Das Papier wird weiß, die Schrift schwarz. */
    fun clean(g: Gray): Gray {
        val tile = max(8, max(g.w, g.h) / 24); val tw = (g.w + tile - 1) / tile; val th = (g.h + tile - 1) / tile
        val paper = FloatArray(tw * th)
        for (ty in 0 until th) for (tx in 0 until tw) {
            val n = IntArray(256); var c = 0
            for (y in ty * tile until min(g.h, (ty + 1) * tile)) for (x in tx * tile until min(g.w, (tx + 1) * tile)) { n[g[x, y]]++; c++ }
            var left = c * 15 / 100; var v = 255
            while (v > 0 && left >= n[v]) left -= n[v--]
            paper[ty * tw + tx] = v.toFloat()
        }
        // Kacheln in schwarzen Flächen sagen nichts über das Papier und übernehmen den Wert der Nachbarn.
        val usual = paper.sorted()[paper.size * 3 / 4]
        for (i in paper.indices) if (paper[i] < usual * 0.55f) paper[i] = -1f
        while (paper.any { it < 0 }) {
            val old = paper.copyOf()
            for (i in paper.indices) if (old[i] < 0) near(i, tw, th).map { old[it] }.filter { it >= 0 }.let { if (it.isNotEmpty()) paper[i] = it.average().toFloat() }
        }
        val smooth = FloatArray(paper.size) { i -> (near(i, tw, th) + i).map { paper[it] }.average().toFloat() }
        val out = Gray(g.w, g.h)
        Cut.parallel(th) { ty ->
            for (y in ty * tile until min(g.h, (ty + 1) * tile)) {
                val fy = ((y + 0.5f) / tile - 0.5f).coerceIn(0f, th - 1f); val y0 = min(fy.toInt(), max(0, th - 2)); val ay = if (th > 1) fy - y0 else 0f; val y1 = min(th - 1, y0 + 1)
                for (x in 0 until g.w) {
                    val fx = ((x + 0.5f) / tile - 0.5f).coerceIn(0f, tw - 1f); val x0 = min(fx.toInt(), max(0, tw - 2)); val ax = if (tw > 1) fx - x0 else 0f; val x1 = min(tw - 1, x0 + 1)
                    val b = (smooth[y0 * tw + x0] * (1 - ax) + smooth[y0 * tw + x1] * ax) * (1 - ay) + (smooth[y1 * tw + x0] * (1 - ax) + smooth[y1 * tw + x1] * ax) * ay
                    out[x, y] = (g[x, y] * 255 / max(1f, b)).roundToInt().coerceIn(0, 255)
                }
            }
        }
        // Blasse Schrift wird auf vollen Kontrast gestreckt.
        val n = IntArray(256); for (p in out.px) n[p.toInt() and 0xFF]++
        var left = max(1, out.px.size / 200); var ink = 0
        while (ink < 140 && left > n[ink]) left -= n[ink++]
        val white = 232
        for (i in out.px.indices) out.px[i] = (((out.px[i].toInt() and 0xFF) - ink) * 255 / (white - ink)).coerceIn(0, 255).toByte()
        return out
    }

    private fun near(i: Int, w: Int, h: Int): List<Int> {
        val x = i % w; val y = i / w
        return (-1..1).flatMap { dy -> (-1..1).mapNotNull { dx -> if ((dx != 0 || dy != 0) && x + dx in 0 until w && y + dy in 0 until h) (y + dy) * w + x + dx else null } }
    }

    // ---- Zusammenhängende Flecken ------------------------------------------------------------------

    private class Blob(val id: Int, val box: Area, val size: Int)

    private class Ink(val w: Int, val h: Int, val on: BooleanArray = BooleanArray(w * h)) {
        val ids = IntArray(w * h)
        var blobs = emptyList<Blob>()
            private set

        fun label(): Ink {
            ids.fill(0)
            val out = ArrayList<Blob>(); val todo = IntArray(w * h)
            for (s in on.indices) {
                if (!on[s] || ids[s] != 0) continue
                val id = out.size + 1
                var n = 0; var size = 0; var l = w; var r = 0; var t = h; var b = 0
                todo[n++] = s; ids[s] = id
                while (n > 0) {
                    val i = todo[--n]; val x = i % w; val y = i / w; size++
                    l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y)
                    for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) (ny * w + nx).let { if (on[it] && ids[it] == 0) { ids[it] = id; todo[n++] = it } }
                }
                out += Blob(id, Area(l, t, r - l + 1, b - t + 1), size)
            }
            blobs = out
            return this
        }

        inline fun each(a: Area, f: (Int, Int, Int) -> Unit) { for (y in max(0, a.y) until min(h, a.b)) for (x in max(0, a.x) until min(w, a.r)) f(x, y, y * w + x) }
        fun wipe(a: Area) = each(a) { _, _, i -> on[i] = false }
        fun wipe(b: Blob) = each(b.box) { _, _, i -> if (ids[i] == b.id) on[i] = false }

        fun turned(q: Int): Ink {
            val g = Gray(w, h, ByteArray(w * h) { if (on[it]) 0 else -1 }).turned(q)
            return Ink(g.w, g.h, BooleanArray(g.px.size) { g.px[it].toInt() == 0 })
        }
    }

    private fun union(list: List<Area>): Area {
        val x = list.minOf { it.x }; val y = list.minOf { it.y }
        return Area(x, y, list.maxOf { it.r } - x, list.maxOf { it.b } - y)
    }

    private fun Area.grown(n: Int) = Area(x - n, y - n, w + 2 * n, h + 2 * n)
    private fun Area.within(o: Area) = x >= o.x && y >= o.y && r <= o.r && b <= o.b

    // ---- Ablauf ------------------------------------------------------------------------------------

    /**
     * [flat]: das entzerrte Foto mit [edge] Punkten Umgebung ringsum. Sie hilft nur beim Lesen der Codes: Sitzt der Umriss knapp, fehlte
     * ihnen sonst der helle Rand, ohne den sie nicht lesbar sind. [read] liest eine Zeile schwarzer Schrift auf Weiß.
     */
    fun scan(flat: Gray, edge: Int = 0, read: (Gray) -> Read): Scanned {
        val g = clean(if (edge > 0) flat.crop(Area(edge, edge, flat.w - 2 * edge, flat.h - 2 * edge)) else flat)
        val codes = CodeReader.all(g).toMutableList()
        if (edge > 0) for (c in CodeReader.all(clean(flat))) {
            val a = c.area; val x = max(0, a.x - edge); val y = max(0, a.y - edge); val r = min(g.w, a.r - edge); val b = min(g.h, a.b - edge)
            // Was überwiegend außerhalb liegt, gehört nicht zum Etikett.
            if (r <= x || b <= y || (r - x).toLong() * (b - y) * 10 < a.w.toLong() * a.h * 6) continue
            val inside = c.copy(area = Area(x, y, r - x, b - y))
            val old = codes.filter { min(it.area.r, r) > max(it.area.x, x) && min(it.area.b, b) > max(it.area.y, y) }
            if (old.any { it.two != null || it.same(c) && it.area.w * it.area.h >= inside.area.w * inside.area.h }) continue
            codes -= old.toSet(); codes += inside
        }
        fun view(q: Int) = Page(g.turned(q), codes.map { it.copy(area = CodeReader.turn(it.area, g.w, g.h, q), rot = facing(it, q)) }, read)
        var best = view(0); var turn = 0
        // Meist stimmt die Lage schon. Sonst entscheidet, wie herum sich am meisten lesen lässt.
        if (!best.clear) for (q in listOf(2, 1, 3)) view(q).let { if (it.score > best.score * 1.2f) { best = it; turn = q } }
        return Scanned(best.g.w, best.g.h, turn, best.finish())
    }

    /** Lage eines Codes, nachdem die Seite um [q] Viertel gedreht wurde. Quadratische ohne Oberkante stehen immer aufrecht. */
    private fun facing(c: Code, q: Int) = if (c.two == Code2D.DATA_MATRIX || c.two == Code2D.AZTEC) 0 else (c.rot + q) % 4

    /** Gelesene Zeile in der Ansicht, in der sie aufrecht steht. */
    private class Row(val blobs: List<Blob>, val box: Area, val read: Read, val ink: Gray) {
        val good = read.text.count { it.isLetterOrDigit() }.let { n ->
            n > 0 && n * 2 >= read.text.count { !it.isWhitespace() } && (read.sure >= 60 || read.sure >= 45 && read.text.length >= 4) &&
                box.w > read.text.length * box.h * 0.12f && box.w < read.text.length * box.h * 3f
        }
    }

    private class Page(val g: Gray, val codes: List<Code>, val read: (Gray) -> Read) {
        private val w = g.w; private val h = g.h
        private val ink = Ink(w, h, BooleanArray(w * h) { (g.px[it].toInt() and 0xFF) < 128 })
        private val pieces = ArrayList<Piece>()
        private val captions = HashMap<Code, Pair<Area, Boolean>>()
        private val rows: List<Row>
        private val good: List<Row>
        /** Dazu die Nummern an Strichcodes: Auch sie zeigen, wie herum das Etikett steht. */
        private val known: List<Row>

        init {
            // Am Rand liegen oft noch Streifen des Untergrunds.
            val edge = max(2, max(w, h) / 120)
            ink.wipe(Area(0, 0, w, edge)); ink.wipe(Area(0, h - edge, w, edge)); ink.wipe(Area(0, 0, edge, h)); ink.wipe(Area(w - edge, 0, edge, h))
            codes.forEach(::wipe)
            ink.label()
            val strip = max(w, h) / 30
            for (b in ink.blobs) if (b.box.x <= edge && b.box.w < strip || b.box.r >= w - edge && b.box.w < strip || b.box.y <= edge && b.box.h < strip || b.box.b >= h - edge && b.box.h < strip) ink.wipe(b)
            ink.label()
            blocks(); rings()
            rules()
            ink.label()
            rows = upright(rows(ink)).map { row(g, ink, it, read) }
            val rest = caption(codes, rows) { it }
            good = rest.filter { it.good }
            known = good + (rows - rest.toSet())
        }

        private val sideways = codes.count { it.one != null && it.rot != 0 }
        val score = known.sumOf { it.read.text.length * (it.read.sure - 35) } + 100f * (codes.count { it.one != null } - sideways)
        /** Fast alles ließ sich sicher lesen, die Lage stimmt also. */
        val clear = known.isNotEmpty() && known.size * 10 >= rows.size * 6 && known.sumOf { it.read.sure * it.read.text.length } >= 72 * known.sumOf { it.read.text.length } || rows.isEmpty() && sideways == 0

        private fun wipe(c: Code) {
            val a = c.area.grown(max(2, max(w, h) / 400))
            if (c.one != null) {
                // Die langen Striche von EAN ragen zwischen die Ziffern.
                if (c.rot % 2 == 0) for (x in max(0, a.x) until min(w, a.r)) { var y = a.b; while (y < h && ink.on[y * w + x]) ink.on[y++ * w + x] = false; y = a.y - 1; while (y >= 0 && ink.on[y * w + x]) ink.on[y-- * w + x] = false }
                else for (y in max(0, a.y) until min(h, a.b)) { var x = a.r; while (x < w && ink.on[y * w + x]) ink.on[y * w + x++] = false; x = a.x - 1; while (x >= 0 && ink.on[y * w + x]) ink.on[y * w + x--] = false }
            }
            ink.wipe(a)
        }

        /** Schwarze Flächen, auch mit weißer Schrift darin. */
        private fun blocks() {
            for (b in ink.blobs) {
                val a = b.box
                if (a.w < w * 0.08f || a.h < h * 0.06f || b.size < a.w * a.h * 0.5f) continue
                val i = max(2, min(a.w, a.h) * 3 / 100)
                fun dark(x: Int, y: Int) = ink.ids[y * w + x] == b.id
                var on = 0; var all = 0
                for (x in a.x + i until a.r - i) { all += 2; if (dark(x, a.y + i)) on++; if (dark(x, a.b - 1 - i)) on++ }
                for (y in a.y + i until a.b - i) { all += 2; if (dark(a.x + i, y)) on++; if (dark(a.r - 1 - i, y)) on++ }
                val oval = b.size in (a.w * a.h * 0.6f).toInt()..(a.w * a.h * 0.82f).toInt() && corners(b) == 0
                if (on < all * 0.9f && !oval) continue
                // Was innen weiß ist und den Rand nicht berührt, ist Schrift.
                val hole = Ink(a.w, a.h, BooleanArray(a.w * a.h) { !dark(a.x + it % a.w, a.y + it / a.w) }).label()
                for (e in hole.blobs) if (e.box.x == 0 || e.box.y == 0 || e.box.r == a.w || e.box.b == a.h) hole.wipe(e)
                hole.label()
                if (oval && hole.blobs.isEmpty()) continue
                val negative = Gray(a.w, a.h, ByteArray(a.w * a.h) { (255 - g[a.x + it % a.w, a.y + it / a.w]).toByte() })
                val lines = rows(hole).map { row(negative, hole, it, read) }.filter { it.good }
                if (oval && lines.isEmpty()) continue
                // Ein Bild mit vielen weißen Stellen, aber ohne Schrift, bleibt ein Bild.
                if (lines.isEmpty() && b.size < a.w * a.h * 0.93f) continue
                pieces += Piece.Frame(a, 0f, if (!oval) "" else if (abs(a.w - a.h) < a.w / 16) "circle" else "oval", filled = true)
                for (l in lines) pieces += Piece.Words(l.box.copy(x = l.box.x + a.x, y = l.box.y + a.y), l.read.text, 0, true, l.ink)
                ink.wipe(a)
            }
            ink.label()
        }

        /** Zahl der schwarzen Ecken des Umrisses. */
        private fun corners(b: Blob): Int {
            val a = b.box; val s = max(2, min(a.w, a.h) / 50)
            return listOf(a.x to a.y, a.r - s to a.y, a.x to a.b - s, a.r - s to a.b - s).count { (x, y) -> var n = 0; ink.each(Area(x, y, s, s)) { _, _, i -> if (ink.ids[i] == b.id) n++ }; n * 3 > s * s }
        }

        /** Rahmen aus einem Stück, um etwas anderes herum: eckig, abgerundet oder rund. */
        private fun rings() {
            for (b in ink.blobs.sortedByDescending { it.box.w * it.box.h }) {
                val a = b.box
                if (a.w < w * 0.12f || a.h < h * 0.12f || b.size > a.w * a.h * 0.35f) continue
                // Ein großes O umschließt nichts.
                if (ink.blobs.none { it !== b && it.size > 20 && it.box.within(a) } && codes.none { it.area.within(a) }) continue
                val d = max(6f, min(a.w, a.h) * 0.07f); var flat = 0; var oval = 0
                val sides = IntArray(4)
                ink.each(a) { x, y, i ->
                    if (ink.ids[i] != b.id) return@each
                    val dist = listOf(x - a.x, a.r - 1 - x, y - a.y, a.b - 1 - y)
                    val side = dist.indices.minBy { dist[it] }
                    if (dist[side] <= d) { flat++; sides[side]++ }
                    val u = (x + 0.5f - a.x - a.w / 2f) / (a.w / 2f); val v = (y + 0.5f - a.y - a.h / 2f) / (a.h / 2f)
                    if (sqrt(u * u + v * v) in 0.86f..1.03f) oval++
                }
                val round = oval > b.size * 0.94f && corners(b) == 0
                if (!round && (flat < b.size * 0.93f || sides.any { it == 0 })) continue
                val around = if (round) (Math.PI * (a.w + a.h) / 2).toFloat() else 2f * (a.w + a.h)
                pieces += Piece.Frame(a, b.size / around, if (round) (if (abs(a.w - a.h) < a.w / 16) "circle" else "oval") else if (corners(b) < 2) "round" else "")
                ink.wipe(b)
            }
        }

        /** Lässt senkrechte Schrift aus: Ihre Buchstaben stehen wie einzelne Zeilen dicht übereinander. Sie wird in [finish] gedreht gelesen. */
        private fun upright(lines: List<List<Blob>>): List<List<Blob>> {
            val single = lines.map { it to union(it.map { b -> b.box }) }.filter { (l, a) -> a.w < a.h * 1.8f || l.size == 1 && a.w < a.h * 8 }.sortedBy { it.second.y }
            val group = HashMap<List<Blob>, MutableList<List<Blob>>>()
            for ((i, a) in single.withIndex()) for (b in single.drop(i + 1)) {
                val size = max(max(a.second.w, a.second.h), max(b.second.w, b.second.h))
                if (min(a.second.r, b.second.r) - max(a.second.x, b.second.x) < min(a.second.w, b.second.w) * 0.5f || b.second.y - a.second.b !in -size / 2..(size * 0.35f).toInt()) continue
                val one = group.getOrPut(a.first) { mutableListOf(a.first) }; val two = group.getOrPut(b.first) { mutableListOf(b.first) }
                if (one !== two) { one += two; for (l in two) group[l] = one }
            }
            // Gedrehte schmale Buchstaben wie r oder l sind flach; die Mehrheit ist es nicht, anders als bei untereinander stehenden Wörtern.
            return lines.filter { l -> group[l].orEmpty().let { g -> g.size < 3 || g.count { b -> union(b.map { it.box }).let { it.w < it.h * 1.8f } } * 2 < g.size } }
        }

        private class Stroke(val box: Area, val thick: Float)

        /** Lange dünne Striche in Leserichtung von [on]; leicht schräge zählen mit. */
        private fun strokes(on: BooleanArray, w: Int, h: Int, least: Int): List<Stroke> {
            class Open(var x0: Int, var x1: Int, val y0: Int, var y1: Int)
            val open = ArrayList<Open>(); val done = ArrayList<Open>()
            fun dark(x: Int, y: Int) = on[y * w + x] || y > 0 && on[(y - 1) * w + x] || y < h - 1 && on[(y + 1) * w + x]
            for (y in 0 until h) {
                var x = 0
                while (x < w) {
                    if (!dark(x, y)) { x++; continue }
                    val from = x
                    while (x < w && (dark(x, y) || x + 1 < w && dark(x + 1, y))) x++
                    if (x - from < least) continue
                    val s = open.find { min(it.x1, x) - max(it.x0, from) > min(it.x1 - it.x0, x - from) / 2 }
                    if (s == null) open += Open(from, x, y, y) else { s.x0 = min(s.x0, from); s.x1 = max(s.x1, x); s.y1 = y }
                }
                open.removeAll { o -> (o.y1 < y - 1).also { if (it) done += o } }
            }
            return (done + open).mapNotNull { o ->
                val a = Area(o.x0, max(0, o.y0), o.x1 - o.x0, o.y1 - o.y0 + 1)
                var n = 0
                for (y in a.y until a.b) for (x in a.x until a.r) if (on[y * w + x]) n++
                val thick = n / a.w.toFloat()
                if (a.w < 12 * thick || thick < 1 || a.h > 2.5f * thick + 0.015f * a.w + 4) null
                else a.h.let { high -> val trim = if (high > thick + 2) 1 else 0; Stroke(Area(a.x, a.y + trim, a.w, max(1, high - 2 * trim)), thick) }
            }
        }

        /** Viele gleich lange Striche nebeneinander sind ein Strichcode, der sich nicht lesen ließ: Er bleibt als Bild ganz. */
        private fun stripes(list: MutableList<Stroke>) {
            for (s in list.toList()) {
                if (s !in list) continue
                val level = s.box.w >= s.box.h
                fun span(a: Area) = if (level) a.x to a.r else a.y to a.b
                val (from, to) = span(s.box)
                val same = list.filter { o -> (o.box.w >= o.box.h) == level && span(o.box).let { (l, r) -> min(r, to) - max(l, from) > 0.7f * max(r - l, to - from) } }
                if (same.size < 10) continue
                val a = union(same.map { it.box })
                pieces += Piece.Picture(a, g.crop(a)); ink.wipe(a.grown(2)); list -= list.filter { it.box.within(a) }.toSet()
            }
        }

        private fun rules() {
            val flat = strokes(ink.on, w, h, max(40, (w * 0.12f).toInt())).toMutableList()
            val t = BooleanArray(w * h) { ink.on[it % h * w + it / h] }
            // Senkrechte Striche müssen länger sein, sonst hielte man die Buchstaben dünner Schriften dafür.
            val tall = strokes(t, h, w, max(40, (h * 0.45f).toInt())).map { Stroke(Area(it.box.y, it.box.x, it.box.h, it.box.w), it.thick) }.toMutableList()
            stripes(flat); stripes(tall)
            for (s in flat + tall) ink.wipe(s.box.grown(1))
            val tol = max(w, h) * 0.015f
            fun close(a: Int, b: Int, s: Stroke) = abs(a - b) < tol + 2 * s.thick
            for (top in flat.sortedByDescending { it.box.w }) for (low in flat.sortedByDescending { it.box.y }) {
                if (low.box.y <= top.box.y + h * 0.1f || top !in flat || low !in flat || !close(top.box.x, low.box.x, top) || !close(top.box.r, low.box.r, top)) continue
                fun side(x: Int) = tall.find { close(it.box.x + it.box.w / 2, x, top) && close(it.box.y, top.box.y, top) && close(it.box.b, low.box.b, top) }
                val l = side(top.box.x) ?: continue; val r = side(top.box.r) ?: continue
                pieces += Piece.Frame(union(listOf(top.box, low.box, l.box, r.box)), (top.thick + low.thick + l.thick + r.thick) / 4, "")
                flat -= listOf(top, low); tall -= listOf(l, r)
            }
            for (s in flat + tall) pieces += Piece.Rule(s.box, s.thick)
        }

        /** Ordnet die Ziffern unter oder über einem Strichcode diesem zu; liefert die übrigen Zeilen. [back] rechnet in die Lage der Seite zurück. */
        private fun caption(codes: List<Code>, rows: List<Row>, back: (Area) -> Area): List<Row> {
            val rest = rows.toMutableList()
            for (c in codes) {
                if (c.one == null || c.rot != 0) continue
                val a = c.area
                val aside = rest.filter { it.box.x > a.x - a.w * 0.15f && it.box.r < a.r + a.w * 0.15f }
                /** Zeilen auf einer Höhe, die nächste am Code zuerst. */
                fun level(near: List<Row>, up: Boolean) = (if (up) near.maxByOrNull { it.box.b } else near.minByOrNull { it.box.y })?.let { f -> near.filter { abs(it.box.y + it.box.h / 2 - f.box.y - f.box.h / 2) < max(f.box.h, it.box.h) / 2 } }.orEmpty()
                val below = level(aside.filter { r -> r.box.y > a.b - a.h * 0.25f && r.box.y < a.b + max(r.box.h * 1.5f, a.h * 0.25f) }, false)
                val above = level(aside.filter { r -> r.box.b < a.y + a.h * 0.25f && r.box.b > a.y - max(r.box.h * 1.5f, a.h * 0.25f) }, true)
                fun plain(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
                val want = plain(c.text.replace("$FNC1", "")); if (want.isEmpty()) continue
                val line = listOf(below, above).find { l -> l.isNotEmpty() && distance(want, plain(l.sortedBy { it.box.x }.joinToString("") { it.read.text })) * 3 <= want.length } ?: continue
                rest -= line.toSet()
                captions[codes.indexOf(c).let { this.codes[it] }] = back(union(line.map { it.box })) to (line === above)
            }
            return rest
        }

        private fun distance(a: String, b: String): Int {
            var row = IntArray(b.length + 1) { it }
            for (i in a.indices) { val n = IntArray(b.length + 1); n[0] = i + 1; for (j in b.indices) n[j + 1] = minOf(n[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1); row = n }
            return row[b.length]
        }

        /** Alles zusammen; was waagrecht nicht zu lesen war, wird noch senkrecht versucht, der Rest bleibt als Bild erhalten. */
        fun finish(): List<Piece> {
            for (r in rows) if (r in good || r !in good && captions.values.any { r.box.within(it.first) }) r.blobs.forEach(ink::wipe)
            for (r in good) pieces += Piece.Words(r.box, r.read.text, 0, false, r.ink)
            for (q in listOf(3, 1)) {
                if (ink.on.none { it }) break
                val t = ink.turned(q).label(); val tg = g.turned(q)
                val lines = rows(t).filter { l -> union(l.map { it.box }).let { it.w > it.h * 1.8f } }.map { row(tg, t, it, read) }
                val rest = caption(codes.map { it.copy(area = CodeReader.turn(it.area, w, h, q), rot = facing(it, q)) }, lines) { CodeReader.turn(it, t.w, t.h, -q) }
                for (r in lines) {
                    val used = r !in rest
                    if (!used && (!r.good || r.read.sure < 65 || r.read.text.length < 3)) continue
                    val a = CodeReader.turn(r.box, t.w, t.h, -q)
                    if (!used) pieces += Piece.Words(a, r.read.text, (4 - q) % 4, false, r.ink)
                    ink.wipe(a)
                }
            }
            pictures()
            for (c in codes) pieces += Piece.Symbol(captions[c]?.let { union(listOf(c.area, it.first)).let { u -> if (c.rot % 2 == 0) c.area.copy(y = min(u.y, c.area.y), h = u.h) else c.area.copy(x = min(u.x, c.area.x), w = u.w) } } ?: c.area, c, c in captions, captions[c]?.second == true)
            return pieces
        }

        private fun pictures() {
            ink.label()
            val gap = max(4, max(w, h) * 2 / 100)
            val groups = ink.blobs.filter { it.size > 12 }.map { it.box }.toMutableList()
            var changed = true
            while (changed) {
                changed = false
                loop@ for (i in groups.indices) for (j in i + 1 until groups.size) {
                    val a = groups[i].grown(gap); val b = groups[j]
                    if (min(a.r, b.r) > max(a.x, b.x) && min(a.b, b.b) > max(a.y, b.y)) { groups[i] = union(listOf(groups[i], b)); groups.removeAt(j); changed = true; break@loop }
                }
            }
            val least = min(w, h) * 0.05f
            for (a in groups.filter { min(it.w, it.h) > least }.sortedByDescending { it.w * it.h }.take(6)) {
                val part = Gray(a.w, a.h); var n = 0
                for (y in 0 until a.h) for (x in 0 until a.w) if (ink.on[(a.y + y) * w + a.x + x]) { part[x, y] = 0; n++ }
                // Einzelne Sprenkel sind Schmutz oder Schatten.
                if (n > a.w * a.h * 0.04f) pieces += Piece.Picture(a, part)
            }
        }
    }

    // ---- Zeilen ------------------------------------------------------------------------------------

    /** Fasst Flecken zu Textzeilen zusammen. */
    private fun rows(ink: Ink): List<List<Blob>> {
        val least = max(3, max(ink.w, ink.h) / 400)
        val all = ink.blobs.filter { max(it.box.w, it.box.h) >= least && it.size >= 6 }.let { l -> if (l.size > 3000) l.sortedByDescending { it.size }.take(3000) else l }
        class Line(var blobs: List<Blob>) { var box = union(blobs.map { it.box }); fun take(o: Line) { blobs = blobs + o.blobs; box = union(listOf(box, o.box)) } }
        fun merge(lines: MutableList<Line>, same: (Area, Area) -> Boolean) {
            var changed = true
            while (changed) {
                changed = false
                var i = 0
                while (i < lines.size) {
                    var j = i + 1
                    while (j < lines.size) if (same(lines[i].box, lines[j].box)) { lines[i].take(lines[j]); lines.removeAt(j); changed = true } else j++
                    i++
                }
            }
        }
        fun overlap(a: Area, b: Area) = min(a.b, b.b) - max(a.y, b.y)
        fun gap(a: Area, b: Area) = max(a.x, b.x) - min(a.r, b.r)
        val lines = all.sortedBy { it.box.x }.map { Line(listOf(it)) }.toMutableList()
        merge(lines) { a, b -> val low = min(a.h, b.h); val high = max(a.h, b.h); overlap(a, b) >= low * 0.5f && high <= 3.2f * low && gap(a, b) <= low * 1.1f }
        // Punkte, Striche und Umlautzeichen gehören zur nächsten Zeile.
        for (s in lines.sortedBy { it.box.h }) {
            val home = lines.filter { l ->
                val a = l.box; val h = a.h
                l !== s && s.box.h < h * 0.5f && s.box.w < max(h * 1.2f, a.w * 0.5f) && s.box.b > a.y - h * 0.4f && s.box.y < a.b + h * 0.25f && s.box.r > a.x - h * 0.6f && s.box.x < a.r + h * 0.6f
            }.minByOrNull { l -> max(0, max(l.box.y - s.box.b, s.box.y - l.box.b)) * 4 + max(0, gap(l.box, s.box)) } ?: continue
            home.take(s); lines -= s
        }
        merge(lines) { a, b -> val low = min(a.h, b.h); overlap(a, b) >= low * 0.6f && max(a.h, b.h) <= 1.9f * low && gap(a, b) <= low * 1.2f }
        return lines.filter { it.box.h >= 7 && it.box.w >= 3 && it.box.h < ink.h * 0.95f }.sortedWith(compareBy({ it.box.y }, { it.box.x })).map { it.blobs }
    }

    /** Schneidet eine Zeile frei und liest sie. */
    private fun row(g: Gray, ink: Ink, blobs: List<Blob>, read: (Gray) -> Read): Row {
        val a = union(blobs.map { it.box })
        val mine = BooleanArray(ink.blobs.size + 1); for (b in blobs) mine[b.id] = true
        val pad = max(4, a.h * 2 / 5)
        val part = Gray(a.w + 2 * pad, a.h + 2 * pad)
        for (y in -2 until a.h + 2) for (x in -2 until a.w + 2) {
            val px = a.x + x; val py = a.y + y
            if (px !in 0 until g.w || py !in 0 until g.h) continue
            // Die weichen Kanten der Schrift helfen beim Lesen, fremde Flecken stören.
            var own = false
            for (j in max(0, py - 1)..min(ink.h - 1, py + 1)) for (i in max(0, px - 1)..min(ink.w - 1, px + 1)) if (mine[ink.ids[j * ink.w + i]] && ink.ids[j * ink.w + i] != 0) own = true
            if (own) part[pad + x, pad + y] = g[px, py]
        }
        val k = if (a.h > 56) 48f / a.h else 1f
        val small = if (k < 1) part.scaled(max(1, (part.w * k).roundToInt()), max(1, (part.h * k).roundToInt())) else part
        val r = read(small)
        return Row(blobs, a, Read(r.text.trim().replace(Regex("\\s+"), " "), r.sure), part.crop(Area(pad, pad, a.w, a.h)))
    }
}
