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
    val past = g.rows("past").map { PastEntry(it.text("id")!!, it.text("category_id"), null, null, emptyList(), it.text("occurred_on")!!, it.text("created_at")!!,
        direction = it.text("direction")!!, refNo = it.text("ref_no"), sms = it.text("raw_sms")) }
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

        val d = draftFromSms(sms, receivedOn, Known(methods, categories, rules, past))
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
    reminders(g.getValue("reminders").jsonObject, ::check)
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
    fun JsonObject.methods() = rows("methods").map { Method(it.text("id"), it.text("name")!!, it.text("type")!!, archived = it.text("archived") == "true", deleted = it.text("deleted_at") != null,
        balancePaise = it.paise("balance"), balanceAt = instant(it.text("balance_at")), limitPaise = it.paise("credit_limit"), billDay = it.text("bill_day")?.toInt(), paysFrom = it.text("pays_from")) }
    fun JsonObject.money() = rows("rows").map { r -> r to Money(r.paise("amount")!!, r.text("direction")!!, LocalDate.parse(r.text("occurred_on")!!), r.text("merchant"), r.text("merchant_key"), r.text("category_id"), r.text("payment_method_id"),
            r.strings("tags"), instant(r.text("created_at")), r.text("id")!!, r.text("ref_no"), r.text("raw_sms")) }
    val methods = g.methods()
    val entries = g.money().map { (r, money) -> CsvEntry(money, r.text("notes"), r.text("source")!!, r.text("ref_no"), r.text("raw_sms")) }
    val known = Known(methods, categories)
    check("flows", g.strings("flows"), entries.map { flowOf(it.money, known).name.lowercase() })

    val said = g.getValue("said").jsonObject
    accounts(g.getValue("overview").jsonObject, overview(methods, known, entries.map { it.money }, YearMonth.parse(g.text("month")!!), today, zone), check)
    accounts(said.getValue("overview").jsonObject, overview(said.methods(), Known(said.methods(), categories), said.money().map { it.second }, YearMonth.parse(g.text("month")!!), today, zone), check)
    val back = g.getValue("refunds").jsonObject
    val refunds = refundsOf(back.money().map { it.second }, known)
    check("what came back", back.rows("back").associate { it.text("id")!! to it.text("paise")!!.toLong() }, refunds.back)
    check("purchase of each refund", back.rows("purchase").associate { it.text("id")!! to it.text("purchase") }, refunds.purchase.mapValues { it.value.id })
    for (c in g.rows("cycles")) check("bill on ${c.text("day")} seen from ${c.text("today")}", listOf(c.text("from"), c.text("bill")),
        billCycle(c.text("day")!!.toInt(), LocalDate.parse(c.text("today")!!)).let { listOf(it.from.toString(), it.bill.toString()) })
    check("csv", g.text("csv"), toCsv(entries, known))
    check("csv of October", g.text("csvOctober"), toCsv(entries, known, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), messages = false))
}

private fun accounts(web: JsonObject, ours: Overview, check: (String, Any?, Any?) -> Unit) {
    check("have and owe", listOf(web.text("have"), web.text("owe")), listOf(ours.have, ours.owe).map { it?.toString() })
    check("accounts", web.rows("accounts").map { it.text("id") }, ours.accounts.map { it.account.id })
    for ((w, a) in web.rows("accounts").zip(ours.accounts)) {
        val m = a.month
        check("account ${a.account.id}", listOf(w.text("side"), w.text("balance"), w.text("said"), w.text("left"), w.strings("entries")),
            listOf(a.side?.name?.lowercase(), a.balance?.toString(), a.said?.toString(), a.left?.toString(), a.entries.map { it.id }))
        check("month of ${a.account.id}", w.getValue("month").jsonObject.mapValues { it.value.jsonPrimitive.content.toLong() },
            mapOf("spent" to m.spent, "income" to m.income, "people" to m.people, "refund" to m.refund, "cashback" to m.cashback, "billIn" to m.billIn, "billOut" to m.billOut,
                "movedIn" to m.movedIn, "movedOut" to m.movedOut, "in" to m.into, "out" to m.out))
        check("bill of ${a.account.id}", (w["cycle"] as? JsonObject)?.let { listOf(it.text("from"), it.text("bill"), it.text("spent")) },
            a.cycle?.let { listOf(it.from.toString(), it.bill.toString(), it.spentPaise.toString()) })
    }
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

/** js/reminders.js */
private fun reminders(g: JsonObject, check: (String, Any?, Any?) -> Unit) {
    fun instant(text: String?) = text?.let { OffsetDateTime.parse(it).toInstant() }
    fun JsonObject.reminder() = Reminder(text("kind")!!, text("payee"), text("payee_key"), text("amount")?.let(::parsePaise), text("min_amount")?.let(::parsePaise), LocalDate.parse(text("due_on")!!),
        text("bank"), text("last4"), text("raw_sms"), this["sure"]?.jsonPrimitive?.contentOrNull != "false", id = this["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        doneAt = this["done_at"]?.jsonPrimitive?.contentOrNull.let(::instant), createdAt = this["created_at"]?.jsonPrimitive?.contentOrNull.let(::instant), deleted = this["deleted_at"]?.jsonPrimitive?.contentOrNull != null)
    val received = LocalDate.parse(g.text("received")!!)
    for (row in g.rows("read")) {
        val sms = row.text("sms")!!
        val web = row["reminder"] as? JsonObject
        val ours = readReminder(sms, received)
        check("reminder in \"${sms.take(40)}\"", web?.reminder(), ours)
        check("key of \"${sms.take(40)}\"", web?.text("key"), ours?.let(::reminderKey))
        check("reminder by hand from \"${sms.take(40)}\"", row.getValue("draft").jsonObject.reminder(), draftReminder(sms, received))
    }
    val methods = g.rows("methods").map { Method(it.text("id"), it.text("name")!!, it.text("type")!!, it.text("bank"), it.text("last4"), it.strings("keywords")) }
    val categories = g.rows("categories").map { Category(it.text("id")!!, it.text("name")!!, it.text("kind")!!, role = it.text("icon")) }
    val rows = g.rows("rows").map { Money(parsePaise(it.text("amount")!!)!!, it.text("direction")!!, LocalDate.parse(it.text("occurred_on")!!), it.text("merchant"), it.text("merchant_key"), it.text("category_id"), it.text("payment_method_id"), id = it.text("id")!!) }
    val ours = comingUp(g.rows("reminders").map { it.reminder() }, rows, Known(methods, categories), LocalDate.parse(g.text("today")!!), ZoneId.of(g.text("zone")!!))
    check("coming up", g.rows("comingUp").map { listOf(it.text("id"), it.text("title"), it.text("account"), it.text("state"), it.text("paid"), it.text("left"), it.text("overdue")) },
        ours.map { listOf(it.reminder.id, it.title, it.account?.id, it.state.name.lowercase(), it.paidPaise.toString(), it.leftPaise?.toString(), it.overdue.toString()) })
    for ((n, row) in g.rows("again").withIndex()) {
        val here = row.getValue("here").jsonObject.reminder()
        val r = row.getValue("r").jsonObject.reminder()
        check("asked again $n", listOf(row.text("asked"), (row["change"] is JsonObject).toString()), listOf((alreadyAsked(r, listOf(here)) != null).toString(), saysMore(here, r).toString()))
    }
}

private fun JsonObject.text(key: String): String? = getValue(key).jsonPrimitive.contentOrNull
private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
private fun JsonObject.texts(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.contentOrNull }
private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }
