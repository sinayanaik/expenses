package io.github.sinayanaik.expenses.data

import androidx.room.withTransaction
import io.github.sinayanaik.expenses.core.Category
import io.github.sinayanaik.expenses.core.Draft
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.PastEntry
import io.github.sinayanaik.expenses.core.Rule
import io.github.sinayanaik.expenses.core.STARTER_CATEGORIES
import io.github.sinayanaik.expenses.core.collapseSpaces
import io.github.sinayanaik.expenses.core.draftFromSms
import io.github.sinayanaik.expenses.core.headline
import io.github.sinayanaik.expenses.core.merchantKey
import io.github.sinayanaik.expenses.core.splitMessages
import io.github.sinayanaik.expenses.core.stableId
import io.github.sinayanaik.expenses.core.transactionKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** A waiting SMS, read and compared with what is already known. */
data class Review(val id: Long, val receivedAt: Instant, val draft: Draft, val duplicate: Duplicate?, val known: Known) {
    val title get() = headline(draft.sms.amountPaise, draft.sms.direction, draft.sms.merchant)
}

/** What a payment looks the same as. [savedId] is null when the other one is still waiting too. */
data class Duplicate(val title: String, val date: LocalDate, val savedId: String?)

data class Home(val waiting: List<Review>, val recent: List<TransactionRow>, val known: Known)

/** What is being edited: exactly one of these. */
sealed interface Target {
    data class Waiting(val id: Long) : Target
    data class Saved(val id: String) : Target
    data object Manual : Target
}

sealed interface SaveResult {
    data class Saved(val row: TransactionRow) : SaveResult
    /** Nothing was saved: it looks like a payment you already have, and you have not been asked yet. */
    data class NeedsCheck(val duplicate: Duplicate) : SaveResult
    /** Saved or skipped before, e.g. by a double tap. */
    data object AlreadyDone : SaveResult
}

private val ISO_MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)   // as JavaScript writes it

/**
 * Everything that reads or changes entries. A port of saveRow, saveStable (js/db.js), ensureSeed (js/seed.js) and
 * save, learn, methodByName, findDuplicate (js/ui/add.js). Each public function is one step: it happens fully or not at all.
 */
class Ledger(private val db: Db, private val now: () -> Instant = Instant::now) {
    private val dao = db.dao()
    private val owner = "local"                                  // the account id, once there is a login

    // ---- Reading -------------------------------------------------------------------

    /** Emits now and after every change. */
    val home: Flow<Home> = db.invalidationTracker
        .createFlow("pending_sms", "transactions", "categories", "payment_methods", "merchant_rules").map { home() }

    suspend fun home(): Home = db.withTransaction {
        val known = known()
        Home(dao.waiting().map { review(it, known) }, dao.newestTransactions(RECENT), known)
    }

    suspend fun known(): Known = db.withTransaction {
        ensureSeed()
        Known(
            methods = dao.methods().map { it.toCore() },
            categories = dao.categories().map { Category(it.id, it.name, it.kind, it.sortOrder) },
            rules = dao.rules().map { Rule(it.merchantKey, it.categoryId, it.paymentMethodId) },
            entries = dao.transactions().map { PastEntry(it.id, it.categoryId, it.paymentMethodId, it.merchantKey, it.tags, it.occurredOn, it.createdAt) },
        )
    }

    /** Null when it was saved or skipped in the meantime. */
    suspend fun review(id: Long): Review? = db.withTransaction { dao.waiting(id)?.let { review(it, known()) } }

    suspend fun entry(id: String): TransactionRow? = dao.transaction(id)?.takeIf { it.deletedAt == null }

    private suspend fun review(sms: PendingSms, known: Known): Review {
        val at = Instant.ofEpochMilli(sms.receivedAt)
        val draft = draftFromSms(sms.body!!, at.atZone(ZoneId.systemDefault()).toLocalDate(), known)
        return Review(sms.id, at, draft, findDuplicate(sms.id, draft.fingerprint, known), known)
    }

    private suspend fun findDuplicate(id: Long, fingerprint: String, known: Known): Duplicate? {
        dao.withFingerprint(fingerprint)?.let {
            return Duplicate(headline(it.amountPaise, it.direction, it.merchant), LocalDate.parse(it.occurredOn), it.id)
        }
        val other = dao.waitingBefore(id, fingerprint) ?: return null
        val draft = draftFromSms(other.body!!, Instant.ofEpochMilli(other.receivedAt).atZone(ZoneId.systemDefault()).toLocalDate(), known)
        return Duplicate(headline(draft.sms.amountPaise, draft.sms.direction, draft.sms.merchant), draft.date, null)
    }

    // ---- SMS waiting for you ---------------------------------------------------------

    /** Keeps a payment SMS until you save or skip it. */
    suspend fun addWaiting(body: String, receivedAt: Instant = now()): Review = db.withTransaction {
        val known = known()
        val day = receivedAt.atZone(ZoneId.systemDefault()).toLocalDate()
        val row = PendingSms(body = body, bodyHash = stableId(":sms:${body.collapseSpaces()}"),
            fingerprint = draftFromSms(body, day, known).fingerprint, receivedAt = receivedAt.toEpochMilli())
        review(row.copy(id = dao.add(row)), known)
    }

    /** Pasted or shared text: one or many SMS. */
    suspend fun addText(text: String): List<Review> = db.withTransaction {
        val clean = text.trim().take(MAX_TEXT)
        val messages = splitMessages(clean).ifEmpty { listOf(clean) }.filter { it.isNotEmpty() }
        messages.map { addWaiting(it) }
    }

    suspend fun skip(id: Long) = dao.finish(id)

    // ---- Saving ----------------------------------------------------------------------

    /** The one-tap save on the banner, with the category that was shown there. */
    suspend fun saveAsShown(id: Long, categoryId: String?): SaveResult = db.withTransaction {
        val review = review(id) ?: return@withTransaction SaveResult.AlreadyDone
        val form = EntryForm.of(review.draft).let { if (categoryId == null || categoryId == it.categoryId) it else it.withCategory(categoryId) }
        save(Target.Waiting(id), form)
    }

    /** [form] must have an amount. [evenIfDuplicate] is the answer to a [SaveResult.NeedsCheck]. */
    suspend fun save(target: Target, form: EntryForm, evenIfDuplicate: Boolean = false): SaveResult = db.withTransaction {
        val amount = requireNotNull(form.amountPaise) { "No amount" }
        ensureSeed()
        val waiting = (target as? Target.Waiting)?.let { dao.waiting(it.id) ?: return@withTransaction SaveResult.AlreadyDone }
        val saved = (target as? Target.Saved)?.let { entry(it.id) ?: return@withTransaction SaveResult.AlreadyDone }

        val known = known()
        val review = waiting?.let { review(it, known) }
        if (review?.duplicate != null && !evenIfDuplicate) return@withTransaction SaveResult.NeedsCheck(review.duplicate)

        // A payment that only looks like a saved one gets its own fingerprint, so both are kept. One that looks like
        // another waiting SMS keeps it, so that the other one is then known to be a duplicate.
        val fingerprint = review?.draft?.fingerprint?.let { if (review.duplicate?.savedId == null) it else "$it#${UUID.randomUUID().toString().take(8)}" }
        val key = fingerprint?.let(::transactionKey)
        val id = saved?.id ?: key?.let { stableId(owner + it) } ?: UUID.randomUUID().toString()
        val before = saved ?: dao.transaction(id)                // may be there, deleted
        val sms = review?.draft?.sms
        val row = TransactionRow(
            id = id,
            amountPaise = amount,
            direction = form.direction,
            occurredOn = form.date.toString(),
            merchant = form.merchantName,
            merchantKey = merchantKey(form.merchantName),
            paymentMethodId = if (form.useNewMethod && form.newMethod != null) saveNewMethod(form.newMethod!!) else form.methodId,
            categoryId = form.categoryId,
            notes = form.notes.trim().ifEmpty { null },
            tags = form.allTags,
            source = saved?.source ?: if (sms == null) "manual" else "sms",
            rawSms = if (sms == null) saved?.rawSms else sms.raw.takeIf { dao.meta("keepRawSms") != "false" },
            refNo = if (sms == null) saved?.refNo else sms.ref,
            fingerprint = saved?.fingerprint ?: fingerprint,
            createdAt = before?.createdAt ?: ISO_MILLIS.format(now()),
            sync = stamp(before?.sync, key),
        )
        dao.put(row)
        if (key != null) rememberLocalRows()
        learn(row, form.suggestedCategoryId)
        waiting?.let { dao.finish(it.id) }
        SaveResult.Saved(row)
    }

    suspend fun delete(id: String) = db.withTransaction {
        dao.transaction(id)?.let { dao.put(it.copy(deletedAt = ISO_MILLIS.format(now()), sync = stamp(it.sync))) }
    }

    /** A merchant's category and method are remembered, so its next SMS is filled in. */
    private suspend fun learn(tx: TransactionRow, suggestedCategoryId: String?) {
        val merchant = tx.merchantKey ?: return
        if (tx.categoryId == null) return
        val key = ":rule:$merchant"
        val id = stableId(owner + key)
        val rule = dao.rules().firstOrNull { it.merchantKey == merchant }
        val nothingNew = rule != null && rule.categoryId == tx.categoryId && tx.categoryId == suggestedCategoryId &&
            (tx.paymentMethodId == null || rule.paymentMethodId == tx.paymentMethodId)
        if (nothingNew) return
        dao.put(RuleRow(id, merchant, tx.categoryId, tx.paymentMethodId ?: rule?.paymentMethodId, (rule?.hits ?: 0) + 1, sync = stamp(dao.rule(id)?.sync, key)))
        rememberLocalRows()
    }

    // ---- Categories and payment methods ------------------------------------------------

    /** The category with that name, added if there is none. */
    suspend fun category(name: String, kind: String): String = db.withTransaction {
        ensureSeed()
        val clean = name.collapseSpaces().trim()
        val all = dao.categories()
        all.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.id
            ?: CategoryRow(UUID.randomUUID().toString(), clean, kind, sortOrder = all.size, sync = stamp(null)).also { dao.put(it) }.id
    }

    /** The payment method with that name, added if there is none: "Cash" becomes cash, anything else a wallet. */
    suspend fun methodNamed(name: String): String = db.withTransaction {
        ensureSeed()
        val clean = name.collapseSpaces().trim()
        dao.methods().firstOrNull { it.name.equals(clean, ignoreCase = true) }?.id
            ?: saveMethod(Method(null, clean, if (clean.contains("cash", ignoreCase = true)) "cash" else "wallet"))
    }

    /** Adds ([Method.id] is null) or changes a payment method. */
    suspend fun saveMethod(m: Method): String = db.withTransaction {
        ensureSeed()
        val before = m.id?.let { dao.method(it) }
        val row = MethodRow(before?.id ?: UUID.randomUUID().toString(), m.name.collapseSpaces().trim(), m.type, m.bank?.trim()?.ifEmpty { null },
            m.last4?.takeIf { it.length == 4 && it.all(Char::isDigit) },              // the server accepts nothing else
            m.keywords, m.isDefault, m.archived, sync = stamp(before?.sync))
        dao.put(row)
        if (row.isDefault)                                       // only one default
            dao.methods().filter { it.isDefault && it.id != row.id }.forEach { dao.put(it.copy(isDefault = false, sync = stamp(it.sync))) }
        row.id
    }

    /** The card an SMS named. It may have been saved from another SMS since this one arrived. */
    private suspend fun saveNewMethod(m: Method): String =
        dao.methods().firstOrNull { it.last4 != null && it.last4 == m.last4 && it.bank == m.bank }?.id ?: saveMethod(m.copy(id = null))

    // ---- Bookkeeping -------------------------------------------------------------------

    /**
     * Starter categories and payment method, only when this phone has none yet. The ids are the same on every device.
     * Everything that adds a row calls this first: a phone that already has one category counts as set up.
     */
    private suspend fun ensureSeed() {
        if (dao.categoryCount() > 0) return
        fun seed(key: String) = Sync(dirty = true, version = 1, seed = true, stableKey = key)
        STARTER_CATEGORIES.forEachIndexed { i, (name, kind) ->
            dao.put(CategoryRow(stableId("$owner:cat:$name"), name, kind, sortOrder = i, sync = seed(":cat:$name")))
        }
        val card = ":pm:sbi-cc-1046"
        dao.put(MethodRow(stableId(owner + card), "SBI Credit Card", "credit_card", "SBI", "1046", isDefault = true, sync = seed(card)))
        rememberLocalRows()
    }

    /** Marks a row as edited: it has to be sent, and is no longer a starter row. */
    private fun stamp(before: Sync?, stableKey: String? = null) = Sync(
        updatedAt = before?.updatedAt,
        dirty = true,
        version = (before?.version ?: 0) + 1,
        seed = false,
        stableKey = stableKey ?: before?.stableKey,
    )

    /** Rows with ids made for "local" get the account's ids at the first sign-in. */
    private suspend fun rememberLocalRows() { if (owner == "local") dao.put(MetaRow("hasLocalRows", "true")) }

    private fun MethodRow.toCore() = Method(id, name, type, bank, last4, keywords, isDefault, archived)

    private companion object {
        const val RECENT = 20
        const val MAX_TEXT = 20_000
    }
}
