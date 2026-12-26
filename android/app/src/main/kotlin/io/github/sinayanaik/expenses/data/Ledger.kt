package io.github.sinayanaik.expenses.data

import androidx.room.withTransaction
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.AlertPlans
import io.github.sinayanaik.expenses.core.Better
import io.github.sinayanaik.expenses.core.BudgetUse
import io.github.sinayanaik.expenses.core.CARD_BILL
import io.github.sinayanaik.expenses.core.CASHBACK
import io.github.sinayanaik.expenses.core.CHARGES
import io.github.sinayanaik.expenses.core.Cards
import io.github.sinayanaik.expenses.core.Category
import io.github.sinayanaik.expenses.core.Commitment
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.CommitmentState
import io.github.sinayanaik.expenses.core.Draft
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.DueState
import io.github.sinayanaik.expenses.core.EVERYTHING
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Flows
import io.github.sinayanaik.expenses.core.FromSms
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.LENDING
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Money
import io.github.sinayanaik.expenses.core.PastEntry
import io.github.sinayanaik.expenses.core.REFUNDS
import io.github.sinayanaik.expenses.core.Receipt
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.core.Rule
import io.github.sinayanaik.expenses.core.STARTER_CATEGORIES
import io.github.sinayanaik.expenses.core.Trace
import io.github.sinayanaik.expenses.core.addTag
import io.github.sinayanaik.expenses.core.Waiting
import io.github.sinayanaik.expenses.core.alreadyAsked
import io.github.sinayanaik.expenses.core.asMessage
import io.github.sinayanaik.expenses.core.balanceOf
import io.github.sinayanaik.expenses.core.betterEntry
import io.github.sinayanaik.expenses.core.budgetUse
import io.github.sinayanaik.expenses.core.cardsOf
import io.github.sinayanaik.expenses.core.collapseSpaces
import io.github.sinayanaik.expenses.core.countsFrom
import io.github.sinayanaik.expenses.core.draftFromSms
import io.github.sinayanaik.expenses.core.entriesOf
import io.github.sinayanaik.expenses.core.fingerprint
import io.github.sinayanaik.expenses.core.flows
import io.github.sinayanaik.expenses.core.goesOn
import io.github.sinayanaik.expenses.core.hasRole
import io.github.sinayanaik.expenses.core.headline
import io.github.sinayanaik.expenses.core.isSpending
import io.github.sinayanaik.expenses.core.mayHaveBalance
import io.github.sinayanaik.expenses.core.maybeSame
import io.github.sinayanaik.expenses.core.merchantKey
import io.github.sinayanaik.expenses.core.mergedMethod
import io.github.sinayanaik.expenses.core.newerWords
import io.github.sinayanaik.expenses.core.overview
import io.github.sinayanaik.expenses.core.parsePaise
import io.github.sinayanaik.expenses.core.parseSms
import io.github.sinayanaik.expenses.core.paymentNumber
import io.github.sinayanaik.expenses.core.plainAmount
import io.github.sinayanaik.expenses.core.readReminder
import io.github.sinayanaik.expenses.core.reminderKey
import io.github.sinayanaik.expenses.core.ruleKey
import io.github.sinayanaik.expenses.core.shorterList
import io.github.sinayanaik.expenses.core.splitMessages
import io.github.sinayanaik.expenses.core.stableId
import io.github.sinayanaik.expenses.core.surelySame
import io.github.sinayanaik.expenses.core.takenBack
import io.github.sinayanaik.expenses.core.toldByEntries
import io.github.sinayanaik.expenses.core.trace
import io.github.sinayanaik.expenses.core.transactionKey
import io.github.sinayanaik.expenses.core.wrongRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs

/**
 * A waiting SMS, read and compared with what is already known. [duplicate]: it says the same as another one.
 * [lookalike]: only the amount and the day are the same, which can be one payment told twice, or two payments.
 */
data class Review(val id: Long, val receivedAt: Instant, val draft: Draft, val duplicate: Duplicate?, val lookalike: Duplicate?, val known: Known) {
    val title get() = headline(draft.sms.amountPaise, draft.sms.direction, draft.sms.merchant)
}

/** What a payment looks the same as. [savedId] is null when the other one is still waiting too. [sure]: both name the same payment number. */
data class Duplicate(val title: String, val date: LocalDate, val savedId: String?, val sure: Boolean = false)

/** [have] and [owe] are what your accounts add up to, and [owe] also has what you promised to pay. Null as long as nothing is known about it. */
data class Home(val waiting: List<Review>, val recent: List<TransactionRow>, val known: Known, val month: ThisMonth, val have: Long? = null, val owe: Long? = null,
    /** Whether to offer the shorter list of categories. */
    val offerShortList: Boolean = false,
    /** Every bill and autopay, what you owe on each card, and what you promised to pay. */
    val cards: Cards = Cards()) {
    /** The next one first, also those that are paid. */
    val due get() = cards.due
}

/** [budgets]: only those that are set. */
data class ThisMonth(val month: YearMonth, val sums: Flows, val budgets: List<BudgetUse>) {
    val spentPaise get() = sums.spent
}

/** Every saved entry, newest day first. [money] is the same list, as the sums and filters need it. */
data class Entries(val rows: List<TransactionRow>, val known: Known, val budgets: Map<String, Long> = emptyMap(), val cards: Cards = Cards()) {
    val due get() = cards.due
    val money: List<Money> = rows.map { it.toMoney() }
}

fun TransactionRow.toMoney() = Money(amountPaise, direction, LocalDate.parse(occurredOn), merchant, merchantKey, categoryId, paymentMethodId, tags,
    addedAt = runCatching { Instant.parse(createdAt) }.getOrNull(), id, refNo, rawSms, fromSms = source == "sms", commitmentId = commitmentId)

internal fun MethodRow.toCore() = Method(id, name, type, bank, last4, keywords, isDefault, archived, balancePaise = balancePaise, balanceAt = balanceAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    limitPaise = limitPaise, billDay = billDay, paysFrom = paysFrom, dueDay = dueDay, dueAfter = dueAfter, limitFrom = limitFrom, payLater = payLater == true)
/** What a category is for, Cashback or card bills, is in its icon: no app shows icons, and it stays when you rename the category. */
private fun CategoryRow.toCore() = Category(id, name, kind, sortOrder, role = icon)

internal fun ReminderRow.toCore() = Reminder(kind, payee, payeeKey, amountPaise, minPaise, LocalDate.parse(dueOn), bank, last4, rawSms, id = id,
    doneAt = doneAt?.let { runCatching { Instant.parse(it) }.getOrNull() }, createdAt = runCatching { Instant.parse(createdAt) }.getOrNull(), deleted = deletedAt != null,
    methodId = paymentMethodId, billedOn = billedOn?.let(LocalDate::parse), commitmentId = commitmentId, gapOkPaise = gapOkPaise)

internal fun CommitmentRow.toCore() = Commitment(CommitmentKind.of(kind), name, amountPaise, startsOn?.let(LocalDate::parse), payee, payeeKey, pricePaise, every, dueDay, times, timesAll,
    countsFrom?.let { runCatching { Instant.parse(it) }.getOrNull() }, madeOn?.let(LocalDate::parse), paymentMethodId, categoryId, doneAt?.let { runCatching { Instant.parse(it) }.getOrNull() }, id, deletedAt != null)

/** What Settings lists. */
data class Lists(val methods: List<MethodRow>, val categories: List<CategoryRow>, val rules: List<RuleRow>, val known: Known, val budgets: Map<String, Long>, val keepSms: Boolean,
    /** What each account has, or what you owe on it, now. Only those whose balance you entered, or the bank told in an SMS. */
    val balances: Map<String, Long> = emptyMap())

/** A payment SMS from the phone's inbox. */
data class FoundSms(val body: String, val receivedAt: Instant)
/** [repeats]: SMS that tell about one of these payments again, in other words. */
data class Added(val new: Int, val alreadyHere: Int, val repeats: Int = 0)

/** A ticked payment as the list showed it: with this category, and with or without a duplicate warning. */
data class Ticked(val id: Long, val categoryId: String?, val shownAsDuplicate: Boolean)

/** What is being edited: exactly one of these. */
sealed interface Target {
    data class Waiting(val id: Long) : Target
    data class Saved(val id: String) : Target
    data object Manual : Target
    /** A new entry on a card, for what its bill has and the entries do not: [paise] is less than 0 for money that came back. */
    data class Missing(val cardId: String, val paise: Long, val day: LocalDate) : Target
}

/**
 * How things were before a step, to take it back with [Ledger.undo]. Only in memory: the text of a skipped SMS is
 * erased from the phone at once, and stays readable only as long as the message with the Undo button.
 */
