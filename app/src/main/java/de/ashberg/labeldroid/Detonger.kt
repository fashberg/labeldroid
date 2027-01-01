package de.ashberg.labeldroid

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Detonger (德佟, DothanTech) P1, P2, DP23 und DP30: Pakete der Form `1f Kommando Länge Daten Prüfbyte`. Nach den Angaben von
 * detonger_web_bt und DzPrinterCsharpSDK (beide MIT) sowie den Notizen in detonger_dp30_findings, detonger und dz-print.
 * [pages]: Der DP30 nimmt Zeilen als `1f 21` und endet mit `1f 28`, die übrigen nehmen `1f 2b` und enden mit `0c`; der P2 überspringt
 * nach `1f 28` ein Etikett. [write] überträgt Bytes zum Drucker.
 */
class Detonger(private val pages: Boolean, private val write: suspend (ByteArray) -> Unit) {
    /** [status] ist die Meldung des Druckers ab [ERROR]. */
    class Failure(val status: Int) : IOException("Status $status")

    /** Auflösung und Punkte des Druckkopfs, wie der Drucker sie meldet; null = keine Antwort. */
    data class Details(val dpi: Int? = null, val dots: Int? = null, val firmware: String? = null, val hardware: String? = null, val serial: String? = null)

    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    var details = Details()
        private set
    /** Ob der Drucker überhaupt antwortet. */
    val answers get() = details != Details()

    fun receive(bytes: ByteArray) { incoming.trySend(bytes) }

    /** Antwort auf eine Frage ohne Rahmen, null bei Schweigen. Antworten können in Stücken kommen, andere dazwischen liegen. */
    private suspend fun ask(command: Int, vararg data: Int): ByteArray? {
        while (incoming.tryReceive().isSuccess) { /* Reste verwerfen */ }
        write(packet(command, data.map { it.toByte() }.toByteArray()))
        return withTimeoutOrNull(ANSWER) {
            var got = ByteArray(0)
            while (true) {
                got += incoming.receive()
                answer(got, command)?.let { return@withTimeoutOrNull it }
            }
            @Suppress("UNREACHABLE_CODE") null
        }
    }

    /** Liest, was der Drucker über sich weiß. Wer die erste Frage nicht beantwortet, wird nicht weiter gefragt. */
    suspend fun connect(): Details {
        val dpi = ask(0x71)?.let(::short)?.takeIf { it in 150..700 }
        if (dpi != null) details = Details(
            dpi, ask(0x72)?.let(::short)?.takeIf { it in 96..1600 }?.let { it / 8 * 8 },
            ask(0x7c)?.let(::text), ask(0x7a)?.firstOrNull()?.let { "%d.%d".format(it.toInt() shr 4 and 15, it.toInt() and 15) },
            ask(0x79)?.let(::text)?.substringAfter('-', "")?.takeIf { it.isNotEmpty() },
        )
        return details
    }

    suspend fun status() = ask(0x70)?.firstOrNull()?.let { it.toInt() and 0xFF }

    /** Freier Speicher in Bytes; null, wenn der Drucker nichts dazu sagt. */
    private suspend fun room(): Int? {
        val a = ask(0x77, 0, 0)?.takeIf { it.isNotEmpty() } ?: return null
        val n = a[0].toInt() and 0xFF
        val size = if (n >= 0xC0 && a.size > 1) n and 0x3F shl 8 or (a[1].toInt() and 0xFF) else n
        return if (size == 1) 1000 else size * 500
    }

    /** [raster] kommt von [PrintEncoder.raster] mit [rowBytes] je Zeile, der ganzen Breite des Kopfs. */
    suspend fun print(raster: ByteArray, rowBytes: Int, endless: Boolean, copies: Int, density: Int? = null, onProgress: (Float) -> Unit) {
        // 0c heißt: Der vorige Auftrag wurde abgebrochen. Das hindert den nächsten nicht.
        status()?.let { if (it > ERROR) throw Failure(it) }
        val job = (1..copies).flatMap { blocks(job(raster, rowBytes, endless, DARKNESS.of(density), it, pages)) }
        var left = if (answers) room()?.div(2) else null
        var sent = 0
        for (b in job) {
            // Nur zwischen Kommandos fragen, und solange noch genug im Speicher liegt: Sonst bleibt der Kopf stehen und hinterlässt einen Streifen.
            if (left != null && left < b.size) left = free(b.size)
            write(b)
            if (left != null) left -= b.size
            onProgress(++sent / job.size.toFloat())
        }
        finish(raster.size / rowBytes * copies)
    }

    private suspend fun free(need: Int): Int? {
        repeat(200) {
            val room = room() ?: return null
            if (room >= 2 * need) return room / 2
            delay(100)
        }
        throw Failure(status()?.takeIf { it >= ERROR } ?: STUCK)
    }

    /** Der Drucker meldet das Ende nicht von sich aus; bis der Motor anläuft, kann über eine Sekunde vergehen. */
    private suspend fun finish(rows: Int) {
        if (!answers) return delay(1500L + rows * 4L)
        val start = System.nanoTime()
        fun passed() = (System.nanoTime() - start) / 1_000_000
        var busy = false
        var idle = 0
        while (passed() < 10_000L + rows * 15L) {
            val s = status() ?: return
            if (s >= ERROR) throw Failure(s)
            if (s in BUSY) { busy = true; idle = 0 } else if (++idle >= 2 && (busy || passed() > START)) return
            delay(200)
        }
    }

