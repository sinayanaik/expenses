package io.github.sinayanaik.expenses

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.data.Entries
import io.github.sinayanaik.expenses.data.Home
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.Ticked
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.sms.LeftOut
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.sms.ScanResult
import io.github.sinayanaik.expenses.sms.scanInbox
import io.github.sinayanaik.expenses.ui.asked
import io.github.sinayanaik.expenses.ui.counted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/** [under]: where Back goes. */
enum class Screen(val under: Screen?) {
    Home(null), Entries(Home), Stats(Home), Settings(Home),              // the bar at the bottom
    Scan(Home), Check(Home),
    Sync(Settings), Methods(Settings), Categories(Settings), Rules(Settings), Budgets(Settings), Tester(Settings),
}

/** What the list of entries shows. */
data class Look(val period: Period = Period.Month(YearMonth.now()), val filter: Filter = Filter())

sealed interface Scan {
    data object NotYet : Scan
    data object Running : Scan
    data class Done(val since: LocalDate, val result: ScanResult) : Scan
    data class Failed(val why: String) : Scan
}

/** Can be saved from the list. Without a category it first asks for one. */
val Review.canBeTicked get() = draft.sms.amountPaise != null && draft.categoryId != null

/** Why a payment needs a closer look, or null. */
val Review.doubt: String? get() = when {
    duplicate != null -> "Possible duplicate"
    draft.sms.warnings.isNotEmpty() -> "Is this a payment?"
    lookalike != null -> "Same as ${lookalike.asked}?"
    else -> null
}

/** What the main screens show. Outlives turning the phone. */
class MainViewModel(private val app: App) : ViewModel() {
    private val ledger = app.ledger
    val home: StateFlow<Home?> = ledger.home.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val entries: StateFlow<Entries?> = ledger.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var screen by mutableStateOf(Screen.Home); private set
    private var cameFrom = Screen.Home
    var look by mutableStateOf(Look())
    var period by mutableStateOf<Period>(Period.Month(YearMonth.now()))
    /** Worth a short message at the bottom. Set back to null once shown. */
    var message by mutableStateOf<String?>(null)

    fun show(next: Screen) {
        if (screen == Screen.Scan) scanning?.cancel()
        if (next == Screen.Scan) scan = Scan.NotYet
        if (next == Screen.Check) byHand.clear()
        cameFrom = next.under ?: Screen.Home
        screen = next
    }

    fun back() = show(cameFrom)

    /** From Stats to the entries behind a bar, or to the budgets, and Back leads to Stats again. */
    fun see(filter: Filter) { look = Look(period, filter); leaveStats(Screen.Entries) }
    fun budgets() = leaveStats(Screen.Budgets)
    private fun leaveStats(next: Screen) { show(next); cameFrom = Screen.Stats }

    fun delete(row: TransactionRow) = once { ledger.delete(row.id); message = "Deleted" }

    // ---- Scanning ----------------------------------------------------------------------

    var scan by mutableStateOf<Scan>(Scan.NotYet); private set
    private var scanning: Job? = null

    fun startScan(since: LocalDate, again: Boolean) {
        scanning?.cancel()
        scan = Scan.Running
        scanning = viewModelScope.launch {
            scan = try {
                Scan.Done(since, scanInbox(app, since, again))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Scan.Failed(e.message ?: e.toString())
            }
        }
    }

    /** Takes a message the scan left out for a payment after all. */
    fun addAnyway(sms: LeftOut, open: (Long) -> Unit) {
        val done = scan as? Scan.Done ?: return
        if (sms !in done.result.leftOut) return                  // a second tap
        scan = done.copy(result = done.result.copy(leftOut = done.result.leftOut - sms))
        viewModelScope.launch { open(ledger.addWaiting(sms.body, sms.receivedAt).id) }
    }

    // ---- The list with ticks -------------------------------------------------------------

    private val byHand = mutableStateMapOf<Long, Boolean>()      // what you ticked or unticked; the rest follows from the payment
    private var busy = false

    fun isTicked(r: Review) = r.canBeTicked && (byHand[r.id] ?: (r.doubt == null))
    fun tick(r: Review, on: Boolean) { byHand[r.id] = on }
    fun untickAll(home: Home) = home.waiting.forEach { byHand[it.id] = false }
    fun tickTheSureOnes() = byHand.clear()

    fun saveTicked(ticked: List<Review>) = once {
        val n = ledger.saveAll(ticked.map { Ticked(it.id, it.draft.categoryId, it.duplicate != null) })
        ticked.forEach { ReviewNotifier(app).cancel(it.id) }
        message = "Saved ${counted(n, "payment")}"
    }

    fun skipTicked(ticked: List<Review>) = once {
        ledger.skipAll(ticked.map { it.id })
        ticked.forEach { ReviewNotifier(app).cancel(it.id) }
        message = "Skipped ${counted(ticked.size, "payment")}"
    }

    /** Ignores a second tap while the first one is still being handled. */
    private fun once(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { work() } finally { busy = false } }
    }
}
