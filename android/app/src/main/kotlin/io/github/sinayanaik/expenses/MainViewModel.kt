package io.github.sinayanaik.expenses

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.core.draftReminder
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.headline
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.data.Entries
import io.github.sinayanaik.expenses.data.Home
import io.github.sinayanaik.expenses.data.Improvement
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.SaveResult
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.data.Ticked
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.data.Undo
import io.github.sinayanaik.expenses.sms.LeftOut
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.sms.ScanResult
import io.github.sinayanaik.expenses.sms.scanInbox
import io.github.sinayanaik.expenses.ui.asked
import io.github.sinayanaik.expenses.ui.budgetNote
import io.github.sinayanaik.expenses.ui.DueActions
import io.github.sinayanaik.expenses.ui.counted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** [under]: where Back goes. */
enum class Screen(val under: Screen?) {
    Home(null), Entries(Home), Accounts(Home), Stats(Home), Settings(Home),              // the bar at the bottom
    Scan(Home), Check(Home),
    Sync(Settings), Methods(Settings), Categories(Settings), Rules(Settings), Budgets(Settings), Improve(Settings), Tester(Settings),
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
    draft.doubt != null -> "Hard to read"
    lookalike != null -> "Same as ${lookalike.asked}?"
    else -> null
}

/** Not to be saved in one move. */
val Review.needsALook get() = doubt != null || draft.sms.amountPaise == null

/** A step you just took, for the message at the bottom that can take it back. */
class Step(val text: String, val undo: Undo)

/** The list of categories is open, for a payment that waits or a saved entry. [about] says for which one. */
class Choosing(val about: String, val known: Known, val current: String?, val kind: String, val choose: suspend (String?) -> Unit)

/** The form of a reminder is open. [due] is null for one that is not kept yet: then [keep] does that. */
class Reminding(val reminder: Reminder, val due: Due? = null, val keep: (suspend (Reminder) -> Unit)? = null)

private fun kindOf(direction: String) = if (direction == "credit") "income" else "expense"

/** What the main screens show. Outlives turning the phone. */
class MainViewModel(private val app: App) : ViewModel(), DueActions {
    private val ledger = app.ledger
    val home: StateFlow<Home?> = ledger.home.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val entries: StateFlow<Entries?> = ledger.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var screen by mutableStateOf(Screen.Home); private set
    private var cameFrom = Screen.Home
    var look by mutableStateOf(Look())
    var period by mutableStateOf<Period>(Period.Month(YearMonth.now()))
    /** Worth a short message at the bottom. Set back to null once shown. */
    var message by mutableStateOf<String?>(null)
    /** The same, with Undo. */
    var step by mutableStateOf<Step?>(null)
    var choosing by mutableStateOf<Choosing?>(null); private set
    var reminding by mutableStateOf<Reminding?>(null); private set
    /** A payment that needs a closer look: its card should open. Set back to null once it has. */
    var opening by mutableStateOf<Target?>(null)
    /** The account on the Accounts screen, or null for all of them, and the month it shows. */
    var account by mutableStateOf<String?>(null); private set
    var accountMonth by mutableStateOf<YearMonth>(YearMonth.now())

    fun show(next: Screen) {
        if (screen == Screen.Scan) scanning?.cancel()
        if (next == Screen.Scan) scan = Scan.NotYet
        if (next == Screen.Check) byHand.clear()
        if (next == Screen.Improve) readAgain()
        cameFrom = next.under ?: Screen.Home
        screen = next
    }

    fun back() = when {
        choosing != null -> choosing = null
        reminding != null -> reminding = null
        screen == Screen.Accounts && account != null -> account = null
        else -> show(cameFrom)
    }

    fun openAccount(id: String?) { account = id; accountMonth = YearMonth.now() }
    /** From an account to its entries, and Back leads to the account again. */
    fun seeAccount(at: Look) { look = at; show(Screen.Entries); cameFrom = Screen.Accounts }

    /** From Stats to the entries behind a bar, or to the budgets, and Back leads to Stats again. */
    fun see(filter: Filter) { look = Look(period, filter); leaveStats(Screen.Entries) }
    fun budgets() = leaveStats(Screen.Budgets)
    private fun leaveStats(next: Screen) { show(next); cameFrom = Screen.Stats }

    // ---- One move, and one to take it back -----------------------------------------------

    /** Goes on to the end, also when the row that was pushed aside or its screen is gone before that. */
    private suspend fun <T> lasting(work: suspend () -> T): T = viewModelScope.async { work() }.await()

    /** Saves a payment as the list shows it. False when it first needs a category or a closer look: then that opens. */
    suspend fun saveNow(r: Review): Boolean = lasting {
        when {
            r.needsALook -> { opening = Target.Waiting(r.id); false }
            r.draft.categoryId == null -> { choosing = Choosing(r.title, r.known, null, kindOf(r.draft.sms.direction)) { save(r, it) }; false }
            else -> save(r, r.draft.categoryId)
        }
    }

    private suspend fun save(r: Review, categoryId: String?): Boolean = when (val result = ledger.saveAsShown(r.id, categoryId)) {
        is SaveResult.Saved -> {
            ReviewNotifier(app).cancel(r.id)
            step = Step("Saved ${r.title}${budgetNote(ledger.budgetOf(result.row))}", result.undo)
            true
        }
        is SaveResult.NeedsCheck -> { opening = Target.Waiting(r.id); false }
        SaveResult.AlreadyDone -> true
    }

    suspend fun skipNow(r: Review): Boolean = lasting {
        step = Step("Skipped ${r.title}", ledger.skip(r.id))
        ReviewNotifier(app).cancel(r.id)
        true
    }

    suspend fun delete(row: TransactionRow): Boolean = lasting {
        step = Step("Deleted ${headline(row.amountPaise, row.direction, row.merchant)}", ledger.delete(row.id))
        true
    }

    fun chooseCategory(row: TransactionRow, known: Known) {
        choosing = Choosing(headline(row.amountPaise, row.direction, row.merchant), known, known.category(row.categoryId)?.id, kindOf(row.direction)) { id ->
            val undo = if (id == row.categoryId) null else ledger.changeCategory(row.id, id)
            if (undo != null) step = Step("${row.merchant ?: rupees(row.amountPaise)} · ${ledger.known().category(id)?.name ?: "No category"}", undo)
        }
    }

    fun chosen(id: String?) = choose { it.choose(id) }
    fun chosenNew(name: String) = choose { it.choose(ledger.category(name, it.kind)) }
    private fun choose(work: suspend (Choosing) -> Unit) {
        val open = choosing ?: return                            // a second tap
        choosing = null
        viewModelScope.launch { work(open) }
    }

    fun undo(step: Step) { viewModelScope.launch { ledger.undo(step.undo) } }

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

    /** Or for a bill that is still to be paid. What could not be read is asked. */
    fun remindAnyway(sms: LeftOut) {
        val received = sms.receivedAt.atZone(ZoneId.systemDefault()).toLocalDate()
        val r = draftReminder(sms.body, received)
        // Still to be paid, you say: without a better day in the message, that is today
        reminding = Reminding(r.copy(dueOn = maxOf(r.dueOn, LocalDate.now()))) { r ->
            ledger.addByHand(r, sms.body, sms.receivedAt)
            (scan as? Scan.Done)?.let { scan = it.copy(result = it.result.copy(leftOut = it.result.leftOut - sms)) }
            message = "Now under Coming up"
        }
    }

    // ---- Coming up -----------------------------------------------------------------------

    override suspend fun paid(due: Due): Boolean = lasting { step = Step("Paid: ${due.title}", ledger.markPaid(due.reminder.id)); true }
    override suspend fun remove(due: Due): Boolean = lasting { step = Step("Removed: ${due.title}", ledger.removeReminder(due.reminder.id)); true }
    override fun open(due: Due) { reminding = Reminding(due.reminder, due) }

    /** The buttons on the form: [work] gets the reminder that is open. */
    private fun closing(work: suspend (Reminding) -> Unit) {
        val open = reminding ?: return                           // a second tap
        reminding = null
        viewModelScope.launch { work(open) }
    }
    fun saveReminder(r: Reminder) = closing { open -> open.keep?.invoke(r) ?: run { step = Step("Changed: ${r.payee?.ifBlank { null } ?: "reminder"}", ledger.changeReminder(r)) } }
    fun markReminder(paid: Boolean) = closing { it.due?.let { d -> if (paid) paid(d) else step = Step("Not paid yet: ${d.title}", ledger.markPaid(d.reminder.id, false)) } }
    fun removeReminder() = closing { it.due?.let { d -> remove(d) } }

    // ---- The list with ticks -------------------------------------------------------------

    private val byHand = mutableStateMapOf<Long, Boolean>()      // what you ticked or unticked; the rest follows from the payment
    private var busy = false

    fun isTicked(r: Review) = r.canBeTicked && (byHand[r.id] ?: (r.doubt == null))
    fun tick(r: Review, on: Boolean) { byHand[r.id] = on }
    fun untickAll(home: Home) = home.waiting.forEach { byHand[it.id] = false }
    fun tickTheSureOnes() = byHand.clear()

    fun saveTicked(ticked: List<Review>) = once {
        val saved = ledger.saveAll(ticked.map { Ticked(it.id, it.draft.categoryId, it.duplicate != null) })
        ticked.forEach { ReviewNotifier(app).cancel(it.id) }
        step = Step("Saved ${counted(saved.count, "payment")}", saved.undo)
    }

    fun skipTicked(ticked: List<Review>) = once {
        val undo = ledger.skipAll(ticked.map { it.id })
        ticked.forEach { ReviewNotifier(app).cancel(it.id) }
        step = Step("Skipped ${counted(ticked.size, "payment")}", undo)
    }

    // ---- Tidying up ------------------------------------------------------------------------

    fun useShorterList() = once { ledger.useShorterList()?.let { step = Step("You have the shorter list", it) } }
    fun keepList() = once { ledger.keepList(); message = "You can still do it under Settings, Categories" }

    /** Two accounts that are one. The one that stays opens. */
    fun merge(from: Method, into: Method) = once {
        val undo = ledger.mergeMethods(from.id ?: return@once, into.id ?: return@once) ?: return@once
        step = Step("${from.name} is part of ${into.name} now", undo)
        account = into.id
    }

    /** What reading the saved SMS again would change. Null while they are being read. */
    var improvements by mutableStateOf<List<Improvement>?>(null); private set
    private val unwanted = mutableStateMapOf<String, Unit>()     // entries you unticked

    private fun readAgain() {
        improvements = null
        unwanted.clear()
        viewModelScope.launch { improvements = ledger.improvements() }
    }
    fun wants(i: Improvement) = i.row.id !in unwanted
    fun want(some: List<Improvement>, on: Boolean) = some.forEach { if (on) unwanted.remove(it.row.id) else unwanted[it.row.id] = Unit }

    fun improve() = once {
        val (made, left) = improvements.orEmpty().partition(::wants)
        if (made.isEmpty()) return@once
        step = Step("Changed ${counted(made.size, "entry", "entries")}", ledger.improve(made.map { it.better }, left.map { it.better }))
        back()
    }

    /** Ignores a second tap while the first one is still being handled. */
    private fun once(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { work() } finally { busy = false } }
    }
}
