package de.ashberg.labeldroid

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Protokoll der NIIMBOT-Drucker der D-Serie sowie von B1 und B21, nach niimbluelib (MIT, https://github.com/MultiMote/niimbluelib).
 * Die Klasse kennt kein Bluetooth: [send] verschickt ein Paket, [receive] bekommt alles, was der Drucker meldet.
 */
class Niimbot(private val send: suspend (ByteArray) -> Unit) {
    /** [code]: Fehlernummer des Druckers (ab 1) oder eine der Konstanten. */
    class Failure(val code: Int, val detail: String = "") : IOException("NIIMBOT $code $detail") {
        companion object { const val REFUSED = 0; const val TIMEOUT = -1; const val MODEL = -2; const val FIRMWARE = -3 }
    }

    /** [chunk] gibt es nur in den Paketen zum Flashen. */
    class Packet(val cmd: Int, val data: ByteArray, val chunk: Int = 0)

    /** Die Modelle unterscheiden sich im Ablauf des Drucks; Namen wie in niimbluelib. */
    enum class Task { D11_V1, D110, B1, D110M_V4, B21_V1, B21_L2B }

    /** [density] ist die übliche Druckstärke; die Modelle mit 2 kennen drei Stufen, die mit 3 fünf. */
    data class Model(val name: String, val dpi: Int, val density: Int) { val darkness get() = Darkness(1..2 * density - 1, density) }

    data class Details(val id: Int, val model: Model, val task: Task, val headDots: Int, val serial: String?, val battery: Int?,
        val firmware: Firmware.Version? = null, val hardware: Firmware.Version? = null)

    /**
     * Eingelegte Rolle. [barcode], [total] und [used] stehen auf dem RFID-Chip von Originalrollen, [size] (Länge, Breite
     * in mm) misst nur ein Teil der Modelle. [tape] ist die Breite von Endlosband (nur Nelko).
     */
    data class Roll(val barcode: String? = null, val total: Int = 0, val used: Int = 0, val size: Pair<Int, Int>? = null, val tape: Int? = null) {
        val left get() = if (total > 0) (total - used).coerceAtLeast(0) else null
    }

    var details: Details? = null
        private set

    // ---- Empfang ------------------------------------------------------------------------------

    private val replies = Channel<Packet>(Channel.UNLIMITED)
    private val pageIndex = MutableStateFlow(0)
    private var buf = ByteArray(0)

    /** Setzt Pakete aus beliebig zerteilten Meldungen zusammen; Unlesbares wird übersprungen. */
    fun receive(bytes: ByteArray) {
        buf += bytes
        while (buf.size >= 4) {
            val flash = u8(buf, 2) in FLASH_REPLIES
            if (flash && buf.size < 6) return
            val size = if (flash) u8(buf, 5) + 12 else u8(buf, 3) + 7
            if (u8(buf, 0) == HEAD && u8(buf, 1) == HEAD) {
                if (buf.size < size) return
                if (flash) {
                    val p = Packet(u8(buf, 2), buf.copyOfRange(6, size - 6), u16(buf, 3))
                    if (flashPacket(p.cmd, p.chunk, p.data).contentEquals(buf.copyOf(size))) {
                        replies.trySend(p)
                        buf = buf.copyOfRange(size, buf.size)
                        continue
                    }
                    buf = buf.copyOfRange(1, buf.size)
                    continue
                }
                val data = buf.copyOfRange(4, size - 3)
                val cmd = u8(buf, 2)
                if (u8(buf, size - 1) == TAIL && u8(buf, size - 2) == TAIL && u8(buf, size - 3) == checksum(cmd, data)) {
                    if (cmd == 0xe0 && data.size == 2) pageIndex.value = u16(data, 0) else replies.trySend(Packet(cmd, data))
                    buf = buf.copyOfRange(size, buf.size)
                    continue
                }
            }
            buf = buf.copyOfRange(1, buf.size)
        }
    }

    private suspend fun ask(cmd: Int, data: ByteArray, answers: Set<Int>, timeout: Long = 1000): ByteArray {
        while (replies.tryReceive().isSuccess) { /* Antworten auf frühere Fragen verwerfen */ }
        send(packet(cmd, data))
        return withTimeoutOrNull(timeout) {
            var r = replies.receive()
            while (r.cmd !in answers && r.cmd != 0xdb && r.cmd != 0x00) r = replies.receive()
            if (r.cmd == 0xdb) throw Failure(r.data.firstOrNull()?.toInt()?.and(0xFF)?.takeIf { it > 0 } ?: 0xFF)
            if (r.cmd == 0x00) throw Failure(Failure.REFUSED, "%02x".format(cmd))
            r.data
        } ?: throw Failure(Failure.TIMEOUT, "%02x".format(cmd))
    }

    private suspend fun info(type: Int) = ask(0x40, bytes(type), setOf(0x40 + type), 1500)

    // ---- Verbinden ----------------------------------------------------------------------------

    suspend fun connect(): Details {
        val protocol = when (u8(ask(0xc1, bytes(1), setOf(0xc2), 3000), 0)) {
            2 -> 1
            3 -> protocolVersion(ask(0xa5, bytes(1), setOf(0xb5), 1500))
            else -> 0
        }
        val m = info(8)
        val id = if (m.size == 1) u8(m, 0) shl 8 else u16(m, 0)
        val model = MODELS[id]
        val task = model?.let { task(id, protocol) } ?: throw Failure(Failure.MODEL, "$id/$protocol")
        val serial = optional { info(11) }?.let { s ->
            if (s.size >= 8) String(s, Charsets.US_ASCII) else s.takeIf { it.size >= 4 }?.joinToString("") { "%02X".format(it) }
        }
        val battery = battery()
        // Ältere Modelle kennen die Abfrage nicht; dann bleibt die Kopfbreite 0 = unbekannt.
        val more = optional { ask(0xdc, bytes(3), setOf(0xdd, 0xde, 0xdf, 0xd9)) }?.takeIf { it.size == 10 }
        // Neuere melden Haupt- und Unterversion je in einem Byte, ältere eine gemeinsame Zahl (0x0522 = 13.14).
        val old = { b: ByteArray? -> b?.takeIf { it.size == 2 }?.let { u16(it, 0) }?.let { Firmware.Version(it / 100, it % 100) } }
        val hardware = if (more != null) Firmware.Version(u8(more, 0), u8(more, 1)) else old(optional { info(12) })
        val firmware = if (more != null) Firmware.Version(u8(more, 2), u8(more, 3)) else old(optional { info(9) })
        return Details(id, model, task, more?.let { u16(it, 4) } ?: 0, serial, battery, firmware, hardware).also { details = it }
    }

    /** Akkustand in Prozent. Bleibt die Antwort aus, ist die Verbindung tot und es gibt einen Fehler. */
    suspend fun battery(): Int? = try {
        info(10).firstOrNull()?.let { val b = it.toInt() and 0xFF; if (b <= 4) b * 25 else b }
    } catch (e: Failure) {
        if (e.code == Failure.TIMEOUT) throw e else null
    }

    /** null, wenn der Drucker nichts über die Rolle weiß. */
    suspend fun roll(): Roll? {
        val tag = tag()
        val tapes = if (details?.let { isB(it.id) } == true) Layout.WIDE else Layout.NARROW
        val size = optional { ask(0x59, bytes(1), setOf(0x69)) }?.let { paperSize(it, tapes) }
        return if (tag == null && size == null) null else (tag ?: Roll()).copy(size = size)
    }

    /** Nur der Chip; manche Modelle brauchen dafür mehrere Sekunden. */
    suspend fun tag(): Roll? = optional { ask(0x1a, bytes(1), setOf(0x1b), 5500) }?.let(::parseTag)

    private suspend fun optional(f: suspend () -> ByteArray): ByteArray? = try { f() } catch (_: Failure) { null }

    // ---- Einstellungen ------------------------------------------------------------------------

    /**
     * Im Drucker gespeicherte Einstellungen, null = kennt das Modell nicht. [shutdown] ist eine Stufe von 1 bis 4: 15 Minuten,
     * 30 Minuten, 45 oder 60 Minuten, 60 Minuten oder nie; die letzten beiden hängen vom Modell ab.
     */
    data class Settings(val powerSound: Boolean? = null, val connectSound: Boolean? = null, val shutdown: Int? = null)

    suspend fun settings(): Settings {
        suspend fun sound(type: Int) = optional { ask(0x58, bytes(2, type, 1), setOf(0x68)) }?.takeIf { it.size == 3 }?.let { u8(it, 2) != 0 }
        return Settings(sound(POWER_SOUND), sound(CONNECT_SOUND), optional { info(7) }?.takeIf { it.size == 1 }?.let { u8(it, 0) }?.takeIf { it in 1..4 })
    }

    suspend fun setPowerSound(on: Boolean) { ask(0x58, bytes(1, POWER_SOUND, if (on) 1 else 0), setOf(0x68)) }
    suspend fun setConnectSound(on: Boolean) { ask(0x58, bytes(1, CONNECT_SOUND, if (on) 1 else 0), setOf(0x68)) }
    suspend fun setShutdown(step: Int) { ask(0x27, bytes(step), setOf(0x37)) }

    // ---- Drucken ------------------------------------------------------------------------------

    /** [raster]: Zeilen zu [dots] Punkten bei 203 dpi, siehe [PrintEncoder.raster]. */
    suspend fun print(raster: ByteArray, copies: Int, dots: Int = HEAD_DOTS, density: Int? = null, onProgress: (Float) -> Unit) {
        val d = details ?: throw Failure(Failure.TIMEOUT)
        val image = image(raster, d.model.dpi, dots)
        val b21 = d.task == Task.B21_V1 || d.task == Task.B21_L2B
        val rows = rowPackets(image, if (b21) 0 else d.headDots, check = b21)
        pageIndex.value = 0
        try {
            val density = suspend { ask(0x21, bytes(d.model.darkness.of(density)), setOf(0x31)) }
            val label = suspend { ask(0x23, bytes(LABEL_WITH_GAPS), setOf(0x33)) }
            if (d.task == Task.D110M_V4) { label(); density() } else { density(); label() }
            ask(0x01, when (d.task) {
                Task.D11_V1, Task.D110, Task.B21_V1, Task.B21_L2B -> bytes(1)
                Task.B1 -> w(copies) + bytes(0, 0, 0, 0, 0)
                Task.D110M_V4 -> w(copies) + bytes(0, 0, 0, 0, 0, 1, 0)
            }, setOf(0x02))

            val size = w(image.rows) + w(image.cols)
            suspend fun page(cmd: Int, data: ByteArray, answer: Int) = ask(cmd, data, setOf(answer), PAGE_TIMEOUT)
            /** Fragt, bis der Drucker zustimmt. */
            suspend fun until(cmd: Int, answer: Int, tries: Int): Boolean {
                repeat(tries) { if (page(cmd, bytes(1), answer).firstOrNull()?.toInt() == 1) return true; delay(500) }
                return false
            }
            if (b21) {
                // Der B21 kennt keine Kopien, jedes Exemplar wird ganz übertragen.
                for (copy in 0 until copies) {
                    if (d.task == Task.B21_V1) page(0x03, bytes(1), 0x04)
                    else if (!until(0x03, 0x04, 5)) throw Failure(Failure.TIMEOUT, "03")
                    page(0x13, size, 0x14)
                    rows.forEachIndexed { i, p ->
                        if (p[2] == CHECK.toByte()) page(CHECK, p.copyOfRange(4, 7), 0xd3) else send(p)
                        onProgress((copy + 0.9f * (i + 1) / rows.size) / copies)
                    }
                    page(0xe3, bytes(1), 0xe4)
                    if (d.task == Task.B21_L2B && !until(0xe3, 0xe4, 40)) throw Failure(Failure.TIMEOUT, "e3")
                }
                // Der B21 bestätigt das Ende erst, wenn alles gedruckt ist.
                if (d.task == Task.B21_V1) {
                    var waited = 0L
                    while (end(d).firstOrNull()?.toInt() != 1) {
                        if (waited > STALL * copies) throw Failure(Failure.TIMEOUT, "f3")
                        delay(500); waited += 500
                    }
                } else optional { end(d) }
                onProgress(1f)
                return
            }
            when (d.task) {
                Task.D11_V1, Task.D110 -> {
                    page(0x20, bytes(1), 0x30)
                    page(0x03, bytes(1), 0x04)
                    page(0x13, if (d.task == Task.D110) size else w(image.rows), 0x14)
                    page(0x15, w(copies), 0x16)
                }
                Task.B1 -> {
                    page(0x03, bytes(1), 0x04)
                    page(0x13, size + w(copies), 0x14)
                }
                Task.D110M_V4 -> {
                    // Über Bluetooth bleibt das erste Paket nach dem Start manchmal unbeantwortet, daher eins vorweg.
                    send(packet(0xa3, bytes(1)))
                    page(0x13, size + w(copies) + bytes(0, 0, 0, 0, 0, 0, 0), 0x14)
                }
                Task.B21_V1, Task.B21_L2B -> Unit
            }
            rows.forEachIndexed { i, p -> send(p); onProgress(0.5f * (i + 1) / rows.size) }
            page(0xe3, bytes(1), 0xe4)
            val done = { pages: Int -> onProgress(0.5f + 0.5f * pages.coerceAtMost(copies) / copies) }
            if (d.task == Task.D11_V1) waitForIndex(copies, done) else waitForStatus(copies, done)
        } catch (e: Throwable) {
            withContext(NonCancellable) { runCatching { end(d) } }
            throw e
        }
        optional { end(d) }
    }

    private suspend fun end(d: Details): ByteArray = ask(0xf3, bytes(1), setOf(0xf4), if (d.task == Task.B21_V1) 5000 else 1000).also {
        // Das erste Paket nach dem Ende geht bei diesen Modellen verloren.
        if (d.task == Task.D110M_V4) send(packet(0xdc, bytes(1)))
    }

    // ---- Flashen ------------------------------------------------------------------------------

    /** Überträgt eine mit [Firmware.check] geprüfte Datei. Der Drucker fragt die Stücke der Reihe nach an. */
    suspend fun flash(image: Firmware.Image, onProgress: (Float) -> Unit) {
        while (replies.tryReceive().isSuccess) { /* Antworten auf frühere Fragen verwerfen */ }
        suspend fun next(vararg cmds: Int): Packet = withTimeoutOrNull(5000) {
            var r = replies.receive()
            while (r.cmd !in cmds && r.cmd != 0xdb && r.cmd != 0x00) r = replies.receive()
            if (r.cmd == 0xdb || r.cmd == 0x00) throw Failure(Failure.FIRMWARE, "%02x %d".format(r.cmd, r.data.firstOrNull() ?: 0))
            r
        } ?: throw Failure(Failure.TIMEOUT, cmds.joinToString("/") { "%02x".format(it) })
        fun must(r: Packet) { if (r.data.firstOrNull()?.toInt() != 1) throw Failure(Failure.FIRMWARE, "%02x".format(r.cmd)) }

        send(packet(0xf5, bytes(image.version.major, image.version.minor)))
        next(0x90)
        val crc = Firmware.crc(image.data).toInt()
        send(flashPacket(0x91, 0, bytes(crc ushr 24, crc ushr 16, crc ushr 8, crc)))
        while (true) {
            // Lehnt der Drucker ab, kommt 9e statt der nächsten Anfrage.
            val r = next(0x9a, 0x9e)
            if (r.cmd == 0x9e) throw Failure(Failure.FIRMWARE, "9e")
            val from = r.chunk * FLASH_CHUNK
            if (from >= image.data.size) break
            val to = minOf(from + FLASH_CHUNK, image.data.size)
            send(flashPacket(0x9b, r.chunk, image.data.copyOfRange(from, to)))
            onProgress(to.toFloat() / image.data.size)
        }
        send(flashPacket(0x9c, 0, bytes(1)))
        must(next(0x9d))
        send(flashPacket(0x92, 0, bytes(1)))
        must(next(0x9e))
    }

    /** Alte D11 melden jede fertige Seite von sich aus. */
    private suspend fun waitForIndex(copies: Int, done: (Int) -> Unit) {
        var page = 0
        while (page < copies) {
            page = withTimeoutOrNull(STALL) { pageIndex.first { it > page } } ?: throw Failure(Failure.TIMEOUT, "e0")
            done(page)
        }
    }

    private suspend fun waitForStatus(copies: Int, done: (Int) -> Unit) {
        var last: List<Byte>? = null
        var idle = 0L
        while (true) {
            delay(POLL)
            val s = try { ask(0xa3, bytes(1), setOf(0xb3), 5000) } catch (e: Failure) {
                if (e.code != Failure.TIMEOUT) throw e
                ask(0xa3, bytes(1), setOf(0xb3), 5000)
            }
            if (s.size < 4) continue
            if (s.size == 10 && u8(s, 6) != 0) throw Failure(u8(s, 6))
            val page = u16(s, 0)
            done(page)
            if (page == copies) return
            val state = s.take(4)
            idle = if (state == last) idle + POLL else 0
            last = state
            if (idle >= STALL) throw Failure(Failure.TIMEOUT, "b3")
        }
    }

    /** Einfarbiges Bild, jede Zeile [cols] / 8 Bytes. */
    class Image(val cols: Int, val rows: Int, val data: ByteArray)

    companion object {
        private const val HEAD = 0x55
        private const val TAIL = 0xaa
        private const val LABEL_WITH_GAPS = 1
        private const val CONNECT_SOUND = 1
        private const val POWER_SOUND = 2
        private const val PAGE_TIMEOUT = 10_000L
        private const val POLL = 300L
        private const val FLASH_CHUNK = 200
        private val FLASH_REPLIES = setOf(0x90, 0x9a, 0x9d, 0x9e)
        private const val STALL = 15_000L
        private const val CHECK = 0x86

        private val MODELS = mapOf(
            512 to Model("D11", 203, 2), 514 to Model("D11S", 203, 2),
            528 to Model("D11_H", 300, 3), 531 to Model("D11_PRO", 300, 3),
            2304 to Model("D110", 203, 2), 2305 to Model("D110", 203, 2), 2320 to Model("D110_M", 203, 3),
            2560 to Model("D101", 203, 2),
            4096 to Model("B1", 203, 3), 4098 to Model("B1_SE", 203, 3),
            768 to Model("B21", 203, 3), 769 to Model("B21_L2B", 203, 3), 771 to Model("B21_C2B", 203, 3), 775 to Model("B21_C2B", 203, 3),
            776 to Model("B21S_C2B", 203, 3), 777 to Model("B21S", 203, 3),
        )

        private fun isB(id: Int) = MODELS[id]?.name?.startsWith("B") == true

        /** Breite des Druckbilds: Schmale Etiketten bekommen wie bei der D-Serie 96 Punkte, breite ihre eigene Breite. */
        fun columns(tapeMm: Int) = if (isWide(tapeMm)) minOf(tapeMm * DOTS_PER_MM, WIDE_DOTS) else HEAD_DOTS

        /** null: Für diese Kombination ist kein Ablauf bekannt. */
        fun task(id: Int, protocol: Int): Task? = when (id) {
            512 -> if (protocol == 1 || protocol == 2) Task.D110 else Task.D11_V1
            514 -> Task.D11_V1
            2304, 2305 -> Task.D110
            2320 -> if (protocol == 4) Task.D110M_V4 else Task.B1
            2560 -> Task.B1
            528 -> Task.D110M_V4
            4096, 771, 775 -> Task.B1
            768 -> Task.B21_V1
            769 -> Task.B21_L2B
            776, 777 -> Task.D110
            else -> if (protocol >= 4) Task.D110M_V4 else null
        }

        fun protocolVersion(status: ByteArray): Int {
            if (status.size < 13) return 0
            val n = u8(status, 11) * 100 + u8(status, 12)
            return when { n >= 302 -> 5; n >= 300 -> 4; n >= 204 -> 3; else -> 0 }
        }

        /** Kennung (8 Bytes), Barcode und Seriennummer mit Längenbyte, Etiketten gesamt und verbraucht. */
        fun parseTag(d: ByteArray): Roll? {
            if (d.size < 9) return null
            val code = 9 + u8(d, 8)
            if (d.size <= code) return null
            val counts = code + 1 + u8(d, code)
            if (d.size < counts + 4) return null
            val barcode = String(d, 9, code - 9, Charsets.US_ASCII).filter { it in '!'..'~' }.ifEmpty { null }
            return Roll(barcode, u16(d, counts), u16(d, counts + 2))
        }

        /** Vollständig ist nur die Antwort mit 18 Bytes; Angaben in Zehntelmillimetern. */
        fun paperSize(d: ByteArray, tapes: IntRange = Layout.NARROW): Pair<Int, Int>? {
            if (d.size != 18) return null
            val length = (u16(d, 7) + 5) / 10
            val width = (u16(d, 11) + 5) / 10
            return if (length in Layout.LENGTHS && width in tapes) length to width else null
        }

        fun packet(cmd: Int, data: ByteArray): ByteArray {
            val p = bytes(HEAD, HEAD, cmd, data.size) + data + bytes(checksum(cmd, data), TAIL, TAIL)
            return if (cmd == 0xc1) bytes(3) + p else p
        }

        /** Pakete zum Flashen tragen eine Stücknummer und CRC32 statt der einfachen Prüfsumme. */
        fun flashPacket(cmd: Int, chunk: Int, data: ByteArray): ByteArray {
            val body = bytes(cmd, chunk shr 8, chunk, data.size) + data
            val crc = Firmware.crc(body).toInt()
            return bytes(HEAD, HEAD) + body + bytes(crc ushr 24, crc ushr 16, crc ushr 8, crc, TAIL, TAIL)
        }

        private fun checksum(cmd: Int, data: ByteArray) = data.fold(cmd xor data.size) { c, b -> c xor (b.toInt() and 0xFF) }
        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        private fun w(n: Int) = bytes(n shr 8, n)
        private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
        private fun u16(b: ByteArray, i: Int) = u8(b, i) shl 8 or u8(b, i + 1)

        /** Rechnet das Druckbild auf Köpfe mit 300 dpi um. */
        fun image(raster: ByteArray, dpi: Int, dots: Int = HEAD_DOTS): Image {
            val stride = dots / 8
            val rows = raster.size / stride
            if (dpi == 203) return Image(dots, rows, raster)
            val cols = (dots * dpi / 203 + 7) / 8 * 8
            val outRows = rows * dpi / 203
            val out = ByteArray(outRows * cols / 8)
            for (y in 0 until outRows) for (x in 0 until cols) {
                val sx = x * 203 / dpi
                if (sx < dots && u8(raster, y * 203 / dpi * stride + sx / 8) and (0x80 shr sx % 8) != 0) {
                    val i = y * cols / 8 + x / 8
                    out[i] = (u8(out, i) or (0x80 shr x % 8)).toByte()
                }
            }
            return Image(cols, outRows, out)
        }

        /** Gleiche Zeilen werden zusammengefasst, höchstens bis zur nächsten durch 200 teilbaren Zeile. [check] fragt dort nach. */
        fun rowPackets(image: Image, headDots: Int, check: Boolean = false): List<ByteArray> {
            val stride = image.cols / 8
            val out = ArrayList<ByteArray>()
            fun row(y: Int) = image.data.copyOfRange(y * stride, (y + 1) * stride)
            var y = 0
            while (y < image.rows) {
                val r = row(y)
                var n = 1
                while (y + n < image.rows && (y + n) % 200 != 0 && row(y + n).contentEquals(r)) n++
                val black = (0 until image.cols).filter { u8(r, it / 8) and (0x80 shr it % 8) != 0 }
                out += when {
                    black.isEmpty() -> packet(0x84, w(y) + bytes(n))
                    black.size <= 6 -> packet(0x83, w(y) + counts(black, stride, headDots) + bytes(n) + black.map(::w).reduce(ByteArray::plus))
                    else -> packet(0x85, w(y) + counts(black, stride, headDots) + bytes(n) + r)
                }
                y += n
                if (check && y % 200 == 0) out += packet(CHECK, w(y - 1) + bytes(1))
            }
            return out
        }

        /** Schwarze Punkte je Drittel des Druckkopfs, bei unbekannter Kopfbreite die Gesamtzahl. */
        private fun counts(black: List<Int>, stride: Int, headDots: Int): ByteArray {
            val chunk = headDots / 8 / 3
            if (stride > chunk * 3) return bytes(0, black.size, black.size shr 8)
            return IntArray(3).also { c -> black.forEach { c[it / 8 / chunk]++ } }.let { bytes(*it) }
        }
    }
}
