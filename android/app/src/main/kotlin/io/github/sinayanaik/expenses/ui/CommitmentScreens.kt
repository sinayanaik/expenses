package io.github.sinayanaik.expenses.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.CardForm
import io.github.sinayanaik.expenses.CardPlace
import io.github.sinayanaik.expenses.core.AlertPlans
import io.github.sinayanaik.expenses.core.Commitment
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.CommitmentKind.BORROWED
import io.github.sinayanaik.expenses.core.CommitmentKind.CARD_EMI
import io.github.sinayanaik.expenses.core.CommitmentKind.FIXED
import io.github.sinayanaik.expenses.core.CommitmentKind.LENT
import io.github.sinayanaik.expenses.core.CommitmentKind.LOAN
import io.github.sinayanaik.expenses.core.CommitmentState
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.billAfter
import io.github.sinayanaik.expenses.core.daysBetween
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.rupees
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

// Rent, loans, purchases on EMI and money borrowed or lent, on the Credit tab: a line and a page for each, its form, and what you can do with it.
// Which months are paid, and what still counts, is worked out in core/Commitments.kt. The web app's js/ui/commitments.js.

private const val SAME_MONTH = 15L                               // moved further than that, it is another month
private const val ONLY_IF = "Choose one only when its own SMS is not in the app."

private fun often(n: Int) = if (n == 1) "every month" else if (n == 12) "every year" else "every $n months"
private fun nth(n: Int) = "$n" + if (n in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }

// ---- What it says -----------------------------------------------------------------

private fun ended(kind: CommitmentKind) = when (kind) { FIXED -> "It has ended"; LOAN -> "Paid off"; CARD_EMI -> "All of it is in your bills"; else -> "Settled" }

/** Where it stands: "Due 5 Jan, in 3 days", "Paid. The next one is due 5 Feb", "9 of 12 still to come, the next one with the bill of 20 Jan" */
fun standing(s: CommitmentState, today: LocalDate = LocalDate.now()): String {
    val c = s.commitment
    val due = s.due
    val done = c.doneAt
    if (s.finished) return if (done != null && !c.kind.isRegular) "Settled on ${shortDate(done.atZone(ZoneId.systemDefault()).toLocalDate(), today)}" else ended(c.kind)
    if (c.kind == CARD_EMI) return "${s.timesLeft}${c.timesAll?.let { " of $it" }.orEmpty()} still to come" + (s.nextBill?.let { ", the next one with the bill of ${shortDate(it, today)}" }.orEmpty())
    if (c.kind.isPersonal) {
        val b = s.dues.single()
        if (b.due != null) return billState(b, today = today)
        return listOfNotNull(c.madeOn?.let { "Since ${shortDate(it, today)}" }, "${rupees(b.paidPaise)} paid back".takeIf { b.paidPaise > 0 }).joinToString(" · ").ifEmpty { "No day is set" }
    }
    val more = s.dues.count { it.isOpen }
    if (due != null) return billState(due, today = today) + if (more > 1) " · $more are open" else ""
    return "${if (s.dues.any { it.payments.isNotEmpty() || it.reminder.doneAt != null }) "Paid. The next" else "The first"} one is due ${shortDate(s.next!!.due!!, today)}"
}

/** What is to be paid now, or for one that ends all that is left. */
private fun amountOf(s: CommitmentState) = if (s.commitment.kind.isRegular) s.dues.sumOf { it.leftPaise ?: 0 } else s.left

