package io.github.sinayanaik.expenses.core

import java.time.LocalDate

// SMS -> a filled-in entry, waiting for your check. A port of fromSms() in js/ui/add.js.
// The banner, the card and the "To review" list all use it, so they always agree.

/** What suggestions are made from: everything saved so far that is not deleted. */
class Known(
    methods: List<Method> = emptyList(),
    categories: List<Category> = emptyList(),
    rules: List<Rule> = emptyList(),
    entries: List<PastEntry> = emptyList(),
    commitments: List<Commitment> = emptyList(),
) {
    private val everyMethod = methods
    val methods = methods.filterNot { it.deleted || it.archived }
    val categories = categories.filterNot { it.deleted }.sortedWith(compareBy<Category> { it.sortOrder }.thenBy { it.name.lowercase() })
    val rules = rules.filterNot { it.deleted }
    val history = buildHistory(entries)
    /** What an entry can be a part of: rent, a loan, money borrowed or lent. */
    val commitments = commitments.filterNot { it.deleted }.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))

    fun method(id: String?) = id?.let { methods.firstOrNull { m -> m.id == it } }
    /** Also of an archived method, which old entries still show. */
    fun methodName(id: String?) = anyMethod(id)?.name
    fun anyMethod(id: String?) = id?.let { everyMethod.firstOrNull { m -> m.id == it && !m.deleted } }
    /** Every payment method that is not deleted, archived ones too: old entries belong to their accounts. */
    val allMethods get() = everyMethod.filterNot { it.deleted }
    fun commitment(id: String?) = id?.let { commitments.firstOrNull { c -> c.id == it } }
    fun category(id: String?) = id?.let { categories.firstOrNull { c -> c.id == it } }
}

data class Draft(
    val sms: ParsedSms,
    val date: LocalDate,
    val methodId: String?,
    val newMethod: Method?,                 // a card or account the SMS names that is not saved yet
    val categoryId: String?,
    val categorySource: String?,
    val fingerprint: String,
    val note: String? = null,
    /** What was hard to read on a receipt. */
    val doubt: String? = null,
)

fun draftFromSms(raw: String, receivedOn: LocalDate, known: Known, beside: Beside? = null): Draft {
    val p = parseSms(raw, receivedOn).let { beside?.correct(it) ?: it }
    val pm = matchPaymentMethod(p, known.methods)
    val category = suggestCategory(p, known.rules, known.categories, known.history.purchaseOf(p)?.categoryId)
    // No card or account in the SMS (e.g. a bare UPI alert): the method picked for this merchant last time
    val fromRule = if (pm.method == null) ruleFor(p, known.rules, known.categories)?.paymentMethodId else null
    return Draft(
        sms = p,
        date = p.validDate(receivedOn),
        methodId = if (pm.isNew) known.method(fromRule)?.id else pm.method?.id,
        newMethod = pm.method.takeIf { pm.isNew },
        categoryId = category.category?.id,
        categorySource = category.source.takeIf { category.category != null },
        fingerprint = fingerprint(p),
        note = beside?.note,
        doubt = beside?.doubt,
    )
}

/** The text a saved SMS makes its row id from, after the owner: the same SMS saved twice becomes one row, also across devices. */
fun transactionKey(fingerprint: String) = ":tx:$fingerprint"

/** "₹1,002.00 at ZEPTO", "₹5,000.00 from RAHUL KUMAR", "₹20.00 spent" */
fun headline(amountPaise: Long?, direction: String, merchant: String?): String {
    val credit = direction == "credit"
    val amount = amountPaise?.let(::rupees) ?: "No amount"
    return when {
        merchant.isNullOrBlank() -> if (amountPaise == null) amount else if (credit) "$amount received" else "$amount spent"
        credit -> "$amount from $merchant"
        else -> "$amount at $merchant"
    }
}

/** The two categories offered on the banner when the merchant is new: the ones you use most, for money going the same way. */
fun quickCategories(known: Known, direction: String): List<Category> {
    val kind = if (direction == "credit") "income" else "expense"
    return known.categories.filter { it.kind == kind }.sortedByDescending { known.history.categoryUse[it.id] ?: 0 }.take(2)
}
