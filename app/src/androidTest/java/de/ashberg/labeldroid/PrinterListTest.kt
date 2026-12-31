package de.ashberg.labeldroid

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.MutableState
import androidx.core.content.edit
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Druckersuche mit vorgetäuschten Druckern; die Verbindung wird nur gemeldet, nicht hergestellt. */
class PrinterListTest {
    private val ins = InstrumentationRegistry.getInstrumentation()

    private fun texts(n: AccessibilityNodeInfo?): List<String> = if (n == null) emptyList() else
        listOfNotNull(n.text?.toString()) + (0 until n.childCount).flatMap { texts(n.getChild(it)) }

    private val known = Found("00:11:22:33:44:01", "D30", -50)
    private val new = Found("00:11:22:33:44:02", "D110-TEST", -60)

    private fun shot(name: String) = ins.uiAutomation.takeScreenshot()?.let { b ->
        File(ins.targetContext.filesDir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Ohne Zwischenspeicher, sonst zeigt der Baum nach einem Klick noch den alten Stand. */
    private fun root() = ins.uiAutomation.run { clearCache(); rootInActiveWindow }
    private fun seen() = texts(root())

    private fun await(what: String, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8000
        while (!ok()) {
            if (SystemClock.uptimeMillis() > end) { shot("missing"); throw AssertionError("$what: ${seen()}") }
            SystemClock.sleep(100)
        }
    }

    private fun click(text: String) {
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? = if (n == null || n.text?.toString() == text) n else
            (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it)) }
        await(text) { find(root()) != null }
        var n = find(root())
        while (n != null && !n.isClickable) n = n.parent
        assertTrue(text, n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    /** Ein Drucker ist gespeichert, aber nicht gewählt: Die App versucht dann beim Start keine Verbindung. */
    private fun run(test: (MainActivity, EditorViewModel) -> Unit) {
        val ctx = ins.targetContext
        val prefs = ctx.getSharedPreferences("labeldroid", 0)
        val before = prefs.all.toMap()
        prefs.edit(commit = true) { clear(); putString("printers", "${known.address}\t${known.name}") }
        val a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            lateinit var vm: EditorViewModel
            ins.runOnMainSync { vm = ViewModelProvider(a)[EditorViewModel::class.java] }
            test(a, vm)
        } finally {
            ins.runOnMainSync { a.finish() }
            prefs.edit(commit = true) {
                clear()
                for ((k, v) in before) when (v) {
                    is String -> putString(k, v); is Int -> putInt(k, v); is Boolean -> putBoolean(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v)
                }
            }
        }
    }

    @Test fun knownConnectsAndNewIsAdded() = run { a, vm ->
        ins.runOnMainSync { a.setContent { MaterialTheme { Surface { Column { PrinterList(vm, listOf(known, new), withBluetooth = {}) } } } } }
        val want = listOf("D30", "${known.address} · -50 dBm", "Connect", "D110-TEST", "New", "${new.address} · -60 dBm", "Add")
        await("$want") { seen() == want }
    }

    @Test fun chipSizeCanBeOverriddenAndRestored() = run { a, vm ->
        val nelko = Nelko.Config("4.2.14", 1, true)
        ins.runOnMainSync {
            vm.printer.info.value = Printer.Info(nelko = nelko, roll = Niimbot.Roll("011203000301121215280F0E", size = 40 to 14))
            a.setContent { MaterialTheme { Surface { Column { LoadedLabels(vm) {} } } } }
        }
        await("vom Chip") { seen().any { it.startsWith("NFC: ") && it.endsWith(" · 011203000301121215280F0E") } && "Use NFC size" !in seen() }
        assertEquals(Paper(40, 14), vm.rollPaper)
        ins.runOnMainSync { vm.chooseRoll(Paper(30, 12)) }
        await("eigene Größe") { "Use NFC size" in seen() }
        shot("printer-nfc")
        click("Use NFC size")
        await("wieder vom Chip") { "Use NFC size" !in seen() }
        assertEquals(Paper(40, 14), vm.rollPaper)
        assertEquals(null, Rolls(ins.targetContext.getSharedPreferences("labeldroid", 0))["011203000301121215280F0E"])
        ins.runOnMainSync { vm.printer.info.value = Printer.Info(nelko = nelko) }
        await("ohne Chip") { "NFC: no chip detected" in seen() }
        ins.runOnMainSync { vm.printer.info.value = Printer.Info() }
    }

    @Test fun sizeDialogOffersChipSize() = run { a, vm ->
        fun chip(r: Niimbot.Roll) = ins.runOnMainSync { vm.printer.info.value = Printer.Info(nelko = Nelko.Config("4.2.14", 1, true), roll = r) }
        var picked: Paper? = null
        val inches = Units.inches
        ins.runOnMainSync {
            Units.inches = false
            a.setContent { MaterialTheme { Surface { SizeDialog(vm, "Loaded labels", Paper(30, 12), null, {}) { p, _ -> picked = p } } } }
        }
        chip(Niimbot.Roll("chip-a", size = 40 to 14))
        await("Dialog") { "Loaded" in seen() }
        assertTrue("gleiche Größe", "NFC" !in seen())
        ins.runOnMainSync { vm.chooseRoll(Paper(30, 12)) }
        await("andere Größe") { "NFC" in seen() }
        shot("size-nfc")
        SystemClock.sleep(800) // Blatt fährt noch hoch
        click("NFC"); click("Use 40 × 14 mm")
        ins.waitForIdleSync()
        assertEquals(Paper(40, 14), picked)
        // Endlosband laut Chip, gewählt sind Etiketten.
        chip(Niimbot.Roll("chip-b", tape = 14)); ins.waitForIdleSync()
        ins.runOnMainSync { vm.chooseRoll(Paper(30, 12)) }
        await("Endlosband") { "NFC" in seen() }
        click("NFC"); await("endlos gewählt") { seen().any { it == "Use Continuous, 14 mm wide" } }
        shot("size-nfc-endless")
        ins.runOnMainSync { Units.inches = inches; vm.printer.info.value = Printer.Info() }
    }

    @Test fun addingSearchesAndReturnsHomeWhenConnected() {
        if (Build.VERSION.SDK_INT >= 31) for (p in listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))
            ins.uiAutomation.grantRuntimePermission(ins.targetContext.packageName, p)
        run { _, vm ->
            assumeTrue(Build.VERSION.SDK_INT >= 31 && vm.printer.enabled)
            click("Add printer…")
            await("Suche") { vm.scanning && "Visible printers" in seen() }
            // Treffer lassen sich ohne Drucker nur von innen einsetzen.
            ins.runOnMainSync {
                @Suppress("UNCHECKED_CAST")
                val found = EditorViewModel::class.java.getDeclaredField("found\$delegate").apply { isAccessible = true }.get(vm) as MutableState<List<Found>>
                found.value = listOf(new, known)
            }
            await("Treffer") { "New" in seen() && "Connect" in seen() }
            SystemClock.sleep(800); shot("printer-search")
            assertTrue("Adjust with a test label" !in seen())
            click("Fine-tuning"); await("Aufgeklappt") { vm.found.size == 2 && "Rotate by 180°" in seen() }
            shot("printer-tuning")
            click("Fine-tuning"); await("Zugeklappt") { "Rotate by 180°" !in seen() && "Add" in seen() }
            click("Add")
            await("Auswahl") { vm.device?.address == new.address }
            assertTrue("Visible printers" in seen())
            ins.runOnMainSync { vm.printer.state.value = Printer.State.CONNECTED }
            await("Startseite") { "New label" in seen() && "Visible printers" !in seen() }
            shot("printer-home")
            assertEquals(new.address, vm.device?.address)
            assertEquals(2, vm.printers.size)
            ins.runOnMainSync { vm.disconnect() }
        }
    }
}
