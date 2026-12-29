package de.ashberg.labeldroid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Austausch mit NiimBlue. Die Dateien unter assets/niimblue stammen aus dessen eigenem Programmcode samt dem Bild, das er dazu zeichnet. */
class NiimBlueTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext
    private val fonts = Fonts(app)
    private val renderer = Renderer(app, fonts)
    private val blue = NiimBlue(renderer, fonts)
    private val before = renderer.imageDir.list()!!.toSet()

    @After fun cleanUp() { renderer.imageDir.listFiles()!!.filter { it.name !in before }.forEach { it.delete() } }

    private fun black(b: Bitmap) = BooleanArray(b.width * b.height).also { o ->
        val px = IntArray(o.size); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in o.indices) o[i] = Color.green(px[i]) < 128
    }

    /** Anteil schwarzer Punkte, die im anderen Bild auch im Umkreis von einem Punkt fehlen. */
    private fun difference(a: Bitmap, b: Bitmap): Float {
        assertEquals(a.width to a.height, b.width to b.height)
        val x = black(a); val y = black(b); val w = a.width; val h = a.height
        fun missing(p: BooleanArray, q: BooleanArray) = p.indices.count { i ->
            p[i] && (-1..1).none { dy -> (-1..1).any { dx -> val cx = i % w + dx; val cy = i / w + dy; cx in 0 until w && cy in 0 until h && q[cy * w + cx] } }
        }
        return (missing(x, y) + missing(y, x)) / maxOf(1, x.count { it } + y.count { it }).toFloat()
    }

    private fun save(name: String, b: Bitmap) = File(app.filesDir, "nb").apply { mkdirs() }.let { d -> File(d, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    private fun sample(): Doc {
        fun text(id: Long, s: String, x: Float, y: Float, size: Float, f: (Element) -> Element = { it }) =
            renderer.fitSize(f(Element(id, Kind.TEXT, x, y, text = s, size = size, font = "notosans")))
        return Doc(60, 12, elements = listOf(
            text(1, "Größe jq\nzwei", 12f, 8f, 26f) { it.copy(align = HAlign.LEFT, bold = true) },
            text(2, "rechts\nab", 140f, 8f, 24f) { it.copy(align = HAlign.RIGHT, italic = true) },
            Element(3, Kind.RECT, 4f, 4f, 230f, 88f, stroke = 3f),
            Element(4, Kind.RECT, 240f, 4f, 50f, 40f, filled = true),
            text(5, "W", 252f, 10f, 28f) { it.copy(white = true) },
            Element(6, Kind.LINE, 240f, 60f, 50f, 3f), Element(7, Kind.LINE, 300f, 10f, 4f, 70f, rot = 1, stroke = 4f),
            renderer.fitSize(Element(8, Kind.QR, 310f, 10f, 66f, 66f, text = "https://ashberg.de", maxW = 66f)),
            text(9, "90°", 384f, 14f, 24f) { it.copy(rot = 1) }, text(10, "270", 420f, 14f, 24f) { it.copy(rot = 3) },
            Element(11, Kind.RECT, 450f, 10f, 26f, 60f, style = "double"),
        ))
    }

    private fun one(json: String) = blue.read(json, "Datei").also { assertFalse(it.library) }.labels.single()

    @Test fun roundTripKeepsLabel() {
        val d = sample()
        val json = blue.write(listOf(Exchange.Label("Test", false, d)))
        val c = blue.read(json, "x")
        assertFalse("nichts verloren", c.lossy)
        val r = c.labels.single()
        assertEquals("Test", r.name); assertEquals(60 to 12, r.doc.lengthMm to r.doc.tapeMm)
        save("round_a", renderer.render(d)); save("round_b", renderer.render(r.doc))
        assertEquals(d.elements.map { if (it.style.isEmpty()) it.kind else Kind.IMAGE }, r.doc.elements.map { it.kind })
        for ((a, b) in d.elements.zip(r.doc.elements)) {
            for ((p, q) in listOf(a.x to b.x, a.y to b.y, a.w to b.w, a.h to b.h)) assertTrue("$a\n$b", abs(p - q) <= 1.6f)
            if (a.kind == Kind.TEXT) assertEquals(listOf(a.text, a.font, a.size, a.bold, a.italic, a.align, a.white, a.rot),
                listOf(b.text, b.font, b.size, b.bold, b.italic, b.align, b.white, b.rot))
        }
        val diff = difference(renderer.render(d), renderer.render(r.doc))
        assertTrue("Abweichung $diff", diff < 0.01f)
        // Ein zweiter Import derselben Datei ergibt genau dasselbe und wird in der Bibliothek erkannt.
        assertEquals(r.doc, one(json).doc)
        // Mehrere Etiketten: Liste.
        val many = blue.read(blue.write(listOf(Exchange.Label("a", false, d), Exchange.Label("b", true, Doc(30, 15)))), "x")
        assertTrue(many.library); assertEquals(listOf("a", "b"), many.labels.map { it.name }); assertEquals(12, many.labels[1].doc.tapeMm)
    }

    /** Vorlagen und Beispiele zum Gegenprüfen im echten NiimBlue-Code. */
    @Test fun writesFilesForComparison() {
        val dir = File(app.filesDir, "nb").apply { mkdirs() }
        val labels = listOf(Exchange.Label("sample", false, sample())) +
            Templates.build(renderer, "de", 40, 12).map { Exchange.Label(it.name, true, it.doc) }
        File(dir, "export.json").writeText(blue.write(labels))
        labels.forEachIndexed { i, l -> save("export_$i", renderer.render(l.doc)) }
        val back = blue.read(File(dir, "export.json").readText(), "x")
        assertEquals(labels.size, back.labels.size)
        labels.zip(back.labels).forEach { (a, b) ->
            val diff = difference(renderer.render(a.doc), renderer.render(b.doc))
            save("back_" + labels.indexOf(a), renderer.render(b.doc))
            assertTrue("${a.name}: $diff", diff < 0.05f)
        }
    }

    @Test fun readsRealFiles() {
        val assets = ins.context.assets
        val names = assets.list("niimblue")!!.filter { it.endsWith(".json") }
        assertTrue(names.size >= 5)
        val report = StringBuilder()
        for (n in names) {
            val c = blue.read(assets.open("niimblue/$n").bufferedReader().readText(), n.removeSuffix(".json"))
            val doc = c.labels.single().doc
            val mine = renderer.render(doc)
            save("in_" + n.removeSuffix(".json"), mine)
            val theirs = assets.open("niimblue/" + n.replace(".json", ".png")).use { BitmapFactory.decodeStream(it) }
            val diff = difference(mine, theirs)
            report.append("$n ${doc.lengthMm}x${doc.tapeMm} ${doc.elements.map { it.kind }} lossy=${c.lossy} diff=$diff\n")
            File(app.filesDir, "nb/report.txt").writeText(report.toString())
        }
        // Zahlen packt unser Code 128 enger, daher bei den Codes nur die Arten prüfen.
        assertTrue("[QR, BARCODE, BARCODE] lossy=false" in report)
        for (l in report.lines()) if (l.isNotEmpty() && !l.startsWith("codes")) assertTrue(l, l.substringAfter("diff=").toFloat() < 0.03f)
    }

    @Test fun convertsFields() {
        assertEquals("a {dt|DD.MM.YYYY} {dt|HH:mm} b", NiimBlue.exportFields("a {Datum:dd.MM.yyyy} {time:HH:mm} b"))
        assertEquals("Nr. 007", NiimBlue.exportFields("Nr. {Zähler:007}"))
        assertEquals("a {Datum:dd.MM.yyyy} {Uhrzeit:HH:mm}" to false, NiimBlue.importFields("a { dt | DD.MM.YYYY } {dt|HH:mm}", true))
        assertEquals("{date+time:yyyy-MM-dd HH:mm:ss}" to false, NiimBlue.importFields("{dt}", false))
        for (s in listOf("{dt+3d|DD.MM.}", "{var1}")) assertEquals(s to true, NiimBlue.importFields(s, true))
        assertEquals("{x: y}" to false, NiimBlue.importFields("{x: y}", true))
    }

    private fun json(objects: String, w: Any = 320, h: Any = 96, dir: String = "left") =
        """{"canvas":{"version":"7.4.0","objects":[$objects]},"label":{"printDirection":"$dir","size":{"width":$w,"height":$h}}}"""

    @Test fun sizesAndBadFiles() {
        fun size(w: Int, h: Int, dir: String = "left") = one(json("", w, h, dir)).doc.let { it.lengthMm to it.tapeMm }
        assertEquals(40 to 12, size(320, 96)); assertEquals("Datei", one(json("")).name)
        assertEquals(40 to 12, size(472, 141)); assertEquals(30 to 15, size(240, 120)); assertEquals(40 to 12, size(96, 320, "top"))
        // Etikett eines 48-mm-Druckers bleibt so groß und steht im Hochformat.
        assertEquals(30 to 48, size(384, 240, "top"))
        blue.read(json("", 384, 240, "top"), "x").let { assertFalse(it.lossy); assertTrue(it.labels.single().doc.upright) }
        // Bilder aus dem Netz werden nicht geladen, der Rest bleibt.
        val r = blue.read(json("""{"type":"Image","src":"https://example.com/a.png","width":9,"height":9},{"type":"Rect","left":5,"top":5,"originX":"left","originY":"top","width":20,"height":20,"fill":"black"}"""), "x")
        assertTrue(r.lossy); assertEquals(listOf(Kind.RECT), r.labels.single().doc.elements.map { it.kind })
        var deep = """{"type":"Rect","width":9,"height":9}"""
        repeat(60) { deep = """{"type":"Group","objects":[$deep]}""" }
        blue.read(json(deep), "x")
        for (bad in listOf("", "{}", "[]", "[1]x", "nix", json("", 0), json("", "\"NaN\""), json("1"), json((1..301).joinToString(",") { """{"type":"Rect"}""" }),
            """{"width":40,"height":12,"unit":"mm","dpmm":8,"printDirection":"left"}""")) assertTrue(bad.take(60), runCatching { blue.read(bad, "x") }.isFailure)
        // In einer Liste kostet ein defektes Etikett nur sich selbst.
        val some = blue.read("[${json("")},{}]", "x")
        assertEquals(1 to 1, some.labels.size to some.failed)
        assertNotNull(JSONObject(blue.write(listOf(Exchange.Label("a", false, Doc())))).getJSONObject("canvas").get("objects") as JSONArray)
    }
}
