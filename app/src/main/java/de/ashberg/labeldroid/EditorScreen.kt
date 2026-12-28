package de.ashberg.labeldroid

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class Dialog { NONE, LABEL, PRINT, SAVE, TEMPLATE, LIBRARY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel) {
    var dialog by rememberSaveable { mutableStateOf(Dialog.NONE) }
    var multi by rememberSaveable { mutableStateOf(false) }
    BackHandler { vm.goHome() }
    var menu by remember { mutableStateOf(false) }
    val exchange = rememberExchange(vm)
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let { vm.message = null; snackbar.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { Action(Icons.Default.Home, stringResource(R.string.home)) { vm.goHome() } },
                title = {
                    Column(Modifier.clickable(onClickLabel = stringResource(R.string.change_size)) { dialog = Dialog.LABEL }.padding(4.dp)) {
                        Text("${vm.doc.lengthMm} × ${vm.doc.tapeMm} mm" + if (vm.doc.endless) " ∞" else "", fontSize = 18.sp, maxLines = 1,
                            color = MaterialTheme.colorScheme.primary)
                        Text((vm.name ?: stringResource(R.string.untitled)) + if (vm.dirty) " •" else "", fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    Action(Icons.Default.Save, stringResource(R.string.save), vm.dirty || vm.name == null) {
                        vm.name?.let { vm.saveAs(it) } ?: run { dialog = Dialog.SAVE }
                    }
                    Action(Icons.Default.CollectionsBookmark, stringResource(R.string.library)) { dialog = Dialog.LIBRARY }
                    Action(Icons.Default.Print, stringResource(R.string.print)) { dialog = Dialog.PRINT }
                    Box {
                        Action(Icons.Default.MoreVert, stringResource(R.string.menu)) { menu = true }
                        DropdownMenu(menu, { menu = false }) {
                            fun close(f: () -> Unit) = { menu = false; f() }
                            DropdownMenuItem({ Text(stringResource(R.string.new_short)) }, close { vm.newDoc() })
                            DropdownMenuItem({ Text(stringResource(R.string.library_open)) }, close { dialog = Dialog.LIBRARY })
                            DropdownMenuItem({ Text(stringResource(R.string.save_as_open)) }, close { dialog = Dialog.SAVE })
                            DropdownMenuItem({ Text(stringResource(R.string.save_template_open)) }, close { dialog = Dialog.TEMPLATE })
                            DropdownMenuItem({ Text(stringResource(R.string.export_open)) }, close {
                                exchange.export(Exchange.Label(vm.name ?: vm.str(R.string.untitled), false, vm.doc))
                            })
                            DropdownMenuItem({ Text(stringResource(R.string.export_niimblue)) }, close {
                                exchange.niimBlue(listOf(Exchange.Label(vm.name ?: vm.str(R.string.untitled), false, vm.doc)))
                            })
                            DropdownMenuItem({ Text(stringResource(R.string.import_open)) }, close { exchange.import { dialog = Dialog.LIBRARY } })
                            DropdownMenuItem({ Text(stringResource(R.string.select_all)) }, close { vm.selectAll() })
                        }
                    }
                },
            )
        },
    ) { inner ->
        BoxWithConstraints(Modifier.padding(inner).consumeWindowInsets(inner).imePadding().fillMaxSize()) {
            val openTemplates = { vm.showTab = 2; dialog = Dialog.LIBRARY }
            val canvasBg = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
            if (maxWidth > maxHeight && maxWidth > 600.dp) Row {
                Box(canvasBg.weight(1.4f).fillMaxHeight(), Alignment.Center) {
                    LabelCanvas(vm, multi, this@BoxWithConstraints.maxHeight)
                }
                Panel(vm, multi, { multi = it }, openTemplates, Modifier.weight(1f))
            } else Column {
                LabelCanvas(vm, multi, this@BoxWithConstraints.maxHeight * 0.45f, canvasBg)
                Panel(vm, multi, { multi = it }, openTemplates, Modifier.weight(1f))
            }
            if (vm.pad) ArrowPad(vm, Modifier.align(Alignment.BottomEnd).padding(12.dp))
        }
    }

    when (dialog) {
        Dialog.LABEL -> LabelDialog(vm) { dialog = Dialog.NONE }
        Dialog.PRINT -> PrintDialog(vm) { dialog = Dialog.NONE }
        Dialog.SAVE -> SaveDialog(vm) { dialog = Dialog.NONE }
        Dialog.TEMPLATE -> TemplateDialog(vm) { dialog = Dialog.NONE }
        Dialog.LIBRARY -> LibraryDialog(vm) { dialog = Dialog.NONE }
        Dialog.NONE -> Unit
    }
}

