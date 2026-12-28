package de.ashberg.labeldroid

import androidx.annotation.StringRes
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Justieren mit einem einzigen Testetikett. Es zeigt dieselben Marken in mehreren verschobenen Varianten; die Variante,
 * die auf dem Papier richtig sitzt, ergibt die nötige Korrektur.
 *
 * Zeilen 1, 2, …: Strich am linken und rechten Ende, je Zeile weiter nach rechts geschoben.
 * Spalten A, B, …: Strich mit Querbalken, je Spalte weiter nach unten geschoben und oben weiter nach rechts gekippt.
 */
object Calibration {
    enum class Ask(@param:StringRes val text: Int, val rows: Boolean) {
        SIDE(R.string.cal_side, true), HEIGHT(R.string.cal_height, false), SKEW(R.string.cal_skew, false), EDGE(R.string.cal_edge, true)
    }

    /** Korrekturen in Punkten und Leserichtung. [edge]: so viel bleibt danach links und rechts unbedruckbar, null = nicht messbar. */
    data class Result(val x: Int, val y: Int, val skew: Int, val edge: Int?, val again: Boolean)

    const val MIN_LENGTH = 20
    private const val SHIFT = 2
    private const val LEAN = 3
    private const val GAP = 8
    private const val SIDES = 36

    private fun odd(n: Int) = n.coerceIn(3, 7).let { if (it % 2 == 0) it - 1 else it }
    fun rows(d: Doc) = odd(d.h / 13)
    fun columns(d: Doc) = odd((d.w - 2 * SIDES) / 20)
    fun count(a: Ask, d: Doc) = if (a.rows) rows(d) else columns(d)
    fun name(a: Ask, i: Int) = if (a.rows) "${i + 1}" else "${'A' + i}"

    private fun centered(i: Int, n: Int) = i - n / 2

    /** Anteil der Schräge auf Höhe [y] des Etiketts, wie im [PrintEncoder]. */
    private fun lean(y: Float, d: Doc) = 0.5f - ((HEAD_DOTS - d.h) / 2 + y + 0.5f) / HEAD_DOTS

    private fun rowCenter(i: Float, d: Doc) = (i + 0.5f) * d.h / rows(d)

    fun evaluate(answers: Map<Ask, Set<Int>>, d: Doc): Result {
        fun mid(a: Ask) = answers[a]?.takeIf { it.isNotEmpty() }?.average()?.toFloat()
        val nr = rows(d)
        val nc = columns(d)
        val skew = mid(Ask.SKEW)?.let { (it - nc / 2) * LEAN } ?: 0f
        val y = mid(Ask.HEIGHT)?.let { (it - nc / 2) * SHIFT } ?: 0f
        // Die Schräge verschiebt jede Zeile etwas anders, das wird herausgerechnet.
        val x = mid(Ask.SIDE)?.let { (it - nr / 2) * SHIFT - skew * lean(rowCenter(it, d), d) } ?: 0f
        val edge = answers[Ask.EDGE]?.minOrNull()?.let { i ->
            GAP + centered(i, nr) * SHIFT - x - skew * lean(rowCenter(i.toFloat(), d), d)
        }
        val again = listOf(Ask.SIDE, Ask.HEIGHT, Ask.SKEW).any { a ->
            answers[a]?.singleOrNull()?.let { it == 0 || it == count(a, d) - 1 } == true
        }
        return Result(x.roundToInt(), y.roundToInt(), skew.roundToInt(), edge?.let { max(0, it.roundToInt()) }, again)
    }

    fun label(r: Renderer, lengthMm: Int, tapeMm: Int): Doc {
        val d = Doc(lengthMm, tapeMm)
        val w = d.w.toFloat()
        val h = d.h.toFloat()
        val out = mutableListOf<Element>()
        fun bar(x: Float, y: Float, bw: Float, bh: Float) { out += Element(out.size + 1L, Kind.RECT, x, y, bw, bh, filled = true) }
        fun text(s: String, cx: Float, cy: Float, mw: Float, mh: Float) {
            val e = r.fitInto(Element(out.size + 1L, Kind.TEXT, text = s, bold = true), mw, mh, 60f)
            out += e.copy(x = cx - e.w / 2, y = cy - e.h / 2)
        }

        val nr = rows(d)
        for (i in 0 until nr) {
            val s = centered(i, nr) * SHIFT
            val y = (i * h / nr + 1).roundToInt().toFloat()
            val bh = (h / nr - 3).roundToInt().toFloat()
            bar(GAP + s.toFloat(), y, 2f, bh); bar(w - GAP - 2 + s, y, 2f, bh)
            for (cx in listOf(26f, w - 26f)) text(name(Ask.SIDE, i), cx, y + bh / 2, 12f, bh)
        }

        val nc = columns(d)
        val pitch = (w - 2 * SIDES) / nc
        for (i in 0 until nc) {
            val c = centered(i, nc)
            val x = (SIDES + i * pitch + 7).roundToInt()
            val top = 10 + c * SHIFT
            val bottom = d.h - 10 + c * SHIFT
            // Ganze Punkte je Zeile, gleiche Zeilen zu einem Balken zusammengefasst.
            val lines = (top until bottom).groupBy { y -> (c * LEAN * lean(y.toFloat(), d)).roundToInt() }
            for ((dx, ys) in lines) bar((x + dx).toFloat(), ys.first().toFloat(), 2f, ys.size.toFloat())
            val foot = 13f
            for ((y, at) in listOf(top to top, bottom - 2 to bottom - 1))
                bar(x + 1 - foot / 2 + (c * LEAN * lean(at.toFloat(), d)).roundToInt(), y.toFloat(), foot, 2f)
            text(name(Ask.SKEW, i), x + 3 + (pitch - 7) / 2, h / 2, pitch - 11, 18f)
        }
        return d.copy(elements = out)
    }
}
