package de.ashberg.labeldroid

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Textkasten mit Umbruch und freie Drehung. */
@RunWith(AndroidJUnit4::class)
class TextBoxTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val fonts = Fonts(ctx)
    private val renderer = Renderer(ctx, fonts)
    private val doc = Doc(40, 12)

    /** Umriss der Tinte. */
    private fun ink(vararg e: Element): Box {
        val b = renderer.render(doc.copy(elements = e.toList()))
        val on = (0 until b.width * b.height).filter { b.getPixel(it % b.width, it / b.width) == Color.BLACK }
        val x = on.map { it % b.width }; val y = on.map { it / b.width }
        return Box(x.min().toFloat(), y.min().toFloat(), (x.max() - x.min() + 1).toFloat(), (y.max() - y.min() + 1).toFloat())
    }

    private fun text(s: String, size: Float = 30f) = renderer.fitSize(Element(1, Kind.TEXT, 40f, 8f, text = s, size = size))

    @Test fun tallerBoxWraps() {
        val e = renderer.toBox(text("Patchkabel Serverraum links"), doc)
        assertEquals(1, renderer.unbox(renderer.fitSize(e)).text.lines().size)
        val tall = renderer.fitSize(e.copy(h = 80f))
        assertTrue(renderer.unbox(tall).text, renderer.unbox(tall).text.lines().size > 1)
        assertTrue("${tall.size}", tall.size > e.size)
        val i = ink(tall)
        assertTrue("$i", i.x >= tall.x - 1 && i.r <= tall.box.r + 1 && i.y >= tall.y - 1 && i.b <= tall.box.b + 1)
        // Ohne Kasten sieht es genauso aus.
        val free = ink(renderer.unbox(tall))
        assertEquals(i.x, free.x, 1.5f); assertEquals(i.y, free.y, 1.5f); assertEquals(i.w, free.w, 2f)
        // Zu lange Texte werden auf das Etikett begrenzt.
        val long = renderer.toBox(text("Ein sehr langer Text der weit über das Etikett hinausragt", 40f), doc)
        assertTrue(long.box.r <= doc.w)
    }

    @Test fun verticalAlignment() {
        val e = renderer.toBox(text("oben"), doc).copy(y = 4f, h = 88f, maxSize = 24f)
        val (top, middle, bottom) = VAlign.entries.map { ink(renderer.fitSize(e.copy(valign = it))) }
        assertEquals(4f, top.y, 1f); assertEquals(48f, middle.cy, 1f); assertEquals(92f, bottom.b, 1f)
    }

    @Test fun rotation() {
        val r = Element(1, Kind.RECT, 100f, 40f, 80f, 10f, filled = true)
        val t = Layout.rotated(r, 30f)
        val i = ink(t); val b = t.box
        assertEquals(b.x, i.x, 1.5f); assertEquals(b.y, i.y, 1.5f); assertEquals(b.w, i.w, 2f); assertEquals(b.h, i.h, 2f)
        val q = Layout.rotated(t, 90f)
        assertEquals(1, q.rot); assertEquals(0f, q.tilt, 0f); assertEquals(10f, q.w, 0f); assertEquals(r.frame.cx, q.frame.cx, 0.01f)
        assertEquals(r, Layout.rotated(q, 360f))
        assertEquals(-40f, Layout.rotated(r, 50f).tilt, 0.01f)
        // Speichern und Laden.
        val d = doc.copy(elements = listOf(t, text("a b").copy(id = 2, boxed = true, valign = VAlign.BOTTOM)))
        assertEquals(d, docFromJson(d.toJson()))
        // Der feste Punkt bleibt, wenn sich die Größe ändert.
        val p = Layout.pinFrame(t, t.copy(w = 60f, h = 30f), 0f, 0f)
        val (ax, ay) = Layout.turn(-t.w / 2, -t.h / 2, 30f); val (bx, by) = Layout.turn(-30f, -15f, 30f)
        assertEquals(t.frame.cx + ax, p.frame.cx + bx, 0.01f); assertEquals(t.frame.cy + ay, p.frame.cy + by, 0.01f)
    }

    @Test fun surviveOtherSizesAndNiimBlue() {
        val box = renderer.fitSize(renderer.toBox(text("Regal 12 Schrauben", 24f), doc).copy(font = "notosans", x = 110f, y = 8f, w = 120f, h = 80f))
        val qr = Layout.rotated(renderer.fitSize(Element(2, Kind.QR, 14f, 14f, 60f, 60f, text = "A1", maxW = 60f)), 20f)
        val line = Layout.rotated(Element(3, Kind.LINE, 240f, 45f, 60f, 4f, stroke = 4f), -30f)
        val d = doc.copy(elements = listOf(box, qr, line))
        for (l in listOf(22, 30, 60)) for (e in renderer.adapt(d, l, 12).elements)
            assertTrue("$l ${e.kind} ${e.box}", e.box.x >= -2 && e.box.r <= l * 8 + 2 && e.box.y >= -2 && e.box.b <= 98)
        val blue = NiimBlue(renderer, fonts)
        val back = blue.read(blue.write(listOf(Exchange.Label("x", false, d))), "x").labels.single().doc
        assertEquals(listOf(Kind.TEXT, Kind.QR, Kind.LINE), back.elements.map { it.kind })
        assertEquals(20f, back.elements[1].tilt, 0.1f)
        for ((a, b) in d.elements.zip(back.elements)) {
            val i = ink(a); val j = ink(b)
            assertEquals("${a.kind} $i $j", i.cx, j.cx, 3f); assertEquals("${a.kind} $i $j", i.cy, j.cy, 3f); assertEquals("${a.kind} $i $j", i.w, j.w, 5f)
        }
    }
}
