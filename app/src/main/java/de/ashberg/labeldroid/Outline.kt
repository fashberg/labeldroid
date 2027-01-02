package de.ashberg.labeldroid

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Punkt in Anteilen des Bildes. */
data class Spot(val x: Float, val y: Float)

/**
 * Umriss eines Etiketts auf einem Foto: vier Ecken im Uhrzeigersinn ab links oben. Bei [round] ist das Etikett die Rundung, die das
 * (perspektivisch verzerrte) Viereck in den Mitten der Seiten berührt.
 */
data class Outline(val corners: List<Spot>, val round: Boolean) {
    /** Breite durch Höhe des Etiketts auf einem Bild mit [w] × [h] Punkten, aus den gemittelten Seitenlängen. */
    fun ratio(w: Int, h: Int): Float {
        fun side(a: Int, b: Int) = hypot((corners[a].x - corners[b].x) * w, (corners[a].y - corners[b].y) * h)
        return (side(0, 1) + side(3, 2)) / max(1f, side(0, 3) + side(1, 2))
    }

    /** Längste Seite in Bildpunkten. */
    fun size(w: Int, h: Int) = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 0).maxOf { (a, b) -> hypot((corners[a].x - corners[b].x) * w, (corners[a].y - corners[b].y) * h) }

    /** Dasselbe Etikett, um [quarters] Viertel im Uhrzeigersinn gedreht gelesen. */
    fun turned(quarters: Int) = copy(corners = List(4) { corners[(it - quarters).mod(4)] })

    /** Ob die Ecken ein Viereck ohne Überschneidung und einspringende Ecke bilden. */
    val valid get() = (0..3).all { i ->
        val a = corners[i]; val b = corners[(i + 1) % 4]; val c = corners[(i + 2) % 4]
        (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 1e-4f
    }

    companion object {
        /** Aufrechtes Rechteck in der Bildmitte, wenn nichts erkannt wurde. */
        val MIDDLE = Outline(listOf(Spot(0.12f, 0.25f), Spot(0.88f, 0.25f), Spot(0.88f, 0.75f), Spot(0.12f, 0.75f)), false)
    }
}

/** Perspektivische Abbildung des Einheitsquadrats auf ein Viereck. */
class Warp(q: List<Spot>) {
    private val a: Float; private val b: Float; private val c = q[0].x
    private val d: Float; private val e: Float; private val f = q[0].y
    private val g: Float; private val h: Float

    init {
        val dx1 = q[1].x - q[2].x; val dx2 = q[3].x - q[2].x; val sx = q[0].x - q[1].x + q[2].x - q[3].x
        val dy1 = q[1].y - q[2].y; val dy2 = q[3].y - q[2].y; val sy = q[0].y - q[1].y + q[2].y - q[3].y
        val det = (dx1 * dy2 - dx2 * dy1).let { if (abs(it) < 1e-9f) 1e-9f else it }
        g = (sx * dy2 - dx2 * sy) / det; h = (dx1 * sy - sx * dy1) / det
        a = q[1].x - q[0].x + g * q[1].x; b = q[3].x - q[0].x + h * q[3].x
        d = q[1].y - q[0].y + g * q[1].y; e = q[3].y - q[0].y + h * q[3].y
    }

    fun at(u: Float, v: Float): Spot { val n = g * u + h * v + 1; return Spot((a * u + b * v + c) / n, (d * u + e * v + f) / n) }
}

/** Sucht ein Etikett auf einem Foto und entzerrt es. Reines Kotlin ohne Bildbibliothek. */
object Finder {
    /** Längere Seite des Bildes, auf dem gesucht wird; mehr kostet nur Zeit. */
    const val EDGE = 320

    private class Mask(val w: Int, val h: Int, val on: BooleanArray)
    private class P(val x: Float, val y: Float)
    private class Hit(val outline: Outline, val score: Float)

    /** Das auffälligste Etikett oder null. Gesucht wird nach hellen und dunklen Flächen und nach geschlossenen Kanten. */
    /** null, wenn kein Etikett zu sehen ist. Das ganze Bild gilt nicht als Fund, es wäre meist nur der Hintergrund. */
    fun find(photo: Gray): Outline? {
        val k = EDGE / max(photo.w, photo.h).toFloat()
        val g = if (k < 1) photo.scaled(max(8, (photo.w * k).roundToInt()), max(8, (photo.h * k).roundToInt())) else photo
        if (min(g.w, g.h) < 24) return null
        val t = otsu(g)
        val masks = listOf(t, t + (255 - t) * 2 / 5, t * 3 / 5).flatMap { level -> listOf(Mask(g.w, g.h, BooleanArray(g.px.size) { (g.px[it].toInt() and 0xFF) >= level }), Mask(g.w, g.h, BooleanArray(g.px.size) { (g.px[it].toInt() and 0xFF) < level })) } +
            listOf(2f, 4f).map { closed(g, it) }
        fun full(o: Outline) = !o.round && o.corners.all { min(it.x, 1 - it.x) < 0.03f && min(it.y, 1 - it.y) < 0.03f }
        return masks.flatMap(::shapes).filter { !full(it.outline) }.maxByOrNull { it.score }?.outline
    }

