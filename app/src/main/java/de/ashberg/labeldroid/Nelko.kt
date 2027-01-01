package de.ashberg.labeldroid

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Nelko P21 und P22: Textkommandos nach Art von TSPL, dazu zwei binäre Statusabfragen. Das Protokoll hat
 * github.com/merlinschumacher/nelko-p21-print dokumentiert. [write] überträgt Bytes zum Drucker,
 * höchstens [chunk] auf einmal.
 */
class Nelko(private val chunk: Int = CHUNK, private val write: suspend (ByteArray) -> Unit) {
    /** [status] ist das Statusbyte des Druckers. */
    class Failure(val status: Int) : IOException("Status $status")

    /** Gespeichert im Drucker. [timer]: 0 nie, 1 = 15, 2 = 30, 3 = 60 Minuten. */
    data class Config(val firmware: String, val timer: Int, val beep: Boolean, val hardware: String? = null)

    /** Statusbyte und NFC-Chip der Rolle; ohne lesbaren Chip ist [code] null. Maße (Länge, Breite) und Lücke in mm;
     * bei Endlosband steht nur die Breite in [tape]. */
    data class Label(val status: Int, val code: String? = null, val endless: Boolean = false, val size: Pair<Int, Int>? = null, val gap: Int? = null, val tape: Int? = null)

    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    fun receive(bytes: ByteArray) { incoming.trySend(bytes) }

    /** Der Drucker verträgt nur eine Frage auf einmal; Antworten können in Stücken kommen. */
    private suspend fun ask(command: ByteArray, size: Int): ByteArray {
        while (incoming.tryReceive().isSuccess) { /* Reste verwerfen */ }
        write(command)
        var answer = ByteArray(0)
        try {
            withTimeout(3000) { while (answer.size < size) answer += incoming.receive() }
        } catch (_: TimeoutCancellationException) {
            throw IOException("?")
        }
        // Neuere Firmware antwortet teils länger; der Rest gehört nicht zur nächsten Frage.
        while (true) answer += withTimeoutOrNull(30) { incoming.receive() } ?: break
        return answer
    }

    private suspend fun ask(name: String, size: Int): List<Int> {
        val a = ask("$name?\r\n".toByteArray(), name.length + 1 + size)
        if (!String(a, Charsets.ISO_8859_1).startsWith("$name ")) throw IOException(name)
        return a.drop(name.length + 1).map { it.toInt() and 0xFF }
    }

    suspend fun config() = ask("CONFIG", 10).let { c -> Config("${c[5]}.${c[6]}.${c[7]}", c[8], c[9] != 0, "${c[2]}.${c[3]}.${c[4]}") }

    /** Ob der Akku gerade lädt; Stand der letzten Frage nach [battery]. Beim Laden meldet der Drucker immer 99 %. */
    var charging: Boolean? = null
        private set

    /** Ladung in Prozent, als zwei Dezimalziffern übertragen. */
    suspend fun battery() = ask("BATTERY", 2).also { charging = it[1] == 1 }[0].let { (it shr 4) * 10 + (it and 15) }.takeIf { it <= 100 }

    /** Firmware 4.2.14 antwortet nur mit Zeilenende, anders als dokumentiert. */
    suspend fun label(): Label = parse(ask(byteArrayOf(0x1b, 0x21, 0x6f) + CRLF, 16))

    suspend fun setBeep(on: Boolean) = write("BEEP ".toByteArray() + (if (on) 1 else 0) + CRLF)
    suspend fun setTimer(step: Int) = write("TIMER ".toByteArray() + step.toByte() + CRLF)

    /** [raster] kommt von [PrintEncoder.raster]; [tapeMm] ist die Breite des Etiketts. */
    suspend fun print(raster: ByteArray, tapeMm: Int, endless: Boolean, copies: Int, density: Int? = null, onProgress: (Float) -> Unit) {
        val label = ready(4000)
        val gap = if (endless) 0 else label.gap ?: DEFAULT_GAP
        val job = job(raster, tapeMm, gap, copies, DARKNESS.of(density))
        for (i in job.indices step chunk) {
            write(job.copyOfRange(i, minOf(i + chunk, job.size)))
            delay(PACE)
            onProgress(minOf(i + chunk, job.size).toFloat() / job.size)
        }
        // Ein angenommener Auftrag macht den Drucker beschäftigt. Bleibt er bereit, hat er ihn ohne Meldung verworfen.
        val started = try {
            val end = System.nanoTime() + START * 1_000_000
            var seen = false
            while (!seen && System.nanoTime() < end) {
                delay(200)
                val status = label().status
                if (status != 0 && !busy(status)) throw Failure(status)
                seen = busy(status)
            }
            seen
        } catch (e: IOException) { if (e is Failure) throw e else true }
        if (!started) throw Failure(DISCARDED)
        // Der Drucker meldet das Ende nicht von sich aus. Bleibt er stumm, gilt der Druck nach einer Weile als erledigt.
        try { ready(3000L + (raster.size / ROW_BYTES / DOTS_PER_MM + BLANK) * 150L * copies) } catch (e: IOException) { if (e is Failure && !busy(e.status)) throw e }
    }

