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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Kurzname der Papiergröße. */
@Composable
fun paperName(p: Paper) =
    if (p.endless) stringResource(R.string.endless_x, Units.length(p.tapeMm)) else sizeUnit(p.lengthMm, p.tapeMm, p.round)

@Composable
fun LabelDialog(vm: EditorViewModel, close: () -> Unit) {
    var pending by remember { mutableStateOf<Pair<Paper, Int>?>(null) }
    val p = pending
    if (p == null) SizeDialog(
        vm, stringResource(R.string.label_size), vm.doc.paper, vm.doc.marginDots, { if (pending == null) close() },
    ) { paper, m ->
        val length = if (paper.autoLength) vm.doc.lengthMm else paper.lengthMm
        val wanted = paper.copy(lengthMm = length)
        if (vm.sizeAffectsContent(wanted)) pending = wanted to m!! else vm.setLabel(wanted, m!!, false)
    } else {
        fun finish(adapt: Boolean) { vm.setLabel(p.first, p.second, adapt); close() }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.adapt_ask)) },
            text = {
                Text(stringResource(R.string.adapt_text, sizeText(vm.doc.lengthMm, vm.doc.tapeMm, vm.doc.round), sizeUnit(p.first.lengthMm, p.first.tapeMm, p.first.round)))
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
    val own = sizeUnit(o.doc.lengthMm, o.doc.tapeMm, o.doc.round)
    val now = sizeUnit(o.size.first, o.size.second, o.round)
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
fun printerStatus(vm: EditorViewModel, battery: Boolean = true): String {
    val state by vm.printer.state.collectAsState()
    val info by vm.printer.info.collectAsState()
    return listOfNotNull(
        stringResource(when (state) {
            Printer.State.CONNECTED -> R.string.connected
            Printer.State.CONNECTING -> R.string.connecting
            Printer.State.DISCONNECTED -> R.string.disconnected
        }),
        info.battery?.takeIf { battery }?.let { stringResource(R.string.battery, it) },
        info.paper?.let { stringResource(if (it) R.string.paper_ok else R.string.paper_out) },
        info.roll?.let { r -> r.left?.let { stringResource(R.string.labels_left, it, r.total) } },
    ).joinToString(" · ")
}

/** Drucker-Karte für die Startseite: Name, Zustand, Verbinden und Trennen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrinterCard(vm: EditorViewModel, addPrinter: () -> Unit, openSettings: () -> Unit) {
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
            if (d == null) CurrentPrinter(vm, withBluetooth) {
                Button(addPrinter) { Text(stringResource(R.string.add_printer)) }
            } else Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Default.Print, null, tint = if (state == Printer.State.CONNECTED) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    PrinterName(vm, withBluetooth, addPrinter)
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
                if (d?.phomemo != false && d?.wide != true) TextButton({ help = true }, contentPadding = pad) { Text(stringResource(R.string.align_help)) }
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
            if (changeSize) SizeDialog(vm, stringResource(R.string.loaded_labels), vm.rollPaper ?: vm.doc.paper, null, { changeSize = false }) { p, _ ->
                vm.chooseRoll(p)
            }
            // Ohne bekannte Etikettgröße lässt sich kein Testetikett zeichnen.
            if (askSize) SizeDialog(vm, stringResource(R.string.loaded_labels), vm.doc.paper, null, { askSize = false }) { p, _ ->
                vm.chooseRoll(p); calibrate = p.lengthMm >= Calibration.MIN_LENGTH
            }
            if (calibrate) CalibrationDialog(vm) { calibrate = false }
            if (help) AlertDialog(
                onDismissRequest = { help = false },
                title = { Text(stringResource(R.string.align_help)) },
                text = { Text(stringResource(R.string.align_steps, Units.length(5)), Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton({ help = false }) { Text(stringResource(R.string.close)) } },
            )
        }
    }
}

@Composable
fun SaveDialog(vm: EditorViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(vm.name ?: vm.suggestName()) }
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
    var choosing by remember { mutableStateOf<Exchange.Label?>(null) }
    @Composable
    fun create(mime: String, write: (android.net.Uri, Exchange.Label) -> Unit) = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        vm.exporting?.let { if (uri != null) write(uri, it) }
        vm.exporting = null
    }
    val label = create("application/octet-stream", vm::export)
    val png = create("image/png", vm::exportPng)
    val svg = create("image/svg+xml", vm::exportSvg)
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
    fun file(l: Exchange.Label) = Library.cleanName(l.name) ?: "Label"
    fun niimBlue(l: List<Exchange.Label>) {
        vm.exportingJson = l; vm.exchangeNote = null
        createJson.launch((l.singleOrNull()?.let(::file) ?: "LabelDroid ${java.time.LocalDate.now()}") + ".json")
    }
    choosing?.let { l ->
        AlertDialog(
            onDismissRequest = { choosing = null },
            title = { Text(stringResource(R.string.export_as)) },
            text = {
                Column {
                    @Composable
                    fun format(name: String, hint: Int, go: () -> Unit) = Column(
                        Modifier.fillMaxWidth().clickable { choosing = null; vm.exchangeNote = null; go() }.padding(vertical = 10.dp)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
                    }
                    format("PNG", R.string.format_png) { vm.exporting = l; png.launch("${file(l)}.png") }
                    format("SVG", R.string.format_svg) { vm.exporting = l; svg.launch("${file(l)}.svg") }
                    format("LabelDroid", R.string.format_own) { vm.exporting = l; label.launch("${file(l)}.${Exchange.EXTENSION}") }
                    format("NiimBlue (JSON)", R.string.format_niimblue) { niimBlue(listOf(l)) }
                }
            },
            confirmButton = { TextButton({ choosing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return ExchangeActions(
        { l -> choosing = l },
        ::niimBlue,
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
private fun PrinterName(vm: EditorViewModel, withBluetooth: (() -> Unit) -> Unit, add: (() -> Unit)? = null, onPick: (Found) -> Unit = {}) {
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
                onClick = { open = false; if (p.address != d?.address) { onPick(p); vm.choose(p, connect = false); withBluetooth { vm.connect() } } },
                leadingIcon = { if (p.address == d?.address) Icon(Icons.Default.Check, stringResource(R.string.selected)) else Icon(Icons.Default.Print, null) },
            )
            if (add != null) DropdownMenuItem({ Text(stringResource(R.string.add_printer)) }, { open = false; add() },
                leadingIcon = { Icon(Icons.Default.Add, null) })
        }
    }
}

/** Eigener Name für [d]; leer gilt wieder der Gerätename. */
@Composable
private fun RenamePrinter(vm: EditorViewModel, d: Found, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(vm.printerName(d)) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.rename_printer)) },
        text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.name)) }, placeholder = { Text(d.name) }, singleLine = true) },
        confirmButton = { TextButton({ vm.renamePrinter(d, name); close() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Gewählter Drucker mit Zustand; [action] steht rechts daneben. [full]: mit allem, was der Drucker über sich meldet. */
@Composable
fun CurrentPrinter(vm: EditorViewModel, withBluetooth: (() -> Unit) -> Unit, onPick: (Found) -> Unit = {}, full: Boolean = false, action: @Composable () -> Unit = {}) {
    val info by vm.printer.info.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (full) Row(verticalAlignment = Alignment.CenterVertically) {
                var rename by rememberSaveable { mutableStateOf(false) }
                Box(Modifier.weight(1f, fill = false)) { PrinterName(vm, withBluetooth, onPick = onPick) }
                vm.device?.let { d ->
                    IconButton({ rename = true }) { Icon(Icons.Default.Edit, stringResource(R.string.rename_printer), Modifier.size(20.dp)) }
                    if (rename) RenamePrinter(vm, d) { rename = false }
                }
            } else PrinterName(vm, withBluetooth, onPick = onPick)
            vm.device?.let {
                Text(listOfNotNull(it.name.takeIf { _ -> full && vm.renamed(it) }, it.address, info.serial?.takeIf { n -> n.isNotEmpty() && !full }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (!full) info.firmware?.let { v -> Text("${stringResource(R.string.firmware)}: $v", style = MaterialTheme.typography.bodySmall) }
                Text(printerStatus(vm, battery = !full), style = MaterialTheme.typography.bodySmall)
            }
        }
        action()
    }
    val d = vm.device
    if (full && d != null) {
        val state by vm.printer.state.collectAsState()
        LaunchedEffect(state) { while (state == Printer.State.CONNECTED) { vm.refreshBattery(); delay(30_000) } }
        DeviceInfo(d, info)
    }
}

/** Versionen, Seriennummer und Ladestand; was der Drucker nicht meldet, steht als Strich da. */
@Composable
fun DeviceInfo(d: Found, info: Printer.Info) = Column {
    val battery = info.battery?.let { if (info.charging == true) stringResource(R.string.battery_charging, it) else "$it %" }
    for ((label, value) in listOf(R.string.firmware to info.firmware, R.string.hardware to info.hardware, R.string.serial_number to (info.serial?.takeIf { it.isNotEmpty() } ?: d.serial), R.string.battery_label to battery))
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value ?: "–", style = MaterialTheme.typography.bodyMedium)
        }
}

/** Gewählter Drucker und Suche in einem, für den Druckdialog. */
@Composable
private fun PrinterPicker(vm: EditorViewModel, withBluetooth: (() -> Unit) -> Unit) {
    CurrentPrinter(vm, withBluetooth) {
        if (vm.scanning) TextButton({ vm.stopScan() }) { Text(stringResource(R.string.stop)) }
        else TextButton({ withBluetooth { vm.startScan() } }, enabled = !vm.printing) { Text(stringResource(R.string.search)) }
    }
    ScanProgress(vm)
    PrinterList(vm, vm.found, withBluetooth)
}

/** Suche und alle Drucker in der Nähe, für die Druckereinstellungen. */
@Composable
fun NearbyPrinters(vm: EditorViewModel, withBluetooth: (() -> Unit) -> Unit, onPick: (Found) -> Unit) {
    if (vm.scanning) OutlinedButton({ vm.stopScan() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.stop)) }
    else Button({ withBluetooth { vm.startScan() } }, Modifier.fillMaxWidth(), enabled = !vm.printing) {
        Icon(Icons.Default.Search, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.find_printers))
    }
    ScanProgress(vm)
    val state by vm.printer.state.collectAsState()
    // Ein verbundener Drucker meldet sich bei der Suche nicht mehr, ist aber in der Nähe.
    val own = vm.device?.takeIf { d -> state == Printer.State.CONNECTED && vm.found.none { it.address == d.address } }
    PrinterList(vm, listOfNotNull(own) + vm.found, withBluetooth, onPick)
}

