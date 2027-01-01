package de.ashberg.labeldroid

import org.junit.Assert.*
import org.junit.Test

/** Breite Druckköpfe, Hochformat, Markierungen und Lineal. */
class WideTest {
    @Test fun knowsPrinters() {
        for (n in listOf("B1-G123456789", "B21-C2B", "B21S-A1", "B1", "B21_C2B-X", "M110", "M120", "Phomemo M110", "M110-12AB")) {
            assertTrue(n, Found.isCompatible(n)); assertEquals(n, WIDE_DOTS, Found("", n, 0).head)
        }
        for (n in listOf("D30", "D110_M-G1", "D11", "P21", "Q30S")) { assertTrue(n, Found.isCompatible(n)); assertEquals(n, HEAD_DOTS, Found("", n, 0).head) }
        for (n in listOf("B1 Pro-X", "B1_PRO-G1", "B21 Pro", "B18", "B211", "M1100", "M02", "M221", "Q198")) assertFalse(n, Found.isCompatible(n))
        assertTrue(Found("", "B21-X", 0).niimbot); assertFalse(Found("", "M110", 0).phomemo); assertFalse(Found("", "M110", 0).niimbot)
        assertTrue(Found("", "D30", 0).phomemo)
    }

    @Test fun m220() {
        for (n in listOf("M220", "Phomemo M220", "M220L", "Q198J63D0230006", "Q155E1230001")) Found("", n, 0).let {
            assertTrue(n, Found.isCompatible(n)); assertEquals(n, BROAD_DOTS, it.head); assertTrue(n, it.broad && it.wide && it.endless && !it.phomemo); assertEquals(80, it.tapes.last)
        }
        val d = Doc(80, 70, upright = true)
        assertEquals(listOf(560, 640), listOf(d.w, d.h)); assertEquals(576 to 640, Doc(80, 80, upright = true).let { it.w to it.paperW }); assertEquals(384, Doc(30, 50, upright = true).w)
        val j = PrintEncoder.m110(ByteArray(72 * 640), false, 72)
        assertEquals("1d76300048008002", j.header.joinToString("") { "%02x".format(it) }); assertEquals(640, j.rows)
        // Rechts anliegend: Das Etikett endet mit der Zeile.
        val r = PrintEncoder.raster(4, 240, head = BROAD_DOTS, top = 0) { _, _ -> true }
        assertEquals(72 * 4, r.size); assertTrue(r.take(42).all { it.toInt() == 0 }); assertTrue(r.drop(42).take(30).all { it == 0xff.toByte() })
    }

    @Test fun shippingPrinters() {
        for (n in listOf("PM-241-BT", "PM241", "PM-241-BT_1234", "Phomemo PM-241-BT", "D520", "D520-BT", "D520BT", "D450BT", "D450", "Phomemo D450BT", "Q356E12B3456789", "PL50E", "PL-50E", "PL50E-BT", "PL50E_1A2B", "Phomemo PL50E", "M421", "M-421", "M421_AB12")) Found("", n, 0).let {
            assertTrue(n, Found.isCompatible(n)); assertEquals(n, SHIP_DOTS, it.head); assertTrue(n, it.ship && it.wide && it.endless && !it.phomemo && !it.broad); assertTrue(n, 102 in it.tapes && 103 in it.tapes)
        }
        for (n in listOf("PM-2411", "D52", "D5200", "PL500E", "D4500", "Q356", "Q357E1230001", "PL80E", "M4210")) assertFalse(n, Found.isCompatible(n))
        assertEquals(listOf(800, 816, 816, 864), listOf(Found("", "D520", 0).row(100), Found("", "D520", 0).row(102), Found("", "PM241", 0).row(104), Found("", "M421", 0).row(100)))
        assertTrue(Found("", "PL50E", 0).tspl); assertEquals(800, Found("", "PL50E", 0).row(100))
        assertEquals(816 to 1216, Doc(152, 102, upright = true).let { it.w to it.h })
        val raster = ByteArray(100 * 1200).also { it[0] = 0x80.toByte() }
        val j = PrintEncoder.tspl(raster, false, 100, 100)
        assertEquals("SIZE 100 mm,150 mm\r\nGAP 3 mm,0 mm\r\nDENSITY 10\r\nSPEED 4\r\nDIRECTION 0\r\nCLS\r\nBITMAP 0,0,100,1200,0,", (j.setup + j.header).joinToString("") { String(it) })
        assertEquals(0x7f.toByte() to 0xff.toByte(), j.raster[0] to j.raster[1]); assertEquals("\r\nPRINT 1\r\n", String(j.end))
        assertTrue("GAP 0 mm" in String(PrintEncoder.tspl(raster, true, 100, 100).setup[1]))
    }

    @Test fun asksForARating() {
        assertEquals(listOf(5, 10), (0..12).filter { Rating.due(it, Rating.PLAY, false) })
        assertTrue((0..12).none { Rating.due(it, Rating.PLAY, true) || Rating.due(it, null, false) || Rating.due(it, "org.fdroid.fdroid", false) })
    }

    /** Ohne Freigaben druckt der M110 nicht; der D30 kennt sie nicht. */
    @Test fun pacedPrinters() {
        for (n in listOf("M110-Q999", "M120", "M220", "M421", "D450BT")) assertTrue(n, Found("", n, 0).paced)
        for (n in listOf("D30", "D110-1234", "B21-1234")) assertFalse(n, Found("", n, 0).paced)
        // Die Chip-Sperre gibt es nur bei M110, M120 und M220, nicht bei den Versanddruckern.
        for (n in listOf("M110-Q999", "M120", "M220", "Q054ABCDEF")) assertTrue(n, Found("", n, 0).rollLock)
        for (n in listOf("D450BT", "PM-241-BT", "M421", "D30", "B21")) assertFalse(n, Found("", n, 0).rollLock)
    }

    @Test fun flowControl() = kotlinx.coroutines.runBlocking {
        val f = Flow(); assertFalse(f.active)
        assertTrue(f.receive(byteArrayOf(2, 0xb6.toByte(), 0))); assertEquals(182, f.packet); assertFalse(f.active)
        assertTrue(f.receive(byteArrayOf(1, 2))); assertTrue(f.active); f.ready(); f.take(); f.take()
        assertNull(kotlinx.coroutines.withTimeoutOrNull(50) { f.take() })
        f.receive(byteArrayOf(1, 1)); f.take()
        assertTrue(f.receive(byteArrayOf(2, 0, 2))); assertEquals(Flow.PACKET, f.packet)
        assertFalse(f.receive(byteArrayOf(0x1a, 0x0f, 0x0c))); assertFalse(f.finished("SSSGETPRINTING:DO".toByteArray())); assertTrue(f.finished("NE\r\n".toByteArray())); assertFalse(f.finished("SSSGETPRINTING:DOING".toByteArray()))
    }

    @Test fun printableArea() {
        val d = Doc(30, 50, upright = true)
        assertEquals(listOf(384, 240, 400, 240), listOf(d.w, d.h, d.paperW, d.paperH))
        assertEquals(8 to 16, d.marginX to d.marginY)
        val f = Doc(40, 14)
        assertEquals(listOf(320, 96, 320, 112), listOf(f.w, f.h, f.paperW, f.paperH)); assertEquals(16 to 8, f.marginX to f.marginY)
        assertEquals("50 × 30", sizeText(30, 50)); assertEquals("40 × 12", sizeText(40, 12))
    }

    @Test fun turningKeepsThePrint() {
        val d = Doc(40, 12, elements = listOf(Element(1, Kind.RECT, 10f, 20f, 100f, 8f, filled = true), Element(2, Kind.TEXT, 200f, 4f, 30f, 60f, rot = 1, text = "a")))
        val t = d.turned(true)
        assertEquals(96 to 320, t.w to t.h); assertEquals(d, t.turned(false))
        assertEquals(Box(96f - 20 - 8, 10f, 8f, 100f), t.elements[0].frame); assertEquals(2, t.elements[1].rot)
        // Derselbe Punkt kommt an dieselbe Stelle des Druckbilds; so rechnet auch Renderer.raster.
        fun on(b: Box, x: Int, y: Int) = x + 0.5f > b.x && x + 0.5f < b.r && y + 0.5f > b.y && y + 0.5f < b.b
        val flat = PrintEncoder.raster(d.w, d.h) { x, y -> on(d.elements[0].frame, x, y) }
        val up = PrintEncoder.raster(t.h, t.w) { x, y -> on(t.elements[0].frame, t.w - 1 - y, x) }
        assertArrayEquals(flat, up)
        // Gelesen von oben: Punkt links oben ist im Druckbild das erste Bit der ersten Zeile.
        val corner = Doc(30, 40, upright = true)
        val r = PrintEncoder.raster(corner.h, corner.w, head = 320) { x, y -> corner.w - 1 - y == 0 && x == 0 }
        assertEquals(0x80.toByte(), r[0]); assertEquals(1, r.count { it.toInt() != 0 })
    }

    @Test fun narrowLabelIsCenteredOnWideHead() {
        val r = PrintEncoder.raster(10, 240, head = WIDE_DOTS) { _, _ -> true }
        val row = r.copyOf(48)
        assertEquals(480, r.size); assertTrue(row.take(9).all { it.toInt() == 0 }); assertTrue(row.drop(9).take(30).all { it == 0xff.toByte() }); assertTrue(row.drop(39).all { it.toInt() == 0 })
    }

    @Test fun darkness() {
        fun of(n: String) = Found("", n, 0).darkness
        for (n in listOf("M110", "M220", "M421", "D450BT", "PM-241-BT")) assertEquals(n, Darkness(1..15, 10), of(n))
        assertEquals(Darkness(1..15, 15), of("P21")); assertEquals(null, of("D30"))
        for (n in listOf("D110-G123", "D11-G123", "D11S-1", "D101-1", "D110")) assertEquals(n, Darkness(1..3, 2), of(n))
        for (n in listOf("D110_M-G123", "D11_H-G1", "D11_PRO-1", "B1-G1", "B21", "B21_C2B-1")) assertEquals(n, Darkness(1..5, 3), of(n))
        assertEquals(listOf("Q356E12B3456789", null, null), listOf("Q356E12B3456789", "D450BT", "P21").map { Found("", it, 0).serial })
        assertEquals(listOf(2, 1, 3), listOf(null, 0, 9).map { Darkness(1..3, 2).of(it) })
        assertEquals(listOf(0x1b, 0x4e, 4, 15), PrintEncoder.m110(ByteArray(48), false, density = 15).setup[1].map { it.toInt() })
        assertEquals("DENSITY 3\r\n", String(PrintEncoder.tspl(ByteArray(100), false, 100, 100, 3).setup[2]))
        assertTrue("DENSITY 7\r\n" in String(Nelko.job(ByteArray(12), 12, 5, 1, 7), Charsets.ISO_8859_1))
    }

    @Test fun phomemoCommands() {
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        val j = PrintEncoder.m110(ByteArray(48 * 300), false)
        assertEquals(listOf("1b4e0d05", "1b4e040a", "1f110a"), j.setup.map(::hex))
        assertEquals("1d76300030002c01", hex(j.header)); assertEquals("1ff005001ff00300", hex(j.end))
        assertEquals("1f110b", hex(PrintEncoder.m110(ByteArray(48), true).setup[2]))
        val d = PrintEncoder.d30(ByteArray(12 * 320))
        assertEquals("1b401d7630000c004001", hex(d.header)); assertEquals("1b6400", hex(d.end)); assertTrue(d.setup.isEmpty())
    }

    @Test fun endlessGrowsInReadingDirection() {
        val e = Element(1, Kind.QR, 50f, 40f, 100f, 100f)
        val d = Layout.fitLength(Doc(100, 50, elements = listOf(e), endless = true, autoLength = true, upright = true))
        assertEquals(17, d.lengthMm); assertEquals(50f, d.elements[0].x, 0f); assertEquals(18f, d.elements[0].y, 0.01f)
        assertEquals(d, Layout.fitLength(d))
        assertEquals(284f, Layout.inside(e.copy(x = 350f, y = -9f), Doc(30, 50, upright = true)).x, 0f)
    }

    @Test fun roundLabels() {
        val d = Doc(50, 50, upright = true, round = true)
        assertEquals("Ø 50", sizeText(50, 50, true)); assertEquals("50 × 40", sizeText(40, 50, true))
        assertEquals(d, docFromJson(d.toJson())); assertFalse(docFromJson(Doc(50, 50).toJson()).round)
        assertTrue(Layout.inOval(d.w / 2f, 0.5f, d)); assertFalse(Layout.inOval(2f, 2f, d))
        // Der Kopf ist 2 mm schmaler als das Etikett, die Mitte bleibt.
        assertTrue(Layout.inOval(0.5f, d.h / 2f, d))
        val q = Layout.inside(Element(1, Kind.QR, 0f, 0f, 150f, 150f), d)
        assertTrue(Layout.inOval(q.box, d))
        for (up in listOf(true, false)) for (s in Layout.ROUND) Layout.innerSize(s, s, up).let { (l, t) ->
            assertTrue("$s $up", l * l + t * t <= s * s || l == Layout.LENGTHS.first || t == Layout.NARROW.last + 1)
        }
    }

    @Test fun inches() {
        try {
            for (mm in 1..400) { Units.inches = true; val t = Units.number(mm); assertEquals(mm, Units.parse(t)); assertEquals(mm, Units.parse(t.replace(',', '.'))); Units.inches = false; assertEquals(mm, Units.parse("$mm")) }
            assertEquals("50 × 30 mm", sizeUnit(30, 50)); assertEquals("12 mm", Units.length(12))
            Units.inches = true
            assertEquals("1.97 × 1.18″", sizeUnit(30, 50).replace(',', '.')); assertEquals("0.005″", Units.length(0.125f, 3).replace(',', '.'))
            assertNull(Units.parse("x")); assertNull(Units.parse("NaN"))
        } finally { Units.inches = false }
    }

    @Test fun everyStyleForPartsOfAText() {
        var e = Element(1, Kind.TEXT, text = "H2O kalt")
        for (m in Mark.entries) e = e.withMarks(m, listOf(Span(1, 2)))
        assertTrue(e.mixed); assertFalse(e.bold); assertEquals(listOf(Span(1, 2)), e.marks(Mark.BOLD))
        assertEquals(e, docFromJson(Doc(elements = listOf(e)).toJson()).elements.single())
        // Ganz fett ist wieder die einfache Einstellung.
        val all = e.withMarks(Mark.BOLD, listOf(Span(0, 8)))
        assertTrue(all.bold); assertTrue(all.boldIn.isEmpty()); assertEquals(listOf(Span(0, 8)), all.marks(Mark.BOLD))
        assertEquals(listOf(Span(4, 6)), Marks.shift(listOf(Span(4, 6)), "ab cd ef", "ab\ncd\nef"))
    }

    @Test fun marksFollowTheText() {
        val m = listOf(Span(6, 12))
        assertEquals("Garage", "Regal Garage".let { t -> Marks.shift(m, "Regal Keller", t).single().let { t.substring(it.from, it.to) } })
        assertEquals(listOf(Span(9, 15)), Marks.shift(m, "Regal Keller", "xy Regal Keller".drop(0)))
        assertEquals(listOf(Span(6, 14)), Marks.shift(m, "Regal Keller", "Regal Keller 2"))
        assertEquals(listOf(Span(6, 8)), Marks.shift(m, "Regal Keller", "Regal Ke"))
        assertEquals(emptyList<Span>(), Marks.shift(m, "Regal Keller", "Regal "))
        assertEquals(listOf(Span(0, 5)), Marks.shift(listOf(Span(0, 3)), "abc", "Hallo"))
        assertEquals(emptyList<Span>(), Marks.shift(listOf(Span(0, 3)), "abc", ""))
        val part = Marks.set(emptyList(), 2, 5, 10, true)
        assertEquals(listOf(Span(2, 8)), Marks.set(part, 5, 8, 10, true)); assertEquals(listOf(Span(2, 3), Span(4, 5)), Marks.set(part, 3, 4, 10, false))
        assertTrue(Marks.covers(part, 3, 5)); assertFalse(Marks.covers(part, 1, 5)); assertFalse(Marks.covers(part, 3, 3))
        // Ein Feld ist nach dem Einsetzen kürzer als sein Platzhalter.
        assertEquals(listOf(Span(4, 9)), Marks.expand(listOf(Span(4, 19)), "Nr. {counter:007} b") { "007" })
    }

    @Test fun rulerGetsFinerWithZoom() {
        val dp = 2.6f
        fun mm(scale: Float) = rulerSteps(scale, dp, false).let { it.first / 8 to it.second / 8 }
        assertEquals(1f to 5f, mm(2.8f))
        assertEquals(0.5f, mm(4f).first, 0.001f)
        assertEquals(0.1f, mm(28f).first, 0.001f)
        for (inches in listOf(false, true)) {
            var last = Float.MAX_VALUE
            for (s in listOf(0.8f, 1.5f, 2.8f, 5f, 10f, 28f)) {
                val (tick, label) = rulerSteps(s, dp, inches)
                assertTrue(tick <= last); assertEquals(0f, (label / tick + 0.01f) % 1, 0.02f); last = tick
                assertTrue("$inches $s", tick * s >= 4.4f * dp || tick == label)
            }
        }
        val inch = 25.4f * 8
        assertEquals(listOf("0", "1/4", "1/2", "1", "1 3/16", "2"), listOf(0f, 0.25f, 0.5f, 1f, 1.1875f, 2f).map { rulerText(it * inch, true) })
        assertEquals("12", rulerText(96f, false)); assertEquals("1.5", rulerText(12f, false).replace(',', '.'))
    }

    @Test fun readsTextAnswers() {
        val f = Flow()
        assertFalse(f.finished("SSSGETVERSION:V1.".toByteArray()))
        assertNull(f.answer("SSSGETVERSION"))
        f.finished("2.3\r\nSSSGETSN:ERR\r\n".toByteArray())
        assertEquals("V1.2.3", f.answer("SSSGETVERSION")); assertNull(f.answer("SSSGETSN"))
    }
}