@Composable
fun CommitmentLine(s: CommitmentState, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val late = if (s.overdue) MaterialTheme.colorScheme.error else Color.Unspecified
    Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(s.commitment.name, style = MaterialTheme.typography.bodyLarge)
        Text(standing(s), style = MaterialTheme.typography.bodySmall, color = if (s.overdue) late else MaterialTheme.colorScheme.onSurfaceVariant)
        val times = s.timesLeft
        if (s.commitment.kind == LOAN && !s.finished && times != null) Note("${counted(times, "instalment")} left, ${rupees(s.left)} in all")
    }
    val amount = amountOf(s)
    if (amount > 0) Text(rupees(amount), style = MaterialTheme.typography.titleMedium, color = late)
    else if (!s.finished && s.dues.isNotEmpty()) Text("Paid", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- One of them --------------------------------------------------------------------

/** What was agreed: "₹15,000.00 every month on the 5th. Paid to Ravi from HDFC." */
private fun facts(s: CommitmentState, account: String?): List<String> {
    val c = s.commitment
    if (c.kind.isPersonal) return listOfNotNull(c.madeOn?.let { "Since ${shortDate(it)}." })
    if (c.kind == CARD_EMI) return listOfNotNull("${rupees(c.amountPaise)} in each bill of ${account ?: "a card that is gone"}.", c.pricePaise?.let { "The price was ${rupees(it)}." })
    return listOfNotNull(
        "${rupees(c.amountPaise)} ${often(c.every)}${c.dueDay?.let { " on the ${nth(it)}" }.orEmpty()}.",
        if (c.payee == null && account == null) null else "Paid${c.payee?.let { " to $it" }.orEmpty()}${account?.let { " from $it" }.orEmpty()}.",
        if (c.kind != LOAN || s.finished) null else if (s.timesLeft == null) "Say under Edit how many are left. Then all of it counts in what you owe." else c.timesAll?.let { "${s.timesLeft} of $it instalments are left." })
}

@Composable
fun CommitmentPage(s: CommitmentState, known: Known, plans: AlertPlans?, actions: CardActions) {
    val c = s.commitment
    val lent = c.kind == LENT
    val card = known.anyMethod(c.methodId)?.takeIf { c.kind == CARD_EMI }
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "now") {
            Section(if (lent) "Still to come back" else if (c.kind == CARD_EMI) "Still to come into your bills" else "You owe") {
                Text(rupees(s.counts), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Text(standing(s), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = if (s.overdue) MaterialTheme.colorScheme.error else Color.Unspecified)
                Note((listOf("${c.kind.label}.") + facts(s, known.methodName(c.methodId))).joinToString(" "))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.kind != CARD_EMI && c.doneAt == null) {
                        if (!s.finished) Button({ actions.payCommitment(s) }) { Text(if (lent) "Money came back" else "Record payment") }
                        if (c.kind.isPersonal) Quiet(if (lent) "Lent more" else "Borrowed more") { actions.payCommitment(s, more = true) }
                    }
                    if (card != null) Quiet("See the card") { actions.openCards(CardPlace(card.id)) }
                    Quiet("Edit") { actions.changeCommitment(s) }
                }
            }
        }
        if (canRemindOf(s))
            item(key = "alerts") { Remind(plans?.let { it.own[c.id] ?: it.all }, own = plans?.own?.containsKey(c.id) == true) { actions.openAlerts(c.id) } }
        // The next one too, so that you can say now that it will be different
        val months = (s.dues + listOfNotNull(s.next)).asReversed()
        if (c.kind.isRegular && months.isNotEmpty()) item(key = "months") {
            Section("Every payment that was due") {
                for (b in months) Fact("Due ${shortDate(b.due!!)}", rupees(b.totalPaise ?: 0), color = if (b.overdue) MaterialTheme.colorScheme.error else Color.Unspecified,
                    note = if (b.now || !b.isOpen || b.paidPaise > 0) billState(b) else "Counts from the first of its month") { actions.changeMonth(b) }
                Note("Tap one to change its amount or day, ${if (c.kind == FIXED) "to skip it, " else ""}or to say that it is paid without an entry.")
            }
        }
        if (s.payments.isNotEmpty()) item(key = "entries") {
            Section(if (c.kind == CARD_EMI) "The purchase" else if (c.kind.isPersonal) "What went back and forth" else "Entries that you put here") {
                for (t in s.payments.asReversed()) {
                    val came = t.direction == "credit"
                    Fact(t.merchant?.ifBlank { null } ?: known.category(t.categoryId)?.name ?: "Entry", (if (came) "+" else if (c.kind.isPersonal) "−" else "") + rupees(t.amountPaise),
                        color = if (came) creditColor() else Color.Unspecified, note = shortDate(t.date)) { actions.openEntry(t.id) }
                }
            }
        }
        item(key = "end") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (c.doneAt != null) Quiet("Open again") { actions.settle(s, false) }
                else if (!s.finished) Quiet(when (c.kind) { FIXED -> "It has ended"; LOAN -> "Paid off"; CARD_EMI -> "Settled early"; else -> "Settled" }) { actions.settle(s, true) }
                OutlinedButton({ actions.removeCommitment(s) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
            Note("Its entries stay when you remove it.")
        }
    }
}

@Composable
private fun Quiet(text: String, onClick: () -> Unit) = OutlinedButton(onClick) { Text(text, color = MaterialTheme.colorScheme.primary) }

// ---- What kind it is --------------------------------------------------------------------

/** What can be added to the Credit tab. Without a [kind] it is a payment method, as every credit card. */
enum class Credit(val kind: CommitmentKind?, val label: String, val about: String) {
    CARD(null, "Credit card", "With its bill day, due date and limit"),
    PAY_LATER(null, "Pay later app", "LazyPay, Simpl, Amazon Pay Later: like a card, without a number"),
    FIXED(CommitmentKind.FIXED, "Fixed payment", "Rent, school fees, insurance: the same amount again and again"),
    LOAN(CommitmentKind.LOAN, "Loan or EMI", "Instalments that end one day"),
    CARD_EMI(CommitmentKind.CARD_EMI, "Card purchase on EMI", "Its card takes it in instalments"),
    BORROWED(CommitmentKind.BORROWED, "Money you borrowed", "From a friend or your family"),
    LENT(CommitmentKind.LENT, "Money you lent", "Kept apart from what you owe");

    companion object {
        fun choices(known: Known) = entries.filter { it != CARD_EMI || known.methods.any(::canHaveEmi) }
    }
}

private fun canHaveEmi(m: Method) = m.type == "credit_card" && !m.payLater

/** The same words from an entry that is there: it says what that payment was. */
private fun fromEntry(kind: CommitmentKind) = when (kind) {
    FIXED -> "It comes again" to "Rent, school fees, insurance"
    LOAN -> "It is an instalment" to "Of a loan, with more to come"
    CARD_EMI -> "The card takes it in instalments" to "Turned into EMI"
    BORROWED -> "I borrowed this money" to "You owe it until you pay it back"
    LENT -> "I lent this money" to "All of it, or a part"
}

@Composable
fun ColumnScope.CreditPage(choices: List<Credit>, onPick: (Credit) -> Unit, onBack: () -> Unit) = Choices("What do you want to add?", choices, { it.label to it.about }, onPick, onBack)

@Composable
fun ColumnScope.EntryKindPage(kinds: List<CommitmentKind>, onPick: (CommitmentKind) -> Unit, onBack: () -> Unit) = Choices("What is it?", kinds, ::fromEntry, onPick, onBack)

@Composable
private fun <T> ColumnScope.Choices(title: String, choices: List<T>, words: (T) -> Pair<String, String>, onPick: (T) -> Unit, onBack: () -> Unit) {
    PageTitle(title, onBack)
    Fields {
        for (choice in choices) Row(Modifier.fillMaxWidth().clickable { onPick(choice) }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(words(choice).first, style = MaterialTheme.typography.bodyLarge); Note(words(choice).second) }
            Arrow()
        }
    }
}

// ---- Its form ------------------------------------------------------------------------------

@Composable
private fun Words(value: String, label: String, hint: String, note: String? = null, onChange: (String) -> Unit) = OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text(hint) },
    singleLine = true, supportingText = note?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))

@Composable
private fun Count(value: String, label: String, wrong: Boolean, note: String? = null, onChange: (String) -> Unit) = OutlinedTextField(value, { text -> onChange(text.filter { it in '0'..'9' }.take(3)) }, Modifier.fillMaxWidth(), label = { Text(label) },
    singleLine = true, isError = wrong, supportingText = note?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))

/** One of a few, as chips. [none]: what it says when you choose none of them, or null when you have to. */
@Composable
private fun Accounts(title: String, some: List<Method>, current: String?, none: String?, note: String? = null, onPick: (String?) -> Unit) {
    if (some.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (none != null) FilterChip(current == null, { onPick(null) }, { Text(none) })
        for (m in some) FilterChip(current == m.id, { onPick(m.id) }, { Text(m.name) })
    }
    if (note != null) Note(note)
}

private fun hasMoney(m: Method) = m.type in setOf("bank_account", "wallet", "cash")
private val EVERY = listOf(1, 2, 3, 4, 6, 12)

