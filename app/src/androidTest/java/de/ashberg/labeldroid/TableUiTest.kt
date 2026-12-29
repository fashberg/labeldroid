package de.ashberg.labeldroid

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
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

@RunWith(AndroidJUnit4::class)
class TableUiTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val ui = ins.uiAutomation
    private lateinit var a: MainActivity
    private lateinit var vm: EditorViewModel

    private fun s(id: Int, vararg args: Any) = ctx.getString(id, *args)
    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun all() = ui.clearCache().let { nodes(ui.rootInActiveWindow) }
    private fun shot(name: String) = File(ctx.filesDir, "ed_$name.png").outputStream().use { ui.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun tap(label: Int) {
        for (i in 0 until 40) {
            var n = all().find { it.text?.toString() == s(label) || it.contentDescription?.toString() == s(label) }
            while (n != null && !n.isClickable) n = n.parent
            if (n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { SystemClock.sleep(500); return }
            // Weiter hinten in der Leiste.
            if (i % 5 == 4) all().filter { it.isScrollable }.forEach { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
            SystemClock.sleep(150)
        }
        shot("table_missing"); fail("${s(label)} fehlt")
    }
    private fun main(f: () -> Unit) { ins.runOnMainSync(f); SystemClock.sleep(400) }
    private val e get() = vm.doc.elements.last()
    private val g get() = e.grid!!

    /** Bildschirmpunkt der Etikettstelle, gerechnet wie in [LabelCanvas]. */
    private fun at(x: Float, y: Float): Pair<Float, Float> {
        val d = vm.doc; val b = Rect()
        val label = all().first { it.contentDescription?.toString() == s(R.string.label_desc, d.lengthMm, d.tapeMm) }; label.getBoundsInScreen(b)
        val dp = ctx.resources.displayMetrics.density
        val compact = b.height() < 190 * dp; val top = (if (compact) 28 else 56) * dp; val bottom = (if (compact) 12 else 36) * dp
        val k = minOf((b.width() - 56 * dp) / d.paperW, (b.height() - top - bottom) / d.paperH)
        return b.left + (b.width() - d.paperW * k) / 2 + ((d.paperW - d.w) / 2f + x) * k to b.top + top + (b.height() - top - bottom - d.paperH * k) / 2 + ((d.paperH - d.h) / 2f + y) * k
    }
    private fun cell(r: Int, c: Int): Pair<Float, Float> { val b = e.cellBox(g, g.at(r, c)); return at(e.x + b.cx, e.y + b.cy) }
    /** Zieht von [p] nach [q]; ohne [q] ein Tipp. [hold] wartet vorher so lange. */
    private fun touch(p: Pair<Float, Float>, q: Pair<Float, Float>? = null, hold: Long = 0) {
        val t0 = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, y, 0).let { it.source = InputDevice.SOURCE_TOUCHSCREEN; assertTrue(ui.injectInputEvent(it, true)); it.recycle() }
        send(MotionEvent.ACTION_DOWN, p.first, p.second); SystemClock.sleep(hold)
        val end = q ?: p
        // Kurze Wege in wenigen Schritten, sonst dauert es so lange wie ein Halten.
        val n = q?.let { (kotlin.math.hypot(it.first - p.first, it.second - p.second) / 14).toInt().coerceIn(8, 40) } ?: 0
        if (q != null) for (i in 1..n) { SystemClock.sleep(4); send(MotionEvent.ACTION_MOVE, p.first + (q.first - p.first) * i / n, p.second + (q.second - p.second) * i / n) }
        send(MotionEvent.ACTION_UP, end.first, end.second); SystemClock.sleep(500)
    }
    private fun key(code: Int, shift: Boolean = false) {
        val t = SystemClock.uptimeMillis(); val m = if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        for (x in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) ui.injectInputEvent(KeyEvent(t, SystemClock.uptimeMillis(), x, code, 0, m), true)
        SystemClock.sleep(300)
    }

    @Before fun open() {
        a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        main { vm = ViewModelProvider(a)[EditorViewModel::class.java]; vm.chooseInches(false); vm.setLabel(Paper(50, 80), 8, false); vm.newDoc(); vm.screen = EditorViewModel.Screen.EDITOR }
        SystemClock.sleep(800)
    }
    @After fun close() = main { vm.setLabel(Paper(40, 12), 8, false); vm.newDoc(); vm.goHome(); a.finish() }

    @Test fun cellsByTouch() {
        tap(R.string.kind_table); assertEquals(Kind.TABLE, e.kind); assertEquals(9, g.cells.size); shot("table_new")
        touch(cell(1, 1)); assertEquals(CellRange(1, 1), vm.cells)
        // Vorhandene Mehrfachauswahl: antippen erweitert, danach verbinden.
        tap(R.string.multi); touch(cell(2, 2)); assertEquals(CellRange(1, 1, 2, 2), vm.cells); assertEquals(listOf(e.id), vm.selection)
        tap(R.string.field_format); shot("table_multi"); tap(R.string.cells_merge); assertEquals(6, g.cells.size); assertEquals(2, g.at(2, 2).rows)
        // Auch Ziehen wählt mit der Mehrfachauswahl Zellen, statt die Tabelle zu verschieben.
        val before = vm.doc; touch(cell(0, 0), cell(0, 2)); assertEquals(CellRange(0, 0, 0, 2), vm.cells); assertEquals(before, vm.doc); tap(R.string.multi)
        touch(cell(2, 2)); tap(R.string.cells_split); assertEquals(9, g.cells.size)
        // Halten nimmt ohne den Knopf dazu.
        touch(cell(0, 0)); SystemClock.sleep(400); touch(cell(1, 1), hold = 900); assertEquals(CellRange(0, 0, 1, 1), vm.cells)
        // Linie ziehen verbreitert die Spalte, die Tabelle bleibt liegen.
        touch(cell(0, 0)); val old = e; val xs = g.stops(g.cols, e.w); val y = e.y + e.cellBox(g, g.at(0, 0)).cy
        touch(at(e.x + xs[1], y), at(e.x + xs[1] + 60, y)); val by = g.stops(g.cols, e.w)[1] - xs[1]; assertTrue("$by", by in 25f..62f); assertEquals(old.frame, e.frame); shot("table_wide")
        main { vm.undo() }; assertEquals(old, e)
        // Neben einer Linie gegriffen, wandert die ganze Tabelle.
        touch(cell(1, 1), cell(1, 1).let { it.first to it.second + 60 }); assertTrue(e.y > old.y); assertEquals(old.table, e.table); main { vm.undo() }
        // Pluszeichen: Zeile unter und Spalte links der gewählten Zelle.
        touch(cell(1, 1)); val dp = ctx.resources.displayMetrics.density
        val ys = g.stops(g.rows, e.h); val rowPlus = at(e.x + e.w, e.y + ys[2]).let { it.first + 24 * dp to it.second }
        touch(rowPlus); assertEquals(4, g.rows.size); assertEquals(CellRange(2, 1), vm.cells); assertTrue(e.h > old.h)
        val colPlus = at(e.x + g.stops(g.cols, e.w)[1], e.y).let { it.first to it.second - 24 * dp }
        touch(colPlus); assertEquals(4, g.cols.size); assertTrue(e.x >= 0 && e.x + e.w <= vm.doc.w); shot("table_plus")
        tap(R.string.field_format); shot("line_icons")
        // Alle sechs Knöpfe stehen ohne Scrollen in einer Reihe.
        val at = listOf(R.string.row_below, R.string.row_above, R.string.row_delete, R.string.col_left, R.string.col_right, R.string.col_delete).map { l -> Rect().also { r -> all().first { it.contentDescription?.toString() == s(l) }.getBoundsInScreen(r) } }
        assertEquals(1, at.map { it.top }.distinct().size); assertTrue(at.all { it.width() == at[0].width() && it.right <= ctx.resources.displayMetrics.widthPixels })
        tap(R.string.row_delete); tap(R.string.col_delete); assertEquals(listOf(3, 3), listOf(g.rows.size, g.cols.size))
    }

    /** Beide Enden einer Linie: mit Einrasten waagrecht oder senkrecht, ohne in jede Richtung. */
    @Test fun lineEnds() {
        main { if (!vm.snapping) vm.toggleSnapping(); vm.add(Kind.LINE) }
        fun ends(): List<Pair<Float, Float>> { val h = Layout.turn((if (e.rot % 2 == 0) e.w else e.h) / 2, 0f, e.rot * 90 + e.tilt); return listOf(e.frame.cx - h.first to e.frame.cy - h.second, e.frame.cx + h.first to e.frame.cy + h.second) }
        fun near(a: Pair<Float, Float>, b: Pair<Float, Float>, by: Float = 1.5f) = assertTrue("$a $b", kotlin.math.hypot(a.first - b.first, a.second - b.second) <= by)
        fun pull(i: Int, to: Pair<Float, Float>) { val p = ends()[i]; touch(at(p.first, p.second), at(to.first, to.second)) }
        val (a0, b0) = ends()
        pull(1, 300f to b0.second + 40); near(a0, ends()[0]); assertEquals(0f, e.tilt, 0f); assertEquals(0, e.rot); near(300f to b0.second, ends()[1], 25f); shot("line_level")
        pull(1, a0.first + 20 to b0.second + 120); near(a0, ends()[0]); assertEquals(1, e.rot); assertEquals(0f, e.tilt, 0f)
        main { vm.toggleSnapping() }
        try {
            pull(1, 400f to b0.second + 130); near(a0, ends()[0]); near(400f to b0.second + 130, ends()[1], 25f); assertTrue(e.tilt != 0f)
            val b = ends()[1]; pull(0, 150f to 60f); near(b, ends()[1]); near(150f to 60f, ends()[0], 25f); shot("line_free")
            assertEquals(vm.doc, docFromJson(vm.doc.toJson())); Exchange.check(vm.doc)
            // Über den anderen Punkt hinweg gezogen, dreht sie sich um.
            pull(1, 40f to 100f); near(150f to 60f, ends()[0], 27f); near(40f to 100f, ends()[1], 25f)
            // In der Mitte gegriffen, wandert sie im Ganzen.
            val old = e; touch(at(e.frame.cx, e.frame.cy), at(e.frame.cx + 80, e.frame.cy + 40)); assertEquals(old.tilt, e.tilt, 0f); assertEquals(old.w, e.w, 0f); assertTrue(e.x > old.x + 40)
        } finally { main { vm.toggleSnapping() } }
    }

    /** Der Papierkorb steht neben dem Magneten, solange etwas gewählt ist. */
    @Test fun trashDeletesTheSelection() {
        fun there() = all().any { it.contentDescription?.toString() == s(R.string.delete) }
        main { vm.add(Kind.TEXT); vm.add(Kind.LINE); vm.select(null) }; assertFalse(there())
        main { vm.select(vm.doc.elements[0].id) }; assertTrue(there()); shot("line_trash")
        tap(R.string.delete); assertEquals(listOf(Kind.LINE), vm.doc.elements.map { it.kind }); assertFalse(there())
        main { vm.undo() }; assertEquals(2, vm.doc.elements.size)
    }

    /** Vorlagen richten sich im Editor nach dem offenen Etikett, auf der Startseite nach der eingelegten Rolle. */
    @Test fun templatesFollowTheLabel() {
        val old = vm.rollPaper
        main { vm.chooseRoll(Paper(40, 12)); vm.goHome(); vm.newDoc() }
        try {
            assertEquals(40 to 12, vm.templateSize)
            main { vm.setLabel(Paper(70, 70, round = true), 8, false) }; tap(R.string.open_gallery); SystemClock.sleep(3000); shot("line_round")
            assertEquals(70 to 70, vm.templateSize); assertTrue(vm.templateRound)
            val list = vm.templates.getValue(70 to 70); assertTrue(list.isNotEmpty() && list.all { it.doc.round && it.doc.lengthMm == 70 && it.doc.tapeMm == 70 })
            assertTrue(all().any { it.text?.contains(sizeUnit(70, 70, true)) == true })
            main { vm.openTemplate(list[0]) }; assertTrue(vm.doc.round); assertEquals(70, vm.doc.tapeMm)
            main { vm.goHome() }; assertEquals(40 to 12, vm.templateSize); assertFalse(vm.templateRound)
        } finally {
            // Ohne Rolle anfangen heißt ohne aufhören, sonst bekommen die nächsten Tests deren Größe.
            if (old != null) main { vm.chooseRoll(old) } else ctx.getSharedPreferences("labeldroid", 0).let { p -> p.edit().apply { p.all.keys.filter { it.startsWith("roll") }.forEach { remove(it) } }.commit() }
        }
    }

    /** Weiße Zellen bekommen einen schwarzen Hintergrund, dazwischen liegt eine weiße Linie; ohne ihn sind sie durchsichtig. */
    @Test fun whiteCells() {
        main { vm.add(Kind.TABLE); vm.editTable { t -> t.copy(cells = t.cells.map { it.copy(text = "Text ${it.row}${it.col}") }) } }
        touch(cell(0, 0)); tap(R.string.multi); touch(cell(0, 1)); tap(R.string.multi); tap(R.string.field_format); tap(R.string.white); shot("line_white")
        assertEquals(listOf(0 to 0, 0 to 1), g.cells.filter { it.white && it.back }.map { it.row to it.col })
        val b = vm.renderer.render(vm.doc)
        fun dark(x: Float, y: Float) = android.graphics.Color.green(b.getPixel(x.toInt(), y.toInt())) < 128
        fun share(r: Int, c: Int): Float { val q = e.cellBox(g, g.at(r, c)); var n = 0; var all = 0; for (y in 4 until q.h.toInt() - 4) for (x in 4 until q.w.toInt() - 4) { all++; if (dark(e.x + q.x + x, e.y + q.y + y)) n++ }; return n.toFloat() / all }
        assertTrue(share(0, 0) in 0.6f..0.99f && share(0, 1) in 0.6f..0.99f); assertTrue(share(0, 2) in 0.01f..0.4f && share(1, 0) in 0.01f..0.4f)
        val q = e.cellBox(g, g.at(0, 0)); assertFalse(dark(e.x + q.r, e.y + q.y + 8)); assertTrue(dark(e.x + q.r + 8, e.y + q.y + 8))
        assertEquals(vm.doc, docFromJson(vm.doc.toJson())); Exchange.check(vm.doc)
        // Ohne Hintergrund bleibt nur weiße Schrift, auf dem leeren Etikett also nichts.
        tap(R.string.black_back); assertTrue(g.at(0, 0).white && !g.at(0, 0).back); val n = vm.renderer.render(vm.doc)
        for (y in 4 until q.h.toInt() - 4) for (x in 4 until q.w.toInt() - 4) assertEquals(android.graphics.Color.WHITE, n.getPixel((e.x + q.x + x).toInt(), (e.y + q.y + y).toInt()))
        tap(R.string.black_back); assertTrue(g.at(0, 0).back); tap(R.string.white); assertTrue(g.cells.none { it.white || it.back })
    }

    /** Dasselbe bei Texten; der Hintergrund übersteht Speichern und den Weg über NiimBlue. */
    @Test fun whiteText() {
        main { vm.add(Kind.TEXT, text = "Regal") }; tap(R.string.field_format); tap(R.string.white); assertTrue(e.white && e.back); shot("line_text")
        fun shown(d: Doc) = vm.renderer.render(d).let { b -> var n = 0; for (y in 0 until b.height) for (x in 0 until b.width) if (android.graphics.Color.green(b.getPixel(x, y)) < 128) n++; n }
        val full = shown(vm.doc); assertTrue("$full", full > e.w * e.h / 2); assertEquals(vm.doc, docFromJson(vm.doc.toJson()))
        val blue = NiimBlue(vm.renderer, vm.fonts)
        val back = blue.read(blue.write(listOf(Exchange.Label("x", false, vm.doc))), "x").labels.single().doc
        assertEquals(listOf(Kind.RECT, Kind.TEXT), back.elements.map { it.kind }); assertTrue(kotlin.math.abs(shown(back) - full) < full / 20)
        tap(R.string.black_back); assertTrue(e.white && !e.back); assertEquals(0, shown(vm.doc))
        tap(R.string.white); assertFalse(e.white || e.back); tap(R.string.black_back); assertTrue(e.white && e.back)
    }

    /** Der Drehknopf: einzeln quer und hoch, schnell hintereinander auch 180° und 270°. Gedruckt wird immer dasselbe. */
    @Test fun turnsAllTheWay() {
        for (p in listOf(Paper(50, 80), Paper(30, 50), Paper(40, 12), Paper(40, 14, endless = true, autoLength = true))) {
            main { vm.setLabel(p, 8, false); vm.newDoc(); vm.add(Kind.RECT); vm.edit { it.copy(x = 30f, y = 20f, w = 60f, h = 24f, filled = true) }; vm.add(Kind.RECT); vm.edit { it.copy(x = 120f, y = 40f, w = 20f, h = 40f, filled = true) } }
            val start = vm.doc
            fun print(d: Doc, r: Boolean) = vm.renderer.raster(d, r, 3, 2, 0, head = if (p.tapeMm > 50) BROAD_DOTS else if (p.tapeMm > 16) WIDE_DOTS else 96)
            val seen = mutableListOf<Doc>()
            ins.runOnMainSync { repeat(4) { vm.turnView(); seen += vm.doc } }
            assertEquals(listOf(!start.upright to false, start.upright to false, start.upright to true, !start.upright to true), seen.map { it.upright to it.flipped })
            assertEquals(start, seen[1]); assertEquals(start.elements.map { (it.rot + 2) % 4 }, seen[2].elements.map { it.rot })
            for (d in seen) { for (r in listOf(false, true)) assertArrayEquals("$p ${d.upright} ${d.flipped}", print(start, r), print(d, r)); assertEquals(d, docFromJson(d.toJson())) }
            // Nach einer anderen Eingabe oder 4 Sekunden wieder richtig herum; ein Schritt zurück nimmt die ganze Folge zurück.
            if (p.tapeMm == 12) SystemClock.sleep(4100) else main { vm.onUserInteraction(); vm.onUserInteraction() }
            main { vm.turnView() }; assertEquals(start, vm.doc); main { vm.undo(); vm.undo() }; assertEquals(start, vm.doc)
        }
        main { vm.setLabel(Paper(50, 80), 8, false); vm.newDoc(); vm.add(Kind.TEXT, text = "Regal"); vm.select(null) }
        // Gemächlich mit dem Finger: Zwischen den Berührungen darf gut eine Sekunde liegen.
        fun press() { val r = Rect(); all().first { it.contentDescription?.toString() in listOf(s(R.string.view_flat), s(R.string.view_upright)) }.getBoundsInScreen(r); touch(r.exactCenterX() to r.exactCenterY()); SystemClock.sleep(800) }
        val up = vm.doc.upright; repeat(3) { press() }; assertEquals(up to true, vm.doc.upright to vm.doc.flipped); shot("line_flipped")
        press(); assertEquals(!up to true, vm.doc.upright to vm.doc.flipped)
        // Eine andere Berührung dazwischen beginnt von vorn.
        press(); press(); touch(at(20f, 20f)); press(); press(); assertFalse(vm.doc.flipped)
    }

    /** Eine Vorlage im Editor zu öffnen, lässt sich zurücknehmen, samt Name des vorigen Etiketts. */
    @Test fun templateCanBeUndone() {
        val empty = vm.doc; assertTrue(empty.elements.isEmpty()); val steps = vm.canUndo
        tap(R.string.open_gallery); SystemClock.sleep(3000)
        val t = vm.templates.getValue(vm.templateSize); tap(R.string.close)
        main { vm.openTemplate(t[0]) }; val first = vm.doc; assertTrue(first.elements.isNotEmpty()); assertTrue(vm.canUndo)
        tap(R.string.undo); assertEquals(empty, vm.doc); assertEquals(steps, vm.canUndo); assertTrue(vm.selection.isEmpty())
        tap(R.string.redo); assertEquals(first, vm.doc)
        // Ein gespeichertes Etikett behält dabei seinen Namen und gilt weiter als gespeichert.
        main { vm.saveAs("Undo-Test") }
        try {
            main { vm.openTemplate(t[1]) }; assertNull(vm.name); val second = vm.doc
            main { vm.undo() }; assertEquals(first, vm.doc); assertEquals("Undo-Test", vm.name); assertFalse(vm.dirty)
            main { vm.redo() }; assertEquals(second, vm.doc); assertNull(vm.name)
            // Schritte davor bleiben erreichbar; von der Startseite aus beginnt ein neuer Verlauf.
            main { vm.undo(); vm.undo() }; assertEquals(empty, vm.doc)
            main { vm.goHome(); vm.openTemplate(t[0]) }; assertFalse(vm.canUndo)
            // Gedruckt wird nur das offene Etikett: Gleiche Zähler im vorigen bleiben stehen.
            val number = Template(t[0].name, t[0].category, t[0].doc.copy(elements = listOf(t[0].doc.elements.first { it.kind == Kind.TEXT }.copy(text = "{counter:001}"))))
            main { vm.openTemplate(number) }; val before = vm.doc; assertTrue(vm.hasCounter)
            main { vm.openTemplate(number); vm.countPrint() }; assertNotEquals(before.elements[0].text, vm.doc.elements[0].text)
            main { vm.undo() }; assertEquals(before, vm.doc)
        } finally { main { vm.library.saved.filter { it.name == "Undo-Test" }.forEach { vm.library.delete(it) } } }
    }

    @Test fun typingWithTab() {
        main { vm.add(Kind.TABLE); vm.editTable { Table.of(2, 2, 24f) } }
        touch(cell(0, 0)); touch(cell(0, 0)); SystemClock.sleep(300); touch(cell(0, 0)); touch(cell(0, 0))
        main { vm.editText(e.id) }; SystemClock.sleep(1800)
        fun type(k: Int) = key(k)
        type(KeyEvent.KEYCODE_A); key(KeyEvent.KEYCODE_ENTER); type(KeyEvent.KEYCODE_B); assertEquals("a\nb", g.at(0, 0).text.lowercase())
        key(KeyEvent.KEYCODE_TAB); assertEquals(CellRange(0, 1), vm.cells); type(KeyEvent.KEYCODE_C); key(KeyEvent.KEYCODE_TAB); type(KeyEvent.KEYCODE_D)
        key(KeyEvent.KEYCODE_TAB, true); assertEquals(CellRange(0, 1), vm.cells); key(KeyEvent.KEYCODE_TAB); key(KeyEvent.KEYCODE_TAB); type(KeyEvent.KEYCODE_E); shot("table_type")
        // Hinter der letzten Zelle entsteht eine Zeile.
        assertEquals(2, g.rows.size); key(KeyEvent.KEYCODE_TAB); assertEquals(3, g.rows.size); assertEquals(CellRange(2, 0), vm.cells); type(KeyEvent.KEYCODE_F)
        assertEquals(listOf("a\nb", "c", "d", "e", "f", ""), g.cells.map { it.text.lowercase() })
    }

    @Test fun drawnSavedAndPrinted() {
        main {
            vm.add(Kind.TABLE); vm.editTable { t -> t.merge(CellRange(0, 0, 0, 2)).let { m -> m.copy(cells = m.cells.map { c ->
                when { c.row == 0 -> c.copy(text = "Lager 3", bold = true, size = 40f); c.col == 0 -> c.copy(text = "links\noben", align = HAlign.LEFT, valign = VAlign.TOP, size = 18f)
                    c.col == 1 -> c.copy(text = vm.newField(Fields.Type.COUNTER)); else -> c.copy(text = "unten", align = HAlign.RIGHT, valign = VAlign.BOTTOM, size = 18f) } }) } }
        }
        shot("table_text"); assertTrue(vm.hasCounter); val d = vm.doc
        assertEquals(d, docFromJson(d.toJson()))
        // Links oben und rechts unten sitzt die Schrift wirklich dort.
        fun ink(doc: Doc, c: Cell): Rect { val p = vm.renderer.render(doc); val x = doc.elements.last(); val b = x.cellBox(x.grid!!, c); val r = Rect()
            for (py in (b.y + 3).toInt() until (b.b - 3).toInt()) for (px in (b.x + 3).toInt() until (b.r - 3).toInt()) if (p.getPixel((x.x + px).toInt(), (x.y + py).toInt()) == android.graphics.Color.BLACK) r.union(px, py, px + 1, py + 1)
            return r.apply { offset(-b.x.toInt(), -b.y.toInt()) } }
        val lo = ink(d, g.at(1, 0)); val ro = ink(d, g.at(2, 2)); val box = e.cellBox(g, g.at(2, 2))
        assertTrue("$lo", lo.left <= 8 && lo.top <= 8); assertTrue("$ro $box", ro.right >= box.w - 9 && ro.bottom >= box.h - 9)
        // Zähler in Zellen laufen beim Drucken weiter.
        main { vm.countPrint() }; assertTrue(g.at(1, 1).text, "002" in g.at(1, 1).text)
        // Andere Größe, gedreht, NiimBlue und Vektordatei.
        main { vm.setLabel(Paper(40, 12), 8, true) }; assertTrue(e.h <= vm.doc.h && e.w <= vm.doc.w); shot("table_small"); main { vm.undo(); vm.rotate() }; shot("table_turned")
        val p = cell(0, 0).let { _ -> e }; touch(at(p.frame.cx, p.frame.cy)); assertEquals(CellRange(1, 1), vm.cells)
        assertTrue(Drawing.svg(vm.renderer, vm.doc).contains("<path")); assertTrue(NiimBlue(vm.renderer, vm.fonts).write(listOf(Exchange.Label("t", false, vm.doc))).toString().contains("Image"))
    }
}
