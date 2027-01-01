package de.ashberg.labeldroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Übliche Größen für 12-mm-Köpfe: Länge, Breite. */
val PRESETS = listOf(
    22 to 12, 24 to 12, 30 to 12, 40 to 12, 50 to 12, 74 to 12, 35 to 13,
    22 to 14, 25 to 14, 28 to 14, 30 to 14, 40 to 14, 50 to 14, 75 to 14, 30 to 15, 40 to 15, 50 to 15, 109 to 11,
)

/** Zusätzlich beim 72-mm-Kopf des M220. */
val BROAD_PRESETS = listOf(40 to 60, 60 to 60, 80 to 60, 40 to 70, 50 to 70, 80 to 70, 100 to 70, 50 to 75, 100 to 75, 50 to 80, 100 to 80)

/** Für Versanddrucker: 100 × 150, 4 × 6 Zoll und Verwandte. */
val SHIP_PRESETS = listOf(150 to 100, 100 to 100, 70 to 100, 50 to 100, 200 to 100, 152 to 102, 102 to 102, 76 to 102, 51 to 102, 199 to 103)

/** Dasselbe für 48-mm-Köpfe, ebenfalls Länge (Vorschub) vor Bandbreite. */
val WIDE_PRESETS = listOf(
    20 to 50, 25 to 50, 30 to 50, 40 to 50, 50 to 50, 70 to 50, 80 to 50, 20 to 40, 30 to 40, 40 to 40, 60 to 40,
    20 to 30, 30 to 30, 40 to 30, 50 to 25, 20 to 20, 30 to 20,
)

/** Übliche Durchmesser runder Etiketten. */
private val ROUND_PRESETS = listOf(20, 25, 30, 40, 50, 60, 70, 100).map { it to it }

/** Drucker, nach dem sich die Größen richten; [name] fehlt bei den allgemeinen Einträgen. */
private data class Target(val head: Int, val endless: Boolean, val name: String? = null) {
    val wide get() = head > 12
    val tapes get() = when (head) { 12 -> Layout.NARROW; 48 -> Layout.WIDE; 72 -> Layout.BROAD; else -> Layout.SHIP }
    val presets get() = when (head) { 12 -> PRESETS; 48 -> WIDE_PRESETS; 72 -> WIDE_PRESETS + BROAD_PRESETS; else -> SHIP_PRESETS + (WIDE_PRESETS + BROAD_PRESETS).filter { it.second in Layout.SHIP } }
}
/** Breite des passenden Kopfs in Millimetern. */
private fun headOf(tapeMm: Int) = headDots(tapeMm) / DOTS_PER_MM

/**
 * Blatt zum Wählen der Maße. [marginDots] gehört zum offenen Etikett; ohne ihn geht es um das eingelegte Papier, dann entfallen
 * Rand, Leserichtung und Druckerwahl.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SizeDialog(vm: EditorViewModel, title: String, paper: Paper, marginDots: Int?, close: () -> Unit, apply: (Paper, Int?) -> Unit) {
    val own = marginDots != null
    fun target(d: Found) = Target(d.head / DOTS_PER_MM, d.endless, vm.printerName(d))
    // Ein Etikett für den anderen Kopf behält seine Größe, bis ein passender Drucker gewählt wird.
    val device = vm.device?.let(::target)
    var target by remember { mutableStateOf(device?.takeIf { !own || it.wide == isWide(paper.tapeMm) && paper.tapeMm <= it.tapes.last } ?: Target(headOf(paper.tapeMm), true)) }
    val fits = paper.tapeMm in target.tapes
    var length by remember { mutableStateOf(if (fits) Units.number(paper.lengthMm) else Units.number(if (target.wide) 30 else 40)) }
    var tape by remember { mutableStateOf(if (fits) Units.number(paper.tapeMm) else Units.number(if (target.wide) 50 else 12)) }
    var endless by remember { mutableStateOf(paper.endless && target.endless) }
    var auto by remember { mutableStateOf(paper.autoLength || !paper.endless) }
    var upright by remember { mutableStateOf(if (fits) paper.upright else target.wide) }
    var margin by remember { mutableStateOf(marginDots) }
    var custom by remember { mutableStateOf(false) }
    var edge by remember { mutableStateOf(false) }
    // Runde Etiketten gibt es nur einzeln und für breite Drucker.
    var circle by remember { mutableStateOf(paper.round) }
    val round = circle && target.wide && !endless
    val tapes = if (round) maxOf(Layout.ROUND.first, target.tapes.first)..minOf(target.tapes.last, Layout.ROUND.last) else target.tapes
    // Mehr als 150 mm nimmt der M220 nicht am Stück.
    val lengths = if (round) tapes else if (target.head == 72) Layout.LENGTHS.first..150 else Layout.LENGTHS
    val l = if (endless && auto) paper.lengthMm else Units.parse(length)?.takeIf { it in lengths }
    val t = Units.parse(tape)?.takeIf { it in tapes }
    fun pick(size: Pair<Int, Int>) { length = Units.number(size.first); tape = Units.number(size.second) }
    fun choose(n: Target) {
        if (n.wide != target.wide) { pick(if (n.wide) 30 to 50 else 40 to 12); upright = n.wide }
        if (n.head > 72 && n.head != target.head && !circle) pick(150 to 100)
        else if (n.wide == target.wide && (t ?: 0) !in n.tapes) pick(if (circle) 50 to 50 else 30 to 50)
        if (!n.endless) endless = false
        target = n
    }
    val presets = if (round) ROUND_PRESETS.filter { it.first in tapes } else target.presets

    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), dragHandle = null) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            UnitSwitch { inches ->
                val now = Units.parse(length) to Units.parse(tape)
                vm.chooseInches(inches)
                now.first?.let { length = Units.number(it) }
                now.second?.let { tape = Units.number(it) }
            }
            Action(Icons.Default.Close, stringResource(R.string.close)) { close() }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
            TargetRow(target, if (own) listOfNotNull(device) + vm.printers.map(::target) else null, ::choose)
            // Quer und hoch meinen das sichtbare Bild: 50 × 30 liegt quer, obwohl es quer zum Band gelesen wird.
            val longer = if (l == t) !target.wide else (l ?: 30) > (t ?: 12)
            if (own && !(round && l == t)) TwoWay(upright != longer, R.string.view_flat, R.string.view_upright) { upright = it != longer }
            if (target.endless) TwoWay(!endless, R.string.with_gaps, R.string.endless) { endless = !it }
            if (target.wide && !endless) TwoWay(!round, R.string.shape_square, R.string.shape_round) { square ->
                circle = !square
                if (circle && l != t) pick((t ?: 50).coerceIn(maxOf(Layout.ROUND.first, target.tapes.first)..minOf(target.tapes.last, Layout.ROUND.last)).let { it to it })
            }

            val info by vm.printer.info.collectAsState()
            val chip = vm.otherChip(info.roll)?.takeIf { it.tapeMm in target.tapes && if (it.endless) target.endless else it.lengthMm in Layout.LENGTHS }
            @Composable
            fun RowScope.ChipTile(p: Paper) = SizeTile(p.lengthMm to p.tapeMm, endless == p.endless && !round && t == p.tapeMm && (p.endless || l == p.lengthMm),
                R.string.size_nfc, upright, false, Modifier.weight(1f), if (p.endless) "∞ × ${Units.number(p.tapeMm)}" else null) {
                circle = false; endless = p.endless; pick(p.lengthMm to p.tapeMm)
                if (p.endless) auto = p.autoLength
            }
            if (endless && chip != null) Row { ChipTile(chip); Spacer(Modifier.weight(1f)) }
            if (endless) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.auto_length), Modifier.weight(1f))
                Switch(auto, { auto = it }, Modifier.named(R.string.auto_length))
            } else {
                val loaded = vm.rollPaper?.takeIf { !it.endless && it.tapeMm in tapes && it.lengthMm in lengths && it.round == round }?.let { it.lengthMm to it.tapeMm }
                val recent = (vm.recentSizes.filter { it.second in tapes && it.first in lengths && (!round || it.first == it.second) } - setOfNotNull(loaded, chip?.takeIf { !it.endless }?.let { it.lengthMm to it.tapeMm })).take(3 - listOfNotNull(loaded, chip).size)
                if (loaded != null || chip != null || recent.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    loaded?.let { SizeTile(it, l to t == it, R.string.size_loaded, upright, round, Modifier.weight(1f)) { pick(it) } }
                    chip?.let { ChipTile(it) }
                    for (r in recent) SizeTile(r, l to t == r, R.string.recent, upright, round, Modifier.weight(1f)) { pick(r) }
                    repeat(3 - recent.size - listOfNotNull(loaded, chip).size) { Spacer(Modifier.weight(1f)) }
                }
            }

            Text(stringResource(R.string.sizes_by_width), style = MaterialTheme.typography.titleSmall)
            val widths = presets.map { it.second }.distinct().sorted()
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                for (w in widths) FilterChip(t == w, {
                    tape = Units.number(w)
                    val list = presets.filter { it.second == w }
                    if (!endless && list.none { it.first == l }) pick(list.minBy { kotlin.math.abs(it.first - (l ?: 30)) })
                }, { Text(Units.length(w)) })
            }
            if (!endless) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                for (s in presets.filter { it.second == t }.sortedBy { it.first }) SizeTile(s, l to t == s, null, upright, round, Modifier.width(92.dp)) { pick(s) }
            }

            Fold(R.string.custom_size, custom || l == null || t == null, { custom = it }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val num = KeyboardOptions(keyboardType = if (Units.inches) KeyboardType.Decimal else KeyboardType.Number)
                    @Composable
                    fun RowScope.number(value: String, label: Int, ok: Boolean, range: IntRange, set: (String) -> Unit) = OutlinedTextField(value, set, Modifier.weight(1f),
                        label = { Text(stringResource(label, Units.sign)) }, isError = !ok, supportingText = { Text("${Units.number(range.first)}–${Units.number(range.last)}") }, singleLine = true, keyboardOptions = num)
                    if (target.wide) number(tape, R.string.width_mm, t != null, tapes) { tape = it }
                    if (!endless || !auto) number(length, R.string.length_mm, l != null, lengths) { length = it }
                    if (!target.wide) number(tape, R.string.tape_width_mm, t != null, tapes) { tape = it }
                }
            }
            if (own) Fold(R.string.margin, edge, { edge = it }) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in listOf(0, 4, 8, 16)) FilterChip(margin == m, { margin = m },
                        { Text(if (m % 8 == 0 && !Units.inches) Units.length(m / 8) else Units.length(m / 8f)) })
                }
            }
            if (t != null) Doc(20, t).let { d ->
                if (d.paperH > d.h) Text(stringResource(R.string.head_hint, Units.length(d.head / DOTS_PER_MM)), style = MaterialTheme.typography.bodySmall)
            }
        }
        Button({ apply(Paper(l!!, t!!, endless, endless && auto, if (own) upright else isWide(t), round), margin); close() },
            Modifier.fillMaxWidth().padding(20.dp, 10.dp), enabled = l != null && t != null) {
            Text(if (l == null || t == null) stringResource(R.string.apply)
                else stringResource(R.string.apply_x, if (endless) stringResource(R.string.endless_x, Units.length(t)) else sizeUnit(l, t, round)))
        }
    }
}

/** Drucker und Breite seines Druckkopfs; antippen zeigt die Sorten für einen anderen. */
@Composable
private fun TargetRow(now: Target, others: List<Target>?, choose: (Target) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    @Composable
    fun name(t: Target) = t.name?.let { stringResource(R.string.prints_width, it, Units.length(t.head)) }
        ?: stringResource(when (t.head) { 12 -> R.string.head_narrow; 48 -> R.string.head_wide; 72 -> R.string.head_broad; else -> R.string.head_ship }, Units.length(t.head))
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .then(if (others != null) Modifier.clickable(role = Role.DropdownList) { menu = true } else Modifier).heightIn(min = 48.dp).padding(horizontal = 12.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Print, null)
            Text(name(now), Modifier.weight(1f).padding(vertical = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (others != null) Icon(Icons.Default.ArrowDropDown, stringResource(R.string.switch_printer))
        }
        DropdownMenu(menu, { menu = false }) {
            for (t in others.orEmpty().distinct() + listOf(12, 48, 72, SHIP_DOTS / DOTS_PER_MM).map { Target(it, true) })
                DropdownMenuItem({ Text(name(t)) }, { menu = false; choose(t) }, leadingIcon = { if (t == now) Icon(Icons.Default.Check, stringResource(R.string.selected)) })
        }
    }
}