    /**
     * Wartet, solange der Drucker beschäftigt ist, und meldet Fehler. Die Endzeit wird zwischen den Abfragen geprüft: Ein Abbruch
     * mitten in einer Abfrage sähe aus wie ein stummer Drucker.
     */
    private suspend fun ready(ms: Long): Label {
        val end = System.nanoTime() + ms * 1_000_000
        while (true) {
            val l = label()
            if (l.status == 0) return l
            if (!busy(l.status) || System.nanoTime() >= end) throw Failure(l.status)
            delay(300)
        }
    }

    companion object {
        private const val ROW_BYTES = HEAD_DOTS / 8
        /**
         * Größte Paketlänge; dazwischen braucht der Drucker eine kurze Pause. Firmware 4.2.14 verwirft Druckaufträge in Paketen
         * zu 20 Byte ohne Meldung, deshalb so groß, wie die Verbindung erlaubt.
         */
        const val CHUNK = 182
        private const val PACE = 15L
        /** So lange darf es dauern, bis der Druck beginnt; am echten P21 weniger als 1 s. */
        private const val START = 3000L
        /** Auf Band ohne Lücken schiebt der Drucker nach jedem Etikett so viele mm leer nach. */
        private const val BLANK = 40
        /** Kein Status des Druckers: Auftrag verworfen. */
        const val DISCARDED = -1
        /** Lücke der Originalrollen, falls der Chip nichts dazu sagt. */
        const val DEFAULT_GAP = 5
        val DARKNESS = Darkness(1..15, 15)
        private val CRLF = "\r\n".toByteArray()

        /** Vorschub oder Druck läuft noch. */
        fun busy(status: Int) = status == 0x02 || status == 0x20

        /** Ein Druckauftrag. Gesetzte Punkte sind dort 0, hier 1. */
        fun job(raster: ByteArray, tapeMm: Int, gap: Int, copies: Int, density: Int = DARKNESS.normal): ByteArray {
            val rows = raster.size / ROW_BYTES
            val head = "\r\nSIZE $tapeMm mm,${(rows + DOTS_PER_MM - 1) / DOTS_PER_MM} mm\r\nGAP $gap mm,0 mm\r\nDIRECTION 1,1\r\nDENSITY $density\r\nCLS\r\nBITMAP 0,0,$ROW_BYTES,$rows,1,"
            return head.toByteArray() + ByteArray(raster.size) { raster[it].toInt().inv().toByte() } + "\r\nPRINT $copies\r\n".toByteArray()
        }

        /** So lang (Zeilen) darf ein zusammengefasster Druck werden: wie das längste einzelne Etikett. */
        const val STRIP = 200 * DOTS_PER_MM

        /** Verteilt Druckbilder mit je [rows] Zeilen der Reihe nach auf möglichst lange Streifen; liefert je Streifen die Anzahl. */
        fun strips(rows: List<Int>, limit: Int = STRIP): List<Int> {
            val out = ArrayList<Int>()
            var used = 0
            for (r in rows) {
                if (out.isNotEmpty() && used + 1 + r <= limit) { out[out.lastIndex]++; used += 1 + r } else { out += 1; used = r }
            }
            return out
        }

        /** Ein Streifen aus mehreren Druckbildern, dazwischen eine gepunktete Schnittlinie, am Ende [tail] leere Zeilen. */
        fun strip(pages: List<ByteArray>, tail: Int): ByteArray {
            val cut = ByteArray(ROW_BYTES) { 0xCC.toByte() }
            return pages.reduce { a, b -> a + cut + b } + ByteArray(tail * ROW_BYTES)
        }

        fun parse(a: ByteArray): Label {
            val b = a.map { it.toInt() and 0xFF }
            val tag = b.subList(2, 14)
            if (tag.all { it == 0 } || crc(a.copyOf(14)) != (b[14] shl 8 or b[15])) return Label(b[0])
            val newer = b[3] shr 4 >= 2
            val endless = (if (newer) b[7] and 15 else b[7]) == 0
            return Label(b[0], tag.joinToString("") { "%02X".format(it) }, endless,
                (b[11] to b[13]).takeIf { !endless && it.first in Layout.LENGTHS && it.second in Layout.NARROW },
                b[8].takeIf { newer && it in 1..20 }, b[13].takeIf { endless && it in Layout.NARROW })
        }

        /** CRC16/MODBUS */
        fun crc(d: ByteArray): Int {
            var c = 0xFFFF
            for (x in d) {
                c = c xor (x.toInt() and 0xFF)
                repeat(8) { c = if (c and 1 != 0) c shr 1 xor 0xA001 else c shr 1 }
            }
            return c
        }
    }
}
