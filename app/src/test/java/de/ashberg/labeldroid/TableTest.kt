package de.ashberg.labeldroid

import org.junit.Assert.*
import org.junit.Test

class TableTest {
    private fun named(rows: Int = 3, cols: Int = 3) = Table.of(rows, cols, 20f).let { t -> t.copy(cells = t.cells.map { it.copy(text = t.name(it)) }) }
    private fun Table.texts() = cells.map { it.text }
    private fun check(t: Table) { assertTrue("$t", t.valid); assertEquals(1f, t.rows.sum(), 0.001f); assertEquals(1f, t.cols.sum(), 0.001f) }

    @Test fun mergeAndSplit() {
        val m = named().merge(CellRange(0, 0, 1, 1)); check(m)
        assertEquals(listOf("A1\nB1\nA2\nB2", "C1", "C2", "A3", "B3", "C3"), m.texts())
        assertTrue(m.canSplit(CellRange(1, 1))); assertFalse(m.canMerge(CellRange(1, 1)))
        // Ein Bereich, der die verbundene Zelle anschneidet, nimmt sie ganz mit.
        assertEquals(CellRange(0, 0, 2, 1), m.whole(CellRange(1, 1, 2, 1)))
        check(m.merge(CellRange(1, 1, 2, 1)))
        val s = m.split(CellRange(0, 0)); check(s); assertEquals(9, s.cells.size); assertEquals("A1\nB1\nA2\nB2", s.at(0, 0).text); assertEquals("", s.at(1, 1).text)
    }

    @Test fun insertGrowsMergedCells() {
        val m = named().merge(CellRange(0, 0, 1, 1))
        val (inner, by) = m.insert(true, 1); check(inner)
        assertEquals(4f / 3, by, 0.001f); assertEquals(3, inner.at(0, 0).rows); assertEquals("", inner.at(1, 2).text); assertEquals("C2", inner.at(2, 2).text)
        val (end, _) = m.insert(true, 3); check(end); assertEquals(listOf("", "", ""), end.texts().takeLast(3))
        val (first, _) = m.insert(false, 0); check(first); assertEquals("", first.at(0, 0).text); assertEquals(2, first.at(0, 1).cols)
        val (last, _) = m.insert(false, 3); check(last); assertEquals(4, last.cols.size)
    }

    @Test fun removeKeepsOne() {
        val m = named().merge(CellRange(0, 0, 1, 1))
        val (a, by) = m.remove(true, CellRange(0, 0)); check(a); assertEquals(2f / 3, by, 0.001f); assertEquals(1, a.at(0, 0).rows); assertEquals("C2", a.at(0, 2).text)
        val (b, _) = m.remove(false, CellRange(0, 1, 0, 2)); check(b); assertEquals(1, b.cols.size)
        assertSame(m, m.remove(true, CellRange(0, 0, 2, 0)).first)
        var t = named(); for (i in 0 until 40) t = t.insert(i % 2 == 0, i % 3).first; check(t); for (i in 0 until 60) t = t.remove(i % 2 == 0, CellRange(0, 0)).first; check(t)
    }

    @Test fun dragBorder() {
        val t = named().drag(false, 0, 30f, 300f); check(t)
        assertEquals(130f, t.stops(t.cols, 300f)[1], 0.01f); assertEquals(200f, t.stops(t.cols, 300f)[2], 0.01f)
        assertEquals(Table.LEAST, t.drag(false, 0, -900f, 300f).stops(t.cols, 300f)[1].let { _ -> t.drag(false, 0, -900f, 300f).let { it.stops(it.cols, 300f)[1] } }, 0.01f)
        check(t.evened(CellRange(0, 0))); assertEquals(100f, t.evened(CellRange(0, 0)).let { it.stops(it.cols, 300f)[1] }, 0.01f)
        val m = named().merge(CellRange(0, 0, 0, 1)); assertFalse(m.border(false, 0, 0)); assertTrue(m.border(false, 0, 1))
    }

    @Test fun textsLiveInTheElement() {
        val e = Element(1, Kind.TABLE).withGrid(named(2, 2)); assertEquals("A1\u001FB1\u001FA2\u001FB2", e.text); assertEquals(named(2, 2), e.grid)
        assertTrue(e.table!!.cells.all { it.text.isEmpty() }); assertEquals("AD2", named().name(Cell(1, 29)))
        // Beschädigte Dateien werden erkannt.
        assertFalse(Table(listOf(1f), listOf(1f), emptyList()).valid); assertFalse(Table.of(2, 2, 20f).let { it.copy(cells = it.cells + it.cells[0]) }.valid)
        assertFalse(Table.of(1, 1, Float.NaN).valid); assertFalse(Table(listOf(Float.NaN), listOf(1f), listOf(Cell(0, 0))).valid)
    }
}
