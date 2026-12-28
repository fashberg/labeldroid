package de.ashberg.labeldroid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Anfasser am ausgewählten Element. */
private enum class Handle { SIZE, HEIGHT, WIDTH, ANGLE }

/**
 * Bildschirmposition der Anfasser: Größe an der Ecke unten rechts, Winkel oben links, bei Texten Höhe unter der Unterkante und Breite rechts.
 * In [area] bleiben sie erreichbar; vergrößert ist es null, dann lässt sich der Ausschnitt verschieben.
 */
private fun handles(e: Element, origin: Offset, scale: Float, dp: Float, area: Size?): Map<Handle, Offset> {
    val center = origin + Offset(e.frame.cx, e.frame.cy) * scale
    fun at(x: Float, y: Float, deg: Float) = (center + Layout.turn(x, y, deg).let { Offset(it.first, it.second) })
        .let { if (area == null) it else Offset(it.x.coerceIn(10 * dp, maxOf(10 * dp, area.width - 10 * dp)), it.y.coerceIn(10 * dp, maxOf(10 * dp, area.height - 10 * dp))) }
    val w = e.w * scale / 2
    val h = e.h * scale / 2
    return buildMap {
        put(Handle.SIZE, at(w, h, e.tilt))
        put(Handle.ANGLE, at(-w - 6 * dp, -h - 6 * dp, e.tilt))
        if (e.kind == Kind.TEXT && !e.isSymbol) {
            put(Handle.HEIGHT, at(0f, (if (e.rot % 2 == 0) h else w) + 9 * dp, e.rot * 90 + e.tilt))
            put(Handle.WIDTH, at((if (e.rot % 2 == 0) w else h) + 9 * dp, 0f, e.rot * 90 + e.tilt))
        }
    }
}

private const val MAX_ZOOM = 10f

/** Zwei Finger vergrößern und verschieben den Ausschnitt; vergrößert verschiebt ihn auch ein Finger auf freier Fläche. */
@Composable
fun LabelCanvas(vm: EditorViewModel, multi: Boolean, maxHeight: Dp, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val doc = vm.doc
        val pad = with(density) { 20.dp.toPx() }
        val widthPx = constraints.maxWidth.toFloat()
        val fit = minOf(
            (widthPx - 2 * pad) / doc.w,
            (with(density) { maxHeight.toPx() } - 2 * pad) / doc.tapeDots,
        ).coerceAtLeast(0.1f)
        val fullHeight = doc.tapeDots * fit + 2 * pad
        var zoom by remember { mutableFloatStateOf(1f) }
        var moved by remember { mutableStateOf(Offset.Zero) }
        val scale = fit * zoom
        // Vergrößert nutzt die Fläche den Platz nach unten mit.
        val heightPx = minOf(fullHeight * zoom, maxOf(fullHeight, with(density) { maxHeight.toPx() }))
        val shift = Offset(moved.x.coerceIn(widthPx * (1 - zoom), 0f), moved.y.coerceIn(minOf(0f, heightPx - fullHeight * zoom), 0f))
        val paperTop = pad * zoom + shift.y
        // Nullpunkt des bedruckbaren Bereichs in Bildschirmpixeln.
        val origin = Offset((widthPx - doc.w * fit) / 2 * zoom + shift.x, paperTop + (doc.tapeDots - doc.h) / 2f * scale)

        val curScale by rememberUpdatedState(scale)
        val curOrigin by rememberUpdatedState(origin)
        val curMulti by rememberUpdatedState(multi)
        val curShift by rememberUpdatedState(shift)
        val haptic = LocalHapticFeedback.current
        LaunchedEffect(vm.guides) {
            if (vm.guides.isNotEmpty()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        val accent = MaterialTheme.colorScheme.primary
        val onAccent = MaterialTheme.colorScheme.onPrimary
        val bitmap = vm.bitmap
        val description = stringResource(R.string.label_desc, doc.lengthMm, doc.tapeMm)

        Canvas(
            Modifier.fillMaxWidth().height(with(density) { heightPx.toDp() }).clipToBounds()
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
                        val resize = handle != null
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
                            if (up && !resize) when {
                                held -> if (!addedByHold && hit != null) vm.toggle(hit)
                                curMulti -> hit?.let { vm.toggle(it) }
                                else -> vm.select(hit)
                            }
                            return@awaitEachGesture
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
                        try {
                            while (start != null && start.pressed) {
                                val d = (start.position - from) / curScale
                                when (handle) {
                                    Handle.SIZE -> vm.dragResize(d.x, d.y, threshold)
                                    Handle.HEIGHT -> vm.dragHeight(d.x, d.y, threshold)
                                    Handle.WIDTH -> vm.dragWidth(d.x, d.y, threshold)
                                    Handle.ANGLE -> {
                                        fun angle(o: Offset) = Math.toDegrees(kotlin.math.atan2((o - center).y, (o - center).x).toDouble()).toFloat()
                                        vm.dragRotate(angle(start.position) - angle(from))
                                    }
                                    null -> vm.dragMove(d.x, d.y, threshold)
                                }
                                start.consume()
                                val event = awaitPointerEvent()
                                // Der zweite Finger kommt oft einen Moment später: Dann war keine Verschiebung gemeint.
                                if (event.changes.count { it.pressed } >= 2 && event.changes.first().uptimeMillis - down.uptimeMillis < 400) {
                                    vm.cancelDrag(); pinched = true; break
                                }
                                start = event.changes.firstOrNull { it.id == down.id }
                            }
                        } finally {
                            vm.endDrag()
                        }
                        if (pinched) pinch()
                    }
                },
        ) {
            val paper = Offset(origin.x, paperTop)
            val paperSize = Size(doc.w * scale, doc.tapeDots * scale)
            val radius = CornerRadius(8 * scale)
            drawRoundRect(Color.White, paper, paperSize, radius)
            if (doc.tapeDots > doc.h) { // Streifen, die der 12-mm-Druckkopf nicht erreicht
                val strip = (doc.tapeDots - doc.h) / 2f * scale
                drawRoundRect(Color(0xFFDDDDDD), paper, Size(paperSize.width, strip), CornerRadius(minOf(strip, radius.x)))
                drawRoundRect(Color(0xFFDDDDDD), Offset(paper.x, paper.y + paperSize.height - strip),
                    Size(paperSize.width, strip), CornerRadius(minOf(strip, radius.x)))
            }
            drawImage(
                bitmap.asImageBitmap(),
                dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                dstSize = IntSize((doc.w * scale).roundToInt(), (doc.h * scale).roundToInt()),
                filterQuality = FilterQuality.None,
                blendMode = androidx.compose.ui.graphics.BlendMode.Multiply,
            )
            drawRoundRect(Color(0xFF999999), paper, paperSize, radius, Stroke(1.dp.toPx()))
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            if (doc.marginDots > 0) {
                val m = doc.marginDots.toFloat()
                val mx = doc.marginX.toFloat()
                drawRect(Color(0x55999999), origin + Offset(mx, m) * scale,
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
            vm.selected.singleOrNull()?.let { e ->
                val u = 1.dp.toPx()
                for ((kind, p) in handles(e, origin, scale, u, if (zoom > 1f) null else size)) {
                    val r = if (kind == Handle.SIZE) 7 * u else 9 * u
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
        }
        if (zoom > 1f) FilledTonalIconButton({ zoom = 1f; moved = Offset.Zero }, Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            Icon(Icons.Default.ZoomOutMap, stringResource(R.string.zoom_reset))
        }
    }
}
