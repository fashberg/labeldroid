package de.ashberg.labeldroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.caverock.androidsvg.SVG
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Liest Fotos, SVG und PDF. Vektordateien werden einmal fein gerastert, danach sind sie Bilder wie alle anderen. */
object Pictures {
    sealed interface Source
    class Ready(val bitmap: Bitmap, val dither: Boolean) : Source

    /** Längste Seite: 200 mm Etikett in Druckpunkten. */
    private const val EDGE = 1600
    private const val MAX_FILE = 60_000_000

    /** [edge]: längste Seite, auf die Fotos verkleinert werden. */
    fun open(ctx: Context, uri: Uri, edge: Int = 1000): Source {
        val file = File.createTempFile("import", null, ctx.cacheDir)
        var keep = false
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { s -> file.outputStream().use { o ->
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    val n = s.read(buffer)
                    if (n < 0) break
                    size += n
                    if (size > MAX_FILE) throw IOException("zu groß")
                    o.write(buffer, 0, n)
                }
            } }
            val head = file.inputStream().use { s -> ByteArray(1024).let { b -> b.copyOf(max(0, s.read(b))) } }
            if ("%PDF-" in head.toString(Charsets.ISO_8859_1)) return Pdf(file).also { keep = true }
            val zipped = head.size > 1 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()
            val text = if (zipped || head.firstOrNull { !it.toInt().toChar().isWhitespace() }.let { it == '<'.code.toByte() || it == 0xef.toByte() })
                (if (zipped) GZIPInputStream(file.inputStream()) else file.inputStream()).use { limited(it) } else null
            if (text != null && "<svg" in text) return svg(text)
            return photo(ctx, uri, edge)
        } finally {
            if (!keep) file.delete()
        }
    }

    /** Eine gepackte Datei darf entpackt nicht beliebig groß werden. */
    private fun limited(s: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = s.read(buffer)
            if (n < 0) return out.toString("UTF-8")
            out.write(buffer, 0, n)
            if (out.size() > MAX_FILE) throw IOException("zu groß")
        }
    }

    private fun photo(ctx: Context, uri: Uri, edge: Int): Ready {
        val cr = ctx.contentResolver
        var bmp = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val f = max(1f, max(info.size.width, info.size.height) / edge.toFloat())
                d.setTargetSize(max(1, (info.size.width / f).toInt()), max(1, (info.size.height / f).toInt()))
            }
        } else @Suppress("DEPRECATION") MediaStore.Images.Media.getBitmap(cr, uri)
        val f = max(bmp.width, bmp.height) / edge.toFloat()
        if (f > 1) bmp = Bitmap.createScaledBitmap(bmp, max(1, (bmp.width / f).toInt()), max(1, (bmp.height / f).toInt()), true)
        return Ready(bmp, true)
    }

    fun svg(text: String): Ready {
        // Verschachtelte Ersetzungen könnten den Speicher sprengen; Verweise nach außen lädt die Bibliothek ohnehin nicht.
        SVG.setInternalEntitiesEnabled("<!ENTITY" !in text || Regex("<!ENTITY").findAll(text).count() < 60 && !Regex("<!ENTITY[^>]*&[A-Za-z]").containsMatchIn(text))
        val svg = SVG.getFromString(text)
        if (svg.documentViewBox == null && svg.documentWidth > 0 && svg.documentHeight > 0) svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
        val box = svg.documentViewBox ?: RectF(0f, 0f, 1000f, 1000f)
        if (!(box.width() > 0 && box.height() > 0)) throw IOException("leer")
        svg.setDocumentWidth("100%")
        svg.setDocumentHeight("100%")
        val b = blank(box.width(), box.height())
        svg.renderToCanvas(Canvas(b), RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()))
        return finish(b)
    }

    private fun blank(w: Float, h: Float, edge: Int = EDGE): Bitmap {
        val k = edge / max(w, h)
        return Bitmap.createBitmap(max(1, (w * k).roundToInt()), max(1, (h * k).roundToInt()), Bitmap.Config.ARGB_8888)
    }

    /** Schneidet leere Ränder ab und entscheidet, ob Graustufen gerastert werden müssen. */
    private fun finish(b: Bitmap): Ready {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        var left = b.width; var right = -1; var top = b.height; var bottom = -1
        var ink = 0; var gray = 0
        for (i in px.indices) {
            val c = px[i]
            val a = Color.alpha(c) / 255f
            val lum = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) * a + 255 * (1 - a)
            if (lum > 245) continue
            val x = i % b.width; val y = i / b.width
            left = min(left, x); right = max(right, x); top = min(top, y); bottom = max(bottom, y)
            ink++
            if (lum in 64f..245f) gray++
        }
        if (right < 0) throw IOException("leer")
        return Ready(Bitmap.createBitmap(b, left, top, right - left + 1, bottom - top + 1), gray > ink / 4)
    }

    /** Offene PDF-Datei; [close] löscht die Zwischenkopie. */
    class Pdf(private val file: File) : Source, AutoCloseable {
        private val pdf = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { fd ->
            runCatching { PdfRenderer(fd) }.getOrElse { fd.close(); file.delete(); throw it }
        }
        val pages = pdf.pageCount
        private var closed = false

        @Synchronized
        private fun draw(i: Int, edge: Int): Bitmap = pdf.openPage(i).use { p ->
            blank(p.width.toFloat(), p.height.toFloat(), edge).also {
                it.eraseColor(Color.WHITE)
                p.render(it, null, null, if (edge == EDGE) PdfRenderer.Page.RENDER_MODE_FOR_PRINT else PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }

        /** Längere Seite in Millimetern. */
        @Synchronized
        fun longSide(i: Int) = pdf.openPage(i).use { max(it.width, it.height) / 72f * 25.4f }

        /** Zeichnet den Teil [part] (in Anteilen der Seite) so, dass seine längere Seite [edge] Punkte hat. */
        @Synchronized
        fun part(i: Int, part: RectF, edge: Int): Bitmap = pdf.openPage(i).use { p ->
            val w = part.width() * p.width; val h = part.height() * p.height
            blank(w, h, edge).also {
                it.eraseColor(Color.WHITE)
                val k = edge / max(w, h)
                val m = android.graphics.Matrix().apply { setScale(k, k); postTranslate(-part.left * p.width * k, -part.top * p.height * k) }
                p.render(it, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            }
        }

        fun preview(i: Int): Bitmap? = runCatching { draw(i, 360) }.getOrNull()
        fun page(i: Int) = finish(draw(i, EDGE))

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            pdf.close()
            file.delete()
        }
    }
}
