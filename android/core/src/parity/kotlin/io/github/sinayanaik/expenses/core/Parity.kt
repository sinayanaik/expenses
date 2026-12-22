package io.github.sinayanaik.expenses.core

import kotlinx.serialization.json.*
import java.time.LocalDate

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
            "merchantKey" to p.merchantKey, "ref" to p.ref, "raw" to p.raw, "fingerprint" to fingerprint(p),
            "methodId" to pm.method?.id, "methodName" to pm.method?.name, "methodType" to pm.method?.type, "methodIsNew" to pm.isNew.toString(),
            "category" to cat.category?.name, "categorySource" to cat.source,
        )
        val expect = row.getValue("expect").jsonObject
        check("fields of \"${sms.take(40)}\"", expect.keys - "warnings", got.keys)
        got.forEach { (k, v) -> check("$k of \"${sms.take(40)}\"", expect.text(k), v) }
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
    for (row in g.rows("stableIds")) check("stableId(${row.text("text")})", row.text("id"), stableId(row.text("text")!!))
    return out
}

private fun JsonObject.text(key: String): String? = getValue(key).jsonPrimitive.contentOrNull
private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }
