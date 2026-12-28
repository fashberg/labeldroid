package de.ashberg.labeldroid

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

val PRESETS = listOf(
    22 to 12, 24 to 12, 30 to 12, 40 to 12, 50 to 12, 74 to 12, 35 to 13,
    22 to 14, 25 to 14, 28 to 14, 30 to 14, 40 to 14, 50 to 14, 75 to 14, 30 to 15, 40 to 15, 50 to 15, 109 to 11,
)

/** Kurzname der Papiergröße. */
@Composable
fun paperName(p: Paper) =
    if (p.endless) stringResource(R.string.endless_x, p.tapeMm) else "${p.lengthMm} × ${p.tapeMm} mm"

@Composable
fun LabelDialog(vm: EditorViewModel, close: () -> Unit) {
    var pending by remember { mutableStateOf<Pair<Paper, Int>?>(null) }
    val p = pending
    if (p == null) SizeDialog(
        stringResource(R.string.label_size), vm.doc.paper, vm.doc.marginDots, { if (pending == null) close() },
    ) { paper, m ->
        val length = if (paper.autoLength) vm.doc.lengthMm else paper.lengthMm
        if (vm.sizeAffectsContent(length, paper.tapeMm)) pending = paper.copy(lengthMm = length) to m!!
        else vm.setLabel(paper.copy(lengthMm = length), m!!, false)
    } else {
        fun finish(adapt: Boolean) { vm.setLabel(p.first, p.second, adapt); close() }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.adapt_ask)) },
            text = {
                Text(stringResource(R.string.adapt_text, "${vm.doc.lengthMm} × ${vm.doc.tapeMm}", "${p.first.lengthMm} × ${p.first.tapeMm}"))
            },
            confirmButton = { Button({ finish(true) }) { Text(stringResource(R.string.adapt_yes)) } },
            dismissButton = { TextButton({ finish(false) }) { Text(stringResource(R.string.adapt_no)) } },
        )
    }
}

/** Fragt beim Öffnen, ob ein Etikett anderer Größe angepasst werden soll. */
@Composable
fun OpeningDialog(vm: EditorViewModel) {
    val o = vm.opening ?: return
    val own = "${o.doc.lengthMm} × ${o.doc.tapeMm}"
    val now = "${o.size.first} × ${o.size.second}"
    AlertDialog(
        onDismissRequest = { vm.finishOpening(null) },
        title = { Text(stringResource(R.string.open_ask)) },
        text = { Text(stringResource(R.string.open_text, own, now)) },
        confirmButton = { Button({ vm.finishOpening(true) }) { Text(stringResource(R.string.open_adapt, now)) } },
        dismissButton = { TextButton({ vm.finishOpening(false) }) { Text(stringResource(R.string.open_keep, own)) } },
    )
}

/** Verbindung und Meldungen des Druckers in einer Zeile. */
@Composable
fun printerStatus(vm: EditorViewModel): String {
    val state by vm.printer.state.collectAsState()
    val info by vm.printer.info.collectAsState()
    return listOfNotNull(
        stringResource(when (state) {
            Printer.State.CONNECTED -> R.string.connected
            Printer.State.CONNECTING -> R.string.connecting
            Printer.State.DISCONNECTED -> R.string.disconnected
        }),
        info.battery?.let { stringResource(R.string.battery, it) },
        info.paper?.let { stringResource(if (it) R.string.paper_ok else R.string.paper_out) },
        info.roll?.let { r -> r.left?.let { stringResource(R.string.labels_left, it, r.total) } },
    ).joinToString(" · ")
}

