package de.ashberg.labeldroid

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private const val MIN_BATTERY = 50

/** Firmware eines NIIMBOT-Druckers übertragen: Datei herunterladen, wählen, prüfen, bestätigen. */
@Composable
fun FirmwareDialog(vm: EditorViewModel, close: () -> Unit) {
    val uri = LocalUriHandler.current
    val view = LocalView.current
    val withBluetooth = rememberBluetooth(vm)
    val info by vm.printer.info.collectAsState()
    val state by vm.printer.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { vm.pickFirmware(it) } }
    DisposableEffect(vm.flashing) {
        view.keepScreenOn = vm.flashing
        onDispose { view.keepScreenOn = false }
    }
    val p = info.niimbot
    // Eine geprüfte Datei gilt nur für den Drucker, gegen den sie geprüft wurde.
    LaunchedEffect(p?.id, p?.firmware) { vm.clearFirmware() }

    FullScreen(stringResource(R.string.firmware), { if (!vm.flashing) { vm.clearFirmware(); vm.printError = null; close() } }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
                Text(stringResource(R.string.fw_warning), Modifier.padding(12.dp))
            }
            if (p == null) {
                if (!vm.flashing) Text(stringResource(R.string.fw_connect))
                if (state == Printer.State.CONNECTING) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (!vm.flashing) Button({ withBluetooth { vm.connect() } }) { Text(stringResource(R.string.connect)) }
            } else {
                Text(stringResource(R.string.fw_current, p.model.name, p.firmware?.toString() ?: "?", p.hardware?.toString() ?: "?"),
                    style = MaterialTheme.typography.titleMedium)
                p.firmware?.let { Text(stringResource(R.string.fw_same, it.toString(), it.major)) }
                val open = Firmware.withoutChip(p)
                if (open != null) Text(stringResource(R.string.fw_chip, p.firmware.toString(), open.toString()))
                OutlinedButton({ runCatching { uri.openUri(Firmware.url(p.model.name)) } }, Modifier.fillMaxWidth(), enabled = !vm.flashing) {
                    Text(stringResource(R.string.fw_download, p.model.name))
                }
                OutlinedButton({ pick.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !vm.flashing) {
                    Text(stringResource(R.string.fw_pick))
                }
                vm.firmware?.onSuccess { image ->
                    Text(stringResource(R.string.fw_ok, p.model.name, image.version.toString()))
                    if (image.version != p.firmware && image.version != open) Text(stringResource(R.string.fw_differs, p.firmware.toString()), color = MaterialTheme.colorScheme.error)
                    val low = (info.battery ?: 100) < MIN_BATTERY
                    if (low) Text(stringResource(R.string.fw_battery, MIN_BATTERY), color = MaterialTheme.colorScheme.error)
                    Button({ confirm = true }, Modifier.fillMaxWidth(), enabled = !vm.printing && !low,
                        colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.fw_flash, image.version.toString())) }
                }?.onFailure { Text(problem(it, p), color = MaterialTheme.colorScheme.error) }
            }
            if (vm.flashing) Text(stringResource(R.string.fw_running))
            PrintStatus(vm)
        }
    }
    val image = vm.firmware?.getOrNull()
    if (confirm && image != null && p != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.fw_flash, image.version.toString())) },
        text = { Text(stringResource(R.string.fw_confirm, p.model.name, p.firmware.toString(), image.version.toString())) },
        confirmButton = { TextButton({ confirm = false; vm.flashFirmware() }) { Text(stringResource(R.string.fw_go)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun problem(e: Throwable, p: Niimbot.Details): String {
    val r = e as? Firmware.Rejected ?: return stringResource(R.string.fw_unreadable)
    return when (r.problem) {
        Firmware.Problem.UNKNOWN_FILE -> stringResource(R.string.fw_unknown_file)
        Firmware.Problem.DAMAGED -> stringResource(R.string.fw_damaged)
        Firmware.Problem.WRONG_MODEL -> stringResource(R.string.fw_wrong_model, r.found, p.model.name)
        Firmware.Problem.WRONG_MAJOR -> stringResource(R.string.fw_wrong_major, r.found, p.firmware.toString())
        Firmware.Problem.NO_VERSION -> stringResource(R.string.fw_no_version)
    }
}
