package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.collapseSpaces
import io.github.sinayanaik.expenses.core.rankCategories
import io.github.sinayanaik.expenses.core.Side
import io.github.sinayanaik.expenses.core.canBePaidFrom
import io.github.sinayanaik.expenses.core.canPayFrom
import io.github.sinayanaik.expenses.core.parseBalance
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.plainAmount
import io.github.sinayanaik.expenses.core.sideOf

val METHOD_TYPES = listOf("credit_card" to "Credit card", "debit_card" to "Debit card", "bank_account" to "Bank account",
    "upi" to "UPI", "wallet" to "Wallet", "cash" to "Cash")

@Composable
fun ColumnScope.CategoryPage(known: Known, current: String?, onPick: (String?) -> Unit, onAdd: (String) -> Unit, onBack: () -> Unit, about: String? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    val use = known.history.categoryUse
    val (groups, exact) = rankCategories(known.categories, use, query)
    val matches = groups.flatMap { it.items }
    SearchPage("Category", query, { query = it }, onBack, onGo = {
        when {
            query.isBlank() -> Unit
            exact != null -> onPick(exact.id)
            matches.size == 1 -> onPick(matches.single().id)
            else -> onAdd(query)
        }
    }, about) {
        if (query.isBlank() && current != null) item { Option("No category") { onPick(null) } }
        for (group in groups) {
            if (group.label.isNotEmpty()) item { GroupLabel(group.label) }
            items(group.items, key = { it.id }) { c -> Option(c.name, selected = c.id == current, count = use[c.id]) { onPick(c.id) } }
        }
        if (query.isNotBlank() && exact == null) item { AddOption(query, onAdd) }
    }
}

@Composable
fun ColumnScope.MethodPage(known: Known, current: String?, onPick: (String?) -> Unit, onAdd: (String) -> Unit, onEdit: (Method?) -> Unit, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.collapseSpaces()
    val matches = known.methods.filter { it.name.contains(q, ignoreCase = true) }
    val exact = matches.firstOrNull { it.name.equals(q, ignoreCase = true) }
    SearchPage("Payment method", query, { query = it }, onBack, onGo = {
        when {
            q.isEmpty() -> Unit
            exact != null -> onPick(exact.id)
            matches.size == 1 -> onPick(matches.single().id)
            else -> onAdd(q)
        }
    }) {
        if (q.isEmpty() && current != null) item { Option("No payment method") { onPick(null) } }
        items(matches, key = { it.id!! }) { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Option(m.name, Modifier.weight(1f), selected = m.id == current) { onPick(m.id) }
                TextButton({ onEdit(m) }) { Text("Edit") }
            }
        }
        if (q.isEmpty()) item { Option("+ New card or account", accent = true) { onEdit(null) } }
        else if (exact == null) item { AddOption(query, onAdd) }
    }
}

@Composable
private fun ColumnScope.SearchPage(title: String, query: String, onQuery: (String) -> Unit, onBack: () -> Unit, onGo: () -> Unit, about: String? = null, list: LazyListScope.() -> Unit) {
    PageTitle(title, onBack)
    if (about != null) Text(about, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
    OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().padding(horizontal = 20.dp), placeholder = { Text("Search or add") }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { onGo() }))
    LazyColumn(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp), content = list)
}

