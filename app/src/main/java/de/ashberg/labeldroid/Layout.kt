package de.ashberg.labeldroid

import kotlin.math.abs
import kotlin.math.ceil

/** Hilfslinie: vertikal = konstantes x, sonst konstantes y. */
data class Guide(val vertical: Boolean, val pos: Float)

data class Snap(val dx: Float, val dy: Float, val guides: List<Guide>)

enum class AlignTo { LEFT, H_CENTER, RIGHT, TOP, V_CENTER, BOTTOM }

/** Einrasten an Etikettkanten, Rand, Mitte und anderen Elementen. Ohne Android-Abhängigkeiten. */
object Layout {
    /** Abstand, der beim Nebeneinander- oder Untereinandersetzen angeboten wird (1 mm). */
    const val GAP = 8f

    private class Target(val pos: Float, val start: Boolean = false, val center: Boolean = false, val end: Boolean = false)

    private fun targets(length: Float, margin: Float, others: List<Pair<Float, Float>>) = buildList {
        add(Target(length / 2, center = true))
        add(Target(margin, start = true))
        add(Target(length - margin, end = true))
        add(Target(0f, start = true))
        add(Target(length, end = true))
        for ((s, e) in others) {
            add(Target((s + e) / 2, center = true))
            add(Target(s, start = true, end = true))
            add(Target(e, start = true, end = true))
            add(Target(e + GAP, start = true))
            add(Target(s - GAP, end = true))
        }
    }

    private fun deltas(t: Target, start: Float, size: Float) = buildList {
        if (t.center) add(t.pos - (start + size / 2))
        if (t.start) add(t.pos - start)
        if (t.end) add(t.pos - (start + size))
    }

    /** Liefert Verschiebung und alle Linien, die danach exakt getroffen werden. */
    private fun axis(start: Float, size: Float, ts: List<Target>, threshold: Float): Pair<Float, List<Float>> {
        val best = ts.flatMap { deltas(it, start, size) }.filter { abs(it) <= threshold }
            .minByOrNull { abs(it) } ?: return 0f to emptyList()
        val hit = ts.filter { t -> deltas(t, start + best, size).any { abs(it) < 0.01f } }
        return best to hit.map { it.pos }.distinct()
    }

    fun snapMove(m: Box, others: List<Box>, w: Float, h: Float, marginX: Float, marginY: Float, threshold: Float): Snap {
        val (dx, gx) = axis(m.x, m.w, targets(w, marginX, others.map { it.x to it.r }), threshold)
        val (dy, gy) = axis(m.y, m.h, targets(h, marginY, others.map { it.y to it.b }), threshold)
        return Snap(dx, dy, gx.map { Guide(true, it) } + gy.map { Guide(false, it) })
    }

    /** Rastet nur die rechte/untere Kante ein (Größe ändern). */
    fun snapResize(m: Box, others: List<Box>, w: Float, h: Float, marginX: Float, marginY: Float, threshold: Float): Snap {
        fun edge(pos: Float, ts: List<Target>) = ts.filter { it.end }.map { it.pos }
            .filter { abs(it - pos) <= threshold }.minByOrNull { abs(it - pos) }
        val x = edge(m.r, targets(w, marginX, others.map { it.x to it.r }))
        val y = edge(m.b, targets(h, marginY, others.map { it.y to it.b }))
        return Snap(
            (x ?: m.r) - m.r, (y ?: m.b) - m.b,
            listOfNotNull(x?.let { Guide(true, it) }, y?.let { Guide(false, it) }),
        )
    }

    /** Linien, an denen [m] schon genau liegt: Kanten und Mitte zu Etikett, Rand und anderen Elementen. */
    fun touching(m: Box, others: List<Box>, w: Float, h: Float, marginX: Float, marginY: Float): List<Guide> {
        // Halb offenes Fenster, damit eine Linie beim Verschieben um ganze Punkte nur in einer Stellung erscheint.
        fun on(p: Float, t: Float) = p - t > -0.499f && p - t <= 0.501f
        fun lines(vertical: Boolean, edges: List<Float>, center: Float, len: Float, margin: Float, spans: List<Pair<Float, Float>>): List<Guide> {
            val ends = listOf(0f, margin, len - margin, len) + spans.flatMap { listOf(it.first, it.second) }
            val centers = listOf(len / 2) + spans.map { (it.first + it.second) / 2 }
            return (ends.filter { t -> edges.any { on(it, t) } } + centers.filter { on(center, it) }).distinct().map { Guide(vertical, it) }
        }
        return lines(true, listOf(m.x, m.r), m.cx, w, marginX, others.map { it.x to it.r }) +
            lines(false, listOf(m.y, m.b), m.cy, h, marginY, others.map { it.y to it.b })
    }

