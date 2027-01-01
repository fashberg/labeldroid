package de.ashberg.labeldroid

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.edit
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Bedient den Firmware-Dialog mit einem vorgetäuschten Drucker. Geflasht wird nichts, es besteht keine Verbindung. */
class FirmwareDialogTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext

    private fun find(n: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        n ?: return null
        n.refresh() // Android liefert sonst teils veraltete Texte aus dem Zwischenspeicher.
        if (n.text?.contains(text) == true) return n
        for (i in 0 until n.childCount) find(n.getChild(i), text)?.let { return it }
        return null
    }

    private fun await(text: String): AccessibilityNodeInfo {
        val end = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < end) {
            find(ins.uiAutomation.rootInActiveWindow, text)?.let { return it }
            SystemClock.sleep(100)
        }
        shot("missing")
        fun texts(n: AccessibilityNodeInfo?): List<String> = if (n == null) emptyList() else
            listOfNotNull(n.text?.toString()) + (0 until n.childCount).flatMap { texts(n.getChild(it)) }
        throw AssertionError("nicht gefunden: $text in ${texts(ins.uiAutomation.rootInActiveWindow)}")
    }

    private fun scrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        n ?: return null
        if (n.isScrollable) return n
        for (i in 0 until n.childCount) scrollable(n.getChild(i))?.let { return it }
        return null
    }

    /** Verdecktes steht nicht im Baum, deshalb bei Bedarf weiterblättern. */
    private fun reach(text: String): AccessibilityNodeInfo {
        repeat(10) {
            SystemClock.sleep(400)
            val root = ins.uiAutomation.rootInActiveWindow
            find(root, text)?.let { return it }
            scrollable(root)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }
        return await(text)
    }

    private fun click(text: String) {
        var n: AccessibilityNodeInfo? = reach(text)
        while (n != null && !n.isClickable) n = n.parent
        n!!.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        assertTrue(text, n.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun shot(name: String) {
        SystemClock.sleep(500)
        File(ctx.filesDir, "$name.png").outputStream().use { ins.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun checksFileBeforeFlashing() {
        val prefs = ctx.getSharedPreferences("labeldroid", 0)
        val before = prefs.getString("addr", null) to prefs.getString("name", null)
        val printers = prefs.getString("printers", null)
        prefs.edit(commit = true) { putString("addr", "00:11:22:33:44:66"); putString("name", "D110_M-TEST") }
        val file = File(ctx.cacheDir, "fw.bin")
        val a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            lateinit var vm: EditorViewModel
            ins.runOnMainSync { vm = ViewModelProvider(a)[EditorViewModel::class.java] }
            // Beide Wege führen zu den Druckereinstellungen; hier über das allgemeine Menü.
            click(ctx.getString(R.string.settings)); click(ctx.getString(R.string.printer_settings))
            // Ton, Abschaltzeit und Firmware stehen dort im eingeklappten Untermenü.
            reach(ctx.getString(R.string.forget)); click(ctx.getString(R.string.settings))
            reach(ctx.getString(R.string.device_connect))
            val fake = Printer.Info(status = true, niimbot = Niimbot.Details(2304, Niimbot.Model("D110", 203, 2), Niimbot.Task.D110, 0, null, 100),
                settings = Niimbot.Settings(true, false, 4))
            vm.printer.info.value = fake; vm.printer.state.value = Printer.State.CONNECTED
            reach(ctx.getString(R.string.shutdown_4)); shot("device")
            vm.printer.info.value = fake.copy(settings = Niimbot.Settings(null, null, 1))
            reach(ctx.getString(R.string.shutdown_1)); assertNull(find(ins.uiAutomation.rootInActiveWindow, ctx.getString(R.string.sound_power)))
            vm.printer.info.value = fake.copy(settings = Niimbot.Settings()); reach(ctx.getString(R.string.device_none))
            vm.printer.info.value = Printer.Info(); vm.printer.state.value = Printer.State.DISCONNECTED
            click(ctx.getString(R.string.fw_open))
            await(ctx.getString(R.string.fw_connect))
            vm.printer.info.value = Printer.Info(battery = 100, status = true, niimbot = Niimbot.Details(2320,
                Niimbot.Model("D110_M", 203, 3), Niimbot.Task.D110M_V4, 96, null, 100, Firmware.Version(4, 23), Firmware.Version(4, 1)))
            await(ctx.getString(R.string.fw_same, "4.23", 4))
            fun pick(data: ByteArray) { file.writeBytes(data); ins.runOnMainSync { vm.pickFirmware(Uri.fromFile(file)) } }
            pick(ByteArray(1000)); await(ctx.getString(R.string.fw_unknown_file)); shot("fw_bad")
            pick(headed(523)); await(ctx.getString(R.string.fw_wrong_major, "5.23", "4.23"))
            pick(headed(423)); reach(ctx.getString(R.string.fw_ok, "D110_M", "4.23"))
            assertNull(find(ins.uiAutomation.rootInActiveWindow, ctx.getString(R.string.fw_differs, "4.23")))
            shot("fw_ok")
            click(ctx.getString(R.string.fw_flash, "4.23")); await(ctx.getString(R.string.fw_confirm, "D110_M", "4.23", "4.23")); shot("fw_confirm")
            click(ctx.getString(R.string.cancel))
            vm.printer.info.value = Printer.Info(battery = 100, status = true, niimbot = Niimbot.Details(2304,
                Niimbot.Model("D110", 203, 2), Niimbot.Task.D110, 0, null, 100, Firmware.Version(13, 15), Firmware.Version(13, 1)))
            await(ctx.getString(R.string.fw_chip, "13.15", "13.14")); shot("fw_chip")
            vm.printer.info.value = Printer.Info(battery = 100, status = true, niimbot = Niimbot.Details(2320,
                Niimbot.Model("D110_M", 203, 3), Niimbot.Task.D110M_V4, 96, null, 100, Firmware.Version(4, 23), Firmware.Version(4, 1)))
            await(ctx.getString(R.string.fw_same, "4.23", 4))
            pick(headed(423)); click(ctx.getString(R.string.fw_flash, "4.23"))
            // Ohne echte Verbindung muss es eine Meldung geben.
            click(ctx.getString(R.string.fw_go))
            await(ctx.getString(R.string.fw_connect))
            assertFalse(vm.flashing)
        } finally {
            file.delete()
            ins.runOnMainSync { a.finish() }
            prefs.edit(commit = true) { putString("addr", before.first); putString("name", before.second); putString("printers", printers) }
        }
    }

    private fun headed(version: Int): ByteArray {
        val body = ByteArray(300) { it.toByte() }
        fun le(v: Long, n: Int) = ByteArray(n) { (v shr 8 * it).toByte() }
        val h = byteArrayOf(0x18, 0, 0, 0) + le(300, 4) + le(Firmware.crc(body), 4) + ByteArray(8) + le(version.toLong(), 2) + le(2320, 2)
        return h + le(Firmware.crc(h), 4) + body
    }
}
