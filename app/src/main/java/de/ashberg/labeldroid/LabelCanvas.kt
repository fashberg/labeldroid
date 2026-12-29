package de.ashberg.labeldroid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LibraryAddCheck
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Anfasser am ausgewählten Element. */
private enum class Handle { SIZE, HEIGHT, WIDTH, ANGLE, START, END }

/**
 * Bildschirmposition der Anfasser: bei Linien die beiden Enden, sonst Größe an der Ecke unten rechts, Winkel oben links, bei Texten Höhe unter der Unterkante und Breite rechts.
 * In [area] bleiben sie erreichbar; vergrößert ist es null, dann lässt sich der Ausschnitt verschieben.
 */
private fun handles(e: Element, origin: Offset, scale: Float, dp: Float, area: Size?): Map<Handle, Offset> {
    val center = origin + Offset(e.frame.cx, e.frame.cy) * scale
    fun at(x: Float, y: Float, deg: Float) = (center + Layout.turn(x, y, deg).let { Offset(it.first, it.second) })
        .let { if (area == null) it else Offset(it.x.coerceIn(10 * dp, maxOf(10 * dp, area.width - 10 * dp)), it.y.coerceIn(10 * dp, maxOf(10 * dp, area.height - 10 * dp))) }
    val w = e.w * scale / 2
    val h = e.h * scale / 2
    if (e.kind == Kind.LINE) return (if (e.rot % 2 == 0) w else h).let { half ->
        mapOf(Handle.START to at(-half, 0f, e.rot * 90 + e.tilt), Handle.END to at(half, 0f, e.rot * 90 + e.tilt))
    }
    return buildMap {
        put(Handle.SIZE, at(w, h, e.tilt))
        put(Handle.ANGLE, at(-w - 6 * dp, -h - 6 * dp, e.tilt))
        if (e.kind == Kind.TEXT && !e.isSymbol) {
            put(Handle.HEIGHT, at(0f, (if (e.rot % 2 == 0) h else w) + 9 * dp, e.rot * 90 + e.tilt))
            put(Handle.WIDTH, at((if (e.rot % 2 == 0) w else h) + 9 * dp, 0f, e.rot * 90 + e.tilt))
        }
    }
}

/** Knopf an der Tabelle, der vor [at] eine Zeile oder Spalte einfügt. */
private class Plus(val row: Boolean, val at: Int, val pos: Offset)

/** Über den Kanten der gewählten Zellen für Spalten, rechts daneben für Zeilen. */
private fun pluses(e: Element, range: CellRange, origin: Offset, scale: Float, dp: Float, area: Size?): List<Plus> {
    val t = e.table ?: return emptyList()
    val r = t.whole(range)
    val iw = (if (e.rot % 2 == 0) e.w else e.h) * scale
    val ih = (if (e.rot % 2 == 0) e.h else e.w) * scale
    val center = origin + Offset(e.frame.cx, e.frame.cy) * scale
    fun at(x: Float, y: Float) = (center + Layout.turn(x - iw / 2, y - ih / 2, e.rot * 90 + e.tilt).let { Offset(it.first, it.second) })
        .let { if (area == null) it else Offset(it.x.coerceIn(10 * dp, maxOf(10 * dp, area.width - 10 * dp)), it.y.coerceIn(10 * dp, maxOf(10 * dp, area.height - 10 * dp))) }
    val xs = t.stops(t.cols, iw); val ys = t.stops(t.rows, ih)
    return (if (t.cols.size < Table.MAX) listOf(r.left, r.right + 1).map { Plus(false, it, at(xs[it], -24 * dp)) } else emptyList()) +
        if (t.rows.size < Table.MAX) listOf(r.top, r.bottom + 1).map { Plus(true, it, at(iw + 24 * dp, ys[it])) } else emptyList()
}

private const val MAX_ZOOM = 10f

/**
 * Zwei Finger vergrößern und verschieben den Ausschnitt; vergrößert verschiebt ihn auch ein Finger auf freier Fläche.
 * Doppeltippen auf einen Text führt in sein Eingabefeld. Beim Verschieben liegen oben und links Lineale.
 */
