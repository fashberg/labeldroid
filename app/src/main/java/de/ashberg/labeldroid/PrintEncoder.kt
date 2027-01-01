package de.ashberg.labeldroid

import kotlin.math.roundToInt

/**
 * Druckbild und die Kommandos der Phomemo-Drucker. D30: ESC @, GS v 0 (Rasterbild), ESC d 0.
 * Das Etikett läuft längs durch den Drucker, daher wird das Bild um 90° im Uhrzeigersinn gedreht.
 */
object PrintEncoder {
    /** Druckstärke von M-Serie und TSPL-Druckern. */
    val DARKNESS = Darkness(1..15, 10)

    /**
     * [skew] gleicht einen schief stehenden Druckkopf aus: So viele Punkte rückt die obere Etikettkante gegenüber der
     * unteren nach rechts (negativ: nach links). Waagerechte Linien bleiben dabei waagerecht.
     * [tail] hängt leere Zeilen an, damit Endlosband bis zur Abrisskante vorläuft. [head]: Punkte je Zeile, das Etikett liegt mittig oder [top] Punkte vom Ende der Zeile.
     */
    fun raster(
        w: Int, h: Int, rotate180: Boolean = false, offsetX: Int = 0, offsetY: Int = 0, skew: Int = 0, tail: Int = 0, head: Int = HEAD_DOTS, top: Int = (head - h) / 2,
        black: (x: Int, y: Int) -> Boolean,
    ): ByteArray {
        require(w in 1..0xFFFF && h in 1..head + 32 && head % 8 == 0)
        val rowBytes = head / 8
        val rows = w + tail
        val raster = ByteArray(rows * rowBytes)
        for (y in 0 until h) for (x in 0 until w) {
            if (!black(x, y)) continue
            val across = top + (if (rotate180) h - 1 - y else y) + offsetY
            val lean = (skew * (0.5f - (across + 0.5f) / head)).roundToInt()
            val row = (if (rotate180) w - 1 - x else x) + offsetX + lean
            val col = head - 1 - across
            if (row !in 0 until rows || col !in 0 until head) continue
            val i = row * rowBytes + col / 8
            raster[i] = (raster[i].toInt() or (0x80 shr (col % 8))).toByte()
        }
        return raster
    }

    /** Ein Druckauftrag: [setup] geht in einzelnen Paketen mit kurzer Pause voraus, [end] folgt nach [pause] Millisekunden. */
    class Job(val setup: List<ByteArray>, val header: ByteArray, val raster: ByteArray, val end: ByteArray, val pause: Long, val rows: Int) {
        val size get() = header.size + raster.size + end.size
    }

    private fun image(raster: ByteArray, rowBytes: Int): ByteArray {
        val rows = raster.size / rowBytes
        return byteArrayOf(0x1d, 0x76, 0x30, 0x00, rowBytes.toByte(), 0, (rows and 0xFF).toByte(), (rows shr 8).toByte())
    }

    /** Kommandos des D30. */
    fun d30(raster: ByteArray) =
        Job(emptyList(), byteArrayOf(0x1b, 0x40) + image(raster, HEAD_DOTS / 8), raster, byteArrayOf(0x1b, 0x64, 0x00), 0, raster.size / (HEAD_DOTS / 8))

    /**
     * Kommandos von M110, M120 und M220: Tempo, Schwärzung, Papierart (0a = Lücken, 0b = endlos), Bild, Abschluss. Nach den Angaben von
     * pyphomemo (MIT, https://github.com/mkuhlmann/pyphomemo). Ohne die Pausen verwirft der Drucker den Auftrag.
     */
    fun m110(raster: ByteArray, endless: Boolean, rowBytes: Int = WIDE_DOTS / 8, density: Int = DARKNESS.normal) = Job(
        listOf(byteArrayOf(0x1b, 0x4e, 0x0d, 5), byteArrayOf(0x1b, 0x4e, 0x04, density.toByte()), byteArrayOf(0x1f, 0x11, if (endless) 0x0b else 0x0a)),
        image(raster, rowBytes), raster,
        byteArrayOf(0x1f, 0xf0.toByte(), 0x05, 0x00, 0x1f, 0xf0.toByte(), 0x03, 0x00), 300, raster.size / rowBytes,
    )

    /**
     * Auftrag in TSPL für PM-241, D450, D520 und PL50E: Maße, Lücke, Schwärzung, Tempo, Bild. Hier steht 0 für Schwarz. DIRECTION muss 0 bleiben,
     * sonst bringt der PM-241 die Spalten durcheinander.
     */
    fun tspl(raster: ByteArray, endless: Boolean, rowBytes: Int, tapeMm: Int, density: Int = DARKNESS.normal): Job {
        val rows = raster.size / rowBytes
        fun line(s: String) = "$s\r\n".toByteArray(Charsets.US_ASCII)
        return Job(
            listOf("SIZE $tapeMm mm,${(rows + DOTS_PER_MM - 1) / DOTS_PER_MM} mm", "GAP ${if (endless) 0 else 3} mm,0 mm", "DENSITY $density", "SPEED 4", "DIRECTION 0", "CLS").map(::line),
            "BITMAP 0,0,$rowBytes,$rows,0,".toByteArray(Charsets.US_ASCII), ByteArray(raster.size) { raster[it].toInt().inv().toByte() }, line("\r\nPRINT 1"), 0, rows,
        )
    }
}