/**
 * Adds rent, a loan, a purchase on EMI or money borrowed or lent, or changes it. What you type is kept in [form], outside this page.
 * [here]: the one that you change. [entry]: it is made from a payment that is there.
 */
@Composable
fun ColumnScope.PromiseForm(form: CommitmentForm, here: CommitmentState?, entry: Boolean, known: Known, onChange: (CommitmentForm) -> Unit, onNewCategory: (String) -> Unit, onSave: () -> Unit, onBack: () -> Unit) {
    val today = LocalDate.now()
    val scroll = rememberScrollState()                           // so that it is where it was after you chose a category
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) {
        val close = { picking = false }
        BackHandler(onBack = close)
        return CategoryPage(known, form.categoryId, onPick = { onChange(form.copy(categoryId = it)); close() }, onAdd = { onNewCategory(it); close() }, onBack = close, about = form.name.ifBlank { null }, only = "expense")
    }
    val linked = entry || here?.payments.orEmpty().isNotEmpty()
    val problem = form.problem(here, today)
    val accounts = known.allMethods.filter { !it.archived || it.id == form.methodId }

    PageTitle(if (here == null) form.kind.label else "Change ${here.commitment.name}", onBack)
    Fields(scroll) {
        when (form.kind) {
            CARD_EMI -> {
                Words(form.name, "What you bought", "Phone") { onChange(form.copy(name = it)) }
                val from = form.madeOn ?: today
                Accounts("With which card", accounts.filter(::canHaveEmi), form.methodId, none = null) { id ->
                    // The first bill goes with the card, unless you chose the day yourself
                    val untouched = form.startsOn == null || form.startsOn == billAfter(known.anyMethod(form.methodId), from)
                    onChange(form.copy(methodId = id, startsOn = if (untouched) billAfter(known.anyMethod(id), from) ?: form.startsOn else form.startsOn))
                }
                Sum(form.amount, "In each bill", "With interest, without the tax on it.") { onChange(form.copy(amount = it)) }
                Count(form.times, "In how many bills", form.wrongTimes, "All of them, also those that you had already.") { onChange(form.copy(times = it)) }
                DateField("First bill that has one", form.startsOn) { onChange(form.copy(startsOn = it)) }
                Note("The day on which that bill was or will be made.")
                Sum(form.price, "Price", "It takes up that much of the card's limit, and gives some back with each bill.") { onChange(form.copy(price = it)) }
                if (linked) {
                    DateField("Turned into EMI on", form.madeOn) { onChange(form.copy(madeOn = it)) }
                    Note("On that day the price comes off what you owe on the card. From then on each bill has an instalment.")
                }
            }
            BORROWED, LENT -> {
                val lent = form.kind == LENT
                Words(form.name, if (lent) "To whom" else "From whom", "Rahul") { onChange(form.copy(name = it)) }
                Sum(form.amount, "How much in all", if (entry) "When only a part of that payment is for this, enter that part. The entry then stays as it is." else null) { onChange(form.copy(amount = it)) }
                DateField("When", form.madeOn) { onChange(form.copy(madeOn = it)) }
                DateField(if (lent) "To come back by" else "To pay back by", form.startsOn) { onChange(form.copy(startsOn = it)) }
                if (form.startsOn == null) Note("Leave it empty when you did not agree on a day.") else TextButton({ onChange(form.copy(startsOn = null)) }) { Text("No day after all") }
                if (here == null && !entry) Accounts(if (lent) "Also take it off" else "Also put it in", accounts.filter(::hasMoney), form.account, "No account", ONLY_IF) { onChange(form.copy(account = it)) }
            }
            FIXED, LOAN -> {
                val loan = form.kind == LOAN
                Words(form.name, "Name", if (loan) "Car loan" else "House rent") { onChange(form.copy(name = it)) }
                Sum(form.amount, if (loan) "Instalment" else "Amount each time", if (here?.open != null) "Another amount counts from the next one that is not paid." else null) { onChange(form.copy(amount = it)) }
                DateField("Next one due on", form.startsOn) { onChange(form.copy(startsOn = it)) }
                if (!loan) {
                    Text("How often", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (n in EVERY) FilterChip(form.every == n, { onChange(form.copy(every = n)) }, { Text(often(n).replaceFirstChar { it.uppercase() }) }) }
                }
                Count(form.times, "How many are left", form.wrongTimes, if (loan) "With the next one. Then all that is left counts in what you owe." else "Leave it empty when it has no end.") { onChange(form.copy(times = it)) }
                if (loan) Count(form.timesAll, "How many in all", form.wrongTimesAll) { onChange(form.copy(timesAll = it)) }
                Words(form.payee, "Paid to", "Ravi Kumar", "As your bank writes it. Then its SMS ticks it off by name. Without it, by the amount.") { onChange(form.copy(payee = it)) }
                Accounts("Paid from", accounts, form.methodId, "Not set") { onChange(form.copy(methodId = it)) }
                PickField("Category", known.category(form.categoryId)?.name, "Choose a category") { picking = true }
            }
        }
        if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
    }
    SaveButton(form.isComplete(here, linked) && problem == null, onSave)
}

