package io.github.sinayanaik.expenses.data

import androidx.room.withTransaction
import io.github.sinayanaik.expenses.core.stableId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** What the server has, read before the first sync changes anything. */
class ServerCopy(val rows: Map<Table<*>, List<JSONObject>>) {
    fun <T : Row> of(table: Table<T>): List<T> = rows[table].orEmpty().map { table.read(it) }
}

/** A row as the server has it: nothing to send. */
private fun <T : Row> Table<T>.read(json: JSONObject, local: T? = null): T =
    read(json, Sync(updatedAt = json.getString("updated_at"), version = local?.sync?.version ?: 0, stableKey = local?.sync?.stableKey), local)

/** The database's side of sync: js/sync.js and adoptLocalRows() in js/seed.js, without the network. */
class Replica(private val db: Db) {
    private val dao = db.dao()

    /** How many rows wait to be sent. Emits after every change. */
    val toSend: Flow<Int> = dao.toSend()
    /** Counts the edits in them. It grows with every edit here, and falls when something is sent. */
    val editsToSend: Flow<Long> = dao.editsToSend()

    /** How much of [editsToSend] the last sync could not send although it reached the server. Trying that again and again helps nobody, so only what comes on top of it starts a sync by itself. */
    suspend fun stuck(): Long = dao.meta(STUCK)?.toLongOrNull() ?: 0
    suspend fun setStuck(edits: Long) { if (edits == stuck()) return; if (edits == 0L) dao.dropMeta(STUCK) else dao.put(MetaRow(STUCK, edits.toString())) }

    /** The account whose entries these are, or null before the first sync. */
    suspend fun user(): String? = dao.meta(Ledger.USER)
    suspend fun lastSync(): Instant? = dao.meta(LAST_SYNC)?.let { runCatching { Instant.parse(it) }.getOrNull() }
    suspend fun synced(at: Instant) = dao.put(MetaRow(LAST_SYNC, ISO_MILLIS.format(at)))

    suspend fun <T : Row> toSend(table: Table<T>): List<T> = table.toSend(dao)

    /** The server has them now. One that was edited again in the meantime still has to be sent. */
    suspend fun <T : Row> sent(table: Table<T>, rows: List<T>) = db.withTransaction {
        for (row in rows) table.find(dao, row.id)?.takeIf { it.sync.version == row.sync.version }?.let { table.put(dao, table.withSync(it, it.sync.copy(dirty = false))) }
    }

    /** Everything changed on the server after this was seen before. */
    suspend fun seenUpTo(table: Table<*>): String = dao.meta(PULLED + table.name) ?: BEGINNING

    /** Rows the server changed, oldest change first. Your own edit wins when it has not been sent yet: it goes out with the next sync. */
    suspend fun <T : Row> pulled(table: Table<T>, rows: List<JSONObject>) = db.withTransaction {
        for (json in rows) {
            val local = table.find(dao, json.getString("id"))
            if (local?.sync?.dirty != true) table.put(dao, table.read(json, local))
        }
        rows.lastOrNull()?.let { dao.put(MetaRow(PULLED + table.name, it.getString("updated_at"))) }
    }

    /** Signing out: nothing of the account stays. How you want SMS to be kept, and when to remind you of what is due, is about this phone, so that does. */
    suspend fun forget() = withContext(Dispatchers.IO) {
        val own = listOf(Ledger.KEEP_SMS, Ledger.ALERT + Ledger.ALL_CARDS).mapNotNull { key -> dao.meta(key)?.let { MetaRow(key, it) } }
        db.clearAllTables()
        for (row in own) dao.put(row)
    }

    // ---- The first sync ------------------------------------------------------------------------