@Composable
fun Action(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    Hint(label) { IconButton(onClick, enabled = enabled) { Icon(icon, label) } }

/** Zeigt [text] beim Gedrückthalten über dem Bedienelement. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Hint(text: String, content: @Composable () -> Unit) = TooltipBox(
    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
    tooltip = { PlainTooltip { Text(text) } },
    state = rememberTooltipState(),
    content = content,
)

@Composable
private fun Scroller(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
    Arrangement.spacedBy(6.dp), Alignment.CenterVertically, content,
)

@Composable
private fun Insert(label: Int, hint: Int, icon: ImageVector, onClick: () -> Unit) = Hint(stringResource(hint)) {
    AssistChip(onClick, { Text(stringResource(label)) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) })
}

@Composable
private fun Panel(vm: EditorViewModel, multi: Boolean, setMulti: (Boolean) -> Unit, openTemplates: () -> Unit, modifier: Modifier) {
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.importImage(it) }
    }
    var symbols by remember { mutableStateOf(false) }
    var frames by remember { mutableStateOf(false) }
    if (frames) FrameDialog(vm) { frames = false }
    if (symbols) SymbolDialog({ symbols = false }) { vm.add(Kind.TEXT, symbol = it) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        Scroller {
            Insert(R.string.kind_text, R.string.hint_text, Icons.Default.TextFields) { vm.add(Kind.TEXT) }
            Insert(R.string.kind_rect, R.string.hint_rect, Icons.Default.CropLandscape) { frames = true }
            Insert(R.string.symbol, R.string.hint_symbol, Icons.Default.EmojiEmotions) { symbols = true }
            Insert(R.string.kind_line, R.string.hint_line, Icons.Default.HorizontalRule) { vm.add(Kind.LINE) }
            Insert(R.string.kind_image, R.string.hint_image, Icons.Default.Image) {
                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            Insert(R.string.kind_qr, R.string.hint_qr, Icons.Default.QrCode2) { vm.add(Kind.QR) }
            Insert(R.string.kind_barcode, R.string.hint_barcode, Icons.Default.ViewWeek) { vm.add(Kind.BARCODE) }
            Box {
                var menu by remember { mutableStateOf(false) }
                Insert(R.string.field_text, R.string.hint_field, Icons.Default.DataObject) { menu = true }
                FieldMenu(menu, vm.linkTargets(null).isNotEmpty(), { menu = false }) { vm.add(Kind.TEXT, text = vm.newField(it)) }
            }
        }
        Scroller {
            Hint(stringResource(R.string.hint_snap)) { FilterChip(vm.snapping, { vm.toggleSnapping() }, { Text(stringResource(R.string.snap)) }) }
            Hint(stringResource(R.string.hint_multi)) { FilterChip(multi, { setMulti(!multi) }, { Text(stringResource(R.string.multi)) }) }
            Action(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo), vm.canUndo) { vm.undo() }
            Action(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo), vm.canRedo) { vm.redo() }
            Hint(stringResource(R.string.hint_pad)) {
                IconToggleButton(vm.pad, { vm.pad = it }, colors = IconButtonDefaults.iconToggleButtonColors(
                    checkedContainerColor = MaterialTheme.colorScheme.primary, checkedContentColor = MaterialTheme.colorScheme.onPrimary)) {
                    Icon(Icons.Default.OpenWith, stringResource(R.string.pad))
                }
            }
        }
        HorizontalDivider()
        val sel = vm.selected
        if (sel.isEmpty()) {
            Text(stringResource(R.string.editor_hint), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (vm.doc.elements.isEmpty()) Button(openTemplates, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp).heightIn(min = 64.dp)) {
                Icon(Icons.Default.CollectionsBookmark, null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.open_gallery), style = MaterialTheme.typography.titleMedium)
            }
        } else {
            AlignTools(vm, sel)
            HorizontalDivider()
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
                sel.singleOrNull()?.let { Properties(vm, it) }
                    ?: if (sel.all { it.kind == Kind.TEXT && !it.isSymbol }) TextStyle(vm, sel.first()) else Unit
            }
        }
    }
}

/** Schwebendes Pfeilkreuz: ein Tipp verschiebt um einen Druckpunkt, Halten läuft weiter. */
@Composable
private fun ArrowPad(vm: EditorViewModel, modifier: Modifier) =
    Surface(modifier, RoundedCornerShape(28.dp), MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, shadowElevation = 6.dp) {
        val any = vm.selected.isNotEmpty()
        Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Arrow(Icons.Default.KeyboardArrowUp, R.string.move_up, any && !vm.lockY) { vm.nudge(0, -1) }
            Row {
                Arrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.move_left, any && !vm.lockX) { vm.nudge(-1, 0) }
                IconButton({ vm.pad = false }) { Icon(Icons.Default.Close, stringResource(R.string.close), Modifier.size(18.dp)) }
                Arrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.move_right, any && !vm.lockX) { vm.nudge(1, 0) }
            }
            Arrow(Icons.Default.KeyboardArrowDown, R.string.move_down, any && !vm.lockY) { vm.nudge(0, 1) }
        }
    }

