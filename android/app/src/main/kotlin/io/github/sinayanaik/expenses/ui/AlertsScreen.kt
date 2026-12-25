package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.Access
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.AlertPlans
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.CommitmentState
import io.github.sinayanaik.expenses.core.MOST_DAYS
import io.github.sinayanaik.expenses.core.MOST_TIMES
import io.github.sinayanaik.expenses.core.alertKey
import io.github.sinayanaik.expenses.core.nextAlert
import io.github.sinayanaik.expenses.data.Entries
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "9:00 am" */
internal fun clock(time: LocalTime): String = time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)).lowercase(Locale.ENGLISH)

private fun List<String>.inWords() = if (size < 2) joinToString() else dropLast(1).joinToString(", ") + " and " + last()

/** "3 days before and on the day, at 9:00 am and 7:00 pm. After that every day until it is paid." */
internal fun planWords(p: AlertPlan): String {
    if (!p.on) return "Off"
    val days = p.days.filter { it > 0 }.sortedDescending()
    val before = listOfNotNull(if (days.isEmpty()) null else "${days.map { "$it" }.inWords()} ${if (days == listOf(1)) "day" else "days"} before", "on the day".takeIf { 0 in p.days }).inWords()
    if (p.times.isEmpty() || before.isEmpty() && !p.afterDue) return if (p.onBill) "Only when a new bill comes" else "No day or time chosen"
    val at = "at ${p.times.sorted().map(::clock).inWords()}"
    return if (before.isEmpty()) "Every day after the due date until it is paid, $at" else "$before, $at".replaceFirstChar { it.uppercase() } + if (p.afterDue) ". After that every day until it is paid" else ""
}

/** On the Credit tab: when it reminds you. A tap changes it. [own]: this card or commitment has times of its own. */
@Composable
internal fun Remind(plan: AlertPlan?, own: Boolean = false, onClick: () -> Unit) = Card(onClick, Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_bell), contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(if (own) "Its own reminders" else "Reminders", style = MaterialTheme.typography.bodyLarge)
            if (plan != null) Note(planWords(plan))
        }
        Arrow()
    }
}

/** When to remind you of card bills, rent, instalments and what you borrowed: for all ([of] is null), or for one card or commitment. What you change counts at once. */
@Composable
fun AlertsScreen(entries: Entries?, plans: AlertPlans?, of: String?, access: Access, onPlan: (String?, AlertPlan?) -> Unit, onOne: (String) -> Unit, onAllow: () -> Unit, onExact: () -> Unit, onSample: () -> Unit, onBack: () -> Unit) = Scaffold { inner ->
    Column(Modifier.padding(inner).fillMaxSize()) {
        PageTitle(of?.let { entries?.known?.run { methodName(it) ?: commitment(it)?.name } } ?: "Reminders", onBack)
        if (entries == null || plans == null) return@Column
        val own = of?.let { plans.own[it] }
        val plan = own ?: plans.all
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!access.notifications || !access.bills) item(key = "off") {
                Section("This phone does not show them") {
                    Text("Notifications of what is due are turned off for this app.", style = MaterialTheme.typography.bodyMedium)
                    Button(onAllow) { Text("Allow notifications") }
                }
            }
            if (of != null) item(key = "own") {
                Section("Only for this") {
                    Toggle("Times of its own", own != null) { onPlan(of, if (it) plans.all else null) }
                    if (own == null) Note("Now as for all: ${planWords(plans.all).replaceFirstChar { it.lowercase() }}.")
                }
            }
            if (of == null || own != null) item(key = "plan") { Plan(plan) { onPlan(of, it) } }
            item(key = "next") {
                val next = nextAlert(entries.cards.ahead.filter { of == null || it.alertKey == of }, plans, LocalDateTime.now())
                Section("Next") {
                    Text(if (next == null) "Nothing to remind you of now." else "${dayWords(next.toLocalDate())}, ${clock(next.toLocalTime())}", style = MaterialTheme.typography.bodyLarge)
                    Note("A bill that is paid is not announced, and its alert goes away. It counts as paid with the bank's SMS, or when you say so.")
                    OutlinedButton(onSample) { Text("Show a sample", color = MaterialTheme.colorScheme.primary) }
                }
            }
            if (of == null) {
                val some = entries.cards.cards.filterNot { it.card.archived }.map { it.card.id!! to it.card.name } + entries.cards.commitments.filter(::canRemindOf).map { it.commitment.id to it.commitment.name }
                if (some.isNotEmpty()) item(key = "one") {
                    Section("For one of them") {
                        for ((id, name) in some) Row(Modifier.clickable { onOne(id) }.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name, style = MaterialTheme.typography.bodyMedium); Note(plans.own[id]?.let(::planWords) ?: "As for all") }
                            Arrow()
                        }
                    }
                }
            }
            item(key = "phone") {
                Section("If they come late or not at all") {
                    if (!access.exact) {
                        Text("This phone does not let the app ring at the minute, so a reminder can come later when the phone is asleep.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onExact) { Text("Allow exact alarms", color = MaterialTheme.colorScheme.primary) }
                    }
                    Note("Open App info, then Battery, and allow background use. Xiaomi, Oppo, Vivo and Realme phones also have an Autostart switch: turn it on. What was missed while the phone was off comes when it is on again.")
                }
            }
        }
    }
}

