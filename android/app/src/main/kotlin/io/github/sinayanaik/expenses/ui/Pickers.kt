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
import io.github.sinayanaik.expenses.core.Commitment
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Side
import io.github.sinayanaik.expenses.core.canBePaidFrom
import io.github.sinayanaik.expenses.core.canPayFrom
import io.github.sinayanaik.expenses.core.collapseSpaces
import io.github.sinayanaik.expenses.core.limitOf
import io.github.sinayanaik.expenses.core.parseBalance
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.plainAmount
import io.github.sinayanaik.expenses.core.rankCategories
import io.github.sinayanaik.expenses.core.sideOf

/** To the rest of the app it is a credit card, with [Method.payLater] set. */
private const val PAY_LATER = "pay_later"
private const val PAY_LATER_LABEL = "Pay later app"
private val METHOD_TYPES = listOf("credit_card" to "Credit card", PAY_LATER to PAY_LATER_LABEL, "debit_card" to "Debit card", "bank_account" to "Bank account",
    "upi" to "UPI", "wallet" to "Wallet", "cash" to "Cash")
fun typeLabel(m: Method): String? = if (m.payLater) PAY_LATER_LABEL else METHOD_TYPES.firstOrNull { it.first == m.type }?.second

/** [only]: those of one kind. */
@Composable
fun ColumnScope.CategoryPage(known: Known, current: String?, onPick: (String?) -> Unit, onAdd: (String) -> Unit, onBack: () -> Unit, about: String? = null, only: String? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    val use = known.history.categoryUse
    val (groups, exact) = rankCategories(if (only == null) known.categories else known.categories.filter { it.kind == only }, use, query)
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

/** What a payment is for: rent, a loan, money borrowed or lent. */
@Composable
fun ColumnScope.PartOfPage(some: List<Commitment>, current: String?, onPick: (Commitment?) -> Unit, onBack: () -> Unit) {
    PageTitle("Part of", onBack)
    LazyColumn(Modifier.weight(1f, fill = false)) {
        item { Option("Nothing", selected = current == null) { onPick(null) } }
        for ((kind, of) in some.groupBy { it.kind }.toSortedMap()) {
            item { GroupLabel(kind.group) }
            items(of, key = { it.id }) { c -> Option(c.name, selected = c.id == current) { onPick(c) } }
        }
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

private const val DUE_DAY = "day"
private const val DUE_AFTER = "after"

internal fun typed(paise: Long?) = paise?.let(::plainAmount)?.removeSuffix(".00").orEmpty()

/** Adds ([method] is null) or changes a payment method. [balance] is what it has now, or for a credit card what you owe. */
@Composable
fun ColumnScope.MethodForm(method: Method?, known: Known, balance: Long?, onSave: (Method) -> Unit, onBack: () -> Unit, onDelete: (() -> Unit)? = null, newType: String = "credit_card") {
    var name by rememberSaveable { mutableStateOf(method?.name.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf(if (method?.payLater == true) PAY_LATER else method?.type ?: newType) }
    val later = chosen == PAY_LATER                               // like a credit card, but without a bank or a number
    val type = if (later) "credit_card" else chosen
    var bank by rememberSaveable { mutableStateOf(method?.bank.orEmpty()) }
    var last4 by rememberSaveable { mutableStateOf(method?.last4.orEmpty()) }
    var keywords by rememberSaveable { mutableStateOf(method?.keywords.orEmpty().joinToString(", ")) }
    var isDefault by rememberSaveable { mutableStateOf(method?.isDefault ?: false) }
    var archived by rememberSaveable { mutableStateOf(method?.archived ?: false) }
    val balanceWas = rememberSaveable { typed(balance) }
    var has by rememberSaveable { mutableStateOf(balanceWas) }
    var limit by rememberSaveable { mutableStateOf(typed(method?.limitPaise)) }
    var billDay by rememberSaveable { mutableStateOf(method?.billDay?.toString().orEmpty()) }
    var limitFrom by rememberSaveable { mutableStateOf(method?.limitFrom) }
    var due by rememberSaveable { mutableStateOf(if (method?.dueAfter != null) DUE_AFTER else if (method?.dueDay != null) DUE_DAY else null) }
    var dueDay by rememberSaveable { mutableStateOf(method?.dueDay?.toString().orEmpty()) }
    var dueAfter by rememberSaveable { mutableStateOf(method?.dueAfter?.toString().orEmpty()) }
    var paysFrom by rememberSaveable { mutableStateOf(method?.paysFrom) }
    val side = sideOf(type)
    val wrongBalance = side != null && has.isNotBlank() && parseBalance(has) == null
    val card = side == Side.OWE
    val sharing = known.allMethods.filter { it.id != method?.id && it.type == "credit_card" && !it.archived && (method?.id == null || limitOf(it, known.allMethods).id != method.id) }
    val sharesLimit = card && sharing.any { it.id == limitFrom }
    val wrongLimit = card && !sharesLimit && limit.isNotBlank() && parsePaise(limit) == null
    val wrongDay = card && billDay.isNotEmpty() && billDay.toInt() !in 1..31
    val wrongDue = card && (due == DUE_DAY && dueDay.toIntOrNull() !in 1..31 || due == DUE_AFTER && dueAfter.toIntOrNull() !in 1..60)

    fun entered(): Method {
        // Untouched, it goes on from what you entered before. Changed, it is what the account has from now on.
        val kept = has == balanceWas && side == method?.let(::sideOf)
        return Method(method?.id, name, type, bank, last4, keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }, isDefault, archived,
            balancePaise = if (side == null || has.isBlank()) null else if (kept) method?.balancePaise else parseBalance(has),
            balanceAt = if (kept) method?.balanceAt else null,
            limitPaise = if (card && !sharesLimit) parsePaise(limit) else null,
            billDay = if (card) billDay.toIntOrNull() else null,
            dueDay = if (card && due == DUE_DAY) dueDay.toIntOrNull() else null,
            dueAfter = if (card && due == DUE_AFTER) dueAfter.toIntOrNull() else null,
            limitFrom = if (sharesLimit) limitFrom else null,
            paysFrom = if (canPayFrom(type)) paysFrom else null,
            payLater = later)
    }

    PageTitle(if (method?.id == null) "New payment method" else "Edit payment method", onBack)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        @Composable
        fun TextInput(value: String, label: String, hint: String, onChange: (String) -> Unit) =
            OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text(hint) }, singleLine = true)
        TextInput(name, "Name", if (later) "LazyPay" else "SBI Credit Card") { name = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in METHOD_TYPES) FilterChip(chosen == value, { chosen = value }, { Text(label) })
        }
        if (!later) {
            TextInput(bank, "Bank", "SBI, HDFC, ICICI, Axis…") { bank = it }
            OutlinedTextField(last4, { text -> last4 = text.filter { it in '0'..'9' }.take(4) }, Modifier.fillMaxWidth(), label = { Text("Last 4 digits") }, singleLine = true,
                isError = last4.length in 1..3, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        @Composable
        fun Rupees(value: String, label: String, wrong: Boolean, note: String?, onChange: (String) -> Unit) =
            OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, prefix = { Text("₹") }, singleLine = true, isError = wrong,
                supportingText = note?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        if (side != null) Rupees(has, if (side == Side.OWE) "What you owe on it now" else "What is in it now", wrongBalance, "Enter it once. The app then keeps count with every entry, and you can correct it here at any time.") { has = it }
        if (card) {
            if (sharing.isNotEmpty()) {
                Text("Its limit", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!sharesLimit, { limitFrom = null }, { Text("Its own") })
                    for (other in sharing) FilterChip(limitFrom == other.id, { limitFrom = other.id }, { Text("Shared with ${other.name}") })
                }
                Note("Some banks give one limit for all your cards.")
            }
            if (!sharesLimit) Rupees(limit, "Credit limit", wrongLimit, null) { limit = it }
            @Composable
            fun Number(value: String, label: String, hint: String, wrong: Boolean, note: String?, onChange: (String) -> Unit) =
                OutlinedTextField(value, { text -> onChange(text.filter { it in '0'..'9' }.take(2)) }, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text(hint) }, singleLine = true,
                    isError = wrong, supportingText = note?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Number(billDay, "Day the bill is made", "1 to 31", wrongDay, "It is on every bill. In a shorter month it is the last day.") { billDay = it }
            Text("The bill is due", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in listOf(null to "Not set", DUE_DAY to "On the same day each month", DUE_AFTER to "So many days after it is made")) FilterChip(due == value, { due = value }, { Text(label) })
            }
            if (due == DUE_DAY) Number(dueDay, "Day it is due", "1 to 31", dueDay.isNotEmpty() && wrongDue, null) { dueDay = it }
            if (due == DUE_AFTER) Number(dueAfter, "Days after it is made", "18", dueAfter.isNotEmpty() && wrongDue, null) { dueAfter = it }
        }
        val accounts = known.allMethods.filter { it.id != method?.id && !it.archived && canBePaidFrom(it) }
        if (canPayFrom(type) && accounts.isNotEmpty()) {
            Text("Takes money from", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in accounts) FilterChip(paysFrom == a.id, { paysFrom = if (paysFrom == a.id) null else a.id }, { Text(a.name) })
            }
            Note("What you pay with it then comes off that account.")
        }
        TextInput(keywords, if (later) "How its SMS calls it, with commas" else "Other words in its SMS, with commas", if (later) "Its name, when you leave this empty" else "sbicard") { keywords = it }
        Toggle("Use for manual entries", isDefault) { isDefault = it }
        Toggle("Archived (hidden from this list)", archived) { archived = it }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) TextButton(onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.weight(1f))
        Button({ onSave(entered()) }, enabled = name.isNotBlank() && (later || last4.length !in 1..3) && !wrongBalance && !wrongLimit && !wrongDay && !wrongDue) { Text("Save") }
    }
}
