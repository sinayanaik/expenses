package io.github.sinayanaik.expenses.data

import io.github.sinayanaik.expenses.core.parsePaise
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// The synced tables, and their rows as the server and the web app's backup file write them.

internal val ISO_MILLIS: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)   // as JavaScript writes it

/**
 * [fromJson] throws when the row cannot be used. [moved] gives the row and what it refers to other ids.
 * [later]: columns that came with supabase/update.sql, in the order in which they came. A project that has not had the newest version of it does not
 * know the last ones. [laterName]: the whole table came with it, and sync calls it that.
 */
class Table<T : Row>(
    val name: String,
    val every: suspend (LedgerDao) -> List<T>,
    val toSend: suspend (LedgerDao) -> List<T>,
    val find: suspend (LedgerDao, String) -> T?,
    val put: suspend (LedgerDao, T) -> Unit,
    val drop: suspend (LedgerDao, String) -> Unit,
    val toJson: (T) -> JSONObject,
    val fromJson: (JSONObject, Sync) -> T,
    val moved: (T, (String) -> String) -> T,
    val withSync: (T, Sync) -> T,
    val later: List<Later> = emptyList(),
    val laterName: String? = null,
) {
    /** The row as [json] has it. What it does not mention, because it is from before the later columns, stays as it is [here]. */
    fun read(json: JSONObject, sync: Sync, here: T?): T {
        val missing = if (here == null) emptyList() else later.flatMap { it.columns }.filterNot(json::has)
        if (missing.isEmpty()) return fromJson(json, sync)
        val known = toJson(here!!)
        return fromJson(JSONObject(json.toString()).apply { for (column in missing) put(column, known.get(column)) }, sync)
    }
}

/** Columns that came together, and what sync calls them. */
class Later(val columns: List<String>, val what: String)

