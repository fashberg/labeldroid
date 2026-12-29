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
 * Dateien zum Weitergeben und Sichern, beides ZIPs mit den benutzten Bildern und eigenen Schriften unter `images/` und `fonts/`:
 * - „.labeldroid“: ein Etikett oder eine Vorlage in `label.json`
 * - „.zip“: die ganze Bibliothek mit `library.json` und je einer Datei unter `saved/`, `templates/` und `recent/`
 */
object Exchange {
    const val EXTENSION = "labeldroid"
    private const val LIBRARY = "labeldroid-library"
    private const val VERSION = 1
    private const val MAX_BYTES = 300_000_000L
    private const val MAX_JSON = 5_000_000L
    private const val MAX_FILES = 5_000
    private const val MAX_ELEMENTS = 300
    private val IMAGE_NAME = Regex("[0-9a-f-]{36}\\.png")

    class Label(val name: String, val template: Boolean, val doc: Doc, val recent: Boolean = false)

    /** [failed] zählt Etiketten einer Bibliothek, die sich nicht lesen ließen. [lossy]: Einzelheiten fremder Dateien fehlen. */
    class Content(val labels: List<Label>, val failed: Int, val library: Boolean, val lossy: Boolean = false)

    /** Die Datei stammt aus einer neueren App. */
    class Newer : IOException()

    fun write(out: OutputStream, label: Label, imageDir: File, fonts: Fonts) = zip(out, listOf(label), imageDir, fonts) { put ->
        put("label.json", JSONObject().put("format", EXTENSION).put("version", VERSION).put("name", label.name)
            .put("template", label.template).put("label", JSONObject(label.doc.toJson())))
    }

    fun writeLibrary(out: OutputStream, labels: List<Label>, imageDir: File, fonts: Fonts) = zip(out, labels, imageDir, fonts) { put ->
        put("library.json", JSONObject().put("format", LIBRARY).put("version", VERSION))
        for (l in labels) put("${if (l.recent) "recent" else if (l.template) "templates" else "saved"}/${l.name}.json", JSONObject(l.doc.toJson()))
    }

    private fun zip(out: OutputStream, labels: List<Label>, imageDir: File, fonts: Fonts, body: ((String, JSONObject) -> Unit) -> Unit) {
        val elements = labels.flatMap { it.doc.elements }
        val files = elements.filter { it.kind == Kind.IMAGE && it.image.isNotEmpty() }.map { "images/${it.image}" to File(imageDir, it.image) } +
            elements.mapNotNull { e -> fonts.file(e.font)?.let { "fonts/${it.name}" to it } }
        val present = files.distinctBy { it.first }.filter { it.second.isFile }
        if (present.sumOf { it.second.length() } > MAX_BYTES * 9 / 10 || present.size + labels.size >= MAX_FILES) throw IOException("zu groß")
        ZipOutputStream(out).use { zip ->
            body { name, json -> zip.putNextEntry(ZipEntry(name)); zip.write(json.toString(1).toByteArray()) }
            for ((name, file) in present) {
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
            }
        }
    }

    /** Liest eine fremde Datei. Jedes Etikett wird geprüft, bevor seine Bilder und Schriften in die App kopiert werden. */
    fun read(input: InputStream, imageDir: File, fonts: Fonts, tmpRoot: File): Content {
        val tmp = File(tmpRoot, "unzip-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val entries = unzip(input, tmp)
            entries["label.json"]?.let { f ->
                val o = manifest(f, EXTENSION)
                return Content(listOf(Label(cleanName(o.optString("name")), o.optBoolean("template"),
                    adopt(o.getJSONObject("label").toString(), entries, imageDir, fonts))), 0, false)
            }
            manifest(entries["library.json"] ?: throw IOException("kein Inhalt"), LIBRARY)
            val all = entries.filterKeys { it.endsWith(".json") && it.substringBefore('/') in setOf("saved", "templates", "recent") }
            val labels = all.mapNotNull { (path, f) ->
                runCatching {
                    Label(cleanName(path.substringAfter('/').removeSuffix(".json")), path.startsWith("templates/"),
                        adopt(json(f), entries, imageDir, fonts), path.startsWith("recent/"))
                }.getOrNull()
            }
            return Content(labels, all.size - labels.size, true)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun cleanName(s: String) = Library.cleanName(s) ?: "Import"

    private fun json(f: File) = if (f.length() > MAX_JSON) throw IOException("zu groß") else f.readText()

    private fun manifest(f: File, format: String): JSONObject {
        val o = JSONObject(json(f))
        if (o.getString("format") != format) throw IOException("format")
        if (o.getInt("version") > VERSION) throw Newer()
        return o
    }

    /** Prüft ein Etikett und übernimmt seine Dateien. Pfade daraus werden nie benutzt, sondern nur Namen nach festem Muster. */
    private fun adopt(json: String, entries: Map<String, File>, imageDir: File, fonts: Fonts): Doc {
        val doc = check(docFromJson(json))
        val images = doc.elements.filter { it.kind == Kind.IMAGE }.map { it.image }.distinct().associateWith { entries["images/$it"] }
        for (f in images.values.filterNotNull()) {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, size)
            if (size.outWidth !in 1..2000 || size.outHeight !in 1..2000) throw IOException("Bild")
        }
        val fontIds = doc.elements.map { it.font }.filter { it.startsWith("file:") }.distinct().associateWith { id ->
            val name = id.removePrefix("file:")
            entries["fonts/$name"]?.let { fonts.add(name, it) } ?: ("file:" + Fonts.cleanName(name))
        }
        val names = images.mapValues { (old, f) -> if (f == null) "" else place(old, f, imageDir) }
        return doc.copy(elements = doc.elements.map {
            it.copy(font = fontIds[it.font] ?: it.font, image = if (it.kind == Kind.IMAGE) names.getValue(it.image) else "")
        })
    }

    /** Behält den Namen, wenn er frei oder dasselbe Bild schon da ist; so wird Vorhandenes beim Import wiedererkannt. */
    private fun place(old: String, f: File, imageDir: File): String {
        val same = File(imageDir, old)
        if (IMAGE_NAME.matches(old)) {
            if (!same.exists()) { f.copyTo(same); return old }
            if (same.length() == f.length() && same.readBytes().contentEquals(f.readBytes())) return old
        }
        return "${UUID.randomUUID()}.png".also { f.copyTo(File(imageDir, it)) }
    }

    /** Entpackt unter laufenden Nummern; die Namen aus der Datei dienen nur als Schlüssel. */
    private fun unzip(input: InputStream, dir: File): Map<String, File> {
        val out = mutableMapOf<String, File>()
        var room = minOf(MAX_BYTES, dir.usableSpace / 2)
        val buffer = ByteArray(64 * 1024)
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (out.size >= MAX_FILES) throw IOException("zu viele Dateien")
                val f = File(dir, out.size.toString())
                f.outputStream().use { o ->
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        room -= n
                        if (room < 0) throw IOException("zu groß")
                        o.write(buffer, 0, n)
                    }
                }
                if (e.name in out) throw IOException("doppelt")
                out[e.name] = f
            }
        }
        return out
    }

    /** Lehnt Werte ab, die der Editor nie erzeugt und an denen das Zeichnen scheitern würde. */
    fun check(d: Doc): Doc {
        fun need(ok: Boolean) { if (!ok) throw IOException("ungültiges Etikett") }
        need(d.lengthMm in Layout.LENGTHS && d.tapeMm in Layout.TAPES && d.marginDots in 0..HEAD_DOTS && d.elements.size <= MAX_ELEMENTS)
        for (e in d.elements) {
            // Vergleiche mit NaN sind immer falsch.
            need(listOf(e.x, e.y).all { it in -10_000f..10_000f } && listOf(e.w, e.h, e.maxW, e.maxH, e.maxSize).all { it in 0f..5_000f })
            need(e.lineGap in 0f..20f && e.size in 1f..1_000f && e.stroke in 0f..200f && e.rot in 0..3 && e.tilt in -45f..45f && e.bend in -MAX_BEND..MAX_BEND && e.level in -1..100 && e.threshold in 0..255 && e.text.length <= 5_000)
            if (e.kind == Kind.TABLE) need(e.table != null && e.w >= 1 && e.h >= 1)
            if (e.kind == Kind.IMAGE) need(e.w >= 1 && e.h >= 1 && e.w * e.h <= 4_000_000)
        }
        val ids = d.elements.map { it.id }
        return if (ids.toSet().size == ids.size && ids.all { it in 1..1_000_000_000L }) d
            else {
                // Verweise ziehen mit; bei doppelten Nummern gilt das erste Element.
                val moved = ids.withIndex().reversed().associate { (i, id) -> id to i + 1L }
                d.copy(elements = d.elements.mapIndexed { i, e -> e.copy(id = i + 1L, text = Fields.relocate(e.text, moved)) })
            }
    }
}
