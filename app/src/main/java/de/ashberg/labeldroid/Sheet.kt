package de.ashberg.labeldroid

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Eine Seite, aus der ein Etikett geschnitten wird. Der Ausschnitt [crop] steht in Anteilen der Seite. */
class Sheet(private val source: Pictures.Source, first: Paper) : AutoCloseable {
    val pages = (source as? Pictures.Pdf)?.pages ?: 1
    var page by mutableIntStateOf(0)
    var preview by mutableStateOf<Bitmap?>(null)
        private set
    var crop by mutableStateOf(RectF(0f, 0f, 1f, 1f))
    /** Drehung in Vierteln; null überlässt sie der App. */
    var turn by mutableStateOf<Int?>(null)
    /** So weit ist die Seite in der Ansicht gedreht: wie auf dem Etikett. */
    var view by mutableIntStateOf(0)
        private set
    var paper by mutableStateOf(first)
    var margin by mutableIntStateOf(2 * DOTS_PER_MM)
    var result by mutableStateOf<Cut.Result?>(null)
        private set
    var busy by mutableStateOf(true)
        private set

    private fun draw(part: RectF, edge: Int): Bitmap = when (source) {
        is Pictures.Pdf -> source.part(page, part, edge)
        is Pictures.Ready -> source.bitmap.let { b ->
            val x = (part.left * b.width).toInt().coerceIn(0, b.width - 1); val y = (part.top * b.height).toInt().coerceIn(0, b.height - 1)
            Bitmap.createBitmap(b, x, y, (part.width() * b.width).roundToInt().coerceIn(1, b.width - x), (part.height() * b.height).roundToInt().coerceIn(1, b.height - y))
        }
    }

    /** Zeigt die Seite und schlägt einen Ausschnitt vor. */
    suspend fun open() {
        busy = true; result = null; turn = null
        val (image, area) = withContext(Dispatchers.Default) {
            val b = draw(RectF(0f, 0f, 1f, 1f), 2400)
            // Bilder nennen keine Größe; angenommen wird eine A4-Seite.
            val long = (source as? Pictures.Pdf)?.longSide(page) ?: 297f
            val g = gray(b)
            val a = Cut.suggest(g, max(g.w, g.h) / long)
            b to RectF(a.x.toFloat() / g.w, a.y.toFloat() / g.h, a.r.toFloat() / g.w, a.b.toFloat() / g.h)
        }
        preview = image; crop = area
    }

    fun turnPage() { turn = (view + 1) % 4 }

    /** Wechselt zwischen Hoch- und Querformat; der Inhalt bleibt aufrecht. */
    fun turnLabel() { turn = view; paper = paper.copy(upright = !paper.upright) }
    val canTurnLabel get() = !paper.endless && paper.lengthMm != paper.tapeMm

    /** Leeres Etikett in der gewählten Größe; Endlosband wird so lang wie nötig. */
    private fun blank(h: Int? = null) = if (paper.endless) Doc(if (h == null) Layout.LENGTHS.last else ceil((h + 2 * margin) / DOTS_PER_MM.toFloat()).toInt().coerceIn(Layout.LENGTHS), paper.tapeMm, margin, endless = true, autoLength = true, upright = true)
        else Doc(paper.lengthMm, paper.tapeMm, margin, upright = paper.upright, round = paper.round)

    /** Zuletzt durchsuchter Ausschnitt mit Seite und Lage. */
    private var found: Triple<Int, RectF, Cut.Found?>? = null

    /** Rechnet das Etikett aus. Ein neuer Aufruf bricht den alten ab, der Ausschnitt wird nur bei Änderung neu durchsucht. */
    suspend fun cut() {
        busy = true
        val d = blank()
        // In einer Rundung ist nur das Quadrat in der Mitte überall frei.
        val part = if (d.round) 0.7f else 1f
        val at = page; val area = crop; val want = turn; val edge = margin
        val r = withContext(Dispatchers.Default) {
            val f = found?.takeIf { it.first == at && it.second == area } ?: Triple(at, area, draw(area, 3200).let { b -> ensureActive(); val g = gray(b); ensureActive(); Cut.search(g) }).also { ensureActive(); found = it }
            f.third?.let { Cut.make(it, ((d.w - 2 * edge) * part).toInt(), ((d.h - 2 * edge) * part).toInt(), want) { ensureActive() } }
        }
        result = r; busy = false
        if (r != null) view = r.turn
    }

    /** Das Etikett ohne Inhalt, passend zum Ergebnis. */
    val label get() = blank(result?.image?.h)

    fun doc(image: String): Doc? = result?.image?.let { g ->
        val d = blank(g.h)
        d.copy(elements = listOf(Element(1, Kind.IMAGE, ((d.w - g.w) / 2).toFloat(), ((d.h - g.h) / 2).toFloat(), g.w.toFloat(), g.h.toFloat(), image = image, dither = false)))
    }

    override fun close() { (source as? Pictures.Pdf)?.close() }

    companion object {
        /** Lage der unvergrößerten Seite in der Ansicht. */
        fun place(w: Float, h: Float, pad: Float, pageW: Float, pageH: Float): RectF {
            val k = minOf((w - 2 * pad) / pageW, (h - 2 * pad) / pageH).coerceAtLeast(0.001f)
            return RectF((w - pageW * k) / 2, (h - pageH * k) / 2, (w + pageW * k) / 2, (h + pageH * k) / 2)
        }

        /** Bereich (in Anteilen) nach [quarters] Vierteldrehungen im Uhrzeigersinn. */
        fun turned(r: RectF, quarters: Int): RectF = when (quarters.mod(4)) {
            1 -> RectF(1 - r.bottom, r.left, 1 - r.top, r.right)
            2 -> RectF(1 - r.right, 1 - r.bottom, 1 - r.left, 1 - r.top)
            3 -> RectF(r.top, 1 - r.right, r.bottom, 1 - r.left)
            else -> RectF(r)
        }

        fun gray(b: Bitmap): Gray {
            val w = b.width; val g = Gray(w, b.height); val strip = 64
            Cut.parallel((b.height + strip - 1) / strip) { n ->
                val top = n * strip; val rows = minOf(strip, b.height - top); val px = IntArray(w * rows)
                b.getPixels(px, 0, w, 0, top, w, rows)
                for (i in px.indices) {
                    val c = px[i]
                    // Weiß ist auf Etiketten bei weitem am häufigsten.
                    if (c == -1) { g.px[top * w + i] = -1; continue }
                    val a = c ushr 24
                    g.px[top * w + i] = (((299 * (c shr 16 and 255) + 587 * (c shr 8 and 255) + 114 * (c and 255)) / 1000 * a + 255 * (255 - a)) / 255).toByte()
                }
            }
            return g
        }

        fun bitmap(g: Gray): Bitmap = Bitmap.createBitmap(IntArray(g.px.size) { i -> (g.px[i].toInt() and 0xFF).let { Color.rgb(it, it, it) } }, g.w, g.h, Bitmap.Config.ARGB_8888)
    }
}
