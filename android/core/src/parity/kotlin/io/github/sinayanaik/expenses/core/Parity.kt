package io.github.sinayanaik.expenses.core

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * Compares this port with golden.json, which tests/export-golden.mjs writes from the web app's own code.
 * Shared by the desktop test and the on-device test, because Android has a different regex engine.
 * Returns one line per difference.
 */
fun parityDifferences(goldenJson: String): List<String> {
    val g = Json.parseToJsonElement(goldenJson).jsonObject
    val receivedOn = LocalDate.parse(g.text("receivedOn")!!)
    val categories = g.rows("categories").map { Category(it.text("id")!!, it.text("name")!!, it.text("kind")!!) }
    val methods = g.rows("methods").map { Method(it.text("id"), it.text("name")!!, it.text("type")!!, it.text("bank"), it.text("last4"), it.strings("keywords")) }
    val out = mutableListOf<String>()
    fun check(where: String, expected: Any?, got: Any?) { if (expected != got) out += "$where: web has <$expected>, Android has <$got>" }

    for (row in g.rows("sms")) {
        val sms = row.text("sms")!!
        val rules = row.rows("rules").map { Rule(it.text("merchant_key")!!, it.text("category_id"), it.text("payment_method_id")) }
        val p = parseSms(sms, receivedOn)
        val pm = matchPaymentMethod(p, methods)
        val cat = suggestCategory(p, rules, categories)
        val got = mapOf(
            "amount" to p.amountPaise?.let(::plainAmount), "direction" to p.direction, "date" to p.date, "bank" to p.bank,
            "instrumentType" to p.instrumentType, "last4" to p.last4, "viaUpi" to p.viaUpi.toString(), "merchant" to p.merchant,
            "merchantKey" to p.merchantKey, "ref" to p.ref, "balance" to p.balancePaise?.let(::plainAmount), "raw" to p.raw, "fingerprint" to fingerprint(p),
            "methodId" to pm.method?.id, "methodName" to pm.method?.name, "methodType" to pm.method?.type, "methodIsNew" to pm.isNew.toString(),
            "category" to cat.category?.name, "categorySource" to cat.source,
        )
        val expect = row.getValue("expect").jsonObject
        check("fields of \"${sms.take(40)}\"", expect.keys - "warnings" - "firstNames", got.keys)
        got.forEach { (k, v) -> check("$k of \"${sms.take(40)}\"", expect.text(k), v) }
        check("first names in \"${sms.take(40)}\"", expect.texts("firstNames"), p.seen.merchants)
        check("warnings of \"${sms.take(40)}\"", expect.strings("warnings"), p.warnings)

        val d = draftFromSms(sms, receivedOn, Known(methods, categories, rules))
        val draft = mapOf(
            "amount" to d.sms.amountPaise?.let(::plainAmount), "direction" to d.sms.direction, "date" to d.date.toString(), "merchant" to d.sms.merchant,
            "methodId" to d.methodId, "newMethod" to d.newMethod?.name, "categoryId" to d.categoryId,
            "learned" to (d.categorySource == "learned").toString(), "ref" to d.sms.ref, "raw" to d.sms.raw, "fingerprint" to d.fingerprint,
            "rowId" to stableId("local" + transactionKey(d.fingerprint)),
        )
        val webDraft = row.getValue("draft").jsonObject
        check("draft fields of \"${sms.take(40)}\"", webDraft.keys, draft.keys)
        draft.forEach { (k, v) -> check("draft $k of \"${sms.take(40)}\"", webDraft.text(k), v) }
    }
    for (row in g.rows("split")) check("splitMessages", row.strings("parts"), splitMessages(row.text("text")!!))
    for (row in g.rows("merchantKeys")) check("merchantKey(${row.text("name")})", row.text("key"), merchantKey(row.text("name")))
    for (row in g.rows("brands")) check("brandOf(${row.text("name")})", listOf(row.text("brand"), row.text("category")), brandOf(row.text("name")).let { listOf(it?.name, it?.category) })
    money(g.getValue("money").jsonObject, ::check)
    tidy(g.getValue("tidy").jsonObject, ::check)
    for (row in g.rows("stableIds")) check("stableId(${row.text("text")})", row.text("id"), stableId(row.text("text")!!))
    return out
}

