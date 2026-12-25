package io.github.sinayanaik.expenses.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.BudgetUse
import io.github.sinayanaik.expenses.core.Level
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.compactRupees
import io.github.sinayanaik.expenses.core.rupees
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToInt

/** What happens when you push a row aside. [run] says whether the row is done. If not, it comes back. */
class Swipe(val label: String, val color: Color, val run: suspend () -> Boolean)

private const val FAR = 0.35f                                    // of the width of the row: let go beyond this and it happens
private val FLICK = 900.dp                                       // per second: a quick flick is enough too ...
private val FLICKED = 40.dp                                      // ... once the row has come this far

/**
 * A row you can push aside: [right] is what a push to the right does. Without [left] it does not move that way. Give [row] the modifier it gets: it has the same
 * two steps as actions for screen readers.
 */
@Composable
fun SwipeRow(right: Swipe, left: Swipe?, modifier: Modifier = Modifier, row: @Composable (Modifier) -> Unit) {
    val scope = rememberCoroutineScope()
    var x by remember { mutableFloatStateOf(0f) }                // moves with the finger at once, so that letting go sees where it is
    var width by remember { mutableIntStateOf(0) }
    var sliding by remember { mutableStateOf<Job?>(null) }
    val density = LocalDensity.current
    suspend fun slide(to: Float) = animate(x, to) { value, _ -> x = value }
    // What was pushed aside is saved or gone, so the row leaves the list. If it is still here after a moment, it is not.
    suspend fun finish(swipe: Swipe) { if (swipe.run()) delay(1500); slide(0f) }
    fun letGo(speed: Float) {
        val from = x
        val flicked = with(density) { abs(from) > FLICKED.toPx() && abs(speed) > FLICK.toPx() } && from * speed > 0
        sliding = scope.launch {
            if (width == 0 || !flicked && abs(from) < width * FAR) return@launch slide(0f)
            slide(if (from > 0) width.toFloat() else -width.toFloat())
            (if (from > 0) right else left)?.let { finish(it) }
        }
    }

    Box(modifier.fillMaxWidth().clip(CardDefaults.shape).onSizeChanged { width = it.width }) {
        val side = if (x > 0) right else if (x < 0) left else null
        if (side != null) Box(Modifier.matchParentSize().background(if (abs(x) >= width * FAR) side.color else Color.Gray).padding(horizontal = 20.dp).clearAndSetSemantics { },
            contentAlignment = if (side === right) Alignment.CenterStart else Alignment.CenterEnd) { Text(side.label, color = Color.White, style = MaterialTheme.typography.labelLarge) }
        Box(Modifier.offset { IntOffset(x.roundToInt(), 0) }.draggable(rememberDraggableState { x = if (left == null) (x + it).coerceAtLeast(0f) else x + it }, Orientation.Horizontal,
            onDragStarted = { sliding?.cancel() }, onDragStopped = { letGo(it) })) {
            row(Modifier.semantics { customActions = listOfNotNull(right, left).map { CustomAccessibilityAction(it.label) { scope.launch { finish(it) }; true } } })
        }
    }
}

/** Colours behind a row that is pushed aside, with white words on them. */
val SAVE_COLOR = Color(0xFF1A7F37)
val CHANGE_COLOR = Color(0xFF1F6FEB)
val DELETE_COLOR = Color(0xFFCF222E)
val SKIP_COLOR = Color(0xFF57606A)

/** Two words that belong together, at both ends of a line: "Cashback   +₹25.00". With [onClick], a tap opens the entries behind the sum. */
@Composable
fun Fact(label: String, value: String, strong: Boolean = false, color: Color = Color.Unspecified, note: String? = null, onClick: (() -> Unit)? = null) =
    Row((if (onClick == null) Modifier else Modifier.clickable(onClickLabel = SEE_ENTRIES, onClick = onClick).heightIn(min = 48.dp)).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val weight = if (strong) FontWeight.SemiBold else null
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = weight)
            if (note != null) Note(note)
        }
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = weight, color = color)
        if (onClick != null) Arrow()
    }

const val SEE_ENTRIES = "See the entries"