@Composable
private fun Arrow(icon: ImageVector, label: Int, enabled: Boolean, step: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var held by remember { mutableStateOf(false) }
    val move by rememberUpdatedState(step)
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        held = false
        delay(400)
        held = true
        while (true) { move(); delay(60) }
    }
    FilledTonalIconButton({ if (!held) step(); held = false }, enabled = enabled, interactionSource = source) {
        Icon(icon, stringResource(label), Modifier.size(32.dp))
    }
}

/** Richtungspfeil mit kleinem Schloss; eingefärbt heißt gesperrt. */
@Composable
private fun LockToggle(icon: ImageVector, label: String, on: Boolean, set: (Boolean) -> Unit) = Hint(label) {
    IconToggleButton(on, set, colors = IconButtonDefaults.iconToggleButtonColors(
        checkedContainerColor = MaterialTheme.colorScheme.primary, checkedContentColor = MaterialTheme.colorScheme.onPrimary)) {
        Box(Modifier.size(30.dp)) {
            Icon(icon, label, Modifier.size(22.dp).align(Alignment.TopStart))
            Icon(if (on) Icons.Default.Lock else Icons.Default.LockOpen, null, Modifier.size(13.dp).align(Alignment.BottomEnd))
        }
    }
}

@Composable
private fun AlignTools(vm: EditorViewModel, sel: List<Element>) {
    var toFirst by remember(sel.size > 1) { mutableStateOf(sel.size > 1) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun cell(content: @Composable () -> Unit) = Box(Modifier.weight(1f), Alignment.Center) { content() }
        for ((icon, label, to) in listOf(
            Triple(Icons.AutoMirrored.Filled.AlignHorizontalLeft, R.string.align_left, AlignTo.LEFT),
            Triple(Icons.Default.AlignHorizontalCenter, R.string.align_hcenter, AlignTo.H_CENTER),
            Triple(Icons.AutoMirrored.Filled.AlignHorizontalRight, R.string.align_right, AlignTo.RIGHT),
            Triple(Icons.Default.AlignVerticalTop, R.string.align_top, AlignTo.TOP),
            Triple(Icons.Default.AlignVerticalCenter, R.string.align_vcenter, AlignTo.V_CENTER),
            Triple(Icons.Default.AlignVerticalBottom, R.string.align_bottom, AlignTo.BOTTOM),
        )) cell { Action(icon, stringResource(label)) { vm.align(to, !toFirst) } }
        cell { LockToggle(Icons.Default.SwapVert, stringResource(R.string.lock_v), vm.lockY) { vm.lockY = it } }
        cell { LockToggle(Icons.Default.SwapHoriz, stringResource(R.string.lock_h), vm.lockX) { vm.lockX = it } }
    }
    if (sel.size > 1) Scroller {
        Text(stringResource(R.string.align_to))
        Hint(stringResource(R.string.hint_first)) { FilterChip(toFirst, { toFirst = true }, { Text(stringResource(R.string.first_element)) }) }
        Hint(stringResource(R.string.hint_label)) { FilterChip(!toFirst, { toFirst = false }, { Text(stringResource(R.string.label)) }) }
        if (sel.size > 2) {
            Action(Icons.Default.HorizontalDistribute, stringResource(R.string.dist_h)) { vm.distribute(true) }
            Action(Icons.Default.VerticalDistribute, stringResource(R.string.dist_v)) { vm.distribute(false) }
        }
    }
    Scroller {
        Action(Icons.Default.Rotate90DegreesCw, stringResource(R.string.rotate)) { vm.rotate() }
        Action(Icons.Default.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicate() }
        Action(Icons.Default.FlipToFront, stringResource(R.string.to_front)) { vm.reorder(true) }
        Action(Icons.Default.FlipToBack, stringResource(R.string.to_back)) { vm.reorder(false) }
        Action(Icons.Default.Delete, stringResource(R.string.delete)) { vm.delete() }
    }
}

