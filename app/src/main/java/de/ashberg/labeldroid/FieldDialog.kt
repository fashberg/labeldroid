package de.ashberg.labeldroid

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.ZonedDateTime

/** Format eines Datumsfelds oder nächster Wert eines Zählers. */
@Composable
fun FieldDialog(vm: EditorViewModel, field: Fields.Field, close: () -> Unit, apply: (String) -> Unit) {
    var value by remember { mutableStateOf(field.value) }
    val now = remember { ZonedDateTime.now() }
    val counter = field.type == Fields.Type.COUNTER
    val clean = value.none { it in "{}\n" }
    val sample = if (!clean) null else if (counter) {
        Fields.next(value)?.let { b -> listOf(value, b, Fields.next(b)).joinToString(", ") + " …" }
    } else Fields.format(value, now)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(field.type.label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (f in vm.fieldFormats(field.type)) Row(
                    Modifier.fillMaxWidth().clickable { value = f }, verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(value == f, { value = f })
                    Text(Fields.format(f, now).orEmpty())
                }
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true, isError = sample == null,
                    label = { Text(stringResource(if (counter) R.string.counter_next else R.string.field_format)) },
                    supportingText = { Text(sample ?: stringResource(if (counter) R.string.counter_bad else R.string.field_invalid)) })
                Text(stringResource(if (counter) R.string.counter_help else R.string.format_help), Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ apply(value); close() }, enabled = sample != null) { Text(stringResource(R.string.apply)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    )
}
