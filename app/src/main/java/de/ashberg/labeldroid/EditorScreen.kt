package de.ashberg.labeldroid

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
                        Text(sizeUnit(vm.doc.lengthMm, vm.doc.tapeMm, vm.doc.round) + if (vm.doc.endless) " ∞" else "", fontSize = 18.sp, maxLines = 1,
                            color = MaterialTheme.colorScheme.primary)
                        Text((vm.name ?: stringResource(R.string.untitled)) + if (vm.dirty) " •" else "", fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    Action(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo), vm.canUndo) { vm.undo() }
                    Action(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo), vm.canRedo) { vm.redo() }
                    Action(Icons.Default.Print, stringResource(R.string.print)) { dialog = Dialog.PRINT }
                    Box {
                        Action(Icons.Default.MoreVert, stringResource(R.string.menu)) { menu = true }
                        DropdownMenu(menu, { menu = false }) {
                            fun close(f: () -> Unit) = { menu = false; f() }
                            DropdownMenuItem({ Text(stringResource(R.string.save)) }, close { vm.name?.let { vm.saveAs(it) } ?: run { dialog = Dialog.SAVE } },
                                enabled = vm.dirty || vm.name == null)
                            DropdownMenuItem({ Text(stringResource(R.string.new_label)) }, close { vm.newDoc() })
                            DropdownMenuItem({ Text(stringResource(R.string.library_open)) }, close { dialog = Dialog.LIBRARY })
                            DropdownMenuItem({ Text(stringResource(R.string.save_as_open)) }, close { dialog = Dialog.SAVE })
                            DropdownMenuItem({ Text(stringResource(R.string.save_template_open)) }, close { dialog = Dialog.TEMPLATE })
                            DropdownMenuItem({ Text(stringResource(R.string.export_open)) }, close {
                                exchange.export(Exchange.Label(vm.name ?: vm.str(R.string.untitled), false, vm.doc))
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
            @Composable
            fun canvas(modifier: Modifier) = Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                LabelCanvas(vm, multi, { multi = it }, Modifier.fillMaxSize())
                if (vm.pad) ArrowPad(vm, Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
            if (maxWidth > maxHeight && maxWidth > 600.dp) Row {
                canvas(Modifier.weight(1.4f).fillMaxHeight())
                Panel(vm, openTemplates, Modifier.weight(1f).fillMaxHeight())
            } else Column {
                canvas(Modifier.weight(1f).fillMaxWidth())
                Panel(vm, openTemplates, Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * 0.6f))
            }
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

/** Kachel mit Zeichen und Name zum Einfügen. */
@Composable
private fun Insert(label: Int, hint: Int, icon: ImageVector, onClick: () -> Unit) = Hint(stringResource(hint)) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer).clickable(role = Role.Button, onClick = onClick)
            .height(56.dp).widthIn(min = 68.dp).padding(horizontal = 8.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

private enum class Tool(val label: Int) { NEW(R.string.new_short), TEXT(R.string.kind_text), FORMAT(R.string.field_format), POSITION(R.string.position) }

private fun written(e: Element) = !e.isSymbol && (e.kind == Kind.TEXT || e.kind == Kind.QR || e.kind == Kind.BARCODE)

/** Ob es im Reiter für diese Auswahl etwas einzustellen gibt. */
private fun useful(tab: Tool, sel: List<Element>): Boolean {
    val texts = sel.isNotEmpty() && sel.all { it.kind == Kind.TEXT && !it.isSymbol }
    return when (tab) {
        Tool.NEW -> true
        Tool.TEXT -> texts || sel.size == 1 && (written(sel[0]) || sel[0].kind == Kind.TABLE)
        Tool.FORMAT -> texts || sel.size == 1
        Tool.POSITION -> sel.isNotEmpty()
    }
}

/** Zwei Reihen Bedienelemente für den gewählten Reiter, darunter die Reiter. Mit offener Tastatur entfallen die Reiter. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Panel(vm: EditorViewModel, openTemplates: () -> Unit, modifier: Modifier) {
    var tab by rememberSaveable { mutableStateOf(Tool.NEW) }
    val sel = vm.selected
    // Auch bei gleicher Nummer in einem neuen Etikett ist es ein anderes Element.
    LaunchedEffect(sel.map { it.id to it.kind }) {
        val now = vm.selected
        if (now.isEmpty()) tab = Tool.NEW
        // Bei einem Code geht es zuerst um den Inhalt.
        else if (tab == Tool.NEW || !useful(tab, now) || tab == Tool.FORMAT && now[0].kind == Kind.QR) tab = if (now.size > 1) Tool.POSITION else listOf(Tool.TEXT, Tool.FORMAT, Tool.POSITION).first { useful(it, now) }
    }
    LaunchedEffect(vm.textRequest) { if (vm.textRequest != vm.textSeen) tab = Tool.TEXT }
    vm.pdf?.let { PdfDialog(it, vm::pickPage) }
    LaunchedEffect(vm.moving) { if (vm.moving) tab = Tool.POSITION }
    // Bis die Auswahl oben ausgewertet ist, darf kein Reiter ohne passendes Element gezeichnet werden.
    val shown = if (useful(tab, sel)) tab else Tool.NEW
    Surface(modifier.fillMaxWidth()) {
        Column {
            HorizontalDivider()
            Column(Modifier.weight(1f, fill = false).heightIn(min = 130.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp), Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                when (shown) {
                    Tool.NEW -> InsertTools(vm, openTemplates)
                    Tool.TEXT -> if (sel[0].kind == Kind.TABLE) CellTools(vm, sel[0]) else TextTools(vm, sel)
                    Tool.FORMAT -> FormatTools(vm, sel[0])
                    Tool.POSITION -> AlignTools(vm, sel)
                }
            }
            if (!WindowInsets.isImeVisible) SecondaryTabRow(shown.ordinal) {
                for (t in Tool.entries) {
                    val on = useful(t, sel)
                    Tab(shown == t, { tab = t }, enabled = on, text = {
                        Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (on) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                    })
                }
            }
        }
    }
}

@Composable
private fun InsertTools(vm: EditorViewModel, openTemplates: () -> Unit) {
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.importImage(it) }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importImage(it) } }
    var symbols by remember { mutableStateOf(false) }
    var frames by remember { mutableStateOf(false) }
    if (frames) FrameDialog(vm, true) { frames = false }
    if (symbols) SymbolDialog({ symbols = false }) { vm.add(Kind.TEXT, symbol = it) }
    Scroller {
        Insert(R.string.kind_text, R.string.hint_text, Icons.Default.TextFields) { vm.add(Kind.TEXT) }
        Insert(R.string.symbol, R.string.hint_symbol, Icons.Default.EmojiEmotions) { symbols = true }
        Insert(R.string.kind_rect, R.string.hint_rect, Icons.Default.CropLandscape) { frames = true }
        Box {
            var menu by remember { mutableStateOf(false) }
            Insert(R.string.shapes, R.string.hint_shapes, Icons.Default.Category) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                @Composable
                fun shape(label: Int, icon: ImageVector, add: () -> Unit) =
                    DropdownMenuItem({ Text(stringResource(label)) }, { menu = false; add() }, leadingIcon = { Icon(icon, null) })
                shape(R.string.kind_line, Icons.Default.HorizontalRule) { vm.add(Kind.LINE) }
                shape(R.string.style_circle, Symbols.Circle) { vm.add(Kind.RECT, shape = "circle") }
                shape(R.string.style_oval, Symbols.Oval) { vm.add(Kind.RECT, shape = "oval") }
                shape(R.string.shape_rect, Symbols.Rectangle) { vm.add(Kind.RECT, shape = "") }
                shape(R.string.style_triangle, Symbols.Triangle) { vm.add(Kind.RECT, shape = "triangle") }
            }
        }
        Box {
            var menu by remember { mutableStateOf(false) }
            Insert(R.string.kind_qr, R.string.hint_qr, Icons.Default.QrCode2) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                for (t in Code2D.entries) DropdownMenuItem({ Text(name(t)) }, { menu = false; vm.add(Kind.QR, type = t) })
                HorizontalDivider()
                DropdownMenuItem({ Text(stringResource(R.string.scan_qr)) }, { menu = false; vm.openScan(Scan.Mode.SQUARE, true) }, leadingIcon = { Icon(Icons.Default.QrCodeScanner, null) })
            }
        }
        Box {
            var menu by remember { mutableStateOf(false) }
            Insert(R.string.kind_barcode, R.string.hint_barcode, Icons.Default.ViewWeek) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                for (t in listOf(Code1D.EAN_13, Code1D.CODE_128)) DropdownMenuItem({ Text(t.title) }, { menu = false; vm.add(Kind.BARCODE, bars = t) })
                HorizontalDivider()
                DropdownMenuItem({ Text(stringResource(R.string.scan_barcode)) }, { menu = false; vm.openScan(Scan.Mode.STRIPES, true) }, leadingIcon = { Icon(Icons.Default.QrCodeScanner, null) })
            }
        }
        Insert(R.string.kind_table, R.string.hint_table, Icons.Default.TableChart) { vm.add(Kind.TABLE) }
        Box {
            var menu by remember { mutableStateOf(false) }
            Insert(R.string.kind_image, R.string.hint_image, Icons.Default.Image) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.from_photos)) },
                    { menu = false; pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) })
                // Manche Dateiverwaltungen halten SVG für gewöhnliches XML.
                DropdownMenuItem({ Text(stringResource(R.string.from_file)) },
                    { menu = false; pickFile.launch(arrayOf("image/*", "application/pdf", "text/xml", "application/xml")) }, leadingIcon = { Icon(Icons.Default.UploadFile, null) })
            }
        }
        Box {
            var menu by remember { mutableStateOf(false) }
            Insert(R.string.field_short, R.string.hint_field, Icons.Default.DataObject) { menu = true }
            FieldMenu(menu, vm.linkTargets(null).isNotEmpty(), { menu = false }) { vm.add(Kind.TEXT, text = vm.newField(it)) }
        }
        Box {
            var menu by remember { mutableStateOf(false) }
            Insert(R.string.scan_short, R.string.hint_scan, Icons.Default.DocumentScanner) { menu = true }
            ScanMenu(vm, true, menu) { menu = false }
        }
    }
    if (vm.doc.elements.isEmpty()) Button(openTemplates, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp).heightIn(min = 48.dp)) {
        Icon(Icons.Default.CollectionsBookmark, null)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.open_gallery))
    } else Text(stringResource(R.string.editor_hint), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Seitenwahl für eine PDF-Datei. */
@Composable
private fun PdfDialog(pdf: Pictures.Pdf, pick: (Int?) -> Unit) = FullScreen(stringResource(R.string.pick_page), { pick(null) }) {
    LazyVerticalGrid(GridCells.Adaptive(130.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(pdf.pages) { i ->
            val page by produceState<android.graphics.Bitmap?>(null, i) { value = withContext(Dispatchers.IO) { pdf.preview(i) } }
            Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { pick(i) }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(180.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
                    page?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(6.dp)) }
                }
                Text(stringResource(R.string.page_x, i + 1), Modifier.padding(4.dp), style = MaterialTheme.typography.labelLarge)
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
private fun Arrow(icon: ImageVector, label: Int, enabled: Boolean, step: () -> Unit) = HoldButton(icon, stringResource(label), enabled, 32.dp, step)

/** Ein Tipp macht einen Schritt, Halten läuft weiter. */
@Composable
private fun HoldButton(icon: ImageVector, label: String, enabled: Boolean, size: Dp, step: () -> Unit) {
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
        Icon(icon, label, Modifier.size(size))
    }
}

@Composable
private fun SizeStepper(vm: EditorViewModel, e: Element) = Row(verticalAlignment = Alignment.CenterVertically) {
    val name = stringResource(R.string.size)
    fun step(by: Int) = vm.edit("size") { it.copy(size = (it.size.roundToInt() + by).coerceIn(6, 400).toFloat()) }
    HoldButton(Icons.Default.Remove, stringResource(R.string.decrease, name), e.size > 6, 20.dp) { step(-1) }
    Text("${e.size.roundToInt()}", Modifier.widthIn(min = 36.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    HoldButton(Icons.Default.Add, stringResource(R.string.increase, name), e.size < 400, 20.dp) { step(1) }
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
        Hint(stringResource(R.string.hint_pad)) {
            IconToggleButton(vm.pad, { vm.pad = it }, colors = IconButtonDefaults.iconToggleButtonColors(
                checkedContainerColor = MaterialTheme.colorScheme.primary, checkedContentColor = MaterialTheme.colorScheme.onPrimary)) {
                Icon(Icons.Default.OpenWith, stringResource(R.string.pad))
            }
        }
        Action(Icons.Default.Rotate90DegreesCw, stringResource(R.string.rotate)) { vm.rotate() }
        Action(Icons.Default.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicate() }
        Action(Icons.Default.FlipToFront, stringResource(R.string.to_front)) { vm.reorder(true) }
        Action(Icons.Default.FlipToBack, stringResource(R.string.to_back)) { vm.reorder(false) }
        Action(Icons.Default.Delete, stringResource(R.string.delete)) { vm.delete() }
    }
}

/** Eingabefeld des einzelnen Elements und die Schriftart; bei mehreren Texten nur diese. */
@Composable
private fun TextTools(vm: EditorViewModel, sel: List<Element>) {
    val e = sel[0]
    if (sel.size == 1) Column(Modifier.padding(horizontal = 12.dp)) { ContentField(vm, e) }
    if (e.kind == Kind.TEXT) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun toggle(on: Boolean, icon: ImageVector, label: Int, f: () -> Unit) =
            Hint(stringResource(label)) { FilledTonalIconToggleButton(on, { f() }) { Icon(icon, stringResource(label)) } }
        for ((m, icon, label) in listOf(
            Triple(Mark.BOLD, Icons.Default.FormatBold, R.string.bold), Triple(Mark.ITALIC, Icons.Default.FormatItalic, R.string.italic),
            Triple(Mark.UNDERLINE, Icons.Default.FormatUnderlined, R.string.underline), Triple(Mark.STRIKE, Icons.Default.StrikethroughS, R.string.strike),
            Triple(Mark.SUPER, Icons.Default.Superscript, R.string.superscript), Triple(Mark.SUB, Icons.Default.Subscript, R.string.subscript),
        )) toggle(vm.isMarked(e, m), icon, label) { vm.mark(m) }
        Spacer(Modifier.width(10.dp))
        toggle(e.align == HAlign.LEFT, Icons.AutoMirrored.Filled.FormatAlignLeft, R.string.text_left) { vm.edit { it.copy(align = HAlign.LEFT) } }
        toggle(e.align == HAlign.CENTER, Icons.Default.FormatAlignCenter, R.string.text_center) { vm.edit { it.copy(align = HAlign.CENTER) } }
        toggle(e.align == HAlign.RIGHT, Icons.AutoMirrored.Filled.FormatAlignRight, R.string.text_right) { vm.edit { it.copy(align = HAlign.RIGHT) } }
    }
}

/** Inhalt und Ausrichtung der gewählten Zellen. */
@Composable
private fun CellTools(vm: EditorViewModel, e: Element) {
    val t = e.grid ?: return
    val range = t.whole(vm.cells)
    val cell = t.at(range.top, range.left)
    Column(Modifier.padding(horizontal = 12.dp)) {
        ContentField(vm, e.copy(kind = Kind.TEXT, text = cell.text, table = null), stringResource(R.string.cell_x, t.name(cell)), vm::nextCell) { v ->
            vm.editTable("cell") { g -> g.edit(CellRange(cell.row, cell.col)) { it.copy(text = v) } }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun toggle(on: Boolean, icon: ImageVector, label: Int, f: (Cell) -> Cell) =
            Hint(stringResource(label)) { FilledTonalIconToggleButton(on, { vm.editCells(f = f) }) { Icon(icon, stringResource(label)) } }
        toggle(cell.align == HAlign.LEFT, Icons.AutoMirrored.Filled.FormatAlignLeft, R.string.text_left) { it.copy(align = HAlign.LEFT) }
        toggle(cell.align == HAlign.CENTER, Icons.Default.FormatAlignCenter, R.string.text_center) { it.copy(align = HAlign.CENTER) }
        toggle(cell.align == HAlign.RIGHT, Icons.AutoMirrored.Filled.FormatAlignRight, R.string.text_right) { it.copy(align = HAlign.RIGHT) }
        Spacer(Modifier.width(10.dp))
        toggle(cell.valign == VAlign.TOP, Icons.Default.VerticalAlignTop, R.string.text_top) { it.copy(valign = VAlign.TOP) }
        toggle(cell.valign == VAlign.CENTER, Icons.Default.VerticalAlignCenter, R.string.text_middle) { it.copy(valign = VAlign.CENTER) }
        toggle(cell.valign == VAlign.BOTTOM, Icons.Default.VerticalAlignBottom, R.string.text_bottom) { it.copy(valign = VAlign.BOTTOM) }
        Spacer(Modifier.width(10.dp))
        toggle(cell.bold, Icons.Default.FormatBold, R.string.bold) { it.copy(bold = !cell.bold) }
        toggle(cell.italic, Icons.Default.FormatItalic, R.string.italic) { it.copy(italic = !cell.italic) }
        Spacer(Modifier.width(10.dp))
        val name = stringResource(R.string.size)
        fun step(by: Int) = vm.editCells("cellsize") { it.copy(size = (it.size.roundToInt() + by).coerceIn(6, 400).toFloat()) }
        HoldButton(Icons.Default.Remove, stringResource(R.string.decrease, name), cell.size > 6, 20.dp) { step(-1) }
        Text("${cell.size.roundToInt()}", Modifier.widthIn(min = 36.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        HoldButton(Icons.Default.Add, stringResource(R.string.increase, name), cell.size < 400, 20.dp) { step(1) }
    }
}

/** Aufbau der Tabelle: Zellen verbinden, Zeilen und Spalten. */
@Composable
private fun TableTools(vm: EditorViewModel, e: Element) {
    val t = e.table ?: return
    val range = t.whole(vm.cells)
    var fonts by remember { mutableStateOf(false) }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importFont(it) } }
    if (fonts) FontDialog(vm, e.font, { fonts = false }, { pickFont.launch(arrayOf("*/*")) })
    @Composable
    fun chip(label: Int, icon: ImageVector, on: Boolean = true, f: () -> Unit) =
        AssistChip(f, { Text(stringResource(label)) }, enabled = on, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) })
    Scroller {
        chip(R.string.cells_merge, Icons.Default.CloseFullscreen, t.canMerge(range)) { vm.editTable { it.merge(range) } }
        chip(R.string.cells_split, Icons.Default.OpenInFull, t.canSplit(range)) { vm.editTable { it.split(range) } }
        chip(R.string.select_all, Icons.Default.SelectAll) { vm.allCells() }
        chip(R.string.cells_even, Icons.Default.GridOn) { vm.editTable { it.evened(range) } }
    }
    @Composable
    fun tool(label: Int, icon: ImageVector, on: Boolean, f: () -> Unit) =
        Hint(stringResource(label)) { FilledTonalIconButton(f, enabled = on) { Icon(icon, stringResource(label)) } }
    val room = t.rows.size < Table.MAX; val wide = t.cols.size < Table.MAX
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        tool(R.string.row_below, Symbols.RowBelow, room) { vm.insertCells(true, range.bottom + 1) }
        tool(R.string.row_above, Symbols.RowAbove, room) { vm.insertCells(true, range.top) }
        tool(R.string.row_delete, Symbols.RowDelete, range.bottom - range.top + 1 < t.rows.size) { vm.removeCells(true) }
        Spacer(Modifier.width(16.dp))
        tool(R.string.col_left, Symbols.ColLeft, wide) { vm.insertCells(false, range.left) }
        tool(R.string.col_right, Symbols.ColRight, wide) { vm.insertCells(false, range.right + 1) }
        tool(R.string.col_delete, Symbols.ColDelete, range.right - range.left + 1 < t.cols.size) { vm.removeCells(false) }
    }
    Labeled(stringResource(R.string.stroke), "${e.stroke.roundToInt()}") {
        Slider(e.stroke, { v -> vm.edit("stroke") { it.copy(stroke = v.roundToInt().toFloat()) } }, Modifier.named(R.string.stroke), valueRange = 0f..12f)
    }
    Scroller {
        AssistChip({ fonts = true }, { Text(stringResource(R.string.font_is, vm.fonts.name(e.font))) }, leadingIcon = { Icon(Icons.Default.FontDownload, null, Modifier.size(18.dp)) })
    }
    Scroller {
        val cells = t.inside(range)
        WhiteChips(cells.all { it.white }, cells.all { it.back }) { white, back -> vm.editCells { it.copy(white = white, back = back) } }
    }
}

/** Zeigt die Auszeichnungen auch im Eingabefeld. */
private class MarkedText(private val e: Element) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText = TransformedText(buildAnnotatedString {
        append(text.text)
        val on = Mark.entries.associateWith { Marks.flags(e.marks(it), text.length) }
        for (i in text.indices) if (on.values.any { it[i] }) {
            fun has(m: Mark) = on.getValue(m)[i]
            addStyle(SpanStyle(
                fontWeight = if (has(Mark.BOLD)) FontWeight.Bold else null, fontStyle = if (has(Mark.ITALIC)) FontStyle.Italic else null,
                baselineShift = if (has(Mark.SUPER)) BaselineShift(0.45f) else if (has(Mark.SUB)) BaselineShift(-0.2f) else null,
                fontSize = if (has(Mark.SUPER) || has(Mark.SUB)) 0.65.em else TextUnit.Unspecified,
                textDecoration = TextDecoration.combine(listOfNotNull(TextDecoration.Underline.takeIf { has(Mark.UNDERLINE) }, TextDecoration.LineThrough.takeIf { has(Mark.STRIKE) })),
            ), i, i + 1)
        }
    }, OffsetMapping.Identity)
}

@Composable
private fun ContentField(
    vm: EditorViewModel, e: Element, title: String? = null,
    /** Bei Tabellen: weiter zur nächsten Zelle, mit true zurück. */
    next: ((Boolean) -> Unit)? = null,
    set: (String) -> Unit = { t -> vm.edit("text") { it.copy(text = t) } },
) {
    val problem = vm.renderer.problem(e)
    val hint = problem ?: if (e.kind != Kind.TEXT && vm.renderer.moduleDots(e) == 1)
        R.string.code_fine else null
    // Platzhalter erscheinen als Hinweis, damit man direkt lostippen kann.
    val shown = if (e.placeholder) "" else e.text
    // Unveränderter Starttext ist markiert, damit ein eingefügtes Feld ihn ersetzt.
    fun start() = TextFieldValue(shown, if (shown in STARTERS) TextRange(0, shown.length) else TextRange(shown.length))
    var typed by remember(e.id, title) { mutableStateOf(start()) }
    val value = if (typed.text == shown) typed else TextFieldValue(shown, TextRange(shown.length))
    fun type(v: TextFieldValue) {
        typed = v
        vm.marked = if (v.selection.collapsed) null else Span(v.selection.min, v.selection.max)
        if (v.text != shown) set(v.text)
    }
    fun insert(token: String) {
        val s = value.selection
        // Eine gerade getippte Klammer wird Teil des Platzhalters.
        val from = if (s.min > 0 && value.text[s.min - 1] == '{') s.min - 1 else s.min
        type(TextFieldValue(value.text.replaceRange(from, s.max, token), TextRange(from + token.length)))
    }
    DisposableEffect(e.id) { onDispose { vm.marked = null } }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var flash by remember { mutableStateOf(false) }
    // Nach dem Doppeltippen: Schreibmarke ans Ende und das Feld dreimal aufblinken lassen.
    LaunchedEffect(vm.textRequest) {
        if (vm.textRequest == vm.textSeen) return@LaunchedEffect
        vm.textSeen = vm.textRequest
        typed = start()
        focus.requestFocus()
        keyboard?.show()
        repeat(3) { flash = true; delay(220); flash = false; delay(220) }
    }
    val container by animateColorAsState(MaterialTheme.colorScheme.run { if (flash) primary.copy(alpha = 0.4f) else surface }, tween(120), label = "flash")
    OutlinedTextField(
        value, ::type, Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { k ->
            if (next == null || k.key != Key.Tab) return@onPreviewKeyEvent false
            if (k.type == KeyEventType.KeyDown) next(k.isShiftPressed)
            true
        },
        trailingIcon = if (next != null) ({
            Hint(stringResource(R.string.cell_next)) { IconButton({ next(false) }) { Icon(Icons.AutoMirrored.Filled.KeyboardTab, stringResource(R.string.cell_next)) } }
        }) else if ('{' in shown || vm.linkTargets(e).isEmpty()) null else ({
            Hint(stringResource(R.string.hint_link)) {
                IconButton({ insert(vm.newField(Fields.Type.LINK, e)) }) { Icon(Icons.Default.Link, stringResource(R.string.hint_link)) }
            }
        }),
        placeholder = { Text(e.text) },
        label = { Text(title ?: if (e.placeholder) stringResource(R.string.fill_in, e.text) else if (e.kind == Kind.TEXT) stringResource(R.string.kind_text) else stringResource(R.string.content)) },
        isError = problem != null, supportingText = hint?.let { { Text(stringResource(it)) } },
        singleLine = e.kind == Kind.BARCODE, maxLines = if (e.kind == Kind.BARCODE) 1 else 3,
        visualTransformation = if (e.placeholder || Mark.entries.all { e.marks(it).isEmpty() }) VisualTransformation.None else MarkedText(e),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = container, unfocusedContainerColor = container),
        keyboardOptions = if (e.kind == Kind.BARCODE && e.bars.digits || e.kind == Kind.QR && e.code == Code2D.ARUCO) KeyboardOptions(keyboardType = KeyboardType.Number)
            else KeyboardOptions.Default,
    )
    if ('{' in shown) FieldRow(vm, e, set, ::insert)
}

/** Aussehen des gewählten Elements; bei mehreren Texten wirkt es auf alle. */
@Composable
private fun FormatTools(vm: EditorViewModel, e: Element) {
    if (e.isSymbol) return SymbolStyle(vm, e)
    when (e.kind) {
        Kind.TEXT -> TextStyle(vm, e)
        Kind.TABLE -> TableTools(vm, e)
        Kind.QR -> {
            Scroller { for (t in Code2D.entries) FilterChip(e.code == t, { if (e.code != t) vm.setCode(t) }, { Text(name(t)) }) }
            if (e.code.levels.isNotEmpty()) Scroller {
                val what = stringResource(if (e.code.corrects) R.string.correction else R.string.dictionary)
                Text(what, style = MaterialTheme.typography.bodyMedium)
                val auto = e.code.levels.first { it.first == e.code.auto }.second
                if (e.code.corrects) FilterChip(e.level < 0, { vm.edit { it.copy(level = -1) } }, { Text(stringResource(R.string.auto_x, auto)) })
                for ((v, label) in e.code.levels) FilterChip(e.level == v || e.level < 0 && !e.code.corrects && v == e.code.auto, { vm.edit { it.copy(level = v) } }, { Text(label) },
                    Modifier.semantics { contentDescription = "$what $label" })
            }
            Scroller { WhiteChip(vm, e) }
        }
        Kind.BARCODE -> {
            Scroller {
                val what = stringResource(R.string.caption)
                Hint(stringResource(R.string.hint_caption)) { Text(what, style = MaterialTheme.typography.bodyMedium) }
                @Composable
                fun place(label: Int, on: Boolean, set: (Element) -> Element) = stringResource(label).let { l ->
                    FilterChip(on, { vm.edit(f = set) }, { Text(l) }, Modifier.semantics { contentDescription = "$what: $l" })
                }
                place(R.string.caption_below, e.caption && !e.above) { it.copy(caption = true, above = false) }
                place(R.string.caption_above, e.caption && e.above) { it.copy(caption = true, above = true) }
                place(R.string.caption_off, !e.caption) { it.copy(caption = false) }
            }
            Scroller {
            Hint(stringResource(R.string.hint_code128)) { FilterChip(e.bars == Code1D.CODE_128, { vm.edit { it.copy(bars = Code1D.CODE_128) } }, { Text("Code 128") }) }
            Hint(stringResource(R.string.hint_ean)) { FilterChip(e.ean, { vm.edit { it.copy(bars = Code1D.EAN_13) } }, { Text("EAN-13") }) }
            for (t in Code1D.entries) if (t != Code1D.CODE_128 && t != Code1D.EAN_13) FilterChip(e.bars == t, { vm.edit { it.copy(bars = t) } }, { Text(t.title) })
            }
        }
        Kind.IMAGE -> {
            Scroller {
                Hint(stringResource(R.string.hint_dither)) { FilterChip(e.dither, { vm.edit { it.copy(dither = !e.dither) } }, { Text(stringResource(R.string.dither)) }) }
                vm.renderer.problem(e)?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
            Labeled(stringResource(R.string.threshold), "${e.threshold}") {
                Slider(e.threshold.toFloat(), { v -> vm.edit("thr") { it.copy(threshold = v.roundToInt()) } },
                    Modifier.named(R.string.threshold), valueRange = 10f..245f)
            }
        }
        Kind.LINE, Kind.RECT -> {
            Scroller {
                if (!e.filled) StyleRow(vm, e)
                if (e.kind == Kind.RECT) Hint(stringResource(R.string.hint_filled)) { FilterChip(e.filled, { vm.edit { it.copy(filled = !e.filled) } }, { Text(stringResource(R.string.filled)) }) }
                WhiteChip(vm, e)
            }
            if (!e.filled) Labeled(stringResource(R.string.stroke), "${e.stroke.roundToInt()}") {
                Slider(e.stroke, { v -> vm.edit("stroke") { it.copy(stroke = v.roundToInt().toFloat()) } },
                    Modifier.named(R.string.stroke), valueRange = 1f..24f)
            }
        }
    }
}

@Composable
private fun name(t: Code2D) = if (t == Code2D.QR) stringResource(R.string.kind_qr) else t.title

private val STARTERS = setOf("Text", "https://", "12345678", "4012345678901", "0")

@Composable
private fun FieldMenu(open: Boolean, links: Boolean, close: () -> Unit, pick: (Fields.Type) -> Unit) = DropdownMenu(open, close) {
    for (t in Fields.Type.entries) if (links || t != Fields.Type.LINK) DropdownMenuItem({ Text(stringResource(t.label)) }, { close(); pick(t) })
}

/** Einfügen von Datum, Uhrzeit und Zähler; vorhandene Felder zeigen ihren jetzigen Wert und lassen sich einstellen. */
@Composable
private fun FieldRow(vm: EditorViewModel, e: Element, set: (String) -> Unit, insert: (String) -> Unit) {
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
            set(Fields.withValue(e.text, f, v))
        }
    }
}

