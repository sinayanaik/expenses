package io.github.sinayanaik.expenses.core

import java.util.Locale

// Tidying up what is there: a shorter list of categories, two accounts that are one, and saved entries that this
// version reads better than the one that saved them. A port of js/tidy.js, compared through golden.json.

// ---- Fewer categories ----------------------------------------------------------------

/** What stays but gets another name or place in the list. */
data class Kept(val id: String, val name: String, val sortOrder: Int)
/** What goes into another one. Its entries get its old name as a tag. */
data class CategoryMove(val id: String, val name: String, val to: String, val tag: String?)
data class ShortList(val keep: List<Kept>, val moves: List<CategoryMove>)

/** The old category that is renamed: new phones make Bills and Other with its id. */
val FIRST_OF = mapOf("Bills" to "Bills & utilities", "Other" to "Entertainment")

/** Which categories go into which, or null when there is nothing to do. Only starter categories that still have their first name: yours are left alone. */
fun shorterList(categories: List<Category>): ShortList? {
    val live = categories.filterNot { it.deleted }
    val all = live.filter { it.kind == "expense" }
    fun named(name: String) = all.firstOrNull { it.name == name }
    if (HOME_OF.keys.none { named(it) != null }) return null
    val names = mutableMapOf<String, String>()
    val moves = mutableListOf<CategoryMove>()
    for (target in HOME_OF.values.distinct()) {
        val parts = HOME_OF.filterValues { it == target }.keys.mapNotNull(::named)
        // One of them is renamed rather than replaced, so that its id stays what it is on your other devices
        if (parts.isEmpty()) continue
        val there = all.firstOrNull { it.name.equals(target, ignoreCase = true) }
        val home = there ?: parts.firstOrNull { it.name == FIRST_OF[target] } ?: parts.first()
        if (there == null) names[home.id] = target
        for (c in parts) {
            val tag = if (c.name == FIRST_OF["Bills"]) null else c.name.lowercase(Locale.ROOT)      // Bills says the same
            if (c !== home || tag != null) moves += CategoryMove(c.id, c.name, home.id, tag)
        }
    }
    val gone = moves.filter { it.id != it.to }.map { it.id }.toSet()
    val keep = live.filter { it.id !in gone }.mapNotNull { c ->
        val name = names[c.id] ?: c.name
        val at = SHORT_LIST.indexOf(name).takeIf { it >= 0 } ?: c.sortOrder
        Kept(c.id, name, at).takeIf { name != c.name || at != c.sortOrder }
    }
    return ShortList(keep, moves)
}

// ---- Two accounts that are one -------------------------------------------------------

/** [into], with what only [from] knows. Its next SMS is then recognised. */
fun mergedMethod(from: Method, into: Method): Method {
    val extra = if (from.last4 != null && into.last4 != null && from.last4 != into.last4) listOf("x", "*", "a/c ", "ending ", "ending with ").map { it + from.last4 } else emptyList()
    val balance = if (into.balancePaise != null || from.balancePaise == null) into else from
    // A due day or a number of days after the bill, whichever one of them has: never one of each
    val due = if (into.dueDay != null || into.dueAfter != null) into else from
    // The account that one of them refers to, but not each other
    fun other(of: (Method) -> String?) = listOf(of(into), of(from)).firstOrNull { it != null && it != into.id && it != from.id }
    return into.copy(
        last4 = into.last4 ?: from.last4, bank = into.bank ?: from.bank,
        keywords = (into.keywords + from.keywords + extra).distinct(),
        isDefault = into.isDefault || from.isDefault,
        balancePaise = balance.balancePaise, balanceAt = balance.balanceAt,
        limitPaise = into.limitPaise ?: from.limitPaise, billDay = into.billDay ?: from.billDay,
        paysFrom = other { it.paysFrom }, dueDay = due.dueDay, dueAfter = due.dueAfter, limitFrom = other { it.limitFrom },
    )
}

// ---- Entries that can be read better now ---------------------------------------------

/** The parts of a saved entry that came from its SMS. */
data class FromSms(val id: String, val sms: String?, val direction: String, val merchant: String?, val merchantKey: String?, val refNo: String?, val categoryId: String?)

/** A saved entry, and how it would be if it were read now. */
data class Better(val before: FromSms, val after: FromSms) {
    val newName get() = after.merchant != before.merchant
    val newCategory get() = after.categoryId != before.categoryId
    val newNumber get() = after.refNo != before.refNo
}

/** Null when it stays the same. Only what an earlier version read or guessed changes. What you typed or chose stays. */
fun betterEntry(t: FromSms, rules: List<Rule>, categories: List<Category>): Better? {
    if (t.sms.isNullOrEmpty()) return null
    val p = parseSms(t.sms)
    val renamed = t.merchant in p.seen.merchants && p.merchant != t.merchant
    val merchant = if (renamed) p.merchant else t.merchant
    val number = if (p.ref != null && (t.refNo.isNullOrEmpty() || t.refNo == p.seen.ref)) p.ref else t.refNo

    val now = categories.firstOrNull { !it.deleted && it.id == t.categoryId }
    val category = suggestCategory(p.copy(direction = t.direction, merchant = merchant, merchantKey = merchantKey(merchant)), rules, categories).category
    // Salary was the guess for all money in, and a card named after a shop was taken for the shop
    val guessed = now == null || now.name == SALARY || renamed && (category.hasRole(CASHBACK) || category.hasRole(CARD_BILL))
    return Better(t, t.copy(merchant = merchant, merchantKey = if (renamed) p.merchantKey else t.merchantKey, refNo = number,
        categoryId = if (guessed && category?.id != now?.id) category?.id else t.categoryId)).takeIf { it.before != it.after }
}

/**
 * The names whose rule said Salary for someone who is not, once the entries in [made] are changed. If you keep one of
 * their entries as Salary, in [left], the rule stays too.
 */
fun wrongRules(made: List<Better>, left: List<Better>, rules: List<Rule>, categories: List<Category>): List<String> {
    val salary = categories.filter { !it.deleted && it.name == SALARY }.map { it.id }
    fun names(list: List<Better>) = list.filter { it.newCategory && it.before.categoryId in salary }.mapNotNull { it.before.merchantKey }.toSet()
    val wrong = names(made) - names(left)
    return rules.filter { !it.deleted && it.categoryId in salary && it.merchantKey in wrong }.map { it.merchantKey }
}
