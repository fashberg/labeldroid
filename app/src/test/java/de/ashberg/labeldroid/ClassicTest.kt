package de.ashberg.labeldroid

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Serieller Kanal über klassisches Bluetooth, mit Rohren statt Funk. */
class ClassicTest {
    @Test fun findsPrinters() {
        val le = Found("A1", "P2-1", -50); val spp = Found("B1", "P2-1", -60, classic = true); val other = Found("C1", "PM-241-BT", 0, classic = true)
        assertEquals(listOf(le), Found.merge(listOf(le), spp))
        assertEquals(listOf(le), Found.merge(listOf(spp), le))
        assertEquals(listOf(le, other), Found.merge(listOf(le), other))
        assertEquals(listOf(other.copy(rssi = -40)), Found.merge(listOf(other), other.copy(rssi = -40)))
        assertEquals(listOf(le), Found.merge(listOf(le), le.copy(classic = true)))
        // Gleichnamige Drucker auf demselben Weg bleiben getrennt.
        assertEquals(2, Found.merge(listOf(le), le.copy(address = "A2")).size)
        for (n in listOf("P1-1", "DP30S", "PM-241-BT", "D450BT", "M421")) assertTrue(n, Found("", n, 0).viaClassic)
        for (n in listOf("D30", "P21", "D110-1", "M110", "M220")) assertFalse(n, Found("", n, 0).viaClassic)
    }

    @Test fun talksAndNoticesTheEnd() = runBlocking {
        val far = PipedOutputStream(); val sent = java.io.ByteArrayOutputStream(); val lost = CountDownLatch(1)
        val got = java.io.ByteArrayOutputStream(); val line = Classic(PipedInputStream(far), sent) {}
        line.listen({ got.write(it) }) { lost.countDown() }
        line.write(byteArrayOf(1, 2)); line.write(byteArrayOf(3))
        assertArrayEquals(byteArrayOf(1, 2, 3), sent.toByteArray())
        far.write(byteArrayOf(7, 8, 9)); far.close()
        assertTrue(lost.await(5, TimeUnit.SECONDS)); assertFalse(line.open); assertArrayEquals(byteArrayOf(7, 8, 9), got.toByteArray())
    }

    /** Ein Drucker, der nichts mehr annimmt, darf den Abbruch nicht aufhalten. */
    @Test fun cancelsABlockedWrite() = runBlocking {
        val closed = CountDownLatch(1)
        val stuck = object : OutputStream() { override fun write(b: Int) { closed.await(); throw IOException("zu") } }
        val line = Classic(PipedInputStream(PipedOutputStream()), stuck) { closed.countDown() }
        val job = launch(Dispatchers.Default) { line.write(byteArrayOf(1)) }
        delay(100); withTimeout(2000) { job.cancelAndJoin() }
        assertEquals(0L, closed.count)
        try { Classic.blocking(50, {}) { Thread.sleep(300) }; fail() } catch (_: IOException) {}
    }

    /** Detonger über den seriellen Kanal: Frage und Antwort. */
    @Test fun detongerAnswers() = runBlocking {
        val back = PipedOutputStream(); lateinit var p: Detonger
        val printer = object : OutputStream() {
            override fun write(b: Int) = error("")
            override fun write(b: ByteArray, off: Int, len: Int) {
                when (b[off + 1].toInt()) { 0x71 -> back.write(byteArrayOf(0x1f, 0x71, 2, 0, 0xCB.toByte(), 0x88.toByte())); 0x72 -> back.write(byteArrayOf(0x1f, 0x72, 4, 1, 0x80.toByte(), 2, 0x3a, 0x88.toByte())) }
                back.flush()
            }
        }
        val line = Classic(PipedInputStream(back), printer) {}
        p = Detonger(false) { line.write(it) }
        line.listen({ p.receive(it) }) {}
        assertEquals(Detonger.Details(203, 384), p.connect())
    }
}
