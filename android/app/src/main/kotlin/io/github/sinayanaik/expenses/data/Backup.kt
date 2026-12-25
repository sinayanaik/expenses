package io.github.sinayanaik.expenses.data

import androidx.room.withTransaction
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.CsvEntry
import io.github.sinayanaik.expenses.core.LENDING
import io.github.sinayanaik.expenses.core.STARTER_KEYS
import io.github.sinayanaik.expenses.core.reminderKey
import io.github.sinayanaik.expenses.core.stableId
import io.github.sinayanaik.expenses.core.toCsv
import io.github.sinayanaik.expenses.core.transactionKey
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** [here]: entries that were here already, as they are in the file or saved from the same SMS. [unreadable]: rows that make no sense. */
data class Imported(val new: Int, val changed: Int, val here: Int, val unreadable: Int)

class NotABackup : Exception("This file is not a backup from this app")

/** Reads and writes the backup file of js/ui/settings.js, so that either app opens the other's. */
class Backup(private val db: Db, private val now: () -> Instant = Instant::now) {
    private val dao = db.dao()

    /** For a spreadsheet: the entries [from] one day [to] another, or all of them, with or without the SMS they came from. */
    suspend fun csv(from: LocalDate? = null, to: LocalDate? = null, messages: Boolean = true): String = Ledger(db, now).entries().run {
        // In the order you added them: the list has the newest first
        toCsv(rows.zip(money) { row, money -> CsvEntry(money, row.notes, row.source, row.refNo, row.rawSms) }.reversed(), known, from, to, messages)
    }

    suspend fun export(): String = db.withTransaction {
        val tables = JSONObject()
        for (table in TABLES) tables.put(table.name, table.exported())
        val budgets = JSONObject()
        for (row in dao.metaStarting(Ledger.BUDGET)) budgets.put(row.key.removePrefix(Ledger.BUDGET), row.value?.toLong())
        val alerts = JSONObject()
        for (row in dao.metaStarting(Ledger.ALERT)) alerts.put(row.key.removePrefix(Ledger.ALERT), row.value)
        JSONObject().put("app", "expense-pwa").put("version", 1).put("exported_at", ISO_MILLIS.format(now()))
            .put("tables", tables).put("budgets", budgets).put("alerts", alerts).toString(2)              // the web app passes over the last two
    }

    private suspend fun <T : Row> Table<T>.exported() = JSONArray(every(dao).map(toJson))

    /**
     * Adds what is in the file. A row that is here too becomes as it is in the file, but nothing here is deleted. What is
     * here under another id (a category of that name, that card, an entry from the same SMS) is not added twice.
     */
    suspend fun import(text: String): Imported = db.withTransaction {
        val file = try { JSONObject(text) } catch (_: JSONException) { throw NotABackup() }
        val tables = file.optJSONObject("tables") ?: throw NotABackup()
        val ledger = Ledger(db, now)
        ledger.known()                                           // sets up a new phone
        val owner = dao.meta(Ledger.USER) ?: Ledger.LOCAL
        val ids = mutableMapOf<String, String>()
        fun to(id: String) = ids[id] ?: id
        var unreadable = 0

        fun <T : Row> read(table: Table<T>): List<Pair<JSONObject, T>> = tables.optJSONArray(table.name)?.let { rows ->
            (0 until rows.length()).mapNotNull { i ->
                try { rows.getJSONObject(i).let { it to table.fromJson(it, Sync()) } }
                catch (_: JSONException) { unreadable++; null }
                catch (_: IllegalArgumentException) { unreadable++; null }
                catch (_: DateTimeParseException) { unreadable++; null }
            }
        }.orEmpty()

        /**
         * [key]: what the id is made from, if it is one that is the same on every device. Made on a signed-out device, it becomes this account's.
         * [removedToo]: a removed row says something too.
         */
        suspend fun <T : Row> add(table: Table<T>, key: (T) -> String?, removedToo: Boolean = false, same: suspend (T) -> T?): IntArray {
            var new = 0; var changed = 0; var here = 0
            for ((json, raw) in read(table)) {
                val stable = key(raw)?.takeIf { raw.id == stableId(Ledger.LOCAL + it) || raw.id == stableId(owner + it) }
                if (stable != null) ids[raw.id] = stableId(owner + stable)
                val before = table.find(dao, to(raw.id))
                val row = table.moved(table.read(json, Sync(), before), ::to)
                when {
                    before != null && (row.deletedAt != null && before.deletedAt == null || table.withSync(row, before.sync) == before) -> here++
                    before != null -> { table.put(dao, table.withSync(row, Sync.edited(before.sync, stable))); changed++ }
                    row.deletedAt != null -> if (removedToo) table.put(dao, table.withSync(row, Sync.edited(null, stable)))
                    else -> same(row)?.let { ids[raw.id] = it.id; here++ } ?: run { table.put(dao, table.withSync(row, Sync.edited(null, stable))); new++ }
                }
            }
            return intArrayOf(new, changed, here)
        }

        // A starter row keeps its id when it is renamed, so look at the id and not at the name
        val starters = (STARTER_KEYS + STARTER_CARD + ":cat:$LENDING").flatMap { key -> listOf(stableId(Ledger.LOCAL + key) to key, stableId(owner + key) to key) }.toMap()
        add(METHODS, { starters[it.id] }) { m ->
            dao.methods().firstOrNull { if (it.last4 != null && m.last4 != null) it.last4 == m.last4 && it.bank.equals(m.bank, ignoreCase = true) else it.name.equals(m.name, ignoreCase = true) }
        }
        add(CATEGORIES, { starters[it.id] }) { c -> dao.categories().firstOrNull { it.name.equals(c.name, ignoreCase = true) } }
        add(RULES, { ":rule:${it.merchantKey}" }) { r -> dao.rules().firstOrNull { it.merchantKey == r.merchantKey } }
        add(COMMITMENTS, { null }) { null }
        val (new, changed, here) = add(TRANSACTIONS, { t -> t.fingerprint?.let(::transactionKey) }) { t -> t.fingerprint?.let { dao.withFingerprint(it) } }

        // A month that you skipped or a bill that you removed must not be worked out again
        add(REMINDERS, { r -> reminderKey(r.toCore()) }, removedToo = true) { null }

        file.optJSONObject("budgets")?.let { budgets ->
            for (key in budgets.keys()) if (dao.meta(Ledger.BUDGET + to(key)) == null) ledger.setBudget(to(key), budgets.optLong(key))
        }
        file.optJSONObject("alerts")?.let { alerts ->
            for (key in alerts.keys()) AlertPlan.of(alerts.optString(key))?.let { if (dao.meta(Ledger.ALERT + to(key)) == null) dao.put(MetaRow(Ledger.ALERT + to(key), it.asText())) }
        }
        dao.methods().filter { it.isDefault }.drop(1).forEach { dao.put(it.copy(isDefault = false, sync = Sync.edited(it.sync))) }
        if (owner == Ledger.LOCAL) dao.put(MetaRow(Ledger.LOCAL_ROWS, "true"))
        Imported(new, changed, here, unreadable)
    }
}
