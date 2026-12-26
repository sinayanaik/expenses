package io.github.sinayanaik.expenses.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sinayanaik.expenses.SettingsViewModel
import io.github.sinayanaik.expenses.core.EVERYTHING
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.plainAmount
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.data.CategoryRow
import io.github.sinayanaik.expenses.data.toCore

private val KINDS = listOf("expense" to "Expense", "income" to "Income", "transfer" to "Transfer")
private const val ADD = "new"                                    // in place of an id

@Composable
private fun Line(title: String, about: String?, onClick: () -> Unit, end: @Composable () -> Unit = {}) = Card(onClick, Modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (about != null) Note(about)
        }
        end()
    }
}

@Composable
private fun Add(label: String, onClick: () -> Unit) = OutlinedButton(onClick) { Text("+ $label", color = MaterialTheme.colorScheme.primary) }

/** One thing to change, on a page of its own. [onSave] is null while something is missing. */
@Composable
private fun Form(title: String, onBack: () -> Unit, onSave: (() -> Unit)?, remove: Pair<String, () -> Unit>?, fields: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold { inner ->
        Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
            PageTitle(title, onBack)
            Column(Modifier.weight(1f, fill = false).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = fields)
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                remove?.let { (label, onRemove) -> TextButton(onRemove) { Text(label, color = MaterialTheme.colorScheme.error) } }
                Spacer(Modifier.weight(1f))
                Button({ onSave?.invoke() }, enabled = onSave != null) { Text("Save") }
            }
        }
    }
}

@Composable
fun MethodsScreen(model: SettingsViewModel, onBack: () -> Unit) {
    val lists by model.lists.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val at = rememberLazyListState()
    val methods = lists?.methods.orEmpty()
    val row = methods.firstOrNull { it.id == editing }
    if (editing == null || (row == null && editing != ADD)) ListPage("Payment methods", onBack, at) {
        items(methods, key = { it.id }) { m ->
            Line(m.name, listOfNotNull(typeLabel(m.toCore()), m.bank, m.last4?.let { "••$it" }, "default".takeIf { m.isDefault }, "archived".takeIf { m.archived }).joinToString(" · "), { editing = m.id })
        }
        item { Add("Add payment method") { editing = ADD } }
    } else {
        BackHandler { editing = null }
        Scaffold { inner ->
            Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
                MethodForm(row?.toCore(), lists?.known ?: Known(), lists?.balances?.get(editing),
                    onSave = { model.saveMethod(it); editing = null }, onBack = { editing = null }, onDelete = if (row == null) null else ({ deleting = true }))
            }
        }
        if (deleting) Confirm("Delete ${row?.name}? Its entries stay, without a payment method. To only hide it from the lists, archive it.", "Delete",
            onYes = { deleting = false; editing = null; row?.let { model.deleteMethod(it.id) } }, onNo = { deleting = false })
    }
}

@Composable
fun CategoriesScreen(model: SettingsViewModel, onShorter: () -> Unit, onBack: () -> Unit, messages: @Composable () -> Unit = {}) {
    val lists by model.lists.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val at = rememberLazyListState()
    val all = lists?.categories.orEmpty()
    val row = all.firstOrNull { it.id == editing }
    if (row != null || editing == ADD) CategoryForm(model, row, all) { editing = null }
    else ListPage("Categories", onBack, at, messages) {
        item { ShorterList(lists?.known?.categories.orEmpty(), onShorter) }
        item { Note("Entries in a Transfer category are money moved between your own accounts. Stats and budgets leave them out.") }
        for ((kind, label) in KINDS) {
            val some = all.filter { it.kind == kind }
            if (some.isNotEmpty()) item(key = kind) { ListTitle(label) }
            items(some, key = { it.id }) { c -> Line(c.name, lists?.known?.history?.categoryUse?.get(c.id)?.let { counted(it, "entry", "entries") }, { editing = c.id }) }
        }
        item { Add("Add category") { editing = ADD } }
    }
}

@Composable
private fun CategoryForm(model: SettingsViewModel, row: CategoryRow?, all: List<CategoryRow>, onDone: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(row?.name.orEmpty()) }
    var kind by rememberSaveable { mutableStateOf(row?.kind ?: "expense") }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val taken = all.any { it.id != row?.id && it.name.equals(name.trim(), ignoreCase = true) }
    Form(if (row == null) "New category" else "Edit category", onDone, onSave = { model.saveCategory(row?.id, name, kind); onDone() }.takeIf { name.isNotBlank() && !taken },
        remove = if (row == null) null else "Delete" to { deleting = true }) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, isError = taken,
            supportingText = if (taken) ({ Text("There is one with this name") }) else null, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((value, label) in KINDS) FilterChip(kind == value, { kind = value }, { Text(label) }) }
    }
    if (deleting && row != null) {
        val used by produceState<Int?>(null, row.id) { value = model.entriesInCategory(row.id) }
        used?.let { n ->
            Confirm("Delete ${row.name}?" + if (n > 0) " ${counted(n, "entry", "entries")} will have no category." else "", "Delete",
                onYes = { model.deleteCategory(row.id); onDone() }, onNo = { deleting = false })
        }
    }
}

@Composable
fun RulesScreen(model: SettingsViewModel, onBack: () -> Unit) {
    val lists by model.lists.collectAsStateWithLifecycle()
    var changing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val at = rememberLazyListState()
    val l = lists
    val rule = l?.rules?.firstOrNull { it.id == changing }
    if (l != null && rule != null) {
        BackHandler { changing = null }
        Scaffold { inner ->
            Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
                CategoryPage(l.known, rule.categoryId, onPick = { id -> if (id == null) model.deleteRule(rule.id) else model.changeRule(rule.id, id); changing = null },
                    onAdd = { model.changeRule(rule.id, it, "expense"); changing = null }, onBack = { changing = null })
            }
        }
    } else ListPage("Learned rules", onBack, at) {
        item { Note(if (l?.rules?.isEmpty() == true) "None yet. When you save an entry, the app remembers the category for that merchant." else "Payments to these merchants get this category. Tap one to change it for the next payments. Delete one to go back to the built-in guess.") }
        items(l?.rules.orEmpty(), key = { it.id }) { r ->
            Line(ruleName(r.merchantKey), "${l?.known?.category(r.categoryId)?.name ?: "Deleted category"} · used ${r.hits}×", { changing = r.id }) {
                TextButton({ deleting = r.id }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    l?.rules?.firstOrNull { it.id == deleting }?.let {
        Confirm("Delete the rule for “${ruleName(it.merchantKey)}”?", "Delete", onYes = { deleting = null; model.deleteRule(it.id) }, onNo = { deleting = null })
    }
}

/** Rules for money in have a + in front: see ruleKey(). */
private fun ruleName(key: String) = if (key.startsWith("+")) "from ${key.drop(1)}" else key

@Composable
fun BudgetsScreen(model: SettingsViewModel, onBack: () -> Unit) {
    val lists by model.lists.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val at = rememberLazyListState()
    val l = lists
    fun name(key: String) = if (key == EVERYTHING) "Everything" else l?.known?.category(key)?.name.orEmpty()
    val key = editing
    if (key != null && l != null) BudgetForm(name(key), l.budgets[key], onSave = { model.setBudget(key, it); editing = null }, onBack = { editing = null })
    else ListPage("Budgets", onBack, at) {
        item { Note("How much you want to spend in a month. The app tells you when a payment brings you to 80%. Budgets stay on this phone, and are in its backup.") }
        items(if (l == null) emptyList() else listOf(EVERYTHING) + l.known.categories.filter { it.kind == "expense" }.map { it.id }, key = { it }) { k ->
            Line(name(k), null, { editing = k }) { Text(l?.budgets?.get(k)?.let(::rupees) ?: "Set", color = if (l?.budgets?.get(k) == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        }
    }
}

@Composable
private fun BudgetForm(name: String, now: Long?, onSave: (Long?) -> Unit, onBack: () -> Unit) {
    var amount by rememberSaveable { mutableStateOf(now?.let(::plainAmount)?.removeSuffix(".00").orEmpty()) }
    val paise = parsePaise(amount)?.takeIf { it > 0 }
    Form("$name in a month", onBack, onSave = { onSave(paise) }.takeIf { paise != null }, remove = if (now == null) null else "Remove" to { onSave(null) }) {
        OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth(), label = { Text("Budget") }, prefix = { Text("₹") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
}