@Composable
fun LabelCanvas(vm: EditorViewModel, multi: Boolean, setMulti: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val doc = vm.doc
        // Beim Ziehen bleibt der Ausschnitt stehen, auch wenn dabei die Tastatur zugeht und mehr Platz wird.
        val view = remember { arrayOf(Size.Zero) }
        if (!vm.dragging || view[0] == Size.Zero) view[0] = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val (widthPx, heightPx) = view[0]
        // Mit offener Tastatur ist wenig Platz, dann entfallen Knöpfe und Angaben.
        val compact = heightPx < with(density) { 190.dp.toPx() }
        val side = with(density) { 28.dp.toPx() }
        val top = with(density) { (if (compact) 28.dp else 56.dp).toPx() }
        val bottom = with(density) { (if (compact) 12.dp else 36.dp).toPx() }
        val fit = minOf((widthPx - 2 * side) / doc.paperW, (heightPx - top - bottom) / doc.paperH).coerceAtLeast(0.1f)
        var zoom by remember { mutableFloatStateOf(1f) }
        var moved by remember { mutableStateOf(Offset.Zero) }
        val scale = fit * zoom
        val shift = Offset(moved.x.coerceIn(widthPx * (1 - zoom), 0f), moved.y.coerceIn(heightPx * (1 - zoom), 0f))
        val paper = Offset((widthPx - doc.paperW * fit) / 2, top + (heightPx - top - bottom - doc.paperH * fit) / 2) * zoom + shift
        // Nullpunkt des bedruckbaren Bereichs in Bildschirmpixeln.
        val strip = Offset((doc.paperW - doc.w) / 2f, (doc.paperH - doc.h) / 2f)
        val origin = paper + strip * scale
        val ruler = vm.selected.isNotEmpty() && (vm.dragging || vm.pad)
        val measurer = rememberTextMeasurer()
        val rulerColors = MaterialTheme.colorScheme.run { Triple(surface.copy(alpha = 0.94f), onSurface, primary) }
        var lastTap by remember { mutableStateOf<Pair<Long, Long>?>(null) }

        val curScale by rememberUpdatedState(scale)
        val curOrigin by rememberUpdatedState(origin)
        val curMulti by rememberUpdatedState(multi)
        val curShift by rememberUpdatedState(shift)
        val curBottom by rememberUpdatedState(paper.y + doc.paperH * scale)
        val haptic = LocalHapticFeedback.current
        LaunchedEffect(vm.guides) {
            if (vm.guides.isNotEmpty()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        LaunchedEffect(vm.overTrash) { if (vm.overTrash) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        val accent = MaterialTheme.colorScheme.run { if (vm.overTrash) error else primary }
        val onAccent = MaterialTheme.colorScheme.onPrimary
        val bitmap = vm.bitmap
        val description = if (vm.inches) stringResource(R.string.label_desc_in, Units.number(doc.lengthMm), Units.number(doc.tapeMm)) else stringResource(R.string.label_desc, doc.lengthMm, doc.tapeMm)

        Canvas(
            Modifier.fillMaxSize().clipToBounds()
                .semantics { contentDescription = description }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        /** Läuft, bis alle Finger oben sind. */
                        suspend fun AwaitPointerEventScope.pinch() {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.none { it.pressed }) return
                                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                                    val c = event.calculateCentroid(useCurrent = false)
                                    val next = (zoom * event.calculateZoom()).let { if (it < 1.03f) 1f else minOf(it, MAX_ZOOM) }
                                    moved = c + event.calculatePan() - (c - curShift) * (next / zoom)
                                    zoom = next
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                        val p = down.position
                        val q = (p - curOrigin) / curScale
                        val slop = 10.dp.toPx() / curScale
                        val hit = vm.hit(q.x, q.y, slop)
                        val single = vm.selected.singleOrNull()
                        val center = single?.let { curOrigin + Offset(it.frame.cx, it.frame.cy) * curScale } ?: Offset.Zero
                        // Bei kleinen Elementen bleibt die Mitte zum Verschieben frei.
                        val handle = single?.let { handles(it, curOrigin, curScale, density.density, if (zoom > 1f) null else Size(size.width.toFloat(), size.height.toFloat())) }
                            ?.mapValues { (it.value - p).getDistance() }?.minByOrNull { it.value }
                            ?.takeIf { it.value < 22.dp.toPx() && it.value < (center - p).getDistance() }?.key
                        val area = if (zoom > 1f) null else Size(size.width.toFloat(), size.height.toFloat())
                        val plus = vm.table?.let { pluses(it, vm.cells, curOrigin, curScale, density.density, area) }?.minByOrNull { (it.pos - p).getDistance() }
                            ?.takeIf { (it.pos - p).getDistance().let { d -> d < 18.dp.toPx() && (handle == null || d < (handles(single!!, curOrigin, curScale, density.density, area).getValue(handle) - p).getDistance()) } }
                        val inTable = plus == null && handle == null && hit != null && hit == vm.table?.id
                        val border = if (inTable) vm.borderAt(q.x, q.y, 12.dp.toPx() / curScale) else null
                        val resize = handle != null || plus != null
                        // Ein bereits gewähltes Element behält beim Ziehen Vorrang.
                        val onSelected = vm.selected.any {
                            vm.covers(it, q.x, q.y, slop)
                        }

                        var held = false
                        var addedByHold = false
                        var up = false
                        var pinched = false
                        fun PointerInputChange.beyondSlop() = (position - p).getDistance() > viewConfiguration.touchSlop
                        suspend fun AwaitPointerEventScope.awaitDragOrUp(): PointerInputChange? {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } >= 2) { pinched = true; return null }
                                val c = event.changes.firstOrNull { it.id == down.id } ?: return null
                                if (!c.pressed) { up = true; return null }
                                if (c.beyondSlop()) return c
                            }
                        }
                        var start = try {
                            withTimeout(viewConfiguration.longPressTimeoutMillis) { awaitDragOrUp() }
                        } catch (_: PointerEventTimeoutCancellationException) {
                            held = true
                            // Halten nimmt sofort dazu; abgewählt wird erst beim Loslassen ohne Ziehen.
                            if (!resize && hit != null && hit !in vm.selection) { vm.toggle(hit); addedByHold = true }
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            awaitDragOrUp()
                        }
                        if (pinched) { if (addedByHold && hit != null) vm.toggle(hit); pinch(); return@awaitEachGesture }
                        if (start == null) {
                            // Der zweite Tipp trifft bei kleinen Texten leicht einen Anfasser.
                            val twice = up && !held && !curMulti && hit != null && lastTap.let { it != null && it.first == hit && down.uptimeMillis - it.second < 400 }
                            lastTap = if (up && !held && hit != null && !twice) hit to down.uptimeMillis else null
                            if (up && plus != null) vm.insertCells(plus.row, plus.at)
                            else if (twice) { vm.pickCell(q.x, q.y); vm.editText(hit) }
                            else if (up && !resize) when {
                                // In der gewählten Tabelle geht es um Zellen: Halten oder die Mehrfachauswahl nimmt weitere dazu.
                                inTable && (held || curMulti) -> vm.pickCell(q.x, q.y, true)
                                held -> if (!addedByHold && hit != null) vm.toggle(hit)
                                curMulti -> hit?.let { vm.toggle(it) }
                                else -> { vm.select(hit); vm.pickCell(q.x, q.y) }
                            }
                            return@awaitEachGesture
                        }
                        if (plus != null) return@awaitEachGesture
                        if (inTable && (held || curMulti)) {
                            vm.pickCell(q.x, q.y)
                            while (true) {
                                val c = start ?: return@awaitEachGesture
                                val o = (c.position - curOrigin) / curScale
                                vm.pickCell(o.x, o.y, true); c.consume()
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } >= 2) { pinch(); return@awaitEachGesture }
                                start = event.changes.firstOrNull { it.id == down.id && it.pressed }
                            }
                        }
                        if (!resize && !onSelected) {
                            if (hit == null) {
                                // Freie Fläche: Ausschnitt verschieben.
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) { pinch(); return@awaitEachGesture }
                                    val c = event.changes.firstOrNull { it.id == down.id && it.pressed } ?: return@awaitEachGesture
                                    if (zoom > 1f) { moved = curShift + c.position - c.previousPosition; c.consume() }
                                }
                            }
                            if (!curMulti) vm.select(hit) else if (!addedByHold) vm.toggle(hit)
                        }
                        // Ab der Slop-Grenze zählen, damit das Element nicht springt.
                        val from = start.position
                        val threshold = 7.dp.toPx() / curScale
                        vm.beginDrag()
                        var dropped = false
                        try {
                            while (start != null && start.pressed) {
                                val d = (start.position - from) / curScale
                                when (handle) {
                                    Handle.SIZE -> vm.dragResize(d.x, d.y, threshold)
                                    Handle.HEIGHT -> vm.dragHeight(d.x, d.y, threshold)
                                    Handle.WIDTH -> vm.dragWidth(d.x, d.y, threshold)
                                    Handle.START, Handle.END -> vm.dragLineEnd(handle == Handle.START, d.x, d.y, threshold)
                                    Handle.ANGLE -> {
                                        fun angle(o: Offset) = Math.toDegrees(kotlin.math.atan2((o - center).y, (o - center).x).toDouble()).toFloat()
                                        vm.dragRotate(angle(start.position) - angle(from))
                                    }
                                    null -> if (border != null) vm.dragBorder(border, d.x, d.y) else {
                                        vm.dragMove(d.x, d.y, threshold)
                                        // Unterhalb des Etiketts oder ganz aus dem Bild heraus.
                                        vm.overTrash = start.position.y > maxOf(size.height - 56.dp.toPx(), minOf(curBottom, size.height.toFloat()))
                                    }
                                }
                                start.consume()
                                val event = awaitPointerEvent()
                                // Der zweite Finger kommt oft einen Moment später: Dann war keine Verschiebung gemeint.
                                if (event.changes.count { it.pressed } >= 2 && event.changes.first().uptimeMillis - down.uptimeMillis < 400) {
                                    vm.cancelDrag(); pinched = true; break
                                }
                                start = event.changes.firstOrNull { it.id == down.id }
                            }
                            dropped = start != null
                        } finally {
                            vm.endDrag(dropped)
                        }
                        if (pinched) pinch()
                    }
                },
        ) {
            val paperSize = Size(doc.paperW * scale, doc.paperH * scale)
            val radius = CornerRadius(8 * scale)
            // Grau bleiben die Streifen, die der Druckkopf nicht erreicht.
            val gray = if (strip == Offset.Zero) Color.White else Color(0xFFDDDDDD)
            val oval = Path().apply { if (doc.round) addOval(Rect(paper, paperSize)) }
            if (doc.round) {
                drawPath(oval, gray)
                clipPath(oval) { drawRect(Color.White, origin, Size(doc.w * scale, doc.h * scale)) }
            } else {
                drawRoundRect(gray, paper, paperSize, radius)
                if (strip != Offset.Zero) drawRect(Color.White, origin, Size(doc.w * scale, doc.h * scale))
            }
            drawImage(
                bitmap.asImageBitmap(),
                dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                dstSize = IntSize((doc.w * scale).roundToInt(), (doc.h * scale).roundToInt()),
                filterQuality = FilterQuality.None,
                blendMode = androidx.compose.ui.graphics.BlendMode.Multiply,
            )
            if (doc.round) drawPath(oval, Color(0xFF999999), style = Stroke(1.dp.toPx())) else drawRoundRect(Color(0xFF999999), paper, paperSize, radius, Stroke(1.dp.toPx()))
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            if (doc.marginDots > 0) {
                val m = doc.marginY.toFloat()
                val mx = doc.marginX.toFloat()
                if (doc.round) (doc.marginDots * scale).let {
                    drawOval(Color(0x88999999), paper + Offset(it, it), Size(paperSize.width - 2 * it, paperSize.height - 2 * it), style = Stroke(1.dp.toPx(), pathEffect = dash))
                } else drawRect(Color(0x55999999), origin + Offset(mx, m) * scale,
                    Size((doc.w - 2 * mx) * scale, (doc.h - 2 * m) * scale), style = Stroke(1.dp.toPx(), pathEffect = dash))
            }
            // Noch nicht ausgefüllte Vorlagenfelder
            for (e in vm.openPlaceholders) {
                val g = 2 * scale
                rotate(e.tilt, origin + Offset(e.frame.cx, e.frame.cy) * scale) {
                    drawRoundRect(Color(0x40FF9800), origin + Offset(e.x, e.y) * scale - Offset(g, g),
                        Size(e.w * scale + 2 * g, e.h * scale + 2 * g), CornerRadius(3 * scale))
                }
            }
            vm.selected.forEachIndexed { i, e ->
                val tl = origin + Offset(e.x, e.y) * scale
                val g = 2.dp.toPx()
                // Das Referenzelement ist durchgezogen, weitere gestrichelt.
                rotate(e.tilt, origin + Offset(e.frame.cx, e.frame.cy) * scale) {
                    drawRect(accent, tl - Offset(g, g), Size(e.w * scale + 2 * g, e.h * scale + 2 * g),
                        style = Stroke(2.dp.toPx(), pathEffect = if (i == 0) null else dash))
                }
            }
            vm.table?.let { e ->
                val t = e.table ?: return@let
                val iw = if (e.rot % 2 == 0) e.w else e.h
                val ih = if (e.rot % 2 == 0) e.h else e.w
                val r = t.whole(vm.cells)
                val xs = t.stops(t.cols, iw); val ys = t.stops(t.rows, ih)
                val center = origin + Offset(e.frame.cx, e.frame.cy) * scale
                rotate(e.rot * 90 + e.tilt, center) {
                    val from = center + Offset(xs[r.left] - iw / 2, ys[r.top] - ih / 2) * scale
                    val box = Size((xs[r.right + 1] - xs[r.left]) * scale, (ys[r.bottom + 1] - ys[r.top]) * scale)
                    drawRect(accent.copy(alpha = 0.22f), from, box); drawRect(accent, from, box, style = Stroke(1.5.dp.toPx()))
                }
                if (!vm.dragging) for (b in pluses(e, vm.cells, origin, scale, 1.dp.toPx(), if (zoom > 1f) null else size)) {
                    val u = 1.dp.toPx()
                    drawCircle(Color.White, 9.5f * u, b.pos); drawCircle(accent, 9.5f * u, b.pos, style = Stroke(1.5f * u))
                    drawLine(accent, b.pos - Offset(4.5f * u, 0f), b.pos + Offset(4.5f * u, 0f), 2 * u); drawLine(accent, b.pos - Offset(0f, 4.5f * u), b.pos + Offset(0f, 4.5f * u), 2 * u)
                }
            }
            vm.selected.singleOrNull()?.let { e ->
                val u = 1.dp.toPx()
                for ((kind, p) in handles(e, origin, scale, u, if (zoom > 1f) null else size)) {
                    val r = if (kind == Handle.SIZE || kind == Handle.START || kind == Handle.END) 7 * u else 9 * u
                    drawCircle(Color.White, r + 1.5f * u, p)
                    drawCircle(accent, r, p)
                    val line = Stroke(1.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    if (kind == Handle.HEIGHT || kind == Handle.WIDTH) rotate(e.rot * 90 + e.tilt + if (kind == Handle.WIDTH) 90 else 0, p) { // Doppelpfeil
                        drawPath(Path().apply {
                            moveTo(p.x, p.y - 5 * u); lineTo(p.x, p.y + 5 * u)
                            for (s in listOf(-1, 1)) { moveTo(p.x - 2.6f * u, p.y + s * 2.4f * u); lineTo(p.x, p.y + s * 5 * u); lineTo(p.x + 2.6f * u, p.y + s * 2.4f * u) }
                        }, onAccent, style = line)
                    }
                    if (kind == Handle.ANGLE) { // Kreispfeil
                        val a = 4.2f * u
                        drawArc(onAccent, -50f, 280f, false, p - Offset(a, a), Size(2 * a, 2 * a), style = line)
                        val tip = p + Layout.turn(a, 0f, -50f).let { Offset(it.first, it.second) }
                        drawPath(Path().apply { moveTo(tip.x - 3 * u, tip.y - 0.4f * u); lineTo(tip.x + 0.4f * u, tip.y + 0.4f * u); lineTo(tip.x + 0.6f * u, tip.y - 3 * u) }, onAccent, style = line)
                    }
                }
            }
            for (gl in vm.guides) {
                val c = Color(0xFFE91E63)
                if (gl.vertical) (origin.x + gl.pos * scale).let {
                    drawLine(c, Offset(it, 0f), Offset(it, size.height), 1.5.dp.toPx())
                } else (origin.y + gl.pos * scale).let {
                    drawLine(c, Offset(0f, it), Offset(size.width, it), 1.5.dp.toPx())
                }
            }
            if (ruler) {
                val b = Layout.bounds(vm.selected.map { it.box })
                ruler(measurer, false, paper.x, doc.paperW, scale, strip.x + b.x, strip.x + b.r, vm.inches, rulerColors)
                ruler(measurer, true, paper.y, doc.paperH, scale, strip.y + b.y, strip.y + b.b, vm.inches, rulerColors)
            }
        }
        if (ruler) {
            val b = Layout.bounds(vm.selected.map { it.box })
            fun length(dots: Float) = Units.length(dots / DOTS_PER_MM)
            Badge(stringResource(R.string.position_is, length(strip.x + b.x), length(strip.y + b.y)), Modifier.align(Alignment.TopEnd).padding(top = 20.dp))
            // Hier losgelassen, ist das Element weg.
            if (vm.moving) Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(if (vm.overTrash) 60.dp else 46.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.run { if (vm.overTrash) error else errorContainer }), Alignment.Center,
            ) {
                Icon(Icons.Default.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.run { if (vm.overTrash) onError else onErrorContainer })
            }
        } else if (!compact) {
            Badge(stringResource(R.string.print_area, doc.head, Units.length(doc.head / DOTS_PER_MM)), Modifier.align(Alignment.BottomStart))
            Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                if (zoom > 1f) Hint(stringResource(R.string.zoom_reset)) {
                    FilledTonalIconButton({ zoom = 1f; moved = Offset.Zero }) { Icon(Icons.Default.ZoomOutMap, stringResource(R.string.zoom_reset)) }
                }
                if (vm.selected.isNotEmpty()) Hint(stringResource(R.string.delete)) {
                    FilledTonalIconButton({ vm.delete() }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                }
                ViewToggle(vm.snapping, Symbols.Magnet, R.string.snap, R.string.hint_snap) { vm.toggleSnapping() }
                ViewToggle(multi, Icons.Default.LibraryAddCheck, R.string.multi, R.string.hint_multi) { setMulti(!multi) }
                val lying = doc.paperW >= doc.paperH
                val turn = if (lying) R.string.view_upright else R.string.view_flat
                // Ein Kreis sieht in beiden Lagen gleich aus.
                if (!doc.round || doc.paperW != doc.paperH) Hint(stringResource(R.string.hint_turn, stringResource(turn))) {
                    FilledTonalIconButton({ zoom = 1f; moved = Offset.Zero; vm.turnView() }) {
                        Icon(if (lying) Symbols.TurnUpright else Symbols.TurnFlat, stringResource(turn))
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewToggle(on: Boolean, icon: ImageVector, label: Int, hint: Int, toggle: () -> Unit) = Hint(stringResource(hint)) {
    FilledTonalIconToggleButton(on, { toggle() }) { Icon(icon, stringResource(label)) }
}

@Composable
private fun Badge(text: String, modifier: Modifier) = Surface(modifier.padding(8.dp), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surface) {
    Text(text, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
}

/** Schritte des Lineals in Punkten: feinster Strich und Beschriftung, passend zur Vergrößerung. */
internal fun rulerSteps(pxPerDot: Float, dp: Float, inches: Boolean): Pair<Float, Float> {
    val unit = if (inches) 25.4f * DOTS_PER_MM else DOTS_PER_MM.toFloat()
    val steps = if (inches) listOf(1 / 64f, 1 / 32f, 1 / 16f, 1 / 8f, 1 / 4f, 1 / 2f, 1f, 2f) else listOf(0.1f, 0.5f, 1f, 5f, 10f, 50f)
    val labels = if (inches) listOf(1 / 16f, 1 / 8f, 1 / 4f, 1 / 2f, 1f, 2f) else listOf(0.5f, 1f, 5f, 10f, 20f, 50f)
    fun first(l: List<Float>, room: Float) = l.firstOrNull { it * unit * pxPerDot >= room * dp } ?: l.last()
    val label = first(labels, if (inches) 34f else 26f)
    // Striche teilen den Abstand der Beschriftung immer ohne Rest.
    val tick = steps.filter { it <= label && (label / it).let { n -> kotlin.math.abs(n - n.roundToInt()) < 0.01f } }.let { l -> first(l, 4.5f) }
    return tick * unit to label * unit
}

/** Beschriftung bei [dots] Abstand vom Etikettrand: Millimeter oder Zoll als Bruch. */
internal fun rulerText(dots: Float, inches: Boolean): String {
    if (!inches) return (dots / DOTS_PER_MM * 2).roundToInt().let { if (it % 2 == 0) "${it / 2}" else "%.1f".format(it / 2f) }
    var n = (dots / DOTS_PER_MM / 25.4f * 16).roundToInt()
    var of = 16
    while (of > 1 && n % 2 == 0) { n /= 2; of /= 2 }
    if (of == 1) return "$n"
    return (if (n > of) "${n / of} " else "") + "${n % of}/$of"
}

/** Lineal am oberen oder linken Rand; der Bereich [from] bis [to] der Auswahl ist hervorgehoben. */
private fun DrawScope.ruler(
    measurer: TextMeasurer, vertical: Boolean, zero: Float, length: Int, scale: Float, from: Float, to: Float, inches: Boolean,
    colors: Triple<Color, Color, Color>,
) {
    val (back, ink, accent) = colors
    val thick = 24.dp.toPx()
    val long = if (vertical) size.height else size.width
    fun at(a: Float, b: Float) = if (vertical) Offset(b, a) else Offset(a, b)
    drawRect(back, Offset.Zero, if (vertical) Size(thick, long) else Size(long, thick))
    val a = zero + from * scale
    val b = zero + to * scale
    drawRect(accent.copy(alpha = 0.25f), at(a, 0f), if (vertical) Size(thick, b - a) else Size(b - a, thick))
    val (tick, label) = rulerSteps(scale, density, inches)
    val every = (label / tick).roundToInt()
    val first = maxOf(0, kotlin.math.ceil(-zero / scale / tick).toInt())
    val last = minOf((length / tick + 0.01f).toInt(), ((long - zero) / scale / tick).toInt())
    for (i in first..last) {
        val pos = zero + i * tick * scale
        val named = i % every == 0
        val len = (if (named) 9 else if (every % 2 == 0 && i % (every / 2) == 0) 7 else 4).dp.toPx()
        drawLine(ink, at(pos, thick - len), at(pos, thick), 1.dp.toPx())
        if (!named) continue
        val t = measurer.measure(rulerText(i * tick, inches), TextStyle(ink, 9.sp))
        val x = if (vertical) 1.dp.toPx() else pos + 2.dp.toPx()
        val y = if (vertical) pos + 1.dp.toPx() else 1.dp.toPx()
        drawText(t, topLeft = Offset(x, y))
    }
    for (p in listOf(a, b)) drawLine(accent, at(p, 0f), at(p, thick), 2.dp.toPx())
    if (vertical) drawRect(back, Offset.Zero, Size(thick, thick))
}
