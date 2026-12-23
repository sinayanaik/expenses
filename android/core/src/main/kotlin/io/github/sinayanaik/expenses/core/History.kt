package io.github.sinayanaik.expenses.core

import java.util.Locale

// What earlier entries tell us: most-used categories and tags, and the last entry per merchant. A port of js/history.js.

private const val MOST_USED = 6
private val KIND_LABEL = listOf("expense" to "Expense", "income" to "Income", "transfer" to "Transfer")

/** The parts of a saved entry that suggestions need. */
data class PastEntry(
    val id: String,
    val categoryId: String?,
    val paymentMethodId: String?,
    val merchantKey: String?,
    val tags: List<String>,
    val occurredOn: String,
    val createdAt: String,
    val deleted: Boolean = false,
    val direction: String = "debit",
    val refNo: String? = null,
    val sms: String? = null,
)

data class TagUse(val tag: String, val count: Int)
/** [lastByMerchant]: by ruleKey(), so money in and out apart. What a friend sent you is not what you pay them for. */
class History(val categoryUse: Map<String, Int>, val tagUse: Map<String, TagUse>, val lastByMerchant: Map<String, PastEntry>, private val entries: List<PastEntry> = emptyList()) {
    /** By payment number. Only made when it is asked for. */
    private val purchases by lazy { entries.filter { !it.deleted && it.direction == "debit" }.associateBy { paymentNumber(it.refNo, it.sms) } }

    /** Money that comes in with the number of a payment you made is that payment coming back. */
    fun purchaseOf(p: ParsedSms): PastEntry? = if (p.direction == "credit") paymentNumber(p.ref, p.raw)?.let { purchases[it] } else null
}
data class CategoryGroup(val label: String, val items: List<Category>)
data class RankedCategories(val groups: List<CategoryGroup>, val exact: Category?)
data class Suggestion(val categoryId: String?, val paymentMethodId: String?, val tags: List<String>)

private val HASHES = js("""^#+""")
private fun String.lower() = lowercase(Locale.ROOT)

fun normTag(s: String?): String = s.orEmpty().replace(",", " ").jsTrim().replace(HASHES, "").collapseSpaces()

/** Adds a tag unless it is empty or already there, whatever its case. */
fun addTag(list: List<String>, tag: String): List<String> {
    val t = normTag(tag)
    return if (t.isEmpty() || list.any { it.lower() == t.lower() }) list else list + t
}

fun buildHistory(entries: List<PastEntry>): History {
    val categoryUse = mutableMapOf<String, Int>()
    val tagUse = linkedMapOf<String, TagUse>()
    val last = mutableMapOf<String, PastEntry>()
    for (t in entries) {
        if (t.deleted) continue
        t.categoryId?.let { categoryUse[it] = (categoryUse[it] ?: 0) + 1 }
        for (tag in t.tags.map(::normTag).filter { it.isNotEmpty() }) {
            val seen = tagUse[tag.lower()]
            tagUse[tag.lower()] = TagUse(seen?.tag ?: tag, (seen?.count ?: 0) + 1)
        }
        t.merchantKey?.let { ruleKey(it, t.direction) }?.let { key ->
            val prev = last[key]
            if (prev == null || compareValuesBy(t, prev, { it.occurredOn }, { it.createdAt }) > 0) last[key] = t
        }
    }
    return History(categoryUse, tagUse, last, entries)
}

fun topTags(tagUse: Map<String, TagUse>, n: Int = 8): List<String> =
    tagUse.values.sortedWith(compareByDescending<TagUse> { it.count }.thenBy { it.tag.lower() }).take(n).map { it.tag }

/** What the category sheet lists: "Most used" first, then the rest by kind; with a query, matches only. */
fun rankCategories(categories: List<Category>, use: Map<String, Int>, query: String = ""): RankedCategories {
    val cats = categories.filterNot { it.deleted }
    val q = query.trim().lower()
    val byUse = compareByDescending<Category> { use[it.id] ?: 0 }.thenBy { it.name.lower() }
    if (q.isNotEmpty()) {
        val hits = cats.filter { q in it.name.lower() }.sortedWith(compareByDescending<Category> { it.name.lower().startsWith(q) }.then(byUse))
        return RankedCategories(if (hits.isEmpty()) emptyList() else listOf(CategoryGroup("", hits)), cats.firstOrNull { it.name.lower() == q })
    }
    val top = cats.filter { (use[it.id] ?: 0) > 0 }.sortedWith(byUse).take(MOST_USED)
    val rest = (cats - top.toSet()).sortedWith(compareBy<Category> { it.sortOrder }.thenBy { it.name.lower() })
    val groups = buildList {
        if (top.isNotEmpty()) add(CategoryGroup("Most used", top))
        for ((kind, label) in KIND_LABEL) rest.filter { it.kind == kind }.let { if (it.isNotEmpty()) add(CategoryGroup(label, it)) }
    }
    return RankedCategories(groups, null)
}

/** What "Last time: …" would change on a card, or null when applying it would change nothing. */
fun lastTimeSuggestion(last: PastEntry?, current: Suggestion): Suggestion? {
    if (last == null) return null
    fun same(a: List<String>, b: List<String>) = a.size == b.size && a.all { t -> b.any { it.lower() == t.lower() } }
    val differs = (last.categoryId != null && last.categoryId != current.categoryId)
        || (last.paymentMethodId != null && last.paymentMethodId != current.paymentMethodId)
        || (last.tags.isNotEmpty() && !same(last.tags, current.tags))
    return if (differs) Suggestion(last.categoryId, last.paymentMethodId, last.tags) else null
}
