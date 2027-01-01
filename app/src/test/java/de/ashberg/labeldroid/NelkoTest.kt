package de.ashberg.labeldroid

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Simulierter P21 nach der Beschreibung in nelko-p21-print. Am echten P21 (Firmware 4.2.14) geprüft. */
class NelkoTest {
    private fun bytes(hex: String) = hex.filter { it != ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val roll = bytes("000c01120300030112121528 0f0eed03")

    private class Fake(val states: MutableList<ByteArray>, val chunk: Int = 20) {
        val sent = ArrayList<ByteArray>()
        val printer: Nelko = Nelko { p -> sent += p; answer(p) }
        private fun reply(b: ByteArray) = b.asIterable().chunked(chunk).forEach { printer.receive(it.toByteArray()) }
        private fun answer(p: ByteArray) {
            val s = String(p, Charsets.ISO_8859_1)
            when {
                s == "CONFIG?\r\n" -> reply("CONFIG ".toByteArray() + byteArrayOf(0, 0xcb.toByte(), 0, 0, 3, 4, 2, 4, 1, 1) + "\r\n".toByteArray())
                s == "BATTERY?\r\n" -> reply("BATTERY ".toByteArray() + byteArrayOf(0x87.toByte(), 0) + "\r\n".toByteArray())
                s == "\u001b!o\r\n" -> reply(if (states.size > 1) states.removeAt(0) else states[0])
            }
        }
        fun job() = sent.filter { it[0] != 0x1b.toByte() }.fold(ByteArray(0)) { a, b -> a + b }
    }

    private fun state(status: Int) = roll.copyOf().also {
        it[0] = status.toByte()
        val c = Nelko.crc(it.copyOf(14)); it[14] = (c shr 8).toByte(); it[15] = c.toByte()
    }

    @Test fun readsPrinter() = runBlocking {
        for (chunk in listOf(1, 7, 20)) {
            val n = Fake(mutableListOf(roll), chunk).printer
            assertEquals(Nelko.Config("4.2.4", 1, true, "0.0.3"), n.config())
            assertEquals(87, n.battery())
            assertEquals(Nelko.Label(0, "011203000301121215280F0E", false, 40 to 14), n.label())
        }
    }

    @Test fun rollWithoutChip() {
        val empty = ByteArray(16).also { it[1] = 0x0c; val c = Nelko.crc(it.copyOf(14)); it[14] = (c shr 8).toByte(); it[15] = c.toByte() }
        assertEquals(Nelko.Label(0), Nelko.parse(empty))
        assertEquals(Nelko.Label(0), Nelko.parse(roll.copyOf().also { it[11] = 50 })) // Prüfsumme falsch
    }

    @Test fun endlessChip() {
        // Am P21 gelesen: Chip einer Endlosrolle in neuer und alter Kodierung.
        for (b in listOf("000c0122030003000012150a0f0e554f", "000c0112030003000000" + "15280f0e5ca8")) Nelko.parse(bytes(b)).let {
            assertTrue(it.endless); assertEquals(14, it.tape); assertNull(it.size)
        }
        assertNull(Nelko.parse(roll).tape)
    }

    @Test fun printJob() = runBlocking {
        val raster = PrintEncoder.raster(320, 96) { x, y -> x == 0 && y == 95 }
        val f = Fake(mutableListOf(roll, state(0x20), state(0x02), roll))
        var progress = 0f
        f.printer.print(raster, 14, false, 3) { progress = it }
        val head = "\r\nSIZE 14 mm,40 mm\r\nGAP 5 mm,0 mm\r\nDIRECTION 1,1\r\nDENSITY 15\r\nCLS\r\nBITMAP 0,0,12,320,1,".toByteArray()
        val image = ByteArray(3840) { 0xff.toByte() }.also { it[0] = 0x7f }
        assertArrayEquals(head + image + "\r\nPRINT 3\r\n".toByteArray(), f.job())
        assertTrue(f.sent.all { it.size <= Nelko.CHUNK })
        assertEquals(1f, progress)
        assertTrue(String(Nelko.job(raster, 12, 0, 1), Charsets.ISO_8859_1).contains("GAP 0 mm,0 mm"))
    }

    @Test fun reportsErrors() = runBlocking {
        for (states in listOf(listOf(state(4)), listOf(roll, state(0x24)), listOf(state(0x20), state(1)))) {
            val f = Fake(states.toMutableList())
            val e = runCatching { f.printer.print(ByteArray(120), 14, false, 1) {} }.exceptionOrNull()
            assertEquals(states.last()[0].toInt(), (e as Nelko.Failure).status)
        }
    }

    @Test fun noticesDiscardedJob() = runBlocking {
        // Mehrere gleichzeitig, damit die Wartezeit an verschiedenen Stellen der Abfrage abläuft.
        val all = List(20) { i -> async { delay(i * 13L); runCatching { Fake(mutableListOf(roll)).printer.print(ByteArray(120), 14, false, 1) {} }.exceptionOrNull() } }.awaitAll()
        for (e in all) assertEquals(Nelko.DISCARDED, (e as Nelko.Failure).status)
    }

    @Test fun endlessStrips() {
        assertEquals(listOf(5), Nelko.strips(List(5) { 120 }))
        assertEquals(listOf(4, 4, 2), Nelko.strips(List(10) { 399 }))
        assertEquals(listOf(1, 1), Nelko.strips(listOf(1600, 10)))
        assertEquals(listOf(1, 2), Nelko.strips(listOf(2000, 10, 10)))
        val a = ByteArray(24) { 1 }; val b = ByteArray(12) { 2 }
        assertArrayEquals(a + ByteArray(12) { 0xCC.toByte() } + b + ByteArray(36), Nelko.strip(listOf(a, b), 3))
        assertArrayEquals(a, Nelko.strip(listOf(a), 0))
    }

    @Test fun settings() = runBlocking {
        val f = Fake(mutableListOf(roll))
        f.printer.setBeep(true); f.printer.setTimer(3)
        assertArrayEquals("BEEP \u0001\r\nTIMER \u0003\r\n".toByteArray(), f.job())
    }

    @Test fun knownRolls() {
        for (p in listOf(Paper(40, 14), Paper(50, 50, round = true), Paper(65, 14, endless = true), Paper(40, 12, endless = true, autoLength = true)))
            assertEquals(p, Rolls.read(Rolls.write(p)))
        // Schon vor 1.17 gespeicherte Einträge.
        assertEquals(Paper(40, 12), Rolls.read("40x12")); assertEquals(Paper(50, 50, round = true), Rolls.read("50x50xr"))
        for (s in listOf("", "40", "axb", "40x12xq")) assertNull(s, Rolls.read(s))
    }

    @Test fun names() {
        for (n in listOf("P21", "P22", "Nelko P21", "P21-1234")) assertTrue(n, Found("", n, 0).nelko && Found.isCompatible(n))
        for (n in listOf("P210", "XP21", "P2", "D110")) assertFalse(n, Found.isNelko(n))
        assertTrue(Found("", "Nelko P21", 0).blankFeed); assertFalse(Found("", "P22", 0).blankFeed); assertFalse(Found("", "D30", 0).blankFeed)
        assertTrue(Found("", "D30", 0).phomemo)
    }
}
