package de.ashberg.labeldroid

import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Umriss, Entzerrung und Codes ohne Gerät. */
class ScanLogicTest {
    /** Zeichnet ein helles Etikett mit etwas Schrift auf dunklen Grund. */
    private fun photo(q: List<Spot>, round: Boolean, paper: Int = 230, ground: Int = 90, w: Int = 800, h: Int = 600, line: Int = 0): Gray {
        val g = Gray(w, h); for (i in g.px.indices) g.px[i] = ground.toByte()
        val warp = Warp(q)
        for (v in 0 until 1600) for (u in 0 until 1600) {
            val a = (u + 0.5f) / 1600; val b = (v + 0.5f) / 1600; val r = sqrt((a - 0.5f) * (a - 0.5f) + (b - 0.5f) * (b - 0.5f))
            if (round && r > 0.5f) continue
            val rim = if (round) r > 0.49f else minOf(a, b, 1 - a, 1 - b) < 0.008f
            val s = warp.at(a, b); val x = (s.x * w).toInt(); val y = (s.y * h).toInt()
            if (x in 0 until w && y in 0 until h) g[x, y] = if (rim && line > 0) line else if (a in 0.3f..0.7f && b in 0.4f..0.5f && (u / 40) % 2 == 0) 20 else paper
        }
        return g
    }

    private fun near(want: List<Spot>, got: Outline?, tol: Float) { assertNotNull(got); for (i in 0..3) assertTrue("$i: ${got!!.corners[i]} statt ${want[i]}", hypot(got.corners[i].x - want[i].x, got.corners[i].y - want[i].y) < tol) }

    private val quad = listOf(Spot(0.2f, 0.25f), Spot(0.8f, 0.2f), Spot(0.85f, 0.7f), Spot(0.15f, 0.75f))

    @Test fun findsBrightDarkAndShadowedLabels() {
        for (g in listOf(photo(quad, false), photo(quad, false, paper = 60, ground = 200), photo(quad, false, paper = 225, ground = 228, line = 170))) Finder.find(g).let { near(quad, it, 0.012f); assertFalse(it!!.round) }
    }

    @Test fun findsRoundLabels() {
        val o = Finder.find(photo(listOf(Spot(0.25f, 0.1f), Spot(0.75f, 0.1f), Spot(0.75f, 0.85f), Spot(0.25f, 0.85f)), true))!!
        assertTrue(o.round); assertEquals(1.11f, o.ratio(800, 600) * 1f, 0.5f)
        near(listOf(Spot(0.25f, 0.1f), Spot(0.75f, 0.1f), Spot(0.75f, 0.85f), Spot(0.25f, 0.85f)), o, 0.02f)
    }

    @Test fun theWholePictureIsNoLabel() {
        val g = photo(listOf(Spot(0.005f, 0.005f), Spot(0.995f, 0.005f), Spot(0.995f, 0.995f), Spot(0.005f, 0.995f)), false)
        assertFalse(Finder.find(g)?.corners?.all { minOf(it.x, 1 - it.x) < 0.03f && minOf(it.y, 1 - it.y) < 0.03f } ?: false)
    }

    @Test fun nothingOnAnEmptyTable() = assertNull(Finder.find(Gray(640, 480, ByteArray(640 * 480) { 120 })))

    @Test fun flattenUndoesThePerspective() {
        val g = Finder.flatten(photo(quad, false), Outline(quad, false), 400, 300)
        assertTrue(g[200, 30] > 200); assertTrue(g[200, 270] > 200)
        val ink = (100 until 300).count { g.dark(it, 135) }; assertTrue("$ink", ink in 60..130); assertEquals(0, (100 until 300).count { g.dark(it, 110) })
    }

    @Test fun turningMovesTheFirstCorner() {
        val o = Outline(quad, false); assertEquals(quad[3], o.turned(1).corners[0]); assertEquals(o, o.turned(1).turned(3)); assertTrue(o.turned(2).valid)
        assertEquals(1f, o.ratio(800, 600) * o.turned(1).ratio(800, 600), 0.001f)
    }

    @Test fun paperFollowsTheRollOrTheShape() {
        val roll = Paper(40, 12)
        assertEquals(roll, Rebuild.paper(3.4f, false, roll)); assertTrue(Rebuild.paper(0.3f, false, roll).let { it.lengthMm == 40 && it.upright })
        assertTrue(Rebuild.paper(1f, true, roll).round); assertEquals(listOf(30, 50), Rebuild.paper(1.67f, false, Paper(40, 50)).let { listOf(it.lengthMm, it.tapeMm) })
        assertTrue(Rebuild.paper(1.67f, false, Paper(40, 50)).upright)
    }

