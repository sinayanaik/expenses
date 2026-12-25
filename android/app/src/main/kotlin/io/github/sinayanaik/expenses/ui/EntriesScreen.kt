package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.Look
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Flows
import io.github.sinayanaik.expenses.core.Kind
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.NONE
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.Refunds
import io.github.sinayanaik.expenses.core.accepts
import io.github.sinayanaik.expenses.core.flows
import io.github.sinayanaik.expenses.core.headline
import io.github.sinayanaik.expenses.core.refundsOf
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.totalOf
import io.github.sinayanaik.expenses.data.Entries
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.data.toMoney
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** One month (or, coming from Stats, one year) at a time, by day. A search looks through everything. The web app's js/ui/list.js. */
@Composable
fun EntriesScreen(entries: Entries?, look: Look, onLook: (Look) -> Unit, onSee: (Filter, Period) -> Unit, onBack: () -> Unit, onOpen: (TransactionRow) -> Unit, onDelete: suspend (TransactionRow) -> Boolean, onCategory: (TransactionRow, Known) -> Unit,
    messages: @Composable () -> Unit, tabs: @Composable () -> Unit) = Scaffold(bottomBar = tabs, snackbarHost = messages) { inner ->
    val scope = rememberCoroutineScope()
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val searching = look.filter.query.isNotBlank()
    Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
        if (look.linked && entries != null) PageTitle(remember(entries, look.filter) { look.filter.title(entries) }, onBack)
        else Text("All entries", Modifier.padding(start = 16.dp, top = 12.dp), style = MaterialTheme.typography.titleLarge)
        if (!searching) PeriodBar(look.period) { onLook(look.copy(period = it)) }
        OutlinedTextField(look.filter.query, { onLook(look.copy(filter = look.filter.copy(query = it))) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Search all months") }, singleLine = true)
        if (entries == null) return@Column
        val without = remember(entries, look) { entries.matching(Look(look.period, Filter(categoryId = NONE, query = look.filter.query))).size }
        Filters(look.filter, entries, without) { onLook(look.copy(filter = it)) }

        val shown = remember(entries, look) { entries.matching(look) }
        val sums = remember(shown) { shown.flows(entries.known) }
        val refunds = remember(entries) { refundsOf(entries.money, entries.known) }      // of every month: a refund can come later than its purchase
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val kind = look.filter.kind
                val moved = sums.moved()
                // A kind that you chose says what it adds up to. All of them: each sum leads to its entries
                if (kind != null) Text(sums.inWords(kind), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    fun see(k: Kind) = onSee(look.filter.copy(kind = k), look.period)
                    SumLink("Spent ${rupees(sums.spent)}") { see(Kind.SPENT) }
                    SumLink("Received ${rupees(sums.received)}") { see(Kind.RECEIVED) }
                    if (moved.isNotEmpty()) SumLink("Not counted: card bills and transfers, ${moved.joinToString(", ")}") { see(Kind.OWN) }
                }
                Note(when {
                    shown.isNotEmpty() -> counted(shown.size, "entry", "entries")
                    searching -> "Nothing found."
                    look.filter.isOn -> "Nothing matches these filters."
                    look.period is Period.Year -> "No entries in this year."
                    look.period is Period.Days -> "No entries in this time."
                    else -> "No entries in this month."
                })
                if (kind != null) Note(kind.note)
                if (shown.isNotEmpty()) Note("Swipe right to change the category, left to delete.")
            }
            for ((day, rows) in shown.groupBy { it.occurredOn }) {
                item(key = day) { Day(LocalDate.parse(day), rows, entries.known, look.filter.kind) }
                items(rows, key = { it.id }) {
                    val now by rememberUpdatedState(it)
                    SwipeRow(Swipe("Category", CHANGE_COLOR) { onCategory(now, entries.known); false }, Swipe("Delete", DELETE_COLOR) { onDelete(now) }, Modifier.animateItem()) { modifier ->
                        Entry(it, entries.known, refunds.note(it), modifier, onDelete = { deleting = it.id }) { onOpen(it) }
                    }
                }
            }
        }
        entries.rows.firstOrNull { it.id == deleting }?.let {
            Confirm("Delete ${headline(it.amountPaise, it.direction, it.merchant)}?", "Delete", onYes = { deleting = null; scope.launch { onDelete(it) } }, onNo = { deleting = null })
        }
    }
}

internal fun Entries.matching(look: Look): List<TransactionRow> = rows.zip(money).filter { (row, money) ->
    (look.filter.query.isNotBlank() || money.date in look.period) && look.filter.accepts(money, row.notes, known)
}.map { it.first }

private fun List<TransactionRow>.flows(known: Known) = flows(map { it.toMoney() }, known)
/** "₹500.00 out", "₹500.00 in": between your own accounts. */
private fun Flows.moved() = listOfNotNull((billOut + movedOut).takeIf { it > 0 }?.let { "${rupees(it)} out" }, (billIn + movedIn).takeIf { it > 0 }?.let { "${rupees(it)} in" })
private fun Flows.inWords(kind: Kind) = totalOf(kind, this)?.let(::rupees) ?: moved().joinToString(" · ").ifEmpty { rupees(0) }

