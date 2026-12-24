package io.github.sinayanaik.expenses.core

import java.io.File
import java.time.LocalDate
import javax.imageio.ImageIO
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

    // ---- Google Pay -----------------------------------------------------------------

    private fun centred(top: Int, text: String, height: Int = 44) = line(636 - text.length * 11, top, text, height)

    /** Google Pay's receipt, as on a screenshot. All names and numbers are made up. */
    private fun googlePay(
        header: List<String> = listOf("From asha rao"), contact: String? = "+91 ••••• •3456", amount: List<TextLine> = listOf(centred(644, "₹120", 118)), note: String? = null,
        status: String? = "Completed", whenPaid: String? = "14 Nov 2026, 7:12 pm", bank: String = "HDFC Bank 4321", upi: String = "UPI reference number", ref: String? = "612345678901",
        to: String = "To: VIKRAM TEST", from: List<String> = listOf("From: ASHA DEVI RAO (Union Bank", "of India)"), google: String = "Google transaction ID", more: List<TextLine> = emptyList(),
    ) = header.mapIndexed { i, t -> centred(480 - (header.size - 1 - i) * 55, t) } + amount +
        listOfNotNull(contact?.let { centred(535, it, 34) }, note?.let { centred(790, it) }, status?.let { centred(850, it) }, whenPaid?.let { centred(980, it) }, line(294, 1185, bank)) +
        listOfNotNull(line(114, 1355, upi).takeIf { ref != null }, ref?.let { line(114, 1420, it) }, line(114, 1525, to), line(114, 1590, "••••test@okhdfcbank on Google Pay")) +
        from.mapIndexed { i, t -> line(114, 1690 + i * 55, t) } +
        listOf(line(114, 1815, "••••rao@okaxis on Google Pay"), line(114, 1915, google), line(114, 1980, "CICAgTest0Abcde"), centred(2145, "Payments may take up to 3 working days to be reflected in"), centred(2190, "your account"), centred(2265, "POWERED BY")) + more
    private val onScreen = listOf(line(83, 80, "1:58"), line(920, 80, "88 B/s"), line(1030, 80, "5G"), line(1133, 80, "71"), line(610, 320, "A", 50), line(172, 2575, "Having issues?"), line(612, 2575, "Share"))
    private val day = LocalDate.of(2026, 11, 14)

    @Test fun everythingOnAGooglePayReceipt() {
        val received = Receipt(120_00, "credit", "asha rao", day, "612345678901", "4321", null, null)
        assertEquals(received, paid(googlePay()))
        assertEquals(received, paid(googlePay(more = onScreen)), "a screenshot")
        repeat(20) { assertEquals(received, paid(googlePay(more = onScreen).shuffled()), "in any order") }
        val spent = googlePay(header = listOf("To Test Kirana Store"), contact = "••••store@okaxis", note = "Green tea", upi = "UPI transaction ID", to = "To: TEST KIRANA", from = listOf("From: VIKRAM TEST (HDFC Bank)"))
        assertEquals(received.copy(direction = "debit", payee = "Test Kirana Store", note = "Green tea"), paid(spent))
    }

    @Test fun aGooglePayReceiptFillsInTheCard() {
        val r = paid(googlePay())
        assertEquals("Rs.120.00 received from asha rao on 14-11-2026 in HDFC A/c XX4321. UPI Ref 612345678901.", r.asMessage(listOf(sbi, hdfc), today))
        val d = draft(r, sbi, hdfc)
        assertEquals(listOf("asha rao", "credit", "hdfc", 120_00L, "From people"), listOf(d.sms.merchant, d.sms.direction, d.methodId, d.sms.amountPaise, starterCategories().first { it.id == d.categoryId }.name))
        assertEquals("debit", draft(paid(googlePay(header = listOf("To Statement Salon"))), hdfc).sms.direction)
    }

    @Test fun whoItIsOnGooglePay() {
        fun payee(vararg header: String, contact: String? = null, more: List<TextLine> = emptyList()) = paid(googlePay(header = header.toList(), contact = contact, more = more)).payee
        assertEquals("Shri Balaji Super Market And General Stores", payee("To Shri Balaji Super Market", "And General Stores"))
        assertEquals("To Go Cafe", payee("To To Go Cafe"))
        for (dots in listOf("+91 ••••• •3456", "+91 ..... .3456", "+91 eeeee e3456", "+91 ooooo o3456", "91 ***** *3456", "+913456", "t91 98765 43210"))
            assertEquals("asha rao" to 120_00L, paid(googlePay(contact = dots)).let { it.payee to it.amountPaise }, dots)
        assertEquals("ASHA DEVI RAO", payee("From +91 98765 43210"), "someone who is not in your contacts")
        assertEquals("ASHA DEVI RAO", payee("From"))
        assertEquals("Test Kirana Store", payee("To Test Kirana Store", contact = "Banking name: TEST KIRANA PRIVATE LIMITED"))
        assertEquals("asha rao", payee("Frorn asha rao"))
    }

    @Test fun theAccountOnGooglePay() {
        fun account(bank: String, more: List<TextLine> = emptyList()) = paid(googlePay(bank = bank, more = more)).account
        for (bank in listOf("HDFC Bank 4321", "HDFC Bank ••4321", "HDFC Bank XXXX4321", "HDFC Bank 4321 ^", "RuPay Credit Card 4321")) assertEquals("4321", account(bank), bank)
        assertEquals("4321", account("HDFC Bank 4321", listOf(line(120, 1187, "kotak"))), "letters in the picture of the bank")
        assertNull(account("UPI Lite"))
    }

    @Test fun theNumberOnGooglePay() {
        for (heading in listOf("UPI transaction ID", "UPl transaction lD", "UPI reference number", "UPI ref no.", "UPI reference number D", "something else"))
            assertEquals("612345678901", paid(googlePay(upi = heading)).ref, heading)
        assertEquals("612345678901", paid(googlePay(ref = "612345678901 D")).ref, "with the button to copy it")
        assertNull(paid(googlePay(ref = null)).ref)
    }

    @Test fun whetherAGooglePayPaymentIsDone() {
        for (status in listOf("Completed", "O Completed", "✓ Completed", "Cornpleted", "©Completed")) assertNull(paid(googlePay(status = status)).doubt, status)
        for (status in listOf("Failed", "! Failed", "X Failed", "Payment failed", "Declined")) assertEquals("Not added: this payment did not go through", no(googlePay(status = status)), status)
        for (status in listOf("Pending", "O Processing", "Payment pending")) assertEquals("Not added: this payment is not done yet", no(googlePay(status = status)), status)
        assertEquals("Pending rent" to null, paid(googlePay(note = "Pending rent")).let { it.note to it.doubt })
        assertEquals("Check that this payment was completed.", paid(googlePay(status = null)).doubt)
    }

    @Test fun theDateOnGooglePay() {
        for (text in listOf("14 Nov 2026, 7:12 pm", "Nov 14, 2026, 7:12 PM", "14 November 2026 at 7:12 pm", "14Nov 2026,7:12pm")) assertEquals(day to null, paid(googlePay(whenPaid = text)).let { it.date to it.doubt }, text)
        assertEquals(day, paid(googlePay(note = "Rent 1 Nov 2026")).date)
        assertEquals(null to "The date could not be read, so it says today.", paid(googlePay(whenPaid = null)).let { it.date to it.doubt })
        assertEquals("The date could not be read, so it says today.", paid(phonePe(whenPaid = "O7:l2 pm", id = "T26l1141912O87")).doubt)
    }

    @Test fun notAGooglePayReceipt() {
        val nothing = "There is no payment receipt in this image"
        assertEquals(nothing, no(listOf(centred(100, "From Rahul"), centred(200, "₹130", 118))), "a chat")
        assertEquals(nothing, no(listOf(centred(100, "From Rahul"), centred(200, "₹130", 118), centred(400, "14 Nov 2026, 7:12 pm"))))
        assertEquals(nothing, no(listOf(centred(100, "To do"), centred(200, "Completed"), centred(300, "14 Nov 2026"))))
        assertEquals("The top of this receipt is missing. Share the whole image", no(googlePay().filter { it.top > 600 }))
    }

    @Test fun theAmountOnGooglePay() {
        fun read(vararg amount: TextLine) = paid(googlePay(amount = amount.toList())).let { it.amountPaise to it.doubt }
        for ((text, paise) in listOf("₹7" to 7_00L, "₹1,250" to 1250_00L, "₹1,00,000" to 100000_00L, "₹1.00.000" to 100000_00L, "₹1,00,000.50" to 100000_50L, "₹45.50" to 45_50L, "₹ 120" to 120_00L))
            assertEquals(paise to null, read(centred(644, text, 118)), text)
        assertEquals(null to "The amount could not be read.", read(), "never the end of the phone number")
        assertEquals(null to "The amount could not be read.", paid(googlePay(amount = emptyList(), contact = "3456")).let { it.amountPaise to it.doubt })
    }

    // ---- The shapes in the image ------------------------------------------------------

    private val images = File("../app/src/androidTest/assets")
    private fun shapesOf(image: String, left: Int, top: Int, right: Int, bottom: Int) = ImageIO.read(File(images, image)).let { shapesIn(it.getRGB(left, top, right - left, bottom - top, null, 0, right - left), right - left, left, top) }
    /** What the reader could make of the shapes: [text] has a letter or digit for each, a space for one it left out, and "+" before one that covers the ₹ too. */
    private fun readAs(text: String, shapes: List<Shape>, sureOfFirst: Float = 0.9f): TextLine {
        val signs = mutableListOf<Sign>()
        val at = shapes.iterator()
        var from: Int? = null
        for (c in text) {
            if (c == '+') { from = at.next().left; continue }
            val s = at.next()
            if (c != ' ') signs += Sign(c.toString(), from ?: s.left, s.right, if (signs.isEmpty()) sureOfFirst else 0.9f)
            from = null
        }
        return TextLine(signs.joinToString("") { it.text }, signs.first().left, shapes.minOf { it.top }, signs.last().right, shapes.maxOf { it.bottom }, signs, shapes)
    }

    @Test fun theShapesOfAnAmount() {
        for ((image, number) in listOf("from-dark-120" to "120", "from-dark-7" to "7", "from-dark-111" to "111", "from-light-100000" to "1,00,000")) {
            val shapes = shapesOf("googlepay/$image.jpg", 200, 620, 1072, 790)
            assertEquals(number.length + 1, shapes.size, "$image has $shapes")
            val paise = parsePaise(number)
            for (sign in listOf("7", "R", " ", "+")) assertEquals(paise to null, paid(googlePay(amount = listOf(readAs(sign + number, shapes)))).let { it.amountPaise to it.doubt }, "$image with $sign for the ₹")
        }
        assertEquals(emptyList(), shapesOf("googlepay/from-dark-120.jpg", 10, 1000, 60, 1050), "nothing there")
    }

    @Test fun aSecondLookAtAnAmount() {
        fun look(lines: List<TextLine>) = missedAmount(ImageText(1272, lines))
        val missed = googlePay(amount = emptyList(), more = onScreen)
        assertEquals(569 until 850, look(missed), "between the phone number and the status")
        assertEquals(569 until 790, look(googlePay(amount = emptyList(), note = "Green tea")), "or your note")
        assertNull(look(phonePe(amounts = emptyList())))
        assertNull(look(googlePay(status = null, whenPaid = null)))
        assertNull(look(listOf(centred(100, "To do"))))
        fun amountOf(image: String): List<Shape> = ImageIO.read(File(images, "googlepay/$image.jpg")).let { amountIn(it.getRGB(0, 569, 1272, 281, null, 0, 1272), 1272, 0, 569) }
        val seven = amountOf("from-dark-7")
        assertEquals(2, seven.size)
        assertNull(look(googlePay(amount = listOf(amountLine("120120120", amountOf("from-dark-120"))!!))), "this one is clear")
        assertEquals(569 until 850, look(googlePay(amount = listOf(readAs("7120", amountOf("from-dark-120")).copy(shapes = seven)))), "this one is not")
        for ((image, number) in listOf("from-dark-7" to "7", "from-dark-120" to "120", "from-light-100000" to "100000"))
            assertEquals(parsePaise(number) to null, paid(missed + amountLine(number.repeat(3), amountOf(image))!!).let { it.amountPaise to it.doubt }, image)
        for (read in listOf("", "7", "77", "771", "7777", "l77")) assertNull(amountLine(read, seven), read)
        assertEquals(emptyList(), ImageIO.read(File(images, "googlepay/from-dark-120.jpg")).let { amountIn(it.getRGB(0, 440, 1272, 70, null, 0, 1272), 1272) }, "a name is not an amount")
    }

    @Test fun onlyShapesThatFitAreCounted() {
        fun shape(left: Int, right: Int, height: Int = 118, bottom: Int = 762) = Shape(left, right, bottom - height, bottom)
        val rupee = Shape(487, 539, 668, 743)
        val sum = listOf(rupee, shape(547, 588), shape(609, 681), shape(695, 783))
        fun read(text: String, shapes: List<Shape>, fit: List<Shape> = shapes) = paid(googlePay(amount = listOf(readAs(text, shapes).copy(shapes = fit)))).let { it.amountPaise to it.doubt }
        assertEquals(120_00L to null, read("7120", sum))
        assertEquals(120_00L to null, read("7120", sum, listOf(shape(300, 360)) + sum), "something further to the left")
        assertEquals(120_00L to "The amount could also be ₹20.00.", read(" 120", sum, sum.take(2) + shape(609, 783)), "two that touch cannot be counted")
        assertEquals(120_00L to "The amount could also be ₹20.00.", read(" 120", sum, sum.drop(1)), "without the ₹")
        val same = listOf(shape(487, 539)) + sum.drop(1)
        assertEquals(120_00L to null, paid(googlePay(amount = listOf(readAs("7120", same, sureOfFirst = 0.1f)))).let { it.amountPaise to it.doubt }, "a ₹ as high as the digits")
        assertEquals(7120_00L to "The amount could also be ₹120.00.", read("7120", same), "nothing tells what the 7 is")
        val cents = listOf(rupee, shape(547, 610), shape(620, 681), shape(690, 706, 18), shape(715, 783), shape(795, 860))
        assertEquals(45_50L to null, read(" 45.50", cents))
        assertEquals(45_50L to null, read(" 45,50", cents), "a point taken for a comma")
        assertEquals(45_50L to null, read(" 45 50", cents), "a point left out")
    }
}
