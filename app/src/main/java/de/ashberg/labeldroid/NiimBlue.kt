package de.ashberg.labeldroid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Etiketten von und für NiimBlue (https://github.com/MultiMote/niimblue): JSON mit einer Fabric.js-Zeichenfläche in Druckpunkten.
 * Text, Rahmen, Linien, Bilder und Codes bleiben bearbeitbar. Was es auf der anderen Seite nicht gibt, wird zum Bild, auch Text in
 * Schriften, die NiimBlue nicht mitbringt. Mit Datumsfeldern bleibt er Text und bekommt eine passend verkleinerte Ersatzschrift.
 */
class NiimBlue(private val renderer: Renderer, private val fonts: Fonts) {

    // ---- Schreiben ----------------------------------------------------------------------------

    /** Ein Etikett als Objekt, mehrere als Liste; NiimBlue liest beides. */
    fun write(labels: List<Exchange.Label>): String =
        if (labels.size == 1) label(labels[0]).toString(1) else JSONArray(labels.map(::label)).toString(1)

    private fun label(l: Exchange.Label): JSONObject {
        val d = l.doc.overhead(false)
        val small = Bitmap.createScaledBitmap(renderer.render(d), max(1, d.w * THUMBNAIL / d.h), THUMBNAIL, true)
        return JSONObject()
            .put("canvas", JSONObject().put("version", FABRIC).put("objects", JSONArray(d.elements.flatMap(::parts).map(::export))))
            .put("label", JSONObject().put("printDirection", if (d.upright) "top" else "left").put("size", JSONObject().put("width", d.w).put("height", d.h))
                .apply { if (d.round) put("shape", "circle") })
            .put("thumbnailBase64", dataUrl(small, Bitmap.CompressFormat.JPEG, 70))
            .put("title", l.name)
            .put("timestamp", System.currentTimeMillis() / 1000)
    }

    /** Den schwarzen Hintergrund eines Texts gibt es dort nur als eigene Fläche. */
    private fun parts(e: Element): List<Element> {
        if (!e.back || e.kind != Kind.TEXT) return listOf(e)
        val f = e.frame
        return listOf(Element(0, Kind.RECT, f.x - BACK, f.y - BACK, f.w + 2 * BACK, f.h + 2 * BACK, tilt = e.tilt, filled = true), e.copy(back = false))
    }

    private fun common(type: String, x: Float, y: Float, w: Float, h: Float, center: Boolean = false, angle: Int = 0) = JSONObject()
        .put("type", type).put("version", FABRIC)
        .put("originX", if (center) "center" else "left").put("originY", if (center) "center" else "top")
        .put("left", x.toDouble()).put("top", y.toDouble()).put("width", w.toDouble()).put("height", h.toDouble())
        .put("angle", angle).put("scaleX", 1).put("scaleY", 1).put("strokeWidth", 0)

    /** Codes müssen auf ganzen Punkten liegen, sonst werden sie dort unscharf. Ihre Strichstärke 1 zählt Fabric zur Größe. */
    private fun code(type: String, cx: Float, cy: Float, width: Float, height: Float, rot: Int): JSONObject {
        val w = width.roundToInt().toFloat()
        val h = height.roundToInt().toFloat()
        val (dx, dy) = turn(-(w + 1) / 2, -(h + 1) / 2, rot)
        return common(type, (cx + dx).roundToInt().toFloat(), (cy + dy).roundToInt().toFloat(), w, h, angle = rot * 90).put("strokeWidth", 1)
    }

    /** Verweise gibt es dort nicht, sie werden durch den Inhalt ersetzt. */
    private fun plain(e: Element) = if (e.refs.isEmpty()) e else e.mapMarks { m -> Marks.expand(m, e.text) { Fields.unlink(it, e.refs) } }.copy(text = Fields.unlink(e.text, e.refs), refs = emptyMap())

    private fun export(raw: Element): JSONObject {
        val o = exportStraight(raw.copy(tilt = 0f))
        if (raw.tilt == 0f) return o
        // Fabric dreht um den Bezugspunkt des Objekts, der deshalb mit um die Mitte wandert.
        val f = raw.frame
        val (x, y) = Layout.turn(o.getDouble("left").toFloat() - f.cx, o.getDouble("top").toFloat() - f.cy, raw.tilt)
        return o.put("left", (f.cx + x).toDouble()).put("top", (f.cy + y).toDouble()).put("angle", o.getDouble("angle") + raw.tilt)
    }

    private fun exportStraight(raw: Element): JSONObject {
        val e = plain(raw).let { if (asPicture(it)) it else renderer.unbox(it) }
        val color = if (e.white) "white" else "black"
        return when {
            e.kind == Kind.TEXT && !e.isSymbol && e.text.isNotBlank() && !asPicture(e) -> exportText(substitute(e), color)
            e.kind == Kind.RECT && e.filled && !Decor.shaped(e.style) -> common("Rect", e.x, e.y, e.w, e.h).put("fill", color).put("stroke", JSONObject.NULL)
            e.kind == Kind.RECT && e.style.isEmpty() -> {
                val s = minOf(e.stroke, e.w / 2, e.h / 2)
                common("Rect", e.x, e.y, e.w - s, e.h - s).put("fill", "transparent").put("stroke", color).put("strokeWidth", s.toDouble())
                    .put("strokeUniform", true)
            }
            e.kind == Kind.LINE && e.style.isEmpty() -> {
                val odd = e.rot % 2 != 0
                val len = if (odd) e.h else e.w
                fun point(v: Float) = JSONObject().put("x", if (odd) 0.0 else v.toDouble()).put("y", if (odd) v.toDouble() else 0.0)
                common("Polyline", e.box.cx, e.box.cy, if (odd) 0f else len, if (odd) len else 0f, center = true)
                    .put("points", JSONArray(listOf(point(0f), point(len)))).put("fill", "transparent").put("stroke", color)
                    .put("strokeWidth", e.stroke.toDouble()).put("strokeUniform", true)
            }
            // Codes sind dort immer schwarz.
            e.kind == Kind.QR && e.code == Code2D.QR && !e.white -> {
                val text = exportFields(e.text)
                val size = max(MIN_QR, e.w.roundToInt().let { it + it % 2 }.toFloat())
                code("QRCode", e.box.cx, e.box.cy, size, size, e.rot)
                    // Fehlerkorrektur und Zeichenvorrat wie beim eigenen Druck, damit der Code gleich viele Module hat.
                    .put("text", text).put("ecl", "LMQH"[max(0, e.level)].toString()).put("qrVersion", 0).put("mode", if (Fields.find(e.text).isNotEmpty()) "Byte" else when {
                        text.all { it in '0'..'9' } -> "Numeric"
                        text.all { it in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:" } -> "Alphanumeric"
                        else -> "Byte"
                    }).put("fill", "#ffffff").put("stroke", "#000000")
            }
            e.kind == Kind.BARCODE && !e.white && !(e.caption && e.above) && (e.ean || e.bars == Code1D.CODE_128) -> {
                val odd = e.rot % 2 != 0
                val mine = renderer.eanLead(e)
                val w = (if (odd) e.h else e.w) - mine
                val h = if (odd) e.w else e.h
                val size = max(6f, minOf(18f, h / 2) - 2)
                // Bei EAN steht links außen eine Ziffer; die Striche sollen trotzdem am selben Platz bleiben.
                val lead = if (e.ean && e.caption) ceil(size * DIGIT) else 0f
                val shift = turn((mine - lead) / 2, 0f, e.rot)
                code("Barcode", e.box.cx + shift.first, e.box.cy + shift.second, w + (if (e.ean) 2 * lead else CODE_SLACK), h, e.rot)
                    .put("text", exportFields(e.text)).put("encoding", if (e.ean) "EAN13" else "CODE128").put("printText", e.caption)
                    .put("fontSize", size.roundToInt()).put("fontFamily", NOTO)
            }
            else -> {
                val b = renderer.picture(e)
                common("Image", e.x.roundToInt().toFloat(), e.y.roundToInt().toFloat(), b.width.toFloat(), b.height.toFloat())
                    .put("src", dataUrl(b, Bitmap.CompressFormat.PNG, 100)).put("cropX", 0).put("cropY", 0).put("filters", JSONArray())
            }
        }
    }

    /** Ob ein Text nur als Bild so aussieht wie hier. */
    fun asPicture(e: Element) = e.kind == Kind.TEXT && !e.isSymbol && (e.bend != 0f || e.font !in FAMILIES || Mark.entries.any { partly(e.marks(it), e) } || e.superscript.isNotEmpty() || e.subscript.isNotEmpty()) &&
        plain(e).text.let { exportFields(it) == Fields.expand(it) }

    private fun whole(e: Element, m: Mark) = Marks.covers(e.marks(m), 0, e.text.length)
    private fun partly(marks: List<Span>, e: Element) = marks.isNotEmpty() && !Marks.covers(marks, 0, e.text.length)

    /** Derselbe Text an derselben Stelle in einer Schrift, die es dort gibt; höchstens so breit und hoch wie bisher. */
    private fun substitute(e: Element): Element {
        if (e.font in FAMILIES && e.font != "sans") return e
        val odd = e.rot % 2 != 0
        val gap = renderer.metrics(e).spacing / e.size
        val n = renderer.fitInto(e.copy(font = "notosans", lineGap = if ('\n' in e.text) gap else 0f), if (odd) e.h else e.w, (if (odd) e.w else e.h) * 1.1f, e.size)
        return Layout.placeText(n, e.box)
    }

    private fun exportText(e: Element, color: String): JSONObject {
        val m = renderer.metrics(e)
        val odd = e.rot % 2 != 0
        val iw = if (odd) e.h else e.w
        val ih = if (odd) e.w else e.h
        // Etwas breiter als nötig: Fehlt dort die Schrift, soll die Ersatzschrift nicht umbrechen.
        val w = m.advance * 1.25f + 8
        val cx = -m.inkLeft + when (e.align) { HAlign.LEFT -> w / 2; HAlign.CENTER -> m.advance / 2; HAlign.RIGHT -> m.advance - w / 2 }
        val lineHeight = m.spacing / (MULT * e.size)
        val h = MULT * e.size * ((e.text.count { it == '\n' }) * lineHeight + 1)
        val cy = m.baseline - ASCENT * e.size + h / 2
        val (dx, dy) = turn(cx - iw / 2, cy - ih / 2, e.rot)
        return common("Textbox", e.box.cx + dx, e.box.cy + dy, w, h, center = true, angle = e.rot * 90)
            .put("text", exportFields(e.text)).put("fontFamily", FAMILIES.getValue(e.font)).put("fontSize", e.size.toDouble())
            .put("fontWeight", if (whole(e, Mark.BOLD)) "bold" else "normal").put("fontStyle", if (whole(e, Mark.ITALIC)) "italic" else "normal")
            .put("textAlign", e.align.name.lowercase(Locale.ROOT)).put("lineHeight", lineHeight.toDouble()).put("fill", color)
            .put("stroke", JSONObject.NULL).put("styles", JSONArray()).put("fontAutoSize", false)
            .put("underline", e.underline.isNotEmpty()).put("linethrough", e.strike.isNotEmpty())
    }

    private fun dataUrl(b: Bitmap, format: Bitmap.CompressFormat, quality: Int): String {
        val bytes = ByteArrayOutputStream().also { b.compress(format, quality, it) }.toByteArray()
        return "data:image/${if (format == Bitmap.CompressFormat.PNG) "png" else "jpeg"};base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    // ---- Lesen --------------------------------------------------------------------------------

    /** [name] gilt für Etiketten ohne Titel. */
    fun read(json: String, name: String): Exchange.Content {
        val text = json.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val list = text.startsWith("[")
        val items = if (list) JSONArray(text).let { a -> List<JSONObject?>(a.length()) { a.optJSONObject(it) } } else listOf(JSONObject(text))
        if (items.isEmpty() || items.size > MAX_LABELS) throw IOException("Anzahl")
        var lossy = false
        val labels = items.mapNotNull { o ->
            val r = runCatching { Reader(o ?: throw IOException("kein Etikett")).label(name) }
            if (!list) r.getOrThrow()
            r.getOrNull()?.also { lossy = lossy || it.second }?.first
        }
        if (labels.isEmpty()) throw IOException("kein Etikett")
        return Exchange.Content(labels, items.size - labels.size, list, lossy)
    }

    /** Übersetzt ein Etikett. [lossy] merkt sich, ob etwas nicht übernommen werden konnte. */
    private inner class Reader(private val source: JSONObject) {
        private var lossy = false
        private val out = ArrayList<Element>()
        /** Von der fremden Zeichenfläche auf unser Etikett. */
        private val base = Matrix()
        private var scale = 1f
        private var turned = false
        /** Drehung des gerade gelesenen Objekts über die Vierteldrehung hinaus. */
        private var tilt = 0f
        private lateinit var doc: Doc

        fun label(name: String): Pair<Exchange.Label, Boolean> {
            val canvas = source.getJSONObject("canvas")
            val label = source.getJSONObject("label")
            val w = label.getJSONObject("size").getDouble("width").toFloat()
            val h = label.getJSONObject("size").getDouble("height").toFloat()
            if (!(w in 1f..20_000f && h in 1f..20_000f)) throw IOException("Größe")
            // „top“ druckt den oberen Rand zuerst, bei uns ist das links. Breite Etiketten werden dagegen quer zum Band gelesen.
            val top = label.optString("printDirection") == "top"
            turned = top && w / DOTS_PER_MM <= Layout.NARROW.last + 0.5f
            val upright = top && !turned
            val length = if (top) h else w
            val head = if (top) w else h
            // Die Auflösung steht nicht in der Datei: Was für 203 dpi zu hoch ist, kann ein Etikett mit 300 dpi sein.
            scale = if (head / DOTS_PER_MM <= Layout.NARROW.last + 0.5f) 1f
                else if (!top && Layout.NARROW.any { abs(it * DPMM_300 - head) <= 3 }) DOTS_PER_MM / DPMM_300
                else if (head / DOTS_PER_MM <= Layout.TAPES.last + 0.5f) 1f
                else (Layout.TAPES.last * DOTS_PER_MM / head).also { lossy = true }
            val mm = (length * scale / DOTS_PER_MM).roundToInt()
            if (mm > Layout.LENGTHS.last) lossy = true
            doc = Doc(mm.coerceIn(Layout.LENGTHS), (head * scale / DOTS_PER_MM).roundToInt().coerceIn(Layout.TAPES), upright = upright, round = label.optString("shape") == "circle")
            if (turned) { base.postRotate(-90f); base.postTranslate(0f, w) }
            base.postScale(scale, scale)
            // Quer zum Band liegt der bedruckbare Teil mittig.
            val aside = ((if (upright) doc.w else doc.h) - head * scale).let { if (abs(it) < 1) 0f else it / 2 }
            base.postTranslate(if (upright) aside else 0f, if (upright) 0f else aside)
            if (label.optString("mirror", "none") !in setOf("none", "")) lossy = true

            val objects = canvas.getJSONArray("objects")
            if (objects.length() > MAX_OBJECTS) throw IOException("zu viele Elemente")
            for (i in 0 until objects.length()) {
                val o = objects.getJSONObject(i)
                if (o.optBoolean("visible", true)) read(o)
            }
            val done = Exchange.check(doc.copy(elements = out.mapIndexed { i, e -> e.copy(id = i + 1L) }))
            return Exchange.Label(Library.cleanName(source.optString("title")) ?: Library.cleanName(name) ?: "NiimBlue", false, done) to lossy
        }

        private fun read(o: JSONObject) {
            val g = Geometry(o)
            val angle = g.angle - if (turned) 90 else 0
            val rot = Math.floorMod((angle / 90).roundToInt(), 4)
            tilt = (angle - (angle / 90).roundToInt() * 90).let { if (abs(it) < 1f) 0f else it.coerceIn(-45f, 45f) }
            val straight = g.skew == 0f
            when (g.type) {
                "textbox", "itext", "text", "fabrictext" -> text(o, g, rot, straight)
                "qrcode" -> code(o, g, rot, straight, Kind.QR)
                "barcode" -> code(o, g, rot, straight, Kind.BARCODE)
                "rect" -> if (!straight || !rect(o, g, rot)) raster(o)
                "line", "polyline" -> if (!line(o, g)) raster(o)
                "image", "fabricimage" -> if (!straight || !image(o, g, rot)) raster(o)
                else -> raster(o)
            }
        }

        private fun center(g: Geometry) = floatArrayOf(g.cx, g.cy).also { base.mapPoints(it) }

        /** Element mit der Größe [w] × [h] vor der Drehung, dessen Mitte um [dx]/[dy] neben der des Objekts liegt. */
        private fun placed(e: Element, g: Geometry, rot: Int, w: Float, h: Float, dx: Float = 0f, dy: Float = 0f): Element {
            val c = center(g)
            val (tx, ty) = turn(dx, dy, rot).let { Layout.turn(it.first, it.second, tilt) }
            val vw = if (rot % 2 == 0) w else h
            val vh = if (rot % 2 == 0) h else w
            return e.copy(x = c[0] + tx - vw / 2, y = c[1] + ty - vh / 2, w = vw, h = vh, rot = rot, tilt = tilt)
        }

        private fun text(o: JSONObject, g: Geometry, rot: Int, straight: Boolean) {
            val t = TextShape(o, g)
            if (t.lost) lossy = true
            if (t.icon || !straight) { if (t.underline || t.strike) lossy = true; return raster(o) }
            ink(o.opt("backgroundColor"))?.let { bg ->
                out += placed(Element(0, Kind.RECT, filled = true, white = bg == Color.WHITE), g, rot, g.w * scale, g.h * scale)
            }
            val color = ink(o.opt("fill")) ?: return
            val text = t.lines.joinToString("\n")
            if (text.isBlank()) return
            val size = (t.size * g.sy * scale).coerceIn(1f, 1000f)
            val e = renderer.fitSize(Element(0, Kind.TEXT, text = text, font = t.font, size = size, bold = t.bold, italic = t.italic, align = t.align,
                white = color == Color.WHITE, lineGap = if (t.lines.size > 1) MULT * t.lineHeight else 0f,
                underline = if (t.underline) listOf(Span(0, text.length)) else emptyList(), strike = if (t.strike) listOf(Span(0, text.length)) else emptyList()))
            // Gleiche Grundlinie und gleiche Kante; die Kästen selbst sind verschieden, weil unserer nur die Tinte umfasst.
            val m = renderer.metrics(e)
            val w = t.width * g.sx * scale
            val left = when (t.align) { HAlign.LEFT -> -w / 2; HAlign.CENTER -> -m.advance / 2; HAlign.RIGHT -> w / 2 - m.advance } + m.inkLeft
            val top = -t.height * g.sy * scale / 2 + ASCENT * size - m.baseline
            out += placed(e, g, rot, e.w, e.h, left + e.w / 2, top + e.h / 2)
        }

        private fun code(o: JSONObject, g: Geometry, rot: Int, straight: Boolean, kind: Kind) {
            if (!straight) lossy = true
            var text = importFields(o.optString("text")).also { if (it.second) lossy = true }.first
            val encoding = o.optString("encoding", "EAN13").uppercase(Locale.ROOT)
            val ean = kind == Kind.BARCODE && encoding in setOf("EAN13", "UPC")
            if (encoding == "UPC" && kind == Kind.BARCODE) text = "0$text" // dieselben Striche
            if (kind == Kind.BARCODE && !ean && !encoding.startsWith("CODE128")) lossy = true
            val caption = o.optBoolean("printText", true)
            val lead = if (ean && caption) ceil(o.optDouble("fontSize", 12.0).toFloat() * DIGIT) * scale else 0f
            val w = (g.w * scale - lead).coerceAtLeast(16f)
            val h = if (kind == Kind.QR) w else (g.h * scale).coerceAtLeast(16f)
            val raw = Element(0, kind, w = w, h = h, text = text, bars = if (ean) Code1D.EAN_13 else Code1D.CODE_128, caption = caption)
            // [w] gilt für die Striche, die erste Ziffer steht daneben.
            val room = if (ean) max(w, renderer.codeWidth(raw, max(1, (w / 95).toInt())) ?: w) else w
            val e = renderer.fitSize(raw.copy(w = room, maxW = room,
                level = if (kind == Kind.QR) "MQH".indexOf(o.optString("ecl", "L")).let { if (it < 0) -1 else it + 1 } else -1))
            out += placed(e, g, rot, e.w, e.h, (lead - renderer.eanLead(e)) / 2)
        }

        private fun rect(o: JSONObject, g: Geometry, rot: Int): Boolean {
            if (o.optDouble("rx", 0.0) > 0 || o.optDouble("ry", 0.0) > 0 || dashed(o)) return false
            val fill = ink(o.opt("fill"))
            val stroke = ink(o.opt("stroke")).takeIf { g.stroke > 0 }
            val w = g.outerW * scale
            val h = g.outerH * scale
            if (fill != null) {
                val whole = stroke == fill
                out += placed(Element(0, Kind.RECT, filled = true, white = fill == Color.WHITE), g, rot, if (whole) w else g.w * scale, if (whole) h else g.h * scale)
                if (whole) return true
            }
            if (stroke != null) out += placed(Element(0, Kind.RECT, stroke = (g.stroke * scale).coerceIn(1f, 200f), white = stroke == Color.WHITE), g, rot, w, h)
            return true
        }

        private fun strokeOf(g: Geometry) = (g.stroke * scale).coerceIn(1f, 200f)

        /** Einzelne Striche in jeder Richtung. */
        private fun line(o: JSONObject, g: Geometry): Boolean {
            val color = ink(o.opt("stroke")) ?: return true
            if (dashed(o)) return false
            val p = points(o) ?: return false
            if (p.size != 4) return false
            Matrix(g.matrix).apply { postConcat(base) }.mapPoints(p)
            val dx = abs(p[2] - p[0])
            val dy = abs(p[3] - p[1])
            if (minOf(dx, dy) > 0.6f && max(dx, dy) >= 4) { // schräg
                val len = kotlin.math.hypot(dx, dy)
                val line = Element(0, Kind.LINE, (p[0] + p[2] - len) / 2, (p[1] + p[3] - strokeOf(g)) / 2, len, strokeOf(g), stroke = strokeOf(g), white = color == Color.WHITE)
                out += Layout.rotated(line, Math.toDegrees(kotlin.math.atan2(p[3] - p[1], p[2] - p[0]).toDouble()).toFloat())
                return true
            }
            if (max(dx, dy) < 4) return false
            val s = strokeOf(g)
            val cx = (p[0] + p[2]) / 2
            val cy = (p[1] + p[3]) / 2
            val e = Element(0, Kind.LINE, stroke = s, white = color == Color.WHITE)
            out += if (dx > dy) e.copy(x = cx - dx / 2, y = cy - s / 2, w = dx, h = s) else e.copy(x = cx - s / 2, y = cy - dy / 2, w = s, h = dy, rot = 1)
            return true
        }

        private fun image(o: JSONObject, g: Geometry, rot: Int): Boolean {
            val b = bitmap(o) ?: run { lossy = true; return true }
            val w = max(1f, g.w * scale)
            val h = max(1f, g.h * scale)
            if (w * h > 4_000_000 || w > 5000 || h > 5000 || o.optDouble("opacity", 1.0) < 1) return false
            // Zuschnitt und Spiegelung stecken danach im Bild.
            val cw = o.optDouble("width", b.width.toDouble()).toFloat().coerceAtLeast(1f)
            val ch = o.optDouble("height", b.height.toDouble()).toFloat().coerceAtLeast(1f)
            val k = minOf(1f, MAX_IMAGE / max(cw, ch))
            val pic = Bitmap.createBitmap(max(1, (cw * k).roundToInt()), max(1, (ch * k).roundToInt()), Bitmap.Config.ARGB_8888)
            val c = Canvas(pic)
            c.scale(pic.width / cw, pic.height / ch)
            c.translate(cw / 2, ch / 2)
            c.scale(if (g.flipX) -1f else 1f, if (g.flipY) -1f else 1f)
            drawImage(c, o, b, cw, ch)
            out += placed(store(pic), g, rot, w, h)
            return true
        }

        private fun drawImage(c: Canvas, o: JSONObject, b: Bitmap, w: Float, h: Float) {
            // Große Bilder wurden schon beim Lesen verkleinert; die Maße in der Datei gelten für das Original.
            val x = o.optDouble("cropX", 0.0).toFloat()
            val y = o.optDouble("cropY", 0.0).toFloat()
            c.save()
            c.clipRect(-w / 2, -h / 2, w / 2, h / 2)
            val full = size(o)
            c.drawBitmap(b, null, RectF(-w / 2 - x, -h / 2 - y, -w / 2 - x + full.first, -h / 2 - y + full.second), Paint(Paint.FILTER_BITMAP_FLAG)
                .apply { alpha = (o.optDouble("opacity", 1.0) * 255).roundToInt().coerceIn(0, 255) })
            c.restore()
        }

        /** Zeichnet das Objekt samt allem, was darin steckt, und übernimmt das Ergebnis als Bild. */
        private fun raster(o: JSONObject) {
            val b = Bitmap.createBitmap(doc.w, doc.h, Bitmap.Config.ARGB_8888)
            paint(Canvas(b), o, base, 0)
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            val used = px.indices.filter { Color.alpha(px[it]) > 20 }
            if (used.isEmpty()) return
            val x0 = used.minOf { it % b.width }; val x1 = used.maxOf { it % b.width }
            val y0 = used.first() / b.width; val y1 = used.last() / b.width
            out += store(Bitmap.createBitmap(b, x0, y0, x1 - x0 + 1, y1 - y0 + 1))
                .copy(x = x0.toFloat(), y = y0.toFloat(), w = (x1 - x0 + 1).toFloat(), h = (y1 - y0 + 1).toFloat())
        }

        private fun paint(c: Canvas, o: JSONObject, parent: Matrix, depth: Int) {
            if (depth > 20) { lossy = true; return }
            val g = Geometry(o)
            val m = Matrix(g.matrix).apply { postConcat(parent) }
            val w = o.optDouble("width", 0.0).toFloat()
            val h = o.optDouble("height", 0.0).toFloat()
            val path = Path()
            when (g.type) {
                "group" -> {
                    val list = o.optJSONArray("objects") ?: return
                    if (list.length() > MAX_OBJECTS) { lossy = true; return }
                    for (i in 0 until list.length()) list.optJSONObject(i)?.let { if (it.optBoolean("visible", true)) paint(c, it, m, depth + 1) }
                    return
                }
                "image", "fabricimage" -> {
                    val b = bitmap(o) ?: run { lossy = true; return }
                    c.save(); c.concat(m); drawImage(c, o, b, w, h); c.restore()
                    return
                }
                "rect" -> path.addRoundRect(-w / 2, -h / 2, w / 2, h / 2, number(o, "rx"), number(o, "ry").let { if (it > 0) it else number(o, "rx") }, Path.Direction.CW)
                "circle" -> number(o, "radius").let { r -> path.addOval(-r, -r, r, r, Path.Direction.CW) }
                "ellipse" -> path.addOval(-number(o, "rx"), -number(o, "ry"), number(o, "rx"), number(o, "ry"), Path.Direction.CW)
                "triangle" -> { path.moveTo(-w / 2, h / 2); path.lineTo(0f, -h / 2); path.lineTo(w / 2, h / 2); path.close() }
                "line", "polyline", "polygon" -> {
                    val p = points(o) ?: run { lossy = true; return }
                    path.moveTo(p[0], p[1])
                    for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
                    if (g.type == "polygon") path.close()
                }
                "path" -> if (!commands(o, path)) { lossy = true; return }
                "textbox", "itext", "text", "fabrictext" -> {
                    val t = TextShape(o, g)
                    if (t.lost) lossy = true
                    val p = renderer.textPaint(Element(0, Kind.TEXT, font = t.font, size = t.size, bold = t.bold, italic = t.italic))
                    t.lines.forEachIndexed { i, s ->
                        val free = t.width - p.measureText(s)
                        val x = -t.width / 2 + when (t.align) { HAlign.LEFT -> 0f; HAlign.CENTER -> free / 2; HAlign.RIGHT -> free }
                        val line = Path()
                        p.getTextPath(s, 0, s.length, x, -t.height / 2 + t.size * (ASCENT + i * MULT * t.lineHeight), line)
                        path.addPath(line)
                    }
                }
                else -> { lossy = true; return }
            }
            if (o.optString("fillRule") == "evenodd") path.fillType = Path.FillType.EVEN_ODD
            path.transform(m)
            val alpha = (o.optDouble("opacity", 1.0) * 255).roundToInt().coerceIn(0, 255)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.MITER }
            if (g.type != "line") ink(o.opt("fill"))?.let { p.color = it; p.alpha = alpha; c.drawPath(path, p) }
            val stroke = ink(o.opt("stroke"))
            if (stroke != null && number(o, "strokeWidth", 1f) > 0) {
                p.style = Paint.Style.STROKE
                p.color = stroke; p.alpha = alpha
                val by = if (o.optBoolean("strokeUniform")) parent else m
                p.strokeWidth = number(o, "strokeWidth", 1f) * factor(by)
                o.optJSONArray("strokeDashArray")?.let { a ->
                    val d = FloatArray(a.length() / 2 * 2) { a.optDouble(it, 0.0).toFloat() * factor(by) }
                    if (d.isNotEmpty() && d.sum() > 0.5f) p.pathEffect = android.graphics.DashPathEffect(d, 0f)
                }
                c.drawPath(path, p)
            }
        }

        private val bitmaps = HashMap<String, Bitmap?>()

        /** Nur Bilder, die in der Datei selbst stehen; Adressen im Netz werden nie abgerufen. */
        private fun bitmap(o: JSONObject): Bitmap? = bitmaps.getOrPut(o.optString("src")) {
            val bytes = bytes(o) ?: return@getOrPut null
            val b = bounds(bytes)
            if (b.first < 1 || b.second < 1) return@getOrPut null
            var sample = 1
            while (max(b.first, b.second) / sample > MAX_IMAGE) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }

        private fun size(o: JSONObject) = bytes(o)?.let(::bounds) ?: (1 to 1)

        private fun bytes(o: JSONObject): ByteArray? {
            val src = o.optString("src")
            if (!src.startsWith("data:image/") || ";base64," !in src.take(100)) return null
            return runCatching { Base64.decode(src.substringAfter(";base64,"), Base64.DEFAULT) }.getOrNull()
        }

        private fun bounds(b: ByteArray): Pair<Int, Int> {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(b, 0, b.size, o)
            return o.outWidth to o.outHeight
        }

        /** Der Name folgt aus dem Inhalt, damit ein zweiter Import dasselbe Etikett ergibt. Fotos werden gerastert, Zeichnungen nicht. */
        private fun store(b: Bitmap): Element {
            val png = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            val name = "${UUID.nameUUIDFromBytes(png)}.png"
            File(renderer.imageDir, name).let { if (!it.exists()) it.writeBytes(png) }
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            val solid = px.count { Color.alpha(it) > 200 }
            val gray = px.count { Color.alpha(it) > 200 && luminance(it) in 50f..205f }
            return Element(0, Kind.IMAGE, image = name, white = true, dither = gray > solid / 8)
        }

        /** Zeilen und Schrift eines Textobjekts in dessen eigenen Einheiten, also vor der Skalierung. */
        private inner class TextShape(o: JSONObject, g: Geometry) {
            val underline = o.optBoolean("underline")
            val strike = o.optBoolean("linethrough")
            var lost = o.optBoolean("overline") || g.flipX || g.flipY ||
                abs(g.sx / g.sy - 1) > 0.05f
            val size = number(o, "fontSize", 40f).coerceIn(1f, 2000f)
            val lineHeight = number(o, "lineHeight", 1.16f).coerceIn(0.1f, 10f)
            val bold = o.optString("fontWeight").let { it == "bold" || (it.toIntOrNull() ?: 400) >= 600 }
            val italic = o.optString("fontStyle") in setOf("italic", "oblique")
            val align = when (o.optString("textAlign")) { "center", "justify-center" -> HAlign.CENTER; "right", "justify-right" -> HAlign.RIGHT; else -> HAlign.LEFT }
            val width = o.optDouble("width", 0.0).toFloat()
            val font: String
            val icon: Boolean
            val lines: List<String>
            val height: Float

            init {
                val family = o.optString("fontFamily").substringBefore(',').trim(' ', '"', '\'')
                icon = family.equals("Material Icons", true)
                val known = if (icon) ICONS else font(family)
                font = known ?: "notosans"
                val (text, unknown) = importFields(o.optString("text").take(5000).replace("\r", ""))
                if (known == null || unknown) lost = true
                val raw = text.split("\n")
                lines = if (g.type != "textbox") raw else {
                    val p = renderer.textPaint(Element(0, Kind.TEXT, font = font, size = size, bold = bold, italic = italic))
                    // Die gespeicherte Höhe verrät die Zeilenzahl; danach richtet sich der Umbruch, falls die Schrift anders läuft.
                    val expected = ((o.optDouble("height", 0.0).toFloat() / (MULT * size) - 1) / lineHeight).roundToInt() + 1
                    val tries = listOf(1.005f, 1.05f, 0.95f, 1.12f, 0.88f, 1.25f, 0.8f).map { k -> raw.flatMap { wrap(it, p, width * k) } }
                    tries.firstOrNull { it.size == expected } ?: tries[0]
                }
                height = MULT * size * ((lines.size - 1) * lineHeight + 1)
            }
        }
    }

    private fun wrap(line: String, p: Paint, width: Float): List<String> {
        val out = mutableListOf<String>()
        var cur: String? = null
        // Felder mit Leerzeichen im Format bleiben zusammen.
        for (word in line.split(Regex(""" (?![^{}]*\})"""))) {
            val next = if (cur == null) word else "$cur $word"
            if (cur == null || p.measureText(Fields.expand(next)) <= width) cur = next else { out += cur; cur = word }
        }
        return out + (cur ?: "")
    }

    private fun font(family: String): String? = when (family.lowercase(Locale.ROOT)) {
        "", "noto sans variable", "noto sans" -> "notosans"
        "roboto", "sans-serif", "arial", "helvetica" -> "sans"
        "serif", "times new roman", "times" -> "serif"
        "monospace", "courier new", "courier" -> "monospace"
        else -> fonts.all.find { it.name.equals(family, true) }?.id
    }

    /** Lage eines Fabric-Objekts: Mitte, Maße mit Skalierung und die Abbildung aus seinen eigenen Koordinaten. */
    private class Geometry(o: JSONObject) {
        val type = o.optString("type").lowercase(Locale.ROOT).replace("-", "")
        val angle = number(o, "angle")
        val skew = abs(number(o, "skewX")) + abs(number(o, "skewY"))
        val sx = abs(number(o, "scaleX", 1f)).coerceIn(0.0001f, 1000f)
        val sy = abs(number(o, "scaleY", 1f)).coerceIn(0.0001f, 1000f)
        val flipX = o.optBoolean("flipX") != number(o, "scaleX", 1f) < 0
        val flipY = o.optBoolean("flipY") != number(o, "scaleY", 1f) < 0
        val w = number(o, "width") * sx
        val h = number(o, "height") * sy
        private val line = number(o, "strokeWidth", 1f)
        private val uniform = o.optBoolean("strokeUniform")
        /** Fabric rechnet die Strichstärke auch dann zur Größe, wenn gar kein Strich gezeichnet wird. */
        val outerW = w + line * if (uniform) 1f else sx
        val outerH = h + line * if (uniform) 1f else sy
        val stroke = line * if (uniform) 1f else sqrt(sx * sy)
        val cx: Float
        val cy: Float
        val matrix: Matrix

        init {
            // Ältere Fassungen beziehen sich ohne Angabe auf die Ecke oben links, seit Version 7 auf die Mitte.
            val old = (o.optString("version").substringBefore('.').toIntOrNull() ?: 7) < 7
            fun off(key: String, size: Float) = size * when (val v = o.opt(key)) {
                "left", "top" -> 0.5f
                "right", "bottom" -> -0.5f
                is Number -> 0.5f - v.toFloat()
                null -> if (old) 0.5f else 0f
                else -> 0f
            }
            val dx = off("originX", outerW)
            val dy = off("originY", outerH)
            val a = angle * PI / 180
            cx = number(o, "left") + (dx * cos(a) - dy * sin(a)).toFloat()
            cy = number(o, "top") + (dx * sin(a) + dy * cos(a)).toFloat()
            matrix = Matrix().apply {
                postScale(if (flipX) -sx else sx, if (flipY) -sy else sy)
                if (skew > 0) preSkew(kotlin.math.tan(number(o, "skewX") * PI / 180).toFloat(), kotlin.math.tan(number(o, "skewY") * PI / 180).toFloat())
                postRotate(angle)
                postTranslate(cx, cy)
            }
        }
    }

    companion object {
        private const val FABRIC = "7.4.0"
        private const val NOTO = "Noto Sans Variable"
        private val FAMILIES = mapOf("notosans" to NOTO, "sans" to NOTO, "serif" to "serif", "monospace" to "monospace")
        private const val ICONS = "materialicons"
        private const val THUMBNAIL = 48
        private const val MIN_QR = 42f
        /** Platz für ein weiteres Zeichen, falls der Code dort etwas länger ausfällt. */
        private const val CODE_SLACK = 22f
        /** Breite einer fetten Ziffer in Noto Sans. */
        private const val DIGIT = 0.572f
        private const val DPMM_300 = 11.81f
        private const val MAX_IMAGE = 2000f
        private const val MAX_OBJECTS = 300
        private const val MAX_LABELS = 2000
        /** So setzt Fabric Text: Zeilen sind 1,13 Schriftgrößen hoch, die Grundlinie liegt bei 77,8 % davon. */
        private const val MULT = 1.13f
        private const val ASCENT = MULT * (1 - 0.222f)

        private fun number(o: JSONObject, key: String, default: Float = 0f) =
            o.optDouble(key, default.toDouble()).toFloat().let { if (it.isFinite()) it.coerceIn(-100_000f, 100_000f) else default }

        private fun dashed(o: JSONObject) = (o.optJSONArray("strokeDashArray")?.length() ?: 0) > 0

        private fun factor(m: Matrix) = FloatArray(9).also(m::getValues).let { sqrt(abs(it[0] * it[4] - it[1] * it[3])) }

        /** Dreht einen Abstand um [rot] Viertel im Uhrzeigersinn. */
        private fun turn(x: Float, y: Float, rot: Int) = when (rot) { 0 -> x to y; 1 -> -y to x; 2 -> -x to -y; else -> y to -x }

        /** Punkte eines Linienzugs, bezogen auf seine Mitte. */
        private fun points(o: JSONObject): FloatArray? {
            val p = if (o.optString("type").equals("line", true)) floatArrayOf(number(o, "x1"), number(o, "y1"), number(o, "x2"), number(o, "y2"))
            else o.optJSONArray("points")?.let { a ->
                if (a.length() !in 2..20_000) return null
                FloatArray(a.length() * 2) { i -> number(a.optJSONObject(i / 2) ?: return null, if (i % 2 == 0) "x" else "y") }
            } ?: return null
            val xs = p.filterIndexed { i, _ -> i % 2 == 0 }
            val ys = p.filterIndexed { i, _ -> i % 2 != 0 }
            val cx = (xs.min() + xs.max()) / 2
            val cy = (ys.min() + ys.max()) / 2
            return FloatArray(p.size) { p[it] - if (it % 2 == 0) cx else cy }
        }

        /** Fabric speichert Pfade nur mit den absoluten Befehlen M, L, C, Q und Z. Bezugspunkt ist die Mitte des Umrisses. */
        private fun commands(o: JSONObject, out: Path): Boolean {
            val a = o.optJSONArray("path") ?: return false
            for (i in 0 until a.length()) {
                val c = a.optJSONArray(i) ?: return false
                fun v(k: Int) = c.optDouble(k, 0.0).toFloat().let { if (it.isFinite()) it else 0f }
                if (i == 0 && c.optString(0) != "M") return false
                when (c.optString(0)) {
                    "M" -> out.moveTo(v(1), v(2))
                    "L" -> out.lineTo(v(1), v(2))
                    "C" -> out.cubicTo(v(1), v(2), v(3), v(4), v(5), v(6))
                    "Q" -> out.quadTo(v(1), v(2), v(3), v(4))
                    "Z", "z" -> out.close()
                    else -> return false
                }
            }
            val p = out.approximate(0.05f) // je Punkt: Anteil, x, y
            if (p.size < 6) return false
            val xs = p.filterIndexed { i, _ -> i % 3 == 1 }
            val ys = p.filterIndexed { i, _ -> i % 3 == 2 }
            out.offset(-(xs.min() + xs.max()) / 2, -(ys.min() + ys.max()) / 2)
            return true
        }

        private fun luminance(c: Int) = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)

        /** Schwarz oder Weiß, null = durchsichtig. */
        private fun ink(v: Any?): Int? {
            if (v == null || v == JSONObject.NULL) return null
            val s = (v as? String ?: return Color.BLACK).trim().lowercase(Locale.ROOT)
            if (s.isEmpty() || s == "transparent" || s == "none") return null
            val c = if (s.startsWith("rgb")) {
                val n = Regex("""[\d.]+%?""").findAll(s).map { m -> m.value.let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100) else it.toFloatOrNull() } ?: 0f }.toList()
                if (n.size < 3) return Color.BLACK
                if ((n.getOrNull(3) ?: 1f) < 0.1f) return null
                Color.rgb(n[0].toInt().coerceIn(0, 255), n[1].toInt().coerceIn(0, 255), n[2].toInt().coerceIn(0, 255))
            } else {
                val hex = s.removePrefix("#")
                val long = if (hex.length in 3..4) hex.map { "$it$it" }.joinToString("") else hex
                if (s.startsWith("#") && long.length == 8 && long.endsWith("00")) return null
                runCatching { Color.parseColor(if (s.startsWith("#")) "#" + long.take(6) else s) }.getOrDefault(Color.BLACK)
            }
            return if (luminance(c) < 128) Color.BLACK else Color.WHITE
        }

        // ---- Felder -------------------------------------------------------------------------------

        private val VARIABLE = Regex("""\{\s*(\$?\w+)(?:([+-])(\d+)([yMwdhms]))?\s*(?:\|\s*(.*?)\s*)?\}""")
        private val DAYJS = Regex("""\[([^\]]+)]|Y{1,4}|M{1,4}|D{1,2}|d{1,4}|H{1,2}|h{1,2}|a|A|m{1,2}|s{1,2}|Z{1,2}|SSS|[^\[]""")

        /** „{dt|DD.MM.YYYY}“ wird zum Feld. Tabellenspalten und verschobene Zeiten kennt die App nicht, sie bleiben stehen (true). */
        fun importFields(text: String, german: Boolean = Locale.getDefault().language == "de"): Pair<String, Boolean> {
            var unknown = false
            return VARIABLE.replace(text) { m ->
                val format = m.groupValues[5].ifEmpty { "YYYY-MM-DD HH:mm:ss" }
                val java = if (m.groupValues[1] == "dt" && m.groupValues[2].isEmpty()) toJava(format) else null
                if (java == null) { unknown = true; m.value } else {
                    val plain = java.replace(Regex("'[^']*'"), "")
                    val date = plain.any { it in "yMdE" }
                    val time = plain.any { it in "Hhmsa" }
                    Fields.token(if (date && time) Fields.Type.BOTH else if (time) Fields.Type.TIME else Fields.Type.DATE, java, german)
                }
            } to unknown
        }

        private fun toJava(format: String): String? {
            if (format.any { it in "{}\n'" }) return null
            val out = StringBuilder()
            for (m in DAYJS.findAll(format)) {
                val t = m.value
                out.append(when {
                    t.startsWith("[") -> "'${m.groupValues[1]}'"
                    t == "YYYY" -> "yyyy"
                    t == "YY" -> "yy"
                    t[0] == 'Y' -> return null
                    t[0] == 'D' -> t.lowercase()
                    t == "dddd" -> "EEEE"
                    t == "ddd" || t == "dd" -> "EEE"
                    t == "d" -> return null
                    t == "A" || t == "a" -> "a"
                    t == "Z" -> "xxx"
                    t == "ZZ" -> "xx"
                    t[0] in "MHhmsS" -> t
                    t[0].isLetter() || t[0] == '#' -> "'$t'"
                    else -> t
                })
            }
            return out.toString().replace("''", "")
        }

        /** Zähler gibt es dort nicht, sie werden mit ihrem jetzigen Wert zu festem Text. */
        fun exportFields(text: String): String {
            val out = StringBuilder()
            var pos = 0
            for (f in Fields.find(text)) {
                val token = text.substring(f.range)
                val format = if (f.type == Fields.Type.COUNTER || !Fields.valid(f)) null else toDayjs(f.value)
                out.append(text, pos, f.range.first).append(if (format != null) "{dt|$format}" else Fields.expand(token))
                pos = f.range.last + 1
            }
            return out.append(text, pos, text.length).toString()
        }

        private fun toDayjs(pattern: String): String? {
            val out = StringBuilder()
            var i = 0
            while (i < pattern.length) {
                val c = pattern[i]
                if (c == '\'') {
                    val end = pattern.indexOf('\'', i + 1)
                    if (end < 0) return null
                    val s = pattern.substring(i + 1, end).ifEmpty { "'" }
                    if (s.any { it in "[]" }) return null
                    out.append("[$s]")
                    i = end + 1
                    continue
                }
                var n = 1
                while (i + n < pattern.length && pattern[i + n] == c) n++
                i += n
                val run = c.toString().repeat(n)
                out.append(when {
                    !(c in 'a'..'z' || c in 'A'..'Z') -> if (c in "[]") return null else run
                    c == 'y' || c == 'u' -> if (n == 2) "YY" else if (n == 1 || n == 4) "YYYY" else return null
                    (c == 'M' || c == 'L') && n <= 4 -> "M".repeat(n)
                    c == 'd' && n <= 2 -> "D".repeat(n)
                    c == 'E' && n <= 4 -> if (n == 4) "dddd" else "ddd"
                    c in "Hhms" && n <= 2 -> run
                    c == 'a' && n == 1 -> "A"
                    c == 'S' && n == 3 -> run
                    else -> return null
                })
            }
            return out.toString()
        }
    }
}
