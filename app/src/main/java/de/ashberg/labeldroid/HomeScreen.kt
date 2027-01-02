package de.ashberg.labeldroid

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

private enum class Page { NONE, LIBRARY, SETTINGS, PRINTER, ADD_PRINTER, ABOUT }

/** Alle gleich hoch, sonst springt die Seite beim Schieben. So breit, dass am Rand das nächste Etikett angeschnitten ist: Die Reihe lässt sich schieben. */
private val RECENT_WIDTH = 112.dp

/** Hauptmenü: neues Etikett, Bibliothek, letzte Etiketten, Einstellungen. */
@Composable
fun HomeScreen(vm: EditorViewModel) {
    var page by rememberSaveable { mutableStateOf(Page.NONE) }
    LaunchedEffect(Unit) { vm.loadLibrary() }
    LaunchedEffect(vm.showLibrary) { if (vm.showLibrary) { page = Page.LIBRARY; vm.showLibrary = false } }
    Scaffold { inner ->
        Box(Modifier.padding(inner).fillMaxSize(), Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary)
                // Bleibt einzeilig: Bei schmalem Bildschirm oder großer Schrift wird der Text kleiner.
                Text(stringResource(R.string.tagline), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    autoSize = TextAutoSize.StepBased(8.sp, 16.sp, 0.25.sp))
                if (page != Page.SETTINGS && page != Page.PRINTER && page != Page.ADD_PRINTER)
                    PrinterCard(vm, { page = Page.ADD_PRINTER }) { page = Page.PRINTER }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigButton(Icons.Default.Add, R.string.new_label, true, Modifier.weight(1f)) { vm.newDoc() }
                    BigButton(Icons.Default.CollectionsBookmark, R.string.library, false, Modifier.weight(1f)) { page = Page.LIBRARY }
                }
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { vm.openFile(it) } }
                Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                    // Für „.labeldroid“ kennt Android keinen Dateityp, deshalb sind alle Dateien wählbar.
                    SideButton(Icons.Default.FileOpen, R.string.cut_open, Modifier.weight(1f)) { pick.launch(arrayOf("*/*")) }
                    Box(Modifier.weight(1f)) {
                        var menu by remember { mutableStateOf(false) }
                        SideButton(Icons.Default.DocumentScanner, R.string.scan_label, Modifier.fillMaxWidth()) { menu = true }
                        ScanMenu(vm, false, menu) { menu = false }
                    }
                }
                if (vm.doc.elements.isNotEmpty()) {
                    Heading(R.string.continue_label)
                    Tile(vm, vm.doc, vm.name ?: stringResource(R.string.untitled), size(vm.doc)) {
                        vm.screen = EditorViewModel.Screen.EDITOR
                    }
                }
                // Die Bibliothek öffnet sich bei „Letzte“.
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { page = Page.LIBRARY }, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.last_labels), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Icon(Icons.AutoMirrored.Default.KeyboardArrowRight, null)
                }
                val recent = vm.library.recent.asSequence().filter { it.doc != vm.doc }.take(12).toList()
                val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                if (recent.isEmpty()) Text(stringResource(R.string.no_recent), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    items(recent, key = { it.name }) { e ->
                        Box(Modifier.width(RECENT_WIDTH)) { Tile(vm, e.doc, size(e.doc), date.format(Date(e.time)), ratio = 1.7f) { vm.openRecent(e.doc) } }
                    }
                    item(key = "more") {
                        Column(Modifier.width(RECENT_WIDTH).heightIn(min = 88.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { page = Page.LIBRARY }.padding(8.dp),
                            Arrangement.Center, Alignment.CenterHorizontally) {
                            Icon(Icons.AutoMirrored.Default.ArrowForward, null, tint = MaterialTheme.colorScheme.primary)
                            Text(stringResource(R.string.show_more), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        }
                    }
                }
                HorizontalDivider()
                MenuRow(Icons.Default.Settings, R.string.settings) { page = Page.SETTINGS }
                MenuRow(Icons.Default.Info, R.string.about) { page = Page.ABOUT }
            }
        }
    }
    when (page) {
        Page.LIBRARY -> LibraryDialog(vm) { page = Page.NONE }
        Page.SETTINGS -> SettingsDialog(vm) { page = Page.NONE }
        Page.PRINTER -> PrinterSettings(vm) { page = Page.NONE }
        Page.ADD_PRINTER -> PrinterSettings(vm, search = true) { page = Page.NONE }
        Page.ABOUT -> AboutDialog { page = Page.NONE }
        Page.NONE -> Unit
    }
}

private fun size(d: Doc) = sizeUnit(d.lengthMm, d.tapeMm, d.round)