/**
 * Farbe eines Texts oder der gewählten Zellen. Weiß bringt den schwarzen Hintergrund mit, der sich danach abschalten lässt;
 * umgekehrt wäre schwarze Schrift darauf nicht zu sehen.
 */
@Composable
private fun WhiteChips(white: Boolean, back: Boolean, set: (white: Boolean, back: Boolean) -> Unit) {
    Hint(stringResource(R.string.hint_white)) { FilterChip(white, { set(!white, !white) }, { Text(stringResource(R.string.white)) }) }
    Hint(stringResource(R.string.hint_back)) { FilterChip(back, { set(white || !back, !back) }, { Text(stringResource(R.string.black_back)) }) }
}

@Composable
private fun WhiteChip(vm: EditorViewModel, e: Element) =
    Hint(stringResource(R.string.hint_white)) { FilterChip(e.white, { vm.edit { it.copy(white = !e.white) } }, { Text(stringResource(R.string.white)) }) }

/** Beschriftung für Vorleseprogramme. */
@Composable
fun Modifier.named(label: Int): Modifier { val text = stringResource(label); return semantics { contentDescription = text } }

/** Regler mit Name und Wert in einer Reihe. */
@Composable
private fun Labeled(name: String, value: String, content: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(1f)) { content() }
        Text(value, Modifier.widthIn(min = 28.dp), textAlign = TextAlign.End)
    }

@Composable
private fun SymbolStyle(vm: EditorViewModel, e: Element) {
    var open by remember { mutableStateOf(false) }
    if (open) SymbolDialog({ open = false }) { s -> vm.edit { it.copy(text = s) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedButton({ open = true }, Modifier.weight(1f)) { Text(stringResource(R.string.change_symbol), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        SizeStepper(vm, e)
    }
    Scroller {
        Hint(stringResource(R.string.hint_heavy)) { FilterChip(e.bold, { vm.edit { it.copy(bold = !e.bold) } }, { Text(stringResource(R.string.heavy)) }) }
        WhiteChips(e.white, e.back) { white, back -> vm.edit { it.copy(white = white, back = back && it.kind == Kind.TEXT) } }
    }
}

@Composable
private fun StyleRow(vm: EditorViewModel, e: Element) {
    if (e.kind == Kind.RECT) {
        var open by remember { mutableStateOf(false) }
        if (open) FrameDialog(vm, false) { open = false }
        val name = Decor.FRAMES.find { it.first == e.style }?.second ?: R.string.style_plain
        OutlinedButton({ open = true }) { Text(stringResource(R.string.frame_x, stringResource(name))) }
        return
    }
    for ((id, name) in Decor.LINES)
        FilterChip(e.style == id, { vm.edit { it.copy(style = id) } }, { Text(stringResource(name)) })
}

/** Wirkt auf alle ausgewählten Texte; [e] liefert die angezeigten Werte. */
@Composable
private fun TextStyle(vm: EditorViewModel, e: Element) {
    var open by remember { mutableStateOf(false) }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importFont(it) }
    }
    if (open) FontDialog(vm, e.font, { open = false }, { pickFont.launch(arrayOf("*/*")) })
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedButton({ open = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(Icons.Default.FontDownload, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.font_is, vm.fonts.name(e.font)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SizeStepper(vm, e)
    }
    Scroller {
        Hint(stringResource(R.string.text_box)) {
            FilledTonalIconToggleButton(e.boxed, { vm.toggleBox() }) { Icon(Icons.AutoMirrored.Filled.WrapText, stringResource(R.string.text_box)) }
        }
        for ((v, icon, label) in listOf(
            Triple(VAlign.TOP, Icons.Default.VerticalAlignTop, R.string.text_top),
            Triple(VAlign.CENTER, Icons.Default.VerticalAlignCenter, R.string.text_middle),
            Triple(VAlign.BOTTOM, Icons.Default.VerticalAlignBottom, R.string.text_bottom),
        )) if (e.boxed) Hint(stringResource(label)) {
            FilledTonalIconToggleButton(e.valign == v, { vm.edit { it.copy(valign = v) } }) { Icon(icon, stringResource(label)) }
        }
        Hint(stringResource(R.string.hint_fill)) { AssistChip({ vm.fitText() }, { Text(stringResource(R.string.fill_label)) },
            leadingIcon = { Icon(Icons.Default.FitScreen, null, Modifier.size(18.dp)) }) }
        Hint(stringResource(R.string.hint_curve)) { FilterChip(e.bend != 0f, { vm.edit { it.copy(bend = if (e.bend == 0f) 90f else 0f) } }, { Text(stringResource(R.string.curve)) }) }
        WhiteChips(e.white, e.back) { white, back -> vm.edit { it.copy(white = white, back = back && it.kind == Kind.TEXT) } }
    }
    if (e.bend != 0f) Labeled(stringResource(R.string.curve), "${e.bend.roundToInt()}°") {
        // Die Mitte wäre wieder gerade und schaltete den Regler ab, daher mindestens 5 Grad.
        Slider(e.bend, { v -> vm.edit("bend") { it.copy(bend = (v / 5).roundToInt().let { n -> if (n == 0) 1 else n } * 5f) } },
            Modifier.named(R.string.curve), valueRange = -MAX_BEND..MAX_BEND)
    }
}
