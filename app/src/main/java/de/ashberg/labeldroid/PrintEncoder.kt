package de.ashberg.labeldroid

import kotlin.math.roundToInt

/**
 * Druckbild für 96 Punkte breite Köpfe und die Kommandos des Phomemo D30: ESC @, GS v 0 (Rasterbild), ESC d 0.
 * Das Etikett läuft längs durch den Drucker, daher wird das Bild um 90° im Uhrzeigersinn gedreht.
 */
object PrintEncoder {
    private const val ROW_BYTES = HEAD_DOTS / 8

    /**
     * [skew] gleicht einen schief stehenden Druckkopf aus: So viele Punkte rückt die obere Etikettkante gegenüber der
     * unteren nach rechts (negativ: nach links). Waagerechte Linien bleiben dabei waagerecht.
     * [tail] hängt leere Zeilen an, damit Endlosband bis zur Abrisskante vorläuft.
     */
    fun raster(
        w: Int, h: Int, rotate180: Boolean = false, offsetX: Int = 0, offsetY: Int = 0, skew: Int = 0, tail: Int = 0,
        black: (x: Int, y: Int) -> Boolean,
    ): ByteArray {
        require(w in 1..0xFFFF && h in 1..HEAD_DOTS)
        val rows = w + tail
        val raster = ByteArray(rows * ROW_BYTES)
        val top = (HEAD_DOTS - h) / 2
        for (y in 0 until h) for (x in 0 until w) {
            if (!black(x, y)) continue
            val across = top + (if (rotate180) h - 1 - y else y) + offsetY
            val lean = (skew * (0.5f - (across + 0.5f) / HEAD_DOTS)).roundToInt()
            val row = (if (rotate180) w - 1 - x else x) + offsetX + lean
            val col = HEAD_DOTS - 1 - across
            if (row !in 0 until rows || col !in 0 until HEAD_DOTS) continue
            val i = row * ROW_BYTES + col / 8
            raster[i] = (raster[i].toInt() or (0x80 shr (col % 8))).toByte()
        }
        return raster
    }

    /** Verpackt ein Raster in die Kommandos des D30. */
    fun wrap(raster: ByteArray): ByteArray {
        val rows = raster.size / ROW_BYTES
        val header = byteArrayOf(
            0x1b, 0x40, 0x1d, 0x76, 0x30, 0x00,
            ROW_BYTES.toByte(), 0, (rows and 0xFF).toByte(), (rows shr 8).toByte(),
        )
        return header + raster + byteArrayOf(0x1b, 0x64, 0x00)
    }

    const val HEADER_SIZE = 10
}
