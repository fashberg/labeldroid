package de.ashberg.labeldroid

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Simulierter Detonger nach den Beschreibungen anderer Projekte; mit keinem echten Gerät geprüft. */
class DetongerTest {
    private fun bytes(hex: String) = hex.filter { it != ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Liest den Auftrag wie der Drucker und setzt daraus wieder das Bild zusammen. */
    private class Fake(pages: Boolean, val dpi: Int = 300, val dots: Int = 576, val silent: Boolean = false, val states: MutableList<Int> = mutableListOf(0), var room: Int = 50, val chunk: Int = 20) {
        val printer: Detonger = Detonger(pages) { take(it) }
        val rows = ArrayList<List<Int>>()
        val ends = ArrayList<Int>()
        var width = 0; var gap = -1; var darkness = -1; var asked = 0
        private fun reply(c: Int, vararg d: Int) {
            if (silent) return
            val body = intArrayOf(c, d.size, *d)
            val all = intArrayOf(0x1f, *body, body.sum().inv() and 0xFF)
            all.map { it.toByte() }.chunked(chunk).forEach { printer.receive(it.toByteArray()) }
        }
        private fun text(c: Int, s: String) = reply(c, *s.map { it.code }.toIntArray(), 0)
        private fun take(p: ByteArray) {
            val b = p.map { it.toInt() and 0xFF }
            var i = 0
            fun number(): Int { val n = b[i++]; return if (n < 0xC0) n else (n and 0x3F shl 8) or b[i++] }
            fun line(skip: Int, d: List<Int>) = List(skip) { 0 } + d + List(width - skip - d.size) { 0 }
            while (i < b.size) {
                val lead = b[i++]
                if (lead == 0x0c) { ends += rows.size; continue }
                val c = b[i++]
                if (lead == 0x1b) { assertEquals(0x4a, c); repeat(b[i++]) { rows += line(0, emptyList()) }; continue }
                assertEquals(0x1f, lead)
                if (c == 0x2b) { val skip = number(); val n = number(); rows += line(skip, b.subList(i, i + n)); i += n; continue }
                if (c == 0x2e) { repeat(number() + 1) { rows += rows.last() }; continue }
                val n = number(); val end = i + n
                when (c) {
                    0x20 -> {}
                    0x27 -> width = b[i]
                    0x42 -> gap = b[i]
                    0x43 -> darkness = b[i]
                    0x21 -> { val r = number(); val skip = number(); val l = line(skip, b.subList(i, end)); repeat(r + 1) { rows += l } }
                    0x22 -> { val r = number(); repeat(r + 1) { rows += line(0, emptyList()) } }
                    0x28 -> ends += rows.size
                    0x70 -> reply(c, if (states.size > 1) states.removeAt(0) else states[0], 1, 1, 0, 0, 0x35, 5, 0x10)
                    0x71 -> reply(c, dpi shr 8, dpi and 0xFF)
                    0x72 -> reply(c, dots shr 8, dots and 0xFF, 2, 0x3a, 0, 0, 0, 0)
                    0x77 -> { asked++; reply(c, room, 0, 0, 0, 0, 0, 0) }
                    0x79 -> text(c, "DP27P-Y4094C023")
                    0x7a -> reply(c, 0x26, 1, 4, 1, 4)
                    0x7c -> text(c, "3.1.20230620")
                    else -> fail("%02x".format(c))
                }
                i = end
                assertEquals(0x88, b[i++])
            }
        }
    }

    private fun image(rowBytes: Int, rows: Int) = ByteArray(rowBytes * rows).also { r ->
        for (y in 0 until rows) if (y !in 40..340 && y != rows - 1) { r[y * rowBytes + 3] = 0xF0.toByte(); r[y * rowBytes + rowBytes - 2] = (if (y < 380) 1 else y).toByte() }
    }

    @Test fun knowsModels() {
        for (n in listOf("P1", "P2", "P1-12345678", "P2_AB", "Detonger P2", "DP23", "DP23S-Y123", "DP230S", "DP27P-Y4094C023", "DP30S-Y1", "DP30", "DP300S", "DP305P-Y60870279")) Found("", n, 0).let {
            assertTrue(n, Found.isCompatible(n)); assertTrue(n, it.detonger && it.wide && it.endless && !it.phomemo && !it.nelko && !it.niimbot && !it.paced && !it.rollLock)
            assertEquals(n, if ("DP30" in n) BROAD_DOTS else WIDE_DOTS, it.head); assertEquals(n, Detonger.DARKNESS, it.darkness)
        }
        for (n in listOf("P21", "P22", "P21-X", "D30", "D30S")) assertFalse(n, Found("", n, 0).detonger)
        for (n in listOf("P3", "P12", "P20", "DP", "DP3", "DP4000", "HDP30", "DP30ABC")) assertFalse(n, Found.isCompatible(n))
    }

    @Test fun readsPrinter() = runBlocking {
        for (chunk in listOf(1, 7, 100)) {
            val d = Fake(false, chunk = chunk).printer
            assertEquals(Detonger.Details(300, 576, "3.1.20230620", "2.6", "Y4094C023"), d.connect())
            assertTrue(d.answers)
        }
        val quiet = Fake(false, silent = true).printer
        assertEquals(Detonger.Details(), quiet.connect()); assertFalse(quiet.answers)
    }

    /** Am DP27P und DP305P gelesene Antworten aus den Notizen von dz-print. */
    @Test fun answers() {
        val cover = bytes("1f 70 08 22 01 01 00 00 35 05 10 19")
        assertEquals(0x22, Detonger.answer(cover, 0x70)!![0].toInt())
        assertNull(Detonger.answer(cover.copyOf(11), 0x70)); assertNull(Detonger.answer(cover, 0x71))
        assertNull(Detonger.answer(bytes("1f 70 08 22 01 01 00 00 35 05 10 20"), 0x70)) // Prüfsumme falsch
        val name = bytes("1F 79 11 44 50 33 30 35 50 2D 59 36 30 38 37 30 32 37 39 00 CC")
        assertEquals(17, Detonger.answer(byteArrayOf(0x1f, 0) + cover + name, 0x79)!!.size)
    }

    @Test fun commands() {
        val r = ByteArray(48 * 3).also { it[2] = 1; it[50] = 1 }
        assertEquals("1f2002000188" + "1f27013088" + "1f42010288" + "1f43010588" + "1f2b020101" + "1f2e00" + "1b4a01" + "0c",
            Detonger.job(r, 48, false, 6, 1, false).joinToString("") { hex(it) })
        assertEquals("1f200088" + "1f27013088" + "1f42010088" + "1f43010e88" + "1f210301020188" + "1f22010088" + "1f280088",
            Detonger.job(r, 48, true, 15, 1, true).joinToString("") { hex(it) })
    }

    @Test fun printsTheImage() = runBlocking {
        for (pages in listOf(false, true)) for (rowBytes in listOf(48, 72, 120)) {
            val raster = image(rowBytes, 640)
            val f = Fake(pages, dots = rowBytes * 8, states = mutableListOf(0x0c, 1, 2, 0), room = 10)
            f.printer.connect()
            var last = 0f
            f.printer.print(raster, rowBytes, false, 2) { assertTrue(it > last); last = it }
            assertEquals(1f, last)
            assertEquals(listOf(640, 1280), f.ends); assertEquals(listOf(rowBytes, 2, 5), listOf(f.width, f.gap, f.darkness))
            val once = raster.map { it.toInt() and 0xFF }
            assertEquals(once + once, f.rows.flatten())
            assertTrue(f.asked > 1)
        }
    }

    @Test fun printsWithoutAnswers() = runBlocking {
        val f = Fake(false, silent = true)
        f.printer.print(image(48, 100), 48, true, 1, 15) {}
        assertEquals(listOf(100), f.ends); assertEquals(0 to 14, f.gap to f.darkness); assertEquals(0, f.asked)
    }

    @Test fun reportsErrors() = runBlocking {
        val open = Fake(false, states = mutableListOf(0x22)); open.printer.connect()
        try { open.printer.print(image(48, 100), 48, false, 1) {}; fail() } catch (e: Detonger.Failure) { assertEquals(0x22, e.status) }
        assertTrue(open.ends.isEmpty())
        val empty = Fake(true, states = mutableListOf(0, 1, 0x23)); empty.printer.connect()
        try { empty.printer.print(image(48, 100), 48, false, 1) {}; fail() } catch (e: Detonger.Failure) { assertEquals(0x23, e.status) }
    }

    @Test fun resolution() {
        assertEquals(1f, Detonger.scale(203)); assertEquals(300 / 203.2f, Detonger.scale(300))
        // 48 mm passen auch bei 300 dpi auf den Kopf mit 576 Punkten.
        assertTrue(WIDE_DOTS * Detonger.scale(300) <= 576)
    }
}
