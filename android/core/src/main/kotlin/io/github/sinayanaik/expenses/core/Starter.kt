package io.github.sinayanaik.expenses.core

/** [role]: what it is for, whatever you call it. These came later, so phones in use get them as well. [key]: what its id is made from. */
data class Starter(val name: String, val kind: String, val role: String?, val key: String)

private val KINDS = mapOf("Transfers" to "transfer", CARD_BILL to "transfer", SALARY to "income", PEOPLE to "income", REFUNDS to "income", CASHBACK to "income")
private val ROLES = setOf(PEOPLE, CASHBACK, CARD_BILL)

/**
 * In the order the pickers show them: STARTER_CATEGORIES in js/seed.js. Bills and Other have the ids of older starter
 * categories, so that a new phone makes no second one next to yours.
 */
val STARTER_CATEGORIES = SHORT_LIST.map { Starter(it, KINDS[it] ?: "expense", it.takeIf { it in ROLES }, ":cat:${FIRST_OF[it] ?: it}") }

/** Those of earlier versions too: a backup or another device may have them. */
val STARTER_KEYS = (STARTER_CATEGORIES.map { it.key } + HOME_OF.keys.map { ":cat:$it" }).distinct()

/** The starter categories with the ids every device gives them. [owner] is the account id, or "local" while signed out. */
fun starterCategories(owner: String = "local"): List<Category> =
    STARTER_CATEGORIES.mapIndexed { i, s -> Category(stableId(owner + s.key), s.name, s.kind, i, role = s.role) }