@Composable
private fun Properties(vm: EditorViewModel, e: Element) {
    if (e.isSymbol) {
        SymbolStyle(vm, e)
        return
    }
    if (e.kind == Kind.TEXT || e.kind == Kind.QR || e.kind == Kind.BARCODE) {
        val problem = vm.renderer.problem(e)
        val hint = problem ?: if (e.kind != Kind.TEXT && vm.renderer.moduleDots(e) == 1)
            R.string.code_fine else null
        // Platzhalter erscheinen als Hinweis, damit man direkt lostippen kann.
        val shown = if (e.placeholder) "" else e.text
        // Unveränderter Starttext ist markiert, damit ein eingefügtes Feld ihn ersetzt.
        var typed by remember(e.id) {
            mutableStateOf(TextFieldValue(shown, if (shown in STARTERS) TextRange(0, shown.length) else TextRange(shown.length)))
        }
        val value = if (typed.text == shown) typed else TextFieldValue(shown, TextRange(shown.length))
        fun type(v: TextFieldValue) { typed = v; if (v.text != shown) vm.edit("text") { it.copy(text = v.text) } }
        fun insert(token: String) {
            val s = value.selection
            // Eine gerade getippte Klammer wird Teil des Platzhalters.
            val from = if (s.min > 0 && value.text[s.min - 1] == '{') s.min - 1 else s.min
            type(TextFieldValue(value.text.replaceRange(from, s.max, token), TextRange(from + token.length)))
        }
        OutlinedTextField(
            value, ::type, Modifier.fillMaxWidth(),
            trailingIcon = if ('{' in shown || vm.linkTargets(e).isEmpty()) null else ({
                Hint(stringResource(R.string.hint_link)) {
                    IconButton({ insert(vm.newField(Fields.Type.LINK, e)) }) { Icon(Icons.Default.Link, stringResource(R.string.hint_link)) }
                }
            }),
            placeholder = { Text(e.text) },
            label = { Text(if (e.placeholder) stringResource(R.string.fill_in, e.text) else if (e.kind == Kind.TEXT) stringResource(R.string.kind_text) else stringResource(R.string.content)) },
            isError = problem != null, supportingText = hint?.let { { Text(stringResource(it)) } },
            singleLine = e.kind == Kind.BARCODE,
            keyboardOptions = if (e.kind == Kind.BARCODE && e.ean) KeyboardOptions(keyboardType = KeyboardType.Number)
                else KeyboardOptions.Default,
        )
        if ('{' in shown) FieldRow(vm, e, ::insert)
    }
    when (e.kind) {
        Kind.TEXT -> TextStyle(vm, e)
        Kind.QR -> Unit
        Kind.BARCODE -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint(stringResource(R.string.hint_code128)) { FilterChip(!e.ean, { vm.edit { it.copy(ean = false) } }, { Text("Code 128") }) }
            Hint(stringResource(R.string.hint_ean)) { FilterChip(e.ean, { vm.edit { it.copy(ean = true) } }, { Text("EAN-13") }) }
            Hint(stringResource(R.string.hint_caption)) { FilterChip(e.caption, { vm.edit { it.copy(caption = !e.caption) } }, { Text(stringResource(R.string.caption)) }) }
        }
        Kind.IMAGE -> {
            vm.renderer.problem(e)?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            Hint(stringResource(R.string.hint_dither)) { FilterChip(e.dither, { vm.edit { it.copy(dither = !e.dither) } }, { Text(stringResource(R.string.dither)) }) }
            Labeled(stringResource(R.string.threshold), e.threshold.toString()) {
                Slider(e.threshold.toFloat(), { v -> vm.edit("thr") { it.copy(threshold = v.roundToInt()) } },
                    Modifier.named(R.string.threshold), valueRange = 10f..245f)
            }
        }
        Kind.LINE, Kind.RECT -> {
            if (e.kind == Kind.RECT) Hint(stringResource(R.string.hint_filled)) { FilterChip(e.filled, { vm.edit { it.copy(filled = !e.filled) } }, { Text(stringResource(R.string.filled)) }) }
            if (!e.filled) StyleRow(vm, e)
            if (!e.filled) Labeled(stringResource(R.string.stroke), stringResource(R.string.n_dots, e.stroke.roundToInt())) {
                Slider(e.stroke, { v -> vm.edit("stroke") { it.copy(stroke = v.roundToInt().toFloat()) } },
                    Modifier.named(R.string.stroke), valueRange = 1f..24f)
            }
            WhiteChip(vm, e)
        }
    }
}

private val STARTERS = setOf("Text", "https://", "12345678")

@Composable
private fun FieldMenu(open: Boolean, links: Boolean, close: () -> Unit, pick: (Fields.Type) -> Unit) = DropdownMenu(open, close) {
    for (t in Fields.Type.entries) if (links || t != Fields.Type.LINK) DropdownMenuItem({ Text(stringResource(t.label)) }, { close(); pick(t) })
}

/** Einfügen von Datum, Uhrzeit und Zähler; vorhandene Felder zeigen ihren jetzigen Wert und lassen sich einstellen. */
@Composable
private fun FieldRow(vm: EditorViewModel, e: Element, insert: (String) -> Unit) {
    var editing by remember(e.id) { mutableStateOf<Int?>(null) }
    val fields = Fields.find(e.text)
    var menu by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        fields.forEachIndexed { i, f ->
            InputChip(true, { editing = i }, { Text("${stringResource(f.type.label)}: ${Fields.expand(e.text.substring(f.range), refs = e.refs).replace('\n', ' ').take(24)}") },
                trailingIcon = { Icon(Icons.Default.Edit, stringResource(R.string.field_edit), Modifier.size(16.dp)) })
        }
        Box {
            Hint(stringResource(R.string.hint_field)) {
                AssistChip({ menu = true }, { Text(stringResource(R.string.field_add)) }, leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
            }
            FieldMenu(menu, vm.linkTargets(e).isNotEmpty(), { menu = false }) { insert(vm.newField(it, e)) }
        }
    }
    editing?.let(fields::getOrNull)?.let { f ->
        FieldDialog(vm, e, f, { editing = null }) { v ->
            vm.rememberFormat(f.type, v)
            vm.edit { it.copy(text = Fields.withValue(it.text, f, v)) }
        }
    }
}

@Composable
private fun WhiteChip(vm: EditorViewModel, e: Element) =
    Hint(stringResource(R.string.hint_white)) { FilterChip(e.white, { vm.edit { it.copy(white = !e.white) } }, { Text(stringResource(R.string.white)) }) }

/** Beschriftung für Vorleseprogramme. */
@Composable
fun Modifier.named(label: Int): Modifier { val text = stringResource(label); return semantics { contentDescription = text } }

@Composable
private fun Labeled(name: String, value: String, content: @Composable () -> Unit) = Column {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(name); Text(value) }
    content()
}

@Composable
private fun SizeSlider(vm: EditorViewModel, e: Element) =
    Labeled(stringResource(R.string.size), stringResource(R.string.n_dots, e.size.roundToInt())) {
        Slider(e.size.coerceIn(8f, 160f), { v -> vm.edit("size") { it.copy(size = v.roundToInt().toFloat()) } },
            Modifier.named(R.string.size), valueRange = 8f..160f)
    }

