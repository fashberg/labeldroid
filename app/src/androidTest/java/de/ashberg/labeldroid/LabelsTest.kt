package de.ashberg.labeldroid

import android.app.Application
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZonedDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Felder, Zähler, eigene Vorlagen und Dateiaustausch. */
class LabelsTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as Application
    private val fonts = Fonts(app)
    private val renderer = Renderer(app, fonts)

    private fun text(id: Long, s: String, align: HAlign = HAlign.CENTER) =
        renderer.fitInto(Element(id, Kind.TEXT, text = s, align = align), 200f, 40f, 40f)
            .let { Layout.placeText(it.copy(maxW = 200f, maxH = 40f, maxSize = 40f), Box(60f, 20f, 200f, 40f)) }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    @Test fun fieldsRenderLikePlainText() {
        val now = ZonedDateTime.now()
        for (a in HAlign.entries) {
            val d = Doc(40, 12, elements = listOf(text(1, "Nr. {Zähler:099}", a)))
            for ((step, plain) in listOf(0 to "Nr. 099", 1 to "Nr. 100", 901 to "Nr. 1000")) {
                val expected = Doc(40, 12, elements = listOf(text(1, plain, a)))
                assertArrayEquals("$a $plain", pixels(renderer.render(expected)), pixels(renderer.render(renderer.resolve(d, now, step))))
            }
            assertEquals("Nr. {Zähler:101}", renderer.advance(d, 2).elements[0].text)
        }
        // Codes nehmen den eingesetzten Wert, nicht das Feld.
        val code = renderer.fitSize(Element(1, Kind.QR, 10f, 10f, 70f, 70f, text = "A{counter:1}", maxW = 70f))
        assertArrayEquals(pixels(renderer.render(Doc(elements = listOf(renderer.fitSize(code.copy(text = "A2")))))),
            pixels(renderer.render(renderer.resolve(Doc(elements = listOf(code)), now, 1))))
        // EAN mit festem 13. Zeichen verliert beim Zählen die Prüfziffer, mit 12 Ziffern wird sie ergänzt.
        fun ean(s: String) = renderer.resolve(Doc(elements = listOf(Element(1, Kind.BARCODE, w = 200f, h = 50f, bars = Code1D.EAN_13, text = "{counter:$s}"))), now, 1).elements[0]
        assertNull(renderer.problem(ean("400638133393"))); assertNotNull(renderer.problem(ean("4006381333931")))
    }

    @Test fun linkedFieldsFollowTheirSource() {
        val source = text(1, "K-{counter:099}")
        val qr = renderer.fitSize(Element(2, Kind.QR, w = 80f, h = 80f, maxW = 80f, text = "https://x.de/{field:1,3}"))
        val copy = renderer.fitInto(text(3, "{Feld:1}"), 100f, 30f, 60f).copy(maxW = 100f, maxH = 30f, maxSize = 60f)
        val d = renderer.relink(Doc(elements = listOf(source, qr, copy)))
        assertEquals(listOf("K-099", "https://x.de/099", "K-099"), d.elements.map { it.expanded() })
        assertEquals(listOf("K-100", "https://x.de/100", "K-100"), renderer.resolve(d, step = 1).elements.map { it.text })
        val next = renderer.advance(d)
        assertEquals(listOf("K-100", "https://x.de/100", "K-100"), next.elements.map { it.expanded() })
        assertEquals(next, docFromJson(next.toJson()))
        assertTrue(d.elements.all { renderer.problem(it) == null })
        // Langer Text bleibt im Platz, und gedruckt wird dasselbe wie mit eingetipptem Inhalt.
        val long = renderer.relink(d.copy(elements = listOf(source.copy(text = "Ein sehr langer Name"), qr, copy)))
        assertTrue(long.elements[2].w <= 100f && long.elements[2].h <= 30f)
        assertArrayEquals(pixels(renderer.render(renderer.resolve(long))), pixels(renderer.render(long)))
        // Fehlendes Ziel wird bemängelt.
        val gone = renderer.relink(d.copy(elements = d.elements.drop(1)))
        assertEquals(R.string.link_missing, renderer.problem(gone.elements[0]))
        // NiimBlue kennt keine Verweise.
        val out = NiimBlue(renderer, Fonts(app)).write(listOf(Exchange.Label("x", false, d)))
        assertTrue(out.let { "099" in it && "field:" !in it && "Feld:" !in it })
    }

    @Test fun printsCountEverywhere() {
        lateinit var vm: EditorViewModel
        fun main(f: () -> Unit) { ins.runOnMainSync(f); ins.waitForIdleSync() }
        val name = "test zaehler"
        val keep = File(app.filesDir, "recent").listFiles().orEmpty().map { it.name }.toSet()
        val current = File(app.filesDir, "current.json").takeIf { it.exists() }?.readText()
        val prefs = app.getSharedPreferences("labeldroid", 0)
        val before = prefs.getString("docName", null) to prefs.getBoolean("dirty", false)
        try {
            main { vm = EditorViewModel(app); vm.newDoc(); vm.add(Kind.TEXT); vm.edit { it.copy(text = "{Zähler:008}") }; vm.saveAs(name) }
            fun shown() = vm.doc.elements.single { it.kind == Kind.TEXT }.text
            fun saved() = vm.library.saved.single { it.name == name }.doc.elements.last().text
            fun recents() = vm.library.recent.filter { it.file.name !in keep }
            val old = recents().size
            main { vm.countPrint(); vm.countPrint() }
            assertEquals("{Zähler:010}", shown()); assertEquals("{Zähler:010}", saved())
            assertFalse("gilt nicht als geändert", vm.dirty)
            assertEquals("ein Eintrag, nicht einer je Druck", old + 1, recents().size)
            assertEquals("{Zähler:010}", recents().first().doc.elements.last().text)
            // Ungespeicherte Änderung bleibt ungespeichert, der Zähler zählt trotzdem in beiden Fassungen.
            main { vm.edit { it.copy(bold = true) }; vm.countPrint() }
            assertTrue(vm.dirty); assertEquals("{Zähler:011}", saved()); assertFalse(vm.library.saved.single { it.name == name }.doc.elements.last().bold)
            main { vm.undo() }
            assertEquals("{Zähler:011}", shown())
            // Eigene Vorlage: Das offene Etikett bleibt, die Vorlage fragt den Text ab.
            main { vm.edit { it.copy(text = "Sorte") }; vm.saveTemplate(name, setOf(vm.doc.elements.last().id)) }
            assertFalse(vm.doc.elements.last().placeholder)
            val t = vm.library.own.single { it.name == name }
            assertTrue(t.doc.elements.last().placeholder)
        } finally {
            for (d in listOf("templates", "own_templates")) File(app.filesDir, "$d/$name.json").delete()
            File(app.filesDir, "recent").listFiles().orEmpty().filter { it.name !in keep }.forEach { it.delete() }
            File(app.filesDir, "current.json").let { if (current == null) it.delete() else it.writeText(current) }
            prefs.edit().putString("docName", before.first).putBoolean("dirty", before.second).commit()
        }
    }

    @Test fun suggestsNames() {
        val current = File(app.filesDir, "current.json").takeIf { it.exists() }?.readText()
        val prefs = app.getSharedPreferences("labeldroid", 0)
        val before = prefs.all.toMap()
        val keep = File(app.filesDir, "recent").listFiles().orEmpty().map { it.name }.toSet()
        fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
        val day = java.time.LocalDate.of(2027, 1, 2)
        val made = ArrayList<String>()
        try {
            lateinit var vm: EditorViewModel
            main { vm = EditorViewModel(app); vm.newDoc(); vm.add(Kind.TEXT); vm.edit { it.copy(text = "Zuckerdose Test\nKüche") } }
            assertEquals("Zuckerdose Test", vm.suggestName(day))
            main { vm.saveAs(vm.suggestName(day)) }; made += "Zuckerdose Test"
            assertEquals("Zuckerdose Test 2027-01-02", vm.suggestName(day))
            // Vorlage: erst nur ihr Name, dann mit dem eigenen Text; feste Texte der Vorlage zählen nicht.
            val t = Template("Gewürz", R.string.cat_own, Doc(elements = listOf(text(1, "Inhalt:"), text(2, "Name").copy(y = 40f, placeholder = true))))
            main { vm.openTemplate(t) }
            assertEquals("Gewürz", vm.suggestName(day))
            main { vm.select(2L); vm.edit { it.copy(text = "Paprika edelsüß", placeholder = false) }; vm.save() }
            assertEquals("Gewürz Paprika edelsüß", vm.suggestName(day))
            main { vm = EditorViewModel(app) }
            assertEquals("nach Neustart", "Gewürz Paprika edelsüß", vm.suggestName(day))
            main { vm.newDoc() }
            assertEquals(app.getString(R.string.untitled), vm.suggestName(day))
        } finally {
            for (n in made) File(app.filesDir, "templates/$n.json").delete()
            File(app.filesDir, "recent").listFiles().orEmpty().filter { it.name !in keep }.forEach { it.delete() }
            File(app.filesDir, "current.json").let { if (current == null) it.delete() else it.writeText(current) }
            prefs.edit().apply { for (k in listOf("docName", "origin")) putString(k, before[k] as String?); putBoolean("dirty", before["dirty"] == true); remove("originTexts") }.commit()
        }
    }

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d) } }
    }.toByteArray()

    private fun json(label: String, version: Int = 1) = """{"format":"labeldroid","version":$version,"name":"../x/y","template":true,"label":$label}""".toByteArray()

    @Test fun exchangeRoundTrip() {
        val images = File(app.cacheDir, "t_img").apply { mkdirs() }
        val fontFile = File(app.filesDir, "fonts/Test Schrift.ttf")
        val lato = app.assets.open("fonts/lato.ttf").readBytes()
        val made = mutableSetOf(fontFile)
        try {
            fontFile.writeBytes(lato)
            val png = ByteArrayOutputStream().also { Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            File(images, "a.png").writeBytes(png)
            val d = Doc(30, 15, elements = listOf(
                text(3, "Größe {Datum:dd.MM.}").copy(font = "file:Test Schrift.ttf", placeholder = true), Element(9, Kind.IMAGE, 5f, 5f, 30f, 20f, image = "a.png")))
            val file = ByteArrayOutputStream().also { Exchange.write(it, Exchange.Label("Mein Etikett", true, d), images, fonts) }.toByteArray()
            val names = ZipInputStream(ByteArrayInputStream(file)).use { z -> generateSequence { z.nextEntry?.name }.toList() }
            assertEquals(listOf("label.json", "images/a.png", "fonts/Test Schrift.ttf"), names)

            // Gleiche Schrift ist schon da: nicht noch einmal ablegen.
            fun read() = Exchange.read(ByteArrayInputStream(file), images, fonts, app.cacheDir).labels.single()
            val r = read()
            assertEquals("Mein Etikett", r.name); assertTrue(r.template)
            val copy = r.doc.elements[1].image
            assertNotEquals("a.png", copy); assertArrayEquals(png, File(images, copy).readBytes())
            assertEquals(d.copy(elements = listOf(d.elements[0], d.elements[1].copy(image = copy))), r.doc)

            // Andere Schrift gleichen Namens bleibt unangetastet.
            val other = app.assets.open("fonts/anton.ttf").readBytes()
            fontFile.writeBytes(other)
            val id = read().doc.elements[0].font
            made += File(app.filesDir, "fonts/${id.removePrefix("file:")}")
            assertEquals("file:Test Schrift 2.ttf", id); assertArrayEquals(other, fontFile.readBytes()); assertArrayEquals(lato, fonts.file(id)!!.readBytes())
        } finally {
            made.forEach { it.delete() }; images.deleteRecursively()
        }
    }

    @Test fun wholeLibraryRoundTrip() {
        val images = File(app.cacheDir, "t_all").apply { mkdirs() }
        val dirs = listOf("templates", "own_templates", "recent").map { File(app.filesDir, it) }
        val keep = dirs.flatMap { it.listFiles().orEmpty().toList() }.toSet()
        fun cleanUp() = dirs.flatMap { it.listFiles().orEmpty().toList() }.filter { it !in keep }.forEach { it.delete() }
        try {
            val picture = "00000000-0000-0000-0000-00000000000a.png"
            File(images, picture).outputStream().use { Bitmap.createBitmap(9, 9, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
            val a = Doc(elements = listOf(Element(7, Kind.IMAGE, w = 9f, h = 9f, image = picture)))
            val b = Doc(30, 15, elements = listOf(text(1, "{Zähler:7}")))
            val labels = listOf(Exchange.Label("test all", false, a), Exchange.Label("test all", true, b), Exchange.Label("000000000001234", false, b, recent = true))
            val file = ByteArrayOutputStream().also { Exchange.writeLibrary(it, labels, images, fonts) }.toByteArray()
            File(images, picture).delete()
            val c = Exchange.read(ByteArrayInputStream(file), images, fonts, app.cacheDir)
            assertTrue(c.library); assertEquals(0, c.failed); assertTrue(File(images, picture).isFile)
            assertEquals(labels.map { listOf(it.name, it.template, it.recent, it.doc) }, c.labels.map { listOf(it.name, it.template, it.recent, it.doc) })

            val lib = Library(app).apply { refresh() }
            val n = lib.recent.size
            assertEquals(listOf("test all", "test all", "000000000001234"), c.labels.map { lib.add(it) })
            // Ein zweiter Import derselben Datei legt nichts doppelt an, geänderter Inhalt bekommt einen neuen Namen.
            assertEquals(listOf(null, null, null), c.labels.map { lib.add(it) })
            assertEquals("test all 2", lib.add(Exchange.Label("test all", false, b)))
            assertNull(lib.add(Exchange.Label("test all", false, b)))
            assertEquals(minOf(n + 1, Library.MAX_RECENT), lib.recent.size)

            // Ein defektes Etikett verhindert den Rest nicht.
            val damaged = zip("library.json" to """{"format":"labeldroid-library","version":1}""".toByteArray(), "saved/x.json" to "{".toByteArray(), "saved/y.json" to b.toJson().toByteArray())
            val r = Exchange.read(ByteArrayInputStream(damaged), images, fonts, app.cacheDir)
            assertEquals(1, r.failed); assertEquals(listOf("y"), r.labels.map { it.name })
            assertEquals(emptyList<String>(), app.cacheDir.list()!!.filter { it.startsWith("unzip-") })
        } finally { cleanUp(); images.deleteRecursively() }
    }

    @Test fun backupPutsLabelsFirst() {
        val f = File(app.filesDir, "templates/test backup.json")
        val image = File(app.filesDir, "images/test-backup.png")
        val stray = File(app.filesDir, "images/test-stray.png")
        try {
            f.writeText(Doc(elements = listOf(Element(1, Kind.IMAGE, w = 9f, h = 9f, image = image.name))).toJson())
            image.writeBytes(ByteArray(600_000)); stray.writeBytes(ByteArray(10))
            val (all, none) = Backup.select(app, 25_000_000)
            assertEquals(0, none); assertTrue(f in all && image in all); assertFalse("unbenutzt", stray in all)
            val (some, left) = Backup.select(app, 600_000)
            assertTrue(f in some); assertFalse(image in some); assertTrue(left >= 1)
        } finally { f.delete(); image.delete(); stray.delete() }
    }

    @Test fun rejectsBadFiles() {
        val images = File(app.cacheDir, "t_bad").apply { mkdirs() }
        val fontsBefore = File(app.filesDir, "fonts").list()!!.toSet()
        fun read(b: ByteArray) = runCatching { Exchange.read(ByteArrayInputStream(b), images, fonts, app.cacheDir).labels.single() }
        val good = Doc(elements = listOf(Element(1, Kind.IMAGE, 0f, 0f, 20f, 20f, image = "../../evil.png"))).toJson()
        try {
            // Doppelte Nummern werden neu vergeben.
            val twice = Doc(elements = listOf(text(5, "a"), text(5, "b"))).toJson()
            assertEquals(listOf(1L, 2L), read(zip("label.json" to json(twice))).getOrThrow().doc.elements.map { it.id })
            assertTrue(read(ByteArray(500)).isFailure)
            assertTrue(read(zip("x" to ByteArray(3))).isFailure)
            assertTrue(read(zip("label.json" to json(good, 2))).exceptionOrNull() is Exchange.Newer)
            // Kein Bild, aber ein Pfad nach draußen: abgelehnt, nichts geschrieben.
            assertTrue(read(zip("label.json" to json(good), "images/../../evil.png" to ByteArray(9))).isFailure)
            for ((from, to) in listOf(""""lengthMm":40""" to """"lengthMm":100000""", """"w":20""" to """"w":"NaN"""", """"w":20""" to """"w":1e9""", """"rot":0""" to """"rot":7""")) {
                assertTrue(from, from in good)
                assertTrue(to, read(zip("label.json" to json(good.replaceFirst(from, to)))).isFailure)
            }
            val font = Doc(elements = listOf(text(1, "a").copy(font = "file:../evil.ttf"))).toJson()
            assertTrue(read(zip("label.json" to json(font), "fonts/../evil.ttf" to ByteArray(50))).isFailure)
            // Fehlt nur das Bild, bleibt der Rest benutzbar. Der Name verliert Pfadzeichen.
            val r = read(zip("label.json" to json(good))).getOrThrow()
            assertFalse('/' in r.name || '.' in r.name); assertEquals("", r.doc.elements[0].image)
            assertEquals(0, images.list()!!.size); assertEquals(fontsBefore, File(app.filesDir, "fonts").list()!!.toSet())
            assertFalse(File(app.filesDir, "evil.ttf").exists() || File(app.filesDir, "evil.png").exists())
        } finally { images.deleteRecursively() }
    }
}
