package de.ashberg.labeldroid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import kotlin.math.roundToInt
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TemplatesTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val fonts = Fonts(ctx)
    private val renderer = Renderer(ctx, fonts)
    private fun build(lang: String, l: Int, t: Int = 12) = Templates.build(renderer, lang, l, t)

    private fun check(all: List<Template>, min: Float): List<String> {
        val problems = mutableListOf<String>()
        val known = fonts.all.map { it.id } + SYMBOL_FONT
        for (t in all) {
            val id = "${t.doc.lengthMm}×${t.doc.tapeMm} ${t.name}"
            val content = t.doc.elements.filter { it.kind != Kind.RECT }
            if (content.none { it.placeholder }) problems += "$id: kein Platzhalter"
            for (e in content) {
                if (e.font !in known) problems += "$id: Schrift ${e.font}"
                if (e.x < 4 || e.y < 4 || e.box.r > t.doc.w - 4 || e.box.b > t.doc.h - 4) problems += "$id: „${e.text}“ am Rand"
                if (e.kind == Kind.TEXT && e.size < min) problems += "$id: „${e.text}“ zu klein (${e.size})"
            }
            problems += overlaps(t.doc).map { "$id: $it" }
        }
        return problems
    }

    private fun overlaps(d: Doc): List<String> {
        val c = d.elements.filter { it.kind != Kind.RECT }
        return c.flatMapIndexed { i, a -> c.drop(i + 1).filter { b ->
            minOf(a.box.r, b.box.r) - maxOf(a.x, b.x) > 1 && minOf(a.box.b, b.box.b) - maxOf(a.y, b.y) > 1
        }.map { b -> "„${a.text}“/„${b.text}“ überlappen" } }
    }

    @Test fun templatesAreCompleteAndTidy() {
        val all = build("de", 40) + build("en", 40)
        assertEquals(284, all.size)
        assertEquals(emptySet<String>(), Templates.untranslated(renderer))
        assertEquals("", check(all, 14f).joinToString("\n"))
    }

    @Test fun templatesFitEverySize() {
        val problems = mutableListOf<String>()
        for (lang in listOf("de", "en")) for ((l, t) in listOf(22 to 12, 30 to 14, 50 to 14, 75 to 14, 30 to 8, 25 to 14, 35 to 13, 109 to 11)) {
            val list = build(lang, l, t)
            android.util.Log.i("LabelTest", "$lang $l×$t: ${list.size} Vorlagen")
            if (list.map { it.name }.toSet().size != list.size) problems += "$lang $l×$t: doppelte Namen"
            if (list.size < (if (l == 22 || t == 8) 60 else 95)) problems += "$lang $l×$t: nur ${list.size} Vorlagen"
            problems += check(list, Templates.MIN_SIZE)
        }
        assertEquals("", problems.joinToString("\n"))
    }

    /** Etiketten für 48-mm-Köpfe. */
    @Test fun templatesFitWideSizes() {
        val problems = mutableListOf<String>()
        for (lang in listOf("de", "en")) for ((l, t) in listOf(30 to 50, 50 to 50, 80 to 50, 20 to 50, 30 to 40, 50 to 25, 20 to 20, 50 to 70, 100 to 80, 150 to 100)) {
            val list = build(lang, l, t)
            assertTrue(list.all { (it.doc.upright || t == 100) && it.doc.tapeMm == t })
            android.util.Log.i("LabelTest", "$lang $l×$t: ${list.size} Vorlagen")
            if (list.size < (if (t == 20 || l == 20) 90 else if (t == 100) 178 else 190)) problems += "$lang $l×$t: nur ${list.size} Vorlagen"
            if (list.map { it.name }.toSet().size != list.size) problems += "$lang $l×$t: doppelte Namen ${list.groupBy { it.name }.filter { it.value.size > 1 }.keys}"
            problems += check(list.drop(if (t == 100) 56 else 0), Templates.MIN_SIZE)
            val ship = setOf("Versandlabel", "Versandlabel mit QR", "Retourenlabel", "Versandlabel zerbrechlich", "Rosmarin", "Produkt mit QR, 3 Zeilen")
            if (lang == "de") sheet("wide_${t}x$l.png", list.filter { t < 100 || it.name in ship }.map { it.name to it.doc }, 6)
            if (lang == "de" && l >= 80 && l > 1.2 * t) assertEquals("$l×$t", 4, list.count { it.name in ship.take(4) })
        }
        assertEquals("", problems.take(40).joinToString("\n"))
    }

    /** 56 Vorlagen für 102 × 152 mm, hoch und quer. */
    @Test fun templatesFitShippingLabels() {
        val problems = mutableListOf<String>()
        for (lang in ctx.assets.list("templates")!!.map { it.removeSuffix(".txt") } + "de" + "en") for ((l, t) in listOf(152 to 102, 150 to 100)) {
            val all = build(lang, l, t)
            val own = all.take(56)
            assertEquals("$lang $l×$t", 36 to 20, own.count { it.doc.upright } to own.count { !it.doc.upright })
            assertTrue(all.drop(56).all { it.doc.upright })
            if (all.map { it.name }.toSet().size != all.size) problems += "$lang: doppelte Namen ${all.groupBy { it.name }.filter { it.value.size > 1 }.keys}"
            // Formulare und Warnhinweise sind ohne Platzhalter brauchbar.
            problems += check(own, 18f).filter { "kein Platzhalter" !in it }.map { "$lang $it" }
            // Quer gestaltet kommt dasselbe aus dem Drucker wie um 90° gedreht hochkant.
            if (t == 102 && lang == "de") own.first { !it.doc.upright }.doc.let { d ->
                val r = renderer.raster(d, false, 0, 0, 0, head = SHIP_DOTS)
                assertEquals(SHIP_DOTS / 8 * d.w, r.size)
                val seen = renderer.render(d); val ink = (0 until d.w).sumOf { x -> (0 until d.h).count { y -> Color.red(seen.getPixel(x, y)) < 128 } }
                assertEquals(ink.toFloat(), r.sumOf { Integer.bitCount(it.toInt() and 0xff) }.toFloat(), ink * 0.02f)
            }
            if (t == 102) for (up in listOf(true, false)) sheet("ship_$lang$up.png", own.filter { it.doc.upright == up }.map { it.name to it.doc }, if (up) 8 else 5, 0.45f)
            if (t == 102 && lang == "de") sheet("ship_old.png", all.drop(56).map { it.name to it.doc }, 16, 0.2f)
        }
        File(ctx.filesDir, "missing.txt").writeText(Templates.untranslated(renderer).joinToString("\n"))
        File(ctx.filesDir, "ship.txt").writeText(problems.joinToString("\n"))
        assertEquals("", problems.take(40).joinToString("\n"))
    }

    /** Schwarze Flächen am Rand werden überdruckt; auf 50 mm Breite bleibt stattdessen ringsum ein weißer Rand. */
    @Test fun blackRunsOverTheEdge() {
        fun rows(r: ByteArray) = r.toList().chunked(48).map { row -> (0 until 384).filter { row[it / 8].toInt() and (0x80 shr it % 8) != 0 } }
        fun dark(d: Int) = Templates.build(renderer, "de", d, d, true).single { it.name == "Ich liebe dich" }.doc
        val small = rows(renderer.raster(dark(30), false, 0, 0, 0, head = WIDE_DOTS))
        // 30 mm in der Mitte des Kopfes und 2 mm darüber hinaus, auch in den Ecken des Trägers.
        for (y in listOf(0, 120, 239)) assertEquals("$y", 56 to 327, small[y].first() to small[y].last())
        val seen = renderer.render(dark(30)); assertEquals(Color.WHITE, seen.getPixel(2, 2)); assertEquals(Color.BLACK, seen.getPixel(120, 2))
        val big = rows(renderer.raster(dark(50), false, 0, 0, 0, head = WIDE_DOTS))
        assertTrue(big[0].isEmpty() && big[8].isEmpty() && big[14].isNotEmpty()); assertEquals(4, big[200].first()); assertEquals(379, big[200].last())
        // M220: rechts anliegend, links 2 mm Überdruck.
        val m220 = renderer.raster(dark(30), false, 0, 0, 0, head = BROAD_DOTS, shift = null).toList().chunked(72)[120]
        assertEquals(576 - 256 to 575, (0 until 576).filter { m220[it / 8].toInt() and (0x80 shr it % 8) != 0 }.let { it.first() to it.last() })
        // M421: Die Mitte des Etiketts liegt bei Punkt 448 einer Zeile von 864.
        val line = renderer.raster(dark(30), false, 0, 0, 0, head = 864, shift = 16).toList().chunked(108)[120]
        assertEquals(448 - 136 to 448 + 135, (0 until 864).filter { line[it / 8].toInt() and (0x80 shr it % 8) != 0 }.let { it.first() to it.last() })
        // TSPL: Zeile so breit wie das Etikett, oben links bleibt oben links.
        val spot = Doc(150, 100, upright = true, elements = listOf(Element(1, Kind.RECT, 16f, 24f, 8f, 8f, filled = true)))
        val t = renderer.raster(spot, false, 0, 0, 0, head = 800); assertEquals(100 * 1200, t.size); assertEquals(listOf(24 * 100 + 2), t.indices.filter { t[it] != 0.toByte() }.take(1)); assertEquals(8, t.count { it == 0xff.toByte() })
        // Anderes endet am Etikett.
        val text = Doc(30, 30, upright = true, elements = listOf(Element(1, Kind.RECT, -20f, 20f, 300f, 40f, stroke = 4f)))
        assertEquals(72 to 311, rows(renderer.raster(text, false, 0, 0, 0, head = WIDE_DOTS))[21].let { it.first() to it.last() })
    }

    /** Detonger mit 300 dpi: gleiche Maße in mm, mittig, mit lesbarem Code und ganzen Linien. */
    @Test fun sharpAt300Dpi() {
        val k = Detonger.scale(300)
        for (upright in listOf(true, false)) for (turn in listOf(false, true)) {
            val d = Doc(30, 40, upright = upright, elements = listOf(Element(1, Kind.RECT, 16f, 16f, 16f, 40f, filled = true), renderer.fitSize(Element(2, Kind.QR, 60f, 40f, 120f, 120f, text = "https://example.com/12345"))))
            val head = 576
            val r = renderer.raster(d, turn, 0, 0, 0, tail = 8, head = head, scale = k)
            val rows = r.size / 72
            assertEquals((240 * k).roundToInt() + (8 * k).roundToInt(), rows)
            fun black(row: Int, col: Int) = r[row * 72 + col / 8].toInt() and (0x80 shr col % 8) != 0
            val cols = (0 until head).filter { c -> (0 until rows).any { black(it, c) } }
            val edge = (head - 320 * k) / 2
            assertTrue(cols.first() > edge - 2 && cols.last() < head - edge + 2)
            val bmp = Bitmap.createBitmap(head + 40, rows + 40, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(Color.WHITE); for (y in 0 until rows) for (x in 0 until head) if (black(y, x)) b.setPixel(x + 20, y + 20, Color.BLACK) }
            val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
            val code = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(bmp.width, bmp.height, px)))
            assertEquals("https://example.com/12345", com.google.zxing.qrcode.QRCodeReader().decode(code, mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).text)
            if (upright && !turn) {
                val x0 = edge + 16 * k; val bar = (0 until rows).filter { black(it, (x0 + 8 * k).toInt()) }
                assertEquals(16 * k, bar.first().toFloat(), 1.5f); assertEquals(40 * k, bar.size.toFloat(), 1.5f)
                java.io.File(ctx.getExternalFilesDir(null), "dpi300.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    /** Inventar: Der Code nimmt nur, was hinter der Bezeichnung steht, in jeder Sprache. */
    @Test fun inventoryCodesFollowTheNumber() {
        for (lang in ctx.assets.list("templates")!!.map { it.removeSuffix(".txt") } + "de" + "en") for ((l, t) in listOf(40 to 12, 50 to 50, 30 to 50)) for (round in listOf(false, true)) {
            if (round && l != t) continue
            val d = Templates.build(renderer, lang, l, t, round).map { it.doc }.filter { x -> x.elements.any { it.kind == Kind.QR && "example.com" in it.text } }
            assertEquals("$lang $l×$t", if (round) 4 else if (t == 12) 12 else 8, d.size)
            // Auf schmalem Band nutzt der Code die ganze Höhe, die kleine Fassung nicht.
            if (t == 12) assertEquals(listOf(87f, 87f, 58f), d.take(3).map { x -> x.elements.single { it.kind == Kind.QR }.h })
            val codes = d.map { x -> x.elements.single { it.kind == Kind.QR }.expanded().substringAfterLast('/') }
            assertEquals("$lang $l×$t", listOf("4711", "0001", "SN-12345", "A-01-03"), codes.distinct())
        }
    }

    /** 50 Vorlagen für runde Etiketten: alles liegt innerhalb der Rundung. */
    @Test fun templatesFitRoundLabels() {
        val problems = mutableListOf<String>()
        for (lang in ctx.assets.list("templates")!!.map { it.removeSuffix(".txt") } + "de" + "en") for (d in listOf(50, 40, 30, 20)) {
            val list = Templates.build(renderer, lang, d, d, true)
            android.util.Log.i("LabelTest", "$lang Ø $d: ${list.size} Vorlagen")
            if (list.size < (if (d == 20) 25 else if (d == 30) 40 else if (d == 40) 47 else 50)) problems += "$lang Ø $d: nur ${list.size}"
            if (list.map { it.name }.toSet().size != list.size) problems += "$lang Ø $d: doppelte Namen"
            for (t in list) {
                assertTrue(t.doc.round)
                val c = t.doc.elements.filter { it.kind != Kind.RECT }
                if (c.none { it.placeholder }) problems += "$lang Ø $d ${t.name}: kein Platzhalter"
                for (e in c) if (!Layout.inOval(e.box, t.doc)) problems += "$lang Ø $d ${t.name}: „${e.text}“ ragt über den Rand"
                problems += overlaps(t.doc).map { "$lang Ø $d ${t.name}: $it" }
            }
            if (lang == "de" || lang == "bg" && d == 50) sheet("round_$lang$d.png", list.map { it.name to it.doc }, 10)
        }
        assertEquals("", problems.take(40).joinToString("\n"))
    }

    private fun sheet(name: String, docs: List<Pair<String, Doc>>, cols: Int = 8, scale: Float = 1f) {
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { textSize = 13f }
        val rh = (docs.maxOf { it.second.h } * scale).toInt() + 26
        val cw = (docs.maxOf { it.second.w } * scale).toInt() + 10
        val b = Bitmap.createBitmap(cols * cw, (docs.size + cols - 1) / cols * rh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b).apply { drawColor(Color.LTGRAY) }
        docs.forEachIndexed { i, (n, d) ->
            val x = i % cols * cw + 5f; val y = i / cols * rh.toFloat()
            c.drawText(n, x, y + 14, p); c.drawBitmap(renderer.render(d), null, android.graphics.RectF(x, y + 20, x + d.w * scale, y + 20 + d.h * scale), p)
        }
        File(ctx.filesDir, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Alle Sprachen: vollständig, nichts überlappt, nichts zu klein. Fehlende Zeichen einer Schrift ersetzt Android. */
    @Test fun templatesInEveryLanguage() {
        val problems = mutableListOf<String>()
        val langs = ctx.assets.list("templates")!!.map { it.removeSuffix(".txt") }
        assertEquals(10, langs.size)
        for (lang in langs) {
            problems += Templates.untranslated(renderer, lang).map { "$lang: „$it“ fehlt" }
            val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(lang)) }
            assertEquals(lang, ctx.createConfigurationContext(conf).getString(R.string.lang))
            for ((l, t) in listOf(40 to 12, 22 to 12, 75 to 14, 30 to 50, 50 to 50)) {
                val list = build(lang, l, t)
                if (list.map { it.name }.toSet().size != list.size) problems += "$lang $l×$t: doppelte Namen ${list.groupBy { it.name }.filter { it.value.size > 1 }.keys}"
                if (list.size < (if (l == 22) 60 else 95)) problems += "$lang $l×$t: nur ${list.size} Vorlagen"
                problems += check(list, Templates.MIN_SIZE).map { "$lang $it" }
            }
        }
        File(ctx.filesDir, "languages.txt").writeText(problems.joinToString("\n"))
        for (lang in langs + "de") sheet("lang_$lang.png", build(lang, 40).map { it.name to it.doc })
        assertEquals("", problems.take(40).joinToString("\n"))
    }

    /** Wie beim Tippen im Editor: Text tauschen, neu einpassen, Lage bestimmen. */
    private fun retype(e: Element, text: String, d: Doc) = e.copy(text = text).let { n ->
        Layout.refit(e, renderer.fitInto(n, n.maxW, n.maxH, n.maxSize), d)
    }

    @Test fun editingKeepsLayout() {
        val problems = mutableListOf<String>()
        for ((l, t) in listOf(22 to 12, 30 to 14, 40 to 12, 75 to 14, 30 to 8)) for (tpl in build("de", l, t)) for (text in listOf("Al", "Maximiliane Mustermann")) {
            val id = "$l×$t ${tpl.name} „$text“"
            var d = tpl.doc
            for (e in tpl.doc.elements.filter { it.kind == Kind.TEXT && !it.isSymbol }) {
                val slot = Layout.textBox(e)
                val n = retype(e, text, d)
                d = d.copy(elements = d.elements.map { if (it.id == e.id) n else it })
                fun off(a: Float, b: Float) = kotlin.math.abs(a - b) > 0.1f
                if (when (e.align) { HAlign.LEFT -> off(n.x, slot.x); HAlign.CENTER -> off(n.box.cx, slot.cx); HAlign.RIGHT -> off(n.box.r, slot.r) })
                    problems += "$id: „${e.text}“ verrutscht"
                if (off(n.box.cy, slot.cy)) problems += "$id: „${e.text}“ andere Höhe"
                // Bei der kleinsten Schrift ist Schluss: 22 Zeichen passen nicht in ein Feld für „1“.
                if (n.size > 6.1f && (n.x < slot.x - 0.1f || n.box.r > slot.r + 0.1f)) problems += "$id: „${e.text}“ ragt heraus"
                // Zurückgetippt steht alles wieder wie vorher.
                val back = retype(n, e.text, d)
                if (off(back.x, e.x) || off(back.y, e.y) || off(back.size, e.size)) problems += "$id: „${e.text}“ kommt nicht zurück"
            }
            if (d.elements.none { it.kind == Kind.TEXT && it.size <= 6.1f }) problems += overlaps(d).map { "$id: $it" }
        }
        assertEquals("", problems.take(40).joinToString("\n"))
    }

    /** Neben einem Symbol beginnen alle Zeilen an derselben Kante. */
    @Test fun textsBesideSymbolShareEdge() {
        val d = build("de", 40).single { it.name == "Paket" }.doc
        val texts = d.elements.filter { it.kind == Kind.TEXT && !it.isSymbol }
        assertEquals(2, texts.size)
        assertTrue(texts.all { it.align == HAlign.LEFT && it.x == texts[0].x })
        val wide = build("de", 75).single { it.name == "Paket" }.doc.elements.filter { it.kind == Kind.TEXT && !it.isSymbol }
        assertTrue(wide.all { it.align == HAlign.CENTER })
    }

    @Test fun adaptKeepsContentOnLabel() {
        val problems = mutableListOf<String>()
        for (from in listOf(22, 40, 75)) for (t in build("de", from)) for (to in listOf(22, 30, 50, 75)) {
            val d = renderer.adapt(t.doc, to, 14)
            for (e in d.elements) if (e.x < -1 || e.y < -1 || e.box.r > d.w + 1 || e.box.b > d.h + 1)
                problems += "${t.name} $from→$to ${e.kind} „${e.text}“ ${e.box}"
            problems += overlaps(d).map { "${t.name} $from→$to $it" }
        }
        assertEquals("", problems.take(40).joinToString("\n"))
    }

    /** Ein QR-Code über die ganze Höhe bleibt so hoch, wenn das Etikett nur kürzer wird; der Text daneben gibt nach. */
    @Test fun adaptKeepsTallCode() {
        val base = Doc(40, 12)
        fun check(text: Element, l: Int) {
            val qr = renderer.fitSize(Element(1, Kind.QR, text = "LabelDroid", w = base.h.toFloat(), h = base.h.toFloat()))
            val doc = base.copy(elements = listOf(qr, text.copy(x = qr.w + 8, y = (base.h - text.h) / 2)))
            val d = renderer.adapt(doc, l, 12)
            val (q, t) = d.elements
            assertEquals("$l", qr.h, q.h, 0.5f); assertEquals("$l", qr.x, q.x, 0.5f)
            assertTrue("$l: Text ${t.box} neben ${q.box}", t.box.x >= q.box.r - 1 && t.box.r <= d.w + 1)
        }
        val free = renderer.fitSize(Element(2, Kind.TEXT, text = "Regal 12", size = 48f))
        val fitted = renderer.fitInto(Element(2, Kind.TEXT, text = "Regal 12"), 200f, 60f, 60f)
        for (l in listOf(30, 25)) { check(free, l); check(fitted, l) }
    }

    /** Wie oft auch die Größe wechselt und der Inhalt länger wird: Der QR-Code bleibt ganz auf der Druckfläche. */
    @Test fun codeStaysPrintable() {
        val list = listOf(22, 30, 40, 50)
        for (from in list) for (t in build("de", from).filter { t -> t.doc.elements.any { it.kind == Kind.QR } }) for (mid in list) for (to in list) {
            var d = renderer.adapt(t.doc, mid, 15)
            d = d.copy(elements = d.elements.map { if (it.kind == Kind.QR && it.refs.isEmpty()) renderer.retext(it, "https://www.ashberg.de/labeldroid", d) else it })
            d = renderer.adapt(d, to, 15)
            for (q in d.elements.filter { it.kind == Kind.QR })
                assertTrue("${t.name} $from $mid $to ${q.box}", q.y >= -0.5f && q.box.b <= d.h + 0.5f && q.x >= -0.5f && q.box.r <= d.w + 0.5f)
        }
    }

    @Test fun adaptScalesFreeText() {
        fun doc(l: Int, x: (Doc, Element) -> Float) = Doc(l).let { d ->
            val e = renderer.fitSize(Element(1, Kind.TEXT, text = "D30", size = 64f))
            d.copy(elements = listOf(e.copy(x = x(d, e), y = (d.h - e.h) / 2)))
        }
        val centered = doc(40) { d, e -> (d.w - e.w) / 2 }
        val big = renderer.adapt(centered, 50, 12).elements[0]
        assertEquals(80f, big.size, 0.5f); assertEquals(200f, big.box.cx, 1f); assertEquals(48f, big.box.cy, 1f)
        assertEquals(8f, renderer.adapt(doc(40) { _, _ -> 8f }, 50, 12).elements[0].x, 0.5f)
        val right = renderer.adapt(doc(40) { d, e -> d.w - 8 - e.w }, 30, 12)
        assertEquals(right.w - 8f, right.elements[0].box.r, 0.5f)
    }

    @Test fun recentKeepsLimitWithoutDuplicates() {
        val dir = File(ctx.cacheDir, "libtest").apply { deleteRecursively() }
        fun library() = Library(object : android.content.ContextWrapper(ctx) { override fun getFilesDir() = dir.apply { mkdirs() } })
        val max = Library.MAX_RECENT
        fun doc(i: Int) = Doc(elements = listOf(Element(1, Kind.TEXT, text = "Etikett $i")))
        try {
            var lib = library()
            repeat(max + 3) { lib.addRecent(doc(it)) }
            fun check(first: Int) {
                assertEquals(max, lib.recent.size); assertEquals(max, File(dir, "recent").list()!!.size)
                assertEquals(doc(first), lib.recent.first().doc); assertEquals(max, lib.recent.map { it.doc }.toSet().size)
            }
            check(max + 2); assertEquals(doc(3), lib.recent.last().doc)
            lib.addRecent(doc(40)); check(40)
            lib.addRecent(doc(5000), replaces = doc(40)); assertEquals(max, lib.recent.size); assertTrue(lib.recent.none { it.doc == doc(40) })
            // Nach einem Neustart dasselbe, auch wenn vor dem Einlesen schon gedruckt wird.
            val before = lib.recent.map { it.name }
            lib = library()
            val t = android.os.SystemClock.elapsedRealtime(); lib.refresh(); val read = android.os.SystemClock.elapsedRealtime() - t
            assertEquals(before, lib.recent.map { it.name })
            val u = android.os.SystemClock.elapsedRealtime(); repeat(20) { lib.addRecent(doc(6000 + it)) }; val add = (android.os.SystemClock.elapsedRealtime() - u) / 20
            android.util.Log.i("LibraryTest", "$max einlesen: $read ms, eines ablegen: $add ms")
            lib = library(); lib.addRecent(doc(7000)); check(7000)
            lib.delete(lib.recent.first()); assertEquals(max - 1, lib.recent.size); assertEquals(max - 1, File(dir, "recent").list()!!.size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun contactSheets() {
        val cal = listOf(20 to 12, 22 to 12, 30 to 15, 40 to 12, 30 to 8, 75 to 12)
            .map { (l, t) -> "$l×$t" to Calibration.label(renderer, l, t) }
        for ((n, d) in cal) for (e in d.elements)
            assertTrue("$n $e", e.x >= 0 && e.y >= 0 && e.box.r <= d.w && e.box.b <= d.h && (e.kind != Kind.TEXT || e.size >= 9))
        // Je Vorlage: unverändert und mit eingetipptem kurzem Text.
        sheet("edited.png", build("de", 40).flatMap { t ->
            listOf(t.name to t.doc, "" to t.doc.copy(elements = t.doc.elements.map { if (it.placeholder && it.kind == Kind.TEXT) retype(it, "Ida", t.doc) else it }))
        }, 6)
        sheet("cal.png", cal, 2)
        for (l in listOf(22, 30, 75)) sheet("size$l.png", build("de", l).map { it.name to it.doc }, if (l == 75) 4 else 10)
        sheet("adapted.png", build("de", 40).filterIndexed { i, _ -> i % 5 == 0 }
            .flatMap { t -> listOf(22, 40, 75).map { "${t.name} $it" to renderer.adapt(t.doc, it, 12) } }, 6)
        sheet("decor.png", listOf(22, 30, 75).flatMap { l -> Decor.FRAMES.map { (s, n) -> ctx.getString(n) to Doc(l).let { it.copy(elements = listOf(Decor.around(it, s))) } } } +
            Decor.LINES.map { (s, n) -> ctx.getString(n) to Doc(elements = listOf(renderer.fitSize(Element(1, Kind.LINE, 30f, 40f, 260f, style = s)))) })
    }
}
