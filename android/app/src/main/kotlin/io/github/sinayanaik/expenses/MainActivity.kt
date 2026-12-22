package io.github.sinayanaik.expenses

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.sinayanaik.expenses.sms.LastSms
import io.github.sinayanaik.expenses.sms.handleSms
import io.github.sinayanaik.expenses.ui.ExpensesTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** First version: gets the permissions and shows whether SMS are being seen. */
class MainActivity : ComponentActivity() {
    private data class Status(val sms: Boolean, val notifications: Boolean, val last: LastSms?)

    private var status by mutableStateOf(Status(sms = false, notifications = false, last = null))
    private var refused by mutableStateOf(false)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        refused = !status.sms || !status.notifications
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ExpensesTheme { Screen() } }
    }

    private var stopWatching = {}

    override fun onResume() {
        super.onResume()
        refresh()
        stopWatching = LastSms.watch(this, ::refresh)            // an SMS that arrives while you are looking shows at once
    }

    override fun onPause() {
        stopWatching()
        super.onPause()
    }

    private fun refresh() {
        fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        status = Status(has(Manifest.permission.RECEIVE_SMS) && has(Manifest.permission.READ_SMS),
            NotificationManagerCompat.from(this).areNotificationsEnabled(), LastSms.load(this))
        if (status.sms && status.notifications) refused = false
    }

    private fun askPermissions() = ask.launch(buildList {
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray())

    private fun openAppInfo() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    private fun showSample() {
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yy"))
        handleSms(this, "SAMPLE", "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on $today.")
        refresh()
    }

    @Composable
    private fun Screen() = Scaffold { inner ->
        Column(Modifier.padding(inner).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Expenses", style = MaterialTheme.typography.headlineMedium)
            Text("This first version only checks that your phone lets the app notice bank messages. Nothing is saved yet.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            val ready = status.sms && status.notifications
            Section("1. Permissions") {
                Text(if (status.sms) "✓ Can see new SMS" else "✗ Cannot see SMS yet")
                Text(if (status.notifications) "✓ Can show notifications" else "✗ Notifications are off")
                if (!ready) Button(onClick = ::askPermissions) { Text("Allow") }
            }
            if (refused) Section("If Android will not let you allow it") {
                Text("Android blocks SMS access for apps from outside the Play Store until you unlock it:")
                Text("1. Tap Open app info below.\n2. Tap ⋮ at the top right, then Allow restricted settings.\n" +
                    "3. Tap Permissions and allow SMS and Notifications.\n4. Come back here.")
                Button(onClick = ::openAppInfo) { Text("Open app info") }
            }
            Section("2. Try it") {
                Text("Shows the notification you will get for a card payment.")
                OutlinedButton(onClick = ::showSample, enabled = status.notifications) { Text("Show a sample") }
            }
            Section("3. Wait for a real bank message") {
                val last = status.last
                Text(if (last == null) "No SMS seen yet."
                     else "Last SMS seen ${DateUtils.getRelativeTimeSpanString(last.at.toEpochMilli())}.\n${last.outcome}.")
                Text("If a bank message arrives and nothing changes here, open app info → Battery and allow background use. " +
                    "Xiaomi, Oppo, Vivo and Realme phones also have an Autostart switch.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Version ${packageManager.getPackageInfo(packageName, 0).versionName}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
