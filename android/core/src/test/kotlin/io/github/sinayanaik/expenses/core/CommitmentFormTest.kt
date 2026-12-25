package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommitmentFormTest {
    private val today = LocalDate.of(2026, 10, 26)
    private val card = Method("sbi", "SBI", "credit_card", "SBI", "1046", billDay = 20)
    private val upi = Method("upi", "RuPay on UPI", "upi", paysFrom = "sbi")
    private val later = Method("lazy", "LazyPay", "credit_card", payLater = true)
    private val known = Known(listOf(later, card, upi), listOf(Category("b", "Bills & utilities", "expense", 0)))
    private fun paid(method: String? = null, direction: String = "debit") = Money(24_000_50, direction, LocalDate.of(2026, 1, 31), "Croma", "croma", "b", method, id = "e")

    @Test fun startsFromAnEntry() {
        assertEquals(CommitmentForm(CommitmentKind.FIXED, "Croma", "24000.50", LocalDate.of(2026, 2, 28), payee = "Croma", methodId = "upi", categoryId = "b"), CommitmentForm.new(CommitmentKind.FIXED, known, today, paid("upi")))
        assertEquals(CommitmentForm(CommitmentKind.CARD_EMI, "Croma", price = "24000.50", methodId = "sbi", startsOn = LocalDate.of(2026, 2, 20), madeOn = LocalDate.of(2026, 1, 31)), CommitmentForm.new(CommitmentKind.CARD_EMI, known, today, paid("upi")))
        assertEquals(CommitmentForm(CommitmentKind.LENT, "Croma", "24000.50", madeOn = LocalDate.of(2026, 1, 31)), CommitmentForm.new(CommitmentKind.LENT, known, today, paid()))
        assertEquals("b", CommitmentForm.new(CommitmentKind.LOAN, known, today).categoryId)
        assertEquals(listOf("sbi", LocalDate.of(2026, 11, 20)), CommitmentForm.new(CommitmentKind.CARD_EMI, known, today).let { listOf(it.methodId, it.startsOn) })
    }

    @Test fun whatAnEntryCanBe() {
        fun kinds(method: String?, direction: String = "debit") = kindsFor(paid(method, direction), known).map { it.key }
        assertEquals(listOf("fixed", "loan", "card_emi", "lent"), kinds("upi"))
        assertEquals(listOf("fixed", "loan", "lent"), kinds("lazy"))
        assertEquals(listOf("fixed", "loan", "lent"), kinds(null))
        assertEquals(listOf("borrowed"), kinds("sbi", "credit"))
    }

    @Test fun saysWhatIsMissingOrWrong() {
        val rent = CommitmentForm(CommitmentKind.FIXED, "Rent", "15,000", today)
        assertTrue(rent.isComplete(null, false))
        for (wrong in listOf(rent.copy(name = " "), rent.copy(amount = ""), rent.copy(amount = "0"), rent.copy(startsOn = null), rent.copy(times = "601"))) assertFalse(wrong.isComplete(null, false), "$wrong")
        val loan = rent.copy(kind = CommitmentKind.LOAN, times = "12", timesAll = "12")
        assertTrue(loan.isComplete(null, false)); assertNull(loan.problem(null, today))
        assertEquals("More are left than there are in all.", loan.copy(times = "13").problem(null, today))
        val emi = CommitmentForm(CommitmentKind.CARD_EMI, "Phone", "2150", today, times = "12", methodId = "sbi")
        assertTrue(emi.isComplete(null, false))
        for (wrong in listOf(emi.copy(times = ""), emi.copy(times = "0"), emi.copy(methodId = null), emi.copy(price = "x"))) assertFalse(wrong.isComplete(null, false), "$wrong")
        assertFalse(emi.isComplete(null, linked = true)); assertTrue(emi.copy(madeOn = today).isComplete(null, linked = true))
        val friend = CommitmentForm(CommitmentKind.BORROWED, "Rahul", "500", madeOn = today)
        assertTrue(friend.isComplete(null, false)); assertNull(friend.problem(null, today))
        assertEquals("It cannot be after today.", friend.copy(madeOn = today.plusDays(1)).problem(null, today))
    }
}