@Composable
private fun Heading(id: Int) =
    Text(stringResource(id), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)

/** Überschrift, die ihren Abschnitt auf- und zuklappt. */
@Composable
private fun FoldHeading(id: Int, open: Boolean, toggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = toggle)
        .semantics { if (open) collapse { toggle(); true } else expand { toggle(); true } },
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(id), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
}

@Composable
private fun BigButton(icon: ImageVector, label: Int, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Card(onClick, modifier, colors = CardDefaults.cardColors(if (primary) c.primary else c.secondaryContainer,
        if (primary) c.onPrimary else c.onSecondaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 20.dp, horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(32.dp))
            Text(stringResource(label), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SideButton(icon: ImageVector, label: Int, modifier: Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.fillMaxHeight().heightIn(min = 56.dp), contentPadding = PaddingValues(12.dp, 8.dp)) {
        Icon(icon, null); Spacer(Modifier.width(8.dp)); Text(stringResource(label), textAlign = TextAlign.Center)
    }

@Composable
private fun MenuRow(icon: ImageVector, label: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 4.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(icon, null)
    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
}

/** Alles, was zum Drucker gehört: Auswahl, Rolle, Feinabstimmung, Einstellungen im Gerät, Firmware und Suche. [search] springt zur Suche und startet sie.
 * [connected] folgt, sobald ein hier ausgewählter Drucker verbunden ist. */
@Composable
private fun PrinterSettings(vm: EditorViewModel, search: Boolean = false, connected: (() -> Unit)? = null, close: () -> Unit) {
    val withBluetooth = rememberBluetooth(vm)
    var sizeDialog by remember { mutableStateOf(false) }
    val dismiss = { if (!vm.printing) { vm.endScan(); vm.printError = null; close() } }
    val state by vm.printer.state.collectAsState()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state, picked) {
        if (picked != null && picked == vm.device?.address && state == Printer.State.CONNECTED) { dismiss(); connected?.invoke() }
    }
    val scroll = rememberScrollState()
    var nearby by remember { mutableIntStateOf(0) }
    var tuning by rememberSaveable { mutableStateOf(false) }
    // Eingeklappt, damit die Suche darunter ohne Scrollen sichtbar bleibt.
    var inside by rememberSaveable { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (search && !started) { started = true; withBluetooth { vm.startScan() } } }
    // Der Abschnitt steht unten; mit jedem Treffer wird die Seite länger. Beim Aufklappen soll sie stehen bleiben.
    if (search && !tuning && !inside) LaunchedEffect(nearby, scroll.maxValue) {
        if (nearby > 0 && scroll.maxValue != Int.MAX_VALUE) scroll.animateScrollTo(minOf(nearby, scroll.maxValue))
    }
    FullScreen(stringResource(R.string.printer_settings), dismiss) {
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Heading(R.string.printer)
            CurrentPrinter(vm, withBluetooth, { picked = it.address }, full = true) {
                if (vm.device != null && !vm.printing) TextButton({ vm.forgetPrinter() }) { Text(stringResource(R.string.forget)) }
            }
            HorizontalDivider()

            Heading(R.string.loaded_labels)
            LoadedLabels(vm) { sizeDialog = true }
            HorizontalDivider()

            FoldHeading(R.string.fine_tuning, tuning) { tuning = !tuning }
            if (tuning) {
                val ready = vm.device != null && vm.roll != null
                var calibrate by rememberSaveable { mutableStateOf(false) }
                Button({ calibrate = true }, Modifier.fillMaxWidth(), enabled = ready && !vm.printing && vm.roll!!.first >= Calibration.MIN_LENGTH) {
                    Text(stringResource(R.string.calibrate))
                }
                if (calibrate) CalibrationDialog(vm) { calibrate = false }
                PrintTuning(vm)
                OutlinedButton({ withBluetooth { vm.printTest() } }, enabled = ready && !vm.printing) { Text(stringResource(R.string.test_print)) }
                Text(stringResource(if (ready) R.string.test_hint else R.string.test_needs), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()

            val nelko = vm.device?.nelko == true
            val niimbot = vm.device?.niimbot == true
            if (nelko || niimbot) {
                FoldHeading(R.string.settings, inside) { inside = !inside }
                if (inside && nelko) NelkoSettings(vm)
                if (inside && niimbot) {
                    DeviceSettings(vm)
                    var firmware by rememberSaveable { mutableStateOf(false) }
                    Heading(R.string.firmware)
                    Text(stringResource(R.string.fw_short), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton({ vm.printError = null; firmware = true }, enabled = !vm.printing) { Text(stringResource(R.string.fw_open)) }
                    if (firmware) FirmwareDialog(vm) { firmware = false }
                }
                HorizontalDivider()
            }

            Column(Modifier.onGloballyPositioned { nearby = it.positionInParent().y.toInt() }, Arrangement.spacedBy(8.dp)) {
                Heading(R.string.visible_printers)
                NearbyPrinters(vm, withBluetooth) { picked = it.address }
            }
        }
        // Außerhalb der Liste, damit Fortschritt und Fehler an jeder Stelle zu sehen sind.
        if (vm.printing || vm.printError != null) Column(Modifier.fillMaxWidth().padding(16.dp)) { PrintStatus(vm) }
    }
    if (sizeDialog) SizeDialog(
        vm, stringResource(R.string.loaded_labels), vm.rollPaper ?: vm.doc.paper, null, { sizeDialog = false },
    ) { p, _ -> vm.chooseRoll(p) }
}

/** Eingelegtes Papier, dazu der Inhalt des Rollenchips und die Größe, die er nennt. */
@Composable
fun LoadedLabels(vm: EditorViewModel, change: () -> Unit) {
    val info by vm.printer.info.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(vm.rollPaper?.let { paperName(it) } ?: stringResource(R.string.not_set), Modifier.weight(1f))
        TextButton(change) { Text(stringResource(R.string.change)) }
    }
    val chip = info.roll?.barcode
    // Nur der Nelko sagt verlässlich, dass kein Chip da ist.
    if (chip == null && info.nelko == null) return
    val told = if (chip == null) null else vm.told(info.roll)
    Text("NFC: " + if (chip == null) stringResource(R.string.nfc_none) else listOfNotNull(told?.let { paperName(it) }, chip).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (vm.otherChip(info.roll) != null) OutlinedButton({ vm.useChip() }, enabled = !vm.printing) { Text(stringResource(R.string.nfc_use)) }
}

/** Töne und Abschaltzeit, die der Drucker selbst speichert. */
@Composable
private fun DeviceSettings(vm: EditorViewModel) {
    val state by vm.printer.state.collectAsState()
    val info by vm.printer.info.collectAsState()
    val connected = state == Printer.State.CONNECTED
    LaunchedEffect(connected) { if (connected) vm.printerSettings() }
    Heading(R.string.device_settings)
    val s = info.settings
    if (!connected) return Text(stringResource(R.string.device_connect), style = MaterialTheme.typography.bodySmall)
    if (s == null) return Text(stringResource(R.string.device_reading), style = MaterialTheme.typography.bodySmall)
    if (s == Niimbot.Settings()) return Text(stringResource(R.string.device_none), style = MaterialTheme.typography.bodySmall)
    val ready = !vm.printing && !vm.settingsBusy
    @Composable
    fun toggle(label: Int, on: Boolean?, set: suspend (Niimbot, Boolean) -> Unit) {
        if (on != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f))
            Switch(on, { v -> vm.printerSettings { set(it, v) } }, Modifier.named(label), enabled = ready)
        }
    }
    toggle(R.string.sound_power, s.powerSound) { n, v -> n.setPowerSound(v) }
    toggle(R.string.sound_connect, s.connectSound) { n, v -> n.setConnectSound(v) }
    if (s.shutdown != null) Shutdown(listOf(R.string.shutdown_1, R.string.shutdown_2, R.string.shutdown_3, R.string.shutdown_4), s.shutdown - 1, ready) { i ->
        vm.printerSettings { it.setShutdown(i + 1) }
    }
}

@Composable
private fun Shutdown(steps: List<Int>, now: Int, ready: Boolean, pick: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    var menu by remember { mutableStateOf(false) }
    Text(stringResource(R.string.shutdown), Modifier.weight(1f))
    Box {
        TextButton({ menu = true }, enabled = ready) { Text(steps.getOrNull(now)?.let { stringResource(it) } ?: "?"); Icon(Icons.Default.ArrowDropDown, null) }
        DropdownMenu(menu, { menu = false }) {
            steps.forEachIndexed { i, label -> DropdownMenuItem({ Text(stringResource(label)) }, { menu = false; pick(i) }) }
        }
    }
}

@Composable
private fun NelkoSettings(vm: EditorViewModel) {
    val info by vm.printer.info.collectAsState()
    Heading(R.string.device_settings)
    val c = info.nelko ?: return Text(stringResource(R.string.device_connect), style = MaterialTheme.typography.bodySmall)
    val ready = !vm.printing && !vm.settingsBusy
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.beep), Modifier.weight(1f))
        Switch(c.beep, { v -> vm.nelkoSettings { it.setBeep(v) } }, Modifier.named(R.string.beep), enabled = ready)
    }
    Shutdown(listOf(R.string.shutdown_never, R.string.shutdown_1, R.string.shutdown_2, R.string.shutdown_60), c.timer, ready) { i ->
        vm.nelkoSettings { it.setTimer(i) }
    }
}

