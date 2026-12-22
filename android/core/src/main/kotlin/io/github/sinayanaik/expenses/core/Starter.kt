package io.github.sinayanaik.expenses.core

/** name to kind, in the order the pickers show them: STARTER_CATEGORIES in js/seed.js. */
val STARTER_CATEGORIES = listOf(
    "Groceries" to "expense", "Food & dining" to "expense", "Shopping" to "expense", "Transport" to "expense",
    "Fuel" to "expense", "Rent" to "expense", "Bills & utilities" to "expense", "Subscriptions" to "expense",
    "Entertainment" to "expense", "Health" to "expense", "Travel" to "expense", "Education" to "expense",
    "Personal care" to "expense", "Gifts" to "expense", "Transfers" to "transfer",
    "Salary" to "income", "Refunds" to "income",
)

/** The starter categories with the ids every device gives them. [owner] is the account id, or "local" while signed out. */
fun starterCategories(owner: String = "local"): List<Category> =
    STARTER_CATEGORIES.mapIndexed { i, (name, kind) -> Category(stableId("$owner:cat:$name"), name, kind, i) }
