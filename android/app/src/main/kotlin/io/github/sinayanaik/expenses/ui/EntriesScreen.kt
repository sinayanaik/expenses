package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.data.Entries
import io.github.sinayanaik.expenses.data.TransactionRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** One month at a time, by day. A search looks through all months. The web app's js/ui/list.js. */
@Composable
fun EntriesScreen(entries: Entries?, onOpen: (TransactionRow) -> Unit, onBack: () -> Unit) = Scaffold { inner ->
    var month by rememberSaveable { mutableStateOf(YearMonth.now()) }
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
        PageTitle("All entries", onBack)
        if (query.isBlank()) Months(month) { month = it }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Search all months") }, singleLine = true)
        if (entries == null) return@Column

        val shown = remember(entries, month, query) { if (query.isBlank()) entries.rows.filter { it.occurredOn.startsWith("$month-") } else entries.matching(query) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Spent ${rupees(shown.sum("debit"))} · Received ${rupees(shown.sum("credit"))}", style = MaterialTheme.typography.titleSmall)
                Note(when {
                    shown.isNotEmpty() -> counted(shown.size, "entry", "entries")
                    query.isNotBlank() -> "Nothing found."
                    else -> "No entries in this month."
                })
            }
            for ((day, rows) in shown.groupBy { it.occurredOn }) {
                item(key = day) { Day(LocalDate.parse(day), rows) }
                items(rows, key = { it.id }) { Entry(it, entries.known) { onOpen(it) } }
            }
        }
    }
}

internal fun Entries.matching(query: String): List<TransactionRow> = query.trim().let { q ->
    rows.filter { t ->
        (listOf(t.merchant, t.notes, known.category(t.categoryId)?.name, known.methodName(t.paymentMethodId)) + t.tags).any { it?.contains(q, ignoreCase = true) == true }
    }
}

private fun List<TransactionRow>.sum(direction: String) = filter { it.direction == direction }.sumOf { it.amountPaise }

@Composable
private fun Months(month: YearMonth, onChange: (YearMonth) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton({ onChange(month.minusMonths(1)) }) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Previous month") }
    Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    IconButton({ onChange(month.plusMonths(1)) }) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Next month", Modifier.rotate(180f)) }
}

@Composable
private fun Day(date: LocalDate, rows: List<TransactionRow>) = Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
    Text("${date.format(DateTimeFormatter.ofPattern("EEE"))}, ${shortDate(date)}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
    val spent = rows.sum("debit")
    if (spent > 0) Text(rupees(spent), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Entry(t: TransactionRow, known: Known, onClick: () -> Unit) = Card(onClick, Modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(t.merchant ?: known.category(t.categoryId)?.name ?: "Entry", style = MaterialTheme.typography.bodyLarge)
            Note(details(t, known))
        }
        Text((if (t.direction == "credit") "+" else "") + rupees(t.amountPaise), style = MaterialTheme.typography.bodyLarge)
    }
}
