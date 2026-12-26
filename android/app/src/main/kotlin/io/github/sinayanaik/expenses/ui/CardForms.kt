package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.ScrollState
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.CardForm
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.dueAfter
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.rupees
import java.time.LocalDate

@Composable
internal fun Sum(value: String, label: String, note: String? = null, onChange: (String) -> Unit) = OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, prefix = { Text("₹") }, singleLine = true,
    isError = value.isNotBlank() && parsePaise(value) == null, supportingText = note?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

@Composable
internal fun ColumnScope.Fields(scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@Composable
internal fun SaveButton(enabled: Boolean, onSave: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
    Spacer(Modifier.weight(1f))
    Button(onSave, enabled = enabled) { Text("Save") }
}

/** The bill of a card as it is on paper: for one that no message told of, or to correct one. */
@Composable
fun ColumnScope.BillForm(open: CardForm.Bill, onSave: (amount: Long, least: Long?, made: LocalDate, due: LocalDate) -> Unit, onBack: () -> Unit) {
    val today = LocalDate.now()
    val c = open.card
    val told = open.bill?.takeIf { !it.estimated }
    val here = open.bill ?: c.bill?.takeIf { it.estimated && open.made == null }
    val was = open.made ?: here?.made ?: c.next?.made?.takeIf { it <= today } ?: today
    var amount by rememberSaveable { mutableStateOf(typed(told?.totalPaise)) }
    var least by rememberSaveable { mutableStateOf(typed(told?.reminder?.minPaise)) }
    var made by rememberSaveable { mutableStateOf(was.toString()) }
    var due by rememberSaveable { mutableStateOf((here?.due ?: dueAfter(c.card, was))?.toString()) }
    val billedOn = LocalDate.parse(made)
    val dueOn = due?.let(LocalDate::parse)
    val sum = parsePaise(amount)
    val wrong = when {
        billedOn > today -> "It cannot be made after today."
        dueOn != null && dueOn < billedOn -> "It is due before it is made."
        else -> null
    }

    PageTitle(if (told != null) "Change the bill" else "Bill of ${c.card.name}", onBack)
    Fields {
        Sum(amount, "Total due", here?.takeIf { it.estimated }?.totalPaise?.takeIf { it > 0 }?.let { "Your entries say ${rupees(it)}." }) { amount = it }
        Sum(least, "Minimum due") { least = it }
        DateField("Made on", billedOn) { day ->
            // The due date goes with it, unless you chose one yourself
            if (due == null || dueOn == dueAfter(c.card, billedOn)) due = dueAfter(c.card, day)?.toString() ?: due
            made = day.toString()
        }
        DateField("Due on", dueOn) { due = it.toString() }
        if (wrong != null) Text(wrong, color = MaterialTheme.colorScheme.error)
    }
    SaveButton(sum != null && dueOn != null && wrong == null && (least.isBlank() || parsePaise(least) != null)) { onSave(sum!!, parsePaise(least)?.takeIf { it > 0 }, billedOn, dueOn!!) }
}

/** What you paid on a card, when, and from where. */
@Composable
fun ColumnScope.PaymentForm(open: CardForm.Payment, known: Known?, onSave: (amount: Long, day: LocalDate, from: String?) -> Unit, onBack: () -> Unit) {
    var amount by rememberSaveable { mutableStateOf(typed(open.bill?.takeIf { it.isOpen }?.toPay?.takeIf { it > 0 })) }
    var day by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var from by rememberSaveable { mutableStateOf<String?>(null) }
    val sum = parsePaise(amount)?.takeIf { it > 0 }
    val paidOn = LocalDate.parse(day)
    val early = paidOn <= LocalDate.now()

    PageTitle("Payment on ${open.card.name}", onBack)
    Fields {
        Sum(amount, "Amount") { amount = it }
        DateField("Paid on", paidOn) { day = it.toString() }
        if (!early) Text("It cannot be paid after today.", color = MaterialTheme.colorScheme.error)
        val accounts = known?.allMethods.orEmpty().filter { !it.archived && it.type == "bank_account" }
        if (accounts.isNotEmpty()) {
            Text("Also take it off", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(from == null, { from = null }, { Text("No account") })
                for (a in accounts) FilterChip(from == a.id, { from = a.id }, { Text(a.name) })
            }
            Note("Choose one only when its own SMS is not in the app.")
        }
    }
    SaveButton(sum != null && early) { onSave(sum!!, paidOn, from) }
}
