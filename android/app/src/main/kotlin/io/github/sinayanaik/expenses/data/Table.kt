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

// The four synced tables, and their rows as the server and the web app's backup file write them.

internal val ISO_MILLIS: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)   // as JavaScript writes it

/** [fromJson] throws when the row cannot be used. [moved] gives the row and what it refers to other ids. */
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
)

val METHODS = Table<MethodRow>("payment_methods", { it.everyMethod() }, { it.methodsToSend() }, { dao, id -> dao.method(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropMethod(id) },
    toJson = { json("id" to it.id, "name" to it.name, "type" to it.type, "bank" to it.bank, "last4" to it.last4, "keywords" to it.keywords,
        "is_default" to it.isDefault, "archived" to it.archived, "deleted_at" to it.deletedAt) },
    fromJson = { o, sync -> MethodRow(o.getString("id"), o.getString("name"), o.text("type") ?: "bank_account", o.text("bank"), o.text("last4"), o.list("keywords"),
        o.optBoolean("is_default"), o.optBoolean("archived"), o.text("deleted_at"), sync) },
    moved = { r, to -> r.copy(id = to(r.id)) }, withSync = { r, sync -> r.copy(sync = sync) })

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

val TRANSACTIONS = Table<TransactionRow>("transactions", { it.everyTransaction() }, { it.transactionsToSend() }, { dao, id -> dao.transaction(id) }, { dao, r -> dao.put(r) }, { dao, id -> dao.dropTransaction(id) },
    toJson = { json("id" to it.id, "amount" to BigDecimal.valueOf(it.amountPaise, 2), "direction" to it.direction, "occurred_on" to it.occurredOn, "merchant" to it.merchant,
        "merchant_key" to it.merchantKey, "payment_method_id" to it.paymentMethodId, "category_id" to it.categoryId, "notes" to it.notes, "tags" to it.tags,
        "source" to it.source, "raw_sms" to it.rawSms, "ref_no" to it.refNo, "fingerprint" to it.fingerprint, "created_at" to it.createdAt, "deleted_at" to it.deletedAt) },
    fromJson = { o, sync -> TransactionRow(o.getString("id"), requireNotNull(parsePaise(o.get("amount").toString())) { "The amount ${o.get("amount")} is not a number" },
        if (o.text("direction") == "credit") "credit" else "debit", LocalDate.parse(o.getString("occurred_on")).toString(), o.text("merchant"), o.text("merchant_key"),
        o.text("payment_method_id"), o.text("category_id"), o.text("notes"), o.list("tags"), o.text("source") ?: "import", o.text("raw_sms"), o.text("ref_no"),
        o.text("fingerprint"), ISO_MILLIS.format(o.text("created_at")?.let { OffsetDateTime.parse(it).toInstant() } ?: Instant.now()), o.text("deleted_at"), sync) },
    moved = { r, to -> r.copy(id = to(r.id), categoryId = r.categoryId?.let(to), paymentMethodId = r.paymentMethodId?.let(to)) }, withSync = { r, sync -> r.copy(sync = sync) })

/** In the order of sending: what an entry refers to comes before it. */
val TABLES = listOf(METHODS, CATEGORIES, RULES, TRANSACTIONS)

private fun json(vararg columns: Pair<String, Any?>) = JSONObject().apply {
    for ((name, value) in columns) put(name, when (value) { null -> JSONObject.NULL; is List<*> -> JSONArray(value); else -> value })
}
/** optString() would give the text "null". */
internal fun JSONObject.text(name: String): String? = if (isNull(name)) null else getString(name)
private fun JSONObject.list(name: String): List<String> = optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
internal fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
