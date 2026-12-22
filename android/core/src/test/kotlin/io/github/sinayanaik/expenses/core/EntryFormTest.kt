package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntryFormTest {
    private val day = LocalDate.of(2026, 10, 26)
    private val groceries = Category("groceries", "Groceries")
    private val food = Category("food", "Food & dining", sortOrder = 1)
    private val salary = Category("salary", "Salary", "income", 2)
    private val sbi = Method("sbi", "SBI Credit Card", "credit_card", "SBI", "1046")
    private val cash = Method("cash", "Cash", "cash")

    private fun past(id: String, merchant: String, category: String?, method: String? = null, tags: List<String> = emptyList(), on: String = "2026-10-01") =
        PastEntry(id, category, method, merchantKey(merchant), tags, on, "${on}T10:00:00.000Z")

    private fun known(rules: List<Rule> = emptyList(), entries: List<PastEntry> = emptyList(), methods: List<Method> = listOf(sbi, cash)) =
        Known(methods, listOf(salary, food, groceries), rules, entries)

    private fun form(sms: String, known: Known = known()) = EntryForm.of(draftFromSms(sms, day, known))

    @Test fun fillsTheCardFromAnSms() {
        val f = form("Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 25/10/26.")
        assertEquals("1002.00", f.amount)
        assertEquals(100200, f.amountPaise)
        assertEquals(LocalDate.of(2026, 10, 25), f.date)
        assertEquals("sbi", f.methodId)
        assertEquals("groceries", f.categoryId)
        assertEquals("auto", f.filledBy[Field.CATEGORY])
    }

    @Test fun choosesANewCardOnlyWhenItsNumberIsKnown() {
        assertTrue(form("INR 1,200 spent using ICICI Bank Card XX9012 on 04-Nov-26 on AMAZON.").useNewMethod)
        val threeDigits = form("Rs.12.00 debited; SHARMA MEDICAL STORE credited. UPI:612345678999. ICICI Bank Acct XX900")
        assertFalse(threeDigits.useNewMethod)
        assertEquals("ICICI Account ••900", threeDigits.newMethod?.name)
        val bankOnly = form("Payment of Rs.4,500.00 received towards your SBI loan on 27/10/26.")
        assertFalse(bankOnly.useNewMethod)
        assertEquals("SBI Payment", bankOnly.newMethod?.name)
    }

    @Test fun anArchivedMethodIsNotSuggested() {
        val rule = Rule("ramesh kirana", "groceries", "cash")
        val sms = "Paid Rs. 45 to Ramesh Kirana Store via UPI. Ref 612345678901"
        assertEquals("cash", form(sms, known(listOf(rule))).methodId)
        assertNull(form(sms, known(listOf(rule), methods = listOf(sbi, cash.copy(archived = true)))).methodId)
    }

    @Test fun aNonsenseDateBecomesTheDayTheSmsCame() =
        assertEquals(day, form("Rs.10.00 spent on SBI Card ending 1046 at A SHOP on 99/99/26.").date)

    @Test fun correctingTheMerchantSuggestsAgainUntilYouChoose() {
        val f = EntryForm(date = day).withMerchant("Zepto").suggestCategoryAgain(known())
        assertEquals("groceries", f.categoryId)
        assertEquals("food", f.withMerchant("Swiggy").suggestCategoryAgain(known()).categoryId)
        assertEquals("salary", f.withCategory("salary").withMerchant("Swiggy").suggestCategoryAgain(known()).categoryId)
        assertEquals("learned", f.withMerchant("Ramesh Kirana").suggestCategoryAgain(known(listOf(Rule("ramesh kirana", "food")))).filledBy[Field.CATEGORY])
    }

    @Test fun offersAndAppliesWhatYouChoseLastTime() {
        val known = known(entries = listOf(past("1", "Chai Point", "food", "cash", listOf("office")), past("2", "Chai Point", null, on = "2026-09-01")))
        val f = EntryForm(date = day, merchant = "CHAI POINT", methodId = "sbi")
        val s = f.lastTime(known)!!
        assertEquals(Suggestion("food", "cash", listOf("office")), s)
        val applied = f.apply(s)
        assertEquals(listOf("food", "cash", listOf("office")), listOf(applied.categoryId, applied.methodId, applied.tags))
        assertEquals("last time", applied.filledBy[Field.METHOD])
        assertNull(applied.lastTime(known), "nothing left to change")
        assertNull(f.lastTime(known, ownId = "1"), "an entry does not suggest itself")
    }

    @Test fun lastTimeLeavesOutWhatWasDeleted() =
        assertNull(EntryForm(date = day, merchant = "Chai Point").lastTime(known(entries = listOf(past("1", "Chai Point", "gone", "gone")))))

    @Test fun commaEndsATag() {
        val f = EntryForm(date = day).withTagText("#veg, Office,").withTagText("veg")
        assertEquals(listOf("veg", "Office"), f.tags)
        assertEquals(listOf("veg", "Office"), f.allTags, "a repeated tag is not added")
        assertEquals(listOf("veg", "Office", "new"), f.withTagText("new").allTags, "a tag still in the box counts")
    }

    @Test fun onlyAnAmountAboveZeroCounts() {
        for (bad in listOf("", "0", "0.00", "-5", "abc", "99999999999")) assertNull(EntryForm(bad, date = day).amountPaise, bad)
        assertEquals(123450, EntryForm("₹1,234.50", date = day).amountPaise)
    }

    @Test fun theBannerOffersTheTwoCategoriesYouUseMost() {
        assertEquals(listOf("Groceries", "Food & dining"), quickCategories(known(), "debit").map { it.name })
        val used = known(entries = listOf(past("1", "a", "food"), past("2", "b", "food"), past("3", "c", "groceries")))
        assertEquals(listOf("Food & dining", "Groceries"), quickCategories(used, "debit").map { it.name })
        assertEquals(listOf("Salary"), quickCategories(used, "credit").map { it.name })
    }
}