    /** Alle Arten von Strichcodes in allen vier Lagen. */
    @Test fun readsEveryBarcode() {
        val texts = mapOf(Code1D.CODE_128 to "Abc 123/x", Code1D.EAN_13 to "4012345678901", Code1D.EAN_8 to "96385074", Code1D.UPC_A to "036000291452", Code1D.UPC_E to "01234565", Code1D.CODE_39 to "K-39 X", Code1D.CODE_93 to "WIKI93", Code1D.ITF to "12345678", Code1D.CODABAR to "A12345B")
        val bad = ArrayList<String>()
        for ((t, text) in texts + (Code1D.CODE_128 to "${FNC1}0034012345")) for (q in 0..3) {
            val m = MultiFormatWriter().encode(text, t.format, 0, 1, mapOf(EncodeHintType.MARGIN to 0))
            val g = Gray(m.width * 4 + 120, 300); for (y in 60 until 200) for (x in 0 until m.width * 4) if (m[x / 4, 0]) g[60 + x, y] = 0
            val c = CodeReader.all(g.turned(q)).singleOrNull(); val one = CodeReader.one(g.turned(q), false, true)
            if (c == null || c.text != text || c.one != t || c.rot != q && c.rot != (q + 2) % 4 || one?.text != text || one.one != t) bad += "$t $q: $c / $one"
            else { val a = CodeReader.turn(c.area, if (q % 2 == 0) g.w else g.h, if (q % 2 == 0) g.h else g.w, -q); assertTrue("$t $a", abs(a.x - 60) < 6 && abs(a.y - 60) < 6 && abs(a.h - 140) < 8) }
        }
        assertEquals("", bad.joinToString("\n"))
    }

    /** Ausschnitt knapp um einen Strichcode, dessen Striche wie auf einer Flasche auseinanderlaufen. */
    @Test fun tightAndFannedBarcode() {
        val m = MultiFormatWriter().encode("3337875597395", Code1D.EAN_13.format, 0, 1, mapOf(EncodeHintType.MARGIN to 0)); val n = m.width
        for (q in 0..3) {
            val g = Gray(900, 600); val edge = 130
            for (y in 200 until 400) for (x in 0 until 900) { val u = ((x - 450) / (1 + (y - 300) / 1800f) + n * 3) / 6; if (u >= 0 && u < n && m[u.toInt(), 0]) g[x, y] = 0 }
            val tight = g.crop(Area(450 - n * 3 - 2 - edge, 200 - edge, n * 6 + 4 + 2 * edge, 200 + 2 * edge)).turned(q)
            val s = Scanner.scan(tight, edge) { Read("", 0) }
            val c = s.pieces.single() as Piece.Symbol; assertEquals("3337875597395", c.code.text); assertEquals(Code1D.EAN_13, c.code.one)
        }
    }

    /** Nicht lesbare Striche bleiben ein Bild und zerfallen nicht in Linien. */
    @Test fun unreadableBarcodeStaysAPicture() {
        val g = Gray(900, 600); for (i in 0 until 30) for (y in 200 until 400) for (x in 0 until 6 + i % 2 * 4) g[150 + i * 20 + x, y] = 0
        for (q in 0..3) { val p = Scanner.scan(g.turned(q)) { Read("", 0) }.pieces; assertEquals("$q ${p.map { it.javaClass.simpleName }}", 1, p.size); assertTrue(p[0] is Piece.Picture) }
    }

    @Test fun readsSquareCodesNextToEachOther() {
        for (q in 0..3) {
            val g = Gray(1680, 1000)
            fun put(f: com.google.zxing.BarcodeFormat, text: String, x0: Int, y0: Int, u: Int) {
                val m = MultiFormatWriter().encode(text, f, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.DATA_MATRIX_SHAPE to com.google.zxing.datamatrix.encoder.SymbolShapeHint.FORCE_SQUARE))
                for (y in 0 until m.height * u) for (x in 0 until m.width * u) if (m[x / u, y / u]) g[x0 + x, y0 + y] = 0
            }
            put(com.google.zxing.BarcodeFormat.DATA_MATRIX, "DM-4711-XY", 120, 200, 21); put(com.google.zxing.BarcodeFormat.AZTEC, "Ticket 99", 700, 200, 21); put(com.google.zxing.BarcodeFormat.QR_CODE, "https://example.org", 1200, 200, 14)
            assertEquals("$q", setOf("DM-4711-XY", "Ticket 99", "https://example.org"), CodeReader.all(g.turned(q)).map { it.text }.toSet())
        }
    }
}
