package de.ashberg.labeldroid

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Etikett aus einer Seite schneiden, aus der App und aus dem Druckdialog. */
@RunWith(AndroidJUnit4::class)
class SheetTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val ui = ins.uiAutomation
    private lateinit var a: MainActivity
    private lateinit var vm: EditorViewModel

    private fun s(id: Int, vararg args: Any) = ctx.getString(id, *args)
    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun all() = ui.clearCache().let { nodes(ui.rootInActiveWindow) }
    private fun shot(name: String) = File(ctx.filesDir, "ed_$name.png").outputStream().use { ui.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun wait(what: String, ms: Long = 20000, f: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { if (f()) return; SystemClock.sleep(150) }
        shot("sheet_missing"); throw AssertionError("$what fehlt: " + all().mapNotNull { it.text ?: it.contentDescription })
    }
    private fun tap(what: String, f: (AccessibilityNodeInfo) -> Boolean) {
        wait(what) { all().any(f) }
        var n: AccessibilityNodeInfo? = all().first(f); while (n != null && !n.isClickable) n = n.parent
        assertTrue(what, n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    /** A4: Text, gestrichelter Rahmen und darin ein liegendes Etikett mit zwei Strichcodes; dahinter eine Textseite. */
    private fun pdf() = File(ctx.cacheDir, "page.pdf").also { f ->
        val d = PdfDocument(); val ink = Paint().apply { color = Color.BLACK; textSize = 12f; isAntiAlias = true }
        d.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create()).let { p ->
            for (i in 0..6) p.canvas.drawText("Schneide dieses Etikett aus und klebe es auf die Sendung.", 40f, 60f + i * 20, ink)
            p.canvas.drawRect(40f, 260f, 555f, 620f, Paint().apply { style = Paint.Style.STROKE; color = Color.GRAY; pathEffect = DashPathEffect(floatArrayOf(5f, 3f), 0f) })
            p.canvas.save(); p.canvas.translate(55f, 605f); p.canvas.rotate(-90f)
            ink.textSize = 24f; p.canvas.drawText("RETOURE", 10f, 40f, ink); ink.textSize = 12f; p.canvas.drawText("Musterfirma, 12345 Musterstadt", 10f, 80f, ink)
            for ((t, k, y) in listOf(Triple("AB12cd34EF", BarcodeFormat.CODE_128, 140f), Triple("277661820903", BarcodeFormat.ITF, 300f))) {
                val m = MultiFormatWriter().encode(t, k, 0, 1, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
                for (i in 0 until m.width) if (m[i, 0]) p.canvas.drawRect(60 + i * 1.13f, y, 60 + (i + 1) * 1.13f, y + 100, ink)
            }
            p.canvas.restore(); d.finishPage(p)
        }
        d.startPage(PdfDocument.PageInfo.Builder(595, 842, 2).create()).let { p -> p.canvas.drawText("Seite 2", 40f, 60f, ink); d.finishPage(p) }
        f.outputStream().use { d.writeTo(it) }; d.close()
    }

    @Before fun open() {
        a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        ins.runOnMainSync { vm = ViewModelProvider(a)[EditorViewModel::class.java]; vm.chooseInches(false); vm.goHome() }
        SystemClock.sleep(800)
        if (android.os.Build.VERSION.SDK_INT >= 33) ui.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
    }
    @After fun close() { ins.runOnMainSync { vm.closeSheet(); vm.setLabel(Paper(40, 12), 8, false); vm.newDoc(); vm.goHome(); a.finish() } }

    private fun checkSheet() {
        wait("Zuschnitt") { vm.sheet?.let { !it.busy && it.result != null } == true }
        val r = vm.sheet!!.result!!; assertEquals(listOf(2, 2, 1), listOf(r.codes, r.readable, r.turn))
        val c = vm.sheet!!.crop; assertTrue("$c", c.top in 0.3f..0.33f && c.bottom in 0.72f..0.74f && c.left in 0.06f..0.09f)
    }

    @Test fun cutsALabelOutOfAPage() {
        shot("sheet_home")
        ins.runOnMainSync { vm.openSheet(Uri.fromFile(pdf())) }
        checkSheet(); SystemClock.sleep(800); shot("sheet")
        assertNotNull(all().find { it.text?.toString() == s(R.string.cut_codes, 2, 2) })
        // Seite drehen: anderer Inhalt, gleiches Etikett. Der Rahmen bleibt auf der Seite, wo er ist.
        val crop = vm.sheet!!.crop
        tap("Seite drehen") { it.text?.toString() == s(R.string.cut_turn_page) }; SystemClock.sleep(400)
        wait("gedrehte Seite") { vm.sheet!!.let { !it.busy && it.view == 2 } }; assertEquals(crop, vm.sheet!!.crop); assertTrue(vm.sheet!!.paper.upright); SystemClock.sleep(500); shot("sheet_turned")
        for (i in 0..2) { tap("Seite drehen") { it.text?.toString() == s(R.string.cut_turn_page) }; SystemClock.sleep(400); wait("Drehung") { !vm.sheet!!.busy } }
        checkSheet()
        // Etikett drehen: Querformat, der Inhalt bleibt aufrecht und lesbar.
        tap("Etikett drehen") { it.text?.toString() == s(R.string.cut_turn_label) }; SystemClock.sleep(400); checkSheet(); assertFalse(vm.sheet!!.paper.upright)
        assertTrue(vm.sheet!!.result!!.image.h <= 800); SystemClock.sleep(500); shot("sheet_wide")
        tap("Etikett drehen") { it.text?.toString() == s(R.string.cut_turn_label) }; SystemClock.sleep(400); checkSheet()
        // Eine Ecke ziehen ändert den Ausschnitt in der gedrehten Ansicht richtig herum.
        val b = android.graphics.Rect().also { r -> all().first { it.contentDescription?.toString() == s(R.string.cut_area) }.getBoundsInScreen(r) }
        val flat = vm.sheet!!.preview!!; val place = Sheet.place(b.width().toFloat(), b.height().toFloat(), 20 * ctx.resources.displayMetrics.density, flat.height.toFloat(), flat.width.toFloat())
        fun spot(fx: Float, fy: Float) = b.left + place.left + fx * place.width() to b.top + place.top + fy * place.height()
        /** Zieht Finger um ([dx], [dy]); beim zweiten Paar in Gegenrichtung. */
        fun drag(p: Pair<Float, Float>, dx: Float, dy: Float, second: Pair<Float, Float>? = null) {
            val t0 = SystemClock.uptimeMillis()
            fun send(action: Int, n: Int, k: Float) {
                val props = Array(n) { i -> android.view.MotionEvent.PointerProperties().apply { id = i; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
                val at = Array(n) { i -> android.view.MotionEvent.PointerCoords().apply { val o = if (i == 0) p else second!!; val f = if (i == 0) k else -k; this.x = o.first + dx * f; this.y = o.second + dy * f; pressure = 1f; size = 1f } }
                android.view.MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, n, props, at, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0).let { assertTrue(ui.injectInputEvent(it, true)); it.recycle() }
            }
            val n = if (second == null) 1 else 2; val two = 1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT
            send(android.view.MotionEvent.ACTION_DOWN, 1, 0f); if (n == 2) send(android.view.MotionEvent.ACTION_POINTER_DOWN or two, 2, 0f)
            for (i in 1..12) { SystemClock.sleep(12); send(android.view.MotionEvent.ACTION_MOVE, n, i / 12f) }
            if (n == 2) send(android.view.MotionEvent.ACTION_POINTER_UP or two, 2, 1f)
            send(android.view.MotionEvent.ACTION_UP, 1, 1f); SystemClock.sleep(600)
        }
        val seen = Sheet.turned(crop, 1); drag(spot(seen.centerX(), seen.top), 0f, -48f)
        // Oben in der Ansicht ist links auf der Seite.
        vm.sheet!!.crop.let { assertTrue("$crop $it", it.left < crop.left - 0.005f && abs(it.top - crop.top) < 1e-5f && abs(it.right - crop.right) < 1e-5f && abs(it.bottom - crop.bottom) < 1e-5f) }
        ins.runOnMainSync { vm.sheet!!.crop = crop }; SystemClock.sleep(500); checkSheet()
        // Aus der Mitte heraus wandert der ganze Rahmen und behält seine Größe.
        drag(spot(seen.centerX(), seen.centerY()), 40f, 0f)
        vm.sheet!!.crop.let { assertEquals(crop.width(), it.width(), 1e-4f); assertEquals(crop.height(), it.height(), 1e-4f); assertTrue("$crop $it", it.top < crop.top - 0.01f && abs(it.left - crop.left) < 0.002f) }
        ins.runOnMainSync { vm.sheet!!.crop = crop }; SystemClock.sleep(500); checkSheet()
        // Zwei Finger vergrößern die Seite, der Ausschnitt bleibt. Daneben verschiebt ein Finger die Seite.
        val mid = spot(seen.centerX(), seen.centerY()); drag(mid.first - 60 to mid.second, -160f, 0f, mid.first + 60 to mid.second)
        assertEquals(crop, vm.sheet!!.crop); assertTrue(all().any { it.contentDescription?.toString() == s(R.string.zoom_reset) }); shot("sheet_zoom")
        drag(b.right - 60f to b.bottom - 60f, -80f, 0f); assertEquals(crop, vm.sheet!!.crop)
        tap("ganze Seite") { it.contentDescription?.toString() == s(R.string.zoom_reset) }; SystemClock.sleep(400); assertTrue(all().none { it.contentDescription?.toString() == s(R.string.zoom_reset) })
        tap("Seite 2") { it.contentDescription?.toString() == s(R.string.page_x, 2) }
        wait("Seite 2") { vm.sheet?.let { it.page == 1 && !it.busy && it.result?.codes == 0 } == true }; SystemClock.sleep(500); shot("sheet_2")
        tap("Seite 1") { it.contentDescription?.toString() == s(R.string.page_x, 1) }; SystemClock.sleep(300); checkSheet()
        ins.runOnMainSync { vm.sheet!!.paper = Paper(30, 50) }; SystemClock.sleep(500)
        wait("Warnung") { vm.sheet!!.let { !it.busy && it.result!!.readable < 2 } }; SystemClock.sleep(500); shot("sheet_small")
        ins.runOnMainSync { vm.sheet!!.paper = Paper(150, 100) }; SystemClock.sleep(500); checkSheet()
        tap("Übernehmen") { it.text?.toString() == s(R.string.cut_apply) }
        wait("Etikett") { vm.sheet == null && vm.doc.elements.size == 1 }
        assertEquals(Triple(150, 100, true), vm.doc.let { Triple(it.lengthMm, it.tapeMm, it.upright) })
        // Auch im fertigen Druckbild müssen die Codes noch stimmen.
        val raster = vm.renderer.raster(vm.doc, false, 0, 0, 0, head = 800)
        val g = Gray(800, raster.size / 100); for (i in 0 until g.px.size) if (raster[i / 8].toInt() and (0x80 shr i % 8) != 0) g.px[i] = 0
        assertEquals(setOf("AB12cd34EF", "277661820903"), Cut.scan(g).map { it.text }.toSet())
        SystemClock.sleep(800); shot("sheet_done")
    }

    @Test fun worksAsAPrinter() {
        val f = pdf()
        ins.runOnMainSync {
            (a.getSystemService(Context.PRINT_SERVICE) as PrintManager).print("Retoure", object : PrintDocumentAdapter() {
                override fun onLayout(old: PrintAttributes?, new: PrintAttributes, c: CancellationSignal?, cb: LayoutResultCallback, b: Bundle?) =
                    cb.onLayoutFinished(PrintDocumentInfo.Builder("retoure.pdf").setPageCount(2).build(), true)
                override fun onWrite(p: Array<PageRange>, out: ParcelFileDescriptor, c: CancellationSignal?, cb: WriteResultCallback) {
                    ParcelFileDescriptor.AutoCloseOutputStream(out).use { o -> f.inputStream().use { it.copyTo(o) } }
                    cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                }
            }, null)
        }
        fun named(id: String) = { n: AccessibilityNodeInfo -> n.viewIdResourceName?.endsWith("/$id") == true }
        wait("Druckdialog") { all().any(named("destination_spinner")) }; SystemClock.sleep(3000)
        if (all().none { it.text?.toString() == "LabelDroid" }) {
            tap("Druckerauswahl", named("destination_spinner")); SystemClock.sleep(1500); shot("print_list")
            if (all().none { it.text?.toString() == "LabelDroid" }) { tap("Alle Drucker") { it.text?.contains("All printers") == true }; SystemClock.sleep(2500); shot("print_all") }
            tap("LabelDroid") { it.text?.toString() == "LabelDroid" }; SystemClock.sleep(2500)
        }
        shot("print_dialog")
        // Während die Seite noch ankommt, sucht die App schon danach: Eine halbe Datei darf sie nicht nehmen.
        val early = java.util.concurrent.atomic.AtomicInteger(); val stop = java.util.concurrent.atomic.AtomicBoolean()
        val watcher = Thread { while (!stop.get()) { ins.runOnMainSync { if (Inbox.file.value == null) Inbox.take(ctx)?.let { early.incrementAndGet() } }; SystemClock.sleep(1) } }.also { it.start() }
        tap("Drucken", named("print_button")); SystemClock.sleep(2500); stop.set(true); watcher.join(); assertEquals("halbe Datei", 0, early.get()); shot("print_sent")
        checkSheet(); assertTrue(vm.sheetPrinted); SystemClock.sleep(600); shot("print_sheet"); assertNull(Inbox.file.value)
    }

    @Test fun asksForARatingOnce() {
        val prefs = ctx.getSharedPreferences("labeldroid", 0); prefs.edit().remove("prints").remove("rated").commit()
        fun print(n: Int, store: String?) = ins.runOnMainSync { repeat(n) { vm.countJob(store) } }
        print(5, null); assertFalse(vm.askRating); prefs.edit().remove("prints").commit()
        print(4, Rating.PLAY); assertFalse(vm.askRating); print(1, Rating.PLAY); assertTrue(vm.askRating)
        wait("Bewertung") { all().any { it.text?.toString() == s(R.string.rate_yes) } }; SystemClock.sleep(500); shot("sheet_rating")
        ins.runOnMainSync { vm.closeRating(false) }; print(4, Rating.PLAY); assertFalse(vm.askRating); print(1, Rating.PLAY); assertTrue(vm.askRating); SystemClock.sleep(600)
        tap("nie wieder") { it.text?.toString() == s(R.string.rate_never) }; SystemClock.sleep(400); assertFalse(vm.askRating)
        print(20, Rating.PLAY); assertFalse(vm.askRating); prefs.edit().remove("prints").remove("rated").commit()
    }

    /** Der Untertitel bleibt einzeilig, auch bei großer Schrift. */
    @Test fun taglineFitsOneLine() {
        val r = android.graphics.Rect(); all().first { it.text?.toString() == s(R.string.tagline) }.getBoundsInScreen(r)
        assertTrue("$r", r.height() < 36 * ctx.resources.displayMetrics.density * ctx.resources.configuration.fontScale)
    }

    @Test fun takesSharedFiles() {
        val cr = ctx.contentResolver
        val uri = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply { put("_display_name", "labeldroid-test.pdf"); put("mime_type", "application/pdf") })!!
        try {
            cr.openOutputStream(uri)!!.use { o -> pdf().inputStream().use { it.copyTo(o) } }
            for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_VIEW)) {
                val i = Intent(action).setPackage(ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (action == Intent.ACTION_SEND) i.setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri) else i.setDataAndType(uri, "application/pdf")
                ctx.startActivity(i); checkSheet(); assertFalse(vm.sheetPrinted)
                ins.runOnMainSync { vm.closeSheet() }; SystemClock.sleep(400)
            }
            // Pfade auf eigene Dateien nimmt die App von außen nicht an.
            ins.runOnMainSync { ins.callActivityOnNewIntent(a, Intent(Intent.ACTION_VIEW, Uri.fromFile(pdf()))) }; SystemClock.sleep(1500); assertNull(vm.sheet)
        } finally { cr.delete(uri, null, null) }
    }
}