    companion object {
        private const val ANSWER = 1500L
        private const val START = 3000L
        /** Ab hier meldet der Drucker einen Fehler; genau dieser Wert heißt „abgebrochen“. */
        const val ERROR = 0x0c
        /** Kein Status des Druckers: Er nimmt keine Daten mehr an. */
        const val STUCK = -1
        /** Druckt, schiebt vor, wartet auf den Rest der Seite. */
        private val BUSY = setOf(0x01, 0x02, 0x0b)
        /** So viel geht zwischen zwei Blicken auf den freien Speicher höchstens raus. */
        private const val BLOCK = 1000
        val DARKNESS = Darkness(1..15, 6)
        /** Auflösung, in der die App sonst rechnet. */
        private const val BASE = DOTS_PER_MM * 25.4f

        /** So viele Punkte des Druckers kommen auf einen der App. Mit 203 dpi bleibt es bei genau einem. */
        fun scale(dpi: Int) = if (dpi in 200..206) 1f else dpi / BASE

        /** Zahlen ab 192 brauchen zwei Bytes. */
        private fun number(n: Int) = if (n < 0xC0) byteArrayOf(n.toByte()) else byteArrayOf((n shr 8 or 0xC0).toByte(), n.toByte())

        /** Das Prüfbyte 88 heißt: nicht prüfen. */
        fun packet(command: Int, data: ByteArray = ByteArray(0)) = byteArrayOf(0x1f, command.toByte()) + number(data.size) + data + 0x88.toByte()

        private fun short(a: ByteArray) = if (a.size < 2) null else (a[0].toInt() and 0xFF shl 8) or (a[1].toInt() and 0xFF)
        private fun text(a: ByteArray) = String(a, Charsets.US_ASCII).substringBefore('\u0000').filter { it in ' '..'~' }.takeIf { it.isNotBlank() }

        /** Sucht in [got] die vollständige Antwort auf [command] und liefert ihre Daten. */
        fun answer(got: ByteArray, command: Int): ByteArray? {
            var i = 0
            while (i + 3 < got.size) {
                if (got[i].toInt() != 0x1f) { i++; continue }
                val n = got[i + 2].toInt() and 0xFF
                val from = if (n >= 0xC0) i + 4 else i + 3
                val end = from + if (n >= 0xC0) n and 0x3F shl 8 or (got[i + 3].toInt() and 0xFF) else n
                val check = if (end < got.size) got[end].toInt() and 0xFF else -1
                if (check != 0x88 && check != (i + 1 until minOf(end, got.size)).sumOf { got[it].toInt() and 0xFF }.inv() and 0xFF) { i++; continue }
                if (got[i + 1].toInt() and 0xFF == command) return got.copyOfRange(from, end)
                i = end + 1
            }
            return null
        }

        /** Eine Seite als Liste ganzer Kommandos. Gleiche Zeilen werden zusammengefasst, leere nur vorgeschoben. */
        fun job(raster: ByteArray, rowBytes: Int, endless: Boolean, density: Int, page: Int, pages: Boolean): List<ByteArray> {
            val out = ArrayList<ByteArray>()
            out += packet(0x20, if (pages) ByteArray(0) else byteArrayOf((page shr 8).toByte(), page.toByte()))
            out += packet(0x27, byteArrayOf(rowBytes.toByte()))
            out += packet(0x42, byteArrayOf(if (endless) 0 else 2))
            out += packet(0x43, byteArrayOf((density - 1).toByte()))
            val rows = raster.size / rowBytes
            var y = 0
            while (y < rows) {
                val row = raster.copyOfRange(y * rowBytes, (y + 1) * rowBytes)
                var n = 1
                while (y + n < rows && (0 until rowBytes).all { raster[(y + n) * rowBytes + it] == row[it] }) n++
                y += n
                val first = row.indexOfFirst { it.toInt() != 0 }
                val ink = if (first < 0) ByteArray(0) else row.copyOfRange(first, row.indexOfLast { it.toInt() != 0 } + 1)
                if (pages) {
                    while (n > 0) {
                        val part = minOf(n, 0x4000)
                        out += if (first < 0) packet(0x22, number(part - 1)) else packet(0x21, number(part - 1) + number(first) + ink)
                        n -= part
                    }
                } else if (first < 0) {
                    while (n > 0) { val part = minOf(n, 255); out += byteArrayOf(0x1b, 0x4a, part.toByte()); n -= part }
                } else {
                    out += byteArrayOf(0x1f, 0x2b) + number(first) + number(ink.size) + ink
                    n--
                    while (n > 0) { val part = minOf(n, 192); out += byteArrayOf(0x1f, 0x2e, (part - 1).toByte()); n -= part }
                }
            }
            out += if (pages) packet(0x28) else byteArrayOf(0x0c)
            return out
        }

        /** Fasst Kommandos zu Blöcken zusammen, ohne eines zu teilen. */
        fun blocks(commands: List<ByteArray>): List<ByteArray> {
            val out = ArrayList<ByteArray>()
            for (c in commands) if (out.isNotEmpty() && out.last().size + c.size <= BLOCK) out[out.lastIndex] = out.last() + c else out += c
            return out
        }
    }
}
