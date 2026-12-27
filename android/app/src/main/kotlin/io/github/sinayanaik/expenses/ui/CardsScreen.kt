package io.github.sinayanaik.expenses.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.CardPlace
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.AccountState
import io.github.sinayanaik.expenses.core.AlertPlans
import io.github.sinayanaik.expenses.core.CardState
import io.github.sinayanaik.expenses.core.CardTotals
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.CommitmentState
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Flows
import io.github.sinayanaik.expenses.core.Kind
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.NONE
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.Reason
import io.github.sinayanaik.expenses.core.Side
import io.github.sinayanaik.expenses.core.accepts
import io.github.sinayanaik.expenses.core.accountSums
import io.github.sinayanaik.expenses.core.daysBetween
import io.github.sinayanaik.expenses.core.percentOf
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.stats
import io.github.sinayanaik.expenses.data.Entries
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** What you can do on the Credit tab. */
interface CardActions {
    fun openCards(to: CardPlace)
    /** Asks for the bill of a card, or corrects [bill]. [made]: when it was made, for an older one. */
    fun enterBill(card: CardState, bill: Due? = null, made: LocalDate? = null)
    fun recordPayment(card: CardState)
    fun removeBill(bill: Due)
    /** You had marked it as paid, but it is not. */
    fun notPaidYet(bill: Due)
    fun see(filter: Filter, of: Period)
    fun seeAccount(id: String)
    /** When to remind of the bills of a card or of a commitment, or null for all of them. */
    fun openAlerts(of: String?)
    /** Adds rent, a loan, a purchase on EMI or money borrowed or lent. */
    fun addCommitment(kind: CommitmentKind)
    fun changeCommitment(state: CommitmentState)
    /** Asks for a payment. [more]: money that you borrowed or lent on top. */
    fun payCommitment(state: CommitmentState, more: Boolean = false)
    fun changeMonth(due: Due)
    fun settle(state: CommitmentState, done: Boolean)
    fun removeCommitment(state: CommitmentState)
    fun openEntry(id: String)
    /** Does what a [reason] for a bill that is off suggests. */
    fun fix(bill: Due, reason: Reason)
    /** Asks for a new entry on a card, with how much and when filled in. Less than 0: money that came back. */
    fun addMissing(cardId: String, paise: Long, day: LocalDate)
    fun saveFees(bill: Due, paise: Long)
    /** What is off about these bills is not told of any more, or it is again. */
    fun leaveGaps(bills: List<Due>, leave: Boolean)
    /** Looks for payments in the SMS since that day. */
    fun scanFrom(day: LocalDate)
}

private const val ADD = "new"                                    // in place of an id. With "/" and the id of a reminder: the card of that bill
private const val ADD_LATER = "later"
private const val CHOOSE = "choose"                              // what to add
private const val COLUMNS = 12
private const val A_YEAR = 365L
private val FAR = LocalDate.of(9999, 12, 31)

/**
 * Everything you owe: what is to be paid now, what you owe on each card, every bill and whether it adds up, and rent, loans and the others from
 * CommitmentScreens.kt. The web app's js/ui/cards.js.
 */
