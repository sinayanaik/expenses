package io.github.sinayanaik.expenses

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.sinayanaik.expenses.data.Home
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.sms.LastSms
import io.github.sinayanaik.expenses.sms.handleSms
import io.github.sinayanaik.expenses.ui.ExpensesTheme
import io.github.sinayanaik.expenses.ui.HomeActions
import io.github.sinayanaik.expenses.ui.HomeScreen
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.time.Duration

class HomeViewModel(ledger: Ledger) : ViewModel() {
    val home: StateFlow<Home?> = ledger.home.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** What Android lets the app do. */
data class Access(
    val sms: Boolean = true,
    val notifications: Boolean = true,
    /** Installed from a downloaded file: Android refuses SMS access until you unlock it in App info. */
    val locked: Boolean = false,
)

/** The Add screen: payments to review, other ways to add one, and what was saved last. */
class MainActivity : ComponentActivity(), HomeActions {
    private val model by viewModels<HomeViewModel> { viewModelFactory { initializer { HomeViewModel(ledger) } } }
    private var access by mutableStateOf(Access())
    private var lastSms by mutableStateOf<LastSms?>(null)
    private var smsRefused = false
    private var stopWatching = {}

    private val askSms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { smsRefused = true; refresh() }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        // Refused for good: Android no longer asks, so go to where it can be changed
        if (!allowed && !shouldShowRequestPermissionRationale(POST_NOTIFICATIONS)) openNotificationSettings()
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        smsRefused = savedInstanceState?.getBoolean(REFUSED) ?: false
        enableEdgeToEdge()
        setContent {
            val home by model.home.collectAsState()
            ExpensesTheme { HomeScreen(home, access, lastSms, version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), actions = this) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(REFUSED, smsRefused)
    }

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
        val sms = has(Manifest.permission.RECEIVE_SMS) && has(Manifest.permission.READ_SMS)
        access = Access(sms, NotificationManagerCompat.from(this).areNotificationsEnabled(), locked = !sms && (smsRefused || cameFromAFile()))
        lastSms = LastSms.load(this)
    }

    /** Not every phone says so, which is why a refusal counts as well. */
    private fun cameFromAFile() = Build.VERSION.SDK_INT >= 33 && packageManager.getInstallSourceInfo(packageName).packageSource in
        listOf(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE, PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)

    // ---- Buttons on the screen -----------------------------------------------------------

    override fun allowSms() = askSms.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))

    override fun allowNotifications() =
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(POST_NOTIFICATIONS) else openNotificationSettings()

    override fun openAppInfo() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    private fun openNotificationSettings() =
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

    override fun paste() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = if (clip == null || clip.itemCount == 0) "" else clip.getItemAt(0).coerceToText(this).toString()
        lifecycleScope.launch { openText(text) }
    }

    override fun edit(target: Target) = startActivity(ReviewActivity.intent(this, target))

    override fun showSample() {
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yy"))
        lifecycleScope.launch { handleSms(this@MainActivity, "SAMPLE", "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on $today.", bannerAfter = Duration.ZERO) }
    }

    private companion object {
        const val REFUSED = "sms_refused"
        const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"      // Android 13+
    }
}
