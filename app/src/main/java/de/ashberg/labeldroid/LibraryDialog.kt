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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun FullScreen(title: String, close: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) =
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    actions()
                    Action(Icons.Default.Close, stringResource(R.string.close), onClick = close)
                }
                content()
            }
        }
    }

/** Ellipse über die ganze Fläche. */
val OvalShape = androidx.compose.foundation.shape.GenericShape { size, _ -> addOval(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)) }

/** Kategorie der selbst gespeicherten Vorlagen. */
private val OWN = R.string.cat_own

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryDialog(vm: EditorViewModel, close: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    var category by rememberSaveable { mutableStateOf<Int?>(null) }
    var toDelete by remember { mutableStateOf<Library.Entry?>(null) }
    var allSizes by rememberSaveable { mutableStateOf(false) }
    val exchange = rememberExchange(vm)
    LaunchedEffect(Unit) { vm.loadLibrary() }
    LaunchedEffect(vm.showTab) { vm.showTab?.let { category = null; pager.scrollToPage(it); vm.showTab = null } }
    // Reihenfolge: eingelegte Größe zuerst, dann nach Länge und Breite.
    val mine = vm.templateSize
    val sizes = if (allSizes) listOf(mine) + ((if (mine.second > Layout.BROAD.last) SHIP_PRESETS else if (mine.second > Layout.WIDE.last) WIDE_PRESETS + BROAD_PRESETS else if (isWide(mine.second)) WIDE_PRESETS else PRESETS) - mine).sortedWith(compareBy({ it.first }, { it.second })) else listOf(mine)
    LaunchedEffect(allSizes, mine, vm.templateRound) { vm.loadTemplates(sizes) }
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    fun size(d: Doc) = sizeUnit(d.lengthMm, d.tapeMm, d.round)
    val dismiss = { vm.exchangeNote = null; close() }

    FullScreen(stringResource(R.string.library), dismiss, {
        Box {
            var menu by remember { mutableStateOf(false) }
            Action(Icons.Default.MoreVert, stringResource(R.string.library_menu)) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.import_open)) }, { menu = false; exchange.import {} })
                DropdownMenuItem({ Text(stringResource(R.string.export_all)) }, { menu = false; exchange.exportAll() },
                    enabled = vm.library.run { saved.size + own.size + recent.size } > 0)
                DropdownMenuItem({ Text(stringResource(R.string.export_all_niimblue)) }, { menu = false; exchange.niimBlue(vm.allForNiimBlue()) },
                    enabled = vm.library.run { saved.size + own.size } > 0)
            }
        }
    }) {
        PrimaryTabRow(pager.targetPage) {
            listOf(stringResource(R.string.recent), stringResource(R.string.saved), stringResource(R.string.templates)).forEachIndexed { i, t ->
                Tab(pager.targetPage == i, { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(t) })
            }
        }
        vm.exchangeNote?.let { (text, failed) ->
            Text(text, Modifier.padding(16.dp, 8.dp), color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        HorizontalPager(pager, Modifier.weight(1f), verticalAlignment = Alignment.Top) { page ->
            Column(Modifier.fillMaxSize()) {
                if (page == 2) {
                    if (category != OWN) Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
                        FilterChip(!allSizes, { allSizes = false }, { Text(stringResource(R.string.only_size, sizeUnit(mine.first, mine.second, vm.templateRound))) })
                        FilterChip(allSizes, { allSizes = true }, { Text(stringResource(R.string.all_sizes)) })
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
                        FilterChip(category == null, { category = null }, { Text(stringResource(R.string.all)) })
                        for (c in listOf(OWN) + Templates.CATEGORIES.filter { it != Templates.SHIPPING || isWide(mine.second) && !vm.templateRound }) FilterChip(category == c, { category = c }, { Text(stringResource(c)) })
                    }
                }
                val empty = when (page) {
                    0 -> stringResource(R.string.recent_empty).takeIf { vm.library.recent.isEmpty() }
                    1 -> stringResource(R.string.saved_empty).takeIf { vm.library.saved.isEmpty() }
                    else -> if (category == OWN) stringResource(R.string.own_empty).takeIf { vm.library.own.isEmpty() }
                        else stringResource(R.string.templates_loading).takeIf { mine !in vm.templates }
                }
                if (empty != null) Text(empty, Modifier.padding(24.dp))
                @Composable
                fun entry(e: Library.Entry, title: String, sub: String, name: String, open: () -> Unit) = Tile(vm, e.doc, title, sub, TileMenu(
                    { exchange.export(Exchange.Label(name, page == 2, e.doc)) },
                    { toDelete = e })) { open(); dismiss() }
                key(category, allSizes) {
                    LazyVerticalGrid(
                        GridCells.Adaptive(160.dp), Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (page) {
                            0 -> items(vm.library.recent, key = { it.name }) { e ->
                                entry(e, size(e.doc), date.format(Date(e.time)), stringResource(R.string.untitled)) { vm.openRecent(e.doc) }
                            }
                            1 -> items(vm.library.saved, key = { it.name }) { e -> entry(e, e.name, size(e.doc), e.name) { vm.openSaved(e) } }
                            else -> {
                                // Eigene haben ihre feste Größe; beim Öffnen fragt die App, ob sie angepasst werden sollen.
                                val own = if (category == null || category == OWN) vm.library.own else emptyList()
                                if (own.isNotEmpty() && category == null) heading("own") { stringResource(OWN) }
                                items(own, key = { "own ${it.name}" }) { e -> entry(e, e.name, size(e.doc), e.name) { vm.openOwn(e) } }
                                if (category != OWN) for (z in sizes) {
                                    val list = vm.templates[z].orEmpty().filter { category == null || it.category == category }
                                    if (list.isEmpty()) continue
                                    val label = sizeUnit(z.first, z.second)
                                    if (allSizes || own.isNotEmpty()) heading(label) { label }
                                    items(list, key = { "$label ${it.name}" }) { t ->
                                        Tile(vm, t.doc, t.name, if (allSizes) label else stringResource(t.category)) { vm.openTemplate(t); dismiss() }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    toDelete?.let { e ->
        AlertDialog({ toDelete = null }, title = { Text(stringResource(if (e in vm.library.own) R.string.delete_template_ask else R.string.delete_ask)) },
            text = { Text(if (e in vm.library.recent) stringResource(R.string.delete_recent) else stringResource(R.string.delete_saved, e.name)) },
            confirmButton = { TextButton({ vm.library.delete(e); toDelete = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ toDelete = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

private fun LazyGridScope.heading(key: String, text: @Composable () -> String) = item(key, span = { GridItemSpan(maxLineSpan) }) {
    Text(text(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
}

class TileMenu(val export: () -> Unit, val delete: () -> Unit)

@Composable
fun Tile(vm: EditorViewModel, doc: Doc, title: String, sub: String, menu: TileMenu? = null, ratio: Float = if (doc.paperW < 2 * doc.paperH) 1.7f else 320f / 112f, open: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, doc) { value = withContext(Dispatchers.Default) { vm.renderer.render(doc) } }
    Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = open)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(ratio).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(6.dp),
            Alignment.Center,
        ) {
            bmp?.let {
                // Das ganze Etikett: Breitere haben oben und unten einen Streifen, den der Druckkopf nicht erreicht.
                Box(Modifier.aspectRatio(doc.paperW / doc.paperH.toFloat()).clip(if (doc.round) OvalShape else RoundedCornerShape(3.dp)).background(Color.White)
                    .border(0.5.dp, Color.Gray, if (doc.round) OvalShape else RoundedCornerShape(3.dp)), Alignment.Center) {
                    Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(doc.w / doc.paperW.toFloat()).aspectRatio(doc.w / doc.h.toFloat()), contentScale = ContentScale.Fit)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(6.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(sub, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (menu != null) Box {
                var shown by remember { mutableStateOf(false) }
                Action(Icons.Default.MoreVert, stringResource(R.string.menu_x, title)) { shown = true }
                DropdownMenu(shown, { shown = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.export_open)) }, { shown = false; menu.export() })
                    DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { shown = false; menu.delete() })
                }
            }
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
fun FrameDialog(vm: EditorViewModel, insert: Boolean, close: () -> Unit) = FullScreen(stringResource(R.string.kind_rect), close) {
    var group by rememberSaveable { mutableStateOf<Int?>(null) }
    // Auf runden Etiketten stehen die passenden Rahmen vorn.
    val groups = if (vm.doc.round) Decor.FRAME_GROUPS.sortedBy { it.first != R.string.shape_round } else Decor.FRAME_GROUPS
    val current = vm.currentFrame(insert)?.takeIf { !it.filled }?.style
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
        FilterChip(group == null, { group = null }, { Text(stringResource(R.string.all)) })
        for ((g, _) in groups) FilterChip(group == g, { group = g }, { Text(stringResource(g)) })
    }
    key(group) {
        LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((g, frames) in groups) if (group == null || group == g) {
                item(g, span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(g), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                }
                items(frames, key = { it.first }) { (style, name) ->
                    val d = vm.doc.copy(elements = listOf(Decor.around(vm.doc, style)))
                    Tile(vm, d, stringResource(name), if (style == current) stringResource(R.string.selected) else "") { vm.setFrame(style, insert); close() }
                }
            }
        }
    }
}
