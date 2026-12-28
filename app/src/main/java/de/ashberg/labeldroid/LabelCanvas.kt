package de.ashberg.labeldroid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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

@Composable
fun LabelCanvas(vm: EditorViewModel, multi: Boolean, maxHeight: Dp, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val doc = vm.doc
        val pad = with(density) { 20.dp.toPx() }
        val widthPx = constraints.maxWidth.toFloat()
        val scale = minOf(
            (widthPx - 2 * pad) / doc.w,
            (with(density) { maxHeight.toPx() } - 2 * pad) / doc.tapeDots,
        ).coerceAtLeast(0.1f)
        val heightPx = doc.tapeDots * scale + 2 * pad
        // Nullpunkt des bedruckbaren Bereichs in Bildschirmpixeln.
        val origin = Offset((widthPx - doc.w * scale) / 2, pad + (doc.tapeDots - doc.h) / 2f * scale)

        val curScale by rememberUpdatedState(scale)
        val curOrigin by rememberUpdatedState(origin)
        val curMulti by rememberUpdatedState(multi)
        val haptic = LocalHapticFeedback.current
        LaunchedEffect(vm.guides) {
            if (vm.guides.isNotEmpty()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        val accent = MaterialTheme.colorScheme.primary
        val bitmap = vm.bitmap
        val description = stringResource(R.string.label_desc, doc.lengthMm, doc.tapeMm)

        Canvas(
            Modifier.fillMaxWidth().height(with(density) { heightPx.toDp() })
                .semantics { contentDescription = description }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val p = down.position
                        val q = (p - curOrigin) / curScale
                        val slop = 10.dp.toPx() / curScale
                        val hit = vm.hit(q.x, q.y, slop)
                        val single = vm.selected.singleOrNull()
                        val resize = single != null &&
                            (curOrigin + Offset(single.box.r, single.box.b) * curScale - p).getDistance() < 22.dp.toPx()
                        // Ein bereits gewähltes Element behält beim Ziehen Vorrang.
                        val onSelected = vm.selected.any {
                            q.x in it.x - slop..it.box.r + slop && q.y in it.y - slop..it.box.b + slop
                        }

                        var held = false
                        var addedByHold = false
                        var up = false
                        fun PointerInputChange.beyondSlop() = (position - p).getDistance() > viewConfiguration.touchSlop
                        suspend fun AwaitPointerEventScope.awaitDragOrUp(): PointerInputChange? {
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return null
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
                        if (start == null) {
                            if (up && !resize) when {
                                held -> if (!addedByHold && hit != null) vm.toggle(hit)
                                curMulti -> hit?.let { vm.toggle(it) }
                                else -> vm.select(hit)
                            }
                            return@awaitEachGesture
                        }
                        if (!resize && !onSelected) {
                            if (hit == null) return@awaitEachGesture
                            if (!curMulti) vm.select(hit) else if (!addedByHold) vm.toggle(hit)
                        }
                        // Ab der Slop-Grenze zählen, damit das Element nicht springt.
                        val from = start.position
                        val threshold = 7.dp.toPx() / curScale
                        vm.beginDrag()
                        try {
                            while (start != null && start.pressed) {
                                val d = (start.position - from) / curScale
                                if (resize) vm.dragResize(d.x, d.y, threshold) else vm.dragMove(d.x, d.y, threshold)
                                start.consume()
                                start = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            }
                        } finally {
                            vm.endDrag()
                        }
                    }
                },
        ) {
            val paper = Offset(origin.x, pad)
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
                drawRoundRect(Color(0x40FF9800), origin + Offset(e.x, e.y) * scale - Offset(g, g),
                    Size(e.w * scale + 2 * g, e.h * scale + 2 * g), CornerRadius(3 * scale))
            }
            vm.selected.forEachIndexed { i, e ->
                val tl = origin + Offset(e.x, e.y) * scale
                val g = 2.dp.toPx()
                // Das Referenzelement ist durchgezogen, weitere gestrichelt.
                drawRect(accent, tl - Offset(g, g), Size(e.w * scale + 2 * g, e.h * scale + 2 * g),
                    style = Stroke(2.dp.toPx(), pathEffect = if (i == 0) null else dash))
            }
            vm.selected.singleOrNull()?.let {
                val p = origin + Offset(it.box.r, it.box.b) * scale
                drawCircle(Color.White, 9.dp.toPx(), p)
                drawCircle(accent, 7.dp.toPx(), p)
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
    }
}
