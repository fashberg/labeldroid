package de.ashberg.labeldroid

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** Zelle ab Zeile [row] und Spalte [col]; verbundene überspannen mehrere. [size] ist die größte Schrift, die sie benutzt. */
data class Cell(
    val row: Int, val col: Int, val rows: Int = 1, val cols: Int = 1, val text: String = "",
    val align: HAlign = HAlign.CENTER, val valign: VAlign = VAlign.CENTER, val bold: Boolean = false, val italic: Boolean = false, val size: Float = 24f,
    /** Weiße Schrift, mit [back] auf Schwarz, sonst durchsichtig. */
    val white: Boolean = false, val back: Boolean = false,
) {
    fun covers(r: Int, c: Int) = r in row until row + rows && c in col until col + cols
}

/** Zellen von [top]/[left] bis [bottom]/[right], beide eingeschlossen. */
data class CellRange(val top: Int, val left: Int, val bottom: Int = top, val right: Int = left)

/**
 * Tabelle mit den Anteilen der Spalten [cols] und Zeilen [rows] an Breite und Höhe. [cells] deckt das Raster ohne Lücken und
 * Überschneidungen ab und ist nach Zeile und Spalte sortiert.
 */
data class Table(val cols: List<Float>, val rows: List<Float>, val cells: List<Cell>) {
    companion object {
        /** Trennt in [Element.text] die Texte der Zellen, so wirken Felder und Verweise wie bei allen Elementen. */
        const val SEP = '\u001F'
        const val MAX = 30
        /** So schmal darf eine Spalte oder Zeile beim Ziehen werden, in Punkten. */
        const val LEAST = 8f

        fun of(rows: Int, cols: Int, size: Float) = Table(List(cols) { 1f / cols }, List(rows) { 1f / rows }, (0 until rows).flatMap { r -> (0 until cols).map { c -> Cell(r, c, size = size) } })

        private fun even(l: List<Float>) = l.sum().let { s -> l.map { it / s } }

        fun fromJson(o: JSONObject): Table {
            fun sizes(key: String) = o.getJSONArray(key).let { a -> List(a.length()) { a.getDouble(it).toFloat() } }
            val a = o.getJSONArray("cells")
            return Table(sizes("cols"), sizes("rows"), List(a.length()) { i ->
                val c = a.getJSONObject(i)
                Cell(c.getInt("row"), c.getInt("col"), c.optInt("rows", 1), c.optInt("cols", 1), "", HAlign.valueOf(c.optString("align", "CENTER")),
                    VAlign.valueOf(c.optString("valign", "CENTER")), c.optBoolean("bold"), c.optBoolean("italic"), c.optDouble("size", 24.0).toFloat(), c.optBoolean("white"), c.optBoolean("back"))
            }).also { require(it.valid) { "ungültige Tabelle" } }
        }
    }

    fun toJson(): JSONObject = JSONObject().put("cols", JSONArray(cols.map { it.toDouble() })).put("rows", JSONArray(rows.map { it.toDouble() }))
        .put("cells", JSONArray(cells.map { c ->
            JSONObject().put("row", c.row).put("col", c.col).put("rows", c.rows).put("cols", c.cols).put("align", c.align.name).put("valign", c.valign.name)
                .put("bold", c.bold).put("italic", c.italic).put("size", c.size.toDouble()).apply { if (c.white) put("white", true); if (c.back) put("back", true) }
        }))

    val valid: Boolean get() {
        if (cols.size !in 1..MAX || rows.size !in 1..MAX || (cols + rows).any { !(it > 0f && it <= 1.01f) } || cells.size > cols.size * rows.size) return false
        val seen = BooleanArray(cols.size * rows.size)
        for (c in cells) {
            if (c.row < 0 || c.col < 0 || c.rows !in 1..MAX || c.cols !in 1..MAX || c.row + c.rows > rows.size || c.col + c.cols > cols.size || !(c.size in 1f..1000f)) return false
            for (r in c.row until c.row + c.rows) for (k in c.col until c.col + c.cols) if (seen[r * cols.size + k]) return false else seen[r * cols.size + k] = true
        }
        return seen.all { it }
    }

