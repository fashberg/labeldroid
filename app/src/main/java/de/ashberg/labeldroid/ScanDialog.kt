package de.ashberg.labeldroid

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Laufender Scan. [insert]: in das offene Etikett einfügen statt ein neues anzulegen. */
class Scan(val mode: Mode, val insert: Boolean) {
    enum class Mode { LABEL, SQUARE, STRIPES }

    /** Aufgenommenes oder gewähltes Foto; ohne Foto läuft die Kamera. */
    var photo by mutableStateOf<Bitmap?>(null)
    var outline by mutableStateOf(Outline.MIDDLE)
    var paper by mutableStateOf(Paper(40, 12))
    /** Papier von Hand gewählt; dann folgt es dem Umriss nicht mehr. */
    var chosen = false
    var busy by mutableStateOf(false)
    /** Ein vorhandenes Bild wird geladen; solange darf die Kamera nicht starten und nicht um Erlaubnis fragen. */
    var loading by mutableStateOf(false)
    var note by mutableStateOf<String?>(null)
}

/** Auswahl zwischen Kamera und vorhandenem Bild. */
@Composable
fun ScanMenu(vm: EditorViewModel, insert: Boolean, open: Boolean, close: () -> Unit) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> u?.let { vm.openScan(Scan.Mode.LABEL, insert, it) } }
    DropdownMenu(open, close) {
        DropdownMenuItem({ Text(stringResource(R.string.scan_camera)) }, { close(); vm.openScan(Scan.Mode.LABEL, insert) }, leadingIcon = { Icon(Icons.Default.PhotoCamera, null) })
        DropdownMenuItem({ Text(stringResource(R.string.scan_picture)) }, { close(); pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) })
    }
}

@Composable
fun ScanDialog(vm: EditorViewModel, s: Scan) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> u?.let { vm.scanPicture(it) } }
    val title = when (s.mode) { Scan.Mode.LABEL -> R.string.scan_label; Scan.Mode.SQUARE -> R.string.scan_qr; Scan.Mode.STRIPES -> R.string.scan_barcode }
    FullScreen(stringResource(title), { vm.closeScan() }, {
        if (!s.busy) Action(Icons.Default.PhotoLibrary, stringResource(R.string.scan_picture)) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }) {
        val photo = s.photo
        if (photo == null && !s.loading) Camera(vm, s) else if (photo != null && s.mode == Scan.Mode.LABEL) Adjust(vm, s, photo) else Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
    }
}

// ---- Kamera ------------------------------------------------------------------------------------

@Composable
private fun ColumnScope.Camera(vm: EditorViewModel, s: Scan) {
    val ctx = LocalContext.current
    fun allowed() = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var ok by remember { mutableStateOf(allowed()) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok = it; asked = true }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { if (!ok) ask.launch(Manifest.permission.CAMERA) }
    // Vielleicht wurde die Erlaubnis inzwischen in den Einstellungen erteilt.
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && allowed()) ok = true }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    if (ok) return Finder(vm, s)
    if (asked) Column(Modifier.fillMaxWidth().weight(1f).padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(Icons.Default.NoPhotography, null, Modifier.size(48.dp))
        Text(stringResource(R.string.camera_denied), textAlign = TextAlign.Center)
        Button({ runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) } }) { Text(stringResource(R.string.camera_settings)) }
    }
}

/** Helligkeit eines Kamerabilds, aufrecht gedreht und höchstens [edge] Punkte lang. */
private fun gray(p: ImageProxy, edge: Int): Gray {
    val plane = p.planes[0]; val step = max(1, max(p.width, p.height) / edge)
    val g = Gray(p.width / step, p.height / step)
    for (y in 0 until g.h) for (x in 0 until g.w) g.px[y * g.w + x] = plane.buffer.get(y * step * plane.rowStride + x * step * plane.pixelStride)
    return g.turned(p.imageInfo.rotationDegrees / 90)
}