    /**
     * Brings together what this phone and the account each have, when both have been used by themselves until now.
     * The web app overwrites the server's rows here; that would lose notes and corrections made there. So:
     * a row that both have (the same SMS, a starter category) stays as the server has it, and one that only
     * the phone has is sent. A card or category you made on both, with the same name, becomes one.
     */
    suspend fun join(user: String, server: ServerCopy) = db.withTransaction {
        check(user().let { it == null || it == user }) { "This phone has the entries of another account" }
        if (user() == user) return@withTransaction

        val methods = dao.everyMethod(); val categories = dao.everyCategory(); val rules = dao.everyRule(); val entries = dao.everyTransaction(); val reminders = dao.everyReminder(); val commitments = dao.everyCommitment()
        val theirMethods = server.of(METHODS); val theirCategories = server.of(CATEGORIES); val theirRules = server.of(RULES); val theirEntries = server.of(TRANSACTIONS); val theirReminders = server.of(REMINDERS)

        // Ids made for "local" become those the account has on every device
        val ids = mutableMapOf<String, String>()
        for (row in methods + categories + rules + entries + reminders) row.sync.stableKey?.let { if (row.id == stableId(Ledger.LOCAL + it)) ids[row.id] = stableId(user + it) }
        fun to(id: String): String = ids[id] ?: id

        // The same thing under another id
        val used = entries.filter { it.deletedAt == null }.flatMapTo(HashSet()) { listOfNotNull(it.categoryId, it.paymentMethodId) } + commitments.filter { it.deletedAt == null }.flatMap { listOfNotNull(it.categoryId, it.paymentMethodId) }
        fun <T : Row> pair(ours: List<T>, theirs: List<T>, same: (T, T) -> Boolean) {
            val known = theirs.mapTo(HashSet()) { it.id }
            for (row in ours) if (row.deletedAt == null && to(row.id) !in known) theirs.firstOrNull { it.deletedAt == null && same(row, it) }?.let { ids[row.id] = it.id }
        }
        pair(methods, theirMethods) { a, b ->
            if (a.last4 != null && b.last4 != null) a.last4 == b.last4 && a.bank.equals(b.bank, ignoreCase = true) else a.name.equals(b.name, ignoreCase = true)
        }
        pair(categories, theirCategories) { a, b -> a.name.equals(b.name, ignoreCase = true) }
        pair(rules, theirRules) { a, b -> a.merchantKey == b.merchantKey }
        pair(entries, theirEntries) { a, b -> a.fingerprint != null && a.fingerprint == b.fingerprint }

        /** [add]: the server's row with what only ours has, or null when that is nothing. */
        suspend fun <T : Row> merge(table: Table<T>, ours: List<T>, theirs: List<T>, add: (T, T) -> T? = { _, _ -> null }, fit: (T) -> T = { it }) {
            val byId = theirs.associateBy { it.id }
            for (row in ours) table.drop(dao, row.id)
            for (row in ours) {
                val theirsNow = byId[to(row.id)]
                // Deleted there, but in use here: keep it, rather than lose an entry or its category
                val wanted = theirsNow?.deletedAt != null && row.deletedAt == null && (!row.sync.seed || row.id in used)
                if (theirsNow != null && !wanted) {
                    if (theirsNow.deletedAt == null) add(theirsNow, table.moved(row, ::to))?.let { table.put(dao, table.withSync(it, Sync.edited(theirsNow.sync, row.sync.stableKey))) }
                    continue
                }
                val moved = fit(table.moved(row, ::to))
                table.put(dao, table.withSync(moved, row.sync.copy(updatedAt = theirsNow?.sync?.updatedAt, dirty = true, seed = row.sync.seed && !wanted, version = row.sync.version + 1)))
            }
            for (row in theirs) if (table.find(dao, row.id) == null) table.put(dao, row)
        }
        val theyHaveADefault = theirMethods.any { it.isDefault && it.deletedAt == null }
        merge(METHODS, methods, theirMethods, add = { their, our -> their.withDetailsOf(our).takeIf { our.hasDetails && !their.hasDetails } }) { if (theyHaveADefault) it.copy(isDefault = false) else it }
        merge(CATEGORIES, categories, theirCategories)
        merge(RULES, rules, theirRules)
        merge(COMMITMENTS, commitments, server.of(COMMITMENTS))
        // The server allows a fingerprint once, also when the entry that has it was deleted
        val taken = theirEntries.filter { it.fingerprint != null }.associate { it.fingerprint to it.id }
        merge(TRANSACTIONS, entries, theirEntries) { if (taken[it.fingerprint].let { id -> id == null || id == it.id }) it else it.copy(fingerprint = "${it.fingerprint}#${UUID.randomUUID().toString().take(8)}") }
        // Marked as paid on this phone: that counts there too
        merge(REMINDERS, reminders, theirReminders, add = { their, our -> their.copy(doneAt = our.doneAt).takeIf { our.doneAt != null && their.doneAt == null } })

        for (budget in dao.metaStarting(Ledger.BUDGET)) {
            val key = budget.key.removePrefix(Ledger.BUDGET)
            if (to(key) != key) { dao.dropMeta(budget.key); dao.put(MetaRow(Ledger.BUDGET + to(key), budget.value)) }
        }
        for (plan in dao.metaStarting(Ledger.ALERT)) {
            val key = plan.key.removePrefix(Ledger.ALERT)
            if (to(key) != key) { dao.dropMeta(plan.key); dao.put(MetaRow(Ledger.ALERT + to(key), plan.value)) }
        }
        for (row in methods + categories) if (to(row.id) != row.id) dao.put(MetaRow(Ledger.MOVED + row.id, to(row.id)))
        for ((table, rows) in server.rows) rows.lastOrNull()?.let { dao.put(MetaRow(PULLED + table.name, it.getString("updated_at"))) }
        dao.dropMeta(Ledger.LOCAL_ROWS)
        dao.put(MetaRow(Ledger.USER, user))
    }

    internal companion object {
        const val PULLED = "pulled:"
        const val LAST_SYNC = "lastSyncAt"
        const val STUCK = "stuck"
        private const val BEGINNING = "1970-01-01T00:00:00Z"
    }
}