@Composable
fun CardsScreen(entries: Entries?, place: CardPlace, plans: AlertPlans?, actions: CardActions, dues: DueActions, onSave: (Method) -> Unit, onBack: () -> Unit, messages: @Composable () -> Unit, tabs: @Composable () -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val card = entries?.cards?.cards?.firstOrNull { it.card.id == place.card }
    val bill = card?.bills?.firstOrNull { it.reminder.id == place.bill }
    val commitment = entries?.cards?.commitments?.firstOrNull { it.commitment.id == place.commitment }

    if (editing == CHOOSE && entries != null) {
        BackHandler { editing = null }
        Scaffold { inner ->
            Column(Modifier.padding(inner).fillMaxSize()) {
                CreditPage(Credit.choices(entries.known), onPick = { editing = if (it == Credit.CARD) ADD else if (it == Credit.PAY_LATER) ADD_LATER else null; it.kind?.let(actions::addCommitment) }, onBack = { editing = null })
            }
        }
    } else if (editing != null && entries != null) {
        val state = entries.cards.cards.firstOrNull { it.card.id == editing }
        val stranger = entries.due.firstOrNull { "$ADD/${it.reminder.id}" == editing }?.reminder
        BackHandler { editing = null }
        Scaffold { inner ->
            Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
                MethodForm(if (editing == ADD_LATER) Method(null, "", "credit_card", payLater = true) else state?.card ?: stranger?.let { Method(null, it.payee.orEmpty(), "credit_card", it.bank, it.last4) }, entries.known, state?.owed, onSave = { onSave(it); editing = null }, onBack = { editing = null })
            }
        }
    } else Scaffold(bottomBar = tabs, snackbarHost = messages) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            when {
                entries == null -> Unit
                bill != null -> { PageTitle(billName(bill), onBack); BillPage(bill, card, entries.known, actions) }
                card != null -> { PageTitle(card.card.name, onBack); CardPage(card, entries.cards.commitments, entries.known, plans, actions) { editing = card.card.id } }
                commitment != null -> { PageTitle(commitment.commitment.name, onBack); CommitmentPage(commitment, entries.known, plans, actions) }
                place.gaps -> { PageTitle("Not accounted for", onBack); GapPage(entries.cards.cards, actions) }
                else -> Overview(entries, plans, actions, dues) { editing = it }
            }
        }
    }
}

private fun billName(b: Due) = b.made?.let { "Bill of ${shortDate(it)}" } ?: b.due?.let { "Bill due ${shortDate(it)}" } ?: "Bill"

// ---- Everything -------------------------------------------------------------------

