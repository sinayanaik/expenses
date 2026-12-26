package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.Scan
import io.github.sinayanaik.expenses.sms.LeftOut
import java.time.LocalDate
import java.time.ZoneId

/** Finds payments in the SMS that are already on the phone. */
@Composable
fun ScanScreen(scan: Scan, canRead: Boolean, waiting: Int, onScan: (since: LocalDate, again: Boolean) -> Unit, onCheck: () -> Unit, onAdd: (LeftOut) -> Unit, onRemind: (LeftOut) -> Unit, onBack: () -> Unit, from: LocalDate? = null) = Scaffold { inner ->
    var asking by remember { mutableStateOf<LeftOut?>(null) }
    asking?.let { sms -> WhatIsIt(sms, onPayment = { asking = null; onAdd(sms) }, onReminder = { asking = null; onRemind(sms) }, onClose = { asking = null }) }
    Column(Modifier.padding(inner).fillMaxSize()) {
        PageTitle("Scan old SMS", onBack)
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Choices(scan, canRead, from, onScan) }
            when (scan) {
                Scan.NotYet, Scan.Running -> Unit
                is Scan.Failed -> item { Warning("The scan did not work", scan.why) }
                is Scan.Done -> {
                    item { Result(scan, waiting, onCheck) }
                    val leftOut = scan.result.leftOut
                    if (leftOut.isNotEmpty()) {
                        item {
                            ListTitle("Left out (${leftOut.size})")
                            Note("These name an amount but do not look like a payment. Is a payment or a bill among them? Tap it to add it. The others are not stored.")
                        }
                        // Few of a kind first: a misread payment is more likely there than among hundreds of one-time codes
                        for ((reason, messages) in leftOut.groupBy { it.reason }.entries.sortedBy { it.value.size }) {
                            item { Text("$reason (${messages.size})", style = MaterialTheme.typography.labelLarge) }
                            items(messages) { LeftOutSms(it) { sms -> asking = sms } }
                        }
                    }
                }
            }
        }
    }
}

private const val A_DATE = 0

@Composable
private fun Choices(scan: Scan, canRead: Boolean, from: LocalDate?, onScan: (LocalDate, Boolean) -> Unit) = Section("How far back?") {
    var days by rememberSaveable { mutableIntStateOf(if (from != null) A_DATE else 30) }
    var date by rememberSaveable { mutableStateOf(from ?: LocalDate.now().minusDays(30)) }
    var again by rememberSaveable { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (n in listOf(7, 30, 90)) FilterChip(days == n, { days = n }, { Text("$n days") })
        FilterChip(days == A_DATE, { days = A_DATE }, { Text("From a date") })
    }
    if (days == A_DATE) DateField("From", date) { date = it }
    Toggle("Bring back skipped and deleted ones", again) { again = it }
    if (scan == Scan.Running) {
        Text("Reading your SMS…")
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (canRead) {
        Button({ onScan(if (days == A_DATE) date else LocalDate.now().minusDays(days.toLong()), again) }) { Text("Scan") }
    } else {
        Warning("Cannot see bank SMS", "Go back and tap Allow SMS first.")
    }
}

@Composable
private fun Result(scan: Scan.Done, waiting: Int, onCheck: () -> Unit) = Section("Result") {
    val (read, added) = scan.result
    val payments = added.new + added.alreadyHere
    Text(if (read == 0) "There are no SMS on this phone since ${shortDate(scan.since)}." else "Read $read SMS since ${shortDate(scan.since)}.")
    if (read > 0) Text(when {
        payments == 0 -> "No payments among them."
        added.alreadyHere == 0 -> "${counted(added.new, "payment")}, all new."
        added.new == 0 -> "${counted(payments, "payment")}. You already have ${if (payments == 1) "it" else "them all"}."
        else -> "${counted(payments, "payment")}: ${added.new} new, ${added.alreadyHere} you already have."
    })
    if (added.repeats > 0) Note("${added.repeats} more SMS told about the same payments again, with the same reference number. Left out.")
    if (scan.result.reminders > 0) Text("${counted(scan.result.reminders, "reminder")}, now under Coming up.")
    if (waiting > 0) Button(onCheck) { Text("Check ${counted(waiting, "payment")}") }
}

@Composable
private fun WhatIsIt(sms: LeftOut, onPayment: () -> Unit, onReminder: () -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("What is it?") },
    text = { Text(sms.body, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onPayment) { Text("A payment") } },
    dismissButton = { TextButton(onReminder) { Text("A bill to pay later") } },
)

@Composable
private fun LeftOutSms(sms: LeftOut, onClick: (LeftOut) -> Unit) = Card({ onClick(sms) }, Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Note("${sms.sender} · ${shortDate(sms.receivedAt.atZone(ZoneId.systemDefault()).toLocalDate())}")
        Text(sms.body, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}