@Composable
private fun ScanProgress(vm: EditorViewModel) {
    if (!vm.scanning) return
    LinearProgressIndicator(Modifier.fillMaxWidth())
    if (Build.VERSION.SDK_INT < 31) Text(stringResource(R.string.location_hint), style = MaterialTheme.typography.bodySmall)
}

/** Drucker in der Nähe: bekannte zum Verbinden, neue zum Hinzufügen. */
@Composable
fun PrinterList(vm: EditorViewModel, list: List<Found>, withBluetooth: (() -> Unit) -> Unit, onPick: (Found) -> Unit = {}) {
    val state by vm.printer.state.collectAsState()
    for (f in list) key(f.address) {
        val known = vm.printers.any { it.address == f.address }
        val current = f.address == vm.device?.address
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.Default.Print, null)
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (known) vm.printerName(f) else f.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!known) Badge(containerColor = NEW_BLUE, contentColor = Color.White) { Text(stringResource(R.string.printer_new)) }
                }
                // Gespeicherte Drucker haben keine Signalstärke.
                Text(listOfNotNull(f.address, "${f.rssi} dBm".takeIf { f.rssi != 0 }, "Bluetooth Classic".takeIf { f.classic }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
            if (current && state != Printer.State.DISCONNECTED)
                Text(stringResource(if (state == Printer.State.CONNECTED) R.string.connected else R.string.connecting), color = MaterialTheme.colorScheme.primary)
            else {
                val pick = { withBluetooth { onPick(f); vm.choose(f) } }
                if (known) OutlinedButton(pick, enabled = !vm.printing) { Text(stringResource(R.string.connect)) }
                else Button(pick, enabled = !vm.printing) { Text(stringResource(R.string.add)) }
            }
        }
    }
}

