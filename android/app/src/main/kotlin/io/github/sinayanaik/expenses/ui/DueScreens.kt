package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.Reminding
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.DueState
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.core.daysBetween
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.rupees
import java.time.LocalDate

/** What you can do with a bill or autopay under "Coming up". */
interface DueActions {
    /** You paid it, whether or not there is an entry for it. */
    suspend fun paid(due: Due): Boolean
    suspend fun remove(due: Due): Boolean
    fun open(due: Due)
}

internal const val DUE_HINT = "Swipe right when it is paid, left to remove or skip it. The payment's own SMS ticks it off too. Not counted as spent."

/** "Due 5 Jan · minimum ₹617.00", "Autopay on 28 Dec from HDFC savings", "Overdue since 5 Jan" */
fun dueNote(d: Due, today: LocalDate = LocalDate.now()): String {
    val r = d.reminder
    val day = when (r.dueOn) { today -> "today"; today.plusDays(1) -> "tomorrow"; else -> null }
    val on = shortDate(r.dueOn, today)
    if (d.state == DueState.PAID) return if (r.kind == "autopay") "Autopay on $on · paid" else "Due $on · paid"
    if (d.interest) return "Was due $on · minimum paid, interest runs on the rest"
    val least = r.minPaise?.takeIf { it > d.paidPaise && r.amountPaise != null }
    return listOfNotNull(
        "Borrowed".takeIf { r.kind == "borrowed" },
        if (r.kind == "autopay") "Autopay ${day ?: "on $on"}" + (d.account?.let { " from ${it.name}" } ?: "") else if (d.overdue) "Overdue since $on" else "Due ${day ?: on}",
        if (d.state == DueState.PART) "${rupees(d.paidPaise)} paid" else null,
        least?.let { "minimum ${rupees(it)}" },
        if (r.amountPaise != null) null else if (r.minPaise == null) "amount not known" else "minimum",
        if (d.estimated && r.amountPaise != null) "estimated" else null,
    ).joinToString(" · ")
}

/**
 * Where a card bill stands: "Due 25 Dec, in 3 days", "Paid on 21 Dec", "Overdue since 5 Dec". [past]: a later bill has come, with what was left of
 * this one. The same as billState() in js/ui/reminders.js.
 */
fun billState(b: Due, past: Boolean = false, today: LocalDate = LocalDate.now()): String {
    val total = b.totalPaise
    if (total != null && total <= 0) return "Nothing to pay"
    val guess = if (b.estimated && total != null) " · estimated" else ""
    val due = b.due
    val paidOn = b.paidOn
    if (!b.isOpen) return "Paid" + (paidOn?.let { " on ${shortDate(it, today)}" } ?: "") + (if (b.late && due != null && paidOn != null) ", ${counted(daysBetween(due, paidOn).toInt(), "day")} late" else "") + guess
    if (past) return (if (total == null) "Amount not known" else if (b.paidPaise > 0) "${rupees(b.paidPaise)} of it paid, the rest came with the next bill" else "No payment found") + guess
    if (due == null) return "Enter when it is due$guess"
    val on = shortDate(due, today)
    if (b.interest) return "Minimum paid. Interest runs on the rest since $on"
    val days = daysBetween(today, due).toInt()
    val state = if (b.overdue) "Overdue since $on" else if (days < 0) "Was due $on" else "Due $on, ${when (days) { 0 -> "today"; 1 -> "tomorrow"; else -> "in $days days" }}"
    return state + (if (b.state == DueState.PART) " · ${rupees(b.paidPaise)} paid" else "") + guess
}

/** You can pay a card too much. Then it is money you have there. */
internal fun owedWords(paise: Long) = if (paise < 0) "${rupees(-paise)} in your favour" else rupees(paise)