    /**
     * Neue Startposition, wenn sich Element- oder Etikettgröße ändert. Was mittig, am Anfang oder
     * am Ende saß, bleibt dort; sonst entscheidet [fallback] (0 = Anfang fest, 0.5 = Mitte, 1 = Ende).
     */
    fun reanchor(
        start: Float, size: Float, newSize: Float, len: Float, newLen: Float, margin: Float, fallback: Float,
    ): Float {
        fun near(a: Float, b: Float) = abs(a - b) <= 1f
        val endGap = len - (start + size)
        return when {
            near(start + size / 2, len / 2) -> (newLen - newSize) / 2
            near(start, 0f) || near(start, margin) -> start
            near(endGap, 0f) || near(endGap, margin) -> newLen - endGap - newSize
            else -> start + (size - newSize) * fallback
        }
    }

    /** Anteil des freien Platzes vor dem Text in x- bzw. y-Richtung; nach halber Drehung liegt der Textanfang hinten. */
    private fun lead(e: Element) = (e.align.ordinal / 2f).let { if (e.rot < 2) it else 1 - it }

    /** Platz, der einem eingepassten Text zusteht: quer mittig, längs je nach Ausrichtung. */
    fun textBox(e: Element): Box {
        val odd = e.rot % 2 != 0
        val w = maxOf(e.w, if (odd) e.maxH else e.maxW)
        val h = maxOf(e.h, if (odd) e.maxW else e.maxH)
        return Box(e.x - (w - e.w) * (if (odd) 0.5f else lead(e)), e.y - (h - e.h) * (if (odd) lead(e) else 0.5f), w, h)
    }

    /** Setzt einen Text nach seiner Ausrichtung in [b]; Gegenstück zu [textBox]. */
    fun placeText(e: Element, b: Box): Element {
        val odd = e.rot % 2 != 0
        return e.copy(x = b.x + (b.w - e.w) * (if (odd) 0.5f else lead(e)), y = b.y + (b.h - e.h) * (if (odd) lead(e) else 0.5f))
    }

    /** Dreht einen Abstand um [deg] Grad im Uhrzeigersinn. */
    fun turn(x: Float, y: Float, deg: Float): Pair<Float, Float> {
        val a = Math.toRadians(deg.toDouble())
        val c = kotlin.math.cos(a).toFloat()
        val s = kotlin.math.sin(a).toFloat()
        return x * c - y * s to x * s + y * c
    }

    /** Verschiebt [n] so, dass der Punkt ([u], [v]) des ungedrehten Inhalts (0 = links/oben, 1 = rechts/unten) dort liegt wie bei [old]. */
    fun pin(old: Element, n: Element, u: Float, v: Float): Element {
        val (fx, fy) = when (old.rot) { 0 -> u to v; 1 -> 1 - v to u; 2 -> 1 - u to 1 - v; else -> v to 1 - u }
        return pinFrame(old, n, fx, fy)
    }

    /** Wie [pin], der Punkt zählt aber in der Box nach der Vierteldrehung. */
    fun pinFrame(old: Element, n: Element, fx: Float, fy: Float): Element {
        val a = turn((fx - 0.5f) * old.w, (fy - 0.5f) * old.h, old.tilt)
        val b = turn((fx - 0.5f) * n.w, (fy - 0.5f) * n.h, n.tilt)
        return n.copy(x = old.frame.cx + a.first - b.first - n.w / 2, y = old.frame.cy + a.second - b.second - n.h / 2)
    }