class Undo internal constructor(internal val sms: List<PendingSms> = emptyList(), internal val entries: Map<String, TransactionRow?> = emptyMap(), internal val rules: Map<String, RuleRow?> = emptyMap(),
    internal val categories: Map<String, CategoryRow> = emptyMap(), internal val methods: Map<String, MethodRow> = emptyMap(), internal val meta: Map<String, String?> = emptyMap(),
    internal val reminders: Map<String, ReminderRow?> = emptyMap(), internal val commitments: Map<String, CommitmentRow?> = emptyMap()) {
    /** This step and the one after it. What was there before the first counts. */
    operator fun plus(next: Undo) = Undo(sms + next.sms, next.entries + entries, next.rules + rules, next.categories + categories, next.methods + methods, next.meta + meta, next.reminders + reminders, next.commitments + commitments)
}

/** A saved entry, and how it would be if its SMS were read now. */
data class Improvement(val row: TransactionRow, val better: Better)

/** What pasted or shared text held: payments that now wait for you, and reminders that are under "Coming up". */
data class Pasted(val payments: List<Review>, val reminders: List<Reminder> = emptyList())

/** What was saved for a month of rent or a loan. [due]: the month, which is always the oldest one that is not paid. */
data class PaidFor(val due: LocalDate?, val amountPaise: Long, val undo: Undo)

/** Several payments saved in one go. */
data class SavedAll(val count: Int, val undo: Undo)

sealed interface SaveResult {
    data class Saved(val row: TransactionRow, val undo: Undo) : SaveResult
    /** Nothing was saved: it looks like a payment you already have, and you have not been asked yet. */
    data class NeedsCheck(val duplicate: Duplicate) : SaveResult
    /** Saved or skipped before, e.g. by a double tap. */
    data object AlreadyDone : SaveResult
}

internal const val STARTER_CARD = ":pm:sbi-cc-1046"

/** Also as the server writes it, with an offset. */
private fun at(text: String?): Instant? = text?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
private fun Instant.day(): LocalDate = atZone(ZoneId.systemDefault()).toLocalDate()

/**
 * Everything that reads or changes entries. A port of saveRow, saveStable (js/db.js), ensureSeed (js/seed.js) and
 * save, learn, methodByName, findDuplicate (js/ui/add.js). Each public function is one step: it happens fully or not at all.
 */
class Ledger(private val db: Db, private val now: () -> Instant = Instant::now) {
    private val dao = db.dao()
    /** The account id, or "local" until the first sync with an account. Ids that are the same on every device start with it. */
    private suspend fun owner() = dao.meta(USER) ?: LOCAL

    // ---- Reading -------------------------------------------------------------------

    /** Emits now and after every change, but not when only the time of the last sync or of the next alarm is noted down: everything would be worked out again for nothing. */
    private fun <T> watch(read: suspend () -> T): Flow<T> = combine(
        db.invalidationTracker.createFlow("pending_sms", "transactions", "categories", "payment_methods", "merchant_rules", "reminders", "commitments"),
        dao.settings().distinctUntilChanged(),
    ) { _, _ -> }.conflate().map { read() }

    val home: Flow<Home> = watch { home() }
    val entries: Flow<Entries> = watch { entries() }
    val lists: Flow<Lists> = watch { lists() }

    suspend fun home(): Home = db.withTransaction {
        val rows = dao.transactions()
        val known = known(rows)
        val month = thisMonth(rows, known)
        val money = rows.map { it.toMoney() }
        val cards = cards(known, money)
        val accounts = if (!mayHaveBalance(known.allMethods) && cards.cards.all { it.counts == null } && cards.totals.promised == null) null       // a bill alone also tells what you owe
            else overview(known.allMethods, known, money, month.month, now().day(), ZoneId.systemDefault(), cards.cards, cards.totals.promised)
        Home(waiting(rows, known), dao.newestTransactions(RECENT), known,
            month, accounts?.have, accounts?.owe, offerShortList = dao.meta(SHORT_LIST) != "no" && shorterList(known.categories) != null, cards = cards)
    }

    private suspend fun waiting(rows: List<TransactionRow>, known: Known): List<Review> {
        // The same amount is all that is compared, so that hundreds of them stay quick
        val waiting = dao.waiting().map { Read(it, known) }
        val saved = if (waiting.isEmpty()) emptyMap() else rows.map { it to it.trace(known) }.groupBy { it.second.amountPaise }
        val others = waiting.groupBy { it.trace.amountPaise }
        return waiting.map { compare(it, saved[it.trace.amountPaise].orEmpty(), others.getValue(it.trace.amountPaise), known) }
    }

    /** With the bills that you removed: the app must not work those out again. [deleted] and [waiting] are only to say why a bill is off. */
    private suspend fun cards(known: Known, money: List<Money>, deleted: List<Money> = emptyList(), waiting: List<Waiting> = emptyList()): Cards =
        cardsOf(dao.everyReminder().map { it.toCore() }, money, known, now().day(), ZoneId.systemDefault(), dao.everyCommitment().map { it.toCore() }, deleted, waiting)

    /** The same, and what a bill that does not add up may have. What waits is read only when there is one: that takes a moment. */
    private suspend fun cardsWithReasons(known: Known, rows: List<TransactionRow>): Cards {
        val money = rows.map { it.toMoney() }
        val deleted = dao.deletedTransactions().filter { t -> at(t.deletedAt)?.let { takenBack(at(t.createdAt), it) } != true }.map { it.toMoney() }
        val cards = cards(known, money, deleted)
        if (cards.cards.none { c -> c.bills.any { it.gap?.ok == false } }) return cards
        val waiting = waiting(rows, known).filter { it.duplicate == null }.mapNotNull { r -> r.draft.sms.amountPaise?.let { Waiting(r.draft.date, r.draft.sms.direction, it, r.draft.methodId) } }
        return if (waiting.isEmpty()) cards else cards(known, money, deleted, waiting)
    }

    /** Every bill as it is now, also for the alerts. */
    suspend fun cards(): Cards = db.withTransaction { dao.transactions().let { rows -> cards(known(rows), rows.map { it.toMoney() }) } }

    private suspend fun thisMonth(rows: List<TransactionRow>, known: Known): ThisMonth {
        val month = YearMonth.from(now().day())
        val money = rows.filter { it.occurredOn.startsWith("$month-") }.map { it.toMoney() }
        return ThisMonth(month, flows(money, known), budgetUse(budgets(), money, known, month))
    }

    /** Of this month's budgets that the entry counts towards (its category's and the one for everything), the one with least room. */
    suspend fun budgetOf(row: TransactionRow): BudgetUse? = db.withTransaction {
        if (budgets().isEmpty()) return@withTransaction null
        val rows = dao.transactions()
        val known = known(rows)
        if (!isSpending(row.toMoney(), known)) return@withTransaction null
        thisMonth(rows, known).takeIf { row.occurredOn.startsWith("${it.month}-") }?.budgets
            ?.filter { it.key == row.categoryId || it.key == EVERYTHING }?.maxByOrNull { it.spentPaise.toDouble() / it.limitPaise }
    }

    suspend fun entries(): Entries = db.withTransaction {
        val all = dao.transactions()
        val known = known(all)
        val rows = all.sortedWith(compareByDescending<TransactionRow> { it.occurredOn }.thenByDescending { it.createdAt })
        Entries(rows, known, budgets(), cardsWithReasons(known, rows))
    }

    suspend fun known(): Known = db.withTransaction { known(dao.transactions()) }

    /** [rows]: every saved entry. Who has read them already need not read them again: they are by far the most there is. */
    private suspend fun known(rows: List<TransactionRow>): Known {
        ensureSeed()
        return Known(
            methods = dao.methods().map { it.toCore() },
            categories = dao.categories().map { it.toCore() },
            rules = dao.rules().map { Rule(it.merchantKey, it.categoryId, it.paymentMethodId) },
            entries = rows.map { PastEntry(it.id, it.categoryId, it.paymentMethodId, it.merchantKey, it.tags, it.occurredOn, it.createdAt, direction = it.direction, refNo = it.refNo, sms = it.rawSms) },
            commitments = dao.commitments().map { it.toCore() },
        )
    }

    suspend fun lists(): Lists = db.withTransaction {
        val rows = dao.transactions()
        val known = known(rows)
        Lists(dao.methods(), dao.categories().sortedWith(compareBy<CategoryRow> { it.sortOrder }.thenBy { it.name.lowercase() }), dao.rules().sortedBy { it.merchantKey },
            known, budgets(), keepSms(), balances(rows, known))
    }

    private suspend fun balances(rows: List<TransactionRow>, known: Known): Map<String, Long> {
        val methods = known.allMethods
        val money = rows.map { it.toMoney() }
        val cards = cards(known, money).cards.associateBy { it.card.id }
        return methods.mapNotNull { m -> (cards[m.id].let { c -> if (c != null) c.owed else balanceOf(m, entriesOf(m, methods, money), ZoneId.systemDefault()) })?.let { m.id!! to it } }.toMap()
    }

    /** Null when it was saved or skipped in the meantime. */
    suspend fun review(id: Long): Review? = db.withTransaction { dao.waiting(id)?.let { review(it, known()) } }

    suspend fun entry(id: String): TransactionRow? = dao.transaction(id)?.takeIf { it.deletedAt == null }

