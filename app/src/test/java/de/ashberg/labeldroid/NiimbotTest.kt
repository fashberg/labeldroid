package de.ashberg.labeldroid

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Druckt auf einen simulierten Drucker und vergleicht mit dem, was niimbluelib 0.50.1 für dasselbe Bild sendet. */
class NiimbotTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(hex: String) = hex.filter { it != ' ' }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Antwortet wie ein Drucker; [special] überschreibt einzelne Kommandos, null heißt keine Antwort. */
    private class Fake(val model: String, val connect: Int, val status: String = "", val head: Int = 0, val chunk: Int = 20,
        val special: Map<Int, ByteArray?> = emptyMap()) {
        val sent = ArrayList<ByteArray>()
        private var copies = 0
        private var polls = 0
        val printer: Niimbot = Niimbot { p -> sent += p; answer(p) }

        private fun reply(cmd: Int, vararg d: Int) = raw(Niimbot.packet(cmd, ByteArray(d.size) { d[it].toByte() }))
        private fun raw(b: ByteArray) = b.asIterable().chunked(chunk).forEach { printer.receive(it.toByteArray()) }

        private fun answer(p: ByteArray) {
            val b = if (p[0].toInt() == 3) p.drop(1).toByteArray() else p
            val d = b.drop(4).dropLast(3).map { it.toInt() and 0xFF }
            val cmd = b[2].toInt() and 0xFF
            if (cmd in special) { special[cmd]?.let(::raw); return }
            when (cmd) {
                0xc1 -> reply(0xc2, connect)
                0xa5 -> raw(hexBytes(status))
                0x40 -> when (d[0]) {
                    8 -> raw(hexBytes(model))
                    10 -> reply(0x4a, 3)
                    9 -> reply(0x49, 5, 0x22)
                    12 -> reply(0x4c, 5, 0x1e)
                    11 -> reply(0x4b, *"G326030306".map { it.code }.toIntArray())
                }
                0xdc -> if (head == 0) reply(0, 1) else reply(0xde, 4, 1, 4, 23, head shr 8, head and 255, 2, 2, 1, 0)
                0x21 -> reply(0x31, 1); 0x23 -> reply(0x33, 1); 0x20 -> reply(0x30, 1); 0x03 -> reply(4, 1); 0x86 -> reply(0xd3, d[0], d[1], 1); 0x01 -> reply(2, 1)
                0x13 -> { if (d.size >= 6) copies = d[5]; reply(0x14, 1) }
                0x15 -> { copies = d[1]; reply(0x16, 1) }
                0xe3 -> { reply(0xe4, 1); for (i in 1..copies) reply(0xe0, 0, i) }
                0xa3 -> { polls++; reply(0xb3, 0, minOf(polls, copies), 100, 100) }
                0xf3 -> reply(0xf4, 1)
            }
        }
        private fun hexBytes(h: String) = h.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    private val raster = PrintEncoder.raster(500, 96) { x, y ->
        x < 3 || x < 21 && (x * 7 + y * 3) % 11 < 4 || x in 21..30 && y == x || x in 271..490 && y < 50 || x > 490 && y % 40 == 0
    }
    /** Dasselbe Muster für 48-mm-Köpfe. */
    private val wide = PrintEncoder.raster(500, 384, head = 384) { x, y ->
        x < 3 || x < 21 && (x * 7 + y * 3) % 11 < 4 || x in 21..30 && y == x || x in 271..490 && y < 50 || x > 490 && y % 40 == 0
    }
    private val golden = listOf("/niimbot.txt", "/niimbot384.txt").flatMap { javaClass.getResource(it)!!.readText().trim().lines() }.associate { l ->
        l.split(" ").let { it[0] to it.drop(1) }
    }

    private fun check(fake: Fake, task: Niimbot.Task, name: String, expected: String = task.name, raster: ByteArray = this.raster, dots: Int = 96, copies: Int = 3) = runBlocking {
        val d = fake.printer.connect()
        assertEquals(task, d.task); assertEquals(name, d.model.name); assertEquals(fake.head, d.headDots)
        assertEquals(75, d.battery); assertEquals("G326030306", d.serial)
        fake.sent.clear()
        val progress = ArrayList<Float>()
        fake.printer.print(raster, copies, dots) { progress += it }
        // Wie oft der Status abgefragt wird, hängt nur vom Drucker ab.
        val poll = hex(Niimbot.packet(0xa3, byteArrayOf(1)))
        val end = hex(Niimbot.packet(0xe3, byteArrayOf(1)))
        fun norm(l: List<String>) = l.take(l.indexOf(end) + 1) + l.drop(l.indexOf(end) + 1).filter { it != poll }
        assertEquals(norm(golden[expected]!!), norm(fake.sent.map(::hex)))
        assertEquals(1f, progress.last(), 0f); assertEquals(progress.sorted(), progress)
    }

    // Antworten von D110 (13.14) und D110_M (4.23) aus Mitschnitten in niimbluelib.
    private val statusV4 = "5555b5103030232800c80000000a00030112ee0092aaaa"
    private val statusV3 = "5555b5103030032000c80000000f0102040198 00dfaaaa".replace(" ", "")
    private fun model(id: Int) = hex(Niimbot.packet(0x48, byteArrayOf((id shr 8).toByte(), id.toByte())))

    @Test fun oldD11() = check(Fake(hex(Niimbot.packet(0x48, byteArrayOf(2))), 1), Niimbot.Task.D11_V1, "D11")
    @Test fun d110() = check(Fake("555548020900 43aaaa".replace(" ", ""), 2), Niimbot.Task.D110, "D110")
    @Test fun newerD11() = check(Fake(model(512), 2, chunk = 1), Niimbot.Task.D110, "D11")
    @Test fun d101() = check(Fake(model(2560), 3, statusV3, head = 192), Niimbot.Task.B1, "D101")
    @Test fun d11h() = check(Fake(model(528), 3, statusV4, head = 144), Niimbot.Task.D110M_V4, "D11_H")

    @Test fun b1() = check(Fake(model(4096), 3, statusV3, head = 384), Niimbot.Task.B1, "B1", "B1_384", wide, 384)
    @Test fun b21() = check(Fake(model(768), 1, head = 384), Niimbot.Task.B21_V1, "B21", "B21_V1", wide, 384, 2)
    @Test fun b21l2b() = check(Fake(model(769), 1, head = 384), Niimbot.Task.B21_L2B, "B21_L2B", "B21_L2B", wide, 384, 2)
    @Test fun b21s() = check(Fake(model(777), 2, head = 384), Niimbot.Task.D110, "B21S", "D110_384", wide, 384)

    @Test fun choosesTaskByProtocol() {
        assertEquals(4, Niimbot.protocolVersion(bytes(statusV4).copyOfRange(4, 20)))
        assertEquals(3, Niimbot.protocolVersion(bytes(statusV3).copyOfRange(4, 20)))
        assertEquals(Niimbot.Task.D110M_V4, Niimbot.task(2320, 4))
        assertEquals(Niimbot.Task.B1, Niimbot.task(2320, 3))
        assertNull(Niimbot.task(531, 3))
    }

    private fun failure(f: suspend () -> Unit): Int = runBlocking {
        try { f(); fail("kein Fehler"); 0 } catch (e: Niimbot.Failure) { e.code }
    }

    @Test fun reportsErrors() {
        // Unbekanntes Modell: B18.
        assertEquals(Niimbot.Failure.MODEL, failure { Fake(model(3584), 3, statusV3).printer.connect() })
        assertEquals(Niimbot.Failure.TIMEOUT, failure { Fake(model(2304), 2, special = mapOf(0x40 to null)).printer.connect() })
        val open = Fake(model(2304), 2, special = mapOf(0xe3 to Niimbot.packet(0xdb, byteArrayOf(1))))
        assertEquals(1, failure { open.printer.connect(); open.printer.print(raster, 1) {} })
        // Auch nach einem Fehler wird der Auftrag beendet.
        assertEquals(0xf3.toByte(), open.sent.last()[2])
        val empty = Fake(model(2304), 2, special = mapOf(0xa3 to Niimbot.packet(0xb3, byteArrayOf(0, 0, 0, 0, 0, 0, 2, 0, 0, 0))))
        assertEquals(2, failure { empty.printer.connect(); empty.printer.print(raster, 1) {} })
    }

    @Test fun skipsGarbage() = runBlocking {
        val f = Fake(model(2304), 2)
        f.printer.receive(bytes("ff 55 00 55 55 4a 01 03 00 aa aa"))
        assertEquals("D110", f.printer.connect().model.name)
    }

    private val tagD110 = "55551b27881dab43d38c00000830323238323238 3010505a3147333131333330303030333835 00fc004d01c7aaaa".replace(" ", "")

    // Chip: Mitschnitt eines D110; Papiermaße: Mitschnitt eines B21 Pro mit 66 × 40 mm, zu breit für die D-Serie.
    @Test fun readsRoll() = runBlocking {
        val paper = "00460 30b01003c029401d80190 0000000000".replace(" ", "")
        assertNull(Niimbot.paperSize(bytes(paper)))
        assertEquals(66 to 40, Niimbot.paperSize(bytes(paper), Layout.WIDE))
        val narrow = bytes(paper).also { it[7] = 1; it[8] = 0x90.toByte(); it[11] = 0; it[12] = 0x78 }
        assertEquals(40 to 12, Niimbot.paperSize(narrow))
        assertNull(Niimbot.paperSize(bytes("00230023")))
        suspend fun roll(vararg s: Pair<Int, ByteArray?>) = Fake(model(2304), 2, special = mapOf(*s)).printer.roll()
        val refused = Niimbot.packet(0, byteArrayOf(1))
        val r = roll(0x1a to bytes(tagD110), 0x59 to refused)!!
        assertEquals(Niimbot.Roll("02282280", 252, 77), r); assertEquals(175, r.left)
        assertEquals(40 to 12, roll(0x1a to refused, 0x59 to Niimbot.packet(0x69, narrow))!!.size)
        // Rolle ohne Chip: Die Antwort ist ein einzelnes Byte.
        assertNull(roll(0x1a to Niimbot.packet(0x1b, byteArrayOf(0)), 0x59 to null))
    }

    /** Fragt die Stücke einer Datei an wie ein Drucker beim Flashen. */
    private class FlashFake(val size: Int, val rejectAt: Int = -1, val checkOk: Int = 1) {
        val sent = ArrayList<ByteArray>()
        val printer: Niimbot = Niimbot { p -> sent += p; answer(p) }
        private fun reply(cmd: Int, chunk: Int, vararg d: Int) = Niimbot.flashPacket(cmd, chunk, ByteArray(d.size) { d[it].toByte() })
            .asIterable().chunked(7).forEach { printer.receive(it.toByteArray()) }
        private fun answer(p: ByteArray) {
            when (p[2].toInt() and 0xFF) {
                0xf5 -> { printer.receive(Niimbot.packet(0xf6, byteArrayOf(1))); reply(0x90, 0, 1) }
                0x91 -> reply(0x9a, 0, 1)
                0x9b -> { val n = p[4].toInt(); if (n == rejectAt) reply(0x9e, 0, 0) else reply(0x9a, n + 1, 1) }
                0x9c -> reply(0x9d, 0, checkOk)
                0x92 -> reply(0x9e, 0, 1)
            }
        }
    }

    private val firmware = Firmware.Image(ByteArray(450) { (it * 31 + 7).toByte() }, Firmware.Version(4, 23))

    @Test fun flashesLikeNiimbluelib() = runBlocking {
        val f = FlashFake(450)
        val progress = ArrayList<Float>()
        f.printer.flash(firmware) { progress += it }
        assertEquals(golden["FLASH"], f.sent.map(::hex))
        assertEquals(1f, progress.last(), 0f)
    }

    @Test fun stopsRejectedFirmware() {
        val f = FlashFake(450, rejectAt = 0)
        assertEquals(Niimbot.Failure.FIRMWARE, failure { f.printer.flash(firmware) {} })
        val bad = FlashFake(450, checkOk = 0)
        assertEquals(Niimbot.Failure.FIRMWARE, failure { bad.printer.flash(firmware) {} })
        // Ohne bestandene Prüfung darf nichts übernommen werden.
        for (x in listOf(f, bad)) assertFalse(x.sent.any { it[2] == 0x92.toByte() })
    }

    private fun details(id: Int, name: String, major: Int, minor: Int) =
        Niimbot.Details(id, Niimbot.Model(name, 203, 2), Niimbot.Task.D110, 0, null, 75, Firmware.Version(major, minor))

    private fun headed(version: Int, model: Int): ByteArray {
        val body = ByteArray(300) { it.toByte() }
        fun le(v: Long, n: Int) = ByteArray(n) { (v shr 8 * it).toByte() }
        val h = byteArrayOf(0x18, 0, 0, 0) + le(300, 4) + le(Firmware.crc(body), 4) + ByteArray(8) + le(version.toLong(), 2) + le(model.toLong(), 2)
        return (h + le(Firmware.crc(h), 4) + body).also { it[1] = 0x55; it[2] = 0x11 }
    }

    private fun problem(data: ByteArray, d: Niimbot.Details) =
        try { Firmware.check(data, d); null } catch (e: Firmware.Rejected) { e.problem }

    @Test fun checksFirmwareFile() {
        val m = details(2320, "D110_M", 4, 23)
        assertEquals(Firmware.Version(4, 31), Firmware.check(headed(431, 2320), m).version)
        assertEquals(Firmware.Problem.WRONG_MODEL, problem(headed(423, 528), m))
        assertEquals(Firmware.Problem.WRONG_MAJOR, problem(headed(523, 2320), m))
        assertEquals(Firmware.Problem.DAMAGED, problem(headed(423, 2320).also { it[100] = 0 }, m))
        assertEquals(Firmware.Problem.DAMAGED, problem(headed(423, 2320).also { it[20] = 0 }, m))
        assertEquals(Firmware.Problem.DAMAGED, problem(headed(423, 2320).copyOf(200), m))
        assertEquals(Firmware.Problem.UNKNOWN_FILE, problem(ByteArray(500), m))
        assertEquals(Firmware.Problem.UNKNOWN_FILE, problem(ByteArray(0), m))
        assertEquals(Firmware.Problem.NO_VERSION, problem(headed(423, 2320), m.copy(firmware = null)))
    }

    @Test fun knowsFirmwareWithoutChipLock() {
        assertEquals(Firmware.Version(13, 14), Firmware.withoutChip(details(2304, "D110", 13, 15)))
        for (d in listOf(details(2304, "D110", 13, 14), details(2304, "D110", 7, 15), details(2320, "D110_M", 13, 15), details(2304, "D110", 13, 15).copy(firmware = null)))
            assertNull(Firmware.withoutChip(d))
    }

    /** Pakete wie von niimbluelib 0.50.1; Antwort auf die Abschaltzeit aus einem Mitschnitt. */
    @Test fun printerSettings() = runBlocking {
        val sound = Niimbot.packet(0x68, byteArrayOf(2, 2, 1))
        val f = Fake(model(2304), 2, special = mapOf(0x58 to sound, 0x40 to bytes("5555470103 45aaaa"), 0x27 to Niimbot.packet(0x37, byteArrayOf(1))))
        assertEquals(Niimbot.Settings(true, true, 3), f.printer.settings())
        f.printer.setPowerSound(true); f.printer.setConnectSound(false); f.printer.setShutdown(3)
        assertEquals(listOf("555558030202015aaaaa", "5555580302010159aaaa", "555540010746aaaa", "5555580301020159aaaa", "555558030101005baaaa", "555527010325aaaa"),
            f.sent.map(::hex))
        // Unbekannte Kommandos lehnt der Drucker ab: beim Lesen kein Fehler, beim Ändern schon.
        val refused = Niimbot.packet(0, byteArrayOf(1))
        val old = Fake(model(2304), 2, special = mapOf(0x58 to refused, 0x40 to refused, 0x27 to refused)).printer
        assertEquals(Niimbot.Settings(), old.settings())
        assertEquals(Niimbot.Failure.REFUSED, failure { old.setShutdown(1) })
        assertNull(Fake(model(2304), 2, special = mapOf(0x58 to refused, 0x40 to Niimbot.packet(0x47, byteArrayOf(9)))).printer.settings().shutdown)
    }

    /** Nur mit den Originaldateien: FIRMWARE_DIR=… ./gradlew testDebugUnitTest */
    @Test fun recognisesOriginalFiles() {
        val dir = System.getenv("FIRMWARE_DIR")?.let(::File)
        assumeTrue(dir != null)
        val ids = mapOf("D11" to 512, "D110" to 2304, "D101" to 2560, "D110_M" to 2320, "D11_H" to 528)
        val files = dir!!.listFiles { f -> f.extension == "bin" }!!
        assertTrue(files.size >= 32)
        for (f in files) {
            val (model, version) = f.nameWithoutExtension.let { it.substringBeforeLast("_") to it.substringAfterLast("_") }
            val (a, b) = version.split(".").map { it.toInt() }
            assertEquals(f.name, Firmware.Version(a, b), Firmware.check(f.readBytes(), details(ids[model]!!, model, a, b)).version)
            assertEquals(f.name, Firmware.Problem.WRONG_MAJOR, problem(f.readBytes(), details(ids[model]!!, model, a + 1, b)))
            assertEquals(f.name, Firmware.Problem.WRONG_MODEL, problem(f.readBytes(), details(1, "X", a, b)))
        }
    }

    @Test fun readsVersions() = runBlocking {
        // D110: 05 22 bedeutet 13.14, D110_M: 04 17 bedeutet 4.23 (Mitschnitte aus niimbluelib).
        assertEquals("13.14 / 13.10", Fake(model(2304), 2).printer.connect().let { "${it.firmware} / ${it.hardware}" })
        assertEquals("4.23 / 4.01", Fake(model(2320), 3, statusV4, head = 96).printer.connect().let { "${it.firmware} / ${it.hardware}" })
    }

    @Test fun recognisesNames() {
        for (n in listOf("D11-G123456", "D110-G326030306", "D110_M-H322063", "D11_H-F1234", "D11S", "D101-A1", "B1-G123", "B21")) {
            assertTrue(n, Found.isCompatible(n)); assertTrue(n, Found.isNiimbot(n))
        }
        for (n in listOf("D30", "Phomemo D30", "B1 Pro", "M110", "D1100", "D11X")) assertFalse(n, Found.isNiimbot(n))
    }
}
