package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.EntryViewModel
import io.github.sinayanaik.expenses.Page
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Field
import io.github.sinayanaik.expenses.core.Suggestion
import io.github.sinayanaik.expenses.core.topTags
import io.github.sinayanaik.expenses.data.Target
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The editor: one for every way an entry comes in. */
@Composable
fun EntrySheet(entry: EntryViewModel, onClose: () -> Unit) {
    val form = entry.form ?: return
    BottomSheet(onClose) {
        when (val page = entry.page) {
            Page.Card -> EntryCard(entry, form, onClose)
            Page.Categories -> CategoryPage(entry.known, form.categoryId, onPick = entry::pickCategory, onAdd = entry::addCategory, onBack = { entry.page = Page.Card })
            Page.Methods -> MethodPage(entry.known, form.methodId, onPick = entry::pickMethod, onAdd = entry::addMethod,
                onEdit = { entry.page = Page.EditMethod(it) }, onBack = { entry.page = Page.Card })
            is Page.EditMethod -> MethodForm(page.method, onSave = entry::saveMethod, onBack = { entry.page = Page.Methods })
        }
    }
}

/** Closing is the caller's decision, so a stray tap outside cannot throw away what you typed. */
@Composable
private fun BottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Box(
    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).pointerInput(onDismiss) { detectTapGestures { onDismiss() } }.statusBarsPadding().imePadding(),
    contentAlignment = Alignment.BottomCenter,
) {
    Surface(Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(top = 24.dp).pointerInput(Unit) { detectTapGestures { } },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.navigationBarsPadding().padding(top = 20.dp, bottom = 12.dp), content = content)
    }
}

@Composable
private fun ColumnScope.EntryCard(entry: EntryViewModel, form: EntryForm, onClose: () -> Unit) {
    fun label(text: String, field: Field) = form.filledBy[field]?.let { "$text · $it" } ?: text
    val known = entry.known

    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(when (entry.target) {
            is Target.Waiting -> "Check this payment"
            is Target.Saved -> "Edit entry"
            Target.Manual -> "New entry"
        }, style = MaterialTheme.typography.titleLarge)
        entry.duplicate?.let {
            Warning("Possible duplicate", "${it.title}, ${shortDate(it.date)}, ${if (it.savedId == null) "is also waiting." else "is already saved."}")
        }
        if (entry.warnings.isNotEmpty()) Warning("Is this a payment?", entry.warnings.joinToString(". ") + ".")

        OutlinedTextField(form.amount, { entry.change { withAmount(it) } }, Modifier.fillMaxWidth(),
            label = { Text(label("Amount", Field.AMOUNT)) }, prefix = { Text("₹") }, singleLine = true, isError = entry.amountMissing,
            supportingText = if (entry.amountMissing) ({ Text("Enter the amount") }) else null,
            textStyle = MaterialTheme.typography.headlineSmall, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("debit" to "Debit", "credit" to "Credit").forEachIndexed { i, (value, text) ->
                SegmentedButton(form.direction == value, { entry.change { withDirection(value) } }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(text) }
            }
        }
        OutlinedTextField(form.merchant, { entry.change { withMerchant(it) } }, Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) entry.merchantDone() },
            label = { Text(label("Merchant or person", Field.MERCHANT)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next))
        entry.lastTime?.let { LastTime(entry, it) }
        PickField(label("Category", Field.CATEGORY), known.category(form.categoryId)?.name, "Choose a category") { entry.page = Page.Categories }

        val newMethod = form.newMethod
        PickField(label("Payment method", Field.METHOD), if (form.useNewMethod) "${newMethod?.name} (new)" else known.methodName(form.methodId), "Choose how you paid") { entry.page = Page.Methods }
        if (newMethod != null && !form.useNewMethod && form.methodId == null)
            SuggestionChip({ entry.change { withNewMethod() } }, { Text("Add ${newMethod.name}") })

        DateField(label("Date", Field.DATE), form.date) { entry.change { withDate(it) } }
        Tags(entry, form, label("Tags", Field.TAGS))
        OutlinedTextField(form.notes, { entry.change { copy(notes = it) } }, Modifier.fillMaxWidth(), label = { Text("Notes") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
        form.raw?.let { sms ->
            var shown by rememberSaveable { mutableStateOf(false) }
            TextButton({ shown = !shown }) { Text(if (shown) "Hide original SMS" else "Show original SMS") }
            if (shown) Note(sms)
        }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        var deleting by rememberSaveable { mutableStateOf(false) }
        when (entry.target) {
            is Target.Waiting -> TextButton(entry::skip) { Text("Skip") }
            is Target.Saved -> TextButton({ deleting = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            Target.Manual -> TextButton(onClose) { Text("Cancel") }
        }
        Spacer(Modifier.weight(1f))
        Button(entry::save) { Text(if (entry.duplicate != null) "Save anyway" else "Save") }
        if (deleting) Confirm("Delete this entry?", "Delete", onYes = { deleting = false; entry.delete() }, onNo = { deleting = false })
    }
}

/** "Last time: Groceries · SBI Credit Card · #veg  [Apply]" */
@Composable
private fun LastTime(entry: EntryViewModel, s: Suggestion) = Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
    Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val parts = listOfNotNull(entry.known.category(s.categoryId)?.name, entry.known.methodName(s.paymentMethodId)) + s.tags.map { "#$it" }
        Text("Last time: ${parts.joinToString(" · ")}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton({ entry.change { apply(s) } }) { Text("Apply") }
    }
}

@Composable
private fun Tags(entry: EntryViewModel, form: EntryForm, label: String) {
    val most = topTags(entry.known.history.tagUse, 12).filter { t -> form.tags.none { it.equals(t, ignoreCase = true) } }.take(6)
    Column {
        OutlinedTextField(form.tagText, { entry.change { withTagText(it) } }, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text("Add a tag") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { entry.change { withTag(tagText) } }))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in form.tags) InputChip(true, { entry.change { withoutTag(t) } }, { Text("#$t  ×") })
            for (t in most) SuggestionChip({ entry.change { withTag(t) } }, { Text("#$t") })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(label: String, date: LocalDate, onChange: (LocalDate) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField(label, shortDate(date), "Choose a date") { open = true }
    if (!open) return
    val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog({ open = false },
        confirmButton = {
            TextButton({
                state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                open = false
            }) { Text("OK") }
        },
        dismissButton = { TextButton({ open = false }) { Text("Cancel") } }) { DatePicker(state) }
}