/** Kleiner Umschalter für die Einheit; gilt überall wie der Schalter in den Einstellungen. */
@Composable
private fun UnitSwitch(choose: (Boolean) -> Unit) = Row(
    Modifier.clip(RoundedCornerShape(50)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))) {
    val colors = MaterialTheme.colorScheme
    for (inches in listOf(false, true)) {
        val on = Units.inches == inches
        Text(if (inches) stringResource(R.string.inch) else "mm",
            Modifier.background(if (on) colors.secondaryContainer else colors.surface.copy(alpha = 0f))
                .clickable(role = Role.RadioButton) { if (!on) choose(inches) }.semantics { selected = on }.heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            color = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Zwei Möglichkeiten nebeneinander; [first] sagt, ob die linke gilt. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TwoWay(first: Boolean, a: Int, b: Int, set: (Boolean) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    SegmentedButton(first, { set(true) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(a), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    SegmentedButton(!first, { set(false) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(b), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Größe mit maßstäblichem Umriss in Leserichtung. */
@Composable
private fun SizeTile(size: Pair<Int, Int>, on: Boolean, label: Int?, upright: Boolean, round: Boolean, modifier: Modifier, text: String? = null, pick: () -> Unit) {
    val (l, t) = size
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (on) colors.secondaryContainer else colors.surfaceContainerLow)
            .border(if (on) 2.dp else 1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = pick).semantics { selected = on }.padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(44.dp), Alignment.Center) {
            val w = if (upright) t else l
            val h = if (upright) l else t
            val k = minOf(74f / w, 40f / h, if (isWide(t)) 0.9f else 1.6f)
            Box(Modifier.size((w * k).dp, (h * k).dp).background(Color.White, if (round) OvalShape else RoundedCornerShape(2.dp)).border(1.dp, Color.Gray, if (round) OvalShape else RoundedCornerShape(2.dp)))
        }
        Text(text ?: sizeText(l, t, round), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (label != null) Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Selten Gebrauchtes, das erst nach Antippen erscheint. */
@Composable
private fun Fold(title: Int, open: Boolean, set: (Boolean) -> Unit, content: @Composable () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { set(!open) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
    }
    if (open) content()
}
