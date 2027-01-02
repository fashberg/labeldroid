package de.ashberg.labeldroid

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.min

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    enum class Screen { HOME, EDITOR }

    var screen by mutableStateOf(Screen.HOME)

    fun str(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    val fonts = Fonts(app)
    val renderer = Renderer(app, fonts)
    val printer = Printer(app)
    private val prefs = app.getSharedPreferences("labeldroid", 0)
    private val autosave = File(app.filesDir, "current.json")

    var doc by mutableStateOf(runCatching { docFromJson(autosave.readText()) }.getOrElse { sample() })
        private set
    val bitmap by derivedStateOf { renderer.render(doc) }

    /** Reihenfolge der Auswahl; das erste Element ist die Referenz beim Ausrichten. */
    var selection by mutableStateOf(emptyList<Long>())
        private set
    val selected get() = selection.mapNotNull { id -> doc.elements.find { it.id == id } }
    private var dragGuides by mutableStateOf(emptyList<Guide>())
    /** Beim Ziehen die Einrastlinien, bei offenem Pfeilkreuz alles, woran die Auswahl gerade genau liegt. */
    val guides: List<Guide> get() {
        if (!pad || dragStart != null || selected.isEmpty()) return dragGuides
        val (moving, others) = doc.elements.partition { it.id in selection }
        return Layout.touching(Layout.bounds(moving.map { it.box }), others.map { it.box },
            doc.w.toFloat(), doc.h.toFloat(), doc.marginX.toFloat(), doc.marginY.toFloat())
    }
    /** Pfeilkreuz aufgeklappt. */
    var pad by mutableStateOf(false)
    var snapping by mutableStateOf(prefs.getBoolean("snap", true))
        private set
    var message by mutableStateOf<String?>(null)

    private fun sample(): Doc {
        val d = Doc()
        val e = renderer.fitSize(Element(1, Kind.TEXT, text = "D30", size = 64f, bold = true))
        return d.copy(elements = listOf(e.copy(x = (d.w - e.w) / 2, y = (d.h - e.h) / 2)))
    }

    fun save() {
        runCatching { autosave.writeText(doc.toJson()) }
        prefs.edit { putString("docName", name); putBoolean("dirty", dirty)
            putString("origin", origin?.name); putStringSet("originTexts", origin?.texts)
        }
    }

    /** Lineal und Positionsangaben in Zoll statt Millimetern. */
    init { Units.inches = prefs.getBoolean("inches", java.util.Locale.getDefault().country in setOf("US", "LR", "MM")) }
    val inches get() = Units.inches

    fun chooseInches(on: Boolean) { Units.inches = on; prefs.edit { putBoolean("inches", on) } }

    /** Läuft gerade ein Ziehen mit dem Finger? */
    val dragging get() = dragStart != null

    /** Zählt hoch, wenn das Textfeld den Fokus bekommen und aufblinken soll. */
    var textRequest by mutableStateOf(0)
        private set

    /** Die letzte erledigte Anforderung. */
    var textSeen = 0

    fun editText(id: Long) {
        val e = doc.elements.find { it.id == id } ?: return
        if (e.isSymbol || e.kind != Kind.TEXT && e.kind != Kind.TABLE && e.kind != Kind.QR && e.kind != Kind.BARCODE) return
        select(id)
        textRequest++
    }

    /** Im Textfeld markierte Zeichen des einzelnen gewählten Textes. */
    var marked by mutableStateOf<Span?>(null)

    private fun range(e: Element) = marked?.takeIf { selection.size == 1 && it.from < it.to && it.to <= e.text.length && !e.placeholder } ?: Span(0, e.text.length)

    fun isMarked(e: Element, m: Mark) = if (e.text.isEmpty()) m == Mark.BOLD && e.bold || m == Mark.ITALIC && e.italic
        else range(e).let { Marks.covers(e.marks(m), it.from, it.to) }

    /** Schaltet ein Merkmal um: für die Markierung im Textfeld, sonst für den ganzen Text. */
    fun mark(m: Mark) {
        val on = !isMarked(selected.firstOrNull() ?: return, m)
        edit { e ->
            if (e.text.isEmpty()) return@edit when (m) { Mark.BOLD -> e.copy(bold = on); Mark.ITALIC -> e.copy(italic = on); else -> e }
            val r = range(e)
            fun Element.put(m: Mark, on: Boolean) = withMarks(m, Marks.set(marks(m), r.from, r.to, text.length, on))
            val other = when (m) { Mark.SUPER -> Mark.SUB; Mark.SUB -> Mark.SUPER; else -> null }
            e.put(m, on).let { if (on && other != null) it.put(other, false) else it }
        }
    }

    private var turns = 0
    private var turnedAt = 0L
    private var turnedDoc: Doc? = null
    private var touched = 0

    /** Jede Berührung und Taste, auch die auf dem Drehknopf selbst. */
    fun onUserInteraction() { touched++ }

    /**
     * Quer oder hoch: dreht nur die Ansicht, der Ausdruck bleibt gleich. Hintereinander zeigen der dritte und vierte Aufruf
     * beide Lagen auf dem Kopf (180° und 270°). Nach 4 Sekunden oder einer anderen Eingabe beginnt es von vorn, richtig herum.
     */
    fun turnView() {
        val now = SystemClock.uptimeMillis()
        val on = now - turnedAt < 4000 && touched <= 1 && doc === turnedDoc
        turns = if (on) turns % 4 + 1 else 1
        if (!on) lastKey = null
        change("turn", (if (turns == 3) doc else doc.turned(!doc.upright)).overhead(turns > 2))
        turnedAt = now; touched = 0; turnedDoc = doc
    }

    fun toggleSnapping() { snapping = !snapping; prefs.edit { putBoolean("snap", snapping) } }

    // ---- Rückgängig ---------------------------------------------------------------------------

    /** Stand vor einer Änderung. [label] steht nur dabei, wo ein anderes Etikett begann: dessen Name und gespeicherter Stand. */
    private class Step(val doc: Doc, val label: Pair<String?, Doc?>? = null, val origin: Origin? = null)

    private var undo by mutableStateOf(emptyList<Step>())
    private var redo by mutableStateOf(emptyList<Step>())
    private var lastKey: String? = null
    private var lastTime = 0L
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /** Änderungen mit gleichem [key] kurz hintereinander (Tippen, Regler) ergeben einen Schritt. */
    private fun change(key: String? = null, wanted: Doc) {
        val new = Layout.fitLength(renderer.relink(wanted))
        if (new == doc) return
        val now = SystemClock.uptimeMillis()
        if (key == null || key != lastKey || now - lastTime > 1000) undo = (undo + Step(doc)).takeLast(100)
        lastKey = key; lastTime = now
        redo = emptyList()
        doc = new
    }

    fun undo() {
        val s = undo.lastOrNull() ?: return
        redo = redo + back(s); undo = undo.dropLast(1); restore(s)
    }

    fun redo() {
        val s = redo.lastOrNull() ?: return
        undo = undo + back(s); redo = redo.dropLast(1); restore(s)
    }

    /** Der jetzige Stand als Gegenstück zu [s]. */
    private fun back(s: Step) = Step(doc, s.label?.let { name to clean }, origin)

    private fun restore(s: Step) {
        lastKey = null
        doc = s.doc
        s.label?.let { (n, c) -> name = n; clean = c; origin = s.origin }
        selection = selection.filter { id -> s.doc.elements.any { it.id == id } }
    }

    // ---- Auswahl ------------------------------------------------------------------------------

    fun select(id: Long?) { if (id == null || id !in selection) cells = CellRange(0, 0); selection = listOfNotNull(id) }
    fun toggle(id: Long) { selection = if (id in selection) selection - id else selection + id }
    fun selectAll() { selection = selection + doc.elements.map { it.id }.filter { it !in selection } }

    /** Das kleinste getroffene Element gewinnt, damit Inhalte in Rahmen erreichbar bleiben. */
    fun hit(x: Float, y: Float, slop: Float): Long? = doc.elements.asReversed()
        .filter { covers(it, x, y, slop) }
        .minByOrNull { it.w * it.h }?.id

    /** Ob der Punkt auf dem Element liegt, auch wenn es schräg steht. */
    fun covers(e: Element, x: Float, y: Float, slop: Float): Boolean {
        val f = e.frame
        val (dx, dy) = Layout.turn(x - f.cx, y - f.cy, -e.tilt)
        return abs(dx) <= f.w / 2 + slop && abs(dy) <= f.h / 2 + slop
    }

    // ---- Bearbeiten ---------------------------------------------------------------------------

    private fun mapSelected(f: (Element) -> Element) =
        doc.copy(elements = doc.elements.map { if (it.id in selection) f(it) else it })

    fun edit(key: String? = null, f: (Element) -> Element) =
        change(key?.let { "$it$selection" }, mapSelected { old ->
            var n = f(old)
            if (n.text != old.text && n.sameMarks(old)) n = n.mapMarks { Marks.shift(it, old.text, n.text) }
            if (n.text != old.text) n = n.copy(placeholder = false, refs = Fields.links(n.text, doc.elements.associate { it.id to if (it.id == n.id) n.text else it.text }))
            // Eine von Hand gewählte Größe beendet das automatische Einpassen.
            if (n.size != old.size) n = if (n.boxed) n.copy(maxSize = n.size) else n.copy(maxW = 0f, maxH = 0f)
            if (n.kind == Kind.TEXT && n.maxH > 0) n = renderer.fitInto(n, n.maxW, n.maxH, n.maxSize)
            Layout.refit(old, renderer.fitSize(n), doc)
        })

    /** Platz für einen Code in seiner Art: PDF417 darf die ganze Breite nutzen, die übrigen sind quadratisch. */
    private fun room(e: Element, d: Doc): Element {
        val part = if (d.round) 0.7f else 1f
        val h = (d.h - 2 * d.marginY) * part
        val w = (d.w - 2 * d.marginX) * part
        val k = if (d.wide || d.upright) minOf(w, h, 200f) else if (d.round) h else d.h - 8f // auf schmalem Band fast die ganze Höhe
        return if (e.code == Code2D.PDF417) (if (e.rot % 2 == 0) w to h else h to w).let { (l, t) -> e.copy(w = l, h = l, maxW = l, maxH = t) }
            else e.copy(w = k, h = k, maxW = k, maxH = 0f)
    }

    fun setCode(type: Code2D) = edit {
        val number = it.text.trim().toIntOrNull()
        val n = it.copy(code = type, level = -1, text = if (type == Code2D.ARUCO && !it.placeholder && Fields.find(it.text).isEmpty() && number == null) "0" else it.text)
        if ((type == Code2D.PDF417) == (it.code == Code2D.PDF417)) n else room(n, doc)
    }

    fun add(kind: Kind, image: String = "", aspect: Float = 1f, symbol: String? = null, text: String = "Text", shape: String? = null, type: Code2D = Code2D.QR, dither: Boolean = true, bars: Code1D = Code1D.CODE_128, content: String? = null, level: Int = -1) {
        // In einer Rundung ist nur das Quadrat in der Mitte überall frei.
        val part = if (doc.round) 0.7f else 1f
        val availH = (doc.h - 2 * doc.marginY) * part
        val availW = (doc.w - 2 * doc.marginX) * part
        val base = Element(doc.nextId(), kind)
        // Auf großen Etiketten soll ein Code nicht gleich alles füllen.
        val roomy = doc.wide || doc.upright
        val code = if (roomy) minOf(availW, availH, 200f) else availH
        val e = renderer.fitSize(when (kind) {
            Kind.TEXT -> if (symbol != null) base.copy(text = symbol, font = SYMBOL_FONT, size = 64f, bold = true)
                else base.copy(text = text, size = 40f)
            Kind.QR -> room(base.copy(text = content ?: if (type == Code2D.ARUCO) "0" else "https://", code = type, level = level), doc)
            Kind.BARCODE -> base.copy(text = content ?: if (bars == Code1D.EAN_13) "4012345678901" else "12345678", bars = bars, w = availW, h = if (roomy) minOf(availH, 100f) else availH, maxW = availW)
            Kind.IMAGE -> {
                val h = minOf(availH, availW / aspect)
                base.copy(image = image, w = h * aspect, h = h, dither = dither)
            }
            Kind.LINE -> base.copy(w = availW, h = 3f)
            Kind.TABLE -> {
                val h = if (roomy) minOf(availH, 160f) else availH
                val rows = if (h >= 120) 3 else 2
                base.copy(w = availW, h = h, stroke = 2f).withGrid(Table.of(rows, 3, (h / rows * 0.55f).coerceIn(10f, 32f)))
            }
            Kind.RECT -> if (shape == null) base.copy(w = availW, h = availH) else {
                val h = minOf(availH, availW) * if (roomy) 0.5f else 0.9f
                base.copy(style = shape, h = h, w = if (shape == "" || shape == "oval") minOf(availW, h * 1.6f) else h)
            }
        })
        // Mitwachsendes Band hat keinen freien Platz, dort kommt Neues ans Ende.
        val end = if (doc.endless && doc.autoLength && doc.elements.isNotEmpty() && (kind != Kind.LINE || doc.upright))
            Layout.bounds(doc.elements.filter { it.kind != Kind.RECT }.ifEmpty { doc.elements }.map { it.box }) else null
        // Hohe Etiketten füllen sich von oben nach unten, schmale von links nach rechts.
        val placed = if (roomy && (kind != Kind.RECT || shape != null)) {
            val taken = doc.elements.filter { it.kind != Kind.RECT }.map { it.box.y to it.box.b }
            e.copy(x = if (end != null && !doc.upright) end.r + 8 else (doc.w - e.w) / 2,
                y = if (end != null && doc.upright) end.b + 8 else Layout.freeStart(e.h, taken, doc.h.toFloat(), doc.marginY.toFloat()))
        } else e.copy(x = if (end != null) end.r + 8 else Layout.freeStart(e.w, doc.elements.map { it.box.x to it.box.r }, doc.w.toFloat(), doc.marginX.toFloat()),
            y = (doc.h - e.h) / 2)
        change(null, doc.copy(elements = doc.elements + placed))
        select(e.id)
    }

    /** Der Rahmen, den die Rahmengalerie ersetzt: der ausgewählte, sonst einer, der das ganze Etikett umfasst. */
    fun currentFrame(insert: Boolean) = selected.singleOrNull()?.takeIf { it.kind == Kind.RECT && !insert }
        ?: (if (doc.round) 0.6f else 0.8f).let { p -> doc.elements.find { it.kind == Kind.RECT && !it.filled && it.w >= p * doc.w && it.h >= p * doc.h } }

    /** Tauscht den vorhandenen Rahmen oder legt einen neuen um das ganze Etikett, hinter alle anderen Elemente. */
    fun setFrame(style: String, insert: Boolean) {
        val old = currentFrame(insert)
        val e = old?.copy(style = style, filled = false) ?: Decor.around(doc, style)
            .copy(id = doc.nextId())
        change(null, doc.copy(elements = if (old == null) listOf(e) + doc.elements else doc.elements.map { if (it.id == e.id) e else it }))
        select(e.id)
    }

    fun delete() {
        change(null, doc.copy(elements = doc.elements.filter { it.id !in selection }))
        selection = emptyList()
    }

    fun duplicate() {
        var id = doc.nextId() - 1
        val copies = doc.elements.filter { it.id in selection }.map { it.copy(id = ++id, x = it.x + 8, y = it.y + 8) }
            .let { list ->
                val ids = doc.elements.filter { it.id in selection }.map { it.id }.zip(list.map { it.id }).toMap()
                list.map { it.copy(text = Fields.relocate(it.text, ids)) }
            }
        change(null, doc.copy(elements = doc.elements + copies))
        selection = copies.map { it.id }
    }

    fun rotate() = change(null, mapSelected {
        it.copy(rot = (it.rot + 1) % 4, x = it.box.cx - it.h / 2, y = it.box.cy - it.w / 2, w = it.h, h = it.w)
    })

    fun reorder(front: Boolean) {
        val (sel, rest) = doc.elements.partition { it.id in selection }
        change(null, doc.copy(elements = if (front) rest + sel else sel + rest))
    }

    /** Größte Schrift, die in den Rand passt, danach zentriert. */
    fun fitText() = change(null, mapSelected { e ->
        if (e.kind != Kind.TEXT) return@mapSelected e
        val part = if (doc.round && e.boxed) 0.7f else 1f
        val maxW = (doc.w - 2f * doc.marginX) * part
        val maxH = (doc.h - 2f * doc.marginY) * part
        if (e.boxed) return@mapSelected renderer.fitSize(e.copy(x = (doc.w - maxW) / 2, y = (doc.h - maxH) / 2, w = maxW, h = maxH, tilt = 0f, maxSize = 400f))
        // In einer Rundung zählt das Rechteck, in dem dieser Text am größten wird.
        val best = if (!doc.round) renderer.fitInto(e, maxW, maxH, 400f) else (8..19).map { k ->
            val a = k / 20f
            renderer.fitInto(e, minOf(maxW, (doc.paperW - 2f * doc.marginDots) * a), minOf(maxH, (doc.paperH - 2f * doc.marginDots) * kotlin.math.sqrt(1 - a * a)), 400f)
        }.maxBy { it.size }
        best.copy(maxW = 0f, maxH = 0f)
            .let { it.copy(x = (doc.w - it.w) / 2, y = (doc.h - it.h) / 2) }
    })

    /** Schaltet bei den gewählten Texten zwischen freiem Text und Textkasten um. */
    fun toggleBox() {
        val on = selected.none { it.boxed }
        change(null, mapSelected { e ->
            if (e.kind != Kind.TEXT || e.isSymbol) return@mapSelected e
            if (!on) return@mapSelected renderer.unbox(e)
            // Platz für eine zweite Zeile, soweit das Etikett ihn hergibt.
            val b = renderer.toBox(e, doc)
            if (e.rot % 2 != 0) return@mapSelected renderer.fitSize(Layout.pin(b, b.copy(w = b.w * 2.2f), 0.5f, 0.5f))
            val n = Layout.pin(b, b.copy(h = max(b.h, min(b.h * 2.2f, doc.h - 2f * doc.marginY))), 0.5f, 0.5f)
            renderer.fitSize(if (n.tilt != 0f) n else n.copy(y = max(doc.marginY.toFloat(), min(n.y, doc.h - doc.marginY - n.h))))
        })
    }

    /** Am Etikett (mit Rand) oder am zuerst gewählten Element ausrichten. */
    fun align(to: AlignTo, toLabel: Boolean) {
        val m = doc.marginY.toFloat()
        val label = Box(doc.marginX.toFloat(), m, doc.w - 2f * doc.marginX, doc.h - 2 * m)
        val ref = selected.firstOrNull() ?: return
        change(null, mapSelected {
            if (!toLabel && it.id == ref.id) it
            else Layout.align(it.box, to, if (toLabel) label else ref.box).let { b -> it.copy(x = it.x + b.x - it.box.x, y = it.y + b.y - it.box.y) }
        })
    }

    fun distribute(horizontal: Boolean) {
        val sel = selected
        val pos = Layout.distribute(sel.map { if (horizontal) it.box.x to it.box.w else it.box.y to it.box.h })
        val byId = sel.map { it.id }.zip(pos).toMap()
        change(null, mapSelected { if (horizontal) it.copy(x = it.x + byId[it.id]!! - it.box.x) else it.copy(y = it.y + byId[it.id]!! - it.box.y) })
    }

    /** Ob ein Größenwechsel Inhalte betrifft; 12, 14 und 15 mm Breite haben dieselbe Druckfläche. */
    fun sizeAffectsContent(p: Paper) =
        doc.elements.isNotEmpty() && (p.round != doc.round || read(p).let { o -> Doc(p.lengthMm, p.tapeMm, upright = p.upright).let { it.w != o.w || it.h != o.h } })

    /**
     * Das Etikett in der Leserichtung von [p]. Zwischen schmalen und breiten Etiketten behält der Inhalt seine Lage in
     * Leserichtung, sonst dreht sich nur die Ansicht.
     */
    private fun read(p: Paper) = if (isWide(p.tapeMm) == doc.wide) doc.turned(p.upright) else doc

    fun setLabel(p: Paper, marginDots: Int, adapt: Boolean) {
        rememberSize(p)
        val o = read(p).copy(endless = p.endless, autoLength = p.endless && p.autoLength)
        val (lengthMm, tapeMm) = p
        if (adapt) return change(null, renderer.adapt(o, lengthMm, tapeMm, p.upright, p.round).copy(marginDots = marginDots))
        val n = o.copy(lengthMm = lengthMm, tapeMm = tapeMm, marginDots = marginDots, upright = p.upright, round = p.round)
        val m = o.marginY.toFloat()
        change(null, n.copy(elements = o.elements.map {
            val b = it.box
            it.copy(
                x = it.x - b.x + Layout.reanchor(b.x, b.w, b.w, o.w.toFloat(), n.w.toFloat(), o.marginX.toFloat(), 0f),
                y = it.y - b.y + Layout.reanchor(b.y, b.h, b.h, o.h.toFloat(), n.h.toFloat(), m, 0f),
            )
        }))
    }

    // ---- Tabelle ------------------------------------------------------------------------------

    /** Gewählte Zellen der einzelnen gewählten Tabelle; vor Gebrauch über [Table.whole] auf ganze Zellen bringen. */
    var cells by mutableStateOf(CellRange(0, 0))
        private set
    /** Zelle, von der aus die Auswahl wächst. */
    private var cellStart = 0 to 0
    val table get() = selected.singleOrNull()?.takeIf { it.kind == Kind.TABLE && it.table != null }

    /** Punkt des Etiketts in der ungedrehten Tabelle. */
    private fun inTable(e: Element, x: Float, y: Float): Pair<Float, Float> {
        val (dx, dy) = Layout.turn(x - e.frame.cx, y - e.frame.cy, -e.rot * 90 - e.tilt)
        return if (e.rot % 2 == 0) dx + e.w / 2 to dy + e.h / 2 else dx + e.h / 2 to dy + e.w / 2
    }

    private fun Element.across(row: Boolean) = if (row == (rot % 2 == 0)) h else w
    private fun Element.stops(row: Boolean) = table!!.let { it.stops(if (row) it.rows else it.cols, across(row)) }

    private fun cellAt(e: Element, x: Float, y: Float): Pair<Int, Int> {
        val (lx, ly) = inTable(e, x, y)
        fun find(stops: List<Float>, v: Float) = (stops.indexOfLast { it <= v }).coerceIn(0, stops.size - 2)
        return find(e.stops(true), ly) to find(e.stops(false), lx)
    }

    /** Wählt die Zelle unter dem Punkt; mit [extend] alles von der ersten bis dorthin. */
    fun pickCell(x: Float, y: Float, extend: Boolean = false) {
        val at = cellAt(table ?: return, x, y)
        if (!extend) cellStart = at else if (cells == CellRange(cells.top, cells.left)) cellStart = cells.top to cells.left
        cells = CellRange(minOf(cellStart.first, at.first), minOf(cellStart.second, at.second), maxOf(cellStart.first, at.first), maxOf(cellStart.second, at.second))
    }

    fun allCells() { table?.table?.let { cells = CellRange(0, 0, it.rows.size - 1, it.cols.size - 1) } }

    /** Trennlinie nahe am Punkt: ob sie zwischen Zeilen liegt und hinter der wievielten. */
    fun borderAt(x: Float, y: Float, slop: Float): Pair<Boolean, Int>? {
        val e = table ?: return null
        val t = e.table!!
        val (lx, ly) = inTable(e, x, y)
        val (r, c) = cellAt(e, x, y)
        return listOf(true, false).flatMap { row ->
            val s = e.stops(row)
            (1 until s.size - 1).filter { t.border(row, it - 1, if (row) c else r) }.map { i ->
                val d = abs((if (row) ly else lx) - s[i])
                // Auch in kleinen Zellen bleibt die Mitte zum Antippen und Verschieben frei.
                Triple(row, i - 1, if (d <= minOf(slop, 0.3f * minOf(s[i] - s[i - 1], s[i + 1] - s[i]))) d else Float.MAX_VALUE)
            }
        }.minByOrNull { it.third }?.takeIf { it.third < Float.MAX_VALUE }?.let { it.first to it.second }
    }

    fun dragBorder(line: Pair<Boolean, Int>, dx: Float, dy: Float) {
        val s = dragStart ?: return
        val e = s.elements.find { it.id == selection.singleOrNull() } ?: return
        val (row, i) = line
        val by = Layout.turn(dx, dy, -e.rot * 90 - e.tilt).let { if (row) it.second else it.first }
        doc = s.copy(elements = s.elements.map { if (it.id == e.id) it.copy(table = it.table?.drag(row, i, by, it.across(row))) else it })
    }

    /** Ändert die gewählten Zellen. */
    fun editCells(key: String? = null, f: (Cell) -> Cell) = editTable(key) { it.edit(it.whole(cells), f) }
    fun editTable(key: String? = null, f: (Table) -> Table) = edit(key?.let { "$it$cells" }) { e -> e.grid?.let { e.withGrid(f(it)) } ?: e }

    /** Neue Größe nach dem Einfügen oder Löschen; auf dem Etikett bleibt die Tabelle dabei innerhalb des Rands. */
    private fun reshape(row: Boolean, change: (Table) -> Pair<Table, Float>) {
        val e = table ?: return
        val (t, by) = change(e.grid ?: return)
        if (by == 1f) return
        val n = e.withGrid(t)
        val high = row == (e.rot % 2 == 0)
        val room = if (high) doc.h - 2f * doc.marginY else doc.w - 2f * doc.marginX
        val old = e.across(row)
        val size = minOf(old * by, maxOf(old, room))
        fun start(at: Float, margin: Float) = if (at + size > margin + room) minOf(at, maxOf(margin, margin + room - size)) else at
        val placed = when {
            e.tilt != 0f -> Layout.pinFrame(e, if (high) n.copy(h = size) else n.copy(w = size), 0.5f, 0.5f)
            high -> n.copy(h = size, y = start(e.y, doc.marginY.toFloat()))
            else -> n.copy(w = size, x = start(e.x, doc.marginX.toFloat()))
        }
        change(null, mapSelected { renderer.fitSize(placed) })
    }

    /** Fügt vor Zeile oder Spalte [at] eine leere ein und wählt darin eine Zelle. */
    fun insertCells(row: Boolean, at: Int) {
        reshape(row) { it.insert(row, at) }
        cells = if (row) CellRange(at, cells.left) else CellRange(cells.top, at)
    }

    fun removeCells(row: Boolean) {
        reshape(row) { it.remove(row, it.whole(cells)) }
        cells = CellRange(cells.top, cells.left)
    }

    /** Springt zur nächsten Zelle; hinter der letzten entsteht eine neue Zeile. */
    fun nextCell(back: Boolean = false) {
        val t = table?.table ?: return
        val i = t.cells.indexOf(t.at(cells.top, cells.left)) + if (back) -1 else 1
        if (i > t.cells.lastIndex) { if (t.rows.size < Table.MAX) { insertCells(true, t.rows.size); cells = CellRange(t.rows.size, 0) } }
        else if (i >= 0) t.cells[i].let { cells = CellRange(it.row, it.col) }
    }

    // ---- Ziehen -------------------------------------------------------------------------------

    private var dragStart by mutableStateOf<Doc?>(null)

    /** Gesperrte Richtungen beim Verschieben mit dem Finger. */
    var lockX by mutableStateOf(false)
    var lockY by mutableStateOf(false)

    /** Verschiebt um ganze Druckpunkte, ohne einzurasten. */
    fun nudge(dx: Int, dy: Int) {
        if (selected.isEmpty() || dragStart != null) return
        val b = Layout.bounds(selected.map { it.box })
        // Wie beim Ziehen bleibt mindestens 1 mm sichtbar.
        val mx = if (lockX) 0f else (b.x + dx).coerceIn(8 - b.w, doc.w - 8f) - b.x
        val my = if (lockY) 0f else (b.y + dy).coerceIn(8 - b.h, doc.h - 8f) - b.y
        change("nudge$selection", mapSelected { it.copy(x = it.x + mx, y = it.y + my) })
    }

    fun beginDrag() { dragStart = doc }

    /** Wird gerade verschoben (nicht vergrößert oder gedreht)? */
    var moving by mutableStateOf(false)
        private set
    /** Der Finger ist beim Verschieben über dem Papierkorb. */
    var overTrash by mutableStateOf(false)

    /** dx/dy zählen ab Beginn der Geste, so löst sich ein eingerastetes Element beim Weiterziehen. */
    fun dragMove(dx: Float, dy: Float, threshold: Float) {
        val s = dragStart ?: return
        val (moving, others) = s.elements.partition { it.id in selection }
        if (moving.isEmpty()) return
        this.moving = true
        val b = Layout.bounds(moving.map { it.box })
        // Mindestens 1 mm bleibt sichtbar, damit nichts verloren geht.
        val nx = (b.x + dx).coerceIn(8 - b.w, s.w - 8f)
        val ny = (b.y + dy).coerceIn(8 - b.h, s.h - 8f)
        val snap = if (snapping) Layout.snapMove(
            b.copy(x = nx, y = ny), others.map { it.box }, s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginY.toFloat(), threshold,
        ) else Snap(0f, 0f, emptyList())
        dragGuides = snap.guides.filter { if (it.vertical) !lockX else !lockY }
        val mx = if (lockX) 0f else nx - b.x + snap.dx
        val my = if (lockY) 0f else ny - b.y + snap.dy
        doc = s.copy(elements = s.elements.map { if (it.id in selection) it.copy(x = it.x + mx, y = it.y + my) else it })
    }

    fun dragResize(dx: Float, dy: Float, threshold: Float) {
        val s = dragStart ?: return
        val e = s.elements.find { it.id == selection.singleOrNull() } ?: return
        val (lx, ly) = Layout.turn(dx, dy, -e.tilt)
        var w = max(4f, e.w + lx)
        var h = max(4f, e.h + ly)
        val snap = if (snapping && e.tilt == 0f) Layout.snapResize(
            Box(e.x, e.y, w, h), s.elements.filter { it.id != e.id }.map { it.box },
            s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginY.toFloat(), threshold,
        ) else Snap(0f, 0f, emptyList())
        w += snap.dx; h += snap.dy
        val factor = max(w / e.w, h / e.h)
        val odd = e.rot % 2 != 0
        val n = renderer.fitSize(when (e.kind) {
            Kind.TEXT -> if (e.boxed) e.copy(w = max(16f, w), h = max(10f, h)) else e.copy(size = (e.size * factor).coerceIn(6f, 400f), maxW = 0f, maxH = 0f)
            Kind.QR -> e.copy(maxW = (if (odd) e.h else e.w) * factor, maxH = 0f)
            Kind.IMAGE -> e.copy(w = e.w * factor, h = e.h * factor)
            Kind.RECT -> if (e.style in Decor.ROUND) e.copy(w = e.w * factor, h = e.h * factor) else e.copy(w = w, h = h)
            Kind.BARCODE -> e.copy(w = w, h = h, maxW = if (odd) h else w)
            Kind.LINE -> if (odd) e.copy(h = h) else e.copy(w = w)
            else -> e.copy(w = w, h = h)
        }).let { if (e.tilt == 0f) it else Layout.pinFrame(e, it, 0f, 0f) }
        dragGuides = snap.guides.filter { abs((if (it.vertical) n.box.r else n.box.b) - it.pos) <= 1f }
        doc = s.copy(elements = s.elements.map { if (it.id == e.id) n else it })
    }

    /** Zieht die Unterkante eines Textes; er wird dabei zum Textkasten und bricht um. */
    fun dragHeight(dx: Float, dy: Float, threshold: Float) {
        val s = dragStart ?: return
        val e = renderer.toBox(s.elements.find { it.id == selection.singleOrNull() } ?: return, s)
        val odd = e.rot % 2 != 0
        val down = Layout.turn(dx, dy, -e.rot * 90 - e.tilt).second
        var h = max(10f, (if (odd) e.w else e.h) + down)
        val snap = if (snapping && e.rot == 0 && e.tilt == 0f) Layout.snapResize(
            Box(e.x, e.y, e.w, h), s.elements.filter { it.id != e.id }.map { it.box },
            s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginY.toFloat(), threshold,
        ) else Snap(0f, 0f, emptyList())
        h = max(10f, h + snap.dy)
        val n = renderer.fitSize(Layout.pin(e, if (odd) e.copy(w = h) else e.copy(h = h), 0.5f, 0f))
        dragGuides = snap.guides.filter { !it.vertical }
        doc = s.copy(elements = s.elements.map { if (it.id == e.id) n else it })
    }

    /**
     * Zieht die rechte Kante eines Textes. Freier Text behält dabei seine Schriftgröße und wird so hoch, wie es der Umbruch
     * braucht; ein Textkasten behält seine Höhe.
     */
    fun dragWidth(dx: Float, dy: Float, threshold: Float) {
        val s = dragStart ?: return
        val old = s.elements.find { it.id == selection.singleOrNull() } ?: return
        val e = renderer.toBox(old, s)
        val odd = e.rot % 2 != 0
        val upright = e.rot == 0 && e.tilt == 0f
        var w = max(16f, (if (odd) e.h else e.w) + Layout.turn(dx, dy, -e.rot * 90 - e.tilt).first)
        val snap = if (snapping && upright) Layout.snapResize(
            Box(e.x, e.y, w, e.h), s.elements.filter { it.id != e.id }.map { it.box },
            s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginY.toFloat(), threshold,
        ) else Snap(0f, 0f, emptyList())
        w = max(16f, w + snap.dx)
        var n = if (odd) e.copy(h = w) else e.copy(w = w)
        if (!old.boxed) {
            val h = max(10f, min(renderer.wrappedHeight(n, old.size), if (upright) s.h.toFloat() else 400f))
            n = if (odd) n.copy(w = h) else n.copy(h = h)
        }
        n = Layout.pin(e, n, 0f, 0f)
        if (upright) n = Layout.inside(n, s)
        dragGuides = snap.guides.filter { it.vertical }
        doc = s.copy(elements = s.elements.map { if (it.id == e.id) renderer.fitSize(n) else it })
    }

    /** Dreht das gewählte Element um seine Mitte; [delta] zählt ab Beginn der Geste. Nahe 45°-Schritten rastet es ein. */
    fun dragRotate(delta: Float) {
        val s = dragStart ?: return
        val e = s.elements.find { it.id == selection.singleOrNull() } ?: return
        val wanted = e.rot * 90 + e.tilt + delta
        val step = (wanted / 45).roundToInt() * 45f
        val deg = if (snapping && abs(wanted - step) < 4) step else wanted.roundToInt().toFloat()
        doc = s.copy(elements = s.elements.map { if (it.id == e.id) Layout.rotated(it, deg) else it })
    }

    /**
     * Bewegt ein Ende einer Linie, das andere bleibt liegen. Mit Einrasten verläuft sie waagrecht oder senkrecht und das Ende
     * hält an Kanten und Mitten an, ohne geht jede Richtung.
     */
    fun dragLineEnd(first: Boolean, dx: Float, dy: Float, threshold: Float) {
        val s = dragStart ?: return
        val e = s.elements.find { it.id == selection.singleOrNull() } ?: return
        val half = Layout.turn((if (e.rot % 2 == 0) e.w else e.h) / 2, 0f, e.rot * 90 + e.tilt)
        val side = if (first) -1 else 1
        val fx = e.frame.cx - side * half.first; val fy = e.frame.cy - side * half.second
        // Etwas über den Rand hinaus, damit auch schräge dicke Linien bis an die Kante reichen.
        var x = (e.frame.cx + side * half.first + dx).coerceIn(-24f, s.w + 24f)
        var y = (e.frame.cy + side * half.second + dy).coerceIn(-24f, s.h + 24f)
        var guides = emptyList<Guide>()
        if (snapping) {
            val level = abs(x - fx) >= abs(y - fy)
            if (level) y = fy else x = fx
            val snap = Layout.snapMove(Box(x, y, 0f, 0f), s.elements.filter { it.id != e.id }.map { it.box }, s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginY.toFloat(), threshold)
            if (level) x += snap.dx else y += snap.dy
            guides = snap.guides.filter { it.vertical == level }
        }
        val length = kotlin.math.hypot(x - fx, y - fy)
        if (length < 4) return
        val angle = Math.toDegrees(kotlin.math.atan2((y - fy) * side, (x - fx) * side).toDouble()).toFloat()
        val n = renderer.fitSize(e.copy(rot = 0, tilt = 0f, w = length))
        dragGuides = guides
        doc = s.copy(elements = s.elements.map {
            if (it.id == e.id) Layout.rotated(n.copy(x = (x + fx - n.w) / 2, y = (y + fy - n.h) / 2), if (snapping) (angle / 90).roundToInt() * 90f else angle) else it
        })
    }

    /** Verwirft die laufende Geste. */
    fun cancelDrag() {
        doc = dragStart ?: return
        dragStart = null
        moving = false
        overTrash = false
        dragGuides = emptyList()
    }

    /** [dropped]: Der Finger wurde losgelassen; über dem Papierkorb löscht das die Auswahl. */
    fun endDrag(dropped: Boolean = true) {
        val s = dragStart ?: return
        val d = doc
        val trash = dropped && overTrash
        cancelDrag()
        // „Rückgängig“ bringt das Element an seinen alten Platz zurück.
        if (trash) return delete()
        doc = s
        change(null, d)
    }

    // ---- Felder -------------------------------------------------------------------------------

    /** Neues Feld mit dem zuletzt gewählten Format. */
    fun newField(t: Fields.Type, e: Element? = null): String {
        if (t == Fields.Type.LINK) return Fields.linkToken(linkTargets(e).first().id, 1, str(R.string.lang) == "de")
        val value = prefs.getString("field${t.name}", null) ?: when (t) {
            Fields.Type.COUNTER -> "001"
            else -> fieldFormats(t).first()
        }
        return Fields.token(t, value, str(R.string.lang) == "de")
    }

    /** Elemente, deren Inhalt [e] übernehmen kann, ohne dass Verweise im Kreis laufen. */
    fun linkTargets(e: Element?) = doc.elements.filter {
        it.kind in setOf(Kind.TEXT, Kind.QR, Kind.BARCODE) && !it.isSymbol && (e == null || it.id != e.id && e.id !in it.refs)
    }

    fun rememberFormat(t: Fields.Type, pattern: String) { if (t != Fields.Type.COUNTER && t != Fields.Type.LINK) prefs.edit { putString("field${t.name}", pattern) } }

    /** Auswahl im Dialog, zuerst die Schreibweise der Gerätesprache. */
    fun fieldFormats(t: Fields.Type): List<String> {
        fun best(skeleton: String) = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), skeleton)
        val date = best("ddMMyyyy")
        val time = best("HHmm")
        return when (t) {
            Fields.Type.DATE -> listOf(date, best("ddMMyy"), best("dMMMMyyyy"), best("dMMMyyyy"), best("EEddMM"), best("MMyyyy"), "yyyy-MM-dd", "yyyyMMdd", "yyyy")
            Fields.Type.TIME -> listOf(time, best("HHmmss"), "h:mm a", "HHmm")
            Fields.Type.BOTH -> listOf("$date $time", "${best("ddMMyy")} $time", "${best("dMMMMyyyy")} $time", "yyyy-MM-dd HH:mm", "yyyyMMdd-HHmm")
            Fields.Type.COUNTER, Fields.Type.LINK -> emptyList()
        }.distinct()
    }

    // ---- Dateien ------------------------------------------------------------------------------

    val library = Library(app)

    /** Name, unter dem „Speichern“ ablegt; null bei neuen Etiketten. */
    var name by mutableStateOf(prefs.getString("docName", null))
        private set
    private var origin: Origin? = prefs.getString("origin", null)?.let { Origin(it, prefs.getStringSet("originTexts", null).orEmpty().toSet()) }
    private var clean: Doc? = if (prefs.getBoolean("dirty", false)) null else doc
    val dirty get() = doc != clean

    /** Vorlagen je Etikettgröße (Länge, Breite in mm). */
    var templates by mutableStateOf(emptyMap<Pair<Int, Int>, List<Template>>())
        private set

    private var templateLang: String? = null
    private var templateJob: Job? = null

    fun loadLibrary() {
        viewModelScope.launch(Dispatchers.IO) { library.refresh() }
        loadTemplates(listOf(templateSize))
    }

    /** Größe für den Vorlagenfilter: die eingelegte Rolle, sonst die des aktuellen Etiketts. */
    private val templatePaper get() = if (screen == Screen.EDITOR) doc.paper else rollPaper ?: doc.paper
    val templateSize get() = templatePaper.let { it.lengthMm to it.tapeMm }

    /** Ob Vorlagen für ein rundes Etikett gebraucht werden. */
    val templateRound get() = templatePaper.round
    private var roundTemplates: Pair<Int, Int>? = null

    fun loadTemplates(sizes: List<Pair<Int, Int>>) {
        val lang = str(R.string.lang)
        val mine = templateSize
        // Nur die eigene Größe wird rund gesetzt; wechselt sie, gelten die alten Entwürfe nicht mehr.
        val round = mine.takeIf { templateRound }
        if (lang != templateLang || round != roundTemplates) { templateLang = lang; roundTemplates = round; templates = emptyMap() }
        val before = templateJob
        templateJob = viewModelScope.launch {
            before?.join()
            for (s in sizes) {
                if (s in templates || lang != templateLang || round != roundTemplates) continue
                val list = withContext(Dispatchers.Default) { Templates.build(renderer, lang, s.first, s.second, s == round) }
                if (lang == templateLang && round == roundTemplates) templates = templates + (s to list)
            }
        }
    }

    /** Texte in [open] sind beim Öffnen auszufüllen. Das offene Etikett bleibt, wie es ist. */
    fun saveTemplate(newName: String, open: Set<Long>) {
        val clean = Library.cleanName(newName) ?: return
        runCatching { library.save(clean, doc.copy(elements = doc.elements.map { it.copy(placeholder = it.id in open) }), template = true) }
            .onSuccess { message = str(R.string.template_saved, clean) }
            .onFailure { message = str(R.string.save_failed) }
    }

    // ---- Weitergeben --------------------------------------------------------------------------

    /** Wartet auf die Dateiauswahl; hier, damit es ein Drehen des Geräts übersteht. */
    var exporting: Exchange.Label? = null

    /** Dasselbe für NiimBlue, mit einem oder mehreren Etiketten. */
    var exportingJson: List<Exchange.Label>? = null

    /** Ergebnis von Export und Import für die Bibliothek; true = Fehler. */
    var exchangeNote by mutableStateOf<Pair<String, Boolean>?>(null)
    /** Reiter, den die Bibliothek nach einem Import zeigen soll. */
    var showTab by mutableStateOf<Int?>(null)

    fun export(uri: Uri, label: Exchange.Label) = write(uri, label) { Exchange.write(it, label, renderer.imageDir, fonts) }
    fun exportPng(uri: Uri, label: Exchange.Label) = write(uri, label) { Drawing.png(renderer, label.doc).compress(Bitmap.CompressFormat.PNG, 100, it) }
    fun exportSvg(uri: Uri, label: Exchange.Label) = write(uri, label) { it.write(Drawing.svg(renderer, label.doc).toByteArray()) }

    private fun write(uri: Uri, label: Exchange.Label, body: (java.io.OutputStream) -> Unit) {
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use(body) }
            }
            val text = if (r.isSuccess) str(R.string.exported, label.name) else str(R.string.export_failed)
            exchangeNote = text to r.isFailure
            message = text
        }
    }

    fun exportNiimBlue(uri: Uri, labels: List<Exchange.Label>) {
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val json = NiimBlue(renderer, fonts).write(labels)
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
                }
            }
            val counter = labels.any { l -> l.doc.elements.any { e -> Fields.find(e.text).any { it.type == Fields.Type.COUNTER } } }
            val text = if (r.isFailure) str(R.string.export_failed)
                else (if (labels.size == 1) str(R.string.exported, labels[0].name) else str(R.string.exported_count, labels.size)) +
                    (if (labels.any { l -> l.doc.elements.any(NiimBlue(renderer, fonts)::asPicture) }) "\n" + str(R.string.niimblue_fonts) else "") +
                    if (counter) "\n" + str(R.string.niimblue_counter) else ""
            exchangeNote = text to r.isFailure
            message = text
        }
    }

    /** Gespeicherte Etiketten und eigene Vorlagen als eine NiimBlue-Datei. */
    fun allForNiimBlue() = library.saved.map { Exchange.Label(it.name, false, it.doc) } + library.own.map { Exchange.Label(it.name, true, it.doc) }

    /** Liest unsere ZIP-Dateien und JSON aus NiimBlue; entschieden wird nach dem Inhalt, nicht nach dem Namen. */
    private fun readFile(uri: Uri): Exchange.Content {
        val app = getApplication<Application>()
        app.contentResolver.openInputStream(uri)!!.buffered().use { s ->
            s.mark(2)
            val zip = s.read() == 'P'.code && s.read() == 'K'.code
            s.reset()
            if (zip) return Exchange.read(s, renderer.imageDir, fonts, app.cacheDir)
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > 40_000_000) throw IOException("zu groß")
            }
            val name = app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            return NiimBlue(renderer, fonts).read(out.toString("UTF-8"), name?.substringBeforeLast('.') ?: "NiimBlue")
        }
    }

    /** Gespeicherte Etiketten, eigene Vorlagen und die letzten, alles in einer ZIP-Datei. */
    fun exportAll(uri: Uri) {
        viewModelScope.launch {
            exchangeNote = runCatching {
                withContext(Dispatchers.IO) {
                    library.refresh()
                    val all = library.saved.map { Exchange.Label(it.name, false, it.doc) } + library.own.map { Exchange.Label(it.name, true, it.doc) } +
                        library.recent.map { Exchange.Label(it.name, false, it.doc, recent = true) }
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { Exchange.writeLibrary(it, all, renderer.imageDir, fonts) }
                    str(R.string.exported_all, library.saved.size, library.own.size, library.recent.size) to false
                }
            }.getOrElse { str(R.string.export_failed) to true }
        }
    }

    /** Einzelne Etiketten oder eine ganze Bibliothek; Vorhandenes wird nicht überschrieben. */
    fun import(uri: Uri) {
        viewModelScope.launch {
            exchangeNote = runCatching {
                withContext(Dispatchers.IO) {
                    library.refresh()
                    val c = readFile(uri)
                    val hint = if (c.lossy) "\n" + str(R.string.imported_lossy) else ""
                    // Was sich nicht zeichnen lässt, kommt nicht in die Bibliothek.
                    val good = c.labels.filter { l -> runCatching { renderer.render(l.doc) }.isSuccess }
                    if (!c.library) {
                        val l = good.single()
                        val name = library.add(l)
                        showTab = if (l.template) 2 else 1
                        return@withContext str(if (name == null) R.string.import_known else R.string.imported, name ?: l.name) + hint to false
                    }
                    val added = good.count { library.add(it) != null }
                    val failed = c.failed + c.labels.size - good.size
                    str(R.string.imported_all, added, good.size - added) + (if (failed > 0) " " + str(R.string.imported_bad, failed) else "") + hint to (failed > 0)
                }
            }.getOrElse { str(if (it is Exchange.Newer) R.string.import_newer else R.string.import_failed) to true }
        }
    }

    /** Vorlage, aus der das offene Etikett entstand, und ihre Texte: Was davon abweicht, ist der eigene Text. */
    class Origin(val name: String, val texts: Set<String>) {
        constructor(name: String, doc: Doc) : this(name, doc.elements.flatMap { it.text.split(Table.SEP) }.toSet())
    }

    /** Vorschlag für den Namen beim Speichern. */
    fun suggestName(today: java.time.LocalDate = java.time.LocalDate.now()): String {
        val now = ZonedDateTime.now()
        // Oben links beginnt der Text; Codes nur, wenn sonst nichts da ist.
        val texts = doc.elements.filter { !it.isSymbol && !it.placeholder }.sortedWith(compareBy({ it.kind == Kind.QR || it.kind == Kind.BARCODE }, { (it.y / 24).toInt() }, { it.x }))
            .flatMap { e -> e.text.split(Table.SEP).zip(e.expanded(now, 0).split(Table.SEP)) }.filter { (raw, _) -> raw !in origin?.texts.orEmpty() }.map { it.second }
        return Library.suggest(origin?.name, texts, str(R.string.untitled), "$today") { library.exists(it) }
    }

    fun saveAs(newName: String) {
        val clean = Library.cleanName(newName) ?: return
        runCatching { library.save(clean, doc) }
            .onSuccess { name = clean; this.clean = doc; message = str(R.string.saved_as, clean) }
            .onFailure { message = str(R.string.save_failed) }
        save()
    }

    /** Ersetzt das aktuelle Etikett; Ungespeichertes landet vorher unter „Letzte“. [step]: im Editor rückgängig zu machen. */
    private fun load(d: Doc, newName: String?, step: Boolean = false, from: Origin? = null) {
        if (dirty && doc.elements.isNotEmpty()) library.addRecent(doc)
        selection = emptyList()
        undo = if (step && screen == Screen.EDITOR) (undo + Step(doc, name to clean, origin)).takeLast(100) else emptyList()
        redo = emptyList(); lastKey = null
        doc = d; clean = d; name = newName; origin = from
        select(d.elements.firstOrNull { it.placeholder }?.id)
        printError = null
        screen = Screen.EDITOR
        save()
    }

    /** Etikett, dessen Maße nicht zur aktuellen Größe passen; wartet auf die Antwort im Dialog. */
    class Opening(val doc: Doc, val name: String?, val size: Pair<Int, Int>, val round: Boolean, val step: Boolean, val from: Origin? = null)

    var opening by mutableStateOf<Opening?>(null)
        private set

    private fun open(d: Doc, name: String?, step: Boolean = false, from: Origin? = null) {
        val r = onRoll(d)
        val length = if (templatePaper.endless) d.lengthMm else templateSize.first
        if (fitsRoll(d) && d.round == (rollPaper?.round == true) || r.lengthMm == length && r.tapeMm == templateSize.second && (r.round || !templateRound) || d.elements.isEmpty()) load(r, name, step, from)
        else opening = Opening(d, name, length to templateSize.second, templateRound, step, from)
    }

    /** [adapt] = null bricht ab. Angepasstes gilt als geändert, das Original bleibt bis zum Speichern erhalten. */
    fun finishOpening(adapt: Boolean?) {
        val o = opening ?: return
        opening = null
        if (adapt == null) return
        load(o.doc, o.name, o.step, o.from)
        if (adapt) change(null, onRoll(renderer.adapt(o.doc, o.size.first, o.size.second, round = o.round)))
    }

    fun openRecent(d: Doc) = open(d, null)
    fun openSaved(e: Library.Entry) = open(e.doc, e.name)
    fun openTemplate(t: Template) = load(onRoll(t.doc), null, true, Origin(t.name, t.doc))
    fun openOwn(e: Library.Entry) = open(e.doc, null, true, Origin(e.name, e.doc))

    /** Leeres Etikett in der Größe der eingelegten Rolle. */
    fun newDoc() = load(
        rollPaper.let { r ->
            if (r == null) doc.copy(elements = emptyList())
            else Doc(r.lengthMm, r.tapeMm, doc.marginDots, endless = r.endless, autoLength = r.autoLength,
                upright = if (r.tapeMm == doc.tapeMm) doc.upright else r.upright, round = r.round)
        }, null)

    fun goHome() { selection = emptyList(); screen = Screen.HOME; save() }

    // ---- Eigene Drucker -----------------------------------------------------------------------

    /** Der gewählte Drucker; nur mit ihm besteht eine Verbindung. */
    var device by mutableStateOf(prefs.getString("addr", null)?.let { Found(it, prefs.getString("name", null) ?: it, 0, prefs.getBoolean("classic@$it", false)) })
        private set
    /** Alle Drucker, die schon einmal gewählt wurden. */
    var printers by mutableStateOf(prefs.getString("printers", null).orEmpty().lines().mapNotNull { l ->
        l.split('\t').takeIf { it.size == 2 }?.let { (address, name) -> Found(address, name, 0, prefs.getBoolean("classic@$address", false)) }
    })
        private set

    /** Rolle, Vorschub und Feinabstimmung gehören zum einzelnen Drucker. */
    private fun own(key: String, d: Found? = device) = d?.let { "$key@${it.address}" } ?: key

    private fun storePrinters(list: List<Found>) {
        printers = list
        prefs.edit { putString("printers", list.joinToString("\n") { "${it.address}\t${it.name}" }) }
    }

    /** Bis 1.11 gab es nur einen Drucker, und die Rolle wurde ohne ihn gespeichert. */
    init { device?.let { d -> if (printers.none { it.address == d.address }) { storePrinters(printers + d); inheritRoll(d) } } }

    /** Übernimmt, was ohne Drucker eingestellt wurde. */
    private fun inheritRoll(d: Found) = prefs.edit {
        for (k in listOf("rollL", "rollT", "feed")) if (prefs.contains(k)) putInt(own(k, d), prefs.getInt(k, 0))
        for (k in listOf("rollE", "rollA", "rollR", "wasEndless")) if (prefs.contains(k)) putBoolean(own(k, d), prefs.getBoolean(k, false))
    }

    /** Selbst vergebene Namen nach Adresse. [Found.name] bleibt der Gerätename, denn an ihm hängt das Modell. */
    private var aliases by mutableStateOf(printers.mapNotNull { p -> prefs.getString(own("alias", p), null)?.let { p.address to it } }.toMap())

    fun renamed(d: Found) = d.address in aliases

    /** Ein leerer Name oder der Gerätename stellt den ursprünglichen wieder her. */
    fun renamePrinter(d: Found, name: String) {
        val n = name.trim().take(40).takeIf { it.isNotEmpty() && it != d.name }
        aliases = if (n == null) aliases - d.address else aliases + (d.address to n)
        prefs.edit { if (n == null) remove(own("alias", d)) else putString(own("alias", d), n) }
    }

    /** Der eigene Name, sonst der des Geräts. Baugleiche Drucker melden denselben, dann hilft das Ende der Adresse. */
    fun printerName(d: Found) =
        aliases[d.address] ?: if (printers.any { it.name == d.name && it.address != d.address }) "${d.name} (${d.address.takeLast(5)})" else d.name

    /** Zuletzt eingelegtes Papier eines Druckers. */
    fun paperOf(d: Found?): Paper? = prefs.getInt(own("rollL", d), 0).takeIf { it > 0 }?.let {
        Paper(it, prefs.getInt(own("rollT", d), 12), prefs.getBoolean(own("rollE", d), false), prefs.getBoolean(own("rollA", d), false),
            round = prefs.getBoolean(own("rollR", d), false))
    }

    // ---- Eingelegte Rolle ---------------------------------------------------------------------

    /** Der D30 kann die Etikettmaße nicht melden, deshalb merkt sich die App die zuletzt bestätigten. */
    var rollPaper by mutableStateOf(paperOf(device))
        private set
    val roll get() = rollPaper?.let { it.lengthMm to it.tapeMm }
    val rollEndless get() = rollPaper?.endless == true

    /** Zuletzt gewählte Größen, neueste zuerst. */
    var recentSizes by mutableStateOf(prefs.getString("sizes", null).orEmpty().split(' ').mapNotNull { s ->
        s.split('x').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 && it[0] in Layout.LENGTHS && it[1] in Layout.TAPES }?.let { it[0] to it[1] }
    })
        private set

    private fun rememberSize(p: Paper) {
        if (p.endless) return
        recentSizes = (listOf(p.lengthMm to p.tapeMm) + recentSizes).distinct().take(6)
        prefs.edit { putString("sizes", recentSizes.joinToString(" ") { "${it.first}x${it.second}" }) }
    }

    /** Ob das Etikett überhaupt in den gewählten Drucker passt. */
    val fitsPrinter get() = device.let { it == null || doc.tapeMm <= it.tapes.last }

    private fun fitsRoll(d: Doc) = roll?.let { (l, t) -> d.tapeMm == t && (rollEndless || d.lengthMm == l) } == true
    val rollMatches get() = doc.endless == rollEndless && fitsRoll(doc)

    /** Übernimmt die Papierart der Rolle, wenn das Etikett von den Maßen her darauf passt. */
    private fun onRoll(d: Doc) =
        if (fitsRoll(d)) d.copy(endless = rollEndless, autoLength = rollEndless && d.autoLength) else d

    fun confirmRoll() = chooseRoll(doc.paper)

    private val rolls = Rolls(prefs)

    /** Je Drucker zuletzt gemeldete Rolle (Barcode, gemessene Größe), damit eine Handauswahl bis zum Rollenwechsel gilt. */
    private val reported = mutableMapOf<String?, Pair<String?, Pair<Int, Int>?>>()

    /**
     * NIIMBOT meldet je nach Modell die Maße oder nur den Barcode der Rolle, der Nelko den Inhalt des Chips. Dazu merkt sich
     * die App das von Hand gewählte Papier ([Rolls]), das auch vor gemeldeten Maßen gilt; ist er neu, gilt die Rolle als unbekannt und der Druckdialog fragt nach.
     */
    private fun onRollReported(r: Niimbot.Roll) {
        val key = r.barcode to r.size
        if (reported.put(device?.address, key) == key) return
        val known = r.barcode?.let { rolls[it] }
        val told = told(r)
        if (known != null) applyRoll(known)
        else if (told != null) applyRoll(told)
        else if (r.barcode != null) { rollPaper = null; prefs.edit { remove(own("rollL")) } }
    }

    /** Papier nach den Angaben von Chip oder Drucker. Bei Endlosband steht nur die Breite fest; eine dafür schon gewählte Länge bleibt. */
    fun told(r: Niimbot.Roll?): Paper? {
        r?.size?.let { (l, t) -> return Paper(l, t) }
        val tape = r?.tape ?: return null
        return rollPaper?.takeIf { it.endless && it.tapeMm == tape } ?: Paper(rollPaper?.lengthMm ?: 40, tape, endless = true, autoLength = true)
    }

    /** Papier vom Chip, wenn es eine andere Größe hat als das gewählte. */
    fun otherChip(r: Niimbot.Roll?): Paper? = told(r)?.takeIf { p ->
        r?.barcode != null && rollPaper?.let { it.endless == p.endless && it.tapeMm == p.tapeMm && (p.endless || it.lengthMm == p.lengthMm) } != true
    }

    /** Größe vom Chip statt der eigenen Auswahl, auch künftig. */
    fun useChip() {
        val r = printer.info.value.roll ?: return
        val p = told(r) ?: return
        r.barcode?.let(rolls::forget)
        applyRoll(p)
    }

    fun refreshRoll() { if (!printing) viewModelScope.launch { printer.refreshRoll() } }

    fun chooseRoll(p: Paper) {
        rememberSize(p)
        applyRoll(p)
        printer.info.value.roll?.barcode?.let { rolls[it] = p }
    }

    private fun applyRoll(p: Paper) {
        rollPaper = p.copy(autoLength = p.endless && p.autoLength, upright = isWide(p.tapeMm))
        prefs.edit {
            putInt(own("rollL"), p.lengthMm); putInt(own("rollT"), p.tapeMm)
            putBoolean(own("rollE"), p.endless); putBoolean(own("rollA"), p.endless && p.autoLength)
            putBoolean(own("rollR"), p.round)
        }
    }

    fun adaptToRoll() {
        val (l, t) = roll ?: return
        change(null, onRoll(renderer.adapt(doc.copy(autoLength = false), if (rollEndless) doc.lengthMm else l, t, round = rollPaper?.round == true)))
    }

    /** Leerer Vorschub nach dem Druck auf Endlosband in mm. */
    var feed by mutableStateOf(prefs.getInt(own("feed"), 5))
        private set

    fun chooseFeed(mm: Int) { feed = mm; prefs.edit { putInt(own("feed"), mm) } }

    /** Gewählte Druckstärke des Druckers, null = die übliche. */
    var density by mutableStateOf(storedDensity())
        private set
    private fun storedDensity() = prefs.getInt(own("density"), 0).takeIf { it > 0 }

    fun chooseDensity(level: Int?) { density = level; prefs.edit { if (level == null) remove(own("density")) else putInt(own("density"), level) } }

    /** Ein Code ragt über den Rand des runden Etiketts und wäre nicht lesbar. */
    val cutCode get() = doc.round && doc.elements.any { (it.kind == Kind.QR || it.kind == Kind.BARCODE) && !Layout.inOval(it.box, doc) }

    val openPlaceholders get() = doc.elements.filter { it.placeholder }

    init {
        // Reste, falls die App während einer Seitenauswahl beendet wurde.
        app.cacheDir.listFiles { f -> f.name.startsWith("import") && f.name.endsWith(".tmp") }?.forEach { it.delete() }
    }

    /** PDF mit mehreren Seiten, aus dem noch eine gewählt werden muss. */
    var pdf by mutableStateOf<Pictures.Pdf?>(null)
        private set

    /** Fügt ein Foto, eine SVG- oder eine PDF-Datei als Bild ein. */
    fun importImage(uri: Uri) = picture {
        when (val p = Pictures.open(getApplication(), uri)) {
            is Pictures.Pdf -> if (p.pages == 1) p.use { it.page(0) } else { withContext(Dispatchers.Main) { pdf?.close(); pdf = p }; null }
            is Pictures.Ready -> p
        }
    }

    /** Seite, aus der gerade ein Etikett geschnitten wird. */
    var sheet by mutableStateOf<Sheet?>(null)
        private set
    /** Ob [sheet] aus dem Druckdialog einer anderen App kommt. */
    var sheetPrinted = false
        private set
    private var visible = false

    init { viewModelScope.launch { Inbox.file.collect { if (it != null && visible) takePrint() } } }

    private fun takePrint() { Inbox.take(getApplication())?.let { openSheet(Uri.fromFile(it), it) } }

    /** Öffnet eine PDF- oder Bilddatei zum Zuschneiden; [temp] wird danach gelöscht. */
    fun openSheet(uri: Uri, temp: File? = null) {
        viewModelScope.launch {
            try {
                val s = withContext(Dispatchers.IO) { try { Pictures.open(getApplication(), uri, 3200) } finally { temp?.delete() } }
                closeSheet()
                sheetPrinted = temp != null
                sheet = Sheet(s, rollPaper?.takeIf { it.tapeMm >= 40 } ?: Paper(150, 100))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { sheetFailed() } catch (_: OutOfMemoryError) { sheetFailed() }
        }
    }

    private fun sheetFailed() { closeSheet(); android.widget.Toast.makeText(getApplication(), R.string.cut_failed, android.widget.Toast.LENGTH_LONG).show() }

    /** Führt einen Schritt des Zuschnitts aus; eine kaputte Datei schließt ihn. */
    suspend fun guard(step: suspend () -> Unit) {
        try { step() } catch (e: CancellationException) { throw e } catch (_: Exception) { sheetFailed() } catch (_: OutOfMemoryError) { sheetFailed() }
    }

    fun closeSheet() { val s = sheet ?: return; sheet = null; viewModelScope.launch(Dispatchers.IO) { s.close() } }

    /** Übernimmt den Ausschnitt als neues Etikett. */
    fun finishSheet() {
        val s = sheet ?: return
        val image = s.result?.image ?: return
        viewModelScope.launch {
            val name = "${UUID.randomUUID()}.png"
            runCatching { withContext(Dispatchers.IO) { File(renderer.imageDir, name).outputStream().use { Sheet.bitmap(image).compress(Bitmap.CompressFormat.PNG, 100, it) } } }
                .onSuccess { s.doc(name)?.let { d -> closeSheet(); load(d, null); select(null as Long?) } }.onFailure { sheetFailed() }
        }
    }

    // ---- Datei öffnen und scannen -------------------------------------------------------------

    /** Bittet die Startseite, die Bibliothek zu öffnen. */
    var showLibrary by mutableStateOf(false)

    /** Öffnet eine Datei von der Startseite: Etiketten von LabelDroid und NiimBlue im Editor, alles andere zum Zuschneiden. Es zählt der Inhalt, nicht der Name. */
    fun openFile(uri: Uri) {
        viewModelScope.launch {
            val label = runCatching { withContext(Dispatchers.IO) {
                val head = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { s -> ByteArray(256).let { b -> b.copyOf(max(0, s.read(b))) } }.toString(Charsets.ISO_8859_1)
                head.startsWith("PK") || head.removePrefix("\u00ef\u00bb\u00bf").trimStart().let { it.startsWith("{") || it.startsWith("[") }
            } }.getOrDefault(false)
            if (!label) return@launch openSheet(uri)
            runCatching { withContext(Dispatchers.IO) { readFile(uri).also { c -> if (c.labels.size == 1) renderer.render(c.labels[0].doc) } } }
                .onSuccess { c ->
                    // Mehrere Etiketten gehören in die Bibliothek.
                    val l = c.labels.singleOrNull() ?: run { import(uri); showTab = 1; showLibrary = true; return@launch }
                    open(l.doc, null, from = Origin(l.name, l.doc))
                    if (c.lossy) message = str(R.string.imported_lossy)
                }
                .onFailure { android.widget.Toast.makeText(getApplication(), if (it is Exchange.Newer) R.string.import_newer else R.string.import_failed, android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    var scan by mutableStateOf<Scan?>(null)
        private set
    private var scanWork: Job? = null

    /** Beginnt einen Scan, mit [uri] gleich mit diesem Bild statt der Kamera. */
    fun openScan(mode: Scan.Mode, insert: Boolean, uri: Uri? = null) {
        scanWork?.cancel()
        scan = Scan(mode, insert)
        if (uri != null) scanPicture(uri)
    }

    fun closeScan() { scanWork?.cancel(); scan = null }

    fun scanPicture(uri: Uri) { scanPhoto(whole = true) { when (val p = Pictures.open(getApplication(), uri, PHOTO)) { is Pictures.Ready -> p.bitmap; is Pictures.Pdf -> p.use { it.page(0).bitmap } } }; scan?.loading = true }

    /** Führt [step] für den laufenden Scan aus; Fehler erscheinen als [failure]. */
    private fun scanning(failure: Int, step: suspend (Scan) -> Unit) {
        val s = scan ?: return
        scanWork?.cancel()
        s.busy = true; s.loading = false; s.note = null
        scanWork = viewModelScope.launch {
            try { step(s) } catch (e: CancellationException) { throw e }
            catch (e: Throwable) { android.util.Log.w("LabelDroid", "Scan", e); s.note = str(failure) }
            s.busy = false; s.loading = false
        }
    }

    /** Übernimmt ein Foto und sucht darin das Etikett oder den Code. */
    fun scanPhoto(whole: Boolean = false, take: () -> Bitmap) = scanning(R.string.image_failed) { s ->
        val photo = withContext(Dispatchers.Default) { take().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it } }
        if (s.mode != Scan.Mode.LABEL) {
            s.photo = photo
            val c = withContext(Dispatchers.Default) { CodeReader.one(Sheet.gray(photo), s.mode == Scan.Mode.SQUARE, hard = true) }
            if (c != null) useCode(c) else { s.photo = null; s.note = str(R.string.scan_no_code) }
            return@scanning
        }
        val o = withContext(Dispatchers.Default) { Finder.find(Sheet.gray(photo)) }
        s.chosen = false; s.photo = photo
        // Ein gewähltes Bild ist oft schon zugeschnitten.
        setOutline(o ?: if (whole) Outline(listOf(Spot(0f, 0f), Spot(1f, 0f), Spot(1f, 1f), Spot(0f, 1f)), false) else Outline.MIDDLE)
    }

    fun setOutline(o: Outline) {
        val s = scan ?: return; val p = s.photo ?: return
        s.outline = o
        if (!s.chosen) s.paper = Rebuild.paper(o.ratio(p.width, p.height), o.round, rollPaper ?: doc.paper)
    }

    fun turnScan() { scan?.let { it.chosen = it.chosen && it.paper.lengthMm == it.paper.tapeMm; setOutline(it.outline.turned(1)) } }

    /** Liest das Etikett und baut es nach: als neues Etikett oder im offenen. */
    fun finishScan() = scanning(R.string.scan_unread) { s ->
        val photo = s.photo ?: return@scanning
        val target = doc; val o = s.outline
        val (d, list) = withContext(Dispatchers.Default) {
            val ratio = o.ratio(photo.width, photo.height)
            // Zwei Punkte je Bildpunkt des Fotos brächten nichts; weniger als 900 ist für kleine Schrift zu grob.
            val long = o.size(photo.width, photo.height).coerceIn(900f, 2400f)
            val w = max(64, (if (ratio >= 1) long else long * ratio).roundToInt()); val h = max(64, (if (ratio >= 1) long / ratio else long).roundToInt())
            val seen = Ocr(getApplication()).use { ocr -> (max(w, h) * 0.15f).roundToInt().let { edge -> Scanner.scan(Finder.flatten(Sheet.gray(photo), o, w, h, edge), edge) { ocr.read(it) } } }
            val d = if (s.insert) target.copy(elements = emptyList()) else {
                // Die Größe kann sich seit dem letzten Ziehen an einer Ecke geändert haben.
                val p = if (s.chosen) s.paper else Rebuild.paper(ratio, o.round, rollPaper ?: target.paper)
                Rebuild.facing(p, seen.w / seen.h.toFloat()).let { Doc(it.lengthMm, it.tapeMm, target.marginDots, endless = it.endless, upright = it.upright, round = it.round) }
            }
            d to Rebuild(renderer).elements(seen, o.round, d) { b -> "${UUID.randomUUID()}.png".also { n -> File(renderer.imageDir, n).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
        }
        if (list.isEmpty()) { s.note = str(R.string.scan_none); return@scanning }
        scan = null
        if (!s.insert) { load(d.copy(elements = list), null); select(null as Long?); message = str(R.string.scan_done); return@scanning }
        val first = doc.nextId()
        val added = list.mapIndexed { i, e -> e.copy(id = first + i) }
        change(null, doc.copy(elements = doc.elements + added))
        selection = added.map { it.id }; message = str(R.string.scan_done)
    }

    /** Fügt einen einzeln gescannten Code mit unverändertem Inhalt ins offene Etikett ein. */
    fun useCode(c: Code) {
        scan = null
        if (c.two != null) add(Kind.QR, type = c.two, content = c.text, level = c.level) else add(Kind.BARCODE, bars = c.one!!, content = c.text)
    }

    /** null bricht die Auswahl ab. */
    fun pickPage(page: Int?) {
        val p = pdf ?: return
        pdf = null
        if (page == null) viewModelScope.launch(Dispatchers.IO) { p.close() } else picture { p.use { it.page(page) } }
    }

    private fun picture(read: suspend () -> Pictures.Ready?) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val r = read() ?: return@withContext null
                    val name = "${UUID.randomUUID()}.png"
                    File(renderer.imageDir, name).outputStream().use { r.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    name to r
                }
            }.onSuccess { it?.let { (name, r) -> add(Kind.IMAGE, name, r.bitmap.width.toFloat() / r.bitmap.height, dither = r.dither) } }
                .onFailure { message = str(R.string.image_failed) }
        }
    }

    fun importFont(uri: Uri) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { fonts.import(uri) } }
                .onSuccess { f -> edit { if (it.kind == Kind.TEXT) it.copy(font = f.id) else it } }
                .onFailure { message = str(R.string.font_failed) }
        }
    }

    // ---- Drucken ------------------------------------------------------------------------------

    var found by mutableStateOf(emptyList<Found>())
        private set
    var scanning by mutableStateOf(false)
        private set
    var printing by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var printError by mutableStateOf<String?>(null)
    var rotate180 by mutableStateOf(prefs.getBoolean(own("rot180"), false))
        private set
    var offsetX by mutableStateOf(prefs.getInt(own("offX"), 0))
        private set
    var offsetY by mutableStateOf(prefs.getInt(own("offY"), 0))
        private set
    private var scanJob: Job? = null

    init { viewModelScope.launch { printer.info.collect { i ->
        // Nachzügler des vorigen Druckers gelten nicht für den neuen.
        if (printer.address.let { it == null || it == device?.address }) {
            if (i.roll != null) onRollReported(i.roll)
            // Chip entfernt: Derselbe Chip gilt danach wieder als neu eingelegt.
            else if (i.nelko != null) reported.remove(device?.address)
        }
    } } }

    /** Der Nelko meldet einen Rollenwechsel nicht von sich aus, deshalb fragt die App im Vordergrund jede Sekunde nach. */
    init { viewModelScope.launch { while (true) {
        delay(1000)
        if (visible && !printing && !settingsBusy && printer.info.value.nelko != null) printer.refreshRoll()
    } } }

    private var printJob: Job? = null

    var skew by mutableStateOf(prefs.getInt(own("skew"), 0))
        private set

    private fun loadTuning() {
        rotate180 = prefs.getBoolean(own("rot180"), false)
        offsetX = prefs.getInt(own("offX"), 0)
        offsetY = prefs.getInt(own("offY"), 0)
        skew = prefs.getInt(own("skew"), 0)
    }

    fun setPrintOptions(rot: Boolean = rotate180, x: Int = offsetX, y: Int = offsetY, lean: Int = skew) {
        rotate180 = rot; offsetX = x.coerceIn(-40, 40); offsetY = y.coerceIn(-40, 40); skew = lean.coerceIn(-12, 12)
        prefs.edit { putBoolean(own("rot180"), rot); putInt(own("offX"), offsetX); putInt(own("offY"), offsetY); putInt(own("skew"), skew) }
    }

    fun choose(d: Found, connect: Boolean = true) {
        if (printing) return
        stopScan()
        if (d.address != device?.address) disconnect()
        val first = device == null && printers.isEmpty()
        val old = printers.find { it.address == d.address }
        // Derselbe Drucker kann jetzt auf dem anderen Weg gefunden worden sein.
        if (old?.classic != d.classic) {
            prefs.edit { if (d.classic) putBoolean(own("classic", d), true) else remove(own("classic", d)) }
            if (old != null) disconnect()
            storePrinters((printers.filter { it.address != d.address } + d).sortedBy { it.name })
        }
        if (first) inheritRoll(d)
        select(d)
        printError = null
        if (connect) connect()
    }

    private fun select(d: Found?) {
        device = d
        loadTuning()
        rollPaper = paperOf(d)
        feed = prefs.getInt(own("feed"), 5)
        density = storedDensity()
        prefs.edit { if (d == null) { remove("addr"); remove("name") } else { putString("addr", d.address); putString("name", d.name) } }
    }

    private var connectJob: Job? = null
    private var idleJob: Job? = null

    /** [quiet]: Versuch beim App-Start, der ohne Fehlermeldung scheitern darf. */
    fun connect(quiet: Boolean = false, pair: Boolean = false) {
        val d = device ?: return
        if (printing) return
        connectJob?.cancel()
        if (!quiet) printError = null
        connectJob = viewModelScope.launch {
            try {
                printer.connect(d, if (quiet) 1 else 3, pair)
                if (pair && !printer.info.value.status) printError = str(R.string.pair_failed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!quiet) printError = e.message ?: str(R.string.print_failed)
            }
        }
    }

    fun disconnect() { connectJob?.cancel(); printer.disconnect() }

    /** Im Hintergrund nach zwei Minuten trennen, damit andere Geräte den Drucker nutzen können. */
    fun onBackground() {
        visible = false
        save()
        idleJob = viewModelScope.launch { delay(120_000); if (!printing) disconnect() }
    }

    fun onForeground() { idleJob?.cancel(); visible = true; takePrint() }

    override fun onCleared() { printer.disconnect() }

    fun forgetPrinter() {
        val d = device ?: return
        disconnect()
        reported.remove(d.address)
        storePrinters(printers.filter { it.address != d.address })
        renamePrinter(d, "")
        prefs.edit { for (k in listOf("rollL", "rollT", "rollE", "rollA", "feed", "wasEndless", "density", "classic")) remove(own(k, d)) }
        select(printers.firstOrNull())
    }

    fun startScan() {
        stopScan()
        found = emptyList(); printError = null; scanning = true
        scanJob = viewModelScope.launch {
            try {
                withTimeoutOrNull(20_000) {
                    printer.scan().collect { f ->
                        found = Found.merge(found, f)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printError = e.message
            }
            if (found.isEmpty() && printError == null && printer.state.value != Printer.State.CONNECTED)
                printError = str(R.string.none_found)
            scanning = false
        }
    }

    fun stopScan() { scanJob?.cancel(); scanJob = null; scanning = false }

    /** Beim Schließen: Die Treffer wären beim nächsten Öffnen veraltet. */
    fun endScan() { stopScan(); found = emptyList() }

    fun print(copies: Int) {
        if (!rollMatches || !fitsPrinter || openPlaceholders.isNotEmpty() || doc.elements.isEmpty()) return
        val label = doc
        val now = ZonedDateTime.now()
        // Zählt das Etikett, ist jedes Exemplar ein eigenes Druckbild.
        val pages = List(if (hasCounter) copies else 1) { Layout.fitLength(renderer.resolve(label, now, it)) }
        if (pages.any { p -> p.elements.any { renderer.problem(it) != null } } && hasFields) {
            printError = str(R.string.field_unprintable)
            return
        }
        send(pages, if (hasCounter) 1 else copies, { countJob() }) { countPrint() }
    }

    var askRating by mutableStateOf(false)
        private set

    /** Zählt fertige Druckaufträge für die Bitte um eine Bewertung. */
    fun countJob(store: String? = Rating.store(getApplication())) {
        val n = prefs.getInt("prints", 0) + 1
        prefs.edit { putInt("prints", n) }
        if (Rating.due(n, store, prefs.getBoolean("rated", false))) askRating = true
    }

    /** [done]: nie wieder fragen. */
    fun closeRating(done: Boolean) { askRating = false; if (done) prefs.edit { putBoolean("rated", true) } }

    val hasFields get() = doc.elements.any { Fields.find(it.text).isNotEmpty() }
    val hasCounter get() = doc.elements.any { e -> Fields.find(e.text).any { it.type == Fields.Type.COUNTER } }

    /**
     * Nach einem gedruckten Exemplar: Zähler weiterstellen und unter „Letzte“ ablegen. Der neue Stand gilt auch für das
     * gespeicherte Etikett und für „Rückgängig“, damit keine Nummer doppelt vergeben wird.
     */
    fun countPrint() {
        val old = doc
        val new = Layout.fitLength(renderer.advance(old))
        if (new != old) {
            clean = clean?.let { if (it == old) new else renderer.carry(it, old, new) }
            // Schritte bis zum letzten Wechsel gehören zu einem anderen Etikett, dessen Zähler stehen bleiben.
            val carry = { steps: List<Step> ->
                val own = steps.indexOfLast { it.label != null } + 1
                steps.take(own) + steps.drop(own).map { Step(renderer.carry(it.doc, old, new)) }
            }
            undo = carry(undo)
            redo = carry(redo)
            doc = new
            name?.let { n -> library.update(n) { if (it == old) new else renderer.carry(it, old, new) } }
            save()
        }
        library.addRecent(new, replaces = old)
    }

    /** Rahmen mit Richtungspfeil zur Kontrolle von Sitz und Schräge. */
    fun testLabel(l: Int, t: Int): Doc {
        val d = Doc(l, t, endless = rollEndless)
        val w = d.w.toFloat()
        val h = d.h.toFloat()
        val label = renderer.fitInto(Element(3, Kind.TEXT, text = "LabelDroid ↑", bold = true), w * 0.4f, h * 0.3f, 60f)
        return d.copy(elements = listOf(
            Element(1, Kind.RECT, 12f, 4f, w - 24, h - 8, stroke = 2f),
            Element(2, Kind.RECT, w / 2 - 1, 4f, 2f, h * 0.2f, filled = true),
            label.copy(x = (w - label.w) / 2, y = (h - label.h) / 2),
            Element(4, Kind.RECT, 12f, h / 2 - 1, w * 0.1f, 2f, filled = true),
        ))
    }

    fun printTest() { roll?.let { (l, t) -> send(listOf(testLabel(l, t)), 1) {} } }

    /** Druckt, ohne das Etikett unter „Letzte“ abzulegen. */
    fun printLabel(d: Doc) = send(listOf(d.copy(endless = rollEndless)), 1) {}

    /** Rechnet Korrekturen in Leserichtung auf die bisherige Einstellung am Druckkopf an. */
    fun correct(r: Calibration.Result) {
        val f = if (rotate180) -1 else 1
        setPrintOptions(x = offsetX + r.x * f, y = offsetY + r.y * f, lean = skew + r.skew)
    }

    /** [onDone] folgt nach jeder fertig gedruckten Seite, [onEnd] nach dem ganzen Auftrag. */
    private fun send(pages: List<Doc>, copies: Int, onEnd: () -> Unit = {}, onDone: () -> Unit) {
        val d = device ?: return
        if (printing) return
        stopScan()
        printing = true; progress = 0f; printError = null
        printJob = viewModelScope.launch {
            try {
                val printed = pages.first()
                // Bei Etiketten mit Lücken nur nötig, um einen früheren Endlosdruck zurückzunehmen.
                val mode = if (!d.phomemo) printed.endless else if (printed.endless) true else if (prefs.getBoolean(own("wasEndless"), false)) false else null
                if (mode == true && d.phomemo) prefs.edit { putBoolean(own("wasEndless"), true) }
                // Der P21 schiebt auf Endlosband nach jedem Druck rund 3 bis 4 cm leer nach: alles in möglichst wenigen langen Drucken.
                if (d.blankFeed && printed.endless && pages.size * copies > 1) {
                    val head = d.row(printed.tapeMm)
                    val images = pages.map { renderer.raster(it, rotate180, offsetX, offsetY, skew, 0, head, d.shift) }.flatMap { r -> List(copies) { r } }
                    val tail = feed * DOTS_PER_MM
                    val rows = images.map { it.size / (head / 8) }
                    if (rows.max() + tail > d.maxRows) throw java.io.IOException(str(R.string.too_long, Units.length(d.maxRows / DOTS_PER_MM)))
                    val strips = Nelko.strips(rows, minOf(Nelko.STRIP, d.maxRows) - tail)
                    var from = 0
                    strips.forEachIndexed { i, n ->
                        printer.print(d, Nelko.strip(images.subList(from, from + n), tail), 1, mode, printed.tapeMm, density) { progress = (i + it) / strips.size }
                        // Gleiche Kopien zählen wie sonst als eine Seite, fertig mit der letzten.
                        repeat((from + n) / copies - from / copies) { onDone() }
                        from += n
                    }
                } else pages.forEachIndexed { i, page ->
                    // NIIMBOT und TSPL bekommen das Bild in Etikettbreite, die anderen immer in Kopfbreite.
                    val (head, scale) = if (d.detonger) printer.head(d) else d.row(page.tapeMm) to 1f
                    // Die Kopfbreite am Namen zu erkennen, klappt bei Detonger nicht immer.
                    if (d.detonger && (if (page.upright) page.w else page.h) * scale > head + 16) throw java.io.IOException(str(R.string.too_wide, Units.length(page.tapeMm), Units.length((head / scale / DOTS_PER_MM).toInt())))
                    val data = renderer.raster(page, rotate180, offsetX, offsetY, skew, if (page.endless) feed * DOTS_PER_MM else 0, head, d.shift, scale)
                    if (data.size / (head / 8) > d.maxRows) throw java.io.IOException(str(R.string.too_long, Units.length(d.maxRows / DOTS_PER_MM)))
                    printer.print(d, data, copies, mode, page.tapeMm, density) { progress = (i + it) / pages.size }
                    if (i == 0 && !page.endless && d.phomemo) prefs.edit { putBoolean(own("wasEndless"), false) }
                    onDone()
                }
                message = str(R.string.printed)
                onEnd()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printError = e.message ?: str(R.string.print_failed)
            } finally {
                printing = false
            }
        }
    }

    // ---- Einstellungen im Drucker -------------------------------------------------------------

    var settingsBusy by mutableStateOf(false)
        private set

    /** Wartet, bis der Ladestand neu gelesen ist; läuft auch zu Ende, wenn der Aufrufer verschwindet. */
    suspend fun refreshBattery() { if (!printing) viewModelScope.launch { printer.refreshBattery() }.join() }

    fun printerSettings(change: (suspend (Niimbot) -> Unit)? = null) = setPrinter(change != null) { printer.settings(change) }
    fun nelkoSettings(change: suspend (Nelko) -> Unit) = setPrinter(true) { printer.nelkoSettings(change) }

    private fun setPrinter(changes: Boolean, action: suspend () -> Unit) {
        if (printing || settingsBusy) return
        settingsBusy = true
        if (changes) printError = null
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printError = e.message ?: str(R.string.print_failed)
            } finally {
                settingsBusy = false
            }
        }
    }

    // ---- Firmware -----------------------------------------------------------------------------

    /** Geprüfte Datei oder der Grund der Ablehnung. */
    var firmware by mutableStateOf<Result<Firmware.Image>?>(null)
        private set
    var flashing by mutableStateOf(false)
        private set

    fun clearFirmware() { if (!flashing) firmware = null }

    fun pickFirmware(uri: Uri) {
        val details = printer.info.value.niimbot ?: return
        printError = null
        viewModelScope.launch {
            firmware = withContext(Dispatchers.IO) {
                runCatching {
                    // Die Dateien sind unter 200 KB groß; Riesiges gar nicht erst ganz einlesen.
                    val data = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { s ->
                        val b = ByteArray(2_000_001)
                        var n = 0
                        while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }
                        b.copyOf(n)
                    }
                    Firmware.check(data, details)
                }
            }
        }
    }

    fun flashFirmware() {
        val image = firmware?.getOrNull() ?: return
        if (printing) return
        connectJob?.cancel()
        // Solange [printing] gesetzt ist, bleiben Trennen, Drucken und Druckerwechsel gesperrt.
        printing = true; flashing = true; progress = 0f; printError = null
        viewModelScope.launch {
            try {
                printer.flash(image) { progress = it }
                firmware = null
                message = str(R.string.fw_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printError = e.message ?: str(R.string.print_failed)
            } finally {
                printing = false; flashing = false
            }
        }
    }

    fun cancelPrint() { printJob?.cancel() }
}
