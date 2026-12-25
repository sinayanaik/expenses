package io.github.sinayanaik.expenses

import io.github.sinayanaik.expenses.data.TABLES
import io.github.sinayanaik.expenses.sync.Answer
import io.github.sinayanaik.expenses.sync.Http
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder

const val PROJECT = "https://abcd1234.supabase.co"
const val PUBLIC_KEY = "sb_publishable_test_key"

/** The columns that each part of supabase/update.sql added to a table. */
private val STEPS = mapOf("payment_methods" to listOf(listOf("balance", "balance_at", "credit_limit", "bill_day", "pays_from"), listOf("due_day", "due_after", "limit_from"), listOf("pay_later")),
    "transactions" to listOf(emptyList(), emptyList(), listOf("commitment_id")),
    "reminders" to listOf(emptyList(), listOf("payment_method_id", "billed_on"), listOf("commitment_id"), listOf("gap_ok")))
/** The tables that it added, and with which part. */
private val NEW_TABLES = mapOf("reminders" to 1, "commitments" to 3)
/** With all of supabase/update.sql. */
const val NEWEST = 4

/** A Supabase project in memory: as much of its answers as the app looks at. supabase/schema.sql says what a row must be. */
class FakeSupabase(private val pageSize: Int = 1000) : Http {
    val tables = TABLES.associate { it.name to linkedMapOf<String, JSONObject>() }
    val calls = mutableListOf<String>()
    var offline = false
    var code = "123456"
    var userId = "00000000-0000-4000-8000-000000000001"
    var email = "me@example.com"
    /** How much of supabase/update.sql the project has had: 0 is none of it, 1 knows account balances and reminders, 2 also the bills of cards, 3 also commitments, [NEWEST] also what you left of a bill. */
    var sql = NEWEST
    private var ticks = 0
    private var tokens = 0
    private val access = mutableSetOf<String>()
    private val refresh = mutableSetOf<String>()
    /** Runs while a request is on its way. */
    var during: suspend (String) -> Unit = {}

    fun rows(table: String) = tables.getValue(table).values.toList()
    fun live(table: String) = rows(table).filter { it.isNull("deleted_at") }
    /** As another device would. */
    fun put(table: String, vararg columns: Pair<String, Any?>) = store(table, JSONObject().apply { columns.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
    fun endSessions() { access.clear(); refresh.clear() }
    fun expireAccess() = access.clear()

    private fun store(table: String, row: JSONObject) {
        val old = tables.getValue(table)[row.getString("id")]
        val merged = JSONObject(old?.toString() ?: """{"deleted_at":null}""")
        for (k in STEPS[table].orEmpty().take(sql).flatten()) if (!merged.has(k)) merged.put(k, JSONObject.NULL)
        for (k in row.keys()) merged.put(k, row.get(k))
        ticks++
        // Microseconds and an offset, as Postgres writes them: "+" must survive the next request's address
        tables.getValue(table)[row.getString("id")] = merged.put("user_id", userId).put("updated_at", "2026-10-26T10:%02d:%02d.000001+00:00".format(ticks / 60, ticks % 60))
    }

    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
        if (offline) throw IOException("No route to host")
        val (path, query) = (url.removePrefix(PROJECT).split('?', limit = 2) + "").let { it[0] to it[1] }
        val asked = query.split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        calls += "$method $path"
        during("$method $path")
        if (headers["apikey"] != PUBLIC_KEY) return Answer(401, """{"message":"Invalid API key"}""")
        return when {
            path == "/auth/v1/settings" -> Answer(200, "{}")
            path == "/auth/v1/otp" -> Answer(200, "{}")
            path == "/auth/v1/verify" -> JSONObject(body!!).let { if (it.getString("token") == code && it.getString("type") == "email") session() else Answer(403, """{"code":403,"error_code":"otp_expired","msg":"Token has expired or is invalid"}""") }
            path == "/auth/v1/token" -> if (refresh.remove(JSONObject(body!!).getString("refresh_token"))) session() else Answer(400, """{"code":400,"error_code":"refresh_token_not_found","msg":"Invalid Refresh Token"}""")
            path == "/auth/v1/logout" -> Answer(204, "")
            headers["Authorization"]?.removePrefix("Bearer ") !in access -> Answer(401, """{"code":"PGRST301","message":"JWT expired"}""")
            sql < (NEW_TABLES[path.substringAfterLast('/')] ?: 0) -> Answer(404, """{"code":"PGRST205","details":null,"hint":null,"message":"Could not find the table 'public.${path.substringAfterLast('/')}' in the schema cache"}""")
            method == "GET" -> tables.getValue(path.substringAfterLast('/')).values.filter { it.getString("updated_at") > asked.getValue("updated_at").removePrefix("gt.") }
                .sortedBy { it.getString("updated_at") }.take(minOf(pageSize, asked.getValue("limit").toInt())).let { Answer(200, JSONArray(it).toString()) }
            else -> upsert(path.substringAfterLast('/'), JSONArray(body!!), onlyNew = "ignore-duplicates" in headers.getValue("Prefer"))
        }
    }

    private fun session(): Answer {
        val n = ++tokens
        access += "access$n"; refresh += "refresh$n"
        return Answer(200, """{"access_token":"access$n","refresh_token":"refresh$n","expires_in":3600,"user":{"id":"$userId","email":"$email"}}""")
    }

    /** All or nothing, as one statement is. */
    private fun upsert(table: String, rows: JSONArray, onlyNew: Boolean): Answer {
        val all = List(rows.length()) { rows.getJSONObject(it) }
        STEPS[table].orEmpty().drop(sql).flatten().firstOrNull { k -> all.any { it.has(k) } }?.let {
            return Answer(400, """{"code":"PGRST204","details":null,"hint":null,"message":"Could not find the '$it' column of '$table' in the schema cache"}""")
        }
        for (row in all) problem(table, row)?.let { (code, why) -> return Answer(409, JSONObject().put("code", code).put("message", why).toString()) }
        for (row in all) if (!onlyNew || row.getString("id") !in tables.getValue(table)) store(table, row)
        return Answer(201, "")
    }

    private fun problem(table: String, row: JSONObject): Pair<String, String>? {
        for (local in listOf("dirty", "_v", "seed", "stable_key", "updated_at", "user_id", "amount_paise", "price_paise")) if (row.has(local)) return "PGRST" to "Column $local does not exist"
        for ((column, parent) in listOf("category_id" to "categories", "payment_method_id" to "payment_methods", "pays_from" to "payment_methods", "limit_from" to "payment_methods", "commitment_id" to "commitments"))
            if (!row.isNull(column) && row.getString(column) !in tables.getValue(parent)) return "23503" to "insert on $table violates foreign key constraint on $column"
        for (unique in listOf("fingerprint", "merchant_key")) if (table == (if (unique == "fingerprint") "transactions" else "merchant_rules") && !row.isNull(unique) &&
            tables.getValue(table).values.any { it.getString("id") != row.getString("id") && !it.isNull(unique) && it.getString(unique) == row.getString(unique) }) return "23505" to "duplicate key value violates unique constraint on $unique"
        return null
    }
}
