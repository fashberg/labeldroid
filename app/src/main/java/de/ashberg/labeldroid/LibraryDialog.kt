package de.ashberg.labeldroid

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun FullScreen(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Action(Icons.Default.Close, stringResource(R.string.close), onClick = close)
                }
                content()
            }
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryDialog(vm: EditorViewModel, close: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var category by rememberSaveable { mutableStateOf<Int?>(null) }
    var toDelete by remember { mutableStateOf<Library.Entry?>(null) }
    var allSizes by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadLibrary() }
    // Reihenfolge: eingelegte Größe zuerst, dann nach Länge und Breite.
    val mine = vm.templateSize
    val sizes = if (allSizes) listOf(mine) + (PRESETS - mine).sortedWith(compareBy({ it.first }, { it.second })) else listOf(mine)
    LaunchedEffect(allSizes, mine) { vm.loadTemplates(sizes) }

    FullScreen(stringResource(R.string.library), close) {
        PrimaryTabRow(tab) {
            listOf(stringResource(R.string.recent), stringResource(R.string.saved), stringResource(R.string.templates)).forEachIndexed { i, t ->
                Tab(tab == i, { tab = i }, text = { Text(t) })
            }
        }
        if (tab == 2) Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
            FilterChip(!allSizes, { allSizes = false }, { Text(stringResource(R.string.only_size, mine.first, mine.second)) })
            FilterChip(allSizes, { allSizes = true }, { Text(stringResource(R.string.all_sizes)) })
        }
        if (tab == 2) Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(category == null, { category = null }, { Text(stringResource(R.string.all)) })
            for (c in Templates.CATEGORIES) FilterChip(category == c, { category = c }, { Text(stringResource(c)) })
        }
        val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
        fun size(d: Doc) = "${d.lengthMm} × ${d.tapeMm} mm"
        val empty = when (tab) {
            0 -> stringResource(R.string.recent_empty).takeIf { vm.library.recent.isEmpty() }
            1 -> stringResource(R.string.saved_empty).takeIf { vm.library.saved.isEmpty() }
            else -> stringResource(R.string.templates_loading).takeIf { mine !in vm.templates }
        }
        if (empty != null) Text(empty, Modifier.padding(24.dp))
        key(tab, category, allSizes) {
            LazyVerticalGrid(
                GridCells.Adaptive(160.dp), Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (tab) {
                    0 -> items(vm.library.recent, key = { it.name }) { e ->
                        Tile(vm, e.doc, size(e.doc), date.format(Date(e.time)), { toDelete = e }) { vm.openRecent(e.doc); close() }
                    }
                    1 -> items(vm.library.saved, key = { it.name }) { e ->
                        Tile(vm, e.doc, e.name, size(e.doc), { toDelete = e }) { vm.openSaved(e); close() }
                    }
                    else -> for (z in sizes) {
                        val list = vm.templates[z].orEmpty().filter { category == null || it.category == category }
                        if (list.isEmpty()) continue
                        val label = "${z.first} × ${z.second} mm"
                        if (allSizes) item(label, span = { GridItemSpan(maxLineSpan) }) {
                            Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                        }
                        items(list, key = { "$label ${it.name}" }) { t ->
                            Tile(vm, t.doc, t.name, if (allSizes) label else stringResource(t.category), null) { vm.openTemplate(t); close() }
                        }
                    }
                }
            }
        }
    }
    toDelete?.let { e ->
        AlertDialog({ toDelete = null }, title = { Text(stringResource(R.string.delete_ask)) },
            text = { Text(if (tab == 1) stringResource(R.string.delete_saved, e.name) else stringResource(R.string.delete_recent)) },
            confirmButton = { TextButton({ vm.library.delete(e); toDelete = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ toDelete = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
fun Tile(vm: EditorViewModel, doc: Doc, title: String, sub: String, delete: (() -> Unit)?, open: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, doc) { value = withContext(Dispatchers.Default) { vm.renderer.render(doc) } }
    Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = open)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(320f / 112f).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(6.dp),
            Alignment.Center,
        ) {
            bmp?.let {
                Image(it.asImageBitmap(), null, Modifier.aspectRatio(doc.w / doc.h.toFloat()).clip(RoundedCornerShape(3.dp)).background(Color.White)
                    .border(0.5.dp, Color.Gray, RoundedCornerShape(3.dp)), contentScale = ContentScale.Fit)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(6.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(sub, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (delete != null) Action(Icons.Default.Delete, stringResource(R.string.delete_x, title), onClick = delete)
        }
    }
}

@Composable
fun FontDialog(vm: EditorViewModel, current: String, close: () -> Unit, import: () -> Unit) = FullScreen(stringResource(R.string.font), close) {
    TextButton({ close(); import() }) { Text(stringResource(R.string.font_load)) }
    LazyColumn {
        for ((group, list) in vm.fonts.all.groupBy { it.group }) {
            item(group) {
                Text(stringResource(group), Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            items(list, key = { it.id }) { f ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.edit { it.copy(font = f.id) }; close() }.padding(16.dp, 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val family = remember(f.id) { FontFamily(vm.fonts.typeface(f.id, false).first) }
                    Text(f.name, Modifier.weight(1f), fontFamily = family, fontSize = 22.sp)
                    if (f.id == current) Icon(Icons.Default.Check, stringResource(R.string.selected))
                }
            }
        }
    }
}

private val SYMBOLS = listOf(
    R.string.sym_party to "🎂🎁🎈🎉🎊🥳🍰🧁🥂🍾🎀👑🍭🍬🍫🎵",
    R.string.sym_winter to "🎄🎅⛄❄🦌⭐🌟🔔🕊👼🍪🧦🧸🌙✨🛷",
    R.string.sym_kitchen to "🍓🍒🍑🍐🍎🍊🍋🍇🫐🥝🍍🥭🍯🐝🌶🧄🧅🍅🥒🥕🌿🍄🌰🥚🥛🧀🍞🐟🥄🍴🧂🍵☕🍷🔥🧊",
    R.string.sym_office to "🏠🔑📁📂📎📌✂☎📞✉📧💻🖨🔌🔋📶💾🔒⚠⚡🚫✅❗📦🗑♻🔧🔨💡📚✏🗓⏰🧹🧺🧴💊",
    R.string.sym_nature to "🌱🌸🌹🌷🌼🌻🍀🍂🍁☀☁🌈💧🐶🐱🐾🐰🐣",
    R.string.sym_misc to "❤💕💌💍👶🎓✈🚗🚲⚽",
)

@Composable
fun SymbolDialog(close: () -> Unit, pick: (String) -> Unit) = FullScreen(stringResource(R.string.symbol), close) {
    val assets = LocalContext.current.assets
    val family = remember { FontFamily(android.graphics.Typeface.createFromAsset(assets, "fonts/$SYMBOL_FONT.ttf")) }
    LazyVerticalGrid(GridCells.Adaptive(56.dp), contentPadding = PaddingValues(12.dp)) {
        for ((group, chars) in SYMBOLS) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(stringResource(group), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            items(chars.codePoints().toArray().map { String(Character.toChars(it)) }) { s ->
                Box(Modifier.size(56.dp).clickable { pick(s); close() }, Alignment.Center) {
                    Text(s, fontFamily = family, fontSize = 30.sp)
                }
            }
        }
    }
}

/** Rahmengalerie, gezeigt in der Größe des offenen Etiketts. */
@Composable
fun FrameDialog(vm: EditorViewModel, close: () -> Unit) = FullScreen(stringResource(R.string.kind_rect), close) {
    var group by rememberSaveable { mutableStateOf<Int?>(null) }
    val current = vm.currentFrame?.takeIf { !it.filled }?.style
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
        FilterChip(group == null, { group = null }, { Text(stringResource(R.string.all)) })
        for ((g, _) in Decor.FRAME_GROUPS) FilterChip(group == g, { group = g }, { Text(stringResource(g)) })
    }
    key(group) {
        LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((g, frames) in Decor.FRAME_GROUPS) if (group == null || group == g) {
                item(g, span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(g), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                }
                items(frames, key = { it.first }) { (style, name) ->
                    val d = vm.doc.copy(elements = listOf(Decor.around(vm.doc, style)))
                    Tile(vm, d, stringResource(name), if (style == current) stringResource(R.string.selected) else "", null) { vm.setFrame(style); close() }
                }
            }
        }
    }
}