@Composable
private fun SettingsDialog(vm: EditorViewModel, close: () -> Unit) {
    val ctx = LocalContext.current
    var printer by rememberSaveable { mutableStateOf(false) }
    FullScreen(stringResource(R.string.settings), close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            MenuRow(Icons.Default.Print, R.string.printer_settings) { printer = true }
            HorizontalDivider()

            Heading(R.string.editor)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.snap_long), Modifier.weight(1f))
                Switch(vm.snapping, { vm.toggleSnapping() }, Modifier.named(R.string.snap_long))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ruler_inches), Modifier.weight(1f))
                Switch(vm.inches, { vm.chooseInches(it) }, Modifier.named(R.string.ruler_inches))
            }
            HorizontalDivider()

            Heading(R.string.print_offer)
            Text(stringResource(R.string.print_offer_info), style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ runCatching { ctx.startActivity(Intent(Settings.ACTION_PRINT_SETTINGS)) } }) { Text(stringResource(R.string.print_offer_open)) }
            HorizontalDivider()

            BackupSettings()
            HorizontalDivider()

            Heading(R.string.language)
            Text(stringResource(R.string.language_sys))
            if (Build.VERSION.SDK_INT >= 33) TextButton({
                runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
            }) { Text(stringResource(R.string.change)) }
        }
    }
    if (printer) PrinterSettings(vm, connected = close) { printer = false }
}

@Composable
private fun BackupSettings() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(Backup.enabled(ctx)) }
    Heading(R.string.backup)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.backup_switch), Modifier.weight(1f))
        Switch(on, { on = it; Backup.enable(ctx, it) }, Modifier.named(R.string.backup_switch))
    }
    Text(stringResource(if (on) R.string.backup_info else R.string.backup_off), style = MaterialTheme.typography.bodySmall)
    if (!on) return
    val last = remember { Backup.last(ctx) }
    Text(if (last == null) stringResource(R.string.backup_never)
        else stringResource(R.string.backup_last, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last.first))),
        style = MaterialTheme.typography.bodySmall)
    if (last != null && last.second > 0) Text(stringResource(R.string.backup_skipped, last.second), color = MaterialTheme.colorScheme.error)
    OutlinedButton({
        // Die Sicherungsseite heißt je nach Hersteller anders; notfalls die Einstellungen selbst.
        for (action in listOf("android.settings.BACKUP_AND_RESET_SETTINGS", Settings.ACTION_PRIVACY_SETTINGS, Settings.ACTION_SETTINGS))
            if (runCatching { ctx.startActivity(Intent(action)) }.isSuccess) break
    }) { Text(stringResource(R.string.backup_open)) }
}

private const val AUTHOR = "Folke Ashberg"

@Composable
private fun AboutDialog(close: () -> Unit) {
    val uri = LocalUriHandler.current
    var licenses by remember { mutableStateOf(false) }
    FullScreen(stringResource(R.string.about), close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.tagline), textAlign = TextAlign.Center)
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME))
            Text(stringResource(R.string.by, AUTHOR), style = MaterialTheme.typography.titleMedium)
            Button({ runCatching { uri.openUri("https://play.google.com/store/apps/details?id=de.ashberg.labeldroid") } }) { Text("Google Play") }
            OutlinedButton({ runCatching { uri.openUri("https://github.com/fashberg/labeldroid") } }) { Text("github.com/fashberg/labeldroid") }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.about_free), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            Text(stringResource(R.string.not_affiliated), style = MaterialTheme.typography.bodySmall)
            TextButton({ licenses = true }) { Text(stringResource(R.string.licenses)) }
        }
    }
    if (licenses) LicensesDialog { licenses = false }
}

@Composable
private fun LicensesDialog(close: () -> Unit) {
    val assets = LocalContext.current.assets
    val files = remember { assets.list("licenses").orEmpty().sorted() }
    var open by remember { mutableStateOf<String?>(null) }
    FullScreen(stringResource(R.string.licenses), close) {
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            items(files, key = { it }) { f ->
                Column(Modifier.fillMaxWidth().clickable { open = if (open == f) null else f }.padding(vertical = 10.dp)) {
                    Text(f.removeSuffix(".txt"))
                    if (open == f) Text(remember(f) { assets.open("licenses/$f").bufferedReader().readText() },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