    /** Dreht ein Element um seine Mitte auf [deg] Grad. */
    fun rotated(e: Element, deg: Float): Element {
        val quarter = kotlin.math.floor(deg / 90 + 0.5f).toInt()
        val rot = Math.floorMod(quarter, 4)
        val n = if ((rot - e.rot) % 2 == 0) e else e.copy(x = e.frame.cx - e.h / 2, y = e.frame.cy - e.w / 2, w = e.h, h = e.w)
        return n.copy(rot = rot, tilt = deg - quarter * 90)
    }

    /** Lage von [n], das durch eine Änderung aus [old] entstanden ist und eine andere Größe haben kann. */
    fun refit(old: Element, n: Element, d: Doc): Element {
        if (n.boxed && old.boxed) return n
        if (n.tilt != 0f) return if (n.kind == Kind.TEXT) pin(old, n, n.align.ordinal / 2f, 0.5f) else pinFrame(old, n, 0.5f, 0.5f)
        if (n.kind == Kind.TEXT && old.maxH > 0) return placeText(n, textBox(old))
        // Ausdrücklich links- oder rechtsbündige Texte behalten ihre Kante, auch wenn sie zufällig mittig liegen.
        if (n.kind == Kind.TEXT && n.align != HAlign.CENTER) return placeText(n, old.box)
        val fallback = if (n.kind == Kind.TEXT && n.rot == 0 || n.kind == Kind.QR) 0.5f else 0f
        val moved = n.copy(
            x = reanchor(old.x, old.w, n.w, d.w.toFloat(), d.w.toFloat(), d.marginX.toFloat(), fallback),
            y = reanchor(old.y, old.h, n.h, d.h.toFloat(), d.h.toFloat(), d.marginY.toFloat(), if (n.kind == Kind.QR) 0.5f else 0f),
        )
        return if (n.kind == Kind.QR) inside(moved, d) else moved
    }

    /** Schiebt ein Element quer zum Band auf die Druckfläche, sofern es hineinpasst; ein angeschnittener QR-Code ist nicht lesbar. */
    fun inside(e: Element, d: Doc): Element =
        if (d.round && e.kind == Kind.QR) (0..20).map { k -> e.copy(x = e.x + (d.w / 2f - e.box.cx) * k / 20, y = e.y + (d.h / 2f - e.box.cy) * k / 20) }.let { l -> l.find { inOval(it.box, d) } ?: l.last() }
        else if (e.tilt != 0f) e
        else if (d.upright) { if (e.w > d.w) e else e.copy(x = e.x.coerceIn(0f, d.w - e.w)) }
        else if (e.h > d.h) e else e.copy(y = e.y.coerceIn(0f, d.h - e.h))

    fun align(b: Box, to: AlignTo, ref: Box): Box = when (to) {
        AlignTo.LEFT -> b.copy(x = ref.x)
        AlignTo.H_CENTER -> b.copy(x = ref.cx - b.w / 2)
        AlignTo.RIGHT -> b.copy(x = ref.r - b.w)
        AlignTo.TOP -> b.copy(y = ref.y)
        AlignTo.V_CENTER -> b.copy(y = ref.cy - b.h / 2)
        AlignTo.BOTTOM -> b.copy(y = ref.b - b.h)
    }

    /** Gleiche Abstände; das erste und letzte Intervall bleiben stehen. Eingabe: (Start, Größe). */
    fun distribute(items: List<Pair<Float, Float>>): List<Float> {
        if (items.size < 3) return items.map { it.first }
        val order = items.indices.sortedBy { items[it].first + items[it].second / 2 }
        val first = items[order.first()].first
        val end = items[order.last()].let { it.first + it.second }
        val gap = (end - first - items.sumOf { it.second.toDouble() }.toFloat()) / (items.size - 1)
        val out = FloatArray(items.size)
        var pos = first
        for (i in order) { out[i] = pos; pos += items[i].second + gap }
        return out.toList()
    }

    /** Platz für ein neues Element: Mitte, sonst rechts oder links neben dem Vorhandenen, notfalls Mitte. */
    fun freeStart(size: Float, taken: List<Pair<Float, Float>>, length: Float, margin: Float): Float {
        val center = (length - size) / 2
        if (taken.none { (s, e) -> center < e && center + size > s }) return center
        val right = taken.maxOf { it.second } + GAP
        val left = taken.minOf { it.first } - GAP - size
        return if (right + size <= length - margin) right else if (left >= margin) left else center
    }

