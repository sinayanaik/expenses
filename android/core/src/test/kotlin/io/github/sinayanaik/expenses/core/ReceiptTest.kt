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

    private fun paid(lines: List<TextLine>) = assertIs<ReceiptVerdict.Paid>(readReceipt(ImageText(1272, lines))).receipt
    private fun no(lines: List<TextLine>) = assertIs<ReceiptVerdict.No>(readReceipt(ImageText(1272, lines))).reason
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

    @Test fun anAccountNumberInPieces() {
        fun pieces(vararg pieces: Pair<Int, String>) = paid(phonePe(from = pieces[0].second, more = pieces.drop(1).map { (left, text) -> line(left, 1015, text) })).account
        assertEquals("46", pieces(226 to "412345XXXXXXX", 608 to "X46"))
        assertEquals("46", pieces(226 to "412345XXXXXXXX", 638 to "46"))
        assertEquals("4321", pieces(226 to "XXXX XXXX 4321"))
        assertNull(pieces(226 to "412345"), "no end to be seen")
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
        assertEquals("Not added: this payment did not go through", no(phonePe(status = "Transaction Failed")))
        assertEquals("Not added: this payment is not done yet", no(phonePe(status = "Payment Pending")))
        assertEquals("Test Kirana Store", paid(phonePe(name = listOf("Test Kirana Store"), note = "Pending rent")).payee)
        assertEquals("There is no payment receipt in this image", no(emptyList()))
        assertEquals("There is no payment receipt in this image", no(listOf(line(10, 10, "Good morning"), line(10, 80, "₹130"))))
        assertEquals("There is no payment receipt in this image", no(listOf(line(10, 10, "Paid to"), line(10, 80, "a dream"))))
    }

    // ---- The amount: what the reader really gave for made-up receipts -------------------

    /** "7@1123-1145:0.11 2@1150-1174:0.75" */
    private fun measured(top: Int, bottom: Int, signs: String): TextLine {
        val all = signs.split(' ').map { s -> Regex("(.)@(\\d+)-(\\d+):(.+)").matchEntire(s)!!.destructured.let { (t, l, r, c) -> Sign(t, l.toInt(), r.toInt(), c.toFloat()) } }
        return TextLine(all.joinToString("") { it.text }, all.first().left, top, all.last().right, bottom, all)
    }
    private fun amounts(vararg lines: TextLine) = paid(phonePe(amounts = emptyList(), more = lines.toList())).let { it.amountPaise to it.doubt }

    @Test fun theRupeeSignTakenForADigitOrLetter() {
        assertEquals(27_00L to null, amounts(measured(330, 366, "7@1123-1145:0.11 2@1150-1174:0.75 7@1178-1201:0.92"), measured(1024, 1056, "T@1126-1148:0.11 2@1154-1174:0.76 7@1180-1202:0.92")))
        assertEquals(7_00L to null, amounts(measured(1024, 1056, "7@1154-1176:0.12 7@1180-1202:0.61")))
        assertEquals(45_50L to null, amounts(measured(332, 366, "F@1046-1069:0.09 4@1073-1099:0.87 5@1104-1128:0.93 .@1133-1141:0.84 5@1147-1171:0.98 0@1175-1202:0.81")))
        assertEquals(271_00L to null, amounts(measured(332, 366, "2@1104-1168:0.72 7@1172-1187:0.95 1@1192-1201:0.85"), measured(1023, 1057, "7@1108-1130:0.10 2@1135-1156:0.80 7@1161-1183:0.95 1@1187-1200:0.83")))
    }

    @Test fun theRupeeSignLeftOut() {
        assertEquals(130_00L to null, amounts(measured(332, 366, "F@1100-1122:0.09 1@1126-1140:0.65 3@1146-1170:0.97 0@1176-1200:0.69"), measured(1024, 1058, "1@1104-1164:0.68 3@1171-1189:0.97 0@1194-1202:0.81")))
        assertEquals(1250_00L to null, amounts(measured(332, 374, "1@1056-1106:0.56 ,@1107-1123:0.63 2@1128-1150:0.92 5@1160-1182:0.98 0@1188-1202:0.83")))
        assertEquals(1250_00L to null, amounts(measured(332, 374, "1@1056-1106:0.56 .@1107-1123:0.63 2@1128-1150:0.92 5@1160-1182:0.98 0@1188-1202:0.83")), "the comma taken for a point")
        val hundred = measured(1024, 1058, "7@1104-1126:0.17 1@1130-1142:0.71 0@1148-1172:0.89 0@1178-1202:0.88")
        assertEquals(100_00L to null, amounts(measured(332, 366, "1@1098-1162:0.34 0@1169-1187:0.77 0@1193-1200:0.77"), hundred))
        assertEquals(100_00L to null, amounts(measured(332, 366, "1@1098-1162:0.24 0@1169-1187:0.77 0@1193-1200:0.77"), hundred), "even less sure of the digit that covers both")
        assertEquals(149_00L to null, amounts(measured(332, 366, "1@1098-1159:0.38 4@1170-1189:0.93 9@1193-1200:0.80"), measured(1024, 1058, "1@1104-1162:0.29 4@1169-1186:0.79 9@1191-1202:0.84")))
        assertEquals(1250_00L to null, amounts(measured(332, 379, "1@1066-1106:0.28 ,@1107-1123:0.63 2@1128-1150:0.92 5@1160-1182:0.98 0@1188-1202:0.83")), "a comma makes the line higher")
    }

    @Test fun anAmountThatIsNotClearSaysSo() {
        val sure7 = measured(1024, 1056, "7@1123-1145:0.80 2@1150-1174:0.75 7@1178-1201:0.92")
        assertEquals(727_00L to "The amount could also be ₹27.00.", amounts(sure7), "nothing tells what the first 7 is")
        assertEquals(27_00L to null, amounts(sure7, measured(330, 366, "7@1123-1145:0.11 2@1150-1174:0.75 7@1178-1201:0.92")), "but the other one does")
        val different = amounts(measured(332, 366, "1@1100-1155:0.80 3@1164-1185:0.94 0@1192-1200:0.68"), measured(1024, 1058, "1@1104-1164:0.64 8@1171-1189:0.97 0@1194-1202:0.80"))
        assertEquals(130_00L to "The amount could also be ₹180.00.", different)
        assertEquals(null to "The amount could not be read.", amounts())
        // Both amounts were missed, and the account number was broken in two
        assertEquals(null to "The amount could not be read.", amounts(measured(1022, 1058, "X@582-604:0.72 X@608-636:0.77 4@638-663:0.90 6@667-690:0.76")))
        assertEquals(null to "The amount could not be read.", amounts(measured(1022, 1058, "4@638-663:0.90 6@667-690:0.76")))
        assertEquals(null to "The amount could not be read.", amounts(measured(1022, 1058, "X@1082-1104:0.72 X@1108-1136:0.77 4@1138-1163:0.90 6@1167-1190:0.76")))
        assertEquals(5_00L to "Check the amount.", amounts(measured(1024, 1056, "5@1180-1202:0.61")))
    }
}