    private class Read(val sms: PendingSms, known: Known) {
        val at: Instant = Instant.ofEpochMilli(sms.receivedAt)
        val draft = draftFromSms(sms.body!!, at.day(), known, sms.beside())
        val trace = draft.sms.trace(at.day())
        fun asDuplicate(of: Trace) = Duplicate(headline(draft.sms.amountPaise, draft.sms.direction, draft.sms.merchant), draft.date, null, surelySame(of, trace))
    }

    private suspend fun review(sms: PendingSms, known: Known): Review {
        val read = Read(sms, known)
        val amount = read.trace.amountPaise
        val inWords = amount?.let(::plainAmount).orEmpty()
        return compare(read, dao.withAmount(amount, inWords).map { it to it.trace(known) }, dao.waitingWithAmount(inWords).map { Read(it, known) }, known)
    }

    /** [saved] and [waiting] have at least everything with the same amount. */
    private suspend fun compare(it: Read, saved: List<Pair<TransactionRow, Trace>>, waiting: List<Read>, known: Known): Review {
        fun TransactionRow.asDuplicate() = Duplicate(headline(amountPaise, direction, merchant), LocalDate.parse(occurredOn), id, surelySame(it.trace, trace(known)))
        val earlier = waiting.filter { o -> o.sms.id < it.sms.id }.sortedBy { o -> o.sms.id }
        val duplicate = dao.withFingerprint(it.draft.fingerprint)?.takeIf { row -> row.saidDirection() == it.trace.direction }?.asDuplicate()
            ?: saved.firstOrNull { (_, trace) -> surelySame(it.trace, trace) }?.first?.asDuplicate()
            ?: earlier.firstOrNull { o -> (o.draft.fingerprint == it.draft.fingerprint && o.trace.direction == it.trace.direction) || surelySame(it.trace, o.trace) }?.asDuplicate(it.trace)
        val lookalike = if (duplicate != null) null
            else saved.firstOrNull { (_, trace) -> maybeSame(it.trace, trace) }?.first?.asDuplicate()
                ?: waiting.firstOrNull { o -> o.sms.id != it.sms.id && maybeSame(it.trace, o.trace) }?.asDuplicate(it.trace)
        return Review(it.sms.id, it.at, it.draft, duplicate, lookalike, known)
    }

    /** A refund can have its payment's number, and so its fingerprint. So the direction counts too: that of the SMS, not what you made of it. */
    private fun TransactionRow.saidDirection() = rawSms?.let(::parseSms)?.direction ?: direction

    /** What its SMS said, also when you changed the entry since. */
    private fun TransactionRow.trace(known: Known? = null): Trace {
        val said = fingerprint?.split('|').orEmpty()             // date | amount | last4 | ref or merchant
        return Trace(said.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let(::parsePaise) ?: amountPaise, direction,
            runCatching { LocalDate.parse(said.first()) }.getOrElse { LocalDate.parse(occurredOn) }, paymentNumber(refNo, rawSms), merchantKey, cardBill = known?.category(categoryId).hasRole(CARD_BILL),
            promised = source == "manual" && commitmentId != null)
    }

    // ---- SMS waiting for you ---------------------------------------------------------

    /** Keeps a payment SMS until you save or skip it. */
    suspend fun addWaiting(body: String, receivedAt: Instant = now()): Review = db.withTransaction {
        val row = FoundSms(body, receivedAt).row()
        review(row.copy(id = dao.add(row)), known())
    }

    /** The same for an SMS that just arrived. Null when it is surely about a payment that is here already: no need to ask twice. */
    suspend fun addArrived(body: String, receivedAt: Instant = now()): Review? = db.withTransaction {
        val review = addWaiting(body, receivedAt)
        if (review.duplicate?.sure != true) return@withTransaction review
        dao.finish(review.id)
        null
    }

    private fun FoundSms.row() = PendingSms(body = body, bodyHash = hash(body), receivedAt = receivedAt.toEpochMilli(), fingerprint = fingerprint(parseSms(body, receivedAt.day())))

    /** A receipt that was shared as an image. The same one again gives the card that is waiting already. */
    suspend fun addReceipt(r: Receipt): Review = db.withTransaction {
        val known = known()
        val row = FoundSms(r.asMessage(known.methods, now().day()), now()).row().copy(payee = r.payee.orEmpty(), note = r.note, doubt = r.doubt)
        val here = dao.waiting().firstOrNull { r.ref != null && it.bodyHash == row.bodyHash } ?: row.copy(id = dao.add(row))
        review(here, known)
    }

    /** Pasted or shared text: one or many SMS. */
    suspend fun addText(text: String): Pasted = db.withTransaction {
        val clean = text.trim().take(MAX_TEXT)
        val messages = splitMessages(clean).ifEmpty { listOf(clean) }.filter { it.isNotEmpty() }
        // Pasting one again brings it back, also when you removed it
        val (reminders, payments) = messages.map { it to readReminder(it, now().day()) }.partition { it.second != null }
        Pasted(payments.map { addWaiting(it.first) }, reminders.mapNotNull { (_, r) -> r?.also { addReminder(it, again = true) } })
    }

    /**
     * Keeps payments from the inbox, except those that are here already: saved, skipped or waiting. The same text twice
     * in the inbox (two equal fares on one day) is two payments, so what counts is how often it is here. But when it
     * names a payment number, or another message names the same one, it is one payment.
     * With [again], those that were skipped or whose entry was deleted wait once more.
     */
    suspend fun addFound(found: List<FoundSms>, again: Boolean = false): Added = db.withTransaction {
        fun FoundSms.trace() = parseSms(body, receivedAt.day()).trace(receivedAt.day())
        val here = dao.everySms().groupBy { it.bodyHash }
        val seen = mutableListOf<Pair<PendingSms, FoundSms>>()
        val unseen = mutableListOf<FoundSms>()
        val back = mutableListOf<Pair<PendingSms, FoundSms>>()
        // Saved on another device, or read from a backup: the entry is here, but this phone never had the SMS waiting
        val savedTexts = dao.transactions().mapNotNull { it.rawSms }.groupingBy(::hash).eachCount()
        for ((hash, same) in found.sortedBy { it.receivedAt }.groupBy { hash(it.body) }) {
            val left = same.toMutableList()
            val pairs = here[hash].orEmpty().mapNotNull { old ->
                left.minByOrNull { abs(it.receivedAt.toEpochMilli() - old.receivedAt) }?.let { left.remove(it); old to it }
            }
            val finished = if (again) pairs.filter { (old, _) -> old.body == null } else emptyList()
            val gone = if (finished.isEmpty()) emptyList() else finished.drop(dao.savedFrom(same.first().row().fingerprint!!).count { it.saidDirection() == same.first().trace().direction })
            val elsewhere = left.take(((savedTexts[hash] ?: 0) - here[hash].orEmpty().size).coerceAtLeast(0))
            back += gone; seen += pairs - gone.toSet(); unseen += left.drop(elsewhere.size)
        }

        val told = mutableMapOf<String, MutableList<Trace>>()    // by payment number
        fun tell(trace: Trace) { trace.ref?.let { told.getOrPut(it) { mutableListOf() } += trace } }
        dao.transactions().forEach { tell(it.trace()) }
        here.values.flatten().forEach { sms -> sms.body?.let { tell(FoundSms(it, Instant.ofEpochMilli(sms.receivedAt)).trace()) } }
        seen.forEach { (_, sms) -> tell(sms.trace()) }

        var new = 0
        var repeats = 0
        // Of two messages about one payment, the one that names the card or account is worth more. Otherwise oldest first:
        // of two that look the same, the later one is the possible duplicate.
        val (withAccount, without) = (unseen.map { null to it } + back).sortedBy { (_, sms) -> sms.receivedAt }.partition { (_, sms) -> parseSms(sms.body).last4 != null }
        for ((old, sms) in withAccount + without) {
            val trace = sms.trace()
            if (told[trace.ref].orEmpty().any { surelySame(it, trace) }) { repeats++; continue }
            if (old == null) dao.add(sms.row()) else dao.change(sms.row().copy(id = old.id))
            tell(trace)
            new++
        }
        Added(new, found.size - new - repeats, repeats)
    }

    /** Whether this text is or was here, waiting, saved or skipped. */
    suspend fun seenBefore(): (String) -> Boolean {
        val here = dao.everySms().mapTo(HashSet()) { it.bodyHash } + dao.transactions().mapNotNull { it.rawSms?.let(::hash) } + dao.everyReminder().mapNotNull { it.rawSms?.let(::hash) }
        return { hash(it) in here }
    }

    suspend fun skip(id: Long): Undo = skipAll(listOf(id))
    suspend fun skipAll(ids: Collection<Long>): Undo = db.withTransaction {
        Undo(sms = ids.mapNotNull { dao.waiting(it) }).also { ids.forEach { id -> dao.finish(id) } }
    }

    private fun hash(body: String) = stableId(":sms:${body.collapseSpaces()}")

    // ---- Saving ----------------------------------------------------------------------

    /** The one-tap save on the banner, with the category that was shown there. */
    suspend fun saveAsShown(id: Long, categoryId: String?): SaveResult = db.withTransaction { saveAsShown(id, categoryId, false, known()) }

