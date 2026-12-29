package de.ashberg.labeldroid

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Bilder für Google Play in der eingestellten Sprache der App: Etiketten und Screenshots nach files/promo. Läuft nur auf Wunsch
 * über `tools/screenshots.sh`; `tools/promo.py` setzt daraus die Grafik zusammen.
 */
class PromoTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val ui = ins.uiAutomation
    private val dir = File(ctx.filesDir, "promo")
    private lateinit var a: MainActivity
    private lateinit var vm: EditorViewModel

    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun main(f: () -> Unit) { ins.runOnMainSync(f); SystemClock.sleep(500) }
    private fun save(b: Bitmap, name: String) = File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun shot(name: String) { SystemClock.sleep(900); save(ui.takeScreenshot(), name) }
    private fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(c)).use { it.readBytes() }
    private fun tap(label: Int) {
        for (i in 0 until 40) {
            var n = ui.clearCache().let { nodes(ui.rootInActiveWindow) }.find { it.text?.toString() == a.getString(label) || it.contentDescription?.toString() == a.getString(label) }
            while (n != null && !n.isClickable) n = n.parent
            if (n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { SystemClock.sleep(500); return }
            SystemClock.sleep(150)
        }
        throw AssertionError("${a.getString(label)} fehlt")
    }
    private fun demo(args: String) = shell("am broadcast -a com.android.systemui.demo -e command $args")

    /** A4-Seite mit einem Versandlabel und angedeutetem Text, damit nichts zu übersetzen ist. */
    private fun page(label: Bitmap) = File(ctx.cacheDir, "promo.pdf").also { f ->
        val d = PdfDocument(); val p = d.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        p.canvas.drawBitmap(label, null, RectF(155f, 40f, 440f, 40f + 285f * label.height / label.width), Paint(Paint.FILTER_BITMAP_FLAG))
        val gray = Paint().apply { color = Color.rgb(190, 190, 190) }
        for (i in 0..9) p.canvas.drawRect(60f, 560f + i * 22, if (i % 4 == 3) 330f else 535f, 567f + i * 22, gray)
        d.finishPage(p); f.outputStream().use { d.writeTo(it) }; d.close()
    }

    @Test fun pictures() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("promo") == "yes")
        dir.deleteRecursively(); dir.mkdirs()
        a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        main { vm = ViewModelProvider(a)[EditorViewModel::class.java]; vm.chooseInches(false) }
        val lang = a.getString(R.string.lang); val r = vm.renderer
        fun List<Template>.with(text: String) = first { t -> t.doc.elements.any { text in it.text } }.doc
        val strips = Templates.build(r, lang, 40, 12); val large = Templates.build(r, lang, 50, 80)
        val round = Templates.build(r, lang, 50, 50, true)[36].doc; val ship = Templates.build(r, lang, 150, 100)[92].doc
        val jam = strips.with("🍓"); val cable = strips.with("0815"); val jar = large[68].doc; val stock = large[103].doc
        for ((n, d) in mapOf("jam" to jam, "cable" to cable, "jar" to jar, "stock" to stock, "round" to round, "ship" to ship)) save(r.render(d), "label_$n")

        shell("settings put global sysui_demo_allowed 1"); demo("enter"); demo("clock -e hhmm 1000"); demo("notifications -e visible false")
        demo("battery -e level 100 -e plugged false"); demo("network -e wifi show -e level 4 -e fully true"); demo("network -e mobile hide")
        fun open(d: Doc, pick: (Element) -> Boolean) = main {
            vm.setLabel(d.paper, 8, false); vm.openTemplate(Template("", 0, d.copy(elements = d.elements.map { it.copy(placeholder = false) }))); vm.screen = EditorViewModel.Screen.EDITOR
            vm.select(vm.doc.elements.last(pick).id)
        }
        open(jar) { it.kind == Kind.TEXT }; shot("1")
        main { vm.newDoc(); vm.setLabel(Paper(50, 50, round = true), 8, false) }; tap(R.string.open_gallery); SystemClock.sleep(3500); shot("2"); tap(R.string.close)
        main { vm.goHome(); vm.openSheet(Uri.fromFile(page(r.render(ship)))) }
        for (i in 0..100) if (vm.sheet?.let { !it.busy && it.result != null } == true) break else SystemClock.sleep(150)
        shot("3"); main { vm.closeSheet() }
        main {
            vm.setLabel(Paper(50, 80), 8, false); vm.newDoc(); vm.screen = EditorViewModel.Screen.EDITOR; vm.add(Kind.TABLE)
            val rows = listOf(listOf("Port", "VLAN", "IP"), listOf("1", "10", "192.168.10.1"), listOf("2", "20", "192.168.20.1"), listOf("3", "30", "192.168.30.1"))
            vm.edit { e -> Layout.placeText(e.withGrid(Table(listOf(0.22f, 0.26f, 0.52f), List(4) { 0.25f }, rows.flatMapIndexed { i, l -> l.mapIndexed { k, t -> Cell(i, k, text = t, size = 34f, bold = i == 0, white = i == 0, back = i == 0) } }))
                .copy(w = 520f, h = 330f), Box(28f, 35f, 520f, 330f)) }
        }
        tap(R.string.field_format); shot("4")
        shell("cmd uimode night yes"); SystemClock.sleep(1500)
        open(cable) { it.kind == Kind.TEXT }; shot("5")
        main { vm.goHome() }; shot("6")
        shell("cmd uimode night no"); demo("exit")
        assertTrue((1..6).all { File(dir, "$it.png").length() > 20000 })
    }
}