    private fun sorted(l: List<Cell>) = l.sortedWith(compareBy({ it.row }, { it.col }))

    fun at(row: Int, col: Int) = cells.first { it.covers(row.coerceIn(rows.indices), col.coerceIn(cols.indices)) }

    /** Anfang jeder Spalte oder Zeile auf der Länge [size], dahinter das Ende. */
    fun stops(sizes: List<Float>, size: Float): List<Float> = sizes.runningFold(0f) { a, b -> a + b }.let { l -> l.map { it / l.last() * size } }

    /** Vergrößert den Bereich, bis er keine verbundene Zelle mehr durchschneidet. */
    fun whole(r: CellRange): CellRange {
        var n = CellRange(r.top.coerceIn(rows.indices), r.left.coerceIn(cols.indices), r.bottom.coerceIn(rows.indices), r.right.coerceIn(cols.indices))
        while (true) {
            val hit = inside(n)
            val m = CellRange(hit.minOf { it.row }, hit.minOf { it.col }, hit.maxOf { it.row + it.rows } - 1, hit.maxOf { it.col + it.cols } - 1)
            if (m == n) return n
            n = m
        }
    }

    /** Zellen, die den Bereich berühren. */
    fun inside(r: CellRange) = cells.filter { it.row <= r.bottom && it.row + it.rows > r.top && it.col <= r.right && it.col + it.cols > r.left }

    fun edit(r: CellRange, f: (Cell) -> Cell) = inside(r).toSet().let { hit -> copy(cells = cells.map { if (it in hit) f(it) else it }) }

    fun canMerge(r: CellRange) = inside(whole(r)).size > 1
    fun canSplit(r: CellRange) = inside(r).any { it.rows > 1 || it.cols > 1 }

    /** Verbindet den Bereich; die Texte stehen danach untereinander. */
    fun merge(range: CellRange): Table {
        val r = whole(range)
        val hit = inside(r)
        if (hit.size < 2) return this
        val one = hit[0].copy(rows = r.bottom - r.top + 1, cols = r.right - r.left + 1, text = hit.map { it.text }.filter { it.isNotBlank() }.joinToString("\n"))
        return copy(cells = sorted(cells - hit.toSet() + one))
    }

    /** Teilt verbundene Zellen wieder auf; der Text bleibt in der ersten. */
    fun split(range: CellRange): Table {
        val hit = inside(range).filter { it.rows > 1 || it.cols > 1 }.toSet()
        return copy(cells = sorted(cells - hit + hit.flatMap { m ->
            (m.row until m.row + m.rows).flatMap { r -> (m.col until m.col + m.cols).map { c -> m.copy(row = r, col = c, rows = 1, cols = 1, text = if (r == m.row && c == m.col) m.text else "") } }
        }))
    }

    /** Neue Zeile vor Zeile [at], so hoch wie ihre Nachbarin. [Table.rows] ergibt danach mehr als 1, siehe [grown]. */
    private fun addRow(at: Int): Table {
        val like = if (at > 0) at - 1 else 0
        val moved = cells.map { if (it.row >= at) it.copy(row = it.row + 1) else if (it.row + it.rows > at) it.copy(rows = it.rows + 1) else it }
        val new = cols.indices.filter { c -> moved.none { it.covers(at, c) } }.map { c -> at(like, c).copy(row = at, col = c, rows = 1, cols = 1, text = "") }
        return copy(rows = rows.toMutableList().apply { add(at, rows[like]) }, cells = sorted(moved + new))
    }

    private val turned get() = Table(rows, cols, sorted(cells.map { it.copy(row = it.col, col = it.row, rows = it.cols, cols = it.rows) }))