@Composable
private fun SymbolStyle(vm: EditorViewModel, e: Element) {
    var open by remember { mutableStateOf(false) }
    if (open) SymbolDialog({ open = false }) { s -> vm.edit { it.copy(text = s) } }
    OutlinedButton({ open = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.change_symbol)) }
    SizeSlider(vm, e)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Hint(stringResource(R.string.hint_heavy)) { FilterChip(e.bold, { vm.edit { it.copy(bold = !e.bold) } }, { Text(stringResource(R.string.heavy)) }) }
        WhiteChip(vm, e)
    }
}

@Composable
private fun StyleRow(vm: EditorViewModel, e: Element) {
    if (e.kind == Kind.RECT) {
        var open by remember { mutableStateOf(false) }
        if (open) FrameDialog(vm) { open = false }
        val name = Decor.FRAMES.find { it.first == e.style }?.second ?: R.string.style_plain
        OutlinedButton({ open = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.frame_x, stringResource(name))) }
        return
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        for ((id, name) in Decor.LINES)
            FilterChip(e.style == id, { vm.edit { it.copy(style = id) } }, { Text(stringResource(name)) })
    }
}

/** Wirkt auf alle ausgewählten Texte; [e] liefert die angezeigten Werte. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextStyle(vm: EditorViewModel, e: Element) {
    var open by remember { mutableStateOf(false) }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importFont(it) }
    }
    if (open) FontDialog(vm, e.font, { open = false }, { pickFont.launch(arrayOf("*/*")) })
    OutlinedButton({ open = true }, Modifier.fillMaxWidth()) {
        Icon(Icons.Default.FontDownload, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.font_is, vm.fonts.name(e.font)))
    }
    SizeSlider(vm, e)
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun toggle(on: Boolean, icon: ImageVector, label: String, f: (Element) -> Element) =
            Hint(label) { FilledTonalIconToggleButton(on, { vm.edit(null, f) }) { Icon(icon, label) } }
        toggle(e.align == HAlign.LEFT, Icons.AutoMirrored.Filled.FormatAlignLeft, stringResource(R.string.text_left)) { it.copy(align = HAlign.LEFT) }
        toggle(e.align == HAlign.CENTER, Icons.Default.FormatAlignCenter, stringResource(R.string.text_center)) { it.copy(align = HAlign.CENTER) }
        toggle(e.align == HAlign.RIGHT, Icons.AutoMirrored.Filled.FormatAlignRight, stringResource(R.string.text_right)) { it.copy(align = HAlign.RIGHT) }
        Spacer(Modifier.width(12.dp))
        toggle(e.bold, Icons.Default.FormatBold, stringResource(R.string.bold)) { it.copy(bold = !e.bold) }
        toggle(e.italic, Icons.Default.FormatItalic, stringResource(R.string.italic)) { it.copy(italic = !e.italic) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Hint(stringResource(R.string.text_box)) {
            FilledTonalIconToggleButton(e.boxed, { vm.toggleBox() }) { Icon(Icons.AutoMirrored.Filled.WrapText, stringResource(R.string.text_box)) }
        }
        Spacer(Modifier.width(12.dp))
        for ((v, icon, label) in listOf(
            Triple(VAlign.TOP, Icons.Default.VerticalAlignTop, R.string.text_top),
            Triple(VAlign.CENTER, Icons.Default.VerticalAlignCenter, R.string.text_middle),
            Triple(VAlign.BOTTOM, Icons.Default.VerticalAlignBottom, R.string.text_bottom),
        )) Hint(stringResource(label)) {
            FilledTonalIconToggleButton(e.boxed && e.valign == v, { vm.edit { it.copy(valign = v) } }, enabled = e.boxed) { Icon(icon, stringResource(label)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Hint(stringResource(R.string.hint_fill)) { AssistChip({ vm.fitText() }, { Text(stringResource(R.string.fill_label)) },
            leadingIcon = { Icon(Icons.Default.FitScreen, null, Modifier.size(18.dp)) }) }
        WhiteChip(vm, e)
    }
}