@Composable
private fun ColumnScope.Finder(vm: EditorViewModel, s: Scan) {
    val ctx = LocalContext.current; val owner = LocalLifecycleOwner.current
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var seen by remember { mutableStateOf<Outline?>(null) }
    var failed by remember { mutableStateOf(false) }
    val control = remember {
        LifecycleCameraController(ctx).apply {
            fun size(w: Int, h: Int) = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                .setResolutionStrategy(ResolutionStrategy(android.util.Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS or if (s.mode == Scan.Mode.LABEL) CameraController.IMAGE_CAPTURE else 0)
            imageAnalysisResolutionSelector = size(1600, 1200); imageCaptureResolutionSelector = size(4080, 3072); previewResolutionSelector = size(1600, 1200)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        }
    }
    val torch by control.torchState.observeAsValue(TorchState.OFF)
    DisposableEffect(control, owner) {
        val worker = Executors.newSingleThreadExecutor(); val main = ContextCompat.getMainExecutor(ctx)
        var live = true
        // Nur das Ergebnis zweier Bilder gilt: Einzelne Lesefehler kommen bei Codes ohne Prüfziffer vor.
        var last: Code? = null; var missed = 0
        control.setImageAnalysisAnalyzer(worker) { p ->
            try {
                if (s.mode == Scan.Mode.LABEL) Finder.find(gray(p, Finder.EDGE)).let { o -> main.execute { if (o != null) { seen = o; missed = 0 } else if (++missed > 5) seen = null } }
                else {
                    val g = gray(p, 1600); val c = CodeReader.one(g, s.mode == Scan.Mode.SQUARE)
                    if (c != null) {
                        val a = c.area; fun spot(x: Int, y: Int) = Spot(x / g.w.toFloat(), y / g.h.toFloat())
                        // Strichcodes werden in einer einzigen Zeile gelesen; gezeigt wird ein schmaler Kasten darum.
                        val b = if (min(a.w, a.h) < g.h / 40) (g.h / 40).let { Area(a.x - it, a.y - it, a.w + 2 * it, a.h + 2 * it) } else a
                        val sure = last?.same(c) == true
                        main.execute { if (live) { seen = Outline(listOf(spot(b.x, b.y), spot(b.r, b.y), spot(b.r, b.b), spot(b.x, b.b)), false); missed = 0; if (sure) { live = false; vm.useCode(c) } } }
                    } else main.execute { if (++missed > 5) seen = null }
                    if (c != null) last = c
                }
            } catch (_: RuntimeException) { } finally { p.close() }
        }
        control.initializationFuture.addListener({
            if (!live) return@addListener
            runCatching { if (!control.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) control.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA; control.bindToLifecycle(owner) }.onFailure { failed = true }
        }, main)
        onDispose { live = false; control.clearImageAnalysisAnalyzer(); control.unbind(); worker.shutdown() }
    }
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), Alignment.Center) {
        // Genau das Format des Kamerabilds, damit der Rahmen ohne Umrechnung passt.
        Box(Modifier.aspectRatio(if (wide) 4f / 3 else 3f / 4, !wide).clipToBounds()) {
            AndroidView({ c -> PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FIT_CENTER; controller = control } }, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) { seen?.let { o -> outline(o, color) { Offset(it.x * size.width, it.y * size.height) } } }
        }
        if (failed) Text(stringResource(R.string.camera_failed), Modifier.padding(24.dp), Color.White, textAlign = TextAlign.Center)
        if (control.cameraInfo?.hasFlashUnit() == true || torch == TorchState.ON) Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            Hint(stringResource(R.string.torch)) { FilledTonalIconToggleButton(torch == TorchState.ON, { control.enableTorch(it) }) { Icon(if (torch == TorchState.ON) Icons.Default.FlashOn else Icons.Default.FlashOff, stringResource(R.string.torch)) } }
        }
    }
    Text(stringResource(if (s.mode == Scan.Mode.LABEL) R.string.scan_hint else R.string.scan_hint_code), Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
    s.note?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp), MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
    if (s.mode == Scan.Mode.LABEL) {
        var taking by remember { mutableStateOf(false) }
        Button({
            taking = true
            control.takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) { taking = false; vm.scanPhoto { image.use(::upright) } }
                override fun onError(e: ImageCaptureException) { taking = false; s.note = vm.str(R.string.camera_failed) }
            })
        }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).heightIn(min = 56.dp), enabled = !taking && !failed) {
            Icon(Icons.Default.PhotoCamera, null); Spacer(Modifier.width(12.dp)); Text(stringResource(R.string.take_photo))
        }
    }
}

@Composable
private fun <T> androidx.lifecycle.LiveData<T>.observeAsValue(first: T): State<T> {
    val owner = LocalLifecycleOwner.current; val state = remember { mutableStateOf(first) }
    DisposableEffect(this, owner) { val o = androidx.lifecycle.Observer<T> { state.value = it }; observe(owner, o); onDispose { removeObserver(o) } }
    return state
}

/** Aufrecht gedreht und auf eine Größe gebracht, die für kleine Schrift noch reicht. */
private fun upright(p: ImageProxy): Bitmap {
    val b = p.toBitmap(); val k = min(1f, PHOTO / max(b.width, b.height).toFloat())
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(k, k); postRotate(p.imageInfo.rotationDegrees.toFloat()) }, true)
}