    val LENGTHS = 10..200
    /** Durchmesser runder Etiketten. */
    val ROUND = 20..100
    /** Bandbreiten für 12-mm-Köpfe. */
    val NARROW = 6..16
    val TAPES = 6..104
    /** Bandbreiten, die in Drucker mit 48-mm-Kopf passen. */
    val WIDE = 15..50
    /** Dasselbe für den 72-mm-Kopf des M220. */
    val BROAD = 15..80
    /** Dasselbe für Versanddrucker. */
    val SHIP = 25..104

    /** Ob ein Punkt der Druckfläche auf dem runden Etikett liegt. */
    fun inOval(x: Float, y: Float, d: Doc): Boolean {
        val a = (x - d.w / 2f) / (d.paperW / 2f)
        val b = (y - d.h / 2f) / (d.paperH / 2f)
        return a * a + b * b <= 1f
    }

    fun inOval(b: Box, d: Doc) = listOf(b.x, b.r).all { x -> listOf(b.y, b.b).all { y -> inOval(x, y, d) } }

    /** Maße (Länge, Breite) eines Rechtecks in der Rundung, das in Leserichtung breiter ist als hoch. */
    fun innerSize(lengthMm: Int, tapeMm: Int, upright: Boolean): Pair<Int, Int> {
        val t = Math.round(tapeMm * if (upright) 0.8f else 0.58f).coerceAtLeast(if (isWide(tapeMm)) NARROW.last + 1 else NARROW.first)
        val rest = 1 - (t.toFloat() / tapeMm).let { it * it }
        return (lengthMm * kotlin.math.sqrt(rest.coerceAtLeast(0f)) * 0.97f).toInt().coerceIn(LENGTHS) to t
    }

    /** Setzt den Inhalt eines kleineren, eckigen Etiketts in die Mitte eines runden. */
    fun onOval(d: Doc, lengthMm: Int, tapeMm: Int): Doc {
        val n = d.copy(lengthMm = lengthMm, tapeMm = tapeMm, round = true)
        return n.copy(elements = d.elements.map { it.copy(x = it.x + (n.w - d.w) / 2f, y = it.y + (n.h - d.h) / 2f) })
    }

    /** Kürzt oder verlängert Endlosband auf den Inhalt. Rahmen, Flächen und Linien über die ganze Länge wachsen mit. */
    fun fitLength(d: Doc): Doc {
        // Der Anfang des Bands liegt auf dem Kopf hinten.
        if (d.flipped) return fitLength(d.overhead(false)).overhead(true)
        if (!d.endless || !d.autoLength) return d
        val up = d.upright
        val old = if (up) d.h else d.w
        fun start(b: Box) = if (up) b.y else b.x
        fun size(b: Box) = if (up) b.h else b.w
        val (spans, content) = d.elements.partition {
            (it.kind == Kind.RECT && !Decor.shaped(it.style) || it.kind == Kind.LINE) && it.tilt == 0f && start(it.box) <= 24 && old - start(it.box) - size(it.box) <= 24 && size(it.box) >= 0.5f * old
        }
        if (content.isEmpty()) return d
        val b = bounds(content.map { it.box })
        val pad = (if (up) d.marginY else d.marginX) + if (spans.any { it.kind == Kind.RECT && !it.filled }) 16 else 0
        val n = d.copy(lengthMm = ceil((size(b) + 2 * pad) / DOTS_PER_MM - 0.01f).toInt().coerceIn(LENGTHS))
        val new = if (up) n.h else n.w
        val move = (new - size(b)) / 2 - start(b)
        return n.copy(elements = d.elements.map {
            if (up) { if (it in spans) it.copy(h = it.h + new - old) else it.copy(y = it.y + move) }
            else if (it in spans) it.copy(w = it.w + new - old) else it.copy(x = it.x + move)
        })
    }

    fun bounds(boxes: List<Box>): Box {
        val x = boxes.minOf { it.x }
        val y = boxes.minOf { it.y }
        return Box(x, y, boxes.maxOf { it.r } - x, boxes.maxOf { it.b } - y)
    }
}
