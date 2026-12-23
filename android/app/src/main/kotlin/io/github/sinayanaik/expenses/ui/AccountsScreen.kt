package io.github.sinayanaik.expenses.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.TextButton
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.Look
import io.github.sinayanaik.expenses.core.AccountState
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Flows
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Overview
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.Side
import io.github.sinayanaik.expenses.core.overview
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.sideOf
import io.github.sinayanaik.expenses.data.Entries
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private const val ADD = "new"                                    // in place of an id

/** What you have, what you owe, and for each account what came in and went out. [open]: the id of the one on screen. The web app's js/ui/accounts.js. */
@Composable
fun AccountsScreen(entries: Entries?, open: String?, onOpen: (String?) -> Unit, month: YearMonth, onMonth: (YearMonth) -> Unit, onSave: (Method) -> Unit, onSee: (Look) -> Unit, onMerge: (Method, Method) -> Unit, dues: DueActions,
    messages: @Composable () -> Unit, tabs: @Composable () -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val today = LocalDate.now()
    val shown = if (open == null) YearMonth.from(today) else month
    val o = remember(entries, shown, today) { entries?.let { overview(it.known.allMethods, it.known, it.money, shown, today, ZoneId.systemDefault()) } }
    val state = o?.accounts?.firstOrNull { it.account.id == open }

    if (editing != null && entries != null && o != null) {
        val change = o.accounts.firstOrNull { it.account.id == editing }
        BackHandler { editing = null }
        Scaffold { inner ->
            Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
                MethodForm(change?.account, entries.known, change?.balance, onSave = { onSave(it); editing = null }, onBack = { editing = null },
                    newType = if (o.accounts.any { it.side == Side.HAVE }) "credit_card" else "bank_account")
            }
        }
    } else Scaffold(bottomBar = tabs, snackbarHost = messages) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            when {
                o == null || entries == null -> Unit
                state == null -> All(o, entries.due, dues, onOpen) { editing = it }
                else -> {
                    PageTitle(state.account.name) { onOpen(null) }
                    val others = entries.known.allMethods.filter { it.id != state.account.id && sideOf(it) == state.side && !it.archived }
                    One(state, entries.known.allMethods, month, onMonth, onEdit = { editing = state.account.id }, others, onMerge = { onMerge(state.account, it) }, bills = entries.due.filter { it.isOpen && it.reminder.kind == "card" && it.account?.id == state.account.id }) { onSee(Look(Period.Month(month), Filter(accountId = state.account.id))) }
                }
            }
        }
    }
}

/** You can pay a card too much. Then it is money you have there. */
private fun owed(paise: Long) = if (paise < 0) "${rupees(-paise)} in your favour" else rupees(paise)

@Composable
private fun All(o: Overview, due: List<Due>, dues: DueActions, onOpen: (String?) -> Unit, onEdit: (String) -> Unit) {
    var showPaid by rememberSaveable { mutableStateOf(false) }
    val (toPay, paid) = due.partition { it.isOpen }
    val live = o.accounts.filterNot { it.account.archived }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Accounts", style = MaterialTheme.typography.headlineMedium) }
        item {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("Money you have", o.have?.let(::rupees) ?: "—", Modifier.weight(1f))
                Tile("You owe", o.owe?.let(::owed) ?: "—", Modifier.weight(1f))
            }
        }
        if (o.have == null && o.owe == null) item { Note("Enter what each account has, and what you owe on each card, once. The app then keeps count with every entry.") }
        if (due.isNotEmpty()) {
            item(key = "coming up") {
                Column(Modifier.padding(top = 8.dp)) {
                    Text("Coming up", style = MaterialTheme.typography.titleMedium)
                    val sum = toPay.sumOf { it.leftPaise ?: it.reminder.minPaise ?: 0 }
                    Note(if (toPay.isEmpty()) "Everything is paid." else "${rupees(sum)} still to be paid.")
                }
            }
            items(toPay, key = { "due ${it.reminder.id}" }) { DueRow(it, dues, Modifier.animateItem()) }
            if (toPay.isNotEmpty()) item(key = "due hint") { Note(DUE_HINT) }
            if (paid.isNotEmpty()) item(key = "due paid") { TextButton({ showPaid = !showPaid }, contentPadding = PaddingValues(0.dp)) { Text(if (showPaid) "Hide what is paid" else "Show ${paid.size} paid") } }
            if (showPaid) items(paid.asReversed(), key = { "due ${it.reminder.id}" }) { DueRow(it, dues, Modifier.animateItem()) }
        }
        fun group(title: String, side: Side?, note: String? = null) {
            val some = live.filter { it.side == side }
            if (some.isNotEmpty()) item(key = title) {
                Section(title) {
                    if (note != null) Note(note)
                    some.forEachIndexed { i, a -> if (i > 0) HorizontalDivider(); Line(a) { onOpen(a.account.id) } }
                }
            }
        }
        group("Accounts, wallets and cash", Side.HAVE)
        group("Credit cards", Side.OWE)
        group("Cards and UPI without an account", null, "Say which account they take money from, and its balance stays right.")
        item { OutlinedButton({ onEdit(ADD) }) { Text("+ Add account or card", color = MaterialTheme.colorScheme.primary) } }
    }
}