/** One line. While it is open you can push it aside. */
@Composable
fun DueRow(due: Due, actions: DueActions, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(due)
    // A month of rent can be skipped, but a loan or what you borrowed does not go away
    val left = when (due.commitment?.kind) { null -> "Remove"; CommitmentKind.FIXED -> "Skip"; else -> null }
    if (due.isOpen) SwipeRow(Swipe("Paid", SAVE_COLOR) { actions.paid(now) }, left?.let { Swipe(it, DELETE_COLOR) { actions.remove(now) } }, modifier) { DueCard(due, it, actions) }
    else DueCard(due, modifier, actions)
}

@Composable
private fun DueCard(due: Due, modifier: Modifier, actions: DueActions) = Card({ actions.open(due) }, modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val faint = MaterialTheme.colorScheme.onSurfaceVariant
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(due.title, style = MaterialTheme.typography.bodyLarge, color = if (due.isOpen) MaterialTheme.colorScheme.onSurface else faint)
            Text(dueNote(due), style = MaterialTheme.typography.bodySmall, color = if (due.overdue) MaterialTheme.colorScheme.error else faint)
        }
        val sum = if (due.isOpen) due.toPay else due.reminder.amountPaise ?: due.reminder.minPaise
        if (sum == null) { if (due.isOpen) Text("Enter bill", color = MaterialTheme.colorScheme.primary) }
        else Text(rupees(sum), style = MaterialTheme.typography.bodyLarge, fontWeight = if (due.overdue) FontWeight.SemiBold else null,
            color = if (due.overdue) MaterialTheme.colorScheme.error else if (due.isOpen) MaterialTheme.colorScheme.onSurface else faint)
    }
}

private val KINDS = listOf("bill" to "Bill", "card" to "Card bill", "loan" to "Loan", "autopay" to "Autopay")

/** What a reminder says, to correct it. For a message that the app did not take for one, also what it is about. */
@Composable
fun ColumnScope.ReminderForm(open: Reminding, onSave: (Reminder) -> Unit, onPaid: (Boolean) -> Unit, onRemove: () -> Unit, onBack: () -> Unit) {
    val r = open.reminder
    val due = open.due
    var kind by rememberSaveable { mutableStateOf(r.kind) }
    var payee by rememberSaveable { mutableStateOf(r.payee.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(typed(r.amountPaise)) }
    var least by rememberSaveable { mutableStateOf(typed(r.minPaise)) }
    var day by rememberSaveable { mutableStateOf(r.dueOn.toString()) }
    fun wrong(text: String) = text.isNotBlank() && parsePaise(text) == null

    PageTitle(if (due == null) "New reminder" else "Reminder", onBack)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (due != null) Text(dueNote(due), color = if (due.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((value, label) in KINDS) FilterChip(kind == value, { kind = value }, { Text(label) }) }
        OutlinedTextField(payee, { payee = it }, Modifier.fillMaxWidth(), label = { Text("Who or what") }, placeholder = { Text("Airtel") }, singleLine = true)
        @Composable
        fun Sum(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, prefix = { Text("₹") }, singleLine = true,
            isError = wrong(value), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Sum(amount, "Amount") { amount = it }
        if (kind == "card") Sum(least, "Minimum") { least = it }
        DateField(if (kind == "autopay") "Taken on" else "Due on", LocalDate.parse(day)) { day = it.toString() }
        if (r.sms != null) { Text("Original SMS", style = MaterialTheme.typography.titleSmall); Note(r.sms!!) }
        if (due != null && due.isOpen) TextButton({ onPaid(true) }) { Text("Mark as paid") }
        if (due != null && r.doneAt != null) TextButton({ onPaid(false) }) { Text("Not paid yet") }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (due != null) TextButton(onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.weight(1f))
        Button({ onSave(r.copy(kind = kind, payee = payee, amountPaise = parsePaise(amount), minPaise = if (kind == "card") parsePaise(least) else null, dueOn = LocalDate.parse(day))) },
            enabled = !wrong(amount) && !wrong(least) && (parsePaise(amount) ?: 0) > 0 || kind == "card" && amount.isBlank() && (parsePaise(least) ?: 0) > 0) { Text("Save") }
    }
}