/** "Spent · Groceries": which total this is. */
private fun Filter.title(entries: Entries): String {
    val known = entries.known
    return listOfNotNull(kind?.label, categoryId?.let { known.category(it)?.name ?: "No category" }, merchantKey?.let { merchantName(it, entries) }, tag?.let { "#$it" },
        methodId?.let { known.methodName(it) ?: "No payment method" }, accountId?.let { known.methodName(it) }).joinToString(" · ").ifEmpty { "Entries" }
}
private fun merchantName(key: String, entries: Entries) = if (key == NONE) "No merchant" else entries.money.firstOrNull { it.merchantKey == key }?.merchant ?: key

/** A sum that opens its entries. */
@Composable
private fun SumLink(text: String, onClick: () -> Unit) = Row(Modifier.clickable(onClickLabel = SEE_ENTRIES, onClick = onClick).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
    Arrow()
}

/** "Fully refunded", "₹500.00 refunded", or for a refund the purchase it belongs to. */
private fun Refunds.note(t: TransactionRow): String? {
    purchase[t.id]?.let { return "For ${rupees(it.amountPaise)} on ${shortDate(it.date)}" }
    val came = back[t.id] ?: return null
    return if (came >= t.amountPaise) "Fully refunded" else "${rupees(came)} refunded"
}

@Composable
private fun Filters(f: Filter, entries: Entries, without: Int, onChange: (Filter) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    val known = entries.known
    if (f.isOn) TextButton({ onChange(Filter(query = f.query)) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Clear") }
    f.accountId?.let { InputChip(true, { onChange(f.copy(accountId = null)) }, { Text("${known.methodName(it) ?: "Account"}  ×") }) }
    f.kind?.let { InputChip(true, { onChange(f.copy(kind = null)) }, { Text("${it.label}  ×") }) }
    if (without > 0 || f.categoryId == NONE) FilterChip(f.categoryId == NONE, { onChange(f.copy(categoryId = if (f.categoryId == NONE) null else NONE)) }, { Text("No category ($without)") })
    // These come from a tap on the Stats screen
    f.merchantKey?.let { key -> InputChip(true, { onChange(f.copy(merchantKey = null)) }, { Text("${remember(entries, key) { merchantName(key, entries) }}  ×") }) }
    f.tag?.let { InputChip(true, { onChange(f.copy(tag = null)) }, { Text("#$it  ×") }) }
    for ((direction, label) in listOf("debit" to "Debit", "credit" to "Credit"))
        FilterChip(f.direction == direction, { onChange(f.copy(direction = if (f.direction == direction) null else direction)) }, { Text(label) })
    if (f.kind == null) Choice("Kind", null, listOf(null to "All kinds") + Kind.entries.map { it.name to it.label }) { onChange(f.copy(kind = it?.let(Kind::valueOf))) }
    Choice("Category", known.category(f.categoryId)?.name,
        listOf(null to "All categories", NONE to "No category") + known.categories.sortedBy { it.name.lowercase() }.map { it.id to it.name }) { onChange(f.copy(categoryId = it)) }
    Choice("Payment method", known.methodName(f.methodId) ?: if (f.methodId == NONE) "No payment method" else null,
        listOf(null to "All payment methods", NONE to "No payment method") + known.methods.map { it.id to it.name }) { onChange(f.copy(methodId = it)) }
    FilterChip(f.withoutTransfers, { onChange(f.copy(withoutTransfers = !f.withoutTransfers)) }, { Text("Without transfers") })
}

/** A chip that opens a list. */
@Composable
private fun Choice(label: String, chosen: String?, options: List<Pair<String?, String>>, onChoose: (String?) -> Unit) = Box {
    var open by rememberSaveable { mutableStateOf(false) }
    FilterChip(chosen != null, { open = true }, { Text(chosen ?: label) }, trailingIcon = { Icon(painterResource(R.drawable.ic_more), contentDescription = null) })
    DropdownMenu(open, { open = false }) {
        for ((id, name) in options) DropdownMenuItem({ Text(name, fontWeight = if (name == chosen) FontWeight.Bold else null) }, { open = false; onChoose(id) })
    }
}

@Composable
private fun Day(date: LocalDate, rows: List<TransactionRow>, known: Known, kind: Kind?) = Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
    Text("${date.format(DateTimeFormatter.ofPattern("EEE"))}, ${shortDate(date)}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
    val sums = rows.flows(known)
    if (kind != null || sums.spent > 0) Text(sums.inWords(kind ?: Kind.SPENT), style = MaterialTheme.typography.labelLarge)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Entry(t: TransactionRow, known: Known, refund: String?, modifier: Modifier, onDelete: () -> Unit, onClick: () -> Unit) =
    Card(modifier.fillMaxWidth().clip(CardDefaults.shape).combinedClickable(onLongClickLabel = "Delete", onLongClick = onDelete, onClick = onClick)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(t.merchant ?: known.category(t.categoryId)?.name ?: "Entry", style = MaterialTheme.typography.bodyLarge)
                Note((listOf(details(t, known)) + t.tags.map { "#$it" }).joinToString(" · "))
                if (refund != null) Text(refund, style = MaterialTheme.typography.bodySmall, color = creditColor())
            }
            Text((if (t.direction == "credit") "+" else "") + rupees(t.amountPaise), style = MaterialTheme.typography.bodyLarge,
                color = if (t.direction == "credit") creditColor() else MaterialTheme.colorScheme.onSurface)
        }
    }
