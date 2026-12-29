package de.ashberg.labeldroid

import android.Manifest
import android.graphics.RectF
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

/** Ausschnitt einer Seite wählen und als Etikett übernehmen. */
@Composable
fun CutDialog(vm: EditorViewModel, s: Sheet) = FullScreen(stringResource(R.string.cut_title), { vm.closeSheet() }) {
    var sizes by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // Beim nächsten Auftrag kann dann eine Meldung direkt hierher führen.
    LaunchedEffect(s) { if (vm.sheetPrinted && Build.VERSION.SDK_INT >= 33 && !Inbox.mayNotify(ctx)) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    var ready by remember(s) { mutableIntStateOf(-1) }
    LaunchedEffect(s, s.page) { vm.guard { s.open(); ready = s.page } }
    LaunchedEffect(s, ready, s.crop, s.turn, s.paper, s.margin) {
        if (ready != s.page) return@LaunchedEffect
        // Kurz warten, falls gleich die nächste Änderung kommt; eine laufende Rechnung bricht dabei ab.
        delay(60); vm.guard { s.cut() }
    }

    Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
        // Erst mit dem Ergebnis steht fest, wie herum die Seite gezeigt wird.
        var shown by remember(s, s.page) { mutableStateOf(false) }
        LaunchedEffect(s.busy) { if (!s.busy) shown = true }
        s.preview?.takeIf { shown }?.let { Crop(s, it) } ?: CircularProgressIndicator()
    }
    if (s.pages > 1) Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        Action(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.page_x, s.page), s.page > 0) { s.page-- }
        Text(stringResource(R.string.page_x, s.page + 1) + " / ${s.pages}")
        Action(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.page_x, s.page + 2), s.page < s.pages - 1) { s.page++ }
    }
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val r = s.result
        Box(Modifier.size(110.dp, 150.dp), Alignment.Center) {
            if (r != null) {
                val image = remember(r) { Sheet.bitmap(r.image).asImageBitmap() }
                // Das ganze Etikett mit dem Inhalt darauf, sonst sähe man Hoch- und Querformat nicht.
                val d = remember(r) { s.label }
                Canvas(Modifier.aspectRatio(d.paperW.toFloat() / d.paperH).border(1.dp, MaterialTheme.colorScheme.outline, if (d.round) OvalShape else androidx.compose.ui.graphics.RectangleShape)
                    .background(Color.White, if (d.round) OvalShape else androidx.compose.ui.graphics.RectangleShape)) {
                    val k = size.width / d.paperW
                    val to = androidx.compose.ui.unit.IntSize((image.width * k).toInt(), (image.height * k).toInt())
                    drawImage(image, dstOffset = androidx.compose.ui.unit.IntOffset((size.width.toInt() - to.width) / 2, (size.height.toInt() - to.height) / 2), dstSize = to, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
                }
            }
            // Meist ist die Rechnung schneller fertig, als das Auge ein Flackern verzeiht.
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(s.busy) { slow = false; if (s.busy) { delay(400); slow = true } }
            if (slow) CircularProgressIndicator()
        }
        Column(Modifier.weight(1f)) {
            OutlinedButton({ sizes = true }, Modifier.fillMaxWidth()) { Text(paperName(s.paper)) }
            TextButton(s::turnPage, enabled = r != null) {
                Icon(Icons.AutoMirrored.Filled.RotateRight, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.cut_turn_page))
            }
            if (s.canTurnLabel) TextButton(s::turnLabel, enabled = r != null) {
                Icon(Icons.Default.ScreenRotation, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.cut_turn_label))
            }
            // Der alte Stand bleibt blass stehen, sonst spränge die Ansicht darüber.
            if (r != null) {
                val bad = r.readable < r.codes
                Text(if (r.codes == 0) stringResource(R.string.cut_none) else stringResource(if (bad) R.string.cut_bad else R.string.cut_codes, r.readable, r.codes),
                    color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, minLines = 2, modifier = Modifier.alpha(if (s.busy) 0.4f else 1f))
            }
        }
    }
    Button({ vm.finishSheet() }, Modifier.fillMaxWidth().padding(16.dp), enabled = s.result != null && !s.busy) { Text(stringResource(R.string.cut_apply)) }
    if (sizes) SizeDialog(vm, stringResource(R.string.label_size), s.paper, s.margin, { sizes = false }) { p, m -> s.paper = p; m?.let { s.margin = it }; s.turn = null }
}

/**
 * Seite mit verschiebbarem Rahmen: an Ecken und Kanten ziehen ändert ihn, in der Mitte verschiebt ihn im Ganzen. Zwei Finger
 * vergrößern und verschieben die Seite; vergrößert verschiebt sie auch ein Finger, wenn er neben dem Rahmen liegt oder dieser nicht ganz zu sehen ist.
 */
@Composable
private fun Crop(s: Sheet, flat: android.graphics.Bitmap) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val view = s.view
    val image = remember(flat) { flat.asImageBitmap() }
    val name = stringResource(R.string.cut_area)
    val color = MaterialTheme.colorScheme.primary
    val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
    val pageW = (if (view % 2 == 0) flat.width else flat.height).toFloat(); val pageH = (if (view % 2 == 0) flat.height else flat.width).toFloat()
    val base = Sheet.place(w, h, with(LocalDensity.current) { 20.dp.toPx() }, pageW, pageH)
    // Bleibt über Änderungen hinweg derselbe Zustand, sonst rechnete die laufende Gestenerkennung mit dem vorigen Rahmen.
    var now by remember(flat, view) { mutableStateOf(Sheet.turned(s.crop, view)) }
    LaunchedEffect(s.crop, view) { now = Sheet.turned(s.crop, view) }
    var zoom by remember(flat, view) { mutableFloatStateOf(1f) }
    var moved by remember(flat, view) { mutableStateOf(Offset.Zero) }
    fun shift() = Offset(moved.x.coerceIn(w * (1 - zoom), 0f), moved.y.coerceIn(h * (1 - zoom), 0f))
    /** Lage der Seite in der Ansicht. */
    fun page() = shift().let { RectF(base.left * zoom + it.x, base.top * zoom + it.y, base.right * zoom + it.x, base.bottom * zoom + it.y) }
    Canvas(Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = name }.pointerInput(s, flat, view, w, h) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val p = down.position; val old = now; val from = page()
            val near = 32.dp.toPx()
            val x0 = from.left + old.left * from.width(); val x1 = from.left + old.right * from.width()
            val y0 = from.top + old.top * from.height(); val y1 = from.top + old.bottom * from.height()
            val inX = p.x > x0 - near && p.x < x1 + near; val inY = p.y > y0 - near && p.y < y1 + near
            val l = inY && abs(p.x - x0) < min(near, (x1 - x0) / 3 + 1); val r = inY && !l && abs(p.x - x1) < min(near, (x1 - x0) / 3 + 1)
            val t = inX && abs(p.y - y0) < min(near, (y1 - y0) / 3 + 1); val b = inX && !t && abs(p.y - y1) < min(near, (y1 - y0) / 3 + 1)
            val edge = l || t || r || b
            // Ragt der Rahmen aus der Ansicht, sähe man sein Verschieben nicht; dann wandert die Seite.
            val whole = !edge && p.x in x0..x1 && p.y in y0..y1 && x0 >= 0 && y0 >= 0 && x1 <= w && y1 <= h
            var pinched = false; var dragged = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.none { it.pressed }) break
                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                    // Mit dem zweiten Finger war nicht der Rahmen gemeint.
                    if (!pinched) { pinched = true; now = old }
                    val c = event.calculateCentroid(useCurrent = false)
                    val next = (zoom * event.calculateZoom()).let { if (it < 1.03f) 1f else min(it, 8f) }
                    moved = c + event.calculatePan() - (c - shift()) * (next / zoom)
                    zoom = next
                } else if (!pinched) event.changes.firstOrNull { it.id == down.id && it.pressed }?.let { c ->
                    if (!dragged && (c.position - p).getDistance() < viewConfiguration.touchSlop) return@let
                    dragged = true
                    if (!edge && !whole) { moved = shift() + c.position - c.previousPosition; return@let }
                    val dx = (c.position.x - p.x) / from.width(); val dy = (c.position.y - p.y) / from.height(); val least = 0.04f
                    now = RectF(old).apply {
                        if (whole) offset(dx.coerceIn(-old.left, 1 - old.right), dy.coerceIn(-old.top, 1 - old.bottom))
                        if (l) left = (old.left + dx).coerceIn(0f, maxOf(0f, old.right - least))
                        if (t) top = (old.top + dy).coerceIn(0f, maxOf(0f, old.bottom - least))
                        if (r) right = (old.right + dx).coerceIn(min(1f, old.left + least), 1f)
                        if (b) bottom = (old.bottom + dy).coerceIn(min(1f, old.top + least), 1f)
                    }
                }
                event.changes.forEach { it.consume() }
            }
            if (now != old) s.crop = Sheet.turned(now, -view)
        }
    }) {
        val at = page()
        // Ohne gedrehte Kopie: Die Seite ist groß, und das Drehen hielte die Oberfläche an.
        withTransform({
            translate(at.centerX(), at.centerY()); rotate(90f * view, Offset.Zero)
            val k = at.width() / pageW; scale(k, k, Offset.Zero); translate(-flat.width / 2f, -flat.height / 2f)
        }) { drawImage(image, filterQuality = if (zoom > 3f) FilterQuality.None else FilterQuality.Medium) }
        val x = at.left + now.left * at.width(); val y = at.top + now.top * at.height(); val r = at.left + now.right * at.width(); val b = at.top + now.bottom * at.height()
        val shade = Color.Black.copy(alpha = 0.45f)
        drawRect(shade, Offset(at.left, at.top), Size(at.width(), y - at.top)); drawRect(shade, Offset(at.left, b), Size(at.width(), at.bottom - b))
        drawRect(shade, Offset(at.left, y), Size(x - at.left, b - y)); drawRect(shade, Offset(r, y), Size(at.right - r, b - y))
        drawRect(color, Offset(x, y), Size(r - x, b - y), style = Stroke(2.dp.toPx()))
        for (p in listOf(Offset(x, y), Offset(r, y), Offset(x, b), Offset(r, b))) { drawCircle(Color.White, 9.dp.toPx(), p); drawCircle(color, 7.dp.toPx(), p) }
        for (p in listOf(Offset((x + r) / 2, y), Offset((x + r) / 2, b), Offset(x, (y + b) / 2), Offset(r, (y + b) / 2))) { drawCircle(Color.White, 6.dp.toPx(), p); drawCircle(color, 4.5.dp.toPx(), p) }
    }
    if (zoom > 1f) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
        Hint(stringResource(R.string.zoom_reset)) { FilledTonalIconButton({ zoom = 1f; moved = Offset.Zero }) { Icon(Icons.Default.ZoomOutMap, stringResource(R.string.zoom_reset)) } }
    }
}
