package de.ashberg.labeldroid

import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private fun encode(w: Int, h: Int, rotate180: Boolean = false, offsetX: Int = 0, offsetY: Int = 0, skew: Int = 0, tail: Int = 0, black: (Int, Int) -> Boolean) =
        PrintEncoder.d30(PrintEncoder.raster(w, h, rotate180, offsetX, offsetY, skew, tail, black = black)).let { it.header + it.raster + it.end }

    private fun snap(b: Box, vararg others: Box) = Layout.snapMove(b, others.toList(), 320f, 96f, 8f, 8f, 6f)

    @Test fun snapsToLabelCenter() {
        val s = snap(Box(107f, 30f, 100f, 40f)) // Mitte 157/50 -> 160/48
        assertEquals(3f, s.dx, 0f); assertEquals(-2f, s.dy, 0f)
        assertEquals(setOf(Guide(true, 160f), Guide(false, 48f)), s.guides.toSet())
    }

    @Test fun snapsToEdgesAndMargin() {
        assertEquals(-2f, snap(Box(2f, 50f, 50f, 10f)).dx, 0f)
        assertEquals(1f, snap(Box(7f, 50f, 50f, 10f)).dx, 0f)
        assertEquals(-1f, snap(Box(263f, 20f, 50f, 10f)).dx, 0f)
        assertEquals(2f, snap(Box(100f, 84f, 20f, 10f)).dy, 0f)
    }

    @Test fun snapsToOtherElements() {
        val o = Box(50f, 20f, 60f, 30f)
        assertEquals(-3f, snap(Box(53f, 70f, 20f, 7f), o).dx, 0f)  // links bündig
        assertEquals(2f, snap(Box(88f, 70f, 20f, 7f), o).dx, 0f)   // rechts bündig
        assertEquals(-1f, snap(Box(119f, 70f, 20f, 7f), o).dx, 0f) // 1 mm daneben
        assertEquals(-2f, snap(Box(200f, 22f, 20f, 7f), o).dy, 0f) // oben bündig
    }

    @Test fun noSnapWhenFar() {
        val s = snap(Box(30f, 23f, 50f, 10f))
        assertEquals(Snap(0f, 0f, emptyList()), s)
    }

    @Test fun resizeSnapsOnlyFarEdges() {
        val s = Layout.snapResize(Box(3f, 3f, 306f, 40f), emptyList(), 320f, 96f, 8f, 8f, 6f)
        assertEquals(3f, s.dx, 0f); assertEquals(0f, s.dy, 0f)
    }

    @Test fun reanchorKeepsAnchor() {
        assertEquals(60f, Layout.reanchor(110f, 100f, 200f, 320f, 320f, 8f, 0f), 0f)
        assertEquals(8f, Layout.reanchor(8f, 100f, 200f, 320f, 400f, 8f, 1f), 0f)
        assertEquals(192f, Layout.reanchor(212f, 100f, 200f, 320f, 400f, 8f, 0f), 0f)
        assertEquals(35f, Layout.reanchor(40f, 50f, 60f, 320f, 320f, 8f, .5f), 0f)
    }

    @Test fun editedTextKeepsItsEdge() {
        val d = Doc(40, 12)
        // Linksbündig, aber zufällig genau in der Etikettmitte.
        val e = Element(1, Kind.TEXT, 110f, 20f, 100f, 20f, align = HAlign.LEFT, maxW = 200f, maxH = 30f)
        assertEquals(Box(110f, 15f, 200f, 30f), Layout.textBox(e))
        assertEquals(110f, Layout.refit(e, e.copy(w = 40f), d).x, 0f)
        assertEquals(110f, Layout.refit(e.copy(maxH = 0f, maxW = 0f), e.copy(w = 40f), d).x, 0f)
        val r = e.copy(align = HAlign.RIGHT)
        assertEquals(170f, Layout.refit(r, r.copy(w = 40f), d).x, 0f)
        // Neue Ausrichtung gilt im selben Kasten.
        assertEquals(270f, Layout.refit(e, r.copy(w = 40f), d).x, 0f)
        for (rot in 0..3) for (a in HAlign.entries) {
            val t = Element(1, Kind.TEXT, 50f, 30f, 20f, 40f, rot, align = a, maxW = 80f, maxH = 60f)
            val back = Layout.placeText(t, Layout.textBox(t))
            assertEquals(t.x, back.x, 0f); assertEquals(t.y, back.y, 0f)
        }
        // Auf dem Kopf stehend beginnt der Text rechts.
        val u = e.copy(rot = 2)
        assertEquals(170f, Layout.refit(u, u.copy(w = 40f), d).x, 0f)
    }

    @Test fun touchingShowsExactAlignment() {
        fun at(x: Float, y: Float = 30f, vararg o: Box) = Layout.touching(Box(x, y, 101f, 20f), o.toList(), 320f, 96f, 16f, 8f).toSet()
        assertEquals(emptySet<Guide>(), at(50f))
        assertEquals(setOf(Guide(true, 16f)), at(16f))
        assertEquals(setOf(Guide(true, 304f)), at(203f))
        // Ungerade Breite: Die Mitte liegt zwischen zwei Punkten und erscheint trotzdem genau einmal.
        assertEquals(1, (100..120).count { Guide(true, 160f) in at(it.toFloat()) })
        assertEquals(setOf(Guide(false, 48f)), at(50f, 38f))
        assertEquals(setOf(Guide(true, 50f), Guide(false, 70f)), at(50f, 70f, Box(50f, 70f, 30f, 9f)))
    }

    @Test fun counterSteps() {
        for ((a, b) in listOf("001" to "002", "1" to "2", "a" to "b", "9" to "10", "009" to "010", "999" to "1000", "z" to "aa", "Z" to "AA",
            "az" to "ba", "Az" to "Ba", "zz" to "aaa", "A9" to "A10", "INV-099" to "INV-100", "12b" to "12c", "7)" to "8)", "0" to "1"))
            assertEquals(a, b, Fields.next(a))
        for (bad in listOf("", "-", "ä")) assertNull(Fields.next(bad))
    }

    @Test fun fieldsInText() {
        val now = java.time.ZonedDateTime.of(2026, 3, 5, 7, 8, 9, 0, java.time.ZoneOffset.UTC)
        val t = "Nr. {Zähler:099} vom {Datum:dd.MM.yyyy}, {time:HH:mm} {x} {Datum+Uhrzeit:yyMMdd-HHmm}"
        assertEquals("Nr. 099 vom 05.03.2026, 07:08 {x} 260305-0708", Fields.expand(t, now))
        assertEquals("Nr. 101 vom 05.03.2026, 07:08 {x} 260305-0708", Fields.expand(t, now, 2))
        assertEquals(t.replace("099", "100"), Fields.advance(t))
        assertEquals(t.replace("099", "102"), Fields.advance(t, 3))
        assertEquals("{counter:b}-{counter:10}", Fields.advance("{counter:a}-{counter:9}"))
        // Ungültiges bleibt sichtbar stehen, Text ohne Felder unverändert.
        assertEquals("{date:QQQQQQQQ} {counter:-}", Fields.expand("{date:QQQQQQQQ} {counter:-}", now, 1))
        assertEquals("a {b} c:", Fields.expand("a {b} c:", now, 1))
        assertFalse(Fields.valid(Fields.find("{date:QQQQQQQQ}").single()))
        assertEquals("x {Datum:yy} y", Fields.withValue("x {Datum:yyyy} y", Fields.find("x {Datum:yyyy} y").single(), "yy"))
        for (type in Fields.Type.entries) for (de in listOf(true, false)) assertEquals(type, Fields.find(Fields.token(type, "1", de)).single().type)
    }

    @Test fun linksBetweenFields() {
        val texts = mapOf(1L to "K-{counter:007}", 2L to "x{field:1,3}", 3L to "{Feld:2}", 4L to "{field:5}", 5L to "{field:4}", 6L to "{field:9}", 7L to "{field:7}")
        fun show(id: Long) = Fields.links(texts[id]!!, texts).let { refs -> Fields.expand(texts[id]!!, step = 1, refs = refs) to Fields.find(texts[id]!!).all { Fields.valid(it, refs) } }
        assertEquals("K-008" to true, show(1))
        assertEquals("x008" to true, show(2))
        assertEquals("x008" to true, show(3))
        for (i in 4L..7L) assertEquals(texts[i] to false, show(i))
        assertEquals("", Fields.expand("{field:1,99}", refs = mapOf(1L to "abc")))
        assertEquals("{Feld:12,4} {field:3}", Fields.relocate("{Feld:2,4} {field:3}", mapOf(2L to 12L)))
        assertEquals("K-{counter:007} 007", Fields.unlink("{field:1} {field:1,3}", texts))
        for (bad in listOf("", "a", "0,0", "1,0", "1,")) assertFalse(Fields.valid(Fields.Field(Fields.Type.LINK, bad, 0..1), texts))
    }

    @Test fun alignAndDistribute() {
        val ref = Box(10f, 10f, 100f, 50f); val b = Box(0f, 0f, 20f, 10f)
        assertEquals(90f, Layout.align(b, AlignTo.RIGHT, ref).x, 0f)
        assertEquals(30f, Layout.align(b, AlignTo.V_CENTER, ref).y, 0f)
        assertEquals(listOf(0f, 90f, 45f), Layout.distribute(listOf(0f to 10f, 90f to 10f, 12f to 10f)))
    }

    @Test fun encodesOrientation() {
        // Obere linke Ecke des Etiketts: erste Zeile, letztes Bit (90° im Uhrzeigersinn).
        val d = encode(320, 96) { x, y -> x == 0 && y == 0 }
        assertEquals(10 + 320 * 12 + 3, d.size)
        assertArrayEquals(
            byteArrayOf(0x1b, 0x40, 0x1d, 0x76, 0x30, 0, 12, 0, 0x40, 1), d.copyOf(10))
        assertEquals(1, d[10 + 11].toInt())
        assertEquals(1, d.drop(10).dropLast(3).count { it.toInt() != 0 })
        assertArrayEquals(byteArrayOf(0x1b, 0x64, 0), d.takeLast(3).toByteArray())
        val r = encode(320, 96, rotate180 = true) { x, y -> x == 0 && y == 0 }
        assertEquals(0x80.toByte(), r[10 + 319 * 12])
    }

    @Test fun encodesOffsetAndClips() {
        val d = encode(10, 96, offsetX = 2, offsetY = 1) { x, y -> x == 0 && y == 0 || x == 9 && y == 95 }
        assertEquals(2, d[10 + 2 * 12 + 11].toInt())
        assertEquals(1, d.drop(10).dropLast(3).count { it.toInt() != 0 })
    }

    @Test fun skewLeansOnlyVerticalLines() {
        fun rows(rot: Boolean, skew: Int, x: Int) = encode(20, 96, rot, skew = skew) { px, _ -> px == x }.let { d ->
            // Zeile je Kopfpunkt, von oben nach unten.
            (0 until 96).map { a -> val col = 95 - a; (0 until 20).single { d[10 + it * 12 + col / 8].toInt() shr (7 - col % 8) and 1 == 1 } }
        }
        assertEquals(setOf(10), rows(false, 0, 10).toSet())
        val left = rows(false, -2, 10)
        assertEquals(9, left.first()); assertEquals(10, left[48]); assertEquals(11, left.last())
        // Gedreht bleibt die Korrektur am Druckkopf gleich.
        assertEquals(left, rows(true, -2, 9))
    }

    @Test fun calibrationComputesCorrection() {
        val d = Doc(30, 15)
        fun eval(side: Set<Int>, height: Set<Int>, skew: Set<Int>, edge: Set<Int> = emptySet()) = Calibration.evaluate(
            mapOf(Calibration.Ask.SIDE to side, Calibration.Ask.HEIGHT to height, Calibration.Ask.SKEW to skew, Calibration.Ask.EDGE to edge), d)
        assertEquals(Calibration.Result(0, 0, 0, 2, false), eval(setOf(3), setOf(3), setOf(3), setOf(0)))
        assertEquals(Calibration.Result(-3, -3, 0, null, false), eval(setOf(1, 2), setOf(1, 2), setOf(3)))
        assertTrue(eval(setOf(6), setOf(3), setOf(3)).again)
        // Schief stehender Kopf: Der Druck liegt überall 3 Punkte zu weit rechts und kippt oben um 6 Punkte nach rechts.
        val seen = (0 until 7).minByOrNull { i ->
            val y = (i + 0.5f) * 96 / 7
            kotlin.math.abs((i - 3) * 2 + 3 + 6 * (0.5f - (y + 0.5f) / 96))
        }!!
        val r = eval(setOf(seen), setOf(3), setOf(1))
        assertEquals(-6, r.skew); assertEquals(-3f, r.x.toFloat(), 1f)
    }

    @Test fun endlessLengthFollowsContent() {
        val text = Element(1, Kind.TEXT, x = 100f, y = 10f, w = 100f, h = 40f)
        val d = Doc(40, 15, elements = listOf(text), endless = true, autoLength = true)
        val f = Layout.fitLength(d)
        assertEquals(17, f.lengthMm); assertEquals(18f, f.elements[0].x, 0f)
        assertEquals(f, Layout.fitLength(f))
        assertEquals(d.copy(endless = false), Layout.fitLength(d.copy(endless = false)))
        // Der Rahmen wächst und schrumpft mit und zählt nicht als Inhalt.
        val framed = Layout.fitLength(d.copy(elements = listOf(Element(2, Kind.RECT, 12f, 4f, 296f, 88f), text)))
        assertEquals(framed.w - 24f, framed.elements[0].w, 0f)
        assertEquals(framed, Layout.fitLength(framed))
        assertTrue(framed.lengthMm in 20..22)
    }

    @Test fun endlessAddsEmptyFeed() {
        val e = encode(10, 96, tail = 8) { x, y -> x == 9 && y == 0 }
        assertEquals(10 + 18 * 12 + 3, e.size); assertEquals(18, e[8].toInt())
        assertEquals(1, e[10 + 9 * 12 + 11].toInt())
    }

    @Test fun placesNewElementsInFreeSpace() {
        fun f(size: Float, vararg t: Pair<Float, Float>) = Layout.freeStart(size, t.toList(), 320f, 8f)
        assertEquals(110f, f(100f), 0f)
        assertEquals(218f, f(60f, 110f to 210f), 0f)
        assertEquals(42f, f(60f, 110f to 300f), 0f)
        assertEquals(60f, f(200f, 110f to 210f), 0f)
    }

    @Test fun onlyCompatiblePrinters() {
        for (n in listOf("D30", "d30", "D30S", "D30_1234", "Q30", "Q30S", "D35", "Phomemo D30")) assertTrue(n, Found.isCompatible(n))
        for (n in listOf("EOS-FUNK", "Flower care", "ResMed 673960", "WL27600031", "easyTag290R3D0000673DBF", "M02", "D300"))
            assertFalse(n, Found.isCompatible(n))
    }

    @Test fun jsonRoundTrip() {
        val doc = Doc(50, 14, 4, listOf(
            Element(1, Kind.TEXT, 1.5f, 2f, 30f, 20f, 1, text = "Hällo\n\"x\"", font = "lato", size = 33f, bold = true, align = HAlign.RIGHT),
            Element(2, Kind.IMAGE, image = "a.png", dither = false, threshold = 99)))
        assertEquals(doc, docFromJson(doc.toJson()))
    }
}
