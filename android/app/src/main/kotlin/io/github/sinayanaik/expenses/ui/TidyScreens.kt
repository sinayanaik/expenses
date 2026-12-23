package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.MainViewModel
import io.github.sinayanaik.expenses.core.Category
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.SHORT_LIST
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.shorterList
import io.github.sinayanaik.expenses.data.Improvement
import java.time.LocalDate

// The shorter list of categories, merging two accounts, and reading saved entries again: js/ui/tidy.js.

/** Offers the shorter list, or shows nothing when there is nothing to do. */
@Composable
fun ShorterList(categories: List<Category>, onUse: () -> Unit, onKeep: (() -> Unit)? = null) {
    val plan = remember(categories) { shorterList(categories) } ?: return
    val spending = categories.count { it.kind == "expense" && !it.deleted }
    fun old(id: String) = categories.first { it.id == id }.name
    fun new(id: String) = plan.keep.firstOrNull { it.id == id }?.name ?: old(id)
    // What is only renamed belongs in the picture too: "Bills with Bills & utilities, Rent"
    val into = (plan.keep.filter { k -> k.name != old(k.id) && plan.moves.none { it.id == k.id } }.map { it.id to old(it.id) } + plan.moves.map { it.to to it.name }).groupBy({ it.first }, { it.second })
        .toList().sortedBy { (to, _) -> SHORT_LIST.indexOf(new(to)) }
    Section("A shorter list of categories") {
        Text("${spending - plan.moves.count { it.id != it.to }} for spending instead of $spending:")
        for ((to, from) in into) Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(new(to)) }
            append(" with ${from.joinToString(", ")}")
        }, style = MaterialTheme.typography.bodyMedium)
        Note("Your entries and budgets move along, and entries keep the old name as a tag, like #rent. Categories you made yourself stay.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onUse) { Text("Use it") }
            if (onKeep != null) TextButton(onKeep) { Text("Keep mine") }
        }
    }
}

/** Which account [from] is really part of. */
@Composable
fun MergeDialog(from: Method, others: List<Method>, onPick: (Method) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Merge ${from.name} into") },
    text = {
        LazyColumn {
            items(others, key = { it.id!! }) {
                Text(it.name, Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(it) }.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("Cancel") } },
)

/** What reading the saved SMS again would change, to untick what should stay. */
@Composable
fun ImproveScreen(model: MainViewModel, known: Known?, onBack: () -> Unit) {
    val all = model.improvements
    val wanted = all.orEmpty().count(model::wants)
    Scaffold(bottomBar = {
        if (!all.isNullOrEmpty()) Button(model::improve, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), enabled = wanted > 0) {
            Text(if (wanted == 0) "Nothing ticked" else "Change ${counted(wanted, "entry", "entries")}")
        }
    }) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            PageTitle("Improve saved entries", onBack)
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (all == null || known == null) { item { Note("Reading your messages again…") }; return@LazyColumn }
                if (all.isEmpty()) { item { Note("Everything is as good as the app can read it.") }; return@LazyColumn }
                val (numbers, shown) = all.partition { !it.better.newName && !it.better.newCategory }
                item { Note("Only what the app had filled in itself. Untick what should stay. The original messages are not changed.") }
                items(shown, key = { it.row.id }) { Change(it, known, model.wants(it)) { on -> model.want(listOf(it), on) } }
                if (numbers.isNotEmpty()) item(key = "numbers") {
                    Tick(numbers.all(model::wants), { model.want(numbers, it) }) { Text("Add the payment number to ${counted(numbers.size, "entry", "entries")}") }
                }
            }
        }
    }
}

@Composable
private fun Change(i: Improvement, known: Known, on: Boolean, onTick: (Boolean) -> Unit) = Tick(on, onTick) {
    fun category(id: String?) = known.category(id)?.name ?: "No category"
    Note("${rupees(i.row.amountPaise)} · ${shortDate(LocalDate.parse(i.row.occurredOn))}")
    if (i.better.newName) FromTo(i.better.before.merchant ?: "No name", i.better.after.merchant ?: "No name")
    if (i.better.newCategory) FromTo(category(i.better.before.categoryId), category(i.better.after.categoryId))
}

@Composable
private fun FromTo(from: String, to: String) = Text(buildAnnotatedString {
    withStyle(SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)) { append(from) }
    append(" → ")
    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(to) }
})

@Composable
private fun Tick(on: Boolean, onTick: (Boolean) -> Unit, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onTick).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onCheckedChange = null)
        Column(Modifier.padding(start = 12.dp)) { content() }
    }
}