val METHODS = Table<MethodRow>("payment_methods", { it.everyMethod() }, { it.methodsToSend() }, { dao, id -> dao.method(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropMethod(id) },
    toJson = { json("id" to it.id, "name" to it.name, "type" to it.type, "bank" to it.bank, "last4" to it.last4, "keywords" to it.keywords,
        "is_default" to it.isDefault, "archived" to it.archived, "deleted_at" to it.deletedAt,
        "balance" to it.balancePaise?.let(::rupeesOf), "balance_at" to it.balanceAt, "credit_limit" to it.limitPaise?.let(::rupeesOf), "bill_day" to it.billDay, "pays_from" to it.paysFrom,
        "due_day" to it.dueDay, "due_after" to it.dueAfter, "limit_from" to it.limitFrom, "pay_later" to it.payLater) },
    fromJson = { o, sync -> MethodRow(o.getString("id"), o.getString("name"), o.text("type") ?: "bank_account", o.text("bank"), o.text("last4"), o.list("keywords"),
        o.optBoolean("is_default"), o.optBoolean("archived"), o.text("deleted_at"), sync,
        o.paise("balance"), o.time("balance_at"), o.paise("credit_limit"), o.int("bill_day"), o.text("pays_from"),
        o.int("due_day"), o.int("due_after"), o.text("limit_from"), true.takeIf { o.optBoolean("pay_later") }) },
    moved = { r, to -> r.copy(id = to(r.id), paysFrom = r.paysFrom?.let(to), limitFrom = r.limitFrom?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) },
    later = listOf(Later(listOf("balance", "balance_at", "credit_limit", "bill_day", "pays_from"), "account balances, limits and bill days"),
        Later(listOf("due_day", "due_after", "limit_from"), "due dates and shared limits of cards"),
        Later(listOf("pay_later"), "which accounts are pay later")))

val CATEGORIES = Table<CategoryRow>("categories", { it.everyCategory() }, { it.categoriesToSend() }, { dao, id -> dao.category(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropCategory(id) },
    toJson = { json("id" to it.id, "name" to it.name, "kind" to it.kind, "icon" to it.icon, "color" to it.color, "parent_id" to it.parentId,
        "sort_order" to it.sortOrder, "deleted_at" to it.deletedAt) },
    fromJson = { o, sync -> CategoryRow(o.getString("id"), o.getString("name"), o.text("kind") ?: "expense", o.text("icon"), o.text("color"), o.text("parent_id"),
        o.optInt("sort_order"), o.text("deleted_at"), sync) },
    moved = { r, to -> r.copy(id = to(r.id), parentId = r.parentId?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) })

val RULES = Table<RuleRow>("merchant_rules", { it.everyRule() }, { it.rulesToSend() }, { dao, id -> dao.rule(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropRule(id) },
    toJson = { json("id" to it.id, "merchant_key" to it.merchantKey, "category_id" to it.categoryId, "payment_method_id" to it.paymentMethodId,
        "hits" to it.hits, "deleted_at" to it.deletedAt) },
    fromJson = { o, sync -> RuleRow(o.getString("id"), o.getString("merchant_key"), o.text("category_id"), o.text("payment_method_id"), o.optInt("hits", 1), o.text("deleted_at"), sync) },
    moved = { r, to -> r.copy(id = to(r.id), categoryId = r.categoryId?.let(to), paymentMethodId = r.paymentMethodId?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) })

val COMMITMENTS = Table<CommitmentRow>("commitments", { it.everyCommitment() }, { it.commitmentsToSend() }, { dao, id -> dao.commitment(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropCommitment(id) },
    toJson = { json("id" to it.id, "kind" to it.kind, "name" to it.name, "payee" to it.payee, "payee_key" to it.payeeKey, "amount" to rupeesOf(it.amountPaise), "price" to it.pricePaise?.let(::rupeesOf),
        "every" to it.every, "starts_on" to it.startsOn, "due_day" to it.dueDay, "times" to it.times, "times_all" to it.timesAll, "counts_from" to it.countsFrom, "made_on" to it.madeOn,
        "payment_method_id" to it.paymentMethodId, "category_id" to it.categoryId, "done_at" to it.doneAt, "created_at" to it.createdAt, "deleted_at" to it.deletedAt) },
    fromJson = { o, sync -> CommitmentRow(o.getString("id"), o.getString("kind"), o.getString("name"), requireNotNull(o.paise("amount")) { "No amount" }, o.time("created_at") ?: ISO_MILLIS.format(Instant.now()),
        o.text("payee"), o.text("payee_key"), o.paise("price"), o.int("every") ?: 1, o.day("starts_on"), o.int("due_day"), o.int("times"), o.int("times_all"), o.time("counts_from"), o.day("made_on"),
        o.text("payment_method_id"), o.text("category_id"), o.time("done_at"), o.text("deleted_at"), sync) },
    moved = { r, to -> r.copy(id = to(r.id), categoryId = r.categoryId?.let(to), paymentMethodId = r.paymentMethodId?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) },
    laterName = "rent, loans and other commitments")

val TRANSACTIONS = Table<TransactionRow>("transactions", { it.everyTransaction() }, { it.transactionsToSend() }, { dao, id -> dao.transaction(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropTransaction(id) },
    toJson = { json("id" to it.id, "amount" to rupeesOf(it.amountPaise), "direction" to it.direction, "occurred_on" to it.occurredOn, "merchant" to it.merchant,
        "merchant_key" to it.merchantKey, "payment_method_id" to it.paymentMethodId, "category_id" to it.categoryId, "notes" to it.notes, "tags" to it.tags,
        "source" to it.source, "raw_sms" to it.rawSms, "ref_no" to it.refNo, "fingerprint" to it.fingerprint, "created_at" to it.createdAt, "deleted_at" to it.deletedAt,
        "commitment_id" to it.commitmentId) },
    fromJson = { o, sync -> TransactionRow(o.getString("id"), requireNotNull(parsePaise(o.get("amount").toString())) { "The amount ${o.get("amount")} is not a number" },
        if (o.text("direction") == "credit") "credit" else "debit", LocalDate.parse(o.getString("occurred_on")).toString(), o.text("merchant"), o.text("merchant_key"),
        o.text("payment_method_id"), o.text("category_id"), o.text("notes"), o.list("tags"), o.text("source") ?: "import", o.text("raw_sms"), o.text("ref_no"),
        o.text("fingerprint"), ISO_MILLIS.format(o.text("created_at")?.let { OffsetDateTime.parse(it).toInstant() } ?: Instant.now()), o.text("deleted_at"), sync, o.text("commitment_id")) },
    moved = { r, to -> r.copy(id = to(r.id), categoryId = r.categoryId?.let(to), paymentMethodId = r.paymentMethodId?.let(to), commitmentId = r.commitmentId?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) },
    later = listOf(Later(listOf("commitment_id"), "what an entry is a part of")))

val REMINDERS = Table<ReminderRow>("reminders", { it.everyReminder() }, { it.remindersToSend() }, { dao, id -> dao.reminder(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropReminder(id) },
    toJson = { json("id" to it.id, "kind" to it.kind, "payee" to it.payee, "payee_key" to it.payeeKey, "amount" to it.amountPaise?.let(::rupeesOf), "min_amount" to it.minPaise?.let(::rupeesOf),
        "due_on" to it.dueOn, "bank" to it.bank, "last4" to it.last4, "raw_sms" to it.rawSms, "done_at" to it.doneAt, "created_at" to it.createdAt, "deleted_at" to it.deletedAt,
        "payment_method_id" to it.paymentMethodId, "billed_on" to it.billedOn, "commitment_id" to it.commitmentId, "gap_ok" to it.gapOkPaise?.let(::rupeesOf)) },
    fromJson = { o, sync -> ReminderRow(o.getString("id"), o.getString("kind"), o.text("payee"), o.text("payee_key"), o.paise("amount"), o.paise("min_amount"), LocalDate.parse(o.getString("due_on")).toString(),
        o.text("bank"), o.text("last4"), o.text("raw_sms"), o.time("done_at"), o.time("created_at") ?: ISO_MILLIS.format(Instant.now()), o.text("deleted_at"), sync,
        o.text("payment_method_id"), o.day("billed_on"), o.text("commitment_id"), o.paise("gap_ok")) },
    moved = { r, to -> r.copy(id = to(r.id), paymentMethodId = r.paymentMethodId?.let(to), commitmentId = r.commitmentId?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) },
    later = listOf(Later(listOf("payment_method_id", "billed_on"), "the card and date of a bill"), Later(listOf("commitment_id"), "single months of rent and loans"),
        Later(listOf("gap_ok"), "which bills may stay as they are")), laterName = "reminders")

/** In the order of sending: what an entry refers to comes before it. */
val TABLES = listOf(METHODS, CATEGORIES, RULES, COMMITMENTS, TRANSACTIONS, REMINDERS)

private fun json(vararg columns: Pair<String, Any?>) = JSONObject().apply {
    for ((name, value) in columns) put(name, when (value) { null -> JSONObject.NULL; is List<*> -> JSONArray(value); else -> value })
}
private fun rupeesOf(paise: Long): BigDecimal = BigDecimal.valueOf(paise, 2)
/** A balance can be below zero, which an amount never is. */
private fun JSONObject.paise(name: String): Long? = if (isNull(name)) null else try { BigDecimal(get(name).toString()).movePointRight(2).longValueExact() }
    catch (_: ArithmeticException) { throw IllegalArgumentException("$name ${get(name)} has parts of a paisa") }
/** optString() would give the text "null". */
internal fun JSONObject.text(name: String): String? = if (isNull(name)) null else getString(name)
private fun JSONObject.int(name: String): Int? = if (isNull(name)) null else getInt(name)
private fun JSONObject.day(name: String): String? = text(name)?.let { LocalDate.parse(it).toString() }
private fun JSONObject.time(name: String): String? = text(name)?.let { ISO_MILLIS.format(OffsetDateTime.parse(it).toInstant()) }
private fun JSONObject.list(name: String): List<String> = optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
internal fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
