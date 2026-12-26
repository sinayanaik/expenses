package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sinayanaik.expenses.CsvPeriod
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.Screen
import io.github.sinayanaik.expenses.SettingsViewModel
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.SmsVerdict
import io.github.sinayanaik.expenses.core.checkSms
import io.github.sinayanaik.expenses.core.draftFromSms
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.sync.SyncState
import io.github.sinayanaik.expenses.sync.SyncStatus
import io.github.sinayanaik.expenses.words
import java.time.LocalDate

enum class FileAction { Csv, Backup, Import }

/** The web app's js/ui/settings.js. */
@Composable
fun SettingsScreen(model: SettingsViewModel, onGo: (Screen) -> Unit, onFile: (FileAction) -> Unit, onBack: () -> Unit, messages: @Composable () -> Unit) = Scaffold(snackbarHost = messages) { inner ->
    val lists by model.lists.collectAsStateWithLifecycle()
    val sync by model.sync.collectAsStateWithLifecycle()
    LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle("Settings", onBack) }
        item { Card(Modifier.fillMaxWidth()) { Link("Sync with your other devices", inShort(sync)) { onGo(Screen.Sync) } } }
        val l = lists ?: return@LazyColumn
        item {
            Card(Modifier.fillMaxWidth()) {
                Link("Payment methods", counted(l.methods.size, "card, account or wallet", "cards, accounts and wallets")) { onGo(Screen.Methods) }
                Link("Categories", counted(l.categories.size, "category", "categories")) { onGo(Screen.Categories) }
                Link("Budgets", if (l.budgets.isEmpty()) "None set" else "${l.budgets.size} set") { onGo(Screen.Budgets) }
                Link("Learned rules", counted(l.rules.size, "merchant", "merchants")) { onGo(Screen.Rules) }
            }
        }
        item {
            Section("Spreadsheet (CSV)") {
                Note("One line for each entry, for Excel, Google Sheets or any other spreadsheet.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (period in CsvPeriod.entries) FilterChip(model.csv.period == period, { model.csv = model.csv.copy(period = period) }, { Text(period.label) })
                }
                Toggle("With the original messages", model.csv.messages) { model.csv = model.csv.copy(messages = it) }
                Button({ onFile(FileAction.Csv) }, enabled = !model.busy) { Text("Export CSV") }
            }
        }
        item {
            Section("Your data") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((action, label) in listOf(FileAction.Backup to "Back up", FileAction.Import to "Restore"))
                        OutlinedButton({ onFile(action) }, enabled = !model.busy) { Text(label, color = MaterialTheme.colorScheme.primary) }
                }
                Note("A backup holds everything, and the web app can import it. Restore takes a backup from this app or the web app, and adds nothing twice.")
            }
        }
        item {
            Section("Preferences") {
                Toggle("Keep the original SMS with each entry", l.keepSms, model::keepSms)
                Note("It lets you check an entry later. A later scan also knows by it what you have already.")
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Link("Improve saved entries", "Read their SMS again: cleaner names and better categories") { onGo(Screen.Improve) }
                Link("Test an SMS", "See what the app reads from a message") { onGo(Screen.Tester) }
            }
        }
    }
}

private fun inShort(s: SyncState) = when {
    s.connection == null -> "Off. Entries are only on this phone"
    s.email == null -> if (s.status is SyncStatus.Failed) s.status.why else "Sign in to sync"
    else -> "${s.email} · ${if (s.status == SyncStatus.Offline) "Offline" else s.status.words}"
}

@Composable
private fun Link(title: String, about: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Note(about)
    }
    Icon(painterResource(R.drawable.ic_more), contentDescription = null, Modifier.rotate(-90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A page under Settings. */
@Composable
internal fun ListPage(title: String, onBack: () -> Unit, at: LazyListState, messages: @Composable () -> Unit = {}, list: LazyListScope.() -> Unit) = Scaffold(snackbarHost = messages) { inner ->
    Column(Modifier.padding(inner).fillMaxSize()) {
        PageTitle(title, onBack)
        LazyColumn(state = at, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = list)
    }
}

/** What the parser reads from a message, and whether the app would have asked about it. */
@Composable
fun TesterScreen(model: SettingsViewModel, onBack: () -> Unit) = Scaffold { inner ->
    val lists by model.lists.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
        PageTitle("Test an SMS", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Text of the SMS") }, minLines = 4)
            Note("Nothing is saved.")
            if (text.isNotBlank()) Section("What the app reads") { for ((name, value) in read(text, lists?.known ?: Known())) Reading(name, value) }
        }
    }
}

@Composable
private fun Reading(name: String, value: String?) = Row {
    Text(name, Modifier.weight(0.4f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value ?: "—", Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium)
}

internal fun read(text: String, known: Known, today: LocalDate = LocalDate.now()): List<Pair<String, String?>> {
    val d = draftFromSms(text, today, known)
    val verdict = checkSms("VM-TEST", text, today)               // as if a business had sent it
    return listOf(
        "When it arrives" to when (verdict) {
            is SmsVerdict.Ignored -> "Ignored: ${verdict.reason}"
            is SmsVerdict.Later -> "A reminder: ${verdict.reminder.payee ?: "Bill"}, due ${shortDate(verdict.reminder.dueOn)}"
            is SmsVerdict.Transaction -> "Asks you about it"
        },
        "Amount" to d.sms.amountPaise?.let(::rupees),
        "Direction" to if (d.sms.direction == "credit") "Credit" else "Debit",
        "Date" to shortDate(d.date),
        "Merchant" to d.sms.merchant,
        "Payment method" to (known.methodName(d.methodId) ?: d.newMethod?.let { "${it.name} (new)" }),
        "Category" to known.category(d.categoryId)?.let { "${it.name} (${d.categorySource})" },
        "Bank" to d.sms.bank,
        "Last 4 digits" to d.sms.last4,
        "UPI" to if (d.sms.viaUpi) "Yes" else "No",
        "Reference" to d.sms.ref,
        "Learned as" to d.sms.merchantKey,
        "Fingerprint" to d.fingerprint,
    ) + d.sms.warnings.map { "Warning" to it }
}
