package de.ashberg.labeldroid

import java.security.MessageDigest
import java.util.zip.CRC32

/** Erkennt Firmwaredateien der NIIMBOT-D-Serie. Eine falsche Datei macht den Drucker unbrauchbar, daher im Zweifel ablehnen. */
object Firmware {
    data class Version(val major: Int, val minor: Int) {
        override fun toString() = "%d.%02d".format(major, minor)
    }

    class Image(val data: ByteArray, val version: Version)

    enum class Problem { UNKNOWN_FILE, DAMAGED, WRONG_MODEL, WRONG_MAJOR, NO_VERSION }

    class Rejected(val problem: Problem, val found: String = "") : Exception(problem.name)

    private data class Known(val model: String, val version: Version)

    /** Ordner mit den Originaldateien; nur für diese Modelle gibt es einen eigenen. */
    fun url(model: String) = "https://fw.niim.blue/stable/" + if (model in setOf("D11", "D110", "D110_M", "D11_H", "D101")) "$model/" else ""

    /**
     * Version, mit der dieser Drucker auch ohne RFID-Chip druckt, falls bekannt. Bisher nur an einem D110 mit
     * Hardware 13.01 erprobt: 13.15 verlangt den Chip, 13.14 nicht.
     */
    fun withoutChip(printer: Niimbot.Details): Version? =
        Version(13, 14).takeIf { printer.model.name == "D110" && printer.firmware == Version(13, 15) }

    /** Prüft Unversehrtheit, Modell und Hauptversion gegen den verbundenen Drucker. */
    fun check(data: ByteArray, printer: Niimbot.Details): Image {
        val current = printer.firmware ?: throw Rejected(Problem.NO_VERSION)
        val version = if (data.size > HEADER && data[0].toInt() == 0x18) {
            val head = data.copyOf(24).also { it.fill(0, 1, 4) }
            if (le(data, 4, 4) != (data.size - HEADER).toLong() || le(data, 8, 4) != crc(data, HEADER) || le(data, 24, 4) != crc(head))
                throw Rejected(Problem.DAMAGED)
            if (le(data, 22, 2).toInt() != printer.id) throw Rejected(Problem.WRONG_MODEL, "ID ${le(data, 22, 2)}")
            le(data, 20, 2).toInt().let { Version(it / 100, it % 100) }
        } else {
            val sum = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            val known = KNOWN[sum] ?: throw Rejected(Problem.UNKNOWN_FILE)
            if (known.model != printer.model.name) throw Rejected(Problem.WRONG_MODEL, known.model)
            known.version
        }
        if (version.major != current.major) throw Rejected(Problem.WRONG_MAJOR, "$version")
        return Image(data, version)
    }

    fun crc(b: ByteArray, from: Int = 0): Long = CRC32().apply { update(b, from, b.size - from) }.value

    private fun le(b: ByteArray, at: Int, n: Int) = (n - 1 downTo 0).fold(0L) { v, i -> v shl 8 or (b[at + i].toLong() and 0xFF) }

    private const val HEADER = 28

    /** Dateien ohne Kopf mit Modell und Version: SHA-256 der Originale von https://fw.niim.blue/stable/ (Stand Dezember 2026). */
    private val KNOWN by lazy {
        mapOf(
            "0e1f1bb67675b540a6ead22c62a6df636f1677b04b41983d6edad7146fa5562b" to Known("D101", Version(3, 17)),
            "acd728dfea7a4115a8e1711cc1dc37929683af0cdb7d5c241ae0a9dfa9d38cbc" to Known("D101", Version(4, 13)),
            "ff01f989fec492115781c85e7ed7668340c6bf4622b21e54d80f80d2fa00099a" to Known("D101", Version(5, 11)),
            "7d9d8401ae95c095564a0eb869f3a05eafdee26d8aa317201d59ba16aea7ccb1" to Known("D101", Version(5, 13)),
            "46259f009eb3b46c70001e60db1e8864f990c99a693f4ef46e258a86c8d4ed42" to Known("D101", Version(7, 2)),
            "84039af22d9cb2602663974563cb478f1ddfdd843da0e0b0fd3f58cb9bb8412a" to Known("D101", Version(7, 4)),
            "3217fdf5e8326ea32d723113f33c665b5eb38a325340d829d656b7a61a85690a" to Known("D101", Version(8, 6)),
            "5d2a72bcebe894880efcd386b6cce2f448dedb752a0b25f4962d8a85b65b79d7" to Known("D101", Version(9, 8)),
            "0a83f0ebf0d28b3b581f174308580d1bb0d92f4180fbbbf70042249e1f001131" to Known("D101", Version(9, 9)),
            "2e87d19eaf5e438a32fca8fb7e5fec4d7134ce26205428ede9611acb260172e5" to Known("D11", Version(2, 16)),
            "0c4975cfa4a0914817de9fe6f364eaad818473fe64714ed1ad4783f0811a5bec" to Known("D11", Version(3, 27)),
            "aaa0cca754c1c003d4f7f8e899e5078f2ab7d6cad1b4c1f619c26024cc692d6d" to Known("D11", Version(8, 2)),
            "ac146250ac1a57c71f95463950264de9e0d1f1a2cd3aa43f4f5e4932774f58a8" to Known("D11", Version(9, 2)),
            "c266c29476bfb1c9aaa60202f85536e477697ec53f34971ba4d88ae219a2fcb8" to Known("D11", Version(12, 21)),
            "de5025c909b697aa64193b31782ea120884520f6fc6e39a6c5a9c295cc455474" to Known("D11", Version(13, 21)),
            "6de51700a562f25d66ea9581f7835bddbe11a546f376d613d4ecaf5838f6bb07" to Known("D11", Version(20, 21)),
            "5b9eae7b16157c9c05a4e879941796232d341c362827024bdbab15fddaf7a2e9" to Known("D11", Version(21, 19)),
            "b2c273d7151f2561fd38c303bf32c244887e5e9deca469e5084bb1d68b4eba14" to Known("D11", Version(23, 11)),
            "ff11bf410aa87538aaa8f10fd486f714d3d81d226fae2a570faa8fef8bced962" to Known("D110", Version(6, 10)),
            "ac11d80e48db5e48704f620f84b9fd5f1552e08256bf8e5a2a3de2d4a3514f73" to Known("D110", Version(7, 13)),
            "8396cc15c73cd2a739371a737b1002ce85b7666920d089cc72537c3c9db94d9c" to Known("D110", Version(7, 14)),
            "83019c67debdb0e7aacf10a65c4503fdb15d6fbeeeba24b77d140afbb135ea3a" to Known("D110", Version(13, 14)),
            "17a05ca17004bca39dd9d1fa74adf6dab4cdab045de7f79bcde7f46ffe0fce29" to Known("D110", Version(13, 15)),
        )
    }
}