/** Längere Seite eines Fotos beim Scannen. */
const val PHOTO = 3200

private fun DrawScope.outline(o: Outline, color: Color, at: (Spot) -> Offset) {
    val path = Path()
    if (o.round) {
        val warp = Warp(o.corners)
        for (i in 0 until 72) at(warp.at(0.5f + 0.5f * cos(i * PI / 36).toFloat(), 0.5f + 0.5f * sin(i * PI / 36).toFloat())).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
    } else o.corners.map(at).forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
    path.close()
    drawPath(path, color.copy(alpha = 0.18f))
    drawPath(path, Color.White, style = Stroke(5.dp.toPx())); drawPath(path, color, style = Stroke(3.dp.toPx()))
}

// ---- Umriss anpassen ---------------------------------------------------------------------------

@Composable
private fun ColumnScope.Adjust(vm: EditorViewModel, s: Scan, photo: Bitmap) {
    var sizes by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
        Corners(s, photo)
        if (s.busy) Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp) {
            Row(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { CircularProgressIndicator(); Text(stringResource(R.string.scan_reading)) }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
        Text(s.note ?: stringResource(R.string.scan_corners), color = if (s.note != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            FilterChip(!s.outline.round, { vm.setOutline(s.outline.copy(round = false)) }, { Text(stringResource(R.string.scan_square)) }, enabled = !s.busy)
            FilterChip(s.outline.round, { vm.setOutline(s.outline.copy(round = true)) }, { Text(stringResource(R.string.shape_round)) }, enabled = !s.busy)
            Spacer(Modifier.weight(1f))
            Action(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.rotate), !s.busy) { vm.turnScan() }
        }
        // Im Editor gibt das offene Etikett die Größe vor.
        if (!s.insert) OutlinedButton({ sizes = true }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text(stringResource(R.string.label_size) + ": " + paperName(s.paper)) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ s.photo = null; s.note = null }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !s.busy) { Text(stringResource(R.string.scan_again), textAlign = TextAlign.Center) }
            Button({ vm.finishScan() }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !s.busy && s.outline.valid) { Text(stringResource(if (s.insert) R.string.scan_insert else R.string.cut_apply), textAlign = TextAlign.Center) }
        }
    }
    if (sizes) SizeDialog(vm, stringResource(R.string.label_size), s.paper, null, { sizes = false }) { p, _ -> s.chosen = true; s.paper = p }
}

/** Foto mit vier Griffen an den Ecken des Etiketts. Der Griff folgt dem Finger, ohne darunter zu springen. */
@Composable
private fun Corners(s: Scan, photo: Bitmap) = BoxWithConstraints(Modifier.fillMaxSize().padding(16.dp)) {
    val image = remember(photo) { photo.asImageBitmap() }
    val color = MaterialTheme.colorScheme.primary; val name = stringResource(R.string.cut_area)
    val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
    val at = Sheet.place(w, h, 0f, photo.width.toFloat(), photo.height.toFloat())
    fun spot(p: Spot) = Offset(at.left + p.x * at.width(), at.top + p.y * at.height())
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = name }.pointerInput(s, photo, w, h) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (s.busy) return@awaitEachGesture
            val from = s.outline; val i = from.corners.indices.minBy { (spot(from.corners[it]) - down.position).getDistance() }
            val whole = (spot(from.corners[i]) - down.position).getDistance() > 56.dp.toPx()
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id && it.pressed } ?: break
                val dx = (c.position.x - down.position.x) / at.width(); val dy = (c.position.y - down.position.y) / at.height()
                fun moved(p: Spot) = Spot((p.x + dx).coerceIn(-0.05f, 1.05f), (p.y + dy).coerceIn(-0.05f, 1.05f))
                val n = from.copy(corners = from.corners.mapIndexed { k, p -> if (whole || k == i) moved(p) else p })
                if (n.valid) s.outline = n
                c.consume()
            }
        }
    }) {
        drawImage(image, dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()), dstSize = IntSize(at.width().roundToInt(), at.height().roundToInt()), filterQuality = FilterQuality.Medium)
        outline(s.outline, color, ::spot)
        // Der dicke Punkt markiert links oben: So herum wird gelesen.
        s.outline.corners.forEachIndexed { i, p -> val r = if (i == 0) 11.dp.toPx() else 8.dp.toPx(); drawCircle(Color.White, r + 2.dp.toPx(), spot(p)); drawCircle(color, r, spot(p)) }
    }
}
