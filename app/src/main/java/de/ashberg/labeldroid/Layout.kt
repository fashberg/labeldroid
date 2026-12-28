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
    val TAPES = 6..16

    /** Kürzt oder verlängert Endlosband auf den Inhalt. Rahmen, Flächen und Linien über die ganze Länge wachsen mit. */
    fun fitLength(d: Doc): Doc {
        if (!d.endless || !d.autoLength) return d
        val (spans, content) = d.elements.partition {
            (it.kind == Kind.RECT || it.kind == Kind.LINE) && it.x <= 24 && d.w - it.box.r <= 24 && it.w >= 0.5f * d.w
        }
        if (content.isEmpty()) return d
        val b = bounds(content.map { it.box })
        val pad = d.marginX + if (spans.any { it.kind == Kind.RECT && !it.filled }) 16 else 0
        val n = d.copy(lengthMm = ceil((b.w + 2 * pad) / DOTS_PER_MM - 0.01f).toInt().coerceIn(LENGTHS))
        val dx = (n.w - b.w) / 2 - b.x
        return n.copy(elements = d.elements.map { if (it in spans) it.copy(w = it.w + n.w - d.w) else it.copy(x = it.x + dx) })
    }

    fun bounds(boxes: List<Box>): Box {
        val x = boxes.minOf { it.x }
        val y = boxes.minOf { it.y }
        return Box(x, y, boxes.maxOf { it.r } - x, boxes.maxOf { it.b } - y)
    }
}