/** Drucker-Karte für die Startseite: Name, Zustand, Verbinden und Trennen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrinterCard(vm: EditorViewModel, openSettings: () -> Unit) {
    val withBluetooth = rememberBluetooth(vm)
    val ctx = LocalContext.current
    val state by vm.printer.state.collectAsState()
    val info by vm.printer.info.collectAsState()
    LaunchedEffect(Unit) {
        // Beim Start still verbinden, wenn dafür nichts gefragt werden muss.
        val allowed = Build.VERSION.SDK_INT < 31 ||
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (vm.device != null && allowed && vm.printer.enabled && state == Printer.State.DISCONNECTED) vm.connect(quiet = true)
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp)) {
            val d = vm.device
            if (d == null) PrinterPicker(vm, withBluetooth) else Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Default.Print, null, tint = if (state == Printer.State.CONNECTED) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    PrinterName(vm, withBluetooth, openSettings)
                    Text(printerStatus(vm), style = MaterialTheme.typography.bodyMedium)
                }
                when (state) {
                    Printer.State.CONNECTED -> TextButton({ vm.disconnect() }, enabled = !vm.printing) { Text(stringResource(R.string.disconnect)) }
                    Printer.State.CONNECTING -> TextButton({ vm.disconnect() }) { Text(stringResource(R.string.cancel)) }
                    Printer.State.DISCONNECTED -> Button({ withBluetooth { vm.connect() } }) { Text(stringResource(R.string.connect)) }
                }
            }
            if (state == Printer.State.CONNECTING) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state == Printer.State.CONNECTED && !info.status && !vm.printing)
                TextButton({ withBluetooth { vm.connect(pair = true) } }) { Text(stringResource(R.string.pair)) }
            vm.printError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            var help by rememberSaveable { mutableStateOf(false) }
            var calibrate by rememberSaveable { mutableStateOf(false) }
            var askSize by remember { mutableStateOf(false) }
            var changeSize by rememberSaveable { mutableStateOf(false) }
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                val pad = PaddingValues(horizontal = 6.dp)
                if (d != null) TextButton({ changeSize = true }, enabled = !vm.printing, contentPadding = pad) {
                    Text(vm.rollPaper?.let { paperName(it) } ?: stringResource(R.string.choose_size))
                    Icon(Icons.Default.Edit, stringResource(R.string.loaded_labels), Modifier.padding(start = 6.dp).size(16.dp))
                }
                // Die Schritte gelten für den D30.
                if (d?.phomemo != false) TextButton({ help = true }, contentPadding = pad) { Text(stringResource(R.string.align_help)) }
                if (d != null) TextButton(
                    { if (vm.roll == null) askSize = true else calibrate = true },
                    enabled = !vm.printing && (vm.roll?.first ?: Calibration.MIN_LENGTH) >= Calibration.MIN_LENGTH, contentPadding = pad,
                ) { Text(stringResource(R.string.calibrate_short)) }
                Hint(stringResource(R.string.printer_settings)) {
                    IconButton(openSettings, Modifier.size(40.dp), enabled = !vm.printing) {
                        Icon(Icons.Default.Settings, stringResource(R.string.printer_settings), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (changeSize) SizeDialog(stringResource(R.string.loaded_labels), vm.rollPaper ?: vm.doc.paper, null, { changeSize = false }) { p, _ ->
                vm.chooseRoll(p)
            }
            // Ohne bekannte Etikettgröße lässt sich kein Testetikett zeichnen.
            if (askSize) SizeDialog(stringResource(R.string.loaded_labels), vm.doc.paper, null, { askSize = false }) { p, _ ->
                vm.chooseRoll(p); calibrate = p.lengthMm >= Calibration.MIN_LENGTH
            }
            if (calibrate) CalibrationDialog(vm) { calibrate = false }
            if (help) AlertDialog(
                onDismissRequest = { help = false },
                title = { Text(stringResource(R.string.align_help)) },
                text = { Text(stringResource(R.string.align_steps), Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton({ help = false }) { Text(stringResource(R.string.close)) } },
            )
        }
    }
}

/** Maße wählen; der Rand wird nur angeboten, wenn [marginDots] gesetzt ist. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SizeDialog(title: String, paper: Paper, marginDots: Int?, close: () -> Unit, apply: (Paper, Int?) -> Unit) {
    var length by remember { mutableStateOf(paper.lengthMm.toString()) }
    var tape by remember { mutableStateOf(paper.tapeMm.toString()) }
    var endless by remember { mutableStateOf(paper.endless) }
    var auto by remember { mutableStateOf(paper.autoLength || !paper.endless) }
    var margin by remember { mutableStateOf(marginDots) }
    val l = if (endless && auto) paper.lengthMm else length.toIntOrNull()?.takeIf { it in Layout.LENGTHS }
    val t = tape.toIntOrNull()?.takeIf { it in Layout.TAPES }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!endless, { endless = false }, { Text(stringResource(R.string.with_gaps)) })
                    FilterChip(endless, { endless = true }, { Text(stringResource(R.string.endless)) })
                }
                if (endless) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.auto_length), Modifier.weight(1f))
                    Switch(auto, { auto = it }, Modifier.named(R.string.auto_length))
                } else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((pl, pt) in PRESETS) FilterChip(
                        l == pl && t == pt, { length = "$pl"; tape = "$pt" }, { Text("$pl × $pt") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val num = KeyboardOptions(keyboardType = KeyboardType.Number)
                    if (!endless || !auto) OutlinedTextField(length, { length = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.length_mm)) },
                        isError = l == null, supportingText = { Text(stringResource(R.string.range_length)) }, singleLine = true, keyboardOptions = num)
                    OutlinedTextField(tape, { tape = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.width_mm)) },
                        isError = t == null, supportingText = { Text(stringResource(R.string.range_width)) }, singleLine = true, keyboardOptions = num)
                }
                if (margin != null) Text(stringResource(R.string.margin))
                if (margin != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in listOf(0, 4, 8, 16)) FilterChip(margin == m, { margin = m },
                        { Text(if (m == 4) stringResource(R.string.half_mm) else "${m / 8} mm") })
                }
                if (t != null && t > 12) Text(
                    stringResource(R.string.head_hint),
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton({ apply(Paper(l!!, t!!, endless, endless && auto), margin); close() }, enabled = l != null && t != null) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun SaveDialog(vm: EditorViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(vm.name.orEmpty()) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.save_as)) },
        text = {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true,
                supportingText = if (vm.library.exists(name)) ({ Text(stringResource(R.string.overwrites)) }) else null)
        },
        confirmButton = { TextButton({ vm.saveAs(name); close() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Speichert das offene Etikett als Vorlage; angehakte Texte sind nach dem Öffnen auszufüllen. */