    /** Fügt eine Zeile oder Spalte ein. Dazu gehört, um welchen Faktor die Tabelle dabei wächst. */
    fun insert(row: Boolean, at: Int): Pair<Table, Float> {
        val t = if (row) this else turned
        if (t.rows.size >= MAX) return this to 1f
        val n = t.addRow(at.coerceIn(0, t.rows.size))
        val sum = n.rows.sum()
        return n.copy(rows = even(n.rows)).let { if (row) it else it.turned } to sum
    }

    private fun dropRow(at: Int): Table {
        val left = cells.mapNotNull { c ->
            if (c.row > at) c.copy(row = c.row - 1) else if (c.row + c.rows > at) (if (c.rows > 1) c.copy(rows = c.rows - 1) else null) else c
        }
        return copy(rows = rows.filterIndexed { i, _ -> i != at }, cells = sorted(left))
    }

    /** Löscht die Zeilen oder Spalten des Bereichs, solange eine übrig bleibt, samt dem Faktor, um den die Tabelle schrumpft. */
    fun remove(row: Boolean, r: CellRange): Pair<Table, Float> {
        val (from, to) = if (row) r.top to r.bottom else r.left to r.right
        var t = if (row) this else turned
        if (to - from + 1 >= t.rows.size) return this to 1f
        repeat(to - from + 1) { t = t.dropRow(from) }
        val sum = t.rows.sum()
        return t.copy(rows = even(t.rows)).let { if (row) it else it.turned } to sum
    }

    /** Verschiebt die Linie hinter Spalte oder Zeile [line] um [by] Punkte bei [size] Punkten Gesamtlänge. */
    fun drag(row: Boolean, line: Int, by: Float, size: Float): Table {
        val l = (if (row) rows else cols).toMutableList()
        val both = l[line] + l[line + 1]
        val least = min(LEAST / size, both / 2)
        l[line] = (l[line] + by / size).coerceIn(least, both - least)
        l[line + 1] = both - l[line]
        return if (row) copy(rows = l) else copy(cols = l)
    }

    fun evened(r: CellRange): Table {
        fun part(l: List<Float>, from: Int, to: Int) = if (from == to) l.map { 1f / l.size } else l.subList(from, to + 1).average().toFloat().let { a -> l.mapIndexed { i, v -> if (i in from..to) a else v } }
        return copy(cols = part(cols, r.left, r.right), rows = part(rows, r.top, r.bottom))
    }

    /** Ob an der Linie hinter [line] in der Querreihe [cross] wirklich eine Trennung liegt. */
    fun border(row: Boolean, line: Int, cross: Int) = if (row) at(line, cross) != at(line + 1, cross) else at(cross, line) != at(cross, line + 1)

    /** Name der Zelle wie in einer Tabellenkalkulation. */
    fun name(c: Cell): String = (if (c.col >= 26) "A" else "") + ('A' + c.col % 26) + (c.row + 1)

    fun scaled(k: Float) = copy(cells = cells.map { it.copy(size = (it.size * k).coerceIn(6f, 400f)) })
}

/** Die Tabelle samt den Texten der Zellen. */
val Element.grid: Table? get() = table?.let { t -> text.split(Table.SEP).let { l -> t.copy(cells = t.cells.mapIndexed { i, c -> c.copy(text = l.getOrElse(i) { "" }) }) } }

fun Element.withGrid(t: Table): Element =
    copy(table = t.copy(cells = t.cells.map { it.copy(text = "") }), text = t.cells.joinToString(Table.SEP.toString()) { it.text.replace(Table.SEP.toString(), "") })

/** Lage der Zelle in der ungedrehten Tabelle, zwischen den Mitten der Linien. */
fun Element.cellBox(t: Table, c: Cell): Box {
    val s = min(stroke, max(1f, min(w, h) / 4)).let { if (stroke == 0f) 0f else it }
    val xs = t.stops(t.cols, (if (rot % 2 == 0) w else h) - s)
    val ys = t.stops(t.rows, (if (rot % 2 == 0) h else w) - s)
    return Box(xs[c.col] + s / 2, ys[c.row] + s / 2, xs[c.col + c.cols] - xs[c.col], ys[c.row + c.rows] - ys[c.row])
}