/** A payment for it, or with [CardForm.Paid.more] what you borrowed or lent on top. */
@Composable
fun ColumnScope.PaidForm(open: CardForm.Paid, known: Known, onSave: (amount: Long, day: LocalDate, method: String?) -> Unit, onBack: () -> Unit) {
    val s = open.state
    val c = s.commitment
    val lent = c.kind == LENT
    val person = c.kind.isPersonal
    var amount by rememberSaveable { mutableStateOf(if (open.more) "" else typed(s.open?.leftPaise?.takeIf { it > 0 } ?: s.left.takeIf { it > 0 } ?: c.amountPaise)) }
    var day by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var method by rememberSaveable { mutableStateOf(c.methodId.takeIf { !person }) }
    val sum = parsePaise(amount)?.takeIf { it > 0 }
    val paidOn = LocalDate.parse(day)
    val early = paidOn <= LocalDate.now()

    PageTitle(when { open.more -> if (lent) "Lent ${c.name} more" else "Borrowed more from ${c.name}"; lent -> "${c.name} paid back"; else -> "Payment for ${c.name}" }, onBack)
    Fields {
        Sum(amount, "Amount", if (person) null else "Is its SMS in the app? Then open that entry and choose this under Part of.") { amount = it }
        DateField(if (open.more) "When" else "Paid on", paidOn) { day = it.toString() }
        if (!early) Text("It cannot be after today.", color = MaterialTheme.colorScheme.error)
        val accounts = known.allMethods.filter { !it.archived && (!person || hasMoney(it)) }
        Accounts(if (!person) "Paid from" else if (lent == open.more) "Also take it off" else "Also put it in", accounts, method, if (person) "No account" else "Not set", if (person) ONLY_IF else null) { method = it }
    }
    SaveButton(sum != null && early) { onSave(sum!!, paidOn, method) }
}

/** One month of rent or a loan: another amount or day, skip it, or paid without an entry. */
@Composable
fun ColumnScope.MonthForm(b: Due, c: Commitment, onSave: (amount: Long, due: LocalDate) -> Unit, onSkip: () -> Unit, onPaid: (Boolean) -> Unit, onBack: () -> Unit) {
    var amount by rememberSaveable { mutableStateOf(typed(b.totalPaise)) }
    var day by rememberSaveable { mutableStateOf(b.due.toString()) }
    val dueOn = LocalDate.parse(day)
    val sum = parsePaise(amount)?.takeIf { it > 0 }
    val other = abs(daysBetween(b.day ?: dueOn, dueOn)) > SAME_MONTH

    PageTitle("${c.name}, due ${shortDate(b.due!!)}", onBack)
    Fields {
        Sum(amount, "Amount this time") { amount = it }
        DateField("Due on", dueOn) { day = it.toString() }
        if (other) Text("That is another month. Change the day of all of them under Edit.", color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (b.isOpen && c.kind == FIXED) Quiet("Skip it", onSkip)
            if (b.isOpen) Quiet("Paid, no entry") { onPaid(true) }
            if (b.reminder.doneAt != null) Quiet("Not paid yet") { onPaid(false) }
        }
        b.reminder.sms?.let { Text("Original SMS", style = MaterialTheme.typography.titleSmall); Note(it) }
    }
    SaveButton(sum != null && !other) { onSave(sum!!, dueOn) }
}
