package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertsTest {
    private val sbi = Method("sbi", "SBI Credit Card", "credit_card", "SBI", "1046")
    private val hdfc = Method("hdfc", "HDFC Credit Card", "credit_card", "HDFC", "4321")
    private fun day(text: String) = LocalDate.parse(text)
    private fun at(text: String) = LocalDateTime.parse(text)
    private fun bill(due: String, card: Method? = sbi, amount: Long? = 12_000_00, state: DueState = DueState.OPEN, estimated: Boolean = false, kind: String = "card", id: String = "r$due") =
        Due(Reminder(kind, card?.name ?: "ICICI", null, amount, null, day(due), id = id), card, state, 0, if (state == DueState.PAID) 0 else amount, false, estimated = estimated)
    private fun plans(plan: AlertPlan = AlertPlan(), vararg own: Pair<String, AlertPlan>) = AlertPlans(plan, own.toMap())
    /** Every alert from [from] on, as the app would ring if nobody paid. */
    private fun rings(bills: List<Due>, plans: AlertPlans, from: String, most: Int = 100) = generateSequence(nextAlert(bills, plans, at(from))) { nextAlert(bills, plans, it) }.take(most).map { it.toString() }.toList()

    @Test fun threeDaysBeforeAndOnTheDayTwiceADay() {
        val all = rings(listOf(bill("2026-12-28")), plans(), "2026-12-20T12:00")
        assertEquals(listOf("2026-12-25T09:00", "2026-12-25T19:00", "2026-12-28T09:00", "2026-12-28T19:00", "2026-12-29T09:00", "2026-12-29T19:00", "2026-12-30T09:00"), all.take(7))
        assertEquals(4 + 2 * 45, all.size)                       // then it stops
        assertEquals("2027-02-11T19:00", all.last())
    }

    @Test fun rentLoansAndWhatYouBorrowed() {
        fun promised(kind: CommitmentKind, due: String?, state: DueState = DueState.OPEN) = Commitment(kind, "x", 1, id = kind.key).let { c -> Due(Reminder("bill", "x", null, 1, null, day(due ?: "2026-12-28"), id = "due|${c.id}|$due"), null, state, 0, 1, false, due = due?.let(::day), commitment = c, stored = false) }
        val rent = promised(CommitmentKind.FIXED, "2026-12-28")
        assertEquals("fixed", rent.alertKey)
        assertEquals("2026-12-25T09:00", nextAlert(listOf(rent), plans(), at("2026-12-20T12:00")).toString())
        assertEquals("2026-12-27T09:00", nextAlert(listOf(rent), plans(own = arrayOf("fixed" to AlertPlan(days = setOf(1)))), at("2026-12-20T12:00")).toString())
        assertEquals(listOf("loan", "borrowed"), listOf(CommitmentKind.LOAN, CommitmentKind.BORROWED, CommitmentKind.LENT).map { promised(it, "2026-12-28") }.toRemindOf().map { it.alertKey })
        assertNull(nextAlert(listOf(promised(CommitmentKind.BORROWED, null), promised(CommitmentKind.FIXED, "2026-12-28", DueState.PAID)), plans(), at("2026-12-20T12:00")))
    }

    @Test fun anAlertHasItsTime() {
        val bill = Due(Reminder("bill", "x", null, 1, null, day("2026-12-28")), null, DueState.OPEN, 0, 1, false)
        assertEquals(listOf(false, true, true), listOf("2026-12-24", "2026-12-25", "2027-01-20").map { AlertPlan().hasBegun(bill, day(it)) })
        assertEquals(listOf(false, true), listOf("2026-12-27", "2026-12-28").map { AlertPlan(days = emptySet()).hasBegun(bill, day(it)) })
    }

    @Test fun onlyUntilTheDueDate() = assertEquals(listOf("2026-12-25T09:00", "2026-12-25T19:00", "2026-12-28T09:00", "2026-12-28T19:00"), rings(listOf(bill("2026-12-28")), plans(AlertPlan(afterDue = false)), "2026-12-20T12:00"))

    @Test fun yourOwnDaysAndTimes() {
        val plan = AlertPlan(days = setOf(10, 1), times = listOf(LocalTime.of(21, 45), LocalTime.of(6, 5)), afterDue = false)
        assertEquals(listOf("2026-12-26T06:05", "2026-12-26T21:45", "2027-01-04T06:05", "2027-01-04T21:45"), rings(listOf(bill("2027-01-05")), plans(plan), "2026-12-01T00:00"))
    }

    @Test fun aTimeThatIsNowDoesNotRingAgain() {
        assertEquals("2026-12-25T19:00", nextAlert(listOf(bill("2026-12-28")), plans(), at("2026-12-25T09:00")).toString())
        assertEquals("2026-12-25T09:00", nextAlert(listOf(bill("2026-12-28")), plans(), at("2026-12-25T08:59:59")).toString())
    }

    @Test fun theEarliestOfSeveralCards() {
        val bills = listOf(bill("2026-12-31"), bill("2026-12-27", hdfc))
        assertEquals("2026-12-24T09:00", nextAlert(bills, plans(), at("2026-12-20T12:00")).toString())
        assertEquals("2026-12-21T08:00", nextAlert(bills, plans(own = arrayOf("sbi" to AlertPlan(days = setOf(10), times = listOf(LocalTime.of(8, 0))))), at("2026-12-20T12:00")).toString())
        assertEquals("2026-12-28T09:00", nextAlert(bills, plans(own = arrayOf("hdfc" to AlertPlan(on = false))), at("2026-12-20T12:00")).toString())
    }

    @Test fun neverForWhatIsPaidOrNoCardBill() {
        val bills = listOf(bill("2026-12-28", state = DueState.PAID), bill("2026-12-28", kind = "bill"), bill("2026-12-28", kind = "autopay"))
        assertNull(nextAlert(bills, plans(), at("2026-12-20T12:00")))
        assertTrue(alertsBetween(bills, plans(), at("2026-12-20T12:00"), at("2026-12-28T12:00")).isEmpty())
    }

    @Test fun nothingWithoutDaysTimesOrWhenOff() {
        for (plan in listOf(AlertPlan(on = false), AlertPlan(times = emptyList()), AlertPlan(days = emptySet(), afterDue = false))) assertNull(nextAlert(listOf(bill("2026-12-28")), plans(plan), at("2026-12-20T12:00")))
    }

    @Test fun anUnknownAmountIsNotRepeatedAfterTheDay() {
        assertEquals("2026-12-28T19:00", rings(listOf(bill("2026-12-28", amount = null, estimated = true)), plans(), "2026-12-20T12:00").last())
        // One that a message told of is
        assertEquals(94, rings(listOf(bill("2026-12-28", amount = null)), plans(), "2026-12-20T12:00").size)
    }

    @Test fun aBillOfACardThatIsNotInTheApp() {
        val one = bill("2026-12-28", card = null, id = "x")
        assertEquals("x", one.alertKey)
        assertEquals("2026-12-25T09:00", nextAlert(listOf(one), plans(own = arrayOf("sbi" to AlertPlan(on = false))), at("2026-12-20T12:00")).toString())
    }

    @Test fun whatWasMissedComesOnce() {
        val bills = listOf(bill("2026-12-28"), bill("2027-01-20", hdfc))
        fun missed(from: String, to: String) = alertsBetween(bills, plans(), at(from), at(to)).map { it.alertKey }
        assertEquals(listOf("sbi"), missed("2026-12-25T09:00", "2026-12-25T09:00:02"))        // at the time itself
        assertEquals(listOf("sbi"), missed("2026-12-25T09:00", "2026-12-27T15:00"))           // off for two days
        assertEquals(emptyList(), missed("2026-12-25T19:00:01", "2026-12-27T15:00"))
        assertEquals(listOf("sbi", "hdfc"), missed("2026-12-25T09:00", "2027-01-17T09:30"))
    }

    @Test fun overTheEndOfAYearAndAShortMonth() {
        assertEquals("2026-12-30T09:00", nextAlert(listOf(bill("2027-01-02")), plans(), at("2026-12-29T23:59")).toString())
        assertEquals("2027-02-26T09:00", nextAlert(listOf(bill("2027-03-01")), plans(), at("2027-02-01T00:00")).toString())
    }

    @Test fun asTextAndBack() {
        for (plan in listOf(AlertPlan(), AlertPlan(false, setOf(10, 5, 0), listOf(LocalTime.of(0, 5), LocalTime.of(23, 59)), afterDue = false, onBill = true), AlertPlan(days = emptySet(), times = emptyList())))
            assertEquals(plan, AlertPlan.of(plan.asText()))
        assertEquals("on|3,0|09:00,19:00|after|quiet", AlertPlan().asText())
        for (text in listOf(null, "", "on", "on|x|09:00|after|quiet", "on|3|25:00|after|quiet")) assertNull(AlertPlan.of(text))
        // From a file that somebody changed by hand
        assertEquals(AlertPlan(days = setOf(3), times = listOf(1, 2, 3, 4).map { LocalTime.of(it, 0) }), AlertPlan.of("on|3,99,-1|05:00,04:00,03:00,02:00,01:00,01:00|after|quiet"))
    }

    /** From the bills themselves to the alarm: paying one moves it on to the next. */
    @Test fun withRealBills() {
        val zone = ZoneId.of("Asia/Kolkata")
        val today = day("2026-12-24")
        val card = sbi.copy(billDay = 10, dueDay = 30)
        val told = Reminder("card", "SBI", null, 5_000_00, 250_00, day("2026-12-30"), "SBI", "1046", id = "b", createdAt = day("2026-12-11").atStartOfDay(zone).toInstant(), billedOn = day("2026-12-10"))
        val known = Known(listOf(card), listOf(Category("c", "Card bill payment", "transfer", 0, role = CARD_BILL)))
        fun next(vararg paid: Money) = nextAlert(cardsOf(listOf(told), paid.toList(), known, today, zone).due, plans(), at("2026-12-24T12:00"))?.toString()
        fun payment(paise: Long) = Money(paise, "credit", today, null, null, "c", "sbi", id = "p$paise")
        assertEquals("2026-12-27T09:00", next())
        assertEquals("2026-12-27T09:00", next(payment(250_00)))
        assertNull(next(payment(5_000_00)))
    }
}
