package io.github.sinayanaik.expenses.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// The cases of tests/history-check.js
class HistoryTest {
    private val cats = listOf(
        Category("c-groc", "Groceries", "expense", 0), Category("c-food", "Food & dining", "expense", 1), Category("c-shop", "Shopping", "expense", 2),
        Category("c-fuel", "Fuel", "expense", 3), Category("c-rent", "Rent", "expense", 4), Category("c-sal", "Salary", "income", 5),
        Category("c-xfer", "Transfers", "transfer", 6), Category("c-gone", "Old one", "expense", 7, deleted = true),
    )

    private fun tx(id: Int, key: String?, cat: String?, date: String, tags: List<String> = emptyList(), at: String = "10", deleted: Boolean = false) =
        PastEntry("$id", cat, "pm-sbi", key, tags, date, "${date}T$at:00:00Z", deleted)

    private val h = buildHistory(listOf(
        tx(1, "zepto", "c-groc", "2026-10-01", listOf("veg")),
        tx(2, "zepto", "c-groc", "2026-10-20", listOf("Veg", "weekly")),
        tx(3, "zepto", "c-food", "2026-10-20", listOf("party"), at = "18"),
        tx(4, "swiggy", "c-food", "2026-10-05"),
        tx(5, "uber", "c-groc", "2026-10-06", deleted = true),
        tx(6, null, null, "2026-10-08"),
    ))

    @Test fun tags() {
        assertEquals("Eating out", normTag("  ##Eating   out, "))
        assertEquals(listOf("Veg"), addTag(listOf("Veg"), "#veg"))
        assertEquals(listOf("a"), addTag(listOf("a"), " # "))
        assertEquals(listOf("a", "b"), addTag(listOf("a"), "b"))
        assertEquals(TagUse("veg", 2), h.tagUse["veg"])
        assertEquals(listOf("veg", "party"), topTags(h.tagUse, 2))
    }

    @Test fun history() {
        assertEquals(mapOf("c-groc" to 2, "c-food" to 2), h.categoryUse)
        assertEquals("3", h.lastByMerchant["zepto"]?.id)
        assertNull(h.lastByMerchant["uber"])
    }

    @Test fun categories() {
        fun names(q: String = "") = rankCategories(cats, h.categoryUse, q).groups.map { g -> g.label to g.items.map { it.name } }
        assertEquals(listOf("Most used" to listOf("Food & dining", "Groceries"), "Expense" to listOf("Shopping", "Fuel", "Rent"),
            "Income" to listOf("Salary"), "Transfer" to listOf("Transfers")), names())
        assertEquals(listOf("" to listOf("Food & dining", "Fuel", "Transfers")), names("f"))
        assertEquals("c-fuel", rankCategories(cats, h.categoryUse, " fuel ").exact?.id)
        assertNull(rankCategories(cats, h.categoryUse, "Pets").exact)
        assertEquals(emptyList(), names("zzz"))
    }

    @Test fun lastTime() {
        val last = tx(9, "zepto", "c-groc", "2026-10-01", listOf("veg"))
        assertNull(lastTimeSuggestion(null, Suggestion(null, null, emptyList())))
        assertEquals("c-groc", lastTimeSuggestion(last, Suggestion("c-food", "pm-sbi", listOf("veg")))?.categoryId)
        assertNull(lastTimeSuggestion(last, Suggestion("c-groc", "pm-sbi", listOf("Veg"))))
        assertEquals(listOf("veg"), lastTimeSuggestion(last, Suggestion("c-groc", "pm-sbi", emptyList()))?.tags)
    }
}
