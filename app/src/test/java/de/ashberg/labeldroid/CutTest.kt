package de.ashberg.labeldroid

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Ausschnitt aus einer Seite: Rahmen finden, drehen, Strichcodes lesbar halten. */
class CutTest {
    private fun Gray.box(x: Int, y: Int, w: Int, h: Int, v: Int = 0) { for (j in y until y + h) for (i in x until x + w) this[i, j] = v }
    private fun Gray.code(text: String, f: BarcodeFormat, x: Int, y: Int, unit: Float, h: Int) {
        val m = MultiFormatWriter().encode(text, f, 0, 1, mapOf(EncodeHintType.MARGIN to 0))
        for (i in 0 until m.width) if (m[i, 0]) box(x + (i * unit).toInt(), y, ((i + 1) * unit).toInt() - (i * unit).toInt(), h)
    }
    private fun Gray.put(o: Gray, x: Int, y: Int) { for (j in 0 until o.h) o.px.copyInto(px, (y + j) * w + x, j * o.w, (j + 1) * o.w) }

    /** Etikett 1200 × 1800, wie es bei 300 dpi auf 4 × 6 Zoll aussieht. */
    private fun label() = Gray(1200, 1800).apply {
        box(40, 40, 500, 60); box(40, 140, 300, 20)
        code("D9t3TYrSRRMA", BarcodeFormat.CODE_128, 200, 500, 4.4f, 260)
        code("08496047220333", BarcodeFormat.ITF, 200, 900, 4.3f, 300)
        code("277661820903", BarcodeFormat.ITF, 400, 1350, 3f, 300)
        box(40, 1740, 1120, 5)
    }
    /** Seite mit Text, gestricheltem Rahmen und dem liegenden Etikett darin; 10 Punkte je mm. */
    private fun page() = Gray(2160, 2800).apply {
        for (i in 0..8) box(100, 100 + i * 60, 1700 - i * 40, 22)
        for (x in 100 until 2060 step 34) { box(x, 800, 20, 3, 110); box(x, 2150, 20, 3, 110) }
        for (y in 800 until 2150 step 34) { box(100, y, 3, 20, 110); box(2060, y, 3, 20, 110) }
        put(label().turned(3), 180, 880)
        box(100, 2250, 1960, 2, 180); box(100, 2450, 1960, 2, 180)
    }

    @Test fun findsTheFrame() {
        val a = Cut.suggest(page(), 10f)
        assertTrue("$a", abs(a.x - 112) < 12 && abs(a.y - 812) < 12 && abs(a.r - 2048) < 14 && abs(a.b - 2138) < 14)
    }

    @Test fun withoutFrameTakesTheSurroundingsOfTheCodes() {
        val g = Gray(2160, 2800).apply { box(100, 100, 1700, 40); box(100, 2600, 1700, 40); put(label(), 400, 500) }
        val a = Cut.suggest(g, 10f)
        assertTrue("$a", a.holds(600, 1100) && a.holds(1000, 2000) && a.y > 300 && a.b < 2400)
        // Ohne Codes und Rahmen: alles Bedruckte. Eine Seite in Etikettgröße: ebenso.
        assertEquals(Area(100, 100, 1700, 540), Cut.suggest(Gray(2160, 2800).apply { box(100, 100, 1700, 40); box(100, 600, 1700, 40) }, 10f))
        assertEquals(Area(40, 40, 1120, 1705), Cut.suggest(label(), 11.8f)); assertEquals(Area(0, 0, 2000, 2000), Cut.suggest(Gray(2000, 2000), 10f))
    }

    @Test fun codesStayReadable() {
        val p = page(); val crop = p.crop(Cut.suggest(p, 10f))
        for ((w, h) in listOf(784 to 1184, 800 to 1200, 620 to 940, 790 to 1000)) {
            val r = Cut.make(crop, w, h)!!
            assertEquals("$w×$h", listOf(3, 3, 1), listOf(r.codes, r.readable, r.turn)); assertTrue(r.image.w <= w && r.image.h <= h)
            assertEquals(setOf("D9t3TYrSRRMA", "08496047220333", "277661820903"), Cut.scan(r.image).map { it.text }.toSet())
        }
        // Andersherum liegend wird auch andersherum gedreht, auf dem Kopf stehend aufgerichtet.
        assertEquals(3, Cut.make(label().turned(1), 784, 1184)!!.turn); assertEquals(2, Cut.make(label().turned(2), 784, 1184)!!.turn)
        // Von Hand gedreht: Die Codes stehen quer und werden trotzdem gelesen.
        val q = Cut.make(label(), 784, 1184, 1)!!; assertEquals(1, q.turn); assertEquals(3, q.codes)
    }

    @Test fun warnsWhenTooSmall() {
        val r = Cut.make(label(), 250, 380)!!
        assertEquals(3, r.codes); assertTrue("${r.readable}", r.readable < 3); assertNull(Cut.make(Gray(100, 100), 50, 50))
    }

    @Test fun barsSitOnWholeDots() {
        val g = Gray(1500, 500).apply { code("ABC123", BarcodeFormat.CODE_128, 200, 100, 4.7f, 300) }
        val r = Cut.make(g, 300, 200)!!
        assertEquals(1, r.readable)
        val y = r.image.h / 2; val runs = ArrayList<Int>(); var x = 0
        while (x < r.image.w) { val s = x; while (x < r.image.w && r.image.dark(x, y) == r.image.dark(s, y)) x++; if (r.image.dark(s, y)) runs += x - s }
        val u = runs.min(); assertTrue("$runs", u >= 2 && runs.all { it % u == 0 })
    }

    @Test fun turnsAndScales() {
        val g = Gray(3, 2, byteArrayOf(1, 2, 3, 4, 5, 6))
        assertEquals(listOf<Byte>(4, 1, 5, 2, 6, 3), g.turned(1).px.toList()); assertEquals(g.px.toList(), g.turned(1).turned(-1).px.toList()); assertEquals(g.px.toList(), g.turned(2).turned(2).px.toList())
        assertEquals(100, Gray(4, 4).apply { box(0, 0, 4, 4, 100) }.scaled(3, 1)[1, 0])
        assertEquals(listOf(0, 255), Gray(4, 1).apply { box(0, 0, 2, 1) }.scaled(2, 1).let { listOf(it[0, 0], it[1, 0]) })
    }
}
