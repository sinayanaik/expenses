package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class SamePaymentTest {
    private val day = LocalDate.of(2026, 10, 26)
    private fun trace(sms: String, on: LocalDate = day) = parseSms(sms, on).trace(on)
    private fun verdict(a: Trace, b: Trace): String {
        assertEquals(surelySame(a, b), surelySame(b, a)); assertEquals(maybeSame(a, b), maybeSame(b, a))
        return if (surelySame(a, b)) "sure" else if (maybeSame(a, b)) "maybe" else "no"
    }

    private val bank = "Rs 349.00 debited from A/c XX4321 to VPA zomato@icici on 26-10-2026. UPI Ref No 512345678901. -HDFC Bank"
    private val app = "Paid Rs.349 to ZOMATO LTD via UPI. Ref 512345678901"

    /** You said that you paid the bill of a card. The card tells of it when it has the money. */
    @Test fun aCardBillToldDaysLater() {
        val typed = Trace(12_000_00, "credit", day, null, null, cardBill = true)
        val card = { on: LocalDate -> trace("Dear SBI Cardholder, payment of Rs.12,000.00 has been received on your SBI Credit Card ending 1046. Thank you.", on) }
        for (days in listOf(0L, 2, 5)) assertEquals("maybe", verdict(typed, card(day.plusDays(days))), "$days days")
        assertEquals("no", verdict(typed, card(day.plusDays(6))))
        assertEquals("no", verdict(typed.copy(amountPaise = 11_999_00), card(day.plusDays(2))))
        assertEquals("no", verdict(typed.copy(cardBill = false), card(day.plusDays(2))), "a refund, say")
    }

    /** You said that the rent is paid, and the bank tells of it some days later, with a name that you did not give it. */
    @Test fun rentToldDaysLater() {
        val typed = Trace(349_00, "debit", day, null, "zomato", promised = true)
        for (days in listOf(0L, 1, 5)) assertEquals("maybe", verdict(typed, trace(bank.replace("26-10", "${26 + days}-10"), day.plusDays(days))), "$days days")
        assertEquals("no", verdict(typed.copy(date = day.minusDays(6)), trace(bank)))
        assertEquals("no", verdict(typed.copy(promised = false, date = day.minusDays(2)), trace(bank)))
        assertEquals("no", verdict(typed.copy(direction = "credit"), trace(bank)), "money that came back")
    }

    @Test fun oneUpiPaymentToldByBankAndApp() {
        assertEquals("sure", verdict(trace(bank), trace(app)))
        assertEquals("sure", verdict(trace(bank), trace(app, day.plusDays(1))), "just after midnight")
        for (bare in listOf("UPI:512345678901", "Info: UPI/P2M/512345678901/ZOMATO", "UPI-512345678901"))
            assertEquals("sure", verdict(trace(bank), trace("Rs.349.00 debited from ICICI Bank Acct XX900. $bare")), bare)
    }

    @Test fun differentPaymentsStayApart() {
        assertEquals("no", verdict(trace(bank), trace(bank.replace("8901", "8902"))), "two UPI payments of the same amount to the same shop")
        assertEquals("no", verdict(trace(bank), trace(bank.replace("349", "350"))))
        assertEquals("no", verdict(trace(bank), trace("Rs.349.00 reversed and credited to your A/c XX4321 on 26-10-26. UPI Ref No 512345678901")), "the refund")
        assertEquals("no", verdict(trace(bank), trace(bank.replace("26-10", "26-09"))), "the number of a monthly mandate")
    }

    @Test fun onlyRealNumbersCount() {
        assertEquals(null, paymentNumber("CUSTOMER", "Ref customer"))
        assertEquals(null, paymentNumber("18002586161", null))
        assertEquals(null, paymentNumber(null, "Rs.500 sent by UPI to 919876543210@ybl"))
        assertEquals(null, paymentNumber(null, "Rs.500 sent by UPI to 512345678901@ybl"))
        assertEquals(null, paymentNumber(null, "Rs.500 sent by UPI to 919876543210"))
        assertEquals("AB12CD34EF5678", paymentNumber("ab12cd34ef5678", null))
    }

    @Test fun sameAmountIsOnlyAQuestion() {
        fun card(shop: String, date: String) = trace("Rs.40.00 spent on your SBI Credit Card ending 1046 at $shop on $date.")
        assertEquals("maybe", verdict(card("DMRC", "26/10/26"), card("DMRC", "26/10/26")))
        assertEquals("maybe", verdict(card("DMRC", "26/10/26"), card("DELHI METRO", "27/10/26")))
        assertEquals("no", verdict(card("DMRC", "26/10/26"), card("DMRC", "27/10/26")), "the same fare every day")
        assertEquals("no", verdict(card("DMRC", "26/10/26"), card("DELHI METRO", "28/10/26")))
        val byHand = Trace(34900, "debit", day, null, null)
        assertEquals("maybe", verdict(trace(bank), byHand))
    }
}