/** Marks what can be tapped. */
@Composable
fun Arrow() = Icon(painterResource(R.drawable.ic_back), contentDescription = null, Modifier.padding(start = 6.dp).size(14.dp).rotate(180f), tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** A field you tap to choose its value. */
@Composable
fun PickField(label: String, value: String?, placeholder: String, onClick: () -> Unit) = Surface(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraSmall,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: placeholder, style = MaterialTheme.typography.bodyLarge,
            color = if (value == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun Section(title: String, sum: String? = null, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (sum != null) Text(sum, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Something to look at before saving. */
@Composable
fun Warning(title: String, text: String) = Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer) {
    Column(Modifier.padding(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Confirm(question: String, yes: String, onYes: () -> Unit, onNo: () -> Unit, no: String = "Keep") = AlertDialog(
    onDismissRequest = onNo,
    text = { Text(question, style = MaterialTheme.typography.bodyLarge) },
    confirmButton = { TextButton(onYes) { Text(yes) } },
    dismissButton = { TextButton(onNo) { Text(no) } },
)

@Composable
fun PageTitle(title: String, onBack: () -> Unit) = Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Back") }
    Text(title, style = MaterialTheme.typography.titleLarge)
}

@Composable
fun ListTitle(text: String) = Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)

@Composable
fun Toggle(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f))
    Switch(on, onCheckedChange = null)                           // the whole line is the switch, also for a screen reader
}

/** ‹ October 2026 › */
@Composable
fun PeriodBar(period: Period, onChange: (Period) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val what = if (period is Period.Month) "month" else "year"
    if (period is Period.Days) {
        Text(period.label, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
        TextButton({ onChange(Period.Month(YearMonth.from(minOf(period.last, LocalDate.now())))) }) { Text("Show by month") }
        return@Row
    }
    IconButton({ onChange(period.move(-1)) }) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Previous $what") }
    Text(titleOf(period), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    IconButton({ onChange(period.move(1)) }) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Next $what", Modifier.rotate(180f)) }
}

/** How much of a whole: 0 to 1. More than 1 fills it. The words next to it say the same. */
@Composable
fun Bar(part: Float, color: Color = MaterialTheme.colorScheme.primary) = Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = 0.15f))) {
    if (part > 0) Box(Modifier.fillMaxWidth(part.coerceIn(0.01f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
}

/** One column of a chart. [says]: for screen readers. [labelled]: with its sum above it. */
class ChartColumn(val name: String, val paise: Long, val says: String, val strong: Boolean = true, val labelled: Boolean = false, val bold: Boolean = false, val run: () -> Unit)

/** Columns next to each other, the oldest first. A tap on one runs it. */
@Composable
fun Columns(all: List<ChartColumn>) = Column {
    val most = all.maxOf { it.paise }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(148.dp), verticalAlignment = Alignment.Bottom) {
        for (c in all) Column(
            Modifier.weight(1f).fillMaxHeight().clickable(onClick = c.run).clearAndSetSemantics { contentDescription = c.says; onClick("Show") { c.run(); true } },
            verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (c.labelled) Text(compactRupees(c.paise), Modifier.wrapContentWidth(unbounded = true), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            Box(Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp).widthIn(max = 24.dp).fillMaxWidth().height((120f * c.paise.coerceAtLeast(0) / most).dp)
                .background(if (c.strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
        }
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        for (c in all) Box(Modifier.weight(1f).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            Text(c.name, style = MaterialTheme.typography.labelSmall, fontWeight = if (c.bold) FontWeight.Bold else null, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One share of a whole, with its bar. A tap opens what is behind it. */
@Composable
fun ShareBar(label: String, paise: Long, whole: Long, note: String, onClick: () -> Unit) = Column(Modifier.clickable(onClickLabel = SEE_ENTRIES, onClick = onClick).fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Text(rupees(paise), style = MaterialTheme.typography.bodyMedium)
        Arrow()
    }
    Bar(paise.toFloat() / whole.coerceAtLeast(1))
    Note(note)
}

@Composable
fun BudgetBar(use: BudgetUse, onClick: (() -> Unit)? = null) = Column((if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)).fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row {
        Text(use.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(if (use.level == Level.OVER) "${rupees(-use.leftPaise)} over" else "${rupees(use.leftPaise)} left", style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (use.level == Level.FINE) null else FontWeight.SemiBold)
    }
    Bar(use.spentPaise.toFloat() / use.limitPaise, when (use.level) { Level.FINE -> MaterialTheme.colorScheme.primary; Level.CLOSE -> warningColor(); Level.OVER -> MaterialTheme.colorScheme.error })
    Note("${rupees(use.spentPaise)} of ${rupees(use.limitPaise)} · ${use.percent}%")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, date: LocalDate?, onChange: (LocalDate) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField(label, date?.let { shortDate(it) }, "Choose a date") { open = true }
    if (!open) return
    val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog({ open = false },
        confirmButton = {
            TextButton({
                state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                open = false
            }) { Text("OK") }
        },
        dismissButton = { TextButton({ open = false }) { Text("Cancel") } }) { DatePicker(state) }
}