/** Rent, a loan that goes on, and what you borrowed until a day. */
internal fun canRemindOf(s: CommitmentState) = !s.finished && (s.commitment.kind.isRegular || s.commitment.kind == CommitmentKind.BORROWED && s.commitment.startsOn != null)

private fun dayWords(day: LocalDate, today: LocalDate = LocalDate.now()) = when (day) { today -> "Today"; today.plusDays(1) -> "Tomorrow"; else -> shortDate(day, today) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Plan(plan: AlertPlan, onChange: (AlertPlan) -> Unit) {
    var time by rememberSaveable { mutableStateOf<String?>(null) }           // the one that is being changed, or NEW
    Section("When") {
        Toggle("Remind me of bills, rent and loans", plan.on) { onChange(plan.copy(on = it)) }
        if (!plan.on) return@Section
        Text("Days before it is due", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (day in 0..MOST_DAYS) FilterChip(day in plan.days, { onChange(plan.copy(days = if (day in plan.days) plan.days - day else plan.days + day)) }, { Text(if (day == 0) "On the day" else "$day") })
        }
        Text("Times on those days", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in plan.times.sorted()) OutlinedButton({ time = t.toString() }) { Text(clock(t), color = MaterialTheme.colorScheme.primary) }
            if (plan.times.size < MOST_TIMES) TextButton({ time = NEW }) { Text("+ Add a time") }
        }
        if (plan.times.isEmpty()) Text("Add a time, or nothing reminds you.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Toggle("Every day after the due date, until it is paid", plan.afterDue) { onChange(plan.copy(afterDue = it)) }
        Toggle("Also when the SMS of a new bill comes", plan.onBill) { onChange(plan.copy(onBill = it)) }
    }
    val editing = time ?: return
    val before = if (editing == NEW) null else LocalTime.parse(editing)
    TimeDialog(before, onSet = { time = null; onChange(plan.copy(times = plan.times - listOfNotNull(before).toSet() + it).tidy()) },
        onRemove = before?.let { { time = null; onChange(plan.copy(times = plan.times - it)) } }, onClose = { time = null })
}

private const val NEW = "new"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(before: LocalTime?, onSet: (LocalTime) -> Unit, onRemove: (() -> Unit)?, onClose: () -> Unit) {
    val state = rememberTimePickerState(before?.hour ?: 9, before?.minute ?: 0, is24Hour = false)
    AlertDialog(onClose, text = { TimePicker(state) },
        confirmButton = { TextButton({ onSet(LocalTime.of(state.hour, state.minute)) }) { Text("OK") } },
        dismissButton = {
            if (onRemove != null) TextButton(onRemove, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") }
            TextButton(onClose) { Text("Cancel") }
        })
}
