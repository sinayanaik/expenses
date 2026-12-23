package io.github.sinayanaik.expenses

import android.content.ContentValues
import android.os.ParcelFileDescriptor
import android.provider.Telephony.Sms
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sinayanaik.expenses.data.Added
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.Ticked
import io.github.sinayanaik.expenses.sms.scanInbox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.time.measureTimedValue

/** A full inbox: 3,000 SMS with 300 payments, 30 of them told twice, through Android's own store of SMS and a database file. */
@RunWith(AndroidJUnit4::class)
class ScanSpeedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun shell(command: String) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        .let { ParcelFileDescriptor.AutoCloseInputStream(it).use { out -> out.readBytes() } }

    /** Only the Messages app may, normally. Android can take the access back just after an install, and then stores nothing: so ask again. */
    private fun fillInbox(sms: List<ContentValues>): Int {
        repeat(10) {
            shell("appops set ${context.packageName} WRITE_SMS allow")
            val stored = context.contentResolver.bulkInsert(Sms.Inbox.CONTENT_URI, sms.toTypedArray())
            if (stored > 0) return stored
            Thread.sleep(500)
        }
        return 0
    }

    @Test fun aFullInboxIsQuick() = runBlocking {
        shell("pm grant ${context.packageName} android.permission.READ_SMS")
        val inbox = context.contentResolver
        val sms = List(3_000) { i ->
            ContentValues().apply {
                put(Sms.DATE, Instant.now().minus(i * 40L, ChronoUnit.MINUTES).toEpochMilli())
                put(Sms.ADDRESS, "VM-SPEED${i % 20}")
                put(Sms.BODY, when {
                    i % 100 == 1 -> "Paid Rs.${99 + i} to SHOP via UPI. Ref ${612_000_000_000 + i - 1}"
                    i % 20 == 0 -> "Rs ${100 + i}.00 debited from A/c XX4321 to VPA shop${i % 70}@icici. UPI Ref No ${612_000_000_000 + i}. -HDFC Bank"
                    i % 10 == 0 -> "Rs.${100 + i}.00 spent on your SBI Credit Card ending 1046 at SHOP ${i % 70}. Trxn. not done by you? Report at https://sbicard.com/Dispute"
                    i % 10 < 4 -> "${100_000 + i} is your OTP for txn of Rs.${100 + i}.00 at FLIPKART on your HDFC Bank card ending 1234. Do not share it with anyone."
                    i % 10 < 7 -> "Get Rs.${100 + i} cashback on spends above Rs.5,000 with your HDFC Bank Credit Card ending 1234. T&C apply."
                    else -> "Your parcel $i is out for delivery today. Please keep someone at home to receive it, or choose another day in the app."
                })
            }
        }
        context.deleteDatabase("speed.db")
        val db = Room.databaseBuilder(context, Db::class.java, "speed.db").build()
        try {
            assertEquals(sms.size, fillInbox(sms))
            val ledger = Ledger(db)
            fun <T> timed(what: String, limitSeconds: Int, work: suspend () -> T): T {
                val (value, took) = measureTimedValue { runBlocking { work() } }
                Log.i("ScanSpeed", "$what: ${took.inWholeMilliseconds} ms")
                assertTrue("$what took $took", took.inWholeSeconds < limitSeconds)
                return value
            }
            val since = LocalDate.now().minusDays(90)
            val result = timed("scan", 15) { scanInbox(context, since, ledger = ledger) }
            assertTrue("read ${result.read}", result.read >= sms.size)
            assertTrue("${result.added}", result.added.new >= 300)
            assertTrue("${result.added}", result.added.repeats >= 30)
            assertEquals("again", Added(0, result.added.new, result.added.repeats), timed("scan again", 15) { scanInbox(context, since, ledger = ledger) }.added)
            val home = timed("list", 5) { ledger.home() }
            val shopping = home.known.categories.first { it.name == "Shopping" }.id
            assertEquals(home.waiting.size, timed("save all", 20) { ledger.saveAll(home.waiting.map { Ticked(it.id, shopping, it.duplicate != null) }).count })
            assertEquals(home.waiting.size, timed("all entries", 5) { ledger.entries() }.rows.size)
        } finally {
            inbox.delete(Sms.CONTENT_URI, "${Sms.ADDRESS} LIKE 'VM-SPEED%'", null)
            shell("appops set ${context.packageName} WRITE_SMS default")
            db.close()
            context.deleteDatabase("speed.db")
        }
    }
}
