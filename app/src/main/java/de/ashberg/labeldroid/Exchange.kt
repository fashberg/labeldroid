package de.ashberg.labeldroid

import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Datei „.labeldroid“ zum Weitergeben eines Etiketts oder einer Vorlage: ein ZIP mit `label.json` sowie den benutzten
 * Bildern und eigenen Schriften unter `images/` und `fonts/`.
 */
object Exchange {
    const val EXTENSION = "labeldroid"
    private const val VERSION = 1
    private const val MAX_BYTES = 48_000_000
    private const val MAX_ELEMENTS = 300

    class Label(val name: String, val template: Boolean, val doc: Doc)

    /** Die Datei stammt aus einer neueren App. */
    class Newer : IOException()

    fun write(out: OutputStream, label: Label, imageDir: File, fonts: Fonts) {
        val files = label.doc.elements.filter { it.kind == Kind.IMAGE && it.image.isNotEmpty() }.map { "images/${it.image}" to File(imageDir, it.image) } +
            label.doc.elements.mapNotNull { e -> fonts.file(e.font)?.let { "fonts/${it.name}" to it } }
        val present = files.distinctBy { it.first }.filter { it.second.isFile }
        if (present.sumOf { it.second.length() } > MAX_BYTES - 1_000_000) throw IOException("zu groß")
        val json = JSONObject().put("format", EXTENSION).put("version", VERSION).put("name", label.name)
            .put("template", label.template).put("label", JSONObject(label.doc.toJson()))
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("label.json"))
            zip.write(json.toString(1).toByteArray())
            for ((name, file) in present) {
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
            }
        }
    }

    /** Liest eine fremde Datei. Alles wird geprüft, bevor Bilder und Schriften in die App kopiert werden. */
    fun read(input: InputStream, imageDir: File, fonts: Fonts): Label {
        val entries = unzip(input)
        val o = JSONObject(String(entries["label.json"] ?: throw IOException("label.json fehlt")))
        if (o.getString("format") != EXTENSION) throw IOException("format")
        if (o.getInt("version") > VERSION) throw Newer()
        val doc = check(docFromJson(o.getJSONObject("label").toString()))

        // Pfade aus der Datei werden nie benutzt: Bilder bekommen neue Namen, Schriften bereinigte.
        val images = doc.elements.filter { it.kind == Kind.IMAGE }.map { it.image }.distinct().associateWith { entries["images/$it"] }
        for (data in images.values.filterNotNull()) {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, size)
            if (size.outWidth !in 1..2000 || size.outHeight !in 1..2000) throw IOException("Bild")
        }
        val fontIds = doc.elements.map { it.font }.filter { it.startsWith("file:") }.distinct().associateWith { id ->
            entries["fonts/${id.removePrefix("file:")}"]?.let { fonts.add(id.removePrefix("file:"), it) } ?: ("file:" + Fonts.cleanName(id.removePrefix("file:")))
        }
        val names = images.mapValues { (_, data) ->
            if (data == null) "" else "${UUID.randomUUID()}.png".also { File(imageDir, it).writeBytes(data) }
        }
        return Label(Library.cleanName(o.optString("name")) ?: "Import", o.optBoolean("template"), doc.copy(elements = doc.elements.map {
            it.copy(font = fontIds[it.font] ?: it.font, image = if (it.kind == Kind.IMAGE) names.getValue(it.image) else "")
        }))
    }

    private fun unzip(input: InputStream): Map<String, ByteArray> {
        val out = mutableMapOf<String, ByteArray>()
        var room = MAX_BYTES
        val buffer = ByteArray(64 * 1024)
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (out.size > 2 * MAX_ELEMENTS) throw IOException("zu viele Dateien")
                val data = java.io.ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    room -= n
                    if (room < 0) throw IOException("zu groß")
                    data.write(buffer, 0, n)
                }
                out[e.name] = data.toByteArray()
            }
        }
        return out
    }

    /** Lehnt Werte ab, die der Editor nie erzeugt und an denen das Zeichnen scheitern würde. */
    private fun check(d: Doc): Doc {
        fun need(ok: Boolean) { if (!ok) throw IOException("ungültiges Etikett") }
        need(d.lengthMm in Layout.LENGTHS && d.tapeMm in Layout.TAPES && d.marginDots in 0..HEAD_DOTS && d.elements.size <= MAX_ELEMENTS)
        for (e in d.elements) {
            // Vergleiche mit NaN sind immer falsch.
            need(listOf(e.x, e.y).all { it in -10_000f..10_000f } && listOf(e.w, e.h, e.maxW, e.maxH, e.maxSize).all { it in 0f..5_000f })
            need(e.size in 1f..1_000f && e.stroke in 0f..200f && e.rot in 0..3 && e.threshold in 0..255 && e.text.length <= 5_000)
            if (e.kind == Kind.IMAGE) need(e.w >= 1 && e.h >= 1 && e.w * e.h <= 4_000_000)
        }
        return d.copy(elements = d.elements.mapIndexed { i, e -> e.copy(id = i + 1L) })
    }
}
