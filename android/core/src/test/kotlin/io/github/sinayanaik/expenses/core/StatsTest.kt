package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val KNOWN = Known(
    methods = listOf(Method("sbi", "SBI Credit Card", "credit_card"), Method("old", "Old card", "debit_card", archived = true)),
    categories = listOf(Category("food", "Food & dining", sortOrder = 1), Category("veg", "Groceries", sortOrder = 0), Category("move", "Transfers", "transfer", 2), Category("pay", "Salary", "income", 3)),
)
private val TODAY: LocalDate = LocalDate.of(2026, 10, 20)
private val OCTOBER = Period.Month(YearMonth.of(2026, 10))

private fun paid(rupees: Int, date: String, merchant: String? = null, category: String? = null, method: String? = null, direction: String = "debit", tags: List<String> = emptyList()) =
    Money(rupees * 100L, direction, LocalDate.parse(date), merchant, merchantKey(merchant), category, method, tags)

class StatsTest {
    private val all = listOf(
        paid(300, "2026-10-01", "ZEPTO", "veg", "sbi", tags = listOf("home", "Veg")),
        paid(100, "2026-10-31", "Zepto Pvt Ltd", "veg", "old", tags = listOf("veg")),
        paid(600, "2026-10-05", "SWIGGY", "food", "sbi"),
        paid(50, "2026-10-06", null, "deleted since", "gone"),
        paid(5000, "2026-10-07", "Savings", "move", "sbi"),
        paid(9000, "2026-10-08", "Work", "pay", direction = "credit"),
        paid(5000, "2026-10-08", "Savings", "move", direction = "credit"),
        paid(840, "2026-09-30", "ZEPTO", "veg", "sbi"),
        paid(70, "2025-10-05", "ZEPTO", "veg", "sbi"),
    )

    @Test fun `a month as the web app shows it`() {
        val s = stats(all, KNOWN, OCTOBER, TODAY)
        assertEquals(1_050_00L, s.spent, "without the transfer")
        assertEquals(9_000_00L, s.received, "without the transfer")
        assertEquals(840_00L, s.spentBefore)
        assertEquals(25, s.changePercent)
        assertEquals(7, s.entries, "every entry of the month, as on the web")
        assertEquals(listOf(Share("food", "Food & dining", 600_00, 1), Share("veg", "Groceries", 400_00, 2, before = 840_00), Share(null, "No category", 50_00, 1)), s.byCategory)
        assertEquals(listOf(Share("sbi", "SBI Credit Card", 900_00, 2, before = 840_00), Share("old", "Old card", 100_00, 1), Share(null, "No method", 50_00, 1)), s.byMethod)
        assertEquals(listOf(Share("swiggy", "SWIGGY", 600_00, 1), Share("zepto", "ZEPTO", 400_00, 2, before = 840_00), Share(null, "No merchant", 50_00, 1)), s.byMerchant)
        assertEquals(listOf(Share("veg", "#Veg", 400_00, 2), Share("home", "#home", 300_00, 1)), s.byTag, "a tag counts once, whatever its case")
    }

    @Test fun `tells what came in apart`() {
        val known = Known(KNOWN.allMethods, KNOWN.categories + Category("back", "Money back", "income", 4, role = CASHBACK) + Category("bill", "Card", "transfer", 5, role = CARD_BILL))
        val s = stats(all + listOf(
            paid(120, "2026-10-09", "ZEPTO", "veg", "sbi", direction = "credit"),
            paid(25, "2026-10-10", null, "back", "sbi", direction = "credit"),
            paid(10, "2026-10-11", "Shop", "back", direction = "credit"),
            paid(3000, "2026-10-12", null, "bill", "sbi", direction = "credit"),
        ), known, OCTOBER, TODAY)
        assertEquals(listOf(9_000_00L, 120_00L, 35_00L, 3_000_00L), s.flows.run { listOf(income, refund, cashback, billIn) })
        assertEquals(listOf(1_050_00L, 895_00L), listOf(s.spent, s.flows.net))
        assertEquals(9_155_00L, s.received, "without the card bill")
        assertEquals(listOf(Share("sbi", "SBI Credit Card", 25_00, 1), Share(null, "No card", 10_00, 1)), s.cashbackByMethod)
    }

    @Test fun `the average counts the days that have passed`() {
        assertEquals(1_050_00L / 20, stats(all, KNOWN, OCTOBER, TODAY).perDay)
        assertEquals(1_050_00L / 31, stats(all, KNOWN, OCTOBER, TODAY.plusYears(1)).perDay)
        assertNull(stats(all, KNOWN, OCTOBER, LocalDate.of(2026, 9, 30)).perDay, "not begun yet")
    }

