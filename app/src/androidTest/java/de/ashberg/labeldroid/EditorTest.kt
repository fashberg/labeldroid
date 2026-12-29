package de.ashberg.labeldroid

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Reiter, Doppeltippen, Lineal, Hochformat und das Blatt für die Größe in der echten Oberfläche. */
@RunWith(AndroidJUnit4::class)
class EditorTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val ui = ins.uiAutomation
    private lateinit var a: MainActivity
    private lateinit var vm: EditorViewModel

    private fun s(id: Int, vararg args: Any) = ctx.getString(id, *args)
    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun find(label: String) = ui.clearCache().let { nodes(ui.rootInActiveWindow).find { it.contentDescription?.toString() == label || it.text?.toString() == label } }
    private fun tap(label: String) {
        // Während der Neuzeichnung kann ein Knoten kurz veraltet sein.
        repeat(10) {
            var n = find(label); while (n != null && !n.isClickable) n = n.parent
            if (n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { SystemClock.sleep(700); return }
            SystemClock.sleep(200)
        }
        throw AssertionError("„$label“ nicht antippbar")
    }
    private fun main(f: () -> Unit) { ins.runOnMainSync(f); SystemClock.sleep(600) }
    private fun shot(name: String) = File(ctx.filesDir, "ed_$name.png").outputStream().use { ui.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun event(t0: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        assertTrue(ui.injectInputEvent(e, true)); e.recycle()
    }
    private fun touch(x: Float, y: Float) = SystemClock.uptimeMillis().let { event(it, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(40); event(it, MotionEvent.ACTION_UP, x, y) }

    /** Mitte des Elements auf dem Bildschirm; das Etikett liegt unvergrößert mittig zwischen den Rändern der Fläche. */
    private fun at(e: Element): Pair<Float, Float> {
        val d = vm.doc; val dp = ctx.resources.displayMetrics.density
        val b = Rect().also { r -> nodes(ui.rootInActiveWindow).first { it.contentDescription?.startsWith(s(R.string.label_desc, 0, 0).substringBefore("0")) == true }.getBoundsInScreen(r) }
        val fit = minOf((b.width() - 56 * dp) / d.paperW, (b.height() - 92 * dp) / d.paperH)
        return b.left + b.width() / 2f + (e.box.cx - d.w / 2f) * fit to b.top + 56 * dp + (b.height() - 92 * dp) / 2 + (e.box.cy - d.h / 2f) * fit
    }

    @Before fun open() {
        a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        main { vm = ViewModelProvider(a)[EditorViewModel::class.java]; vm.setLabel(Paper(40, 12), 8, false); vm.newDoc(); vm.screen = EditorViewModel.Screen.EDITOR }
        SystemClock.sleep(900)
    }
    @After fun close() { main { vm.pad = false; if (vm.inches) vm.chooseInches(false); vm.setLabel(Paper(40, 12), 8, false); vm.newDoc(); a.finish() } }

    @Test fun tabsFollowTheSelection() {
        shot("new")
        main { vm.add(Kind.TEXT, text = "Regal Garage") }; shot("text")
        assertNotNull(find(s(R.string.underline)))
        tap(s(R.string.field_format)); assertNull(find(s(R.string.underline))); assertNotNull(find(s(R.string.fill_label))); shot("format")
        tap(s(R.string.position)); assertNotNull(find(s(R.string.duplicate))); shot("position")
        main { vm.add(Kind.LINE) }; assertNotNull(find(s(R.string.duplicate)))
        tap(s(R.string.field_format)); assertNotNull(find(s(R.string.stroke))); shot("line")
        main { vm.selectAll() }; assertNotNull(find(s(R.string.duplicate))); shot("multi")
        main { vm.select(null) }; assertNotNull(find(s(R.string.kind_barcode)))
        for (k in listOf(Kind.QR, Kind.BARCODE, Kind.RECT)) { main { vm.newDoc(); vm.add(k) }; shot("kind_$k") }
        assertNotNull(find(s(R.string.stroke)))
        main { vm.newDoc(); vm.add(Kind.QR) }; assertNotNull(find(s(R.string.content)))
    }

    @Test fun doubleTapEditsText() {
        main { vm.add(Kind.TEXT, text = "Regal Garage"); vm.select(null) }
        val e = vm.doc.elements.single(); val (x, y) = at(e)
        touch(x, y); SystemClock.sleep(700)
        assertEquals(listOf(e.id), vm.selection.toList()); assertEquals(0, vm.textRequest)
        tap(s(R.string.position))
        touch(x, y); SystemClock.sleep(90); touch(x, y); for (i in 0..3) shot("blink$i"); SystemClock.sleep(1500); shot("typing")
        assertEquals(1, vm.textRequest)
        val field = nodes(ui.rootInActiveWindow).first { it.isEditable }
        assertTrue(field.isFocused); assertEquals(e.copy(), vm.doc.elements.single())
        // Nur das markierte Wort wird unterstrichen.
        field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, android.os.Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 6); putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 12) })
        SystemClock.sleep(500)
        tap(s(R.string.underline)); assertEquals(listOf(Span(6, 12)), vm.doc.elements.single().underline)
        tap(s(R.string.strike)); assertEquals(listOf(Span(6, 12)), vm.doc.elements.single().strike)
        shot("marked")
        tap(s(R.string.strike)); assertEquals(emptyList<Span>(), vm.doc.elements.single().strike)
    }

    @Test fun rulerWhileDragging() {
        for (wide in listOf(false, true)) {
            main { if (wide) vm.chooseInches(true); if (wide) vm.setLabel(Paper(30, 50), 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "Regal"); vm.select(vm.doc.elements[0].id) }
            val before = vm.doc.elements.single(); val (x, y) = at(before)
            val t0 = SystemClock.uptimeMillis()
            event(t0, MotionEvent.ACTION_DOWN, x, y)
            for (i in 1..15) { SystemClock.sleep(15); event(t0, MotionEvent.ACTION_MOVE, x - i * 8, y + i * 2) }
            SystemClock.sleep(300); assertTrue(vm.dragging); shot("ruler_$wide")
            event(t0, MotionEvent.ACTION_UP, x - 120, y + 30); SystemClock.sleep(400)
            assertFalse(vm.dragging); assertTrue(vm.doc.elements.single().x < before.x)
        }
        main { vm.pad = true }; shot("pad")
    }

    private fun drag(x: Float, y: Float, x2: Float, y2: Float, name: String?) {
        val t0 = SystemClock.uptimeMillis()
        event(t0, MotionEvent.ACTION_DOWN, x, y)
        for (i in 1..20) { SystemClock.sleep(15); event(t0, MotionEvent.ACTION_MOVE, x + (x2 - x) * i / 20, y + (y2 - y) * i / 20) }
        SystemClock.sleep(400); name?.let(::shot)
        event(t0, MotionEvent.ACTION_UP, x2, y2); SystemClock.sleep(600)
    }

    @Test fun movingOpensPositionAndTrashDeletes() {
        for ((n, p) in listOf(Paper(40, 12), Paper(50, 50, round = true)).withIndex()) {
            main { vm.setLabel(p, 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "Regal") }
            assertNull(find(s(R.string.duplicate)))
            var e = vm.doc.elements.single(); var (x, y) = at(e)
            drag(x, y, x - 60, y + 10, "move$n")
            assertNotNull(find(s(R.string.duplicate))); assertEquals(1, vm.doc.elements.size); assertNotEquals(e.x, vm.doc.elements.single().x)
            e = vm.doc.elements.single(); at(e).let { x = it.first; y = it.second }
            drag(x, y, x, 1500f, "trash$n")
            assertTrue(vm.doc.elements.isEmpty()); assertFalse(vm.moving || vm.overTrash)
            main { vm.undo() }; assertEquals(e, vm.doc.elements.single())
        }
    }

    @Test fun stylesForAWord() {
        main { vm.setLabel(Paper(30, 50), 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "Wasser H2O m2 fett kursiv") }
        fun part(m: Mark, w: String) { val at = vm.doc.elements[0].text.indexOf(w); main { vm.marked = Span(at, at + w.length); vm.mark(m) } }
        val plain = vm.renderer.render(vm.doc)
        val before = vm.doc
        part(Mark.SUB, "2O".take(1)); main { vm.marked = Span(12, 13); vm.mark(Mark.SUPER) }
        val e = vm.doc.elements[0]
        assertEquals(1, e.superscript.size)
        part(Mark.BOLD, "fett"); part(Mark.ITALIC, "kursiv"); part(Mark.STRIKE, "Wasser"); part(Mark.UNDERLINE, "kursiv")
        assertEquals(listOf("fett"), vm.doc.elements[0].let { x -> x.boldIn.map { x.text.substring(it.from, it.to) } })
        assertFalse(plain.sameAs(vm.renderer.render(vm.doc))); shot("styles")
        while (vm.canUndo && vm.doc != before) main { vm.undo() }
        assertTrue(plain.sameAs(vm.renderer.render(vm.doc)))
    }

    private fun uri(name: String, bytes: ByteArray) = android.net.Uri.fromFile(File(ctx.cacheDir, name).apply { writeBytes(bytes) })
    private fun wait(f: () -> Boolean) { repeat(50) { if (f()) return; SystemClock.sleep(100) }; fail("Zeit abgelaufen") }

    @Test fun importsVectorFiles() {
        main { vm.setLabel(Paper(30, 50), 8, false); vm.newDoc() }
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 100"><image href="https://example.invalid/x.png" width="9" height="9"/><circle cx="50" cy="50" r="40"/><rect x="100" y="10" width="90" height="80" fill="none" stroke="black" stroke-width="6"/></svg>"""
        main { vm.importImage(uri("a.svg", svg.toByteArray())) }; wait { vm.doc.elements.size == 1 }
        vm.doc.elements[0].let { assertEquals(Kind.IMAGE, it.kind); assertEquals(183f / 86, it.w / it.h, 0.05f); assertFalse(it.dither) }
        shot("svg")
        val pdf = java.io.ByteArrayOutputStream().also { o ->
            val d = android.graphics.pdf.PdfDocument()
            for (i in 1..3) d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300, 420, i).create()).let { p ->
                p.canvas.drawText("Seite $i", 60f, 200f, android.graphics.Paint().apply { textSize = 50f }); d.finishPage(p) }
            d.writeTo(o); d.close()
        }.toByteArray()
        main { vm.importImage(uri("a.pdf", pdf)) }; wait { vm.pdf != null }; SystemClock.sleep(1200); shot("pdf")
        tap(s(R.string.page_x, 2)); wait { vm.doc.elements.size == 2 }; assertNull(vm.pdf); SystemClock.sleep(500); shot("pdf_done")
        val n = vm.doc.elements.size
        main { vm.importImage(uri("b.svg", "<svg".toByteArray())) }; SystemClock.sleep(800); assertEquals(n, vm.doc.elements.size)
        assertTrue(File(ctx.cacheDir, "").listFiles()!!.none { it.name.startsWith("import") })
    }

    /** SVG und PNG zeigen dasselbe wie der Druck. */
    @Test fun exportsPictures() {
        val fonts = Fonts(ctx); val r = Renderer(ctx, fonts)
        val docs = listOf(
            Templates.build(r, "de", 50, 50, true).first { it.name == "Valentinstag" }.doc, Templates.build(r, "de", 50, 50, true).first { it.name == "Kaffeedose" }.doc,
            Templates.build(r, "de", 30, 50).first { it.name == "QR-Code groß" }.doc, Templates.build(r, "de", 30, 50).first { it.name == "Jahrestag" }.doc,
            Templates.build(r, "de", 40, 12).first { it.name == "Inventar" }.doc,
            Doc(30, 50, upright = true, elements = listOf(Element(1, Kind.TEXT, 20f, 20f, text = "Ärger 🎉 m2", size = 50f, superscript = listOf(Span(10, 11)), rot = 0), Element(2, Kind.RECT, 30f, 120f, 90f, 90f, style = "triangle", stroke = 4f), Element(3, Kind.RECT, 150f, 120f, 120f, 80f, style = "oval", filled = true, tilt = 20f))
                .map { r.fitSize(it) }))
        val out = mutableListOf<Bitmap>()
        for ((i, d) in docs.withIndex()) {
            val svg = Drawing.svg(r, d); File(ctx.filesDir, "export$i.svg").writeText(svg)
            val png = Drawing.png(r, d); File(ctx.filesDir, "export$i.png").outputStream().use { png.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertEquals(d.paperW * 4 to d.paperH * 4, png.width to png.height)
            val again = Bitmap.createBitmap(d.paperW * 4, d.paperH * 4, Bitmap.Config.ARGB_8888)
            com.caverock.androidsvg.SVG.getFromString(svg).apply { setDocumentWidth("100%"); setDocumentHeight("100%") }.renderToCanvas(android.graphics.Canvas(again))
            var diff = 0; var ink = 0
            fun dark(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y).let { android.graphics.Color.alpha(it) > 128 && android.graphics.Color.green(it) < 128 }
            for (y in 0 until png.height step 3) for (x in 0 until png.width step 3) { val a = dark(png, x, y); if (a) ink++; if (a != dark(again, x, y)) diff++ }
            // Die Kanten farbiger Emojis fallen je nach Rasterung anders aus.
            assertTrue("$i: $diff von $ink", diff < ink * (if (i == 5) 0.05 else 0.03) && ink > 100)
            out += png
        }
    }

    @Test fun menusAndRoundSheet() {
        tap(s(R.string.shapes)); shot("shapes"); tap(s(R.string.style_triangle)); assertEquals("triangle", vm.doc.elements.single().style); shot("triangle")
        main { vm.newDoc(); vm.setLabel(Paper(50, 50, round = true), 8, false); vm.add(Kind.RECT, shape = "circle") }; shot("round_circle")
        main { vm.newDoc(); vm.add(Kind.QR) }; assertTrue(Layout.inOval(vm.doc.elements[0].box, vm.doc)); assertFalse(vm.cutCode); shot("round_qr")
        main { vm.select(null) }; nodes(ui.rootInActiveWindow).filter { it.isScrollable }.forEach { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }; SystemClock.sleep(600); tap(s(R.string.kind_image)); shot("image_menu"); ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); SystemClock.sleep(500)
        tap("Ø 50 mm"); SystemClock.sleep(500); shot("round_sheet"); tap(s(R.string.close))
        tap("Ø 50 mm"); SystemClock.sleep(500); tap(s(R.string.inch)); assertTrue(vm.inches); assertNotNull(find(s(R.string.apply_x, "Ø 1.97″"))); shot("inch_sheet")
        tap("mm"); assertFalse(vm.inches); assertNotNull(find(s(R.string.apply_x, "Ø 50 mm"))); tap(s(R.string.inch)); tap(s(R.string.close))
        tap(s(R.string.menu)); tap(s(R.string.export_open)); shot("export"); tap(s(R.string.cancel))
        tap(s(R.string.menu)); tap(s(R.string.library_open)); tap(s(R.string.templates)); SystemClock.sleep(3000); shot("round_library")
    }

    /** Verweise gelten nach dem Löschen anderer Felder weiter und treffen nie ein neues Element. */
    @Test fun linksSurviveDeleting() {
        main { vm.setLabel(Paper(50, 50), 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "Kopf"); vm.add(Kind.TEXT, text = "Produkt: 4711"); vm.add(Kind.QR) }
        main { vm.edit { it.copy(text = "https://example.com/product/{field:2,10}") } }
        fun code() = vm.doc.elements.single { it.kind == Kind.QR }
        assertEquals("https://example.com/product/4711", code().expanded())
        main { vm.select(1); vm.delete() }
        assertEquals("https://example.com/product/4711", code().expanded()); assertEquals(null, vm.renderer.problem(code()))
        // Ohne Ziel meldet der Code einen Fehler, auch wenn danach neue Elemente entstehen.
        main { vm.select(3); vm.duplicate(); vm.delete(); vm.select(2); vm.delete() }
        assertEquals(R.string.link_missing, vm.renderer.problem(code()))
        main { vm.edit { it }; vm.add(Kind.TEXT, text = "Anderes") }
        assertEquals(R.string.link_missing, vm.renderer.problem(code()))
        // Verweist ein Text auf das zuletzt angelegte und dann gelöschte Element, bleibt dessen Nummer frei.
        main { vm.newDoc(); vm.add(Kind.TEXT, text = "A"); vm.add(Kind.TEXT, text = "B"); vm.select(1); vm.edit { it.copy(text = "{field:2}") }; vm.select(2); vm.delete(); vm.add(Kind.TEXT, text = "C") }
        assertEquals(listOf(1L, 3L), vm.doc.elements.map { it.id })
        main { vm.undo(); vm.undo() }; assertEquals("B", vm.doc.elements[0].expanded())
    }

    /** Alle Arten von Codes mit jeder Fehlerkorrektur; die Bilder prüft ein fremder Leser am Rechner. */
    @Test fun codeTypes() {
        val dir = java.io.File(vm.getApplication<android.app.Application>().filesDir, "codes").apply { deleteRecursively(); mkdirs() }
        val texts = listOf("https://example.com/product/4711", "Grüße, Žofia Ж 5 €")
        for (t in Code2D.entries) for (level in t.levels.map { it.first } + -1) for ((i, text) in (if (t == Code2D.ARUCO) listOf("0", "7", "999") else texts).withIndex()) {
            val e = vm.renderer.fitSize(Element(1, Kind.QR, 24f, 24f, 330f, 330f, text = text, code = t, level = level, maxW = 330f))
            assertEquals("$t $level", null, vm.renderer.problem(e))
            val b = vm.renderer.render(Doc(50, 50, upright = true, elements = listOf(e)))
            java.io.File(dir, "${t}_${level}_$i.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (bad in listOf("1000", "-1", "x", "")) assertEquals(R.string.aruco_invalid, vm.renderer.problem(Element(1, Kind.QR, w = 50f, h = 50f, text = bad, code = Code2D.ARUCO)))
        // Bedienung: aus dem Menü einfügen, Art und Fehlerkorrektur wählen.
        main { vm.setLabel(Paper(50, 50), 8, false); vm.newDoc() }; tap(s(R.string.kind_qr)); shot("code_menu"); tap("Aztec")
        assertEquals(Code2D.AZTEC, vm.doc.elements[0].code)
        tap(s(R.string.field_format)); shot("code_aztec")
        main { vm.setCode(Code2D.PDF417) }; shot("code_pdf417")
        vm.doc.elements[0].let { assertTrue("${it.box}", it.w > 1.5f * it.h && it.x >= 0 && it.box.r <= vm.doc.w) }
        main { vm.setCode(Code2D.ARUCO) }; assertEquals("0", vm.doc.elements[0].text); shot("code_aruco")
        main { vm.setCode(Code2D.QR); vm.edit { it.copy(level = 3) } }; shot("code_qr"); assertEquals(3, docFromJson(vm.doc.toJson()).elements[0].level)
    }

    @Test fun curvedText() {
        main { vm.setLabel(Paper(40, 50), 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "ROSMARIN"); vm.edit { it.copy(bend = 100f) } }
        val up = vm.doc.elements[0]
        main { vm.edit { it.copy(bend = 0f) } }; assertTrue(up.h > 1.4f * vm.doc.elements[0].h)
        main { vm.edit { it.copy(bend = 100f) } }; tap(s(R.string.field_format)); shot("curve")
        main { vm.edit { it.copy(bend = -100f, text = "unten\nzwei Zeilen", size = 40f) }; vm.mark(Mark.UNDERLINE) }; shot("curve_down")
        assertEquals(vm.doc.elements.map { it.bend }, docFromJson(vm.doc.toJson()).elements.map { it.bend })
        // Alles Gezeichnete liegt im Kasten.
        val b = vm.renderer.render(vm.doc); val e = vm.doc.elements[0]
        for (y in 0 until b.height) for (x in 0 until b.width) if (android.graphics.Color.green(b.getPixel(x, y)) < 128)
            assertTrue("$x $y ${e.box}", x >= e.x - 2 && x <= e.box.r + 2 && y >= e.y - 2 && y <= e.box.b + 4)
    }

    @Test fun sizesForM220() {
        main { vm.setLabel(Paper(80, 70), 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "Regal") }; shot("m220")
        tap("70 × 80 mm"); SystemClock.sleep(400); shot("m220_sheet"); assertNotNull(find(s(R.string.head_broad, "72 mm")))
        tap(s(R.string.shape_round)); assertNotNull(find(s(R.string.apply_x, "Ø 70 mm")))
        tap(s(R.string.head_broad, "72 mm")); tap(s(R.string.head_ship, "102 mm")); tap(s(R.string.shape_square)); tap(s(R.string.head_ship, "102 mm")); tap(s(R.string.head_broad, "72 mm")); tap(s(R.string.head_broad, "72 mm")); tap(s(R.string.head_ship, "102 mm")); assertNotNull(find(s(R.string.apply_x, "100 × 150 mm"))); shot("ship_sheet")
        tap(s(R.string.shape_round)); tap(s(R.string.head_ship, "102 mm")); tap(s(R.string.head_wide, "48 mm")); assertNotNull(find(s(R.string.apply_x, "Ø 50 mm")))
    }

    @Test fun portraitAndSizes() {
        main { vm.add(Kind.TEXT, text = "Regal") }
        val flat = vm.doc
        tap(s(R.string.view_upright)); assertTrue(vm.doc.upright); shot("upright12")
        tap(s(R.string.view_flat)); assertEquals(flat, vm.doc)
        tap(nodes(ui.rootInActiveWindow).first { it.text?.startsWith("40 × 12 mm") == true }.text.toString()); shot("sheet12")
        tap(s(R.string.close))
        main { vm.setLabel(Paper(30, 50), 8, false) }; shot("wide")
        val title = nodes(ui.rootInActiveWindow).first { it.text?.startsWith("50 × 30 mm") == true }.text.toString()
        tap(title); SystemClock.sleep(500); shot("sheet48")
        assertTrue(nodes(ui.rootInActiveWindow).any { it.isChecked && (it.text?.toString() == s(R.string.view_flat) || nodes(it).any { n -> n.text?.toString() == s(R.string.view_flat) }) })
        tap(s(R.string.view_upright)); tap(s(R.string.apply_x, "50 × 30 mm")); assertFalse(vm.doc.upright); shot("wide_turned")
    }
}