    fun otsu(g: Gray): Int {
        val n = IntArray(256); for (p in g.px) n[p.toInt() and 0xFF]++
        val all = (0..255).sumOf { it.toDouble() * n[it] }
        var below = 0.0; var count = 0L; var best = -1.0; var at = 128
        for (i in 0..254) {
            count += n[i]; below += i.toDouble() * n[i]
            if (count == 0L || count == g.px.size.toLong()) continue
            val a = below / count; val b = (all - below) / (g.px.size - count)
            val v = (a - b) * (a - b) * count * (g.px.size - count)
            if (v > best) { best = v; at = i + 1 }
        }
        return at
    }

    /** Alles, was von einer Kante ganz umschlossen ist: findet auch weiße Etiketten auf weißem Grund, solange sie einen Schatten werfen. */
    private fun closed(g: Gray, factor: Float): Mask {
        val w = g.w; val h = g.h
        val edge = IntArray(w * h); var sum = 0L
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val dx = g[x + 1, y - 1] + 2 * g[x + 1, y] + g[x + 1, y + 1] - g[x - 1, y - 1] - 2 * g[x - 1, y] - g[x - 1, y + 1]
            val dy = g[x - 1, y + 1] + 2 * g[x, y + 1] + g[x + 1, y + 1] - g[x - 1, y - 1] - 2 * g[x, y - 1] - g[x + 1, y - 1]
            edge[y * w + x] = abs(dx) + abs(dy); sum += edge[y * w + x]
        }
        val limit = max(24f, sum.toFloat() / (w * h) * factor)
        val wall = BooleanArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) if (edge[y * w + x] > limit) for (j in -1..1) for (i in -1..1) wall[(y + j) * w + x + i] = true
        val out = BooleanArray(w * h); val todo = IntArray(w * h); var n = 0
        fun visit(x: Int, y: Int) { if (x in 0 until w && y in 0 until h) (y * w + x).let { if (!out[it] && !wall[it]) { out[it] = true; todo[n++] = it } } }
        for (x in 0 until w) { visit(x, 0); visit(x, h - 1) }
        for (y in 0 until h) { visit(0, y); visit(w - 1, y) }
        while (n > 0) { val i = todo[--n]; val x = i % w; val y = i / w; visit(x - 1, y); visit(x + 1, y); visit(x, y - 1); visit(x, y + 1) }
        // Die Kante selbst ist etwa vier Punkte breit; innen bleibt davon die Hälfte weg, das trennt auch angrenzende Striche ab.
        var inside = BooleanArray(w * h) { !out[it] }
        repeat(2) {
            val old = inside
            inside = BooleanArray(w * h) { i -> val x = i % w; val y = i / w; old[i] && x > 0 && y > 0 && x < w - 1 && y < h - 1 && old[i - 1] && old[i + 1] && old[i - w] && old[i + w] }
        }
        return Mask(w, h, inside)
    }

    private fun shapes(m: Mask): List<Hit> {
        val w = m.w; val h = m.h
        val seen = BooleanArray(w * h); val todo = IntArray(w * h)
        val out = ArrayList<Hit>()
        for (start in m.on.indices) {
            if (!m.on[start] || seen[start]) continue
            val left = IntArray(h) { w }; val right = IntArray(h) { -1 }
            var n = 0; var size = 0; var border = 0
            todo[n++] = start; seen[start] = true
            while (n > 0) {
                val i = todo[--n]; val x = i % w; val y = i / w; size++
                if (x < left[y]) left[y] = x
                if (x > right[y]) right[y] = x
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) border++
                if (x > 0 && m.on[i - 1] && !seen[i - 1]) { seen[i - 1] = true; todo[n++] = i - 1 }
                if (x < w - 1 && m.on[i + 1] && !seen[i + 1]) { seen[i + 1] = true; todo[n++] = i + 1 }
                if (y > 0 && m.on[i - w] && !seen[i - w]) { seen[i - w] = true; todo[n++] = i - w }
                if (y < h - 1 && m.on[i + w] && !seen[i + w]) { seen[i + w] = true; todo[n++] = i + w }
            }
            if (size < w * h * 0.03f || size > w * h * 0.95f) continue
            fit(left, right, w, h, size, border)?.let { out += it }
        }
        return out
    }

    private fun cross(o: P, a: P, b: P) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    private fun area(p: List<P>) = abs(p.indices.sumOf { i -> val a = p[i]; val b = p[(i + 1) % p.size]; (a.x * b.y - a.y * b.x).toDouble() }.toFloat()) / 2

    private fun meet(a: P, b: P, c: P, d: P): P? {
        val n = (b.x - a.x) * (d.y - c.y) - (b.y - a.y) * (d.x - c.x)
        if (abs(n) < 1e-4f) return null
        val t = ((c.x - a.x) * (d.y - c.y) - (c.y - a.y) * (d.x - c.x)) / n
        return P(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))
    }

    /** Konvexe Hülle im Uhrzeigersinn (y zeigt nach unten). */
    private fun hull(points: List<P>): List<P> {
        val s = points.sortedWith(compareBy({ it.x }, { it.y }))
        fun half(l: List<P>) = ArrayList<P>().apply { for (p in l) { while (size > 1 && cross(this[size - 2], this[size - 1], p) <= 0) removeAt(size - 1); add(p) }; removeAt(size - 1) }
        return half(s) + half(s.asReversed())
    }

    /** Kleinstes Viereck um die Hülle: Nacheinander fällt die Kante weg, deren Nachbarn sich am nächsten dahinter treffen. */
    private fun square(hull: List<P>): List<P>? {
        val p = hull.toMutableList()
        while (p.size > 4) {
            var best = Float.MAX_VALUE; var at = -1; var tip: P? = null
            for (i in p.indices) {
                val a = p[(i - 1).mod(p.size)]; val b = p[i]; val c = p[(i + 1) % p.size]; val d = p[(i + 2) % p.size]
                val x = meet(a, b, c, d) ?: continue
                // Der Schnittpunkt muss außen liegen.
                if ((x.x - b.x) * (b.x - a.x) + (x.y - b.y) * (b.y - a.y) < 0 || (x.x - c.x) * (c.x - d.x) + (x.y - c.y) * (c.y - d.y) < 0) continue
                val s = abs(cross(b, x, c)) / 2
                if (s < best) { best = s; at = i; tip = x }
            }
            if (tip == null) return null
            val next = (at + 1) % p.size
            p[at] = tip; p.removeAt(next)
        }
        return p.takeIf { it.size == 4 }
    }

    /** Legt die Seiten durch die Randpunkte; die Ecken sind oft abgerundet und zählen nicht mit. */
    private fun refine(q: List<P>, rim: List<P>): List<P> {
        val sides = q.indices.map { i ->
            val a = q[i]; val b = q[(i + 1) % 4]; val len = hypot(b.x - a.x, b.y - a.y)
            val near = rim.filter { p ->
                val t = ((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)) / (len * len)
                t in 0.15f..0.85f && abs(cross(a, b, p)) / len < 2.5f
            }
            if (near.size < 8) return@map a to b
            val cx = near.map { it.x }.average().toFloat(); val cy = near.map { it.y }.average().toFloat()
            val xx = near.sumOf { ((it.x - cx) * (it.x - cx)).toDouble() }; val yy = near.sumOf { ((it.y - cy) * (it.y - cy)).toDouble() }; val xy = near.sumOf { ((it.x - cx) * (it.y - cy)).toDouble() }
            val angle = 0.5 * kotlin.math.atan2(2 * xy, xx - yy)
            P(cx, cy) to P(cx + 100 * kotlin.math.cos(angle).toFloat(), cy + 100 * kotlin.math.sin(angle).toFloat())
        }
        val out = sides.indices.map { i -> val (a, b) = sides[(i - 1).mod(4)]; val (c, d) = sides[i]; meet(a, b, c, d) ?: return q }
        return if (out.indices.all { hypot(out[it].x - q[it].x, out[it].y - q[it].y) < 8 }) out else q
    }

    private fun fit(left: IntArray, right: IntArray, w: Int, h: Int, size: Int, border: Int): Hit? {
        val rows = left.indices.filter { right[it] >= 0 }
        val rim = rows.flatMap { y -> listOf(P(left[y].toFloat(), y + 0.5f), P(right[y] + 1f, y + 0.5f)) }
        val corners = rows.flatMap { y -> listOf(P(left[y].toFloat(), y.toFloat()), P(left[y].toFloat(), y + 1f), P(right[y] + 1f, y.toFloat()), P(right[y] + 1f, y + 1f)) }
        val hull = hull(corners)
        if (hull.size < 4) return null
        val full = area(hull)
        val solid = size / full
        if (solid < 0.55f) return null
        val quad = square(hull) ?: return null
        val quadFit = full / max(1f, area(quad))

        // Ellipse mit denselben Trägheitsmomenten wie die Hülle.
        var n = 0.0; var mx = 0.0; var my = 0.0; var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (y in rows) for (x in left[y]..right[y]) { n++; mx += x; my += y; xx += x.toDouble() * x; yy += y.toDouble() * y; xy += x.toDouble() * y }
        mx /= n; my /= n; xx = xx / n - mx * mx; yy = yy / n - my * my; xy = xy / n - mx * my
        val det = xx * yy - xy * xy
        if (det <= 0) return null
        var both = 0
        for (y in rows) for (x in left[y]..right[y]) { val dx = x - mx; val dy = y - my; if ((yy * dx * dx - 2 * xy * dx * dy + xx * dy * dy) / det <= 4) both++ }
        val oval = Math.PI * 4 * sqrt(det)
        val ovalFit = (both / (n + oval - both)).toFloat()
        val round = ovalFit > 0.95f && quadFit < 0.9f

        val shape = if (round) {
            // Wurzel der Kovarianz: bildet den Einheitskreis ohne zusätzliche Drehung auf die Ellipse ab.
            val s = sqrt(det); val t = sqrt(xx + yy + 2 * s)
            val a = (2 * (xx + s) / t).toFloat(); val b = (2 * xy / t).toFloat(); val c = (2 * (yy + s) / t).toFloat()
            listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (i, j) -> P(mx.toFloat() + 0.5f + a * i + b * j, my.toFloat() + 0.5f + b * i + c * j) }
        } else {
            val cols = (0 until w).mapNotNull { x -> val at = rows.filter { x in left[it]..right[it] }; if (at.isEmpty()) null else listOf(P(x + 0.5f, at.first().toFloat()), P(x + 0.5f, at.last() + 1f)) }.flatten()
            refine(quad, rim + cols).let { q -> val first = q.indices.minBy { q[it].x / w + q[it].y / h }; List(4) { q[(first + it) % 4] } }
        }
        val o = Outline(shape.map { Spot(it.x / w, it.y / h) }, round)
        if (!o.valid || o.corners.any { it.x !in -0.1f..1.1f || it.y !in -0.1f..1.1f }) return null
        val ratio = o.ratio(w, h)
        if (ratio !in 0.08f..12f) return null
        val good = if (round) ovalFit else quadFit
        if (good < 0.82f) return null
        val mid = hypot((mx / w - 0.5).toFloat(), (my / h - 0.5).toFloat())
        val cut = border / (2f * (w + h))
        return Hit(o, good * good * good * sqrt(solid) * sqrt(full / (w * h)) * (1 - min(0.7f, mid)) * if (cut > 0.01f) 0.3f else 1f)
    }

    /** Das entzerrte Etikett mit [w] × [h] Punkten; außerhalb des Fotos und einer Rundung ist es weiß. Ringsum kommen [edge] Punkte der Umgebung dazu. */
    fun flatten(photo: Gray, o: Outline, w: Int, h: Int, edge: Int = 0): Gray {
        val warp = Warp(o.corners); val out = Gray(w + 2 * edge, h + 2 * edge)
        Cut.parallel((out.h + 31) / 32) { part ->
            for (y in part * 32 until min(out.h, part * 32 + 32)) for (x in 0 until out.w) {
                val u = (x - edge + 0.5f) / w; val v = (y - edge + 0.5f) / h
                if (o.round && (u - 0.5f) * (u - 0.5f) + (v - 0.5f) * (v - 0.5f) > 0.25f * 0.97f) continue
                val s = warp.at(u, v); val fx = s.x * photo.w - 0.5f; val fy = s.y * photo.h - 0.5f
                if (fx < 0 || fy < 0 || fx >= photo.w - 1 || fy >= photo.h - 1) continue
                val x0 = fx.toInt(); val y0 = fy.toInt(); val ax = fx - x0; val ay = fy - y0
                val top = photo[x0, y0] * (1 - ax) + photo[x0 + 1, y0] * ax; val low = photo[x0, y0 + 1] * (1 - ax) + photo[x0 + 1, y0 + 1] * ax
                out[x, y] = (top * (1 - ay) + low * ay).roundToInt()
            }
        }
        return out
    }
}