    @Test fun `six months up to this one, or the year`() {
        val month = stats(all, KNOWN, OCTOBER, TODAY).months
        assertEquals((5..10).map { YearMonth.of(2026, it) }, month.map { it.month })
        assertEquals(listOf(0L, 0L, 0L, 0L, 840_00L, 1_050_00L), month.map { it.amountPaise })

        val year = stats(all, KNOWN, Period.Year(2026), TODAY)
        assertEquals(1_890_00L, year.spent)
        assertEquals(70_00L, year.spentBefore)
        assertEquals(12, year.months.size)
        assertEquals(year.spent, year.months.sumOf { it.amountPaise })
    }

    @Test fun `an empty month divides by nothing`() {
        val s = stats(emptyList(), Known(), OCTOBER, TODAY)
        assertEquals(listOf(0L, 0L, 0L), listOf(s.spent, s.received, s.perDay))
        assertNull(s.changePercent)
        assertEquals(0, percentOf(5, 0))
        assertEquals(25, percentOf(45, 180))
    }

    @Test fun `moves over the end of a year`() {
        assertEquals(Period.Month(YearMonth.of(2027, 1)), Period.Month(YearMonth.of(2026, 12)).move(1))
        assertEquals(Period.Year(2025), Period.Year(2026).move(-1))
        val bill = Period.Days(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 12, 15), "Bill")
        assertEquals(LocalDate.of(2026, 10, 17) to LocalDate.of(2026, 11, 15), bill.move(-1).let { it.first to it.last })
    }
}

class FilterTest {
    private val zepto = paid(1450, "2026-10-01", "ZEPTO", "veg", "sbi", tags = listOf("Home"))
    private fun Filter.finds(t: Money = zepto, notes: String? = "with Ravi") = accepts(t, notes, KNOWN)

    @Test fun `finds by every field`() {
        for (q in listOf("", "zep", "ravi", "GROCER", "credit card", "home", "#home", "1450", "1,450", "₹1,450", "1450.0", "1450.00")) assertEquals(true, Filter(query = q).finds(), q)
        for (q in listOf("450", "145", "1450.5", "nobody", "#")) assertEquals(false, Filter(query = q).finds(), q)
    }

    @Test fun `filters add up`() {
        assertEquals(true, Filter("debit", "veg", "sbi", "zepto", "home", true, "ravi").finds())
        for (f in listOf(Filter("credit"), Filter(categoryId = "food"), Filter(methodId = "old"), Filter(merchantKey = "swiggy"), Filter(tag = "hom"), Filter("debit", "veg", query = "nobody"))) assertEquals(false, f.finds())
        assertEquals(listOf(false, true, true), listOf(Filter(query = "x"), Filter("debit"), Filter(categoryId = NONE)).map { it.isOn })
    }

    @Test fun `what a bar on the Stats screen counted`() {
        val moved = paid(5000, "2026-10-07", "Savings", "move", "sbi")
        assertEquals(listOf(true, false), listOf(Filter("debit", methodId = "sbi"), Filter("debit", methodId = "sbi", withoutTransfers = true)).map { it.finds(moved) })
    }

    @Test fun `an account has what is paid from it`() {
        val known = Known(listOf(Method("bank", "Savings", "bank_account"), Method("upi", "GPay", "upi", paysFrom = "bank"), Method("sbi", "SBI Credit Card", "credit_card")))
        fun finds(f: Filter) = listOf("bank", "upi", "sbi", null).map { f.accepts(paid(5, "2026-10-01", method = it), null, known) }
        assertEquals(listOf(true, true, false, false), finds(Filter(accountId = "bank")))
        assertEquals(listOf(true, false, false, false), finds(Filter(methodId = "bank")))
        assertEquals(true, Filter(accountId = "bank").isOn)
    }

    @Test fun `without a category, also when it was deleted since`() {
        assertEquals(true, Filter(categoryId = NONE, methodId = NONE).finds(paid(5, "2026-10-01")))
        assertEquals(true, Filter(categoryId = NONE, methodId = NONE).finds(paid(5, "2026-10-01", null, "deleted", "gone")))
        assertEquals(false, Filter(categoryId = NONE).finds())
        assertEquals(true, Filter(methodId = "old").finds(paid(5, "2026-10-01", method = "old")), "archived, but still a name")
    }
}

class BudgetTest {
    private val october = YearMonth.of(2026, 10)

    @Test fun `counts spending only`() {
        val all = listOf(paid(790, "2026-10-01", category = "veg"), paid(11, "2026-10-31", category = "veg"), paid(99, "2026-09-30", category = "veg"),
            paid(500, "2026-10-02", category = "food"), paid(9999, "2026-10-02", category = "move"), paid(70, "2026-10-02"), paid(400, "2026-10-02", category = "veg", direction = "credit"))
        val use = budgetUse(mapOf("food" to 499_00L, "veg" to 1000_00L, EVERYTHING to 5000_00L, "deleted" to 1L), all, KNOWN, october)
        assertEquals(listOf("Everything" to 1371_00L, "Groceries" to 801_00L, "Food & dining" to 500_00L), use.map { it.label to it.spentPaise })
        assertEquals(listOf(Level.FINE, Level.CLOSE, Level.OVER), use.map { it.level })
        assertEquals(listOf(27, 80, 100), use.map { it.percent })
        assertEquals(-1_00L, use.last().leftPaise)
    }

