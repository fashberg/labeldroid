package de.ashberg.labeldroid

import android.content.res.AssetManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.datamatrix.encoder.SymbolShapeHint
import com.google.zxing.pdf417.encoder.PDF417
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Arten zweidimensionaler Codes. [levels] sind die wählbaren Werte für [Element.level] mit ihrer Beschriftung;
 * [auto] gilt, solange nichts gewählt ist. Beim ArUco-Marker ist es die Seitenlänge des Wörterbuchs.
 */
enum class Code2D(val title: String, val auto: Int, val levels: List<Pair<Int, String>>) {
    QR("QR-Code", 0, listOf(0 to "L · 7 %", 1 to "M · 15 %", 2 to "Q · 25 %", 3 to "H · 30 %")),
    DATA_MATRIX("Data Matrix", 0, emptyList()),
    AZTEC("Aztec", 33, listOf(10, 23, 33, 50, 75).map { it to "$it %" }),
    PDF417("PDF417", 2, (0..8).map { it to "$it" }),
    ARUCO("ArUco", 4, (4..7).map { it to "$it × $it" });

    /** Ob [Element.level] die Fehlerkorrektur angibt. */
    val corrects get() = levels.isNotEmpty() && this != ARUCO
}

/** Arten von Strichcodes. [digits]: erlaubt nur Ziffern. */
enum class Code1D(val title: String, val format: BarcodeFormat, val digits: Boolean = false) {
    CODE_128("Code 128", BarcodeFormat.CODE_128),
    EAN_13("EAN-13", BarcodeFormat.EAN_13, true),
    EAN_8("EAN-8", BarcodeFormat.EAN_8, true),
    UPC_A("UPC-A", BarcodeFormat.UPC_A, true),
    UPC_E("UPC-E", BarcodeFormat.UPC_E, true),
    CODE_39("Code 39", BarcodeFormat.CODE_39),
    CODE_93("Code 93", BarcodeFormat.CODE_93),
    ITF("ITF (2/5)", BarcodeFormat.ITF, true),
    CODABAR("Codabar", BarcodeFormat.CODABAR);
}

/** Steuerzeichen FNC1 in Code 128, so wie ZXing es beim Schreiben erwartet. Damit beginnen GS1-Codes auf Versandetiketten. */
const val FNC1 = '\u00f1'

object Codes {
    const val MARKERS = 1000

    /** Druckbild mit einem Punkt je Modul, ohne Ruhezone. Wirft bei unpassendem Inhalt. */
    fun matrix(type: Code2D, level: Int, text: String, assets: AssetManager): BitMatrix {
        val n = if (type.levels.any { it.first == level }) level else type.auto
        val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.MARGIN to 0)
        // Den Zeichensatz nur ansagen, wenn es nötig ist: Manche Scanner verstehen die Angabe nicht.
        val plain = text.all { it.code < 128 }
        fun encode(format: BarcodeFormat) = MultiFormatWriter().encode(text, format, 0, 0, hints)
        return when (type) {
            Code2D.QR -> {
                hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                hints[EncodeHintType.ERROR_CORRECTION] = listOf(ErrorCorrectionLevel.L, ErrorCorrectionLevel.M, ErrorCorrectionLevel.Q, ErrorCorrectionLevel.H)[n]
                encode(BarcodeFormat.QR_CODE)
            }
            Code2D.DATA_MATRIX -> {
                hints[EncodeHintType.DATA_MATRIX_SHAPE] = SymbolShapeHint.FORCE_SQUARE
                if (!plain) { hints[EncodeHintType.DATA_MATRIX_COMPACT] = true; hints[EncodeHintType.CHARACTER_SET] = "UTF-8" }
                encode(BarcodeFormat.DATA_MATRIX)
            }
            Code2D.AZTEC -> {
                hints[EncodeHintType.ERROR_CORRECTION] = n
                if (!plain) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                encode(BarcodeFormat.AZTEC)
            }
            Code2D.PDF417 -> pdf417(text, n, plain)
            Code2D.ARUCO -> marker(n, requireNotNull(text.trim().toIntOrNull()?.takeIf { it in 0 until MARKERS }), assets)
        }
    }

    private fun pdf417(text: String, level: Int, plain: Boolean): BitMatrix {
        require(text.isNotEmpty())
        val rows = PDF417().run {
            if (!plain) setEncoding(Charsets.UTF_8)
            generateBarcodeLogic(text, level)
            barcodeMatrix.getScaledMatrix(1, ROW)
        }
        // ZXing liefert die unterste Zeile zuerst.
        return BitMatrix(rows[0].size, rows.size).apply {
            for (y in rows.indices) for (x in rows[0].indices) if (rows[y][x].toInt() == 1) set(x, rows.size - 1 - y)
        }
    }
    /** Höhe einer Zeile von PDF417 in Modulen; die Norm verlangt mindestens 3. */
    private const val ROW = 3

    /** Marker [id] aus dem Wörterbuch DICT_NxN_1000 von OpenCV, dessen Anfang mit den kleineren Wörterbüchern übereinstimmt. */
    private fun marker(n: Int, id: Int, assets: AssetManager): BitMatrix {
        fun size(k: Int) = (k * k + 7) / 8
        val all = assets.open("aruco.bin").use { it.readBytes() }
        val start = (4 until n).sumOf { size(it) } * MARKERS + id * size(n)
        return BitMatrix(n + 2).apply {
            for (y in 0 until n + 2) for (x in 0 until n + 2) {
                val i = (y - 1) * n + x - 1
                val white = x in 1..n && y in 1..n && all[start + i / 8].toInt() shr (7 - i % 8) and 1 == 1
                if (!white) set(x, y)
            }
        }
    }
}
