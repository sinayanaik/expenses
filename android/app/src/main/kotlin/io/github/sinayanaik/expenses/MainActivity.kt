package io.github.sinayanaik.expenses

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.sms.LastSms
import io.github.sinayanaik.expenses.sms.handleSms
import io.github.sinayanaik.expenses.ui.BudgetsScreen
import io.github.sinayanaik.expenses.ui.CategoriesScreen
import io.github.sinayanaik.expenses.ui.CheckScreen
import io.github.sinayanaik.expenses.ui.EntriesScreen
import io.github.sinayanaik.expenses.ui.ExpensesTheme
import io.github.sinayanaik.expenses.ui.FileAction
import io.github.sinayanaik.expenses.ui.HomeActions
import io.github.sinayanaik.expenses.ui.HomeScreen
import io.github.sinayanaik.expenses.ui.MethodsScreen
import io.github.sinayanaik.expenses.ui.RulesScreen
import io.github.sinayanaik.expenses.ui.ScanScreen
import io.github.sinayanaik.expenses.ui.SettingsScreen
import io.github.sinayanaik.expenses.ui.StatsScreen
import io.github.sinayanaik.expenses.ui.SyncScreen
import io.github.sinayanaik.expenses.ui.Tabs
import io.github.sinayanaik.expenses.ui.TesterScreen
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.time.Duration

/** What Android lets the app do. */
data class Access(
    val sms: Boolean = true,
    val notifications: Boolean = true,
    /** Installed from a downloaded file: Android refuses SMS access until you unlock it in App info. */
    val locked: Boolean = false,
)

/** Payments to review, other ways to add one, and what was saved. */
class MainActivity : ComponentActivity(), HomeActions {
    private val model by viewModels<MainViewModel> { viewModelFactory { initializer { MainViewModel(application as App) } } }
    private val settings by viewModels<SettingsViewModel> { viewModelFactory { initializer { SettingsViewModel(application as App) } } }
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

    private val saveCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { settings.export(it, csv = true) } }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { settings.export(it, csv = false) } }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(settings::import) }

    private fun file(action: FileAction) = try {
        val name = "expenses-${LocalDate.now()}"
        when (action) {
            FileAction.Csv -> saveCsv.launch("$name.csv")
            FileAction.Backup -> saveBackup.launch("$name.json")
            // Not only application/json: some file managers call a downloaded backup plain text, or nothing at all
            FileAction.Import -> openBackup.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
        }
    } catch (_: ActivityNotFoundException) {
        toast("This phone has no app to choose a file with")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        smsRefused = savedInstanceState?.getBoolean(REFUSED) ?: false
        enableEdgeToEdge()
        setContent {
            val home by model.home.collectAsState()
            val back = model::back
            BackHandler(model.screen != Screen.Home, back)
            val tabs = @Composable { Tabs(model.screen, ::goToTab) }
            ExpensesTheme {
                when (model.screen) {
                    Screen.Home -> HomeScreen(home, access, lastSms, version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), actions = this, tabs)
                    Screen.Scan -> ScanScreen(model.scan, access.sms, home?.waiting.orEmpty().size, model::startScan, onCheck = { model.show(Screen.Check) },
                        onAdd = { sms -> model.addAnyway(sms) { edit(Target.Waiting(it)) } }, onBack = back)
                    Screen.Check -> CheckScreen(home, model, onOpen = { edit(Target.Waiting(it.id), chooseCategory = it.draft.categoryId == null) }, onBack = back)
                    Screen.Entries -> EntriesScreen(model.entries.collectAsState().value, model.look, { model.look = it }, onOpen = { edit(Target.Saved(it.id)) }, onDelete = model::delete, tabs)
                    Screen.Stats -> StatsScreen(model.entries.collectAsState().value, model.period, { model.period = it }, onSee = model::see, onBudgets = model::budgets, tabs)
                    Screen.Settings -> SettingsScreen(settings, model::show, onFile = ::file, tabs)
                    Screen.Sync -> SyncScreen(settings, back)
                    Screen.Methods -> MethodsScreen(settings, back)
                    Screen.Categories -> CategoriesScreen(settings, back)
                    Screen.Rules -> RulesScreen(settings, back)
                    Screen.Budgets -> BudgetsScreen(settings, back)
                    Screen.Tester -> TesterScreen(settings, back)
                }
            }
            LaunchedEffect(model.message) { model.message?.let { toast(it); model.message = null } }
            LaunchedEffect(settings.message) { settings.message?.let { toast(it); settings.message = null } }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(REFUSED, smsRefused)
    }

    /** What the other devices changed shows up when you open the app. */
    override fun onStart() {
        super.onStart()
        if (syncer.signedIn) background.launch { syncer.sync() }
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

    override fun edit(target: Target, chooseCategory: Boolean) = startActivity(ReviewActivity.intent(this, target, chooseCategory))

    override fun go(screen: Screen) = model.show(screen)
    /** The bar at the bottom starts afresh: this month, no filters. */
    private fun goToTab(screen: Screen) {
        if (screen == Screen.Entries) model.look = Look()
        model.show(screen)
    }

    override fun showSample() {
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yy"))
        lifecycleScope.launch { handleSms(this@MainActivity, "SAMPLE", "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on $today.", bannerAfter = Duration.ZERO) }
    }

    private companion object {
        const val REFUSED = "sms_refused"
        const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"      // Android 13+
    }
}
