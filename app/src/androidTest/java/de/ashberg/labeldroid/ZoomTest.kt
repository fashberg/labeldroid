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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Vergrößern mit zwei Fingern. */
@RunWith(AndroidJUnit4::class)
class ZoomTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val ui = ins.uiAutomation

    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun node(label: String) = ui.clearCache().let { nodes(ui.rootInActiveWindow).find { it.contentDescription?.toString() == label } }

    /** Führt Finger von a nach b; der zweite setzt [late] Schritte später auf. Ergibt, nach wie vielen Millisekunden das war. */
    private fun fingers(vararg paths: Pair<Pair<Float, Float>, Pair<Float, Float>>, late: Int = 0): Long {
        val t0 = SystemClock.uptimeMillis()
        fun send(action: Int, count: Int, f: Float) {
            val props = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val at = Array(count) { i -> MotionEvent.PointerCoords().apply {
                val (a, b) = paths[i]; x = a.first + (b.first - a.first) * f; y = a.second + (b.second - a.second) * f; pressure = 1f; size = 1f
            } }
            val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, count, props, at, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            assertTrue(ui.injectInputEvent(e, true)); e.recycle()
        }
        val steps = 20
        send(MotionEvent.ACTION_DOWN, 1, 0f)
        for (i in 1..late) { SystemClock.sleep(12); send(MotionEvent.ACTION_MOVE, 1, i / steps.toFloat()) }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val gap = SystemClock.uptimeMillis() - t0
        if (paths.size > 1) send(MotionEvent.ACTION_POINTER_DOWN or second, 2, late / steps.toFloat())
        for (i in late + 1..steps) { SystemClock.sleep(12); send(MotionEvent.ACTION_MOVE, paths.size, i / steps.toFloat()) }
        if (paths.size > 1) send(MotionEvent.ACTION_POINTER_UP or second, 2, 1f)
        send(MotionEvent.ACTION_UP, 1, 1f)
        SystemClock.sleep(500)
        return gap
    }

    private fun shot(name: String) = File(ctx.filesDir, "$name.png").outputStream().use { ui.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** Ein leeres Etikett bietet die Vorlagen an, eins mit Inhalt nicht. */
    @Test fun emptyLabelOffersTemplates() {
        val a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        fun text(id: Int) = nodes(ui.rootInActiveWindow).find { it.text?.toString() == ctx.getString(id) }
        try {
            lateinit var vm: EditorViewModel
            ins.runOnMainSync { vm = ViewModelProvider(a)[EditorViewModel::class.java]; vm.newDoc(); vm.add(Kind.TEXT); vm.select(null) }
            SystemClock.sleep(1200)
            assertNull(text(R.string.open_gallery))
            ins.runOnMainSync { vm.newDoc() }; SystemClock.sleep(800)
            shot("empty")
            var n = text(R.string.open_gallery); while (n != null && !n.isClickable) n = n.parent
            assertTrue(n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)); SystemClock.sleep(2000)
            shot("gallery")
            assertNotNull(text(R.string.cat_personal))
        } finally {
            ins.runOnMainSync { a.finish() }
        }
    }

    @Test fun pinchZoomsWithoutMovingAnything() {
        val a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        lateinit var vm: EditorViewModel
        ins.runOnMainSync {
            vm = ViewModelProvider(a)[EditorViewModel::class.java]
            // Frisch installiert zeigt die App auf Englisch (USA) Zoll.
            vm.chooseInches(false)
            vm.newDoc(); vm.add(Kind.TEXT); vm.screen = EditorViewModel.Screen.EDITOR
        }
        SystemClock.sleep(1200)
        try {
            val label = ctx.getString(R.string.label_desc, vm.doc.lengthMm, vm.doc.tapeMm)
            val reset = ctx.getString(R.string.zoom_reset)
            val b = Rect().also { node(label)!!.getBoundsInScreen(it) }
            val cx = b.exactCenterX(); val cy = b.exactCenterY()
            val before = vm.doc
            assertNull(node(reset))
            // Der erste Finger liegt auf dem Text und zieht schon, bevor der zweite kommt.
            // Kommt er im trägen Emulator erst nach 400 ms, ist es zu Recht ein Verschieben: dann noch einmal.
            fun pinch() = fingers((cx - 20 to cy) to (cx - 260 to cy), (cx + 60 to cy) to (cx + 300 to cy), late = 6)
            var gap = pinch()
            for (i in 1..5) if (gap > 330) { ins.runOnMainSync { if (vm.doc != before) vm.undo() }; SystemClock.sleep(500); if (node(reset) != null) break; gap = pinch() }
            assertNotNull("$gap ms", node(reset)); assertEquals("$gap ms", before, vm.doc)
            shot("zoom")
            // Vergrößert bewegt derselbe Weg weniger.
            val x = vm.doc.elements[0].x
            val now = Rect().also { node(label)!!.getBoundsInScreen(it) }
            ins.runOnMainSync { if (vm.snapping) vm.toggleSnapping(); vm.select(null) }
            // Freie Fläche verschiebt nur den Ausschnitt.
            fingers((now.left + 30f to now.top + 30f) to (now.left + 230f to now.top + 60f))
            assertEquals(before, vm.doc)
            shot("zoompan")
            ins.runOnMainSync { vm.select(vm.doc.elements[0].id) }
            var button = node(reset); while (button != null && !button.isClickable) button = button.parent
            button!!.performAction(AccessibilityNodeInfo.ACTION_CLICK); SystemClock.sleep(500)
            assertNull(node(reset)); assertEquals(x, vm.doc.elements[0].x, 0f)
            // Ein Finger verschiebt weiterhin.
            fingers((cx - 40 to cy - 5) to (cx - 200 to cy - 5))
            assertTrue(vm.doc.elements[0].x < x - 10)
        } finally {
            ins.runOnMainSync { if (!vm.snapping) vm.toggleSnapping(); a.finish() }
        }
    }
}
