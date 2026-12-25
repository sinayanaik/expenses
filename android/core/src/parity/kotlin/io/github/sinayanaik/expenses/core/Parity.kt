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
    cards(g.getValue("cards").jsonObject, ::check)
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
    val linked = g.getValue("links").jsonObject
    links(linked, linked.money().map { it.second }, methods, known, today, zone, check)
    check("csv", g.text("csv"), toCsv(entries, known))
    check("csv of October", g.text("csvOctober"), toCsv(entries, known, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), messages = false))
}

/** js/stats.js and js/filter.js: what each total is, and the entries that it opens. */
private fun links(g: JsonObject, rows: List<Money>, methods: List<Method>, known: Known, today: LocalDate, zone: ZoneId, check: (String, Any?, Any?) -> Unit) {
    // No live name for what was deleted, as when the app reads its database
    val live = Known(methods.filterNot { it.deleted }, known.categories)
    for (month in g.rows("months")) {
        val period = Period.Month(YearMonth.parse(month.text("month")!!))
        fun opens(f: Filter) = rows.filter { it.date in period && f.accepts(it, null, live) }.map { it.id }
        fun JsonObject.opened() = strings("ids")
        val s = stats(rows, live, period, today)
        val web = month.getValue("stats").jsonObject
        val kinds = listOf("spent" to Kind.SPENT, "received" to Kind.RECEIVED, "net" to Kind.NET).map { (name, kind) -> web.getValue(name).jsonObject to kind } +
            web.rows("parts").map { it to Kind.valueOf(it.text("key")!!.uppercase()) }
        for ((w, kind) in kinds) check("${period.month} $kind", listOf(w.text("label"), w.text("paise"), w.text("count"), w.text("before"), w.opened()),
            s.sums.getValue(kind).let { listOf(kind.label, "${it.paise}", "${it.count}", "${it.before}", opens(Filter(kind = kind))) })
        fun shares(name: String, ours: List<Share>, filter: (String) -> Filter) = check("${period.month} $name", web.rows(name).map { listOf(it.text("key"), it.text("label"), it.text("paise"), it.text("count"), it.text("before"), it.opened()) },
            ours.map { listOf(it.key, it.label, "${it.amountPaise}", "${it.count}", "${it.before}", opens(filter(it.key ?: NONE))) })
        shares("byCategory", s.byCategory) { Filter(categoryId = it, kind = Kind.SPENT) }
        shares("byMethod", s.byMethod) { Filter(methodId = it, kind = Kind.SPENT) }
        shares("byMerchant", s.byMerchant) { Filter(merchantKey = it, kind = Kind.SPENT) }
        shares("byTag", s.byTag) { Filter(tag = it, kind = Kind.SPENT) }
        shares("cashbackByMethod", s.cashbackByMethod) { Filter(methodId = it, kind = Kind.CASHBACK) }
        val accounts = overview(methods, live, rows, period.month, today, zone).accounts
        check("${period.month} sums of accounts", month.rows("accounts").map { a -> a.text("id") to a.rows("sums").map { listOf(it.text("label"), it.text("paise"), it.text("came"), it.opened()) } },
            accounts.map { a -> a.account.id to accountSums(a).map { listOf(it.label, "${it.paise}", "${it.came}", opens(it.filter)) } })
    }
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
        billDay = text("bill_day")?.toInt(), paysFrom = text("pays_from"), dueDay = maybe("due_day")?.toInt(), dueAfter = maybe("due_after")?.toInt(), limitFrom = maybe("limit_from"))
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

private fun instant(text: String?) = text?.let { OffsetDateTime.parse(it).toInstant() }
private fun JsonObject.reminder() = Reminder(text("kind")!!, text("payee"), text("payee_key"), text("amount")?.let(::parsePaise), text("min_amount")?.let(::parsePaise), LocalDate.parse(text("due_on")!!),
    text("bank"), text("last4"), text("raw_sms"), maybe("sure") != "false", id = maybe("id").orEmpty(), doneAt = instant(maybe("done_at")), createdAt = instant(maybe("created_at")), deleted = maybe("deleted_at") != null,
    methodId = maybe("payment_method_id"), billedOn = maybe("billed_on")?.let(LocalDate::parse))
/** The one that was here, with the changes that the web app makes in it. */
private fun JsonObject.changed(by: JsonObject?) = by?.let { JsonObject(this + it).reminder() }