    private suspend fun saveAsShown(id: Long, categoryId: String?, evenIfDuplicate: Boolean, known: Known): SaveResult {
        val review = dao.waiting(id)?.let { review(it, known) } ?: return SaveResult.AlreadyDone
        val form = EntryForm.of(review.draft).let { if (categoryId == null || categoryId == it.categoryId) it else it.withCategory(categoryId) }
        return save(Target.Waiting(id), form, evenIfDuplicate, known)
    }

    /** Saves the ticked payments, oldest first. One that has become a duplicate since the list was shown stays. [SavedAll.count] says how many were saved. */
    suspend fun saveAll(ticked: List<Ticked>): SavedAll = db.withTransaction {
        // Read once: what one save adds, a card or a rule, is looked up again where it matters
        val known = known()
        ticked.sortedBy { it.id }.mapNotNull { saveAsShown(it.id, it.categoryId, it.shownAsDuplicate, known) as? SaveResult.Saved }
            .let { saved -> SavedAll(saved.size, saved.fold(Undo()) { all, one -> all + one.undo }) }
    }

    /** [form] must have an amount. [evenIfDuplicate] is the answer to a [SaveResult.NeedsCheck]. */
    suspend fun save(target: Target, form: EntryForm, evenIfDuplicate: Boolean = false): SaveResult = db.withTransaction { save(target, form, evenIfDuplicate, known()) }

    private suspend fun save(target: Target, form: EntryForm, evenIfDuplicate: Boolean, known: Known): SaveResult {
        val amount = requireNotNull(form.amountPaise) { "No amount" }
        val waiting = (target as? Target.Waiting)?.let { dao.waiting(it.id) ?: return SaveResult.AlreadyDone }
        val saved = (target as? Target.Saved)?.let { entry(it.id) ?: return SaveResult.AlreadyDone }

        val review = waiting?.let { review(it, known) }
        if (review?.duplicate != null && !evenIfDuplicate) return SaveResult.NeedsCheck(review.duplicate)

        // A payment with the fingerprint of a saved one gets its own, so both are kept. One that looks like another
        // waiting SMS keeps it, so that the other one is then known to be a duplicate.
        val fingerprint = review?.draft?.fingerprint?.let { if (dao.withFingerprint(it) == null) it else "$it#${UUID.randomUUID().toString().take(8)}" }
        val key = fingerprint?.let(::transactionKey)
        val id = saved?.id ?: key?.let { stableId(owner() + it) } ?: UUID.randomUUID().toString()
        val before = saved ?: dao.transaction(id)                // may be there, deleted
        val sms = review?.draft?.sms
        val row = TransactionRow(
            id = id,
            amountPaise = amount,
            direction = form.direction,
            occurredOn = form.date.toString(),
            merchant = form.merchantName,
            merchantKey = merchantKey(form.merchantName),
            paymentMethodId = if (form.useNewMethod && form.newMethod != null) saveNewMethod(form.newMethod!!) else form.methodId?.let { idNow(it) },
            categoryId = form.categoryId?.let { idNow(it) },
            notes = form.notes.trim().ifEmpty { null },
            tags = form.allTags,
            source = saved?.source ?: if (sms == null) "manual" else "sms",
            rawSms = if (sms == null) saved?.rawSms else sms.raw.takeIf { keepSms() },
            refNo = if (sms == null) saved?.refNo else sms.ref,
            fingerprint = saved?.fingerprint ?: fingerprint,
            createdAt = before?.createdAt ?: ISO_MILLIS.format(now()),
            sync = Sync.edited(before?.sync, key),
            commitmentId = form.commitmentId,
        )
        dao.put(row)
        if (key != null) rememberLocalRows()
        val rules = learn(row, form.suggestedCategoryId)
        waiting?.let { dao.finish(it.id) }
        return SaveResult.Saved(row, Undo(listOfNotNull(waiting), mapOf(id to before), rules, commitments = learnPayee(row, before)))
    }

    /** You said that this SMS is the rent: next month its name is enough. */
    private suspend fun learnPayee(tx: TransactionRow, before: TransactionRow?): Map<String, CommitmentRow?> {
        val was = before?.takeIf { it.deletedAt == null }?.commitmentId                 // undone, and now saved again
        if (tx.commitmentId == null || tx.commitmentId == was || tx.source != "sms" || tx.direction != "debit" || tx.merchantKey.isNullOrEmpty()) return emptyMap()
        val c = dao.commitment(tx.commitmentId)?.takeIf { CommitmentKind.of(it.kind).isRegular && it.payeeKey != tx.merchantKey } ?: return emptyMap()
        dao.put(c.copy(payee = tx.merchant, payeeKey = tx.merchantKey, sync = Sync.edited(c.sync)))
        return mapOf(c.id to c)
    }

    /** Another category for a saved entry, as if you had changed it on its card. Null when the entry is gone. */
    suspend fun changeCategory(id: String, categoryId: String?): Undo? = db.withTransaction {
        val before = entry(id) ?: return@withTransaction null
        val row = before.copy(categoryId = categoryId, sync = Sync.edited(before.sync))
        dao.put(row)
        Undo(entries = mapOf(id to before), rules = learn(row, before.categoryId))
    }

    suspend fun delete(id: String): Undo = db.withTransaction {
        val before = entry(id) ?: return@withTransaction Undo()
        dao.put(before.copy(deletedAt = ISO_MILLIS.format(now()), sync = Sync.edited(before.sync)))
        Undo(entries = mapOf(id to before))
    }

    /** Everything as it was before the step: the SMS waits again, the entry and what was learned from it are as they were. */
    suspend fun undo(step: Undo) = db.withTransaction {
        val gone = ISO_MILLIS.format(now())
        for (sms in step.sms) dao.change(sms)
        // The other devices may have heard of it, so this is another edit and not a step back in the counting
        for ((id, before) in step.entries) dao.transaction(id)?.let { dao.put((before ?: it.copy(deletedAt = gone)).copy(sync = Sync.edited(it.sync))) }
        for ((id, before) in step.rules) dao.rule(id)?.let { dao.put((before ?: it.copy(deletedAt = gone)).copy(sync = Sync.edited(it.sync))) }
        for ((id, before) in step.categories) dao.category(id)?.let { dao.put(before.copy(sync = Sync.edited(it.sync))) }
        for ((id, before) in step.methods) dao.method(id)?.let { dao.put(before.copy(sync = Sync.edited(it.sync))) }
        for ((id, before) in step.reminders) dao.reminder(id)?.let { dao.put((before ?: it.copy(deletedAt = gone)).copy(sync = Sync.edited(it.sync))) }
        for ((id, before) in step.commitments) dao.commitment(id)?.let { dao.put((before ?: it.copy(deletedAt = gone)).copy(sync = Sync.edited(it.sync))) }
        for ((key, before) in step.meta) if (before == null) dao.dropMeta(key) else dao.put(MetaRow(key, before))
    }

    /** A merchant's category and method are remembered, so its next SMS is filled in. Returns the rule as it was, if it changed. */
    private suspend fun learn(tx: TransactionRow, suggestedCategoryId: String?): Map<String, RuleRow?> {
        val merchant = tx.merchantKey?.let { ruleKey(it, tx.direction) } ?: return emptyMap()      // money in and money out are learned apart
        if (tx.categoryId == null) return emptyMap()
        // Cashback from a shop says nothing about the next purchase there, nor money you lent about the next payment to that friend
        val category = dao.category(tx.categoryId)?.toCore()
        if (listOf(CASHBACK, REFUNDS, LENDING).any { category.hasRole(it) }) return emptyMap()
        val key = ":rule:$merchant"
        val id = stableId(owner() + key)
        val rule = dao.rules().firstOrNull { it.merchantKey == merchant }
        val nothingNew = rule != null && rule.categoryId == tx.categoryId && tx.categoryId == suggestedCategoryId &&
            (tx.paymentMethodId == null || rule.paymentMethodId == tx.paymentMethodId)
        if (nothingNew) return emptyMap()
        val before = dao.rule(id)
        dao.put(RuleRow(id, merchant, tx.categoryId, tx.paymentMethodId ?: rule?.paymentMethodId, (rule?.hits ?: 0) + 1, sync = Sync.edited(before?.sync, key)))
        rememberLocalRows()
        return mapOf(id to before)
    }

    // ---- Categories, payment methods and rules --------------------------------------------

    /** The category with that name, added if there is none. */
    suspend fun category(name: String, kind: String): String = db.withTransaction {
        ensureSeed()
        val clean = name.collapseSpaces().trim()
        val all = dao.categories()
        all.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.id
            ?: CategoryRow(UUID.randomUUID().toString(), clean, kind, sortOrder = all.size, sync = Sync.edited(null)).also { dao.put(it) }.id
    }

    /** The payment method with that name, added if there is none: "Cash" becomes cash, anything else a wallet. */
    suspend fun methodNamed(name: String): String = db.withTransaction {
        ensureSeed()
        val clean = name.collapseSpaces().trim()
        dao.methods().firstOrNull { it.name.equals(clean, ignoreCase = true) }?.id
            ?: saveMethod(Method(null, clean, if (clean.contains("cash", ignoreCase = true)) "cash" else "wallet"))
    }

    /** Adds ([Method.id] is null) or changes a payment method. A balance without a [Method.balanceAt] is what it has right now. */
    suspend fun saveMethod(m: Method): String = db.withTransaction {
        ensureSeed()
        val before = m.id?.let { dao.method(it) }
        val name = m.name.collapseSpaces().trim()
        val later = m.payLater && m.type == "credit_card"
        val row = MethodRow(before?.id ?: UUID.randomUUID().toString(), name, m.type, m.bank?.trim()?.ifEmpty { null }?.takeIf { !later },
            m.last4?.takeIf { it.length == 4 && it.all(Char::isDigit) && !later },    // the server accepts nothing else
            // A pay later app has no number: its messages have its name
            if (later) m.keywords.ifEmpty { listOf(name) } else m.keywords, m.isDefault, m.archived, sync = Sync.edited(before?.sync),
            balancePaise = m.balancePaise, balanceAt = if (m.balancePaise == null) null else ISO_MILLIS.format(m.balanceAt ?: now()),
            limitPaise = m.limitPaise, billDay = m.billDay, paysFrom = m.paysFrom, dueDay = m.dueDay, dueAfter = m.dueAfter, limitFrom = m.limitFrom, payLater = true.takeIf { later })
        dao.put(row)
        if (later && before?.payLater != true) paysItsBill(name)
        if (row.isDefault)                                       // only one default
            dao.methods().filter { it.isDefault && it.id != row.id }.forEach { dao.put(it.copy(isDefault = false, sync = Sync.edited(it.sync))) }
        row.id
    }

    /** Money that goes to a pay later app pays its bill, and is not spent again. Unless you have said something about it. */
    private suspend fun paysItsBill(name: String) {
        val merchant = merchantKey(name)?.takeIf { it.isNotEmpty() }?.let { ruleKey(it, "debit") } ?: return
        if (dao.rules().any { it.merchantKey == merchant }) return
        val category = dao.categories().firstOrNull { it.toCore().hasRole(CARD_BILL) } ?: return
        val key = ":rule:$merchant"
        val id = stableId(owner() + key)
        dao.put(RuleRow(id, merchant, category.id, sync = Sync.edited(dao.rule(id)?.sync, key)))
        rememberLocalRows()
    }

    /** The category of money that you borrow and lend: neither spent nor received. */
    suspend fun lendingCategory(): String = categoryFor(LENDING, "transfer")

    /** A category that is there only once you need it. */
    private suspend fun categoryFor(role: String, kind: String): String = db.withTransaction {
        ensureSeed()
        dao.categories().firstOrNull { it.toCore().hasRole(role) }?.let { return@withTransaction it.id }
        val key = ":cat:$role"
        val id = stableId(owner() + key)
        dao.put(CategoryRow(id, role, kind, icon = role, sortOrder = 99, sync = Sync.edited(dao.category(id)?.sync, key)))
        rememberLocalRows()
        id
    }

    /** Adds ([id] is null) or changes a category. */
    suspend fun saveCategory(id: String?, name: String, kind: String) = db.withTransaction {
        ensureSeed()
        val before = id?.let { dao.category(it) }
        val clean = name.collapseSpaces().trim()
        dao.put(before?.copy(name = clean, kind = kind, sync = Sync.edited(before.sync))
            ?: CategoryRow(UUID.randomUUID().toString(), clean, kind, sortOrder = dao.categories().size, sync = Sync.edited(null)))
    }

    suspend fun entriesInCategory(id: String): Int = dao.entriesInCategory(id)

    /** Its entries stay, and then have no category. */
    suspend fun deleteCategory(id: String) = db.withTransaction {
        dao.category(id)?.let { dao.put(it.copy(deletedAt = ISO_MILLIS.format(now()), sync = Sync.edited(it.sync))) }
        setBudget(id, null)
    }

    suspend fun deleteMethod(id: String) = db.withTransaction {
        dao.method(id)?.let { dao.put(it.copy(deletedAt = ISO_MILLIS.format(now()), sync = Sync.edited(it.sync))) }
    }

    suspend fun changeRule(id: String, categoryId: String) = db.withTransaction {
        dao.rule(id)?.let { dao.put(it.copy(categoryId = categoryId, sync = Sync.edited(it.sync))) }
    }

    /** Back to the built-in guess, until you save another entry of that merchant. */
    suspend fun deleteRule(id: String) = db.withTransaction {
        dao.rule(id)?.let { dao.put(it.copy(deletedAt = ISO_MILLIS.format(now()), sync = Sync.edited(it.sync))) }
    }

    // ---- Tidying up: js/ui/tidy.js -----------------------------------------------------------

    /** Changes rows, and remembers how each of them was. */
    private inner class Changes {
        private val reminders = mutableMapOf<String, ReminderRow?>()
        private val commitments = mutableMapOf<String, CommitmentRow?>()
        private val entries = mutableMapOf<String, TransactionRow?>()
        private val rules = mutableMapOf<String, RuleRow?>()
        private val categories = mutableMapOf<String, CategoryRow>()
        private val methods = mutableMapOf<String, MethodRow>()
        private val meta = mutableMapOf<String, String?>()
        val undo get() = Undo(entries = entries, rules = rules, categories = categories, methods = methods, meta = meta, reminders = reminders, commitments = commitments)

        suspend fun reminder(id: String, change: (ReminderRow) -> ReminderRow) = dao.reminder(id)?.let { r -> reminders.getOrPut(id) { r }; dao.put(change(r).copy(sync = Sync.edited(r.sync))) }
        suspend fun commitment(id: String, change: (CommitmentRow) -> CommitmentRow) = dao.commitment(id)?.let { r -> commitments.getOrPut(id) { r }; dao.put(change(r).copy(sync = Sync.edited(r.sync))) }
        suspend fun entry(id: String, change: (TransactionRow) -> TransactionRow) = dao.transaction(id)?.let { r -> entries.getOrPut(id) { r }; dao.put(change(r).copy(sync = Sync.edited(r.sync))) }
        suspend fun rule(id: String, change: (RuleRow) -> RuleRow) = dao.rule(id)?.let { r -> rules.getOrPut(id) { r }; dao.put(change(r).copy(sync = Sync.edited(r.sync))) }
        suspend fun category(id: String, change: (CategoryRow) -> CategoryRow) = dao.category(id)?.let { r -> categories.getOrPut(id) { r }; dao.put(change(r).copy(sync = Sync.edited(r.sync))) }
        suspend fun method(id: String, change: (MethodRow) -> MethodRow) = dao.method(id)?.let { r -> methods.getOrPut(id) { r }; dao.put(change(r).copy(sync = Sync.edited(r.sync))) }
        suspend fun meta(key: String, value: String?) {
            val before = dao.meta(key)
            if (key !in meta) meta[key] = before
            if (value == null) dao.dropMeta(key) else dao.put(MetaRow(key, value))
        }
    }

    /** Fewer categories. Entries, rules and budgets move along, and an entry keeps the old name as a tag. Null when there is nothing to do. */
    suspend fun useShorterList(): Undo? = db.withTransaction {
        val plan = shorterList(known().categories) ?: return@withTransaction null
        val gone = ISO_MILLIS.format(now())
        // As it is now: what moves into a category that is itself renamed must not get both tags
        val entries = dao.transactions().groupBy { it.categoryId }
        val rules = dao.rules().groupBy { it.categoryId }
        val budgets = budgets()
        Changes().apply {
            for (k in plan.keep) category(k.id) { it.copy(name = k.name, sortOrder = k.sortOrder) }
            for (m in plan.moves) {
                for (e in entries[m.id].orEmpty()) entry(e.id) { it.copy(categoryId = m.to, tags = m.tag?.let { tag -> addTag(it.tags, tag) } ?: it.tags) }
                if (m.id == m.to) continue
                for (r in rules[m.id].orEmpty()) rule(r.id) { it.copy(categoryId = m.to) }
                for (c in dao.commitments()) if (c.categoryId == m.id) commitment(c.id) { it.copy(categoryId = m.to) }
                category(m.id) { it.copy(deletedAt = gone) }
                meta(MOVED + m.id, m.to)                         // a notification may still name the old one
            }
            for ((to, some) in plan.moves.filter { it.id != it.to && it.id in budgets }.groupBy { it.to }) {
                meta(BUDGET + to, ((budgets[to] ?: 0) + some.sumOf { budgets.getValue(it.id) }).toString())
                for (m in some) meta(BUDGET + m.id, null)
            }
        }.undo
    }

    /** "Keep mine": Home no longer offers it. It stays under Settings, Categories. */
    suspend fun keepList() = dao.put(MetaRow(SHORT_LIST, "no"))