@Composable
private fun GroupLabel(text: String) =
    Text(text, Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Option(text: String, modifier: Modifier = Modifier, selected: Boolean = false, count: Int? = null, accent: Boolean = false, onClick: () -> Unit) =
    Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            color = if (selected || accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        if (count != null) Note("$count×")
        if (selected) Text("  ✓", color = MaterialTheme.colorScheme.primary)
    }

@Composable
private fun AddOption(query: String, onAdd: (String) -> Unit) = Option("+ Add “${query.collapseSpaces()}”", accent = true) { onAdd(query) }

internal fun typed(paise: Long?) = paise?.let(::plainAmount)?.removeSuffix(".00").orEmpty()

/** Adds ([method] is null) or changes a payment method. [balance] is what it has now, or for a credit card what you owe. */
@Composable
fun ColumnScope.MethodForm(method: Method?, known: Known, balance: Long?, onSave: (Method) -> Unit, onBack: () -> Unit, onDelete: (() -> Unit)? = null, newType: String = "credit_card") {
    var name by rememberSaveable { mutableStateOf(method?.name.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(method?.type ?: newType) }
    var bank by rememberSaveable { mutableStateOf(method?.bank.orEmpty()) }
    var last4 by rememberSaveable { mutableStateOf(method?.last4.orEmpty()) }
    var keywords by rememberSaveable { mutableStateOf(method?.keywords.orEmpty().joinToString(", ")) }
    var isDefault by rememberSaveable { mutableStateOf(method?.isDefault ?: false) }
    var archived by rememberSaveable { mutableStateOf(method?.archived ?: false) }
    val balanceWas = rememberSaveable { typed(balance) }
    var has by rememberSaveable { mutableStateOf(balanceWas) }
    var limit by rememberSaveable { mutableStateOf(typed(method?.limitPaise)) }
    var billDay by rememberSaveable { mutableStateOf(method?.billDay?.toString().orEmpty()) }
    var paysFrom by rememberSaveable { mutableStateOf(method?.paysFrom) }
    val side = sideOf(type)
    val wrongBalance = side != null && has.isNotBlank() && parseBalance(has) == null
    val wrongLimit = side == Side.OWE && limit.isNotBlank() && parsePaise(limit) == null
    val wrongDay = side == Side.OWE && billDay.isNotEmpty() && billDay.toInt() !in 1..31

    fun entered(): Method {
        // Untouched, it goes on from what you entered before. Changed, it is what the account has from now on.
        val kept = has == balanceWas && side == method?.let(::sideOf)
        return Method(method?.id, name, type, bank, last4, keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }, isDefault, archived,
            balancePaise = if (side == null || has.isBlank()) null else if (kept) method?.balancePaise else parseBalance(has),
            balanceAt = if (kept) method?.balanceAt else null,
            limitPaise = if (side == Side.OWE) parsePaise(limit) else null,
            billDay = if (side == Side.OWE) billDay.toIntOrNull() else null,
            paysFrom = if (canPayFrom(type)) paysFrom else null)
    }

    PageTitle(if (method == null) "New payment method" else "Edit payment method", onBack)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        @Composable
        fun TextInput(value: String, label: String, hint: String, onChange: (String) -> Unit) =
            OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text(hint) }, singleLine = true)
        TextInput(name, "Name", "SBI Credit Card") { name = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in METHOD_TYPES) FilterChip(type == value, { type = value }, { Text(label) })
        }
        TextInput(bank, "Bank", "SBI, HDFC, ICICI, Axis…") { bank = it }
        OutlinedTextField(last4, { text -> last4 = text.filter { it in '0'..'9' }.take(4) }, Modifier.fillMaxWidth(), label = { Text("Last 4 digits") }, singleLine = true,
            isError = last4.length in 1..3, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        @Composable
        fun Rupees(value: String, label: String, wrong: Boolean, note: String?, onChange: (String) -> Unit) =
            OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, prefix = { Text("₹") }, singleLine = true, isError = wrong,
                supportingText = note?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        if (side != null) Rupees(has, if (side == Side.OWE) "What you owe on it now" else "What is in it now", wrongBalance, "Enter it once. The app then keeps count with every entry, and you can correct it here at any time.") { has = it }
        if (side == Side.OWE) {
            Rupees(limit, "Credit limit", wrongLimit, null) { limit = it }
            OutlinedTextField(billDay, { text -> billDay = text.filter { it in '0'..'9' }.take(2) }, Modifier.fillMaxWidth(), label = { Text("Day the bill is made") }, placeholder = { Text("1 to 31") }, singleLine = true,
                isError = wrongDay, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        val accounts = known.allMethods.filter { it.id != method?.id && !it.archived && canBePaidFrom(it) }
        if (canPayFrom(type) && accounts.isNotEmpty()) {
            Text("Takes money from", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in accounts) FilterChip(paysFrom == a.id, { paysFrom = if (paysFrom == a.id) null else a.id }, { Text(a.name) })
            }
            Note("What you pay with it then comes off that account.")
        }
        TextInput(keywords, "Other words in its SMS, with commas", "sbicard") { keywords = it }
        Toggle("Use for manual entries", isDefault) { isDefault = it }
        Toggle("Archived (hidden from this list)", archived) { archived = it }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) TextButton(onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.weight(1f))
        Button({ onSave(entered()) }, enabled = name.isNotBlank() && last4.length !in 1..3 && !wrongBalance && !wrongLimit && !wrongDay) { Text("Save") }
    }
}