/** js/cards.js */
private fun cards(g: JsonObject, check: (String, Any?, Any?) -> Unit) {
    val zone = ZoneId.of(g.text("zone")!!)
    val categories = g.rows("categories").map { Category(it.text("id")!!, it.text("name")!!, it.text("kind")!!, role = it.text("icon")) }
    // Balances can be below zero, which parsePaise() does not read
    fun JsonObject.paise(key: String) = maybe(key)?.let { java.math.BigDecimal(it).movePointRight(2).longValueExact() }
    fun JsonObject.method() = Method(maybe("id"), maybe("name").orEmpty(), maybe("type") ?: "credit_card", maybe("bank"), maybe("last4"), archived = maybe("archived") == "true", deleted = maybe("deleted_at") != null,
        balancePaise = paise("balance"), balanceAt = instant(maybe("balance_at")), limitPaise = paise("credit_limit"), billDay = maybe("bill_day")?.toInt(), paysFrom = maybe("pays_from"),
        dueDay = maybe("due_day")?.toInt(), dueAfter = maybe("due_after")?.toInt(), limitFrom = maybe("limit_from"))
    fun Flows.sums() = mapOf("spent" to spent, "income" to income, "people" to people, "refund" to refund, "cashback" to cashback, "billIn" to billIn, "billOut" to billOut, "movedIn" to movedIn, "movedOut" to movedOut, "in" to into, "out" to out)
    fun JsonObject.sums() = filterKeys { it != "from" }.mapValues { it.value.jsonPrimitive.content.toLong() }

    for (c in g.rows("cases")) {
        val name = c.text("name")
        val rows = c.rows("rows").map { r -> Money(r.paise("amount")!!, r.text("direction")!!, LocalDate.parse(r.text("occurred_on")!!), r.text("merchant"), r.text("merchant_key"), r.text("category_id"), r.text("payment_method_id"),
            addedAt = instant(r.text("created_at")), id = r.text("id")!!, refNo = r.text("ref_no"), sms = r.text("raw_sms")) }
        val ours = cardsOf(c.rows("reminders").map { it.reminder() }, rows, Known(c.rows("methods").map { it.method() }, categories), LocalDate.parse(c.text("today")!!), zone)
        val web = c.getValue("expect").jsonObject
        check("$name: due", web.strings("due"), ours.due.map { it.reminder.id })
        check("$name: totals", listOf("due", "bills", "noAmount", "overdue", "minimum", "noMinimum", "owed", "notKnown", "limit", "used", "billOnly").map { web.getValue("totals").jsonObject.text(it) },
            ours.totals.run { listOf(due, bills, noAmount, overdue, minimum, noMinimum, owed, notKnown, limit, used, billOnly).map { it?.toString() } })
        check("$name: cards", web.rows("cards").map { it.text("id") }, ours.cards.map { it.card.id })
        for ((w, s) in web.rows("cards").zip(ours.cards)) {
            val known = w["known"] as? JsonObject
            val next = w["next"] as? JsonObject
            val since = w["since"] as? JsonObject
            check("$name: ${s.card.id}", listOf(w.text("owed"), known?.text("day"), known?.text("bill"), w.text("limit"), w.text("left"), "${w.strings("shares")}", next?.text("made"), next?.text("due"), since?.text("from")),
                listOf(s.owed, s.knownOn, s.knownBill, s.limit, s.left, s.shares.map { it.id }, s.next?.made, s.next?.due, s.sinceDay).map { it?.toString() })
            if (since != null) check("$name: since the bill of ${s.card.id}", since.sums(), s.since.sums())
            check("$name: bills of ${s.card.id}", w.rows("bills").map { b -> listOf("id", "account", "state", "paid", "left", "overdue", "interest", "made", "due", "total", "least", "estimated", "paidOn", "late").map(b::text) + "${b.strings("payments")}" },
                s.bills.map { b -> listOf(b.reminder.id, b.account?.id, b.state.name.lowercase(), b.paidPaise, b.leftPaise, b.overdue, b.interest, b.made, b.due, b.totalPaise, b.reminder.minPaise, b.estimated, b.paidOn, b.late, b.payments.map { it.id }).map { it?.toString() } })
            for ((x, b) in w.rows("bills").zip(s.bills)) check("$name: what the bill of ${b.made} should be", (x["check"] as? JsonObject)?.let { k ->
                val before = k.getValue("before").jsonObject
                listOf(before.text("paise"), before.text("day"), before.text("bill"), before.text("estimated"), k.text("from"), "${k.getValue("sums").jsonObject.sums()}", k.text("bank"), k.text("expected"), k.text("difference")) },
                b.check?.run { listOf(beforePaise, beforeDay, beforeBill, beforeEstimated, from, sums.sums(), bankPaise, expected, difference).map { it?.toString() } })
        }
    }
    for (d in g.rows("days")) {
        val card = d.getValue("card").jsonObject.method()
        val day = LocalDate.parse(d.text("day")!!)
        check("made and due, from $day", listOf(d.text("made"), d.text("due")), listOf(madeBefore(card, day), dueAfter(card, day)).map { it?.toString() })
    }
    for ((n, row) in g.rows("asked").withIndex()) {
        val here = row.getValue("here").jsonObject
        val r = row.getValue("r").jsonObject.reminder()
        check("the same bill $n", listOf(row.text("asked"), row.text("key")), listOf("${alreadyAsked(r, listOf(here.reminder()), row.rows("methods").map { it.method() }) != null}", reminderKey(r)))
        check("what its message changes $n", here.changed(row["change"] as? JsonObject), newerWords(here.reminder(), r))
    }
}

/** js/reminders.js */
private fun reminders(g: JsonObject, check: (String, Any?, Any?) -> Unit) {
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
        val here = row.getValue("here").jsonObject
        val r = row.getValue("r").jsonObject.reminder()
        check("asked again $n", row.text("asked"), "${alreadyAsked(r, listOf(here.reminder())) != null}")
        check("what the message changes $n", here.changed(row["change"] as? JsonObject), newerWords(here.reminder(), r))
    }
}

private fun JsonObject.text(key: String): String? = getValue(key).jsonPrimitive.contentOrNull
/** Null also when it is not there at all. */
private fun JsonObject.maybe(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
private fun JsonObject.texts(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.contentOrNull }
private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }
