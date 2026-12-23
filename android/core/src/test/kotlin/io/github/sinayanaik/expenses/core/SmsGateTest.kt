package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SmsGateTest {
    private val day = LocalDate.of(2026, 11, 5)

    private fun notifies(sms: String, sender: String = "VM-HDFCBK-S") = assertIs<SmsVerdict.Transaction>(checkSms(sender, sms, day), sms).sms
    private fun ignores(sms: String, sender: String = "VM-HDFCBK-S") = assertIs<SmsVerdict.Ignored>(checkSms(sender, sms, day), sms)

    @Test fun `notifies for payments and credits`() {
        listOf(
            "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26. Trxn. not done by you? Report at https://sbicard.com/Dispute",
            "Sent Rs.250.00 From HDFC Bank A/C *4321 To SWIGGY On 25/10/26 Ref 529812345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
            "Dear UPI user A/C X5678 debited by 120.00 on date 24Oct26 trf to BLINKIT Refno 429876543210. If not u? call 1800111109. -SBI",
            "INR 3,499.00 spent on ICICI Bank Card XX9012 on 23-Oct-26 at AMAZON PAY IN. Avl Lmt: INR 1,23,456.00. To dispute, call 18001080",
            "Your A/c XX7788 is credited with Rs.5,000.00 on 22-10-26 by UPI from RAHUL KUMAR. UPI Ref 123456789012 -Axis Bank",
            "Refund of Rs.799.00 from MYNTRA has been credited to your ICICI Bank Card XX9012 on 18-Oct-26.",
            "Rs.60 paid to CHAI POINT from your Paytm wallet.",
        ).forEach { notifies(it) }
    }

    @Test fun `advice about OTPs does not hide a real payment`() {
        notifies("Rs.500.00 debited from A/c XX1234 on 01-11-26 to ZOMATO. UPI Ref 612345678901. Never share your OTP or PIN with anyone. -HDFC Bank")
        notifies("Rs.900 spent on HDFC Bank Card XX1234 at CROMA on 01-11-26. Convert to EMI and get 10% off: hdfc.in/emi")
    }

    @Test fun `money back after a failed payment still counts`() {
        val p = notifies("Rs.500.00 for your failed txn has been reversed and credited to A/c XX1234 on 01-11-26. The merchant could not be paid. -HDFC Bank")
        assertEquals(50_000, p.amountPaise)
    }

    @Test fun `keeps bills and autopay apart from payments`() {
        fun later(sms: String) = assertIs<SmsVerdict.Later>(checkSms("VM-HDFCBK-S", sms, day), sms).reminder.let { listOf(it.kind, it.payee, it.amountPaise, it.dueOn.toString()) }
        assertEquals(listOf("card", "SBI Credit Card", 12_345_00L, "2026-11-05"), later("Your SBI Card statement is generated. Total amt due Rs.12,345.00, min amt due Rs.620.00. Payment due date 05/11/26."))
        assertEquals(listOf("autopay", "Netflix", 649_00L, "2026-11-07"), later("Rs.649.00 will be debited from HDFC Bank A/c XX1234 on 07-11-26 for NETFLIX autopay."))
        ignores("Your SBI Card statement is generated. Total amt due Rs.0.00. Payment due date 05/11/26.")
    }

    @Test fun `ignores OTPs and requests`() {
        ignores("123456 is your OTP for txn of Rs.500.00 at FLIPKART on your HDFC Bank card ending 1234. Do not share it with anyone.")
        ignores("RAHUL has requested money from you on UPI. On approving, Rs.500 will be debited from your A/c XX1234.")
    }

    @Test fun `ignores payments that did not happen`() {
        ignores("Your txn of Rs.2,000.00 at CROMA on HDFC Bank Card XX1234 was declined due to insufficient balance.")
        ignores("UPI payment of Rs.100 from A/c XX1234 has failed. Ref 612345678901.")
        ignores("Alert: Rs.100 could not be debited from A/c XX1234 for SIP. Ref 612345678901.")
    }

    @Test fun `ignores offers`() {
        ignores("Get Rs.500 cashback on spends above Rs.5,000 with your HDFC Bank Credit Card ending 1234. T&C apply.")
        ignores("Congratulations! You are eligible for a pre-approved loan of Rs.5,00,000 credited in 10 seconds to A/c XX1234.")
        ignores("Rs.100 debited from A/c XX1234 on 01-11-26. Ref 612345678901", sender = "VM-HDFCBK-P")
        ignores("Recharge with Rs.299 and enjoy 2GB/day. You have used 90% of your data.", sender = "JD-JIOINF-S")
    }

    @Test fun `ignores people and other messages`() {
        ignores("I sent Rs.500 to your a/c 1234, check UPI ref 612345678901", sender = "+919876543210")
        ignores("I sent Rs.500 to your a/c 1234, check UPI ref 612345678901", sender = "9876543210")
        ignores("Your parcel is out for delivery today.", sender = "AX-AMAZON-S")
        ignores("Available balance in A/c XX1234 as on 01-11-26 is Rs.9,500.10. -HDFC Bank")
    }

    @Test fun `accepts short codes`() { notifies("Rs.45.00 debited from A/c XX1234 on 01-11-26 to RAMESH. Ref 612345678901", sender = "57575") }

    @Test fun `an SMS without a date gets the day it arrived`() {
        val p = notifies("Paid Rs.45 to Ramesh Kirana Store via UPI. Ref 612345678901")
        assertEquals("2026-11-05", p.date)
    }
}
