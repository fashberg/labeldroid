package de.ashberg.labeldroid

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Ein Testetikett drucken, ablesen, fertig. Danach ist ein Kontrolldruck möglich, aber nicht nötig. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationDialog(vm: EditorViewModel, close: () -> Unit) {
    val (l, t) = vm.roll ?: return close()
    val withBluetooth = rememberBluetooth(vm)
    var answers by remember { mutableStateOf(emptyMap<Calibration.Ask, Set<Int>>()) }
    var result by remember { mutableStateOf<Calibration.Result?>(null) }
    val dismiss = { if (!vm.printing) { vm.printError = null; close() } }
    val done = result
    val doc = remember(done == null, l, t) { if (done == null) Calibration.label(vm.renderer, l, t) else vm.testLabel(l, t) }

    FullScreen(stringResource(R.string.calibrate), dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            if (done != null) {
                Text(stringResource(R.string.cal_saved), style = MaterialTheme.typography.titleLarge)
                done.edge?.let { Text(stringResource(R.string.cal_edge_result, Units.length(it / 8f))) }
                if ((done.edge ?: 0) > 12) Text(stringResource(R.string.cal_edge_wide), color = MaterialTheme.colorScheme.error)
                if (done.again) Text(stringResource(R.string.cal_again), color = MaterialTheme.colorScheme.error)
            }
            Preview(vm, doc)
            val print = { withBluetooth { vm.printLabel(doc) } }
            val canPrint = vm.device != null && !vm.printing
            if (done == null) Button(print, Modifier.fillMaxWidth(), canPrint) {
                Text(stringResource(if (vm.printing) R.string.printing else R.string.test_print))
            } else OutlinedButton(print, Modifier.fillMaxWidth(), canPrint) {
                Text(stringResource(if (vm.printing) R.string.printing else R.string.cal_check))
            }
            PrintStatus(vm)
            if (done != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(dismiss, enabled = !vm.printing) { Text(stringResource(R.string.done)) }
                    TextButton({ answers = emptyMap(); result = null }, enabled = !vm.printing) { Text(stringResource(R.string.cal_restart)) }
                }
                return@Column
            }
            Text(stringResource(R.string.cal_two), style = MaterialTheme.typography.bodySmall)
            // Endlosband wird von Hand abgerissen, dort gibt es seitlich nichts zu justieren.
            for (a in Calibration.Ask.entries) if (!a.rows || !vm.rollEndless) {
                val chosen = answers[a].orEmpty()
                Text(stringResource(a.text))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until Calibration.count(a, doc)) FilterChip(i in chosen, {
                        answers = answers + (a to when {
                            i in chosen -> chosen - i
                            a != Calibration.Ask.EDGE && chosen.size == 1 && abs(chosen.first() - i) == 1 -> chosen + i
                            else -> setOf(i)
                        })
                    }, { Text(Calibration.name(a, i)) })
                }
            }
            Button({
                val r = Calibration.evaluate(answers, doc)
                vm.correct(r)
                result = r
            }, Modifier.fillMaxWidth(), enabled = !vm.printing && answers.values.any { it.isNotEmpty() }) { Text(stringResource(R.string.cal_next)) }
        }
    }
}

@Composable
private fun Preview(vm: EditorViewModel, doc: Doc) {
    val bmp by produceState<Bitmap?>(null, doc) { value = withContext(Dispatchers.Default) { vm.renderer.render(doc) } }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.fillMaxWidth().aspectRatio(doc.paperW / doc.paperH.toFloat()).clip(shape).background(Color.White).border(1.dp, Color.Gray, shape),
        Alignment.Center,
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.None) }
    }
}