@Composable
private fun Line(a: AccountState, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(a.account.name, style = MaterialTheme.typography.bodyLarge)
            val m = listOfNotNull(a.month.out.takeIf { it > 0 }?.let { "out ${rupees(it)}" }, a.month.into.takeIf { it > 0 }?.let { "in ${rupees(it)}" })
            Note(if (m.isEmpty()) "Nothing this month" else "This month: ${m.joinToString(" · ")}")
        }
        val balance = a.balance
        if (balance != null) Text(if (a.side == Side.OWE) owed(balance) else rupees(balance), style = MaterialTheme.typography.titleMedium)
        else if (a.side != null) Text("Enter balance", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
    Limit(a)
}

@Composable
private fun Limit(a: AccountState) {
    val left = a.left ?: return
    val used = a.balance ?: return
    val whole = left + used
    val part = if (whole > 0) used.toFloat() / whole else 0f
    Bar(part, if (part >= 1) MaterialTheme.colorScheme.error else if (part >= 0.8f) warningColor() else MaterialTheme.colorScheme.primary)
    Note(if (left < 0) "${rupees(-left)} over the limit of ${rupees(whole)}" else "${rupees(left)} left of ${rupees(whole)}")
}

@Composable
private fun One(a: AccountState, methods: List<Method>, month: YearMonth, onMonth: (YearMonth) -> Unit, onEdit: () -> Unit, others: List<Method>, onMerge: (Method) -> Unit, bills: List<Due>, onSee: () -> Unit) {
    var merging by rememberSaveable { mutableStateOf(false) }
    if (merging) MergeDialog(a.account, others, onPick = { merging = false; onMerge(it) }, onClose = { merging = false })
    val account = a.account
    val card = a.side == Side.OWE
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "now") {
            Section(if (card) "You owe" else if (a.side == null) "No balance of its own" else "Balance") {
                val balance = a.balance
                if (balance != null) Text(if (card) owed(balance) else rupees(balance), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                else if (a.side != null) Button(onEdit) { Text(if (card) "Enter what you owe" else "Enter the balance") }
                a.said?.let { Note("From the bank's message of ${shortDate(it)}, and every entry after it.") }
                Limit(a)
                for (b in bills) Text("Bill of ${rupees(b.leftPaise ?: b.reminder.minPaise ?: 0)}: ${dueNote(b).replaceFirstChar { it.lowercase() }}", style = MaterialTheme.typography.bodyMedium,
                    color = if (b.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                a.cycle?.let { Text("${rupees(it.spentPaise)} spent since the last bill. The next one is made on ${shortDate(it.bill)}.", style = MaterialTheme.typography.bodyMedium) }
                if (card && (account.limitPaise == null || account.billDay == null)) Note("Add the limit and the bill day under Edit, to see what is left and what the next bill will be.")
                val linked = methods.filter { it.paysFrom == account.id && it.id != account.id }.map { it.name }
                if (linked.isNotEmpty()) Note("Also has what you pay with ${linked.joinToString(", ")}.")
                if (a.side == null) Note("Set under Edit which account it takes money from.")
                Note(listOfNotNull(METHOD_TYPES.firstOrNull { it.first == account.type }?.second, account.bank, account.last4, "archived".takeIf { account.archived }).joinToString(" · "))
                OutlinedButton(onEdit) { Text("Edit", color = MaterialTheme.colorScheme.primary) }
            }
        }
        item(key = "period") { PeriodBar(Period.Month(month)) { onMonth((it as Period.Month).month) } }
        item(key = "month") {
            Section("Money in and out") {
                Sums(a.month, card)
                OutlinedButton(onSee) { Text("See the entries", color = MaterialTheme.colorScheme.primary) }
            }
        }
        if (others.isNotEmpty()) item(key = "merge") {
            Section("The same account twice?") {
                Note("Move everything here into another one. It learns the number of this one, so its next SMS finds it.")
                OutlinedButton({ merging = true }) { Text("Merge into…", color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

@Composable
private fun Sums(m: Flows, card: Boolean) {
    Fact("Spent", rupees(m.spent))
    for ((label, paise, came) in listOf(
        Triple("Income", m.income, true), Triple("From people", m.people, true), Triple("Refunds", m.refund, true), Triple("Cashback", m.cashback, true),
        Triple(if (card) "Bills you paid" else "Card bills received", m.billIn, true), Triple(if (card) "Card bills paid from it" else "Card bills", m.billOut, false),
        Triple("Transfers in", m.movedIn, true), Triple("Transfers out", m.movedOut, false),
    )) if (paise > 0) { if (came) Fact(label, "+${rupees(paise)}", color = creditColor()) else Fact(label, rupees(paise)) }
    if (m.refund + m.cashback > 0) { HorizontalDivider(); Fact("Spent after refunds and cashback", rupees(m.net), strong = true) }
}