    /** Two payment methods that are one: everything of [from] goes to [into], which learns its number. */
    suspend fun mergeMethods(from: String, into: String): Undo? = db.withTransaction {
        val old = dao.method(from)?.takeIf { it.deletedAt == null && from != into } ?: return@withTransaction null
        val home = dao.method(into)?.takeIf { it.deletedAt == null } ?: return@withTransaction null
        val merged = mergedMethod(old.toCore(), home.toCore())
        Changes().apply {
            method(into) { it.copy(last4 = merged.last4, bank = merged.bank, keywords = merged.keywords, isDefault = merged.isDefault, balancePaise = merged.balancePaise,
                balanceAt = merged.balanceAt?.let(ISO_MILLIS::format), limitPaise = merged.limitPaise, billDay = merged.billDay, paysFrom = merged.paysFrom,
                dueDay = merged.dueDay, dueAfter = merged.dueAfter, limitFrom = merged.limitFrom) }
            for (e in dao.transactions()) if (e.paymentMethodId == from) entry(e.id) { it.copy(paymentMethodId = into) }
            for (r in dao.rules()) if (r.paymentMethodId == from) rule(r.id) { it.copy(paymentMethodId = into) }
            for (r in dao.reminders()) if (r.paymentMethodId == from) reminder(r.id) { it.copy(paymentMethodId = into) }
            for (c in dao.commitments()) if (c.paymentMethodId == from) commitment(c.id) { it.copy(paymentMethodId = into) }
            for (m in dao.methods()) if (m.id != into && (m.paysFrom == from || m.limitFrom == from))
                method(m.id) { it.copy(paysFrom = if (it.paysFrom == from) into else it.paysFrom, limitFrom = if (it.limitFrom == from) into else it.limitFrom) }
            dao.meta(ALERT + from)?.let { plan -> if (dao.meta(ALERT + into) == null) meta(ALERT + into, plan); meta(ALERT + from, null) }
            method(from) { it.copy(deletedAt = ISO_MILLIS.format(now())) }
            meta(MOVED + from, into)
        }.undo
    }

    private fun TransactionRow.fromSms() = FromSms(id, rawSms, direction, merchant, merchantKey, refNo, categoryId)

    /** Saved entries that this version reads better than the one that saved them, newest first. Reads every SMS again, so not in the database's thread. */
    suspend fun improvements(): List<Improvement> {
        val (rows, known) = entries().let { it.rows to it.known }
        return withContext(Dispatchers.Default) { rows.mapNotNull { row -> betterEntry(row.fromSms(), known.rules, known.categories)?.let { Improvement(row, it) } } }
    }

    /** Makes the changes in [made]. [left]: those you did not want. An entry that changed in the meantime stays as it is. */
    suspend fun improve(made: List<Better>, left: List<Better>): Undo = db.withTransaction {
        val known = known()
        val wrong = wrongRules(made, left, known.rules, known.categories)
        Changes().apply {
            for (b in made) if (this@Ledger.entry(b.before.id)?.fromSms() == b.before)
                entry(b.before.id) { it.copy(merchant = b.after.merchant, merchantKey = b.after.merchantKey, refNo = b.after.refNo, categoryId = b.after.categoryId) }
            for (r in dao.rules()) if (r.merchantKey in wrong) rule(r.id) { it.copy(deletedAt = ISO_MILLIS.format(now())) }
        }.undo
    }

    // ---- Reminders ---------------------------------------------------------------------------

    /**
     * Keeps a reminder. Banks send several for one bill: those change the amount at most. False when it was here already.
     * With [again], one that you removed or marked as paid comes back.
     */
    suspend fun addReminder(r: Reminder, receivedAt: Instant = now(), again: Boolean = false): Boolean = db.withTransaction {
        ensureSeed()
        val key = reminderKey(r)
        val all = dao.everyReminder()
        val here = all.firstOrNull { it.id == stableId(owner() + key) } ?: alreadyAsked(r, all.map { it.toCore() }, dao.methods().map { it.toCore() })?.let { same -> all.first { it.id == same.id } }
        val sms = r.sms.takeIf { keepSms() }
        if (here != null) {
            val back = again && (here.deletedAt != null || here.doneAt != null)
            val open = if (back) here.copy(deletedAt = null, doneAt = null) else here
            val row = newerWords(open.toCore(), r)?.let { open.copy(amountPaise = it.amountPaise, minPaise = it.minPaise, billedOn = it.billedOn?.toString(), dueOn = it.dueOn.toString(), rawSms = sms) } ?: open
            if (row != here) dao.put(row.copy(sync = Sync.edited(here.sync)))
            return@withTransaction back
        }
        dao.put(ReminderRow(stableId(owner() + key), r.kind, r.payee, r.payeeKey, r.amountPaise, r.minPaise, r.dueOn.toString(), r.bank, r.last4, sms,
            createdAt = ISO_MILLIS.format(receivedAt), sync = Sync.edited(null, key), paymentMethodId = r.methodId, billedOn = r.billedOn?.toString()))
        rememberLocalRows()
        true
    }

    /** Those from old SMS, oldest first. What was due before this week is most likely paid, so it is not brought up again. Returns how many are new. */
    suspend fun addOldReminders(found: List<Pair<Reminder, Instant>>, again: Boolean = false): Int = db.withTransaction {
        val today = now().day()
        found.sortedBy { it.second }.filter { (r, _) -> r.dueOn >= if (r.kind == "autopay") today else today.minusDays(A_WEEK) }.count { (r, at) -> addReminder(r, at, again) }
    }

    /** A message you say is a reminder. Its text is remembered, so that a scan does not ask about it again. */
    suspend fun addByHand(r: Reminder, body: String, receivedAt: Instant) = db.withTransaction {
        addReminder(r, receivedAt, again = true)
        dao.add(PendingSms(body = null, bodyHash = hash(body), fingerprint = null, receivedAt = receivedAt.toEpochMilli()))
        Unit
    }

    private suspend fun change(id: String, change: (ReminderRow) -> ReminderRow): Undo = db.withTransaction {
        val before = dao.reminder(id)?.takeIf { it.deletedAt == null } ?: return@withTransaction Undo()
        dao.put(change(before).copy(sync = Sync.edited(before.sync)))
        Undo(reminders = mapOf(id to before))
    }
    suspend fun markPaid(id: String, paid: Boolean = true): Undo = ISO_MILLIS.format(now()).let { at -> change(id) { it.copy(doneAt = if (paid) at else null) } }
    suspend fun removeReminder(id: String): Undo = ISO_MILLIS.format(now()).let { at -> change(id) { it.copy(deletedAt = at) } }
    /** What you corrected on its card: whom, how much, and when. */
    suspend fun changeReminder(r: Reminder): Undo = change(r.id) { row ->
        val payee = r.payee?.collapseSpaces()?.ifEmpty { null }
        row.copy(payee = payee, payeeKey = if (row.kind == "card") null else if (payee == row.payee) row.payeeKey else merchantKey(payee), amountPaise = r.amountPaise, minPaise = r.minPaise, dueOn = r.dueOn.toString())
    }

    // ---- Card bills: js/ui/reminders.js ------------------------------------------------------

    /** A row that is new. Taking it back must leave nothing that stands for a bill, or that month would never be worked out again. */
    private suspend fun newBill(row: ReminderRow): Undo {
        dao.put(row)
        return Undo(reminders = mapOf(row.id to row.copy(dueOn = NEVER, billedOn = null, deletedAt = ISO_MILLIS.format(now()))))
    }

    private fun typedBill(card: MethodRow, amount: Long?, least: Long?, made: LocalDate?, due: LocalDate) = ReminderRow(UUID.randomUUID().toString(), "card", card.name, null, amount, least, due.toString(),
        card.bank, card.last4, null, createdAt = ISO_MILLIS.format(now()), sync = Sync.edited(null), paymentMethodId = card.id, billedOn = made?.toString())

    /** The bill of a card as you type it in, or [here] corrected. When its SMS came already, this corrects that one. */
    suspend fun saveBill(cardId: String, here: Due?, amount: Long, least: Long?, made: LocalDate, due: LocalDate): Undo = db.withTransaction {
        val card = dao.method(idNow(cardId))?.takeIf { it.deletedAt == null } ?: return@withTransaction Undo()
        val row = typedBill(card, amount, least, made, due)
        val same = here?.takeIf { !it.estimated }?.reminder ?: alreadyAsked(row.toCore(), dao.reminders().map { it.toCore() }, dao.methods().map { it.toCore() })
        if (same == null) newBill(row) else change(same.id) { it.copy(amountPaise = amount, minPaise = least, billedOn = made.toString(), dueOn = due.toString()) }
    }

    /** Also one that was worked out: then it is remembered, so that it does not come back. */
    suspend fun removeBill(bill: Due): Undo = db.withTransaction {
        if (!bill.estimated) return@withTransaction removeReminder(bill.reminder.id)
        val card = bill.cardId?.let { dao.method(it) } ?: return@withTransaction Undo()
        newBill(typedBill(card, bill.totalPaise, null, bill.made, bill.reminder.dueOn).copy(deletedAt = ISO_MILLIS.format(now())))
    }

