package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReceiptTest {
    private val today = LocalDate.of(2026, 11, 15)
    private val sbi = Method("sbi", "SBI Credit Card", "credit_card", "SBI", "1046")
    private val hdfc = Method("hdfc", "HDFC Account", "bank_account", "HDFC", "4321")

    private fun line(left: Int, top: Int, text: String, height: Int = 44, right: Int = left + text.length * 22) = TextLine(text, left, top, right, top + height)
    private fun amount(top: Int, text: String) = line(1204 - text.length * 26, top, text, right = 1204)

    /** PhonePe's receipt, where its reader finds the lines. All names and numbers are made up. */
    private fun phonePe(
        status: String = "Transaction Successful", whenPaid: String = "07:12 pm on 14 Nov 2026", way: String = "Paid to", name: List<String> = listOf("Test Kirana Store"),
        address: String? = "Q100200300@ybl", amounts: List<String> = listOf("₹130", "₹130"), note: String? = "Green tea", id: String = "T2611141912087000111222",
        account: String = "Debited from", from: String = "412345XXXXXXXX46", utr: String? = "UTR: 612345678901", more: List<TextLine> = emptyList(),
    ) = listOfNotNull(line(205, 31, status), line(205, 86, whenPaid), line(67, 217, way)) +
        name.mapIndexed { i, n -> line(226, 322 + i * 55, n) } +
        listOfNotNull(address?.let { line(226, 388 + (name.size - 1) * 55, it) }, amounts.getOrNull(0)?.let { amount(322, it) }, line(181, 536, "Payment Details")) +
        (note?.let { listOf(line(67, 638, "Message"), line(67, 696, it)) } ?: emptyList()) +
        listOfNotNull(line(67, 788, "PhonePe Transaction ID"), line(67, 846, id), line(67, 938, account), line(226, 1013, from),
            amounts.getOrNull(1)?.let { amount(1013, it) }, utr?.let { line(226, 1108, it) }, line(541, 1294, "Powered by"), line(500, 1350, "UPI"), line(650, 1354, "AXIS BANK")) + more

    private fun paid(lines: List<TextLine>) = assertIs<ReceiptVerdict.Paid>(readReceipt(lines)).receipt
    private fun no(lines: List<TextLine>) = assertIs<ReceiptVerdict.No>(readReceipt(lines)).reason
    private fun draft(r: Receipt, vararg methods: Method) =
        draftFromSms(r.asMessage(methods.toList(), today), today, Known(methods.toList(), starterCategories()), r.beside())

    @Test fun everythingOnAReceipt() {
        assertEquals(Receipt(130_00, "debit", "Test Kirana Store", LocalDate.of(2026, 11, 14), "612345678901", "46", "Green tea", null), paid(phonePe()))
        assertEquals(paid(phonePe()), paid(phonePe().shuffled()), "in any order")
    }

    @Test fun becomesAnSmsThatBothAppsRead() {
        val sms = paid(phonePe()).asMessage(listOf(sbi, hdfc), today)
        assertEquals("Rs.130.00 paid to Test Kirana Store on 14-11-2026 from SBI Credit Card ending 1046. UPI Ref 612345678901.", sms)
        val p = parseSms(sms, today)
        assertEquals(listOf(130_00L, "debit", "2026-11-14", "SBI", "credit_card", "1046", "Test Kirana Store", "612345678901", emptyList<String>()),
            listOf(p.amountPaise, p.direction, p.date, p.bank, p.instrumentType, p.last4, p.merchant, p.ref, p.warnings))
        assertNull(readReminder(sms, today))
        assertTrue(isReceipt(sms))
        assertEquals("2026-11-14|130.00|1046|612345678901", fingerprint(p))
    }

    @Test fun fillsInTheCard() {
        val form = EntryForm.of(draft(paid(phonePe()), sbi, hdfc))
        assertEquals(listOf("130.00", "debit", "Test Kirana Store", "sbi", "Green tea", LocalDate.of(2026, 11, 14)),
            listOf(form.amount, form.direction, form.merchant, form.methodId, form.notes, form.date))
    }

    @Test fun namesStayWhole() {
        for (name in listOf("Mr. Sharma", "A.K. Stores", "Cafe via Roma", "Shop on Wheels", "Statement Salon", "Cashback Traders", "ICICI PRUDENTIAL", "Paid Parking", "Due Date Cafe")) {
            for (way in listOf("Paid to" to "debit", "Received from" to "credit")) {
                val d = draft(paid(phonePe(name = listOf(name), way = way.first)), sbi)
                assertEquals(listOf(name, way.second, emptyList<String>(), "sbi", 130_00L), listOf(d.sms.merchant, d.sms.direction, d.sms.warnings, d.methodId, d.sms.amountPaise), name)
            }
        }
        assertEquals("Shri Balaji Super Market And General Stores", paid(phonePe(name = listOf("Shri Balaji Super Market", "And General Stores"))).payee)
        assertEquals("Asha Rao", paid(phonePe(name = listOf("Asha Rao"), address = null, more = listOf(line(95, 345, "AR")))).payee, "without the initials in the picture")
        assertEquals("Asha Rao", paid(phonePe(name = listOf("Asha Rao"), address = "+91 98765 43210")).payee)
    }

    @Test fun aKnownShopGetsItsNameAndCategory() {
        val d = draft(paid(phonePe(name = listOf("ZEPTO MARKETPLACE PRIVATE LIMITED"))), sbi)
        assertEquals(listOf("Zepto", "Groceries"), listOf(d.sms.merchant, starterCategories().first { it.id == d.categoryId }.name))
    }

    @Test fun theCardThatEndsLikeThis() {
        fun method(end: String, vararg methods: Method) = draft(paid(phonePe(from = end)), *methods).methodId
        assertEquals("sbi", method("412345XXXXXXXX46", sbi, hdfc))
        assertEquals("hdfc", method("XXXXXXXX4321", sbi, hdfc))
        assertEquals("hdfc", method("XXXXXX654321", sbi, hdfc))
        assertNull(method("412345XXXXXXXX46", sbi, sbi.copy(id = "other", last4 = "2246")), "two end the same")
        assertEquals("sbi", method("412345XXXXXXXX46", sbi, sbi.copy(id = "other", last4 = "2246", archived = true)))
        assertNull(method("412345XXXXXXXX99", sbi, hdfc))
        assertNull(draft(paid(phonePe(name = listOf("ICICI PRUDENTIAL"), from = "XXXXXXXX99")), sbi).newMethod, "no card is made up from the name of the shop")
    }

    @Test fun moneyThatCameIn() {
        val r = paid(phonePe(way = "Received from", name = listOf("Asha Rao"), account = "Credited to", from = "XXXXXXXX4321"))
        assertEquals("Rs.130.00 received from Asha Rao on 14-11-2026 in HDFC A/c XX4321. UPI Ref 612345678901.", r.asMessage(listOf(sbi, hdfc), today))
        val d = draft(r, sbi, hdfc)
        assertEquals(listOf("credit", "hdfc", "From people"), listOf(d.sms.direction, d.methodId, starterCategories().first { it.id == d.categoryId }.name))
    }

    @Test fun whatIsMissingStaysEmpty() {
        val r = paid(phonePe(note = null, utr = null))
        assertNull(r.note); assertNull(r.ref)
        assertEquals("Rs.130.00 paid to Test Kirana Store on 14-11-2026. UPI.", r.asMessage(emptyList(), today))
        assertNull(paid(phonePe(amounts = emptyList())).amountPaise)
        val nameless = draft(paid(phonePe(name = emptyList())), sbi)
        assertEquals(listOf(null, 130_00L), listOf(nameless.sms.merchant, nameless.sms.amountPaise))
    }

    @Test fun theDateIsAlsoInTheNumber() {
        assertEquals(LocalDate.of(2026, 11, 14), paid(phonePe(whenPaid = "O7:l2 pm")).date)
        assertNull(paid(phonePe(id = "T26l1141912O87")).doubt)
        val r = paid(phonePe(whenPaid = "07:12 pm on 11 Nov 2026"))
        assertEquals(LocalDate.of(2026, 11, 11) to "The date could also be 14 Nov 2026.", r.date to r.doubt)
        assertNull(paid(phonePe(id = "T2699991912087000111222")).doubt, "not a date")
    }

    @Test fun nothingToAdd() {
        assertEquals("Not added: this payment is failed", no(phonePe(status = "Transaction Failed")))
        assertEquals("Not added: this payment is pending", no(phonePe(status = "Payment Pending")))
        assertEquals("Test Kirana Store", paid(phonePe(name = listOf("Test Kirana Store"), note = "Pending rent")).payee)
        assertEquals("There is no payment receipt in this image", no(emptyList()))
        assertEquals("There is no payment receipt in this image", no(listOf(line(10, 10, "Good morning"), line(10, 80, "₹130"))))
        assertEquals("There is no payment receipt in this image", no(listOf(line(10, 10, "Paid to"), line(10, 80, "a dream"))))
    }
}
