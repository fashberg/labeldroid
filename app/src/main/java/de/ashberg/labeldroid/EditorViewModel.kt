package de.ashberg.labeldroid

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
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
            doc.w.toFloat(), doc.h.toFloat(), doc.marginX.toFloat(), doc.marginDots.toFloat())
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
        prefs.edit { putString("docName", name); putBoolean("dirty", dirty) }
    }

    fun toggleSnapping() { snapping = !snapping; prefs.edit { putBoolean("snap", snapping) } }

    // ---- Rückgängig ---------------------------------------------------------------------------

    private var undo by mutableStateOf(emptyList<Doc>())
    private var redo by mutableStateOf(emptyList<Doc>())
    private var lastKey: String? = null
    private var lastTime = 0L
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /** Änderungen mit gleichem [key] kurz hintereinander (Tippen, Regler) ergeben einen Schritt. */
    private fun change(key: String? = null, wanted: Doc) {
        val new = Layout.fitLength(renderer.relink(wanted))
        if (new == doc) return
        val now = SystemClock.uptimeMillis()
        if (key == null || key != lastKey || now - lastTime > 1000) undo = (undo + doc).takeLast(100)
        lastKey = key; lastTime = now
        redo = emptyList()
        doc = new
    }

    fun undo() {
        val d = undo.lastOrNull() ?: return
        redo = redo + doc; undo = undo.dropLast(1); restore(d)
    }

    fun redo() {
        val d = redo.lastOrNull() ?: return
        undo = undo + doc; redo = redo.dropLast(1); restore(d)
    }

    private fun restore(d: Doc) {
        lastKey = null
        doc = d
        selection = selection.filter { id -> d.elements.any { it.id == id } }
    }

    // ---- Auswahl ------------------------------------------------------------------------------

    fun select(id: Long?) { selection = listOfNotNull(id) }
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
            if (n.text != old.text) n = n.copy(placeholder = false, refs = Fields.links(n.text, doc.elements.associate { it.id to if (it.id == n.id) n.text else it.text }))
            // Eine von Hand gewählte Größe beendet das automatische Einpassen.
            if (n.size != old.size) n = if (n.boxed) n.copy(maxSize = n.size) else n.copy(maxW = 0f, maxH = 0f)
            if (n.kind == Kind.TEXT && n.maxH > 0) n = renderer.fitInto(n, n.maxW, n.maxH, n.maxSize)
            Layout.refit(old, renderer.fitSize(n), doc)
        })

    fun add(kind: Kind, image: String = "", aspect: Float = 1f, symbol: String? = null, text: String = "Text") {
        val margin = doc.marginDots
        val availH = (doc.h - 2 * margin).toFloat()
        val availW = (doc.w - 2 * doc.marginX).toFloat()
        val base = Element((doc.elements.maxOfOrNull { it.id } ?: 0) + 1, kind)
        val e = renderer.fitSize(when (kind) {
            Kind.TEXT -> if (symbol != null) base.copy(text = symbol, font = SYMBOL_FONT, size = 64f, bold = true)
                else base.copy(text = text, size = 40f)
            Kind.QR -> base.copy(text = "https://", w = availH, h = availH, maxW = availH)
            Kind.BARCODE -> base.copy(text = "12345678", w = availW, h = availH, maxW = availW)
            Kind.IMAGE -> {
                val h = minOf(availH, availW / aspect)
                base.copy(image = image, w = h * aspect, h = h)
            }
            Kind.LINE -> base.copy(w = availW, h = 3f)
            Kind.RECT -> base.copy(w = availW, h = availH)
        })
        // Mitwachsendes Band hat keinen freien Platz, dort kommt Neues ans Ende.
        val x = if (doc.endless && doc.autoLength && doc.elements.isNotEmpty() && kind != Kind.LINE)
            Layout.bounds(doc.elements.filter { it.kind != Kind.RECT }.ifEmpty { doc.elements }.map { it.box }).r + 8
        else Layout.freeStart(e.w, doc.elements.map { it.box.x to it.box.r }, doc.w.toFloat(), doc.marginX.toFloat())
        change(null, doc.copy(elements = doc.elements + e.copy(x = x, y = (doc.h - e.h) / 2)))
        select(e.id)
    }

    /** Der Rahmen, den die Rahmengalerie ersetzt: der ausgewählte, sonst einer, der das ganze Etikett umfasst. */
    val currentFrame get() = selected.singleOrNull()?.takeIf { it.kind == Kind.RECT }
        ?: doc.elements.find { it.kind == Kind.RECT && !it.filled && it.w >= 0.8f * doc.w && it.h >= 0.8f * doc.h }

    /** Tauscht den vorhandenen Rahmen oder legt einen neuen um das ganze Etikett, hinter alle anderen Elemente. */
    fun setFrame(style: String) {
        val old = currentFrame
        val e = old?.copy(style = style, filled = false) ?: Decor.around(doc, style)
            .copy(id = (doc.elements.maxOfOrNull { it.id } ?: 0) + 1)
        change(null, doc.copy(elements = if (old == null) listOf(e) + doc.elements else doc.elements.map { if (it.id == e.id) e else it }))
        select(e.id)
    }

    fun delete() {
        change(null, doc.copy(elements = doc.elements.filter { it.id !in selection }))
        selection = emptyList()
    }

    fun duplicate() {
        var id = doc.elements.maxOfOrNull { it.id } ?: 0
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
        val maxW = doc.w - 2f * doc.marginX
        val maxH = doc.h - 2f * doc.marginDots
        if (e.boxed) return@mapSelected renderer.fitSize(e.copy(x = (doc.w - maxW) / 2, y = (doc.h - maxH) / 2, w = maxW, h = maxH, tilt = 0f, maxSize = 400f))
        renderer.fitInto(e, maxW, maxH, 400f).copy(maxW = 0f, maxH = 0f)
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
            val n = Layout.pin(b, b.copy(h = max(b.h, min(b.h * 2.2f, doc.h - 2f * doc.marginDots))), 0.5f, 0.5f)
            renderer.fitSize(if (n.tilt != 0f) n else n.copy(y = max(doc.marginDots.toFloat(), min(n.y, doc.h - doc.marginDots - n.h))))
        })
    }

    /** Am Etikett (mit Rand) oder am zuerst gewählten Element ausrichten. */
    fun align(to: AlignTo, toLabel: Boolean) {
        val m = doc.marginDots.toFloat()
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
    fun sizeAffectsContent(lengthMm: Int, tapeMm: Int) =
        doc.elements.isNotEmpty() && Doc(lengthMm, tapeMm).let { it.w != doc.w || it.h != doc.h }

    fun setLabel(p: Paper, marginDots: Int, adapt: Boolean) {
        val o = doc.copy(endless = p.endless, autoLength = p.endless && p.autoLength)
        val (lengthMm, tapeMm) = p
        if (adapt) return change(null, renderer.adapt(o, lengthMm, tapeMm).copy(marginDots = marginDots))
        val n = o.copy(lengthMm = lengthMm, tapeMm = tapeMm, marginDots = marginDots)
        val m = o.marginDots.toFloat()
        change(null, n.copy(elements = o.elements.map {
            val b = it.box
            it.copy(
                x = it.x - b.x + Layout.reanchor(b.x, b.w, b.w, o.w.toFloat(), n.w.toFloat(), o.marginX.toFloat(), 0f),
                y = it.y - b.y + Layout.reanchor(b.y, b.h, b.h, o.h.toFloat(), n.h.toFloat(), m, 0f),
            )
        }))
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

    /** dx/dy zählen ab Beginn der Geste, so löst sich ein eingerastetes Element beim Weiterziehen. */
    fun dragMove(dx: Float, dy: Float, threshold: Float) {
        val s = dragStart ?: return
        val (moving, others) = s.elements.partition { it.id in selection }
        if (moving.isEmpty()) return
        val b = Layout.bounds(moving.map { it.box })
        // Mindestens 1 mm bleibt sichtbar, damit nichts verloren geht.
        val nx = (b.x + dx).coerceIn(8 - b.w, s.w - 8f)
        val ny = (b.y + dy).coerceIn(8 - b.h, s.h - 8f)
        val snap = if (snapping) Layout.snapMove(
            b.copy(x = nx, y = ny), others.map { it.box }, s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginDots.toFloat(), threshold,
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
            s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginDots.toFloat(), threshold,
        ) else Snap(0f, 0f, emptyList())
        w += snap.dx; h += snap.dy
        val factor = max(w / e.w, h / e.h)
        val odd = e.rot % 2 != 0
        val n = renderer.fitSize(when (e.kind) {
            Kind.TEXT -> if (e.boxed) e.copy(w = max(16f, w), h = max(10f, h)) else e.copy(size = (e.size * factor).coerceIn(6f, 400f), maxW = 0f, maxH = 0f)
            Kind.QR -> e.copy(maxW = e.w * factor)
            Kind.IMAGE -> e.copy(w = e.w * factor, h = e.h * factor)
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
            s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginDots.toFloat(), threshold,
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
            s.w.toFloat(), s.h.toFloat(), s.marginX.toFloat(), s.marginDots.toFloat(), threshold,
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

    /** Verwirft die laufende Geste. */
    fun cancelDrag() {
        doc = dragStart ?: return
        dragStart = null
        dragGuides = emptyList()
    }

    fun endDrag() {
        val s = dragStart ?: return
        dragStart = null
        dragGuides = emptyList()
        val d = doc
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
    val templateSize get() = roll ?: (doc.lengthMm to doc.tapeMm)

    fun loadTemplates(sizes: List<Pair<Int, Int>>) {
        val lang = str(R.string.lang)
        if (lang != templateLang) { templateLang = lang; templates = emptyMap() }
        val before = templateJob
        templateJob = viewModelScope.launch {
            before?.join()
            for (s in sizes) {
                if (s in templates || lang != templateLang) continue
                val list = withContext(Dispatchers.Default) { Templates.build(renderer, lang, s.first, s.second) }
                if (lang == templateLang) templates = templates + (s to list)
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

    fun export(uri: Uri, label: Exchange.Label) {
        viewModelScope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { Exchange.write(it, label, renderer.imageDir, fonts) }
                }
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

    fun saveAs(newName: String) {
        val clean = Library.cleanName(newName) ?: return
        runCatching { library.save(clean, doc) }
            .onSuccess { name = clean; this.clean = doc; message = str(R.string.saved_as, clean) }
            .onFailure { message = str(R.string.save_failed) }
        save()
    }

    /** Ersetzt das aktuelle Etikett; Ungespeichertes landet vorher unter „Letzte“. */
    private fun load(d: Doc, newName: String?) {
        if (dirty && doc.elements.isNotEmpty()) library.addRecent(doc)
        selection = emptyList()
        undo = emptyList(); redo = emptyList(); lastKey = null
        doc = d; clean = d; name = newName
        select(d.elements.firstOrNull { it.placeholder }?.id)
        printError = null
        screen = Screen.EDITOR
        save()
    }

    /** Etikett, dessen Maße nicht zur aktuellen Größe passen; wartet auf die Antwort im Dialog. */
    class Opening(val doc: Doc, val name: String?, val size: Pair<Int, Int>)

    var opening by mutableStateOf<Opening?>(null)
        private set

    private fun open(d: Doc, name: String?) {
        val r = onRoll(d)
        val length = if (roll != null && rollEndless) d.lengthMm else templateSize.first
        if (r.lengthMm == length && r.tapeMm == templateSize.second || d.elements.isEmpty()) load(r, name)
        else opening = Opening(d, name, length to templateSize.second)
    }

    /** [adapt] = null bricht ab. Angepasstes gilt als geändert, das Original bleibt bis zum Speichern erhalten. */
    fun finishOpening(adapt: Boolean?) {
        val o = opening ?: return
        opening = null
        if (adapt == null) return
        load(o.doc, o.name)
        if (adapt) change(null, onRoll(renderer.adapt(o.doc, o.size.first, o.size.second)))
    }

    fun openRecent(d: Doc) = open(d, null)
    fun openSaved(e: Library.Entry) = open(e.doc, e.name)
    fun openTemplate(t: Template) = load(onRoll(t.doc), null)
    fun openOwn(e: Library.Entry) = open(e.doc, null)

    /** Leeres Etikett in der Größe der eingelegten Rolle. */
    fun newDoc() = load(
        if (roll == null) Doc(doc.lengthMm, doc.tapeMm, doc.marginDots, endless = doc.endless, autoLength = doc.autoLength)
        else Doc(roll!!.first, roll!!.second, doc.marginDots, endless = rollEndless, autoLength = rollAuto), null)

    fun goHome() { selection = emptyList(); screen = Screen.HOME; save() }

    // ---- Eigene Drucker -----------------------------------------------------------------------

    /** Der gewählte Drucker; nur mit ihm besteht eine Verbindung. */
    var device by mutableStateOf(prefs.getString("addr", null)?.let { Found(it, prefs.getString("name", null) ?: it, 0) })
        private set
    /** Alle Drucker, die schon einmal gewählt wurden. */
    var printers by mutableStateOf(prefs.getString("printers", null).orEmpty().lines().mapNotNull { l ->
        l.split('\t').takeIf { it.size == 2 }?.let { (address, name) -> Found(address, name, 0) }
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
        for (k in listOf("rollE", "rollA", "wasEndless")) if (prefs.contains(k)) putBoolean(own(k, d), prefs.getBoolean(k, false))
    }

    /** Baugleiche Drucker melden denselben Namen, dann hilft das Ende der Adresse. */
    fun printerName(d: Found) =
        if (printers.any { it.name == d.name && it.address != d.address }) "${d.name} (${d.address.takeLast(5)})" else d.name

    /** Zuletzt eingelegtes Papier eines Druckers. */
    fun paperOf(d: Found?): Paper? = prefs.getInt(own("rollL", d), 0).takeIf { it > 0 }?.let {
        Paper(it, prefs.getInt(own("rollT", d), 12), prefs.getBoolean(own("rollE", d), false), prefs.getBoolean(own("rollA", d), false))
    }

    // ---- Eingelegte Rolle ---------------------------------------------------------------------

    /** Der D30 kann die Etikettmaße nicht melden, deshalb merkt sich die App die zuletzt bestätigten. */
    var rollPaper by mutableStateOf(paperOf(device))
        private set
    val roll get() = rollPaper?.let { it.lengthMm to it.tapeMm }
    val rollEndless get() = rollPaper?.endless == true
    private val rollAuto get() = rollPaper?.autoLength == true

    private fun fitsRoll(d: Doc) = roll?.let { (l, t) -> d.tapeMm == t && (rollEndless || d.lengthMm == l) } == true
    val rollMatches get() = doc.endless == rollEndless && fitsRoll(doc)

    /** Übernimmt die Papierart der Rolle, wenn das Etikett von den Maßen her darauf passt. */
    private fun onRoll(d: Doc) =
        if (fitsRoll(d)) d.copy(endless = rollEndless, autoLength = rollEndless && d.autoLength) else d

    fun confirmRoll() = chooseRoll(doc.paper)

    /** Je Drucker zuletzt gemeldete Rolle (Barcode, gemessene Größe), damit eine Handauswahl bis zum Rollenwechsel gilt. */
    private val reported = mutableMapOf<String?, Pair<String?, Pair<Int, Int>?>>()

    /**
     * NIIMBOT meldet je nach Modell die Maße oder nur den Barcode der Rolle. Zum Barcode merkt sich die App die
     * bestätigte Größe; ist er neu, gilt die Rolle als unbekannt und der Druckdialog fragt nach.
     */
    private fun onRollReported(r: Niimbot.Roll) {
        val key = r.barcode to r.size
        if (reported.put(device?.address, key) == key) return
        val known = r.barcode?.let { prefs.getString("label@$it", null) }?.split("x")?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { it.size == 2 }?.let { (l, t) -> l to t }
        val size = known ?: r.size
        if (size != null) applyRoll(Paper(size.first, size.second))
        else if (r.barcode != null) { rollPaper = null; prefs.edit { remove(own("rollL")) } }
    }

    fun refreshRoll() { if (!printing) viewModelScope.launch { printer.refreshRoll() } }

    fun chooseRoll(p: Paper) {
        applyRoll(p)
        val barcode = printer.info.value.roll?.barcode
        if (barcode != null && !p.endless) prefs.edit { putString("label@$barcode", "${p.lengthMm}x${p.tapeMm}") }
    }

    private fun applyRoll(p: Paper) {
        rollPaper = p.copy(autoLength = p.endless && p.autoLength)
        prefs.edit {
            putInt(own("rollL"), p.lengthMm); putInt(own("rollT"), p.tapeMm)
            putBoolean(own("rollE"), p.endless); putBoolean(own("rollA"), p.endless && p.autoLength)
        }
    }

    fun adaptToRoll() {
        val (l, t) = roll ?: return
        change(null, onRoll(renderer.adapt(doc.copy(autoLength = false), if (rollEndless) doc.lengthMm else l, t)))
    }

    /** Leerer Vorschub nach dem Druck auf Endlosband in mm. */
    var feed by mutableStateOf(prefs.getInt(own("feed"), 5))
        private set

    fun chooseFeed(mm: Int) { feed = mm; prefs.edit { putInt(own("feed"), mm) } }

    val openPlaceholders get() = doc.elements.filter { it.placeholder }

    fun importImage(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val cr = getApplication<Application>().contentResolver
                    var bmp = if (Build.VERSION.SDK_INT >= 28) {
                        ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, uri)) { d, info, _ ->
                            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            val f = max(1f, max(info.size.width, info.size.height) / 1000f)
                            d.setTargetSize(max(1, (info.size.width / f).toInt()), max(1, (info.size.height / f).toInt()))
                        }
                    } else @Suppress("DEPRECATION") MediaStore.Images.Media.getBitmap(cr, uri)
                    val f = max(bmp.width, bmp.height) / 1000f
                    if (f > 1) bmp = Bitmap.createScaledBitmap(
                        bmp, max(1, (bmp.width / f).toInt()), max(1, (bmp.height / f).toInt()), true)
                    val name = "${UUID.randomUUID()}.png"
                    File(renderer.imageDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    name to bmp.width.toFloat() / bmp.height
                }
            }.onSuccess { (name, aspect) -> add(Kind.IMAGE, name, aspect) }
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
        if (printer.address.let { it == null || it == device?.address }) i.roll?.let(::onRollReported)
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
        if (printers.none { it.address == d.address }) storePrinters((printers + d).sortedBy { it.name })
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
        save()
        idleJob = viewModelScope.launch { delay(120_000); if (!printing) disconnect() }
    }

    fun onForeground() { idleJob?.cancel() }

    override fun onCleared() { printer.disconnect() }

    fun forgetPrinter() {
        val d = device ?: return
        disconnect()
        reported.remove(d.address)
        storePrinters(printers.filter { it.address != d.address })
        prefs.edit { for (k in listOf("rollL", "rollT", "rollE", "rollA", "feed", "wasEndless")) remove(own(k, d)) }
        select(printers.firstOrNull())
    }

    fun startScan() {
        stopScan()
        found = emptyList(); printError = null; scanning = true
        scanJob = viewModelScope.launch {
            try {
                withTimeoutOrNull(20_000) {
                    printer.scan().collect { f ->
                        found = (found.filter { it.address != f.address } + f)
                            .sortedBy { it.name }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printError = e.message
            }
            if (found.isEmpty() && printError == null)
                printError = str(R.string.none_found)
            scanning = false
        }
    }

    fun stopScan() { scanJob?.cancel(); scanJob = null; scanning = false }

    fun print(copies: Int) {
        if (!rollMatches || openPlaceholders.isNotEmpty() || doc.elements.isEmpty()) return
        val label = doc
        val now = ZonedDateTime.now()
        // Zählt das Etikett, ist jedes Exemplar ein eigenes Druckbild.
        val pages = List(if (hasCounter) copies else 1) { Layout.fitLength(renderer.resolve(label, now, it)) }
        if (pages.any { p -> p.elements.any { renderer.problem(it) != null } } && hasFields) {
            printError = str(R.string.field_unprintable)
            return
        }
        send(pages, if (hasCounter) 1 else copies) { countPrint() }
    }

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
            undo = undo.map { renderer.carry(it, old, new) }
            redo = redo.map { renderer.carry(it, old, new) }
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

    /** [onDone] folgt nach jeder fertig gedruckten Seite. */
    private fun send(pages: List<Doc>, copies: Int, onDone: () -> Unit) {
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
                pages.forEachIndexed { i, page ->
                    val data = renderer.raster(page, rotate180, offsetX, offsetY, skew, if (page.endless) feed * DOTS_PER_MM else 0)
                    printer.print(d, data, copies, mode, page.tapeMm) { progress = (i + it) / pages.size }
                    if (i == 0 && !page.endless && d.phomemo) prefs.edit { putBoolean(own("wasEndless"), false) }
                    onDone()
                }
                message = str(R.string.printed)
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