    /** A payment on a card, like any other entry: it also lowers what you owe. [from]: an account that it is to be taken off too. */
    suspend fun payCard(cardId: String, amount: Long, day: LocalDate = now().day(), from: String? = null): Undo = db.withTransaction {
        val card = dao.method(idNow(cardId))?.takeIf { it.deletedAt == null } ?: return@withTransaction Undo()
        val category = known().categories.let { all -> all.firstOrNull { it.role == CARD_BILL } ?: all.firstOrNull { it.hasRole(CARD_BILL) } }?.id ?: category(CARD_BILL, "transfer")
        fun row(direction: String, method: String, merchant: String?) = TransactionRow(UUID.randomUUID().toString(), amount, direction, day.toString(), merchant, merchantKey(merchant), method, category, source = "manual",
            createdAt = ISO_MILLIS.format(now()), sync = Sync.edited(null))
        val rows = listOfNotNull(row("credit", card.id, null), from?.let { row("debit", idNow(it), card.name) })
        for (r in rows) dao.put(r)
        Undo(entries = rows.associate { it.id to null })
    }

    /** You paid what was left of it, today. Null when the app does not know how much that is. The bill of a card that is not in the app is only marked. */
    suspend fun payBill(bill: Due): Undo? {
        bill.commitment?.let { return payOldest(it.id)?.undo }
        val card = bill.cardId ?: return markPaid(bill.reminder.id)
        return bill.leftPaise?.takeIf { it > 0 }?.let { payCard(card, it) }
    }

    // ---- What a bill has and the entries do not: js/ui/gaps.js -------------------------------

    /** What a card costs you, on the day of the bill. */
    suspend fun saveFees(bill: Due, paise: Long): Undo = onBill(bill, paise, "debit", "Interest and fees", merchantKey("Interest and fees")) { categoryFor(CHARGES, "expense") }

    /** Money that came back for a purchase. */
    suspend fun saveRefund(bill: Due, id: String): Undo = db.withTransaction {
        val bought = entry(id) ?: return@withTransaction Undo()
        onBill(bill, bought.amountPaise, "credit", bought.merchant, bought.merchantKey) { bought.categoryId ?: categoryFor(REFUNDS, "income") }
    }

    private suspend fun onBill(bill: Due, paise: Long, direction: String, merchant: String?, key: String?, category: suspend () -> String): Undo = db.withTransaction {
        val card = bill.cardId?.let { dao.method(it) } ?: return@withTransaction Undo()
        val row = TransactionRow(UUID.randomUUID().toString(), paise, direction, bill.made.toString(), merchant, key, card.id, category(), source = "manual", createdAt = ISO_MILLIS.format(now()), sync = Sync.edited(null))
        dao.put(row)
        Undo(entries = mapOf(row.id to null))
    }

    /** It was paid with this card. */
    suspend fun moveEntry(id: String, methodId: String): Undo = db.withTransaction { Changes().apply { entry(id) { it.copy(paymentMethodId = methodId) } }.undo }
    /** You deleted it, but the bill has it. */
    suspend fun bringBack(id: String): Undo = db.withTransaction { Changes().apply { entry(id) { it.copy(deletedAt = null) } }.undo }
    /** These bills need not add up. When one is off by another sum later, it is told of again. */
    suspend fun leaveGaps(bills: List<Due>, leave: Boolean = true): Undo = db.withTransaction { bills.fold(Undo()) { all, b -> all + change(b.reminder.id) { it.copy(gapOkPaise = if (leave) b.gap?.paise else null) } } }

    // ---- Rent, loans, purchases on EMI and money borrowed or lent: js/ui/commitments.js ---------

    /** What the form says, as a new one or as a change of [id]. [entryId]: the payment that it was made from, which then is a part of it. */
    suspend fun saveCommitment(form: CommitmentForm, id: String? = null, entryId: String? = null): Undo = db.withTransaction {
        ensureSeed()
        val before = id?.let { dao.commitment(it)?.takeIf { row -> row.deletedAt == null } ?: return@withTransaction Undo() }
        val state = before?.let { b -> cards().commitments.first { it.commitment.id == b.id } }
        val entry = entryId?.let { entry(it) }
        val amount = requireNotNull(form.amountPaise) { "No amount" }
        val starts = form.startsOn
        val row = (before ?: CommitmentRow(UUID.randomUUID().toString(), form.kind.key, "", 0, ISO_MILLIS.format(now()))).copy(name = form.name.collapseSpaces().trim())
        when {
            form.kind == CommitmentKind.CARD_EMI -> put(row.copy(amountPaise = amount, pricePaise = form.pricePaise, paymentMethodId = form.methodId?.let { idNow(it) }, times = form.timesCount, timesAll = form.timesCount,
                startsOn = starts?.toString(), dueDay = starts?.dayOfMonth, madeOn = form.madeOn?.toString() ?: before?.madeOn, categoryId = entry?.categoryId ?: before?.categoryId), before, entry)
            form.kind.isPersonal -> savePersonal(row.copy(amountPaise = amount, madeOn = form.madeOn?.toString(), startsOn = starts?.toString(), dueDay = starts?.dayOfMonth, payee = null, payeeKey = null), before, state, entry, form.account)
            else -> {
                val payee = form.payee.collapseSpaces().trim().ifEmpty { null }
                saveRegular(row.copy(amountPaise = amount, every = if (form.kind == CommitmentKind.LOAN) 1 else form.every, timesAll = if (form.kind == CommitmentKind.LOAN) form.timesAllCount else null, payee = payee,
                    payeeKey = if (payee == before?.payee) before?.payeeKey else if (entry != null && payee == entry.merchant) entry.merchantKey else merchantKey(payee),
                    paymentMethodId = form.methodId?.let { idNow(it) }, categoryId = form.categoryId?.let { idNow(it) }), before, state, entry, starts, form.timesCount)
            }
        }
    }

    /** Its amount is all of it. What entries say already is not in the row, so that it does not count twice. */
    private suspend fun savePersonal(row: CommitmentRow, before: CommitmentRow?, state: CommitmentState?, entry: TransactionRow?, account: String?): Undo {
        val all = row.amountPaise
        if (before != null) return put(row.copy(amountPaise = all - toldByEntries(state!!)), before)
        // Only a part of that payment was for it: the entry stays as it is
        if (entry != null) return if (all < entry.amountPaise) put(row, null) else put(row.copy(amountPaise = all - entry.amountPaise), null, entry)
        if (account == null) return put(row, null)
        return put(row.copy(amountPaise = 0), null) + entryFor(row.toCore(), all, LocalDate.parse(row.madeOn), account, more = true)
    }

    private suspend fun saveRegular(row: CommitmentRow, before: CommitmentRow?, state: CommitmentState?, entry: TransactionRow?, starts: LocalDate?, times: Int?): Undo {
        val open = state?.open
        if (before == null || open == null && starts != null) return put(row.copy(startsOn = starts?.toString(), dueDay = starts?.dayOfMonth, times = times,
            countsFrom = starts?.let { ISO_MILLIS.format(countsFrom(it, CommitmentKind.of(row.kind), now()) { at -> at.day() }) }), before, entry)
        if (open == null || row.amountPaise == before.amountPaise && row.every == before.every && starts == open.due && times == state.timesLeft) return put(row, before)
        // Another schedule goes on from the oldest month that is not paid. What paid the earlier ones is kept as theirs
        val goes = goesOn(state, now())
        var step = Undo()
        for (b in goes.settled) if (b.reminder.doneAt == null) step += changeMonth(b) { it.copy(doneAt = ISO_MILLIS.format(b.payments.lastOrNull()?.addedAt ?: now())) }
        for (t in state.dues.filter { it.state == DueState.PAID && it.due!! < open.due!! }.flatMap { it.payments }.filter { it.commitmentId != row.id }) dao.transaction(t.id)?.let { e ->
            dao.put(e.copy(commitmentId = row.id, sync = Sync.edited(e.sync)))
            step += Undo(entries = mapOf(e.id to e))
        }
        val moved = starts?.takeIf { it != open.due }
        return step + put(row.copy(startsOn = (moved ?: goes.startsOn)?.toString(), dueDay = moved?.dayOfMonth ?: goes.dueDay, times = times?.plus(goes.settled.size), countsFrom = goes.countsFrom?.let(ISO_MILLIS::format)), before)
    }

    /** Writes it, and puts the entry that it was made from under it. */
    private suspend fun put(row: CommitmentRow, before: CommitmentRow?, entry: TransactionRow? = null): Undo {
        dao.put(row.copy(sync = Sync.edited(before?.sync)))
        val step = Undo(commitments = mapOf(row.id to before))
        if (entry == null) return step
        dao.put(entry.copy(commitmentId = row.id, categoryId = if (CommitmentKind.of(row.kind).isPersonal) lendingCategory() else entry.categoryId, sync = Sync.edited(entry.sync)))
        return step + Undo(entries = mapOf(entry.id to entry))
    }

    /** A payment for it. [more]: money that went the other way, because you borrowed or lent it. */
    private suspend fun entryFor(c: Commitment, amount: Long, day: LocalDate, method: String?, more: Boolean = false): Undo {
        val row = TransactionRow(UUID.randomUUID().toString(), amount, if ((c.kind == CommitmentKind.LENT) != more) "credit" else "debit", day.toString(), c.payee ?: c.name, if (c.payee != null) c.payeeKey else merchantKey(c.name),
            method?.let { idNow(it) }, if (c.kind.isPersonal) lendingCategory() else c.categoryId, source = "manual", createdAt = ISO_MILLIS.format(now()), sync = Sync.edited(null), commitmentId = c.id)
        dao.put(row)
        return Undo(entries = mapOf(row.id to null))
    }

    /** What you entered as a payment for it, or with [more] as borrowed or lent on top. It is an entry like any other. */
    suspend fun payCommitment(id: String, amount: Long, day: LocalDate, method: String?, more: Boolean = false): Undo = db.withTransaction {
        dao.commitment(id)?.takeIf { it.deletedAt == null }?.let { entryFor(it.toCore(), amount, day, method, more) } ?: Undo()
    }

    /** The oldest month that is not paid, today and from its account. Null when there is none. */
    suspend fun payOldest(id: String): PaidFor? = db.withTransaction {
        val state = cards().commitments.firstOrNull { it.commitment.id == id } ?: return@withTransaction null
        val b = state.open ?: return@withTransaction null
        PaidFor(b.due, b.leftPaise!!, entryFor(state.commitment, b.leftPaise!!, now().day(), state.commitment.methodId))
    }

    /** A month is only kept when something about it is different. */
    private suspend fun changeMonth(b: Due, edit: (ReminderRow) -> ReminderRow): Undo = if (b.stored) change(b.reminder.id, edit)
        else newBill(edit(ReminderRow(UUID.randomUUID().toString(), b.reminder.kind, b.commitment!!.name, b.commitment!!.payeeKey, b.totalPaise, null, b.due.toString(), createdAt = ISO_MILLIS.format(now()), sync = Sync.edited(null), commitmentId = b.commitment!!.id)))

    /** Another amount or day, only this time. */
    suspend fun saveMonth(b: Due, amount: Long, due: LocalDate): Undo = db.withTransaction { changeMonth(b) { it.copy(amountPaise = amount, dueOn = due.toString()) } }
    /** Paid, but there is no entry for it. Or not paid after all. */
    suspend fun markMonth(b: Due, paid: Boolean): Undo = db.withTransaction { changeMonth(b) { it.copy(doneAt = if (paid) ISO_MILLIS.format(now()) else null) } }
    suspend fun skipMonth(b: Due): Undo = db.withTransaction { changeMonth(b) { it.copy(deletedAt = ISO_MILLIS.format(now())) } }

    private suspend fun changeCommitment(id: String, change: (CommitmentRow) -> CommitmentRow): Undo = db.withTransaction { Changes().apply { commitment(id, change) }.undo }
    /** Nothing more is to come: it has ended, or it is paid off. Or it goes on after all. */
    suspend fun settle(id: String, done: Boolean): Undo = changeCommitment(id) { it.copy(doneAt = if (done) ISO_MILLIS.format(now()) else null) }
    /** Its entries stay. */
    suspend fun removeCommitment(id: String): Undo = changeCommitment(id) { it.copy(deletedAt = ISO_MILLIS.format(now())) }

    // ---- When to remind of what is due: only on this phone ------------------------------------

    /** What the alerts depend on has changed. Says nothing until then. */
    val billsChanged: Flow<Unit> = db.invalidationTracker.createFlow("transactions", "categories", "payment_methods", "reminders", "commitments", emitInitialState = false).map { }
    val alertPlans: Flow<AlertPlans> = watch { alertPlans() }

    suspend fun alertPlans(): AlertPlans = dao.metaStarting(ALERT).mapNotNull { row -> AlertPlan.of(row.value)?.let { row.key.removePrefix(ALERT) to it } }.toMap()
        .let { AlertPlans(it[ALL_CARDS] ?: AlertPlan(), it - ALL_CARDS) }

    /** [card]: a card, rent or a loan, or null for all without a plan of their own. [plan]: null to go back to that one. */
    suspend fun setAlertPlan(card: String?, plan: AlertPlan?) { if (plan == null) dao.dropMeta(ALERT + (card ?: ALL_CARDS)) else dao.put(MetaRow(ALERT + (card ?: ALL_CARDS), plan.asText())) }

    /** The time that the alarm is set for. If it is past, the phone was off then. */
    suspend fun alarmAt(): Instant? = dao.meta(ALARM_AT)?.let { runCatching { Instant.parse(it) }.getOrNull() }
    suspend fun setAlarmAt(at: Instant?) { if (at == alarmAt()) return; if (at == null) dao.dropMeta(ALARM_AT) else dao.put(MetaRow(ALARM_AT, at.toString())) }

    /** The day on which every bill was last looked at. */
    suspend fun lookedOn(): LocalDate? = dao.meta(LOOKED_ON)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    suspend fun setLookedOn(day: LocalDate) { if (day != lookedOn()) dao.put(MetaRow(LOOKED_ON, day.toString())) }

    /** "In 3 hours", by [alertKey]. */
    suspend fun snoozed(): Map<String, Instant> = dao.metaStarting(SNOOZED).mapNotNull { row -> runCatching { Instant.parse(row.value) }.getOrNull()?.let { row.key.removePrefix(SNOOZED) to it } }.toMap()
    suspend fun snooze(key: String, until: Instant?) { if (until == null) dao.dropMeta(SNOOZED + key) else dao.put(MetaRow(SNOOZED + key, until.toString())) }

    // ---- Preferences and budgets: only on this phone -----------------------------------------

    private suspend fun keepSms() = dao.meta(KEEP_SMS) != "false"
    suspend fun setKeepSms(on: Boolean) = dao.put(MetaRow(KEEP_SMS, on.toString()))

    /** Category id, or EVERYTHING, to paise in a month. */
    private suspend fun budgets(): Map<String, Long> =
        dao.metaStarting(BUDGET).mapNotNull { row -> row.value?.toLongOrNull()?.let { row.key.removePrefix(BUDGET) to it } }.toMap()

    suspend fun setBudget(key: String, paise: Long?) =
        if (paise == null || paise <= 0) dao.dropMeta(BUDGET + key) else dao.put(MetaRow(BUDGET + key, paise.toString()))

    /** The card an SMS named. It may have been saved from another SMS since this one arrived. */
    private suspend fun saveNewMethod(m: Method): String =
        dao.methods().firstOrNull { it.last4 != null && it.last4 == m.last4 && it.bank == m.bank }?.id ?: saveMethod(m.copy(id = null))

    // ---- Bookkeeping -------------------------------------------------------------------

    /**
     * Starter categories and payment method, only when this phone has none yet. The ids are the same on every device.
     * Everything that adds a row calls this first: a phone that already has one category counts as set up.
     * From people, cashback and card bills came later than the other categories, so a phone in use gets them too, unless it has one like it.
     * One that you deleted is still in the table, so it does not come back.
     */
    private suspend fun ensureSeed() {
        val all = dao.everyCategory()
        val here = all.map { it.toCore() }
        val missing = STARTER_CATEGORIES.withIndex().filter { (_, starter) ->
            all.isEmpty() || starter.role != null && here.none { it.hasRole(starter.role!!) } && all.none { it.sync.stableKey == starter.key }
        }
        if (missing.isEmpty()) return
        val owner = owner()
        fun seed(key: String) = Sync(dirty = true, version = 1, seed = true, stableKey = key)
        for ((i, s) in missing) dao.put(CategoryRow(stableId(owner + s.key), s.name, s.kind, icon = s.role, sortOrder = i, sync = seed(s.key)))
        if (all.isNotEmpty()) return rememberLocalRows()
        dao.put(MethodRow(stableId(owner + STARTER_CARD), "SBI Credit Card", "credit_card", "SBI", "1046", isDefault = true, sync = seed(STARTER_CARD)))
        rememberLocalRows()
    }

    /** Rows with ids made for "local" get the account's ids at the first sign-in. */
    private suspend fun rememberLocalRows() { if (owner() == LOCAL) dao.put(MetaRow(LOCAL_ROWS, "true")) }

    /** A notification or an open card may still name a category or card that has another id since the first sync, or is part of another one. */
    private suspend fun idNow(id: String): String {
        val row: Row? = dao.category(id) ?: dao.method(id)
        return if (row != null && row.deletedAt == null) id else dao.meta(MOVED + id)?.let { idNow(it) } ?: id
    }


    companion object {
        internal const val LOCAL = "local"
        // Keys in the meta table, some of them those of js/db.js
        internal const val USER = "userId"
        internal const val LOCAL_ROWS = "hasLocalRows"
        internal const val KEEP_SMS = "keepRawSms"
        internal const val BUDGET = "budget:"
        internal const val MOVED = "moved:"
        internal const val SHORT_LIST = "shortList"
        internal const val ALERT = "alert:"                      // and the id of a card or commitment, or ALL_CARDS
        internal const val ALL_CARDS = "all"
        internal const val ALARM_AT = "alarmAt"
        internal const val LOOKED_ON = "lookedOn"
        private const val SNOOZED = "snoozed:"
        private const val NEVER = "1970-01-01"
        private const val RECENT = 5
        private const val A_WEEK = 7L
        private const val MAX_TEXT = 20_000
    }
}
