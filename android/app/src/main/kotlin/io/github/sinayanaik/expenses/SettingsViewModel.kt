package io.github.sinayanaik.expenses

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sinayanaik.expenses.core.BadConnection
import io.github.sinayanaik.expenses.core.Connection
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.checkConnection
import io.github.sinayanaik.expenses.data.Lists
import io.github.sinayanaik.expenses.data.NotABackup
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.sync.ServerError
import io.github.sinayanaik.expenses.sync.SyncStatus
import io.github.sinayanaik.expenses.ui.counted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

enum class CsvPeriod(val label: String) { MONTH("This month"), LAST_MONTH("Last month"), YEAR("This year"), EVERYTHING("Everything") }

/** Which entries go into the spreadsheet, and whether their SMS do. */
data class CsvChoice(val period: CsvPeriod = CsvPeriod.MONTH, val messages: Boolean = true) {
    fun days(today: LocalDate = LocalDate.now()): Period? = when (period) {
        CsvPeriod.MONTH -> Period.Month(YearMonth.from(today))
        CsvPeriod.LAST_MONTH -> Period.Month(YearMonth.from(today).minusMonths(1))
        CsvPeriod.YEAR -> Period.Year(today.year)
        CsvPeriod.EVERYTHING -> null
    }
    /** "expenses-2026-10.csv", "expenses-2026.csv", "expenses-all.csv" */
    val fileName get() = "expenses-" + when (val p = days()) { is Period.Month -> p.month; is Period.Year -> p.year; is Period.Days, null -> "all" } + ".csv"
}

/** Everything under Settings. */
class SettingsViewModel(private val app: App) : ViewModel() {
    private val ledger = app.ledger
    private val syncer = app.syncer
    val lists: StateFlow<Lists?> = ledger.lists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Worth a short message at the bottom. Set back to null once shown. */
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set

    // ---- Lists -------------------------------------------------------------------------------

    fun saveMethod(m: Method) = once { ledger.saveMethod(m) }
    fun deleteMethod(id: String) = once { ledger.deleteMethod(id) }
    fun saveCategory(id: String?, name: String, kind: String) = once { ledger.saveCategory(id, name, kind) }
    fun deleteCategory(id: String) = once { ledger.deleteCategory(id) }
    suspend fun entriesInCategory(id: String) = ledger.entriesInCategory(id)
    fun changeRule(id: String, categoryId: String) = once { ledger.changeRule(id, categoryId) }
    fun changeRule(id: String, newCategory: String, kind: String) = once { ledger.changeRule(id, ledger.category(newCategory, kind)) }
    fun deleteRule(id: String) = once { ledger.deleteRule(id) }
    fun setBudget(key: String, paise: Long?) = once { ledger.setBudget(key, paise) }
    fun keepSms(on: Boolean) = once { ledger.setKeepSms(on) }

    // ---- Files -------------------------------------------------------------------------------

    var csv by mutableStateOf(CsvChoice())

    fun export(to: Uri, csv: Boolean) = once {
        message = try {
            val text = if (csv) this.csv.days().let { app.backup.csv(it?.first, it?.last, this.csv.messages) } else app.backup.export()
            withContext(Dispatchers.IO) { checkNotNull(app.contentResolver.openOutputStream(to, "wt")).use { it.write(text.toByteArray()) } }
            if (csv) "CSV saved" else "Backup saved"
        } catch (e: Exception) { "The file could not be written: ${e.message}" }
    }

    fun import(from: Uri) = once {
        message = try {
            val text = withContext(Dispatchers.IO) { checkNotNull(app.contentResolver.openInputStream(from)).use { it.readBytes().decodeToString() } }
            val (new, changed, here, unreadable) = withContext(Dispatchers.Default) { app.backup.import(text) }
            listOfNotNull("Added ${counted(new, "entry", "entries")}", "$changed changed".takeIf { changed > 0 }, "$here already here".takeIf { here > 0 },
                "$unreadable could not be read".takeIf { unreadable > 0 }).joinToString(", ")
        } catch (e: NotABackup) { e.message } catch (e: Exception) { "The file could not be read: ${e.message}" }
    }

    // ---- Sync --------------------------------------------------------------------------------

    val sync = syncer.state
    val toSend: StateFlow<Int> = app.replica.toSend.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    /** The entries here belong to an account, so signing out clears them. */
    val joined: StateFlow<Boolean> = sync.map { app.replica.user() != null }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val lastSync: StateFlow<Instant?> = sync.map { app.replica.lastSync() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What went wrong with the form on screen. */
    var problem by mutableStateOf<String?>(null)
    /** Looks right, but the project did not answer: offline, or a typing mistake. */
    var unreachable by mutableStateOf<Connection?>(null)
    var codeSentTo by mutableStateOf<String?>(null)

    fun connect(url: String, key: String) = attempt {
        val c = checkConnection(url, key)
        try { syncer.test(c) } catch (_: IOException) { unreachable = c; return@attempt }
        connected(c)
    }

    fun connectAnyway() = attempt { unreachable?.let { unreachable = null; connected(it) } }

    private suspend fun connected(c: Connection) { syncer.connect(c); codeSentTo = null; message = "Connection saved on this phone" }

    fun sendCode(email: String) = attempt { syncer.sendCode(email.trim()); codeSentTo = email.trim() }

    fun signIn(code: String) = attempt {
        syncer.signIn(codeSentTo ?: return@attempt, code.trim())
        codeSentTo = null
        app.sendChanges()
        syncNow()
    }

    /** Not tied to the screen: leaving it does not stop the sync halfway. */
    fun syncNow() { app.background.launch { syncer.sync() } }

    fun signOut(disconnect: Boolean) = attempt {
        val hadEntries = app.replica.user() != null
        val waiting = if (hadEntries) ledger.home().waiting.map { it.id } else emptyList()
        syncer.signOut(disconnect)
        app.sendChanges()
        waiting.forEach { ReviewNotifier(app).cancel(it) }
        message = if (hadEntries) "Signed out. This phone is empty now" else if (disconnect) "Connection removed" else "Signed out"
    }

    private fun attempt(work: suspend () -> Unit) = once {
        problem = null
        try {
            work()
        } catch (e: BadConnection) { problem = e.message
        } catch (e: ServerError) { problem = e.message
        } catch (e: IllegalStateException) { problem = e.message
        } catch (_: IOException) { problem = "Could not reach your project. Is the phone online?" }
    }

    /** Ignores a second tap while the first one is still being handled. */
    private fun once(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { work() } finally { busy = false } }
    }
}

val SyncStatus.words get() = when (this) {
    SyncStatus.Idle -> "Ready"
    SyncStatus.Running -> "Syncing…"
    SyncStatus.Done -> "Up to date"
    SyncStatus.Offline -> "Could not reach your project. Changes are sent when there is a connection."
    is SyncStatus.Failed -> why
}
