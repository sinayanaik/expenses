package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.BudgetUse
import io.github.sinayanaik.expenses.core.Level
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.rupees
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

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
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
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
fun Toggle(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f))
    Switch(on, onChange)
}

/** ‹ October 2026 › */
@Composable
fun PeriodBar(period: Period, onChange: (Period) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val what = if (period is Period.Month) "month" else "year"
    IconButton({ onChange(period.move(-1)) }) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Previous $what") }
    Text(titleOf(period), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    IconButton({ onChange(period.move(1)) }) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Next $what", Modifier.rotate(180f)) }
}

/** How much of a whole: 0 to 1. More than 1 fills it. The words next to it say the same. */
@Composable
fun Bar(part: Float, color: Color = MaterialTheme.colorScheme.primary) = Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = 0.15f))) {
    if (part > 0) Box(Modifier.fillMaxWidth(part.coerceIn(0.01f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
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
fun DateField(label: String, date: LocalDate, onChange: (LocalDate) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField(label, shortDate(date), "Choose a date") { open = true }
    if (!open) return
    val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog({ open = false },
        confirmButton = {
            TextButton({
                state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                open = false
            }) { Text("OK") }
        },
        dismissButton = { TextButton({ open = false }) { Text("Cancel") } }) { DatePicker(state) }
}