@Composable
fun TemplateDialog(vm: EditorViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(vm.name.orEmpty()) }
    val texts = vm.doc.elements.filter { it.text.isNotBlank() && !it.isSymbol && it.kind in setOf(Kind.TEXT, Kind.QR, Kind.BARCODE) && Fields.find(it.text).isEmpty() }
    var open by remember { mutableStateOf(texts.filter { it.placeholder }.map { it.id }.toSet()) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.save_template)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true,
                    supportingText = if (vm.library.exists(name, true)) ({ Text(stringResource(R.string.overwrites_template)) }) else null)
                if (texts.isNotEmpty()) Text(stringResource(R.string.template_open), Modifier.padding(top = 8.dp))
                for (e in texts) Row(
                    Modifier.fillMaxWidth().toggleable(e.id in open, role = Role.Checkbox) { open = if (it) open + e.id else open - e.id }.padding(vertical = 8.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Checkbox(e.id in open, null)
                    Text(e.text.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = { TextButton({ vm.saveTemplate(name, open); close() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Dateiauswahl des Systems für Export und Import. */
class ExchangeActions(val export: (Exchange.Label) -> Unit, val niimBlue: (List<Exchange.Label>) -> Unit, val exportAll: () -> Unit, val import: (onPicked: () -> Unit) -> Unit)

@Composable
fun rememberExchange(vm: EditorViewModel): ExchangeActions {
    var picked by remember { mutableStateOf<(() -> Unit)?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        vm.exporting?.let { if (uri != null) vm.export(uri, it) }
        vm.exporting = null
    }
    val createJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        vm.exportingJson?.let { if (uri != null) vm.exportNiimBlue(uri, it) }
        vm.exportingJson = null
    }
    val createAll = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportAll(uri)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.import(uri); picked?.invoke() }
        picked = null
    }
    return ExchangeActions(
        { l -> vm.exporting = l; vm.exchangeNote = null; create.launch("${Library.cleanName(l.name) ?: "Label"}.${Exchange.EXTENSION}") },
        { l ->
            vm.exportingJson = l; vm.exchangeNote = null
            createJson.launch((l.singleOrNull()?.let { Library.cleanName(it.name) ?: "Label" } ?: "LabelDroid ${java.time.LocalDate.now()}") + ".json")
        },
        { vm.exchangeNote = null; createAll.launch("LabelDroid ${java.time.LocalDate.now()}.zip") },
        { done -> picked = done; vm.exchangeNote = null; pick.launch(arrayOf("*/*")) },
    )
}

/** Führt etwas aus, sobald Berechtigung da und Bluetooth an ist. */
@Composable
fun rememberBluetooth(vm: EditorViewModel): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (vm.printer.enabled) pending?.invoke() else vm.printError = vm.str(R.string.bt_off)
        pending = null
    }
    fun ensureEnabled() {
        if (vm.printer.enabled) { pending?.invoke(); pending = null }
        else enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }
    val perms = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) ensureEnabled() else {
            pending = null
            vm.printError = vm.str(R.string.bt_denied)
        }
    }
    return { f ->
        vm.printError = null
        if (!vm.printer.available) vm.printError = vm.str(R.string.no_bt) else {
            pending = f
            if (perms.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) ensureEnabled()
            else ask.launch(perms)
        }
    }
}

/** Name des gewählten Druckers; antippen wechselt zu einem anderen eigenen. [add] führt zur Suche nach weiteren. */
@Composable
private fun PrinterName(vm: EditorViewModel, withBluetooth: (() -> Unit) -> Unit, add: (() -> Unit)? = null) {
    val d = vm.device
    val style = MaterialTheme.typography.titleMedium
    val menu = add != null || vm.printers.size > 1 || d == null && vm.printers.isNotEmpty()
    val name = d?.let { vm.printerName(it) } ?: stringResource(R.string.no_printer)
    if (!menu) return Text(name, style = style)
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.heightIn(min = 48.dp).clickable(enabled = !vm.printing, onClickLabel = stringResource(R.string.switch_printer)) { open = true },
            verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f, fill = false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, stringResource(R.string.switch_printer))
        }
        DropdownMenu(open, { open = false }) {
            for (p in vm.printers) DropdownMenuItem(
                text = {
                    Column {
                        Text(vm.printerName(p))
                        Text(vm.paperOf(p)?.let { paperName(it) } ?: stringResource(R.string.not_set), style = MaterialTheme.typography.bodySmall)
                    }
                },
                onClick = { open = false; if (p.address != d?.address) { vm.choose(p, connect = false); withBluetooth { vm.connect() } } },
                leadingIcon = { if (p.address == d?.address) Icon(Icons.Default.Check, stringResource(R.string.selected)) else Icon(Icons.Default.Print, null) },
            )
            if (add != null) DropdownMenuItem({ Text(stringResource(R.string.add_printer)) }, { open = false; add() },
                leadingIcon = { Icon(Icons.Default.Add, null) })
        }
    }
}

/** Gewählter Drucker, Suche und Trefferliste. */
@Composable
fun PrinterPicker(vm: EditorViewModel, withBluetooth: (() -> Unit) -> Unit) {
    val info by vm.printer.info.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            PrinterName(vm, withBluetooth)
            vm.device?.let {
                Text(listOfNotNull(it.address, info.firmware?.let { v -> "FW $v" }, info.serial?.takeIf { n -> n.isNotEmpty() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall)
                Text(printerStatus(vm), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (vm.scanning) TextButton({ vm.stopScan() }) { Text(stringResource(R.string.stop)) }
        else TextButton({ withBluetooth { vm.startScan() } }, enabled = !vm.printing) { Text(stringResource(R.string.search)) }
    }
    if (vm.scanning) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        if (Build.VERSION.SDK_INT < 31) Text(stringResource(R.string.location_hint),
            style = MaterialTheme.typography.bodySmall)
    }
    for (f in vm.found.take(15)) ListItem(
        headlineContent = { Text(f.name) },
        supportingContent = { Text("${f.address} · ${f.rssi} dBm") },
        leadingContent = { Icon(Icons.Default.Print, null) },
        trailingContent = { if (f.address == vm.device?.address) Icon(Icons.Default.Check, stringResource(R.string.selected)) },
        modifier = Modifier.clickable(enabled = !vm.printing) { vm.choose(f) },
    )
}

/** Drehung und Versatz. */
@Composable
fun PrintTuning(vm: EditorViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.rotate_180), Modifier.weight(1f))
        Switch(vm.rotate180, { vm.setPrintOptions(rot = it) }, Modifier.named(R.string.rotate_180))
    }
    Text(stringResource(R.string.offset_hint), style = MaterialTheme.typography.bodySmall)
    // Die Pfeile gelten in Leserichtung; gespeichert wird der Versatz am Druckkopf.
    val f = if (vm.rotate180) -1 else 1
    Nudge(stringResource(R.string.offset_x), vm.offsetX * f, 40, false) { vm.setPrintOptions(x = it * f) }
    Nudge(stringResource(R.string.offset_y), vm.offsetY * f, 40, true) { vm.setPrintOptions(y = it * f) }
    Nudge(stringResource(R.string.skew), vm.skew, 12, false) { vm.setPrintOptions(lean = it) }
    Text(stringResource(R.string.skew_hint), style = MaterialTheme.typography.bodySmall)
    if (vm.rollEndless) Stepper(stringResource(R.string.feed), vm.feed, 0..20) { vm.chooseFeed(it) }
}

/** Verschiebung mit Pfeilen: negativ = links/hoch, positiv = rechts/runter. */
@Composable
private fun Nudge(label: String, value: Int, max: Int, vertical: Boolean, set: (Int) -> Unit) {
    val less = stringResource(if (vertical) R.string.up else R.string.left)
    val more = stringResource(if (vertical) R.string.down else R.string.right)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Action(if (vertical) Icons.Default.KeyboardArrowUp else Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            "$label: $less", value > -max) { set(value - 1) }
        Text(if (value == 0) "0" else "${kotlin.math.abs(value)} ${if (value < 0) less else more}")
        Action(if (vertical) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            "$label: $more", value < max) { set(value + 1) }
    }
}

@Composable
fun PrintStatus(vm: EditorViewModel) {
    if (vm.printing) LinearProgressIndicator({ vm.progress }, Modifier.fillMaxWidth())
    vm.printError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
fun PrintDialog(vm: EditorViewModel, close: () -> Unit) {
    var copies by remember { mutableIntStateOf(1) }
    var options by remember { mutableStateOf(false) }
    val withBluetooth = rememberBluetooth(vm)
    val dismiss = { if (!vm.printing) { vm.stopScan(); vm.printError = null; close() } }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.print)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                PrinterPicker(vm, withBluetooth)
                HorizontalDivider()
                PrintChecks(vm)
                Stepper(stringResource(R.string.copies), copies, 1..50) { copies = it }
                val counters = if (vm.printing) emptyList() else vm.doc.elements.flatMap { e -> Fields.find(e.text) }
                    .filter { it.type == Fields.Type.COUNTER && Fields.valid(it) }.map { it.value }.distinct()
                for (v in counters) Text(stringResource(R.string.counter_prints,
                    if (copies == 1) v else "$v – ${Fields.expand("{counter:$v}", step = copies - 1)}"), style = MaterialTheme.typography.bodySmall)
                TextButton({ options = !options }) { Text(if (options) stringResource(R.string.less) else stringResource(R.string.fine_tuning)) }
                if (options) PrintTuning(vm)
                PrintStatus(vm)
            }
        },
        confirmButton = {
            Button({ withBluetooth { vm.print(copies) } }, enabled = vm.device != null && !vm.printing && vm.rollMatches &&
                vm.openPlaceholders.isEmpty() && vm.doc.elements.isNotEmpty()) {
                Text(if (vm.printing) stringResource(R.string.printing) else stringResource(R.string.print))
            }
        },
        dismissButton = {
            if (vm.printing) TextButton({ vm.cancelPrint() }) { Text(stringResource(R.string.cancel)) }
            else TextButton(dismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

/** Hinweise, die den Druck sperren: falsche Etikettmaße und unausgefüllte Vorlagenfelder. */
@Composable
private fun PrintChecks(vm: EditorViewModel) {
    LaunchedEffect(Unit) { vm.refreshRoll() }
    if (vm.doc.elements.isEmpty()) Text(stringResource(R.string.label_empty), color = MaterialTheme.colorScheme.error)
    val open = vm.openPlaceholders
    if (open.isNotEmpty()) Text(
        stringResource(R.string.not_filled, open.joinToString { "“${it.text}”" }),
        color = MaterialTheme.colorScheme.error)
    val roll = vm.rollPaper?.let { paperName(it) }
    val size = paperName(vm.doc.paper)
    if (vm.rollMatches) Text(stringResource(R.string.loaded_is, size), style = MaterialTheme.typography.bodySmall)
    else Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                if (roll == null) stringResource(R.string.roll_ask, size)
                else stringResource(R.string.roll_mismatch, roll, size))
            TextButton({ vm.confirmRoll() }) { Text(stringResource(R.string.roll_yes, size)) }
            if (roll != null) TextButton({ vm.adaptToRoll() }) { Text(stringResource(R.string.roll_adapt, roll)) }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, set: (Int) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Action(Icons.Default.Remove, stringResource(R.string.decrease, label), value > range.first) { set(value - 1) }
        Text("$value")
        Action(Icons.Default.Add, stringResource(R.string.increase, label), value < range.last) { set(value + 1) }
    }
