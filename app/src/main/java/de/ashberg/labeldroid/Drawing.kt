package de.ashberg.labeldroid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.util.Base64
import androidx.compose.ui.graphics.PathIterator
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.asComposePath
import java.io.ByteArrayOutputStream
import java.text.BreakIterator
import java.util.Locale

/** Etikett als Bild- oder Vektordatei, jeweils das ganze Papier samt unbedruckbarem Rand. */
object Drawing {
    /** Vergrößerung der PNG-Datei gegenüber den Druckpunkten: gut 800 dpi. */
    private const val PNG = 4

    private fun strip(d: Doc) = (d.paperW - d.w) / 2f to (d.paperH - d.h) / 2f
    private fun outline(d: Doc) = Path().apply { if (d.round) addOval(0f, 0f, d.paperW.toFloat(), d.paperH.toFloat(), Path.Direction.CW) }

    fun png(r: Renderer, d: Doc): Bitmap = Bitmap.createBitmap(d.paperW * PNG, d.paperH * PNG, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.scale(PNG.toFloat(), PNG.toFloat())
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        if (d.round) { c.drawPath(outline(d), white); c.clipPath(outline(d)) } else c.drawColor(Color.WHITE)
        val (x, y) = strip(d)
        c.translate(x, y)
        c.clipRect(0, 0, d.w, d.h)
        r.drawInto(c, d)
        // Farbige Emojis werden wie im Druck schwarzweiß.
        val px = IntArray(b.width)
        for (line in 0 until b.height) {
            b.getPixels(px, 0, b.width, 0, line, b.width, 1)
            for (i in px.indices) px[i].let { p ->
                val g = Color.green(p)
                if (kotlin.math.abs(Color.red(p) - g) > 16 || kotlin.math.abs(Color.blue(p) - g) > 16) px[i] = if (g < 128) Color.BLACK else Color.WHITE
            }
            b.setPixels(px, 0, b.width, 0, line, b.width, 1)
        }
    }

    /** Schrift wird zu Umrissen, damit die Datei überall gleich aussieht. */
    fun svg(r: Renderer, d: Doc): String {
        val c = SvgCanvas()
        val (x, y) = strip(d)
        c.translate(x, y)
        r.drawInto(c, d)
        val w = d.paperW
        val h = d.paperH
        val shape = if (d.round) """<ellipse cx="${num(w / 2f)}" cy="${num(h / 2f)}" rx="${num(w / 2f)}" ry="${num(h / 2f)}"""" else """<rect width="$w" height="$h""""
        return """<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="${num(w / DOTS_PER_MM.toFloat())}mm" height="${num(h / DOTS_PER_MM.toFloat())}mm" viewBox="0 0 $w $h">
<defs><clipPath id="paper">$shape/></clipPath><clipPath id="print"><rect x="${num(x)}" y="${num(y)}" width="${d.w}" height="${d.h}"/></clipPath></defs>
$shape fill="#fff"/>
<g clip-path="url(#paper)"><g clip-path="url(#print)">
${c.body()}</g></g>
</svg>
"""
    }

    private fun num(v: Float): String = String.format(Locale.ROOT, "%.2f", v).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

    /** Schreibt mit, was der [Renderer] zeichnet, statt Pixel zu setzen. */
    private class SvgCanvas : Canvas() {
        private class State(val m: Matrix, val clip: Path?)
        private class Fill(val color: Int, val d: StringBuilder, val evenOdd: Boolean, val rects: Boolean)

        private val out = StringBuilder()
        private val stack = ArrayDeque<State>()
        private var m = Matrix()
        private var clip: Path? = null
        private var last: Fill? = null

        fun body(): String { flush(); return out.toString() }

        private fun flush() {
            last?.let { out.append("<path fill=\"").append(if (it.color == Color.WHITE) "#fff" else "#000").append(if (it.evenOdd) "\" fill-rule=\"evenodd" else "").append("\" d=\"").append(it.d).append("\"/>\n") }
            last = null
        }

        private fun put(src: Path, p: Paint, rects: Boolean = false) {
            val path = Path()
            p.getFillPath(src, path)
            path.transform(m)
            clip?.let { path.op(it, Path.Op.INTERSECT) }
            if (path.isEmpty) return
            val odd = path.fillType == Path.FillType.EVEN_ODD
            // Die Punkte eines Codes kommen in einen Pfad, sonst blitzen zwischen ihnen Nähte durch.
            val d = last?.takeIf { rects && it.rects && it.color == p.color && it.evenOdd == odd }?.d
                ?: StringBuilder().also { flush(); last = Fill(p.color, it, odd, rects) }
            val i = path.asComposePath().iterator(PathIterator.ConicEvaluation.AsQuadratics, 0.05f)
            for (s in i) {
                val q = s.points
                fun add(c: Char, from: Int) { d.append(c); for (k in from until q.size) { if (k > from) d.append(' '); d.append(num(q[k])) } }
                when (s.type) {
                    PathSegment.Type.Move -> add('M', 0)
                    PathSegment.Type.Line -> add('L', 2)
                    PathSegment.Type.Quadratic -> add('Q', 2)
                    PathSegment.Type.Cubic -> add('C', 2)
                    PathSegment.Type.Close -> d.append('Z')
                    else -> Unit
                }
            }
        }

        override fun save(): Int { stack.addLast(State(Matrix(m), clip)); return stack.size }
        override fun restore() { stack.removeLastOrNull()?.let { m = it.m; clip = it.clip } }
        override fun translate(dx: Float, dy: Float) { m.preTranslate(dx, dy) }
        override fun scale(sx: Float, sy: Float) { m.preScale(sx, sy) }
        override fun rotate(degrees: Float) { m.preRotate(degrees) }
        override fun clipPath(path: Path): Boolean {
            val n = Path(path).apply { transform(m) }
            clip?.let { n.op(it, Path.Op.INTERSECT) }
            clip = n
            return true
        }

        override fun drawPath(path: Path, paint: Paint) = put(path, paint)
        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) =
            put(Path().apply { addRect(left, top, right, bottom, Path.Direction.CW) }, paint, paint.style == Paint.Style.FILL)
        override fun drawRect(rect: RectF, paint: Paint) = drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
        override fun drawRect(r: Rect, paint: Paint) = drawRect(RectF(r), paint)
        override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, paint: Paint) =
            put(Path().apply { addRoundRect(left, top, right, bottom, rx, ry, Path.Direction.CW) }, paint)
        override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) = drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, paint)
        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) =
            put(Path().apply { addOval(left, top, right, bottom, Path.Direction.CW) }, paint)
        override fun drawOval(oval: RectF, paint: Paint) = drawOval(oval.left, oval.top, oval.right, oval.bottom, paint)
        override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) = put(Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }, paint)
        override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: Paint) =
            put(Path().apply { moveTo(startX, startY); lineTo(stopX, stopY) }, Paint(paint).apply { style = Paint.Style.STROKE })

        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            if (text.codePoints().allMatch { it < 0x2190 }) return put(Path().also { paint.getTextPath(text, 0, text.length, x, y, it) }, paint)
            // Farbige Emojis haben keinen Umriss und kommen als kleines Bild hinein.
            val left = x - when (paint.textAlign) { Paint.Align.CENTER -> paint.measureText(text) / 2; Paint.Align.RIGHT -> paint.measureText(text); else -> 0f }
            val p = Paint(paint).apply { textAlign = Paint.Align.LEFT }
            val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
            var from = 0
            var to = breaks.next()
            while (to != BreakIterator.DONE) {
                val at = left + p.measureText(text, 0, from)
                val path = Path().also { p.getTextPath(text, from, to, at, y, it) }
                if (!path.isEmpty) put(path, p) else emoji(text.substring(from, to), at, y, p)
                from = to
                to = breaks.next()
            }
        }

        private fun emoji(s: String, x: Float, y: Float, p: Paint) {
            val b = Rect().also { p.getTextBounds(s, 0, s.length, it) }
            if (b.isEmpty) return
            val image = Bitmap.createBitmap(b.width() * PNG, b.height() * PNG, Bitmap.Config.ARGB_8888)
            Canvas(image).apply { scale(PNG.toFloat(), PNG.toFloat()) }.drawText(s, -b.left.toFloat(), -b.top.toFloat(), p)
            val px = IntArray(image.width * image.height)
            image.getPixels(px, 0, image.width, 0, 0, image.width, image.height)
            for (i in px.indices) px[i] = if (Color.alpha(px[i]) > 127 && Color.green(px[i]) < 128) Color.BLACK else Color.TRANSPARENT
            image.setPixels(px, 0, image.width, 0, 0, image.width, image.height)
            save(); translate(x + b.left, y + b.top); scale(1f / PNG, 1f / PNG); drawBitmap(image, 0f, 0f, null); restore()
        }

        override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
            flush()
            val v = FloatArray(9).also { Matrix(m).apply { preTranslate(left, top) }.getValues(it) }
            val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.append("<image width=\"${bitmap.width}\" height=\"${bitmap.height}\" style=\"image-rendering:pixelated\" transform=\"matrix(")
                .append(listOf(0, 3, 1, 4, 2, 5).joinToString(" ") { String.format(Locale.ROOT, "%.5f", v[it]) })
                .append(")\" xlink:href=\"data:image/png;base64,").append(Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)).append("\"/>\n")
        }
    }
}
