package de.ashberg.labeldroid

import android.app.Application
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Mehrere Drucker: Jeder behält Etikettenformat und Feinabstimmung. */
@RunWith(AndroidJUnit4::class)
class PrintersTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as Application
    private val prefs = app.getSharedPreferences("labeldroid", 0)
    private val a = Found("00:11:22:33:44:01", "D30", 0)
    private val b = Found("00:11:22:33:44:02", "D110-TEST", 0)
    private val c = Found("00:11:22:33:44:03", "D30", 0)

    private fun main(f: () -> Unit) = ins.runOnMainSync(f)
    private fun model(): EditorViewModel { lateinit var vm: EditorViewModel; main { vm = EditorViewModel(app) }; return vm }

    /** Suche auf beiden Wegen: startet, endet sauber und lässt sich wiederholen. Ohne Bluetooth im Emulator meldet sie das. */
    @Test fun searchStartsAndStops() {
        val p = Printer(app)
        repeat(2) {
            val end = runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(1500) { p.scan().collect {} } } }.exceptionOrNull()
            android.util.Log.i("ScanTest", "enabled ${p.enabled}, end $end")
            assertTrue("$end", if (p.enabled) end == null else end is java.io.IOException)
        }
    }

    @Test fun eachPrinterKeepsItsPaper() {
        val before = prefs.all.toMap()
        try {
            // Stand vor 1.12: ein Drucker, Rolle ohne Zuordnung.
            prefs.edit(commit = true) { clear(); putString("addr", a.address); putString("name", a.name); putInt("rollL", 50); putInt("rollT", 14); putInt("feed", 9) }
            var vm = model()
            assertEquals(listOf(a.address), vm.printers.map { it.address })
            assertEquals(50 to 14, vm.roll); assertEquals(9, vm.feed)

            main { vm.setPrintOptions(x = 3); vm.chooseDensity(7); vm.choose(b) }
            assertNull(vm.density)
            assertNull(vm.roll); assertEquals(5, vm.feed); assertEquals(0, vm.offsetX)
            main { vm.chooseRoll(Paper(40, 12)); vm.choose(c) }
            main { vm.chooseRoll(Paper(60, 12, endless = true)); vm.choose(a) }
            assertEquals(50 to 14, vm.roll); assertEquals(false, vm.rollEndless); assertEquals(3, vm.offsetX); assertEquals(9, vm.feed)
            assertEquals("D30 (44:01)", vm.printerName(a)); assertEquals("D110-TEST", vm.printerName(b))

            main { vm.renamePrinter(a, "  Küche ") }
            assertEquals("Küche", vm.printerName(a)); assertEquals("D30", vm.device?.name)

            // Neustart der App.
            main { vm.disconnect() }
            vm = model()
            assertEquals(7, vm.density); assertEquals(a.address, vm.device?.address); assertEquals(3, vm.printers.size); assertEquals(50 to 14, vm.roll)
            assertEquals(40 to 12, vm.paperOf(b)?.let { it.lengthMm to it.tapeMm }); assertEquals(true, vm.paperOf(c)?.endless)

            assertEquals("Küche", vm.printerName(a))
            main { vm.renamePrinter(a, " ") }
            assertEquals("D30 (44:01)", vm.printerName(a)); assertFalse(vm.renamed(a))
            main { vm.renamePrinter(a, "Büro") }

            // Klassisches Bluetooth bleibt gemerkt, bis der Drucker über Bluetooth LE auftaucht.
            val p1 = Found("00:11:22:33:44:09", "P1-TEST", 0, classic = true)
            main { vm.choose(p1, connect = false) }
            assertEquals(true, model().device?.classic); assertEquals(true, model().printers.single { it.address == p1.address }.classic)
            main { vm.choose(p1.copy(classic = false), connect = false) }
            assertEquals(false, model().device?.classic); assertEquals(4, vm.printers.size)
            main { vm.forgetPrinter(); vm.choose(a, connect = false) }

            // Vergessen betrifft nur den einen.
            main { vm.forgetPrinter() }
            assertFalse(vm.renamed(a)); assertTrue(prefs.all.keys.none { it == "alias@${a.address}" })
            assertEquals(2, vm.printers.size); assertNull(vm.paperOf(a)); assertEquals(vm.paperOf(vm.device), vm.rollPaper)
            main { vm.disconnect() }
        } finally {
            prefs.edit(commit = true) {
                clear()
                for ((k, v) in before) when (v) {
                    is String -> putString(k, v); is Int -> putInt(k, v); is Boolean -> putBoolean(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v)
                }
            }
        }
    }
}