private val NEW_BLUE = Color(0xFF1565C0)

/** Drehung und Versatz. */
@Composable
fun PrintTuning(vm: EditorViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.rotate_180), Modifier.weight(1f))
        Switch(vm.rotate180, { vm.setPrintOptions(rot = it) }, Modifier.named(R.string.rotate_180))
    }
    Text(stringResource(R.string.offset_hint, Units.length(0.125f, 3)), style = MaterialTheme.typography.bodySmall)
    // Die Pfeile gelten in Leserichtung; gespeichert wird der Versatz am Druckkopf.
    val f = if (vm.rotate180) -1 else 1
    Nudge(stringResource(R.string.offset_x), vm.offsetX * f, 40, false) { vm.setPrintOptions(x = it * f) }
    Nudge(stringResource(R.string.offset_y), vm.offsetY * f, 40, true) { vm.setPrintOptions(y = it * f) }
    Nudge(stringResource(R.string.skew), vm.skew, 12, false) { vm.setPrintOptions(lean = it) }
    Text(stringResource(R.string.skew_hint), style = MaterialTheme.typography.bodySmall)
    if (vm.rollEndless) Stepper(stringResource(R.string.feed, Units.sign), vm.feed, 0..20, Units::number) { vm.chooseFeed(it) }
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
    val dismiss = { if (!vm.printing) { vm.endScan(); vm.printError = null; close() } }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.print)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                PrinterPicker(vm, withBluetooth)
                HorizontalDivider()
                PrintChecks(vm)
                if (vm.device?.blankFeed == true && vm.doc.endless) Text(stringResource(R.string.blank_feed, Units.length(30)), style = MaterialTheme.typography.bodySmall)
                Stepper(stringResource(R.string.copies), copies, 1..50) { copies = it }
                val counters = if (vm.printing) emptyList() else vm.doc.elements.flatMap { e -> Fields.find(e.text) }
                    .filter { it.type == Fields.Type.COUNTER && Fields.valid(it) }.map { it.value }.distinct()
                for (v in counters) Text(stringResource(R.string.counter_prints,
                    if (copies == 1) v else "$v – ${Fields.expand("{counter:$v}", step = copies - 1)}"), style = MaterialTheme.typography.bodySmall)
                DarknessStepper(vm)
                TextButton({ options = !options }) { Text(if (options) stringResource(R.string.less) else stringResource(R.string.fine_tuning)) }
                if (options) PrintTuning(vm)
                PrintStatus(vm)
            }
        },
        confirmButton = {
            Button({ withBluetooth { vm.print(copies) } }, enabled = vm.device != null && !vm.printing && vm.rollMatches && vm.fitsPrinter &&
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

/** Druckstärke; fehlt bei Druckern ohne bekanntes Kommando. */
@Composable
private fun DarknessStepper(vm: EditorViewModel) {
    val info by vm.printer.info.collectAsState()
    val d = info.niimbot?.takeIf { vm.device?.niimbot == true }?.model?.darkness ?: vm.device?.darkness ?: return
    val normal = stringResource(R.string.darkness_normal, d.normal)
    Stepper(stringResource(R.string.darkness), d.of(vm.density), d.range, { if (it == d.normal) normal else "$it" }) { vm.chooseDensity(it.takeIf { v -> v != d.normal }) }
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
    if (vm.cutCode) Text(stringResource(R.string.code_cut), color = MaterialTheme.colorScheme.error)
    if (!vm.fitsPrinter) return Text(stringResource(R.string.too_wide, Units.length(vm.doc.tapeMm), Units.length(vm.device!!.head / DOTS_PER_MM)), color = MaterialTheme.colorScheme.error)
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
private fun Stepper(label: String, value: Int, range: IntRange, show: (Int) -> String = { "$it" }, set: (Int) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Action(Icons.Default.Remove, stringResource(R.string.decrease, label), value > range.first) { set(value - 1) }
        Text(show(value))
        Action(Icons.Default.Add, stringResource(R.string.increase, label), value < range.last) { set(value + 1) }
    }
