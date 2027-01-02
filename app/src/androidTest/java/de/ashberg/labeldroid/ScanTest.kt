package de.ashberg.labeldroid

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/** Scannt gezeichnete „Fotos“ von Etiketten: schräg, ungleich beleuchtet, unscharf und verrauscht. Echte Fotos ersetzt das nicht. */
@RunWith(AndroidJUnit4::class)
class ScanTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = ins.targetContext
    private lateinit var a: MainActivity
    private lateinit var vm: EditorViewModel
    private val r get() = vm.renderer

    @Before fun open() {
        a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        ins.runOnMainSync { vm = ViewModelProvider(a)[EditorViewModel::class.java]; vm.goHome(); vm.chooseRoll(Paper(40, 12)); vm.newDoc(); vm.goHome() }
    }
    @After fun close() { ins.runOnMainSync { vm.closeScan(); vm.setLabel(Paper(40, 12), 8, false); vm.newDoc(); vm.goHome(); a.finish() } }

    private fun save(name: String, b: Bitmap) = File(ctx.filesDir, "scan_$name.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    private fun text(t: String, size: Float, x: Float, y: Float, font: String = "sans", bold: Boolean = false, white: Boolean = false, rot: Int = 0) =
        r.fitSize(Element(0, Kind.TEXT, text = t, size = size, font = font, bold = bold, white = white, rot = rot, align = HAlign.LEFT)).copy(x = x, y = y)
    private fun doc(l: Int, t: Int, round: Boolean = false, vararg e: Element) = Doc(l, t, upright = isWide(t), round = round, elements = e.mapIndexed { i, x -> x.copy(id = i + 1L) })

    /** Ecken des Etiketts auf dem Foto, in Anteilen. */
    private val tilted = listOf(Spot(0.14f, 0.3f), Spot(0.88f, 0.26f), Spot(0.92f, 0.66f), Spot(0.1f, 0.72f))

    private fun photo(d: Doc, at: List<Spot> = tilted, w: Int = 2400, h: Int = 1800, ground: Int = Color.rgb(112, 84, 60)): Bitmap {
        val k = 6f
        val label = Bitmap.createBitmap((d.paperW * k).toInt(), (d.paperH * k).toInt(), Bitmap.Config.ARGB_8888)
        Canvas(label).run {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(238, 236, 230) }
            if (d.round) drawOval(0f, 0f, label.width.toFloat(), label.height.toFloat(), p) else drawRoundRect(0f, 0f, label.width.toFloat(), label.height.toFloat(), 40f, 40f, p)
            scale(k, k); translate((d.paperW - d.w) / 2f, (d.paperH - d.h) / 2f); r.drawInto(this, d)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(ground)
        val wood = Paint().apply { color = Color.argb(40, 0, 0, 0) }; for (i in 0 until h step 90) c.drawRect(0f, i.toFloat(), w.toFloat(), i + 35f, wood)
        val m = Matrix().apply { setPolyToPoly(floatArrayOf(0f, 0f, label.width.toFloat(), 0f, label.width.toFloat(), label.height.toFloat(), 0f, label.height.toFloat()), 0, at.flatMap { listOf(it.x * w, it.y * h) }.toFloatArray(), 0, 4) }
        // Vorher weichzeichnen: So sieht eine nicht ganz scharfe Aufnahme aus.
        val soft = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(label, label.width / 3, label.height / 3, true), label.width, label.height, true)
        c.drawBitmap(soft, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.argb(0, 0, 0, 0), Color.argb(110, 0, 0, 0), Shader.TileMode.CLAMP) })
        val px = IntArray(w * h); out.getPixels(px, 0, w, 0, 0, w, h); val rnd = java.util.Random(7)
        for (i in px.indices) { val n = (rnd.nextGaussian() * 5).toInt(); px[i] = Color.rgb((Color.red(px[i]) + n).coerceIn(0, 255), (Color.green(px[i]) + n).coerceIn(0, 255), (Color.blue(px[i]) + n).coerceIn(0, 255)) }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun wait(what: String, ms: Long = 90000, f: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { if (f()) return; SystemClock.sleep(100) }
        save("missing", ins.uiAutomation.takeScreenshot()); throw AssertionError("$what fehlt; ${vm.scan?.note}")
    }

    /** Der ganze Weg vom Foto zum Etikett, wie ihn die Oberfläche geht. */
    private fun scan(name: String, photo: Bitmap, insert: Boolean = false): Doc {
        val uri = Uri.fromFile(save("${name}_photo", photo)); var t = SystemClock.uptimeMillis()
        ins.runOnMainSync { vm.openScan(Scan.Mode.LABEL, insert, uri) }
        wait("Foto") { vm.scan?.let { it.photo != null && !it.busy } == true }
        val find = SystemClock.uptimeMillis() - t; SystemClock.sleep(600); save("${name}_adjust", ins.uiAutomation.takeScreenshot())
        t = SystemClock.uptimeMillis(); ins.runOnMainSync { vm.finishScan() }
        wait("Etikett") { vm.scan.let { it == null || !it.busy } }
        assertNull("${vm.scan?.note}", vm.scan)
        Log.i("ScanTest", "$name: gefunden $find ms, gelesen ${SystemClock.uptimeMillis() - t} ms, ${vm.doc.lengthMm}x${vm.doc.tapeMm} rund=${vm.doc.round}")
        for (e in vm.doc.elements) Log.i("ScanTest", "  ${e.kind} ${e.x.toInt()},${e.y.toInt()} ${e.w.toInt()}x${e.h.toInt()} r${e.rot} ${e.font} ${if (e.bold) "b" else ""} s${e.size.toInt()} ${e.style} ${e.align} ${e.bars} ${e.code} ${e.level} cap=${e.caption}/${e.above} ‹${e.text.replace("\n", "¶")}›")
        save("${name}_result", r.render(vm.doc))
        return vm.doc
    }

    /** Jedes Element von [want] muss mit gleichem Text nahe derselben Stelle stehen; [near] in Punkten. */
    private fun compare(want: Doc, got: Doc, near: Float) {
        for (e in want.elements.filter { it.text.isNotEmpty() }) {
            val m = got.elements.filter { it.kind == e.kind && it.text == e.text }.minByOrNull { hypot(it.box.cx - e.box.cx, it.box.cy - e.box.cy) } ?: throw AssertionError("fehlt: ${e.text} in ${got.elements.map { it.text }}")
            assertTrue("${e.text}: ${m.box} statt ${e.box}", hypot(m.box.cx - e.box.cx, m.box.cy - e.box.cy) < near)
            if (e.kind == Kind.TEXT) assertTrue("${e.text}: Größe ${m.size} statt ${e.size}", m.size in e.size * 0.85f..e.size * 1.15f)
            assertEquals(e.text, e.rot, m.rot); assertNull(r.problem(m))
            if (e.kind == Kind.BARCODE) assertEquals(listOf(e.bars, e.caption, e.caption && e.above), listOf(m.bars, m.caption, m.above))
            if (e.kind == Kind.QR) { assertEquals(e.code, m.code); if (e.code == Code2D.QR) assertEquals(maxOf(0, e.level), m.level) }
        }
    }

    @Test fun cableLabel() {
        val d = doc(40, 12, false, r.fitSize(Element(0, Kind.QR, text = "https://example.org/k/17", level = 1, w = 84f, h = 84f, maxW = 84f)).copy(x = 14f, y = 8f),
            text("Kabel 017", 34f, 120f, 18f, bold = true), text("Keller links", 24f, 120f, 62f))
        // Wie das Etikett liegt: viermal so breit wie hoch.
        val got = scan("cable", photo(d, listOf(Spot(0.1f, 0.42f), Spot(0.9f, 0.38f), Spot(0.92f, 0.7f), Spot(0.09f, 0.72f))))
        assertEquals(listOf(40, 12), listOf(got.lengthMm, got.tapeMm)); compare(d, got, 8f)
    }

    private fun product() = doc(40, 60, false,
        Element(0, Kind.RECT, x = 10f, y = 10f, w = 460f - 92f, h = 300f, stroke = 4f), text("Apfelsaft naturtrüb", 34f, 30f, 26f, bold = true), text("Abfüllung Musterhof", 24f, 30f, 74f),
        Element(0, Kind.LINE, x = 30f, y = 112f, w = 320f, h = 3f, stroke = 3f),
        r.fitSize(Element(0, Kind.BARCODE, text = "4006381333931", bars = Code1D.EAN_13, w = 200f, h = 74f, maxW = 200f)).copy(x = 30f, y = 130f),
        r.fitSize(Element(0, Kind.BARCODE, text = "AB-1234", above = true, w = 250f, h = 66f, maxW = 250f)).copy(x = 30f, y = 226f))

    @Test fun barcodesFrameAndRule() {
        val d = product(); ins.runOnMainSync { vm.chooseRoll(d.paper) }
        val got = scan("product", photo(d, listOf(Spot(0.14f, 0.12f), Spot(0.86f, 0.1f), Spot(0.9f, 0.78f), Spot(0.1f, 0.8f))))
        assertEquals(listOf(40, 60), listOf(got.lengthMm, got.tapeMm)); compare(d, got, 12f)
        assertEquals(1, got.elements.count { it.kind == Kind.RECT }); assertEquals(1, got.elements.count { it.kind == Kind.LINE })
    }

    @Test fun roundLabel() {
        val d = doc(50, 50, true, Element(0, Kind.RECT, x = 30f, y = 38f, w = 324f, h = 324f, stroke = 5f, style = "circle"), text("Erdbeere", 52f, 92f, 120f, "serif", true), text("2026", 44f, 146f, 210f, "serif"))
        ins.runOnMainSync { vm.chooseRoll(d.paper) }
        val got = scan("round", photo(d, listOf(Spot(0.24f, 0.14f), Spot(0.76f, 0.16f), Spot(0.77f, 0.86f), Spot(0.23f, 0.84f))))
        assertTrue(got.round); compare(d.copy(elements = d.elements.filter { it.text.isNotEmpty() }), got, 14f)
        assertEquals(listOf("circle"), got.elements.filter { it.kind == Kind.RECT }.map { it.style })
    }

    /** Auf dem Kopf und quer: weiße Schrift auf Schwarz, senkrechte Zeile, 2D-Codes und ein GS1-Code. */
    @Test fun turnedLabel() {
        val gs1 = "${FNC1}00340123450000000018"
        val d = doc(100, 70, false, Element(0, Kind.RECT, x = 20f, y = 20f, w = 520f, h = 90f, filled = true), text("ZERBRECHLICH", 56f, 60f, 44f, bold = true, white = true),
            r.fitSize(Element(0, Kind.QR, code = Code2D.DATA_MATRIX, text = "DM-4711-XY", w = 130f, h = 130f, maxW = 130f)).copy(x = 40f, y = 140f),
            r.fitSize(Element(0, Kind.QR, code = Code2D.AZTEC, text = "Ticket 99", w = 130f, h = 130f, maxW = 130f)).copy(x = 380f, y = 140f),
            text("Empfänger: Petra Muster\nHauptstr. 5, 12345 Musterstadt", 30f, 30f, 320f),
            r.fitSize(Element(0, Kind.BARCODE, text = gs1, w = 480f, h = 130f, maxW = 480f)).copy(x = 40f, y = 440f), text("Lager Nord", 30f, 510f, 150f, rot = 1))
        ins.runOnMainSync { vm.chooseRoll(d.paper) }
        val up = listOf(Spot(0.86f, 0.9f), Spot(0.14f, 0.92f), Spot(0.12f, 0.1f), Spot(0.88f, 0.08f))
        val got = scan("turned", photo(d, up, 1800, 2400))
        compare(d, got, 16f); assertTrue(got.elements.any { it.kind == Kind.RECT && it.filled }); assertTrue(got.elements.first { it.text == "ZERBRECHLICH" }.white)
    }

    @Test fun insertsIntoTheOpenLabel() {
        val d = product(); ins.runOnMainSync { vm.chooseRoll(Paper(40, 60)); vm.newDoc(); vm.add(Kind.TEXT, text = "Schon da") }
        val before = vm.doc
        val got = scan("insert", photo(d, listOf(Spot(0.14f, 0.12f), Spot(0.86f, 0.1f), Spot(0.9f, 0.78f), Spot(0.1f, 0.8f))), insert = true)
        assertTrue(got.elements.any { it.text == "Schon da" }); assertEquals(got.elements.size, got.elements.map { it.id }.toSet().size); assertEquals(got.elements.size - 1, vm.selection.size)
        ins.runOnMainSync { vm.undo() }; assertEquals(before, vm.doc)
    }

    /** Kamera von der Vorschau bis zum Foto; was davor liegt, ist egal. */
    @Test fun cameraTakesAPhoto() {
        org.junit.Assume.assumeTrue(ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY))
        ins.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.CAMERA)
        ins.runOnMainSync { vm.openScan(Scan.Mode.LABEL, false) }
        SystemClock.sleep(6000); save("camera", ins.uiAutomation.takeScreenshot())
        fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? = if (n == null || n.text?.toString() == a.getString(R.string.take_photo)) n else (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it)) }
        val node = find(ins.uiAutomation.rootInActiveWindow); assertNotNull(node)
        generateSequence(node) { it.parent }.first { it.isClickable }.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        wait("Foto", 30000) { vm.scan?.let { it.photo != null && !it.busy } == true }
        SystemClock.sleep(800); save("camera_adjust", ins.uiAutomation.takeScreenshot())
        assertTrue(vm.scan!!.photo!!.let { it.width > 600 && it.height > 600 })
    }

    @Test fun nothingToRead() {
        val p = photo(doc(40, 12))
        ins.runOnMainSync { vm.openScan(Scan.Mode.LABEL, false, Uri.fromFile(save("empty", p))) }
        wait("Foto") { vm.scan?.let { it.photo != null && !it.busy } == true }
        ins.runOnMainSync { vm.finishScan() }; wait("Hinweis") { vm.scan?.let { !it.busy && it.note != null } == true }
        assertEquals(ctx.getString(R.string.scan_none), vm.scan!!.note)
    }

    /** Jede Art wird mit genau demselben Inhalt nachgebaut, und der Nachbau ist wieder lesbar. */
    @Test fun everyKindOfCode() {
        ins.runOnMainSync { vm.chooseRoll(Paper(60, 40)); vm.newDoc() }
        val bars = mapOf(Code1D.CODE_128 to "Abc 123/x", Code1D.EAN_13 to "4012345678901", Code1D.EAN_8 to "96385074", Code1D.UPC_A to "036000291452", Code1D.UPC_E to "01234565", Code1D.CODE_39 to "K-39 X", Code1D.CODE_93 to "WIKI93", Code1D.ITF to "12345678", Code1D.CODABAR to "A12345B")
        val squares = mapOf(Code2D.QR to "WIFI:T:WPA;S:Netz;P:geheim;;", Code2D.DATA_MATRIX to "DM 1", Code2D.AZTEC to "Aztec Größe", Code2D.PDF417 to "PDF417 Inhalt")
        val all = bars.map { (b, t) -> (if (b == Code1D.CODABAR) 230f else 300f).let { w -> Element(1, Kind.BARCODE, text = t, bars = b, w = w, h = 90f, maxW = w) } } // Codabar braucht breite Ruhezonen + squares.map { (c, t) -> Element(1, Kind.QR, text = t, code = c, w = 200f, h = 200f, maxW = 200f, maxH = if (c == Code2D.PDF417) 200f else 0f) }
        val bad = ArrayList<String>()
        for (e in all) {
            val s = r.fitSize(e).let { it.copy(x = (320 - it.w) / 2, y = (480 - it.h) / 2) }; val name = "${e.bars} ${e.code} ${e.text}"
            assertNull(name, r.problem(s))
            val p = photo(doc(60, 40, false, s), listOf(Spot(0.3f, 0.1f), Spot(0.72f, 0.12f), Spot(0.73f, 0.88f), Spot(0.29f, 0.9f)))
            ins.runOnMainSync { vm.newDoc(); vm.openScan(if (e.kind == Kind.QR) Scan.Mode.SQUARE else Scan.Mode.STRIPES, true, Uri.fromFile(save("code", p))) }
            wait(name, 20000) { vm.scan == null || vm.scan?.note != null }
            ins.runOnMainSync { } // Der Code wird gleich nach dem Schließen eingefügt.
            if (vm.scan != null) { Log.i("ScanTest", "nicht gelesen: $name"); bad += name; ins.runOnMainSync { vm.closeScan() }; continue }
            val n = vm.doc.elements.single { it.kind == e.kind }
            assertEquals(name, listOf(e.text, e.bars, e.code), listOf(n.text, n.bars, n.code)); assertNull(name, r.problem(n)); assertEquals(listOf(n.id), vm.selection)
            val again = CodeReader.one(Sheet.gray(Bitmap.createScaledBitmap(r.render(vm.doc), 960, 1440, false)), e.kind == Kind.QR, true)
            assertEquals(name, e.text, again?.text)
            ins.runOnMainSync { vm.undo() }; assertTrue(vm.doc.elements.isEmpty())
        }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun captionBelowAboveOrOff() {
        fun lines(e: Element) = r.render(doc(60, 40, false, r.fitSize(e.copy(text = "12345678", w = 300f, h = 90f, maxW = 300f)))).let { b -> (0 until 90).map { y -> (0 until 300).count { b.getPixel(it, y) == Color.BLACK } } }
        val e = Element(1, Kind.BARCODE); val below = lines(e); val above = lines(e.copy(above = true)); val off = lines(e.copy(caption = false))
        assertEquals(1, off.toSet().size); assertEquals(off[0], below[0]); assertNotEquals(off[0], below[80]); assertEquals(off[0], above[89]); assertNotEquals(off[0], above[6])
        val back = docFromJson(Doc(elements = listOf(e.copy(above = true, bars = Code1D.ITF))).toJson()).elements[0]; assertTrue(back.above); assertEquals(Code1D.ITF, back.bars)
    }

    /** EAN-13 wie auf Verpackungen: erste Ziffer links, lange Striche außen und in der Mitte, zweimal sechs Ziffern. */
    @Test fun eanLooksLikeOnPackages() {
        val sheet = Bitmap.createBitmap(640, 900, Bitmap.Config.ARGB_8888); val c = Canvas(sheet); c.drawColor(Color.LTGRAY); var top = 5f
        for (room in listOf(184f, 224f, 304f, 620f)) for (above in listOf(false, true)) {
            val e = r.fitSize(Element(1, Kind.BARCODE, text = "3337875597395", bars = Code1D.EAN_13, above = above, w = room, h = 80f + room / 10, maxW = room))
            val lead = r.eanLead(e).toInt(); val s = r.moduleDots(e)!!; assertTrue("$room", lead > 0 && e.w <= room && e.w == lead + 95f * s); assertEquals(r.fitSize(e), e)
            val b = Bitmap.createBitmap(e.w.toInt(), e.h.toInt(), Bitmap.Config.ARGB_8888); Canvas(b).run { drawColor(Color.WHITE); r.drawInto(this, doc(100, 100, false, e)) }
            c.drawBitmap(b, 5f, top, null); if (above) top += b.height + 10 else c.drawBitmap(b, 5f, top, null).also { if (room < 300) c.translate(320f, 0f) else top += b.height + 10 }
            if (above && room < 300) c.translate(-320f, 0f)
            fun dark(x: Int, y: Int) = Color.green(b.getPixel(x, if (above) b.height - 1 - y else y)) < 128
            // Kurz unter den kurzen Strichen stehen nur noch die sechs langen.
            val mid = b.height / 3; val short = (4 until 44).first { dark(lead + it * s, mid) }; val low = (mid until b.height).first { !dark(lead + short * s, it) } + 1
            save("ean", sheet)
            val long = (0 until 95).filter { m -> (0 until s).all { dark(lead + m * s + it, low) } }
            assertTrue("$room $long", long.containsAll(listOf(0, 2, 46, 48, 92, 94)))
            assertTrue((0 until b.height).any { y -> (0 until lead - s).any { dark(it, y) } })
            assertEquals("3337875597395", CodeReader.one(Sheet.gray(r.render(doc(100, 100, false, e.copy(x = 60f, y = 60f)))), false, true)?.text)
        }
        save("ean", sheet)
        // Ein Code aus einer älteren Version bleibt, wie er war.
        assertEquals(0f, r.eanLead(Element(1, Kind.BARCODE, text = "3337875597395", bars = Code1D.EAN_13, w = 190f, h = 80f)), 0f)
    }

    @Test fun opensLabelFiles() {
        val d = doc(40, 12, false, text("Datei", 40f, 20f, 20f))
        val own = File(ctx.cacheDir, "a.labeldroid").also { f -> f.outputStream().use { Exchange.write(it, Exchange.Label("Meins", false, d), r.imageDir, vm.fonts) } }
        val blue = File(ctx.cacheDir, "b.json").also { it.writeText(NiimBlue(r, vm.fonts).write(listOf(Exchange.Label("Blau", false, d)))) }
        for (f in listOf(own, blue)) {
            ins.runOnMainSync { vm.newDoc(); vm.goHome(); vm.openFile(Uri.fromFile(f)) }
            wait("Etikett aus ${f.name}", 10000) { if (vm.opening != null) ins.runOnMainSync { vm.finishOpening(false) }; vm.screen == EditorViewModel.Screen.EDITOR && vm.doc.elements.any { it.text == "Datei" } }
        }
        val many = File(ctx.cacheDir, "c.json").also { it.writeText(NiimBlue(r, vm.fonts).write(listOf(Exchange.Label("Viele 1", false, d), Exchange.Label("Viele 2", false, d)))) }
        ins.runOnMainSync { vm.goHome(); vm.openFile(Uri.fromFile(many)) }
        wait("Bibliothek", 10000) { vm.library.saved.any { it.name.startsWith("Viele 2") } }
        ins.runOnMainSync { vm.library.saved.filter { it.name.startsWith("Viele") }.forEach { vm.library.delete(it) } }
        val picture = File(ctx.cacheDir, "d.png").also { f -> f.outputStream().use { photo(d).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        ins.runOnMainSync { vm.openFile(Uri.fromFile(picture)) }; wait("Zuschnitt", 10000) { vm.sheet != null }; ins.runOnMainSync { vm.closeSheet() }
    }
}
