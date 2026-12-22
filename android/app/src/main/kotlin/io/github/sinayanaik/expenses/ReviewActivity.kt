package io.github.sinayanaik.expenses

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.core.ParsedSms
import io.github.sinayanaik.expenses.core.matchPaymentMethod
import io.github.sinayanaik.expenses.core.parseSms
import io.github.sinayanaik.expenses.core.starterCategories
import io.github.sinayanaik.expenses.core.suggestCategory
import io.github.sinayanaik.expenses.core.validDate
import io.github.sinayanaik.expenses.sms.title
import io.github.sinayanaik.expenses.ui.ExpensesTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The card that opens over the current app when a notification is tapped. Read-only in this first version. */
class ReviewActivity : ComponentActivity() {
    companion object {
        private const val SMS = "sms"
        private const val RECEIVED_AT = "received_at"

        fun intent(context: Context, sms: String, receivedAt: Instant): Intent =
            Intent(context, ReviewActivity::class.java).putExtra(SMS, sms).putExtra(RECEIVED_AT, receivedAt.toEpochMilli())
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val body = intent.getStringExtra(SMS) ?: return finish()
        val day = Instant.ofEpochMilli(intent.getLongExtra(RECEIVED_AT, 0)).atZone(ZoneId.systemDefault()).toLocalDate()
        val sms = parseSms(body, day)
        setContent {
            ExpensesTheme {
                ModalBottomSheet(onDismissRequest = ::finish, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
                    Details(sms, sms.validDate(day), onClose = ::finish)
                }
            }
        }
    }
}

@Composable
private fun Details(sms: ParsedSms, date: LocalDate, onClose: () -> Unit) = Column(
    Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(title(sms), style = MaterialTheme.typography.headlineSmall)
    Field("Type", if (sms.direction == "credit") "Credit" else "Debit")
    Field("Date", date.format(DateTimeFormatter.ofPattern("d MMM yyyy")))
    Field("Paid with", matchPaymentMethod(sms, emptyList()).method?.name ?: "Not in the message")
    Field("Category", suggestCategory(sms, emptyList(), starterCategories()).category?.name ?: "You will choose")
    sms.ref?.let { Field("Reference", it) }
    Text(sms.raw, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Checking, changing and saving come in the next version.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = onClose, Modifier.align(Alignment.End)) { Text("Close") }
}

@Composable
private fun Field(label: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(label, Modifier.width(110.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value)
}
