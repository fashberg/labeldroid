package de.ashberg.labeldroid

import android.app.Application
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class RollTest {
    private val ins = InstrumentationRegistry.getInstrumentation()

    @Test fun remembersSizePerBarcode() {
        val app = ins.targetContext.applicationContext as Application
        val prefs = app.getSharedPreferences("labeldroid", 0)
        lateinit var vm: EditorViewModel
        ins.runOnMainSync { vm = EditorViewModel(app) }
        val before = vm.rollPaper
        fun report(r: Niimbot.Roll?) {
            vm.printer.info.value = Printer.Info(roll = r)
            ins.waitForIdleSync()
        }
        fun choose(l: Int, t: Int) = ins.runOnMainSync { vm.chooseRoll(Paper(l, t)) }
        try {
            choose(50, 14)
            report(Niimbot.Roll("test-a", 252, 77)); assertNull(vm.roll)
            choose(40, 12)
            // Der Zähler ändert sich, die Rolle nicht.
            report(Niimbot.Roll("test-a", 252, 78)); assertEquals(40 to 12, vm.roll)
            report(Niimbot.Roll("test-b", 100, 0)); assertNull(vm.roll)
            choose(30, 15)
            report(Niimbot.Roll("test-a", 252, 78)); assertEquals(40 to 12, vm.roll)
            report(Niimbot.Roll("test-b", 100, 1)); assertEquals(30 to 15, vm.roll)
            // Gemessene Größe ohne Chip.
            report(Niimbot.Roll(size = 22 to 14)); assertEquals(22 to 14, vm.roll)
            // Ohne Angaben bleibt die Auswahl von Hand.
            report(null); assertEquals(22 to 14, vm.roll)
            choose(74, 12); report(Niimbot.Roll(size = 22 to 14)); assertEquals(74 to 12, vm.roll)
        } finally {
            report(null)
            if (before != null) ins.runOnMainSync { vm.chooseRoll(before) }
            prefs.edit(commit = true) { remove("label@test-a"); remove("label@test-b"); if (before == null) remove("rollL") }
        }
    }
}