@Composable
private fun Overview(entries: Entries, plans: AlertPlans?, actions: CardActions, dues: DueActions, onEdit: (String) -> Unit) {
    val cards = entries.cards.cards
    val strangers = entries.due.filter { it.reminder.kind == "card" && it.cardId == null }
    val (settled, open) = entries.cards.commitments.partition { it.finished }
    var month by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettled by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Credit", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                IconButton({ actions.openAlerts(null) }) { Icon(painterResource(R.drawable.ic_bell), contentDescription = "Reminders") }
            }
        }
        if (cards.isEmpty() && strangers.isEmpty() && open.isEmpty() && settled.isEmpty()) {
            item(key = "none") {
                Section("What you owe") {
                    Text("Add your credit cards, rent, loans, or money you borrowed. Then you see here what is to be paid and when, and what you owe in all.", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ onEdit(ADD) }) { Text("Add a credit card") }
                        OutlinedButton({ onEdit(CHOOSE) }) { Text("Add something else", color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
            return@LazyColumn
        }
        item(key = "sums") { Totals(entries.cards.totals, hasCards = cards.isNotEmpty(), hasLimit = cards.any { it.limit != null && !it.card.archived }) }
        if (entries.cards.totals.gaps > 0) item(key = "gaps") { GapLine(entries.cards.totals) { actions.openCards(CardPlace(gaps = true)) } }
        for ((title, some) in listOf("Credit cards" to cards.filterNot { it.card.payLater }, "Pay later" to cards.filter { it.card.payLater })) if (some.isNotEmpty()) item(key = title) {
            Section(title) { some.forEachIndexed { i, c -> if (i > 0) HorizontalDivider(); Line(c) { actions.openCards(CardPlace(c.card.id)) } } }
        }
        fun lines(some: List<CommitmentState>) = @Composable { some.forEachIndexed { i, s -> if (i > 0) HorizontalDivider(); CommitmentLine(s) { actions.openCards(CardPlace(commitment = s.commitment.id)) } } }
        for ((kind, some) in open.groupBy { it.commitment.kind }.toSortedMap()) item(key = kind.key) {
            Section(kind.group, rupees(some.sumOf { it.counts }).takeIf { kind == CommitmentKind.LENT || kind == CommitmentKind.LOAN || some.size > 1 }) { lines(some)() }
        }
        if (strangers.isNotEmpty()) {
            item(key = "strangers") { ListTitle("Bills of cards that are not in the app") }
            items(strangers, key = { "due ${it.reminder.id}" }) { b ->
                Column(Modifier.animateItem(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DueRow(b, dues)
                    OutlinedButton({ onEdit("$ADD/${b.reminder.id}") }) { Text("Add ${b.title.ifBlank { "this card" }}", color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        item(key = "add") { OutlinedButton({ onEdit(CHOOSE) }) { Text("+ Add what you owe", color = MaterialTheme.colorScheme.primary) } }
        item(key = "alerts") { Remind(plans?.all) { actions.openAlerts(null) } }
        byMonth(cards.filterNot { it.card.archived }, month, actions) { month = it }
        if (settled.isNotEmpty()) item(key = "settled") {
            TextButton({ showSettled = !showSettled }) { Text(if (showSettled) "Hide what is settled" else "Show ${settled.size} settled") }
            if (showSettled) Section("Settled") { lines(settled)() }
        }
    }
}

@Composable
private fun Totals(t: CardTotals, hasCards: Boolean, hasLimit: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val half = Modifier.height(IntrinsicSize.Min)
    Row(half, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("Due now", rupees(t.due), Modifier.weight(1f)) {
            Note(listOfNotNull(if (t.bills > 0) counted(t.bills, "bill") else "Nothing to pay", "${t.noAmount} without an amount".takeIf { t.noAmount > 0 }).joinToString(" · "))
            if (t.overdue > 0) Text("${t.overdue} overdue", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (hasCards) Tile("Minimum on cards", if (t.cardBills > 0 && t.noMinimum == t.cardBills) "—" else rupees(t.minimum), Modifier.weight(1f)) {
            Note(if (t.noMinimum > 0) "not known for ${counted(t.noMinimum, "bill")}" else if (t.cardBills > 0) "pay all of it to pay no interest" else "Nothing to pay")
        } else Owed(t, hasCards)
    }
    if (hasCards) Row(half, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Owed(t, hasCards)
        val limit = t.limit
        val used = t.used
        Tile("Limit used", used?.let { rupees(it.coerceAtLeast(0)) } ?: "—", Modifier.weight(1f)) { Note(if (limit != null && used != null && limit > 0) "${percentOf(used.coerceAtLeast(0), limit)}% of ${rupees(limit)}" else if (hasLimit) "enter what you owe on each card" else "enter the limits under Edit") }
    }
}

@Composable
private fun RowScope.Owed(t: CardTotals, hasCards: Boolean) = Tile("You owe in all", t.owed?.let(::owedWords) ?: "—", Modifier.weight(1f)) {
    val owed = t.owed ?: 0
    val besides = t.promised?.takeIf { it > 0 && owed > it }
    Note(listOfNotNull(besides?.let { "${rupees(owed - it)} on cards" }, besides?.let { "${rupees(it)} besides them" }, "of ${counted(t.billOnly, "card")} only the bill".takeIf { t.billOnly > 0 },
        "not known for ${counted(t.notKnown, "card")}".takeIf { t.notKnown > 0 }).joinToString(" · ").ifEmpty { if (hasCards) "the bills and what came after them" else "the next payment of each, and all of a loan" })
}

private fun nextBill(c: CardState) = c.next?.let { "next bill on ${shortDate(it.made)}" }

@Composable
private fun Line(c: CardState, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val b = c.bill
    val late = b != null && b.isOpen && b.overdue
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(c.card.name, style = MaterialTheme.typography.bodyLarge)
            val state = if (b == null) nextBill(c) ?: "Enter the day its bill is made" else listOfNotNull(billState(b), if (b.isOpen) null else nextBill(c)).joinToString(" · ")
            Text(state.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Note(c.owed.let { if (it == null) { if (c.counts == null) "What you owe is not known yet" else "Enter the day its bill is made to see all you owe" } else if (it < 0) owedWords(it) else "You owe ${rupees(it)}" })
            CardGap(c)
        }
        if (b != null) {
            val pay = b.toPay
            if (!b.isOpen) { if ((b.totalPaise ?: 0) > 0) Text("Paid", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            else if (pay == null) Text("Enter bill", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            else Text(rupees(pay), style = MaterialTheme.typography.titleMedium, color = if (late) MaterialTheme.colorScheme.error else Color.Unspecified)
        }
    }
    LimitBar(c.limit, c.left)
}

/** How much of the limit is used. */
@Composable
internal fun LimitBar(limit: Long?, left: Long?) {
    if (limit == null || left == null) return
    val part = if (limit > 0) (limit - left).toFloat() / limit else 0f
    Bar(part, if (part >= 1) MaterialTheme.colorScheme.error else if (part >= 0.8f) warningColor() else MaterialTheme.colorScheme.primary)
    Note(if (left < 0) "${rupees(-left)} over the limit of ${rupees(limit)}" else "${rupees(left)} left of ${rupees(limit)}")
}

// ---- Bills, month by month ----------------------------------------------------------

/** All cards together, and how much of a month each card was. [chosen]: the month you tapped. */
private fun LazyListScope.byMonth(cards: List<CardState>, chosen: String?, actions: CardActions, onChoose: (String) -> Unit) {
    val bills = cards.flatMap { c -> c.bills.filter { it.made != null && (it.totalPaise ?: 0) > 0 }.map { it to c } }
    val months = bills.groupBy { YearMonth.from(it.first.made!!) }.toSortedMap().entries.toList().takeLast(COLUMNS)
    if (months.size < 2) return
    val sums = months.map { (_, some) -> some.sumOf { it.first.totalPaise!! } }
    val at = months.indexOfFirst { it.key.toString() == chosen }.takeIf { it >= 0 } ?: months.lastIndex
    val shown = months[at].value.sortedByDescending { it.first.totalPaise!! }
    item(key = "months") {
        Section("Bills by month") {
            val top = sums.indexOf(sums.max())
            Columns(months.mapIndexed { i, (m, _) ->
                // The highest one has its sum too, unless it would run into that of the chosen one
                ChartColumn(m.format(DateTimeFormatter.ofPattern("MMM")), sums[i], "${monthName(m)}: ${rupees(sums[i])}", strong = i == at, labelled = i == at || i == top && kotlin.math.abs(top - at) > 1, bold = i == at) { onChoose(m.toString()) }
            })
            Note("Bills made in ${monthName(months[at].key)}: ${rupees(sums[at])}")
            for ((b, c) in shown) ShareBar(c.card.name, b.totalPaise!!, sums[at], "${percentOf(b.totalPaise!!, sums[at])}% · ${billState(b, past = b !== c.bill)}") { actions.openCards(CardPlace(c.card.id, b.reminder.id)) }
        }
    }
}

// ---- One card -------------------------------------------------------------------------

private fun days(from: LocalDate, to: LocalDate) = Period.Days(from, to, if (to == FAR) "Since ${shortDate(from)}" else "${shortDate(from)} to ${shortDate(to)}")

/** What came and went on a card in some days: each sum opens its entries, unless it is not exactly those. [signs]: what it does to what you owe. */
@Composable
private fun Sums(c: CardState, flows: Flows, days: Period.Days, known: Known, onSee: (Filter, Period) -> Unit, signs: Boolean = false) {
    val own = c.entries.filter { it.date in days }
    for (l in accountSums(AccountState(c.card, Side.OWE, null, emptyList(), flows, null, null, null))) {
        if (l.filter.kind == Kind.NET || l.paise == 0L) continue
        val some = own.filter { l.filter.accepts(it, null, known) }
        val exact = some.sumOf { it.amountPaise } == l.paise
        Fact(l.label, (if (signs) (if (l.came) "−" else "+") else if (l.came) "+" else "") + rupees(l.paise), color = if (l.came) creditColor() else Color.Unspecified,
            note = if (exact) counted(some.size, "entry", "entries") else null, onClick = if (exact) ({ onSee(l.filter, days) }) else null)
    }
}

/** What was turned into EMI comes off what you owe, and comes back with each bill. */
@Composable
private fun Emi(paise: Long, signs: Boolean = false) {
    if (paise > 0) Fact("Instalments of what is on EMI", (if (signs) "+" else "") + rupees(paise))
    if (paise < 0) Fact("Turned into EMI", (if (signs) "−" else "+") + rupees(-paise), color = creditColor(), note = "less the instalments that came")
}

private fun LazyListScope.spentOn(c: CardState, days: Period.Days, title: String, known: Known, actions: CardActions) {
    val s = stats(c.entries, known, days, LocalDate.now())
    if (s.byCategory.isNotEmpty()) item(key = "spent") {
        Section(title) {
            for (l in s.byCategory) ShareBar(l.label, l.amountPaise, s.spent, "${counted(l.count, "entry", "entries")} · ${percentOf(l.amountPaise, s.spent)}%") {
                actions.see(Filter(categoryId = l.key ?: NONE, kind = Kind.SPENT, accountId = c.card.id), days)
            }
        }
    }
}

@Composable
private fun CardPage(c: CardState, commitments: List<CommitmentState>, known: Known, plans: AlertPlans?, actions: CardActions, onEdit: () -> Unit) {
    val card = c.card
    val b = c.bill
    val now = LocalDate.now()
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "now") {
            Section("You owe") {
                val owed = c.owed
                if (owed == null) Button(onEdit) { Text("Enter what you owe") }
                else Text(owedWords(owed), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                c.knownOn?.let { Note(if (c.knownBill != null) "From the bill of ${shortDate(it)}, and every entry after it." else "From what you entered or its bank said on ${shortDate(it)}, and every entry after it.") }
                LimitBar(c.limit, c.left)
                if (c.emi > 0) Note("Besides that, ${rupees(c.emi)} is still to come into its bills, for what you bought on EMI.")
                if (c.shares.isNotEmpty()) Note("One limit for this card and ${c.shares.joinToString(", ") { it.name }}.")
                val missing = listOfNotNull("the day its bill is made".takeIf { card.billDay == null }, "when it is due".takeIf { card.dueDay == null && card.dueAfter == null }, "its limit".takeIf { c.limit == null })
                if (missing.isNotEmpty()) Note("Add ${if (missing.size == 1) missing[0] else missing.dropLast(1).joinToString(", ") + " and " + missing.last()} under Edit.")
                OutlinedButton(onEdit) { Text("Edit", color = MaterialTheme.colorScheme.primary) }
            }
        }
        item(key = "bill") {
            Section(if (b != null) "This bill" else "No bill yet") {
                if (b != null) {
                    BillLines(b, c, actions)
                    OutlinedButton({ actions.openCards(CardPlace(card.id, b.reminder.id)) }) { Text("See how it adds up", color = MaterialTheme.colorScheme.primary) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (b != null && b.isOpen) Button({ actions.recordPayment(c) }) { Text("Record payment") }
                    else OutlinedButton({ actions.recordPayment(c) }) { Text("Record payment", color = MaterialTheme.colorScheme.primary) }
                    OutlinedButton({ actions.enterBill(c) }) { Text("Enter bill", color = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        item(key = "alerts") { Remind(plans?.let { it.own[card.id] ?: it.all }, own = plans?.own?.containsKey(card.id) == true) { actions.openAlerts(card.id) } }
        val since = c.sinceDay
        if (since != null) item(key = "since") {
            Section(if (b?.made != null) "Since that bill" else "Since ${shortDate(since)}") {
                Sums(c, c.since, days(since, FAR), known, actions::see)
                Emi(c.sinceEmi)
                if (c.sinceEarlier != 0L) Fact("From the last days before that bill", (if (c.sinceEarlier < 0) "+" else "") + rupees(kotlin.math.abs(c.sinceEarlier)), color = if (c.sinceEarlier < 0) creditColor() else Color.Unspecified, note = "it does not have them yet")
                SinceJumps(c, actions)
                if (c.entries.none { it.date >= since }) Note("No entries yet.")
                c.next?.let { next ->
                    val owed = c.owed ?: 0
                    val part = if (b != null && b.isOpen && (b.leftPaise ?: 0) > 0) ", with what is left of this one" else ""
                    Note("The next bill is made on ${shortDate(next.made)}${next.due?.let { " and due on ${shortDate(it)}" } ?: ""}." + if (owed > 0) " So far it is ${rupees(owed)}$part." else "")
                }
            }
        }
        val onEmi = commitments.filter { it.commitment.kind == CommitmentKind.CARD_EMI && it.commitment.methodId == card.id && !it.finished }
        if (onEmi.isNotEmpty()) item(key = "emi") {
            Section("On EMI") { for (s in onEmi) Fact(s.commitment.name, rupees(s.left), note = standing(s)) { actions.openCards(CardPlace(commitment = s.commitment.id)) } }
        }
        val told = c.bills.filter { (it.totalPaise ?: 0) > 0 }
        if (told.isNotEmpty()) item(key = "bills") {
            Section("Every bill") {
                val shown = told.filter { it.made != null }.take(COLUMNS).asReversed()
                if (shown.size > 1) {
                    val top = shown.indices.maxBy { shown[it].totalPaise!! }
                    Columns(shown.mapIndexed { i, x -> ChartColumn(x.made!!.format(DateTimeFormatter.ofPattern("MMM")), x.totalPaise!!, "Bill of ${shortDate(x.made!!)}: ${rupees(x.totalPaise!!)}",
                        labelled = i == shown.lastIndex || i == top && shown.lastIndex - top > 1) { actions.openCards(CardPlace(card.id, x.reminder.id)) } })
                }
                val done = told.filter { !it.isOpen }
                Note("${counted(told.size, "bill")}, ${rupees(told.sumOf { it.totalPaise!! } / told.size)} on average. ${counted(done.count { !it.late }, "was", "were")} paid on time, ${done.count { it.late }} late.")
                for (x in c.bills) Fact(billName(x), x.totalPaise?.let(::rupees) ?: "—", color = if (x.overdue && x === b) MaterialTheme.colorScheme.error else Color.Unspecified, note = billState(x, past = x !== b)) { actions.openCards(CardPlace(card.id, x.reminder.id)) }
            }
        }
        spentOn(c, days(now.minusDays(A_YEAR), FAR), "What you spent on it in a year", known, actions)
        item(key = "account") { OutlinedButton({ actions.seeAccount(card.id!!) }) { Text("What came and went by month", color = MaterialTheme.colorScheme.primary) } }
    }
}

@Composable
private fun BillLines(b: Due, c: CardState, actions: CardActions) {
    val newest = b === c.bill
    val today = LocalDate.now()
    val days = days(b.made?.plusDays(1) ?: b.reminder.dueOn.minusDays(60), if (newest) FAR else c.bills[c.bills.indexOf(b) - 1].made ?: FAR)
    Text(billState(b, past = !newest), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = if (newest && b.overdue) MaterialTheme.colorScheme.error else if (newest && b.interest) warningColor() else Color.Unspecified)
    val total = b.totalPaise
    val least = b.reminder.minPaise
    val left = b.leftPaise
    if (total == null && least == null && b.isOpen) Note("No message told of its amount, and what you owed then is not known. Enter the bill, and the app goes on from there.")
    b.made?.let { Fact("Made on", shortDate(it)) }
    if (total != null) Fact("Bill", rupees(total), note = if (b.estimated) "worked out from your entries" else null)
    if (least != null) Fact("Minimum", rupees(least))
    for (t in b.payments) {
        val told = t.methodId == c.card.id                       // by the card, or by your bank
        Fact("Paid on ${shortDate(t.date)}", rupees(t.amountPaise), color = creditColor(), note = if (told) null else "from your bank account") {
            actions.see(if (told) Filter("credit", accountId = c.card.id, kind = Kind.BILL) else Filter("debit", kind = Kind.BILL), days)
        }
    }
    if (b.isOpen && left != null && total != null && (b.paidPaise > 0 || left < total)) Fact("Left", rupees(left), strong = true, note = if (b.paidPaise > 0) null else "after the money that came back")
    b.due?.let { due -> Fact("Due", shortDate(due) + if (newest && b.isOpen && due > today) " · ${counted(daysBetween(today, due).toInt(), "day")} left" else "") }
}

// ---- One bill ---------------------------------------------------------------------------

/** What it does to what you owe. */
private fun signed(paise: Long) = (if (paise < 0) "−" else "+") + rupees(kotlin.math.abs(paise))

@Composable
private fun BillPage(b: Due, c: CardState, known: Known, actions: CardActions) {
    val k = b.check
    val made = b.made
    val days = if (k != null && made != null) days(k.from, made) else null
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "bill") {
            Section(c.card.name) {
                BillLines(b, c, actions)
                if (b === c.bill && b.isOpen) Button({ actions.recordPayment(c) }) { Text("Record payment") }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ actions.enterBill(c, b) }) { Text(if (b.estimated) "Enter bill" else "Change", color = MaterialTheme.colorScheme.primary) }
                    if (b.reminder.doneAt != null) OutlinedButton({ actions.notPaidYet(b) }) { Text("Not paid yet", color = MaterialTheme.colorScheme.primary) }
                    OutlinedButton({ actions.removeBill(b) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (b.gap != null) item(key = "gap") { GapSection(b, c, known, actions) }
        if (made != null) item(key = "check") {
            Section("How it adds up") {
                if (k == null || days == null) { FirstBillLines(b, c, actions); return@Section }
                val before = k.beforeBill
                Fact(if (before != null) "Bill of ${shortDate(k.beforeDay)}" else "What you owed on ${shortDate(k.beforeDay)}", rupees(k.beforePaise), note = if (k.beforeEstimated) "worked out from your entries" else null,
                    onClick = if (before != null) ({ actions.openCards(CardPlace(c.card.id, before)) }) else null)
                Sums(c, k.sums, days, known, actions::see, signs = true)
                Emi(k.emi, signs = true)
                if (k.bankPaise != 0L) Fact("Paid, but the card did not tell of it", "−${rupees(k.bankPaise)}", color = creditColor(), note = "your bank or you said so")
                if (k.earlier != 0L) Fact("From the last days before", signed(k.earlier), color = if (k.earlier < 0) creditColor() else Color.Unspecified, note = "they were not in the bill before")
                if (k.later != 0L) Fact("Of the last days, not in this bill", signed(-k.later), color = if (k.later > 0) creditColor() else Color.Unspecified, note = "the next one has them")
                Fact("So it should be", rupees(k.expected), strong = true)
                val off = k.difference ?: return@Section
                Fact("The bill", rupees(b.totalPaise ?: 0))
                Fact("Difference", (if (off > 0) "+" else "") + rupees(off), strong = true)
                if (b.gap == null) Note(if (off == 0L) "Every entry is here." else "Every entry is here. The rest is rounding.")
            }
        }
        if (days != null) spentOn(c, days, "What this bill is made of", known, actions)
        b.reminder.sms?.let { sms -> item(key = "sms") { Section("Original SMS") { Text(sms, style = MaterialTheme.typography.bodyMedium) } } }
    }
}
