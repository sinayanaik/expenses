package io.github.sinayanaik.expenses

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sinayanaik.expenses.alerts.BillAlerts
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.AlertPlans
import io.github.sinayanaik.expenses.core.CardState
import io.github.sinayanaik.expenses.core.Commitment
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.CommitmentState
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.Reason
import io.github.sinayanaik.expenses.core.ReasonType
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.core.draftReminder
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
import io.github.sinayanaik.expenses.ui.CardActions
import io.github.sinayanaik.expenses.ui.DueActions
import io.github.sinayanaik.expenses.ui.asked
import io.github.sinayanaik.expenses.ui.budgetNote
import io.github.sinayanaik.expenses.ui.counted
import io.github.sinayanaik.expenses.ui.shortDate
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
    Home(null), Entries(Home), Cards(Home), Accounts(Home), Stats(Home),                 // the bar at the bottom
    Settings(Home), Scan(Home), Check(Home), Alerts(Cards),
    Sync(Settings), Methods(Settings), Categories(Settings), Rules(Settings), Budgets(Settings), Improve(Settings), Tester(Settings),
}

/** What the list of entries shows. [linked]: you came from a total, so it says which one, and Back leads there. */
data class Look(val period: Period = Period.Month(YearMonth.now()), val filter: Filter = Filter(), val linked: Boolean = false)

/** What the Credit tab shows: everything, a card, one of its bills, one [commitment]: rent, a loan and so on, or with [gaps] every bill that does not add up. */
data class CardPlace(val card: String? = null, val bill: String? = null, val commitment: String? = null, val gaps: Boolean = false)

/** A form on the Credit tab is open. */
sealed interface CardForm {
    /** [bill]: the one to correct, or null for the newest. [made]: the day of an older one that is not there yet. */
    data class Bill(val card: CardState, val bill: Due?, val made: LocalDate? = null) : CardForm
    /** [bill]: what is to be paid, as far as that is known. */
    data class Payment(val card: Method, val bill: Due?) : CardForm
    /** [state]: the one to change, or null for a new one. */
    data class Promise(val form: CommitmentForm, val state: CommitmentState? = null) : CardForm
    /** A payment for a commitment. [more]: money that you borrowed or lent on top. */
    data class Paid(val state: CommitmentState, val more: Boolean) : CardForm
    /** One month of a commitment. */
    data class Month(val due: Due, val of: Commitment) : CardForm
}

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
class MainViewModel(private val app: App) : ViewModel(), DueActions, CardActions {
    private val ledger = app.ledger
    val home: StateFlow<Home?> = ledger.home.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val entries: StateFlow<Entries?> = ledger.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var screen by mutableStateOf(Screen.Home); private set
    private var cameFrom = Screen.Home
    private var lookBefore: Look? = null                         // a total above the list itself was tapped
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
    private var accountOfCard = false                           // opened from the Credit tab, where Back leads again
    var accountMonth by mutableStateOf<YearMonth>(YearMonth.now())
    var place by mutableStateOf(CardPlace()); private set
    private val placesBefore = ArrayDeque<CardPlace>()          // on the Credit tab, for Back
    var cardForm by mutableStateOf<CardForm?>(null); private set
    val alertPlans: StateFlow<AlertPlans?> = ledger.alertPlans.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /** The card or commitment whose reminders are open, or null for those of all of them. */
    var alertsOf by mutableStateOf<String?>(null); private set
    private var alertsUnder = false                             // came there from those of all

    fun show(next: Screen) {
        if (screen == Screen.Scan) scanning?.cancel()
        if (next == Screen.Scan) { scan = Scan.NotYet; scanSince = null }
        if (next == Screen.Check) byHand.clear()
        if (next == Screen.Improve) readAgain()
        cameFrom = next.under ?: Screen.Home
        lookBefore = null
        screen = next
    }

    fun back() = when {
        choosing != null -> choosing = null
        reminding != null -> reminding = null
        cardForm != null -> cardForm = null
        screen == Screen.Accounts && account != null && accountOfCard -> { openAccount(null); show(Screen.Cards) }
        screen == Screen.Accounts && account != null -> account = null
        screen == Screen.Cards && placesBefore.isNotEmpty() -> place = placesBefore.removeLast()
        screen == Screen.Alerts && alertsUnder -> { alertsUnder = false; alertsOf = null }
        screen == Screen.Entries && lookBefore != null -> { look = lookBefore!!; lookBefore = null }
        else -> show(cameFrom)
    }

    fun openAccount(id: String?) { account = id; accountMonth = YearMonth.now(); accountOfCard = false }

    /** From a total to its entries, and Back leads to the total again. */
    override fun see(filter: Filter, of: Period) {
        val from = screen
        if (from == Screen.Entries) lookBefore = lookBefore ?: look else { show(Screen.Entries); cameFrom = from }
        look = Look(of, filter, linked = true)
    }
    fun budgets() { show(Screen.Budgets); cameFrom = Screen.Stats }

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
    /** The day that is filled in, when a bill is missing something. */
    var scanSince by mutableStateOf<LocalDate?>(null); private set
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

    /** On a card that is in the app this is a payment like any other: it also lowers what you owe. When nobody knows how much, it asks. */
    override suspend fun paid(due: Due): Boolean = lasting {
        val promise = due.commitment
        if (promise != null) return@lasting ledger.payOldest(promise.id)?.also { step = Step("Paid${it.due?.let { day -> " for ${shortDate(day)}" }.orEmpty()}: ${promise.name}", it.undo) } != null
        val undo = ledger.payBill(due)
        if (undo != null) step = Step("Paid: ${due.title}", undo) else due.account?.let { cardForm = CardForm.Payment(it, due) }
        undo != null
    }
    override suspend fun remove(due: Due): Boolean = lasting { step = if (due.commitment != null) Step("Skipped: ${due.title}", ledger.skipMonth(due)) else Step("Removed: ${due.title}", ledger.removeBill(due)); true }
    override fun open(due: Due) { val promise = due.commitment; if (promise != null) openCards(CardPlace(commitment = promise.id)) else if (due.cardId != null) openCards(CardPlace(due.cardId, due.reminder.id)) else reminding = Reminding(due.reminder, due) }

    /** The buttons on the form: [work] gets the reminder that is open. */
    private fun closing(work: suspend (Reminding) -> Unit) {
        val open = reminding ?: return                           // a second tap
        reminding = null
        viewModelScope.launch { work(open) }
    }
    fun saveReminder(r: Reminder) = closing { open -> open.keep?.invoke(r) ?: run { step = Step("Changed: ${r.payee?.ifBlank { null } ?: "reminder"}", ledger.changeReminder(r)) } }
    fun markReminder(paid: Boolean) = closing { it.due?.let { d -> if (paid) paid(d) else step = Step("Not paid yet: ${d.title}", ledger.markPaid(d.reminder.id, false)) } }
    fun removeReminder() = closing { it.due?.let { d -> remove(d) } }

    // ---- Credit --------------------------------------------------------------------------

    override fun openCards(to: CardPlace) {
        val from = screen
        if (from == Screen.Cards) placesBefore += place else { placesBefore.clear(); show(Screen.Cards); if (from.ordinal < Screen.Settings.ordinal) cameFrom = from }
        place = to
    }
    /** Everything, as from the bar at the bottom, or [at] a card or commitment, as from an alert. */
    fun startCards(at: CardPlace = CardPlace()) { placesBefore.clear(); choosing = null; reminding = null; cardForm = null; show(Screen.Cards); place = at }

    override fun seeAccount(id: String) { show(Screen.Accounts); openAccount(id); accountOfCard = true }

    override fun enterBill(card: CardState, bill: Due?, made: LocalDate?) { cardForm = CardForm.Bill(card, bill, made) }
    override fun recordPayment(card: CardState) { cardForm = CardForm.Payment(card.card, card.bill) }

    fun saveBill(amount: Long, least: Long?, made: LocalDate, due: LocalDate) = once {
        val open = cardForm as? CardForm.Bill ?: return@once
        cardForm = null
        step = Step("Bill saved", ledger.saveBill(open.card.card.id ?: return@once, open.bill, amount, least, made, due))
        if (open.bill?.estimated == true) leaveBill()                // the one that was worked out is gone
    }

    fun savePayment(amount: Long, day: LocalDate, from: String?) = once {
        val open = cardForm as? CardForm.Payment ?: return@once
        cardForm = null
        step = Step("Payment saved", ledger.payCard(open.card.id ?: return@once, amount, day, from))
    }

    override fun removeBill(bill: Due) = once { step = Step("Bill removed", ledger.removeBill(bill)); leaveBill() }
    override fun notPaidYet(bill: Due) = once { step = Step("Not paid yet", ledger.markPaid(bill.reminder.id, false)) }

    private fun leaveBill() {
        val card = CardPlace(place.card)
        if (placesBefore.lastOrNull() == card) placesBefore.removeLast()
        place = card
    }

    override fun addCommitment(kind: CommitmentKind) = once { cardForm = CardForm.Promise(CommitmentForm.new(kind, ledger.known(), LocalDate.now())) }
    override fun changeCommitment(state: CommitmentState) { cardForm = CardForm.Promise(CommitmentForm.of(state), state) }
    override fun payCommitment(state: CommitmentState, more: Boolean) { cardForm = CardForm.Paid(state, more) }
    override fun changeMonth(due: Due) { due.commitment?.let { cardForm = CardForm.Month(due, it) } }
    override fun openEntry(id: String) { opening = Target.Saved(id) }

    override fun fix(bill: Due, reason: Reason) {
        val card = bill.cardId ?: return
        val id = reason.entry?.id.orEmpty()
        when (reason.type) {
            ReasonType.WAITING -> { show(Screen.Check); cameFrom = Screen.Cards }
            ReasonType.LIMIT -> addMissing(card, reason.paise, minOf(reason.to!!, bill.made!!))
            ReasonType.CHARGES -> saveFees(bill, reason.paise)
            ReasonType.DELETED -> once { step = Step("It is back", ledger.bringBack(id)) }
            ReasonType.ELSEWHERE, ReasonType.NOWHERE -> once { step = Step("Moved to ${bill.title}", ledger.moveEntry(id, card)) }
            ReasonType.TWICE -> once { step = Step("Deleted one", ledger.delete(id)) }
            ReasonType.SENT -> once { step = Step("Payment saved", ledger.payCard(card, reason.entry!!.amountPaise, reason.entry!!.date)) }
            ReasonType.REFUND -> once { step = Step("Refund added", ledger.saveRefund(bill, id)) }
        }
    }
    override fun addMissing(cardId: String, paise: Long, day: LocalDate) { opening = Target.Missing(cardId, paise, day) }
    override fun saveFees(bill: Due, paise: Long) = once { step = Step("Saved as fees and interest", ledger.saveFees(bill, paise)) }
    override fun leaveGaps(bills: List<Due>, leave: Boolean) = once { step = Step(if (!leave) "Counted again" else if (bills.size == 1) "Left as it is" else "Left as they are", ledger.leaveGaps(bills, leave)) }
    override fun scanFrom(day: LocalDate) { show(Screen.Scan); scanSince = day; cameFrom = Screen.Cards }

    fun typed(form: CommitmentForm) { (cardForm as? CardForm.Promise)?.let { cardForm = it.copy(form = form) } }
    fun promiseCategory(name: String) = once { val id = ledger.category(name, "expense"); (cardForm as? CardForm.Promise)?.let { typed(it.form.copy(categoryId = id)) } }

    fun savePromise() = once {
        val open = cardForm as? CardForm.Promise ?: return@once
        cardForm = null
        step = Step("${if (open.state == null) "Added" else "Changed"} ${open.form.name.trim()}", ledger.saveCommitment(open.form, open.state?.commitment?.id))
    }

    fun savePaid(amount: Long, day: LocalDate, method: String?) = once {
        val open = cardForm as? CardForm.Paid ?: return@once
        cardForm = null
        step = Step(if (open.more) "Saved" else "Payment saved", ledger.payCommitment(open.state.commitment.id, amount, day, method, open.more))
    }

    /** What you said about one month. */
    private fun month(text: String, work: suspend (Due) -> Undo) = once {
        val open = cardForm as? CardForm.Month ?: return@once
        cardForm = null
        step = Step("$text: ${open.of.name}", work(open.due))
    }
    fun saveMonth(amount: Long, due: LocalDate) = month("Changed") { ledger.saveMonth(it, amount, due) }
    fun skipMonth() = month("Skipped", ledger::skipMonth)
    fun markMonth(paid: Boolean) = month(if (paid) "Paid" else "Not paid yet") { ledger.markMonth(it, paid) }

    override fun settle(state: CommitmentState, done: Boolean) = once { step = Step("${if (done) "Settled" else "Open again"}: ${state.commitment.name}", ledger.settle(state.commitment.id, done)) }
    override fun removeCommitment(state: CommitmentState) = once {
        step = Step("Removed ${state.commitment.name}", ledger.removeCommitment(state.commitment.id))
        place = placesBefore.removeLastOrNull() ?: CardPlace()       // it is gone
    }

    override fun openAlerts(of: String?) {
        alertsUnder = screen == Screen.Alerts
        alertsOf = of
        if (!alertsUnder) show(Screen.Alerts)
    }

    fun setAlertPlan(of: String?, plan: AlertPlan?) { viewModelScope.launch { ledger.setAlertPlan(of, plan); BillAlerts(app).check() } }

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