    @Test fun `exactly on budget is not over`() = assertEquals(Level.CLOSE, BudgetUse("a", "A", 100, 100).level)
}

class RegularTest {
    private fun find(vararg rows: Money) = regularPayments(rows.toList(), KNOWN, TODAY)

    @Test fun `a subscription`() {
        val found = find(paid(649, "2026-10-12", "NETFLIX"), paid(649, "2026-09-12", "Netflix"), paid(499, "2026-08-13", "NETFLIX"), paid(199, "2026-07-13", "NETFLIX")).single()
        assertEquals(Regular("netflix", "NETFLIX", 649_00, 2 + 1, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 11, 12)), found)
    }

    @Test fun `not these`() {
        assertEquals(emptyList(), find(paid(649, "2026-10-12", "NETFLIX"), paid(649, "2026-09-12", "NETFLIX")), "only twice")
        assertEquals(emptyList(), find(paid(9, "2026-07-01", "GYM"), paid(9, "2026-08-01", "GYM"), paid(9, "2026-09-01", "GYM")), "stopped")
        assertEquals(emptyList(), find(*(0L..12L).map { paid(300, TODAY.minusWeeks(it).toString(), "ZEPTO") }.toTypedArray()), "every week")
        assertEquals(emptyList(), find(*(0L..3L).map { paid(300, TODAY.minusMonths(it).toString(), "SELF", "move") }.toTypedArray()), "a transfer")
        assertEquals(emptyList(), find(*(0L..3L).map { paid(300 * (it.toInt() + 1), TODAY.minusMonths(it).toString(), "SHOP") }.toTypedArray()), "a different amount each time")
        assertEquals(emptyList(), find(*(0L..3L).map { paid(300, TODAY.minusMonths(it).toString()) }.toTypedArray()), "no name")
        assertEquals(emptyList(), find(paid(5, "2026-10-12", "DMRC"), paid(5, "2026-09-12", "DMRC"), paid(5, "2026-08-13", "DMRC"), paid(5, "2026-08-10", "DMRC")), "a shop with a gap")
    }
}

class CsvTest {
    @Test fun `one line for each entry, oldest first`() {
        val csv = toCsv(listOf(
            CsvEntry(paid(20, "2026-10-26", "Tea, \"hot\"", "food", "sbi", tags = listOf("a", "b")), "two\nlines", "manual", null),
            CsvEntry(Money(100250, "credit", LocalDate.of(2026, 10, 1)), null, "sms", "123456789012", "Rs.1,002.50 credited\r\nto you"),
        ), KNOWN)
        assertEquals("\uFEFF" + """
            Date,Type,Money out,Money in,Merchant,Category,Account,Account type,Tags,Notes,Reference,Added from,Original message
            2026-10-01,Income,,1002.50,,,,,,,Ref 123456789012,SMS,"Rs.1,002.50 credited to you"
            2026-10-26,Spent,20.00,,"Tea, ""hot""${'"'},Food & dining,SBI Credit Card,Credit card,a; b,two lines,,By hand,

        """.trimIndent().replace("\n", "\r\n"), csv)
    }
}

class ConnectionTest {
    private fun jwt(role: String) = "eyJhbGciOiJIUzI1NiJ9." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("""{"iss":"supabase","role":"$role"}""".toByteArray()) + ".c2ln"
    private fun why(url: String, key: String = "sb_publishable_abc") = runCatching { checkConnection(url, key) }.exceptionOrNull()?.message

    @Test fun `accepts the public key only`() {
        assertEquals(Connection("https://abcd1234.supabase.co", "sb_publishable_abc"), checkConnection(" https://ABCD1234.supabase.co/ ", " sb_publishable_abc\n"))
        assertEquals(jwt("anon"), checkConnection("https://a.supabase.co", jwt("anon")).key)
        for (secret in listOf("sb_secret_abc", jwt("service_role"))) assertEquals(true, why("https://a.supabase.co", secret)?.startsWith("That is a secret"))
    }

    @Test fun `says what is wrong with the address`() {
        assertEquals("The project URL is not a valid URL", why("abcd1234"))
        assertEquals("The project URL is not a valid URL", why("https://a b"))
        assertEquals("The project URL must start with https://", why("http://a.supabase.co"))
        assertEquals("Use just the project URL, e.g. https://abcd1234.supabase.co", why("https://a.supabase.co/rest/v1"))
        assertEquals("Use just the project URL, e.g. https://abcd1234.supabase.co", why("https://me@a.supabase.co"))
        assertEquals("Enter the anon / publishable key", why("https://a.supabase.co", " "))
        assertEquals("The key has a space or another character that keys do not have. Copy it again", why("https://a.supabase.co", "abc\ndef"))
    }

    @Test fun `hides the key`() = assertEquals(listOf("sb_publi…_abc", "••••••••"), listOf(masked("sb_publishable_abc"), masked("short")))
}