/** Sums, balances and the spreadsheet: js/accounts.js and js/csv.js. */
private fun money(g: JsonObject, check: (String, Any?, Any?) -> Unit) {
    val zone = ZoneId.of(g.text("zone")!!)
    val today = LocalDate.parse(g.text("today")!!)
    fun instant(text: String?) = text?.let { OffsetDateTime.parse(it).toInstant() }
    fun JsonObject.paise(key: String) = text(key)?.let(::parsePaise)
    val categories = g.rows("categories").map { Category(it.text("id")!!, it.text("name")!!, it.text("kind")!!, role = it.text("icon")) }
    val methods = g.rows("methods").map { Method(it.text("id"), it.text("name")!!, it.text("type")!!, archived = it.text("archived") == "true", deleted = it.text("deleted_at") != null,
        balancePaise = it.paise("balance"), balanceAt = instant(it.text("balance_at")), limitPaise = it.paise("credit_limit"), billDay = it.text("bill_day")?.toInt(), paysFrom = it.text("pays_from")) }
    val entries = g.rows("rows").map { r ->
        CsvEntry(Money(r.paise("amount")!!, r.text("direction")!!, LocalDate.parse(r.text("occurred_on")!!), r.text("merchant"), r.text("merchant_key"), r.text("category_id"), r.text("payment_method_id"),
            r.strings("tags"), instant(r.text("created_at"))), r.text("notes"), r.text("source")!!, r.text("ref_no"), r.text("raw_sms"))
    }
    val known = Known(methods, categories)
    val ids = entries.map { it.money }.zip(g.rows("rows").map { it.text("id") }).toMap()
    check("flows", g.strings("flows"), entries.map { flowOf(it.money, known).name.lowercase() })

    val web = g.getValue("overview").jsonObject
    val ours = overview(methods, known, entries.map { it.money }, YearMonth.parse(g.text("month")!!), today, zone)
    check("have and owe", listOf(web.text("have"), web.text("owe")), listOf(ours.have, ours.owe).map { it?.toString() })
    check("accounts", web.rows("accounts").map { it.text("id") }, ours.accounts.map { it.account.id })
    for ((w, a) in web.rows("accounts").zip(ours.accounts)) {
        val m = a.month
        check("account ${a.account.id}", listOf(w.text("side"), w.text("balance"), w.text("left"), w.strings("entries")),
            listOf(a.side?.name?.lowercase(), a.balance?.toString(), a.left?.toString(), a.entries.map { ids[it] }))
        check("month of ${a.account.id}", w.getValue("month").jsonObject.mapValues { it.value.jsonPrimitive.content.toLong() },
            mapOf("spent" to m.spent, "income" to m.income, "people" to m.people, "refund" to m.refund, "cashback" to m.cashback, "billIn" to m.billIn, "billOut" to m.billOut,
                "movedIn" to m.movedIn, "movedOut" to m.movedOut, "in" to m.into, "out" to m.out))
        check("bill of ${a.account.id}", (w["cycle"] as? JsonObject)?.let { listOf(it.text("from"), it.text("bill"), it.text("spent")) },
            a.cycle?.let { listOf(it.from.toString(), it.bill.toString(), it.spentPaise.toString()) })
    }
    for (c in g.rows("cycles")) check("bill on ${c.text("day")} seen from ${c.text("today")}", listOf(c.text("from"), c.text("bill")),
        billCycle(c.text("day")!!.toInt(), LocalDate.parse(c.text("today")!!)).let { listOf(it.from.toString(), it.bill.toString()) })
    check("csv", g.text("csv"), toCsv(entries, known))
    check("csv of October", g.text("csvOctober"), toCsv(entries, known, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), messages = false))
}

/** js/tidy.js, and the categories a new device starts with. */
private fun tidy(g: JsonObject, check: (String, Any?, Any?) -> Unit) {
    fun JsonObject.category() = Category(text("id")!!, text("name")!!, text("kind")!!, text("sort_order")!!.toInt(), text("deleted_at") != null, text("icon"))
    fun JsonObject.method() = Method(text("id"), text("name")!!, text("type")!!, text("bank"), text("last4"), strings("keywords"), text("is_default") == "true",
        balancePaise = text("balance")?.let(::parsePaise), balanceAt = text("balance_at")?.let { OffsetDateTime.parse(it).toInstant() }, limitPaise = text("credit_limit")?.let(::parsePaise),
        billDay = text("bill_day")?.toInt(), paysFrom = text("pays_from"))
    check("starters", g.rows("starters").map { listOf(it.text("name"), it.text("kind"), it.text("icon"), it.text("key")) }, STARTER_CATEGORIES.map { listOf(it.name, it.kind, it.role, it.key) })

    for (list in g.rows("lists")) {
        val ours = shorterList(list.rows("categories").map { it.category() })
        val web = list["plan"] as? JsonObject
        check("shorter list: ${list.text("name")}", web?.rows("keep")?.map { Kept(it.text("id")!!, it.text("name")!!, it.text("sort_order")!!.toInt()) }, ours?.keep)
        check("moves: ${list.text("name")}", web?.rows("moves")?.map { CategoryMove(it.text("id")!!, it.text("name")!!, it.text("to")!!, it.text("tag")) }, ours?.moves)
    }
    for (pair in g.rows("merged")) {
        val into = pair.getValue("into").jsonObject
        check("merged into ${into.text("name")}", JsonObject(into + pair.getValue("result").jsonObject).method(), mergedMethod(pair.getValue("from").jsonObject.method(), into.method()))
    }
    val categories = g.rows("categories").map { it.category() }
    val rules = g.rows("rules").map { Rule(it.text("merchant_key")!!, it.text("category_id"), it.text("payment_method_id")) }
    val better = g.rows("entries").mapNotNull { t ->
        val entry = t.getValue("entry").jsonObject.run { FromSms(text("id")!!, text("raw_sms"), text("direction")!!, text("merchant"), text("merchant_key"), text("ref_no"), text("category_id")) }
        val patch = t["patch"] as? JsonObject
        fun now(key: String, before: String?) = if (patch != null && key in patch) patch.text(key) else before
        val web = entry.copy(merchant = now("merchant", entry.merchant), merchantKey = now("merchant_key", entry.merchantKey), refNo = now("ref_no", entry.refNo), categoryId = now("category_id", entry.categoryId))
        val ours = betterEntry(entry, rules, categories)
        check("improved: ${entry.id}", web.takeIf { patch != null }, ours?.after)
        ours
    }
    check("wrong rules", g.strings("wrongRules"), wrongRules(better, emptyList(), rules, categories))
}

private fun JsonObject.text(key: String): String? = getValue(key).jsonPrimitive.contentOrNull
private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
private fun JsonObject.texts(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.contentOrNull }
private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }
