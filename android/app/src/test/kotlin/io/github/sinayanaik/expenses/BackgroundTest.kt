package io.github.sinayanaik.expenses

import android.Manifest
import android.app.job.JobScheduler
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.provider.Telephony
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.Connection
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.sms.LastSms
import io.github.sinayanaik.expenses.sms.SmsReceiver
import io.github.sinayanaik.expenses.sync.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration
import java.time.LocalDate

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."

/** As Android hands out an SMS from a sender with a name: in parts of 70 characters. */
private fun smsIntent(sender: String, text: String): Intent {
    val name = sender.foldIndexed(java.math.BigInteger.ZERO) { i, all, c -> all.or(c.code.toBigInteger().shiftLeft(7 * i)) }.toByteArray().reversedArray().copyOf((sender.length * 7 + 7) / 8)
    val head = byteArrayOf(0, 4, ((sender.length * 7 + 3) / 4).toByte(), 0xD0.toByte()) + name + byteArrayOf(0, 8) + byteArrayOf(0x62, 0x01, 0x62, 0x01, 0, 0, 0)
    val parts = text.chunked(70).map { part -> part.toByteArray(Charsets.UTF_16BE).let { head + it.size.toByte() + it } }
    return Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).putExtra("pdus", parts.toTypedArray()).putExtra("format", "3gpp")
}

/** What the app does while nobody looks at it: little, and without stopping. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackgroundTest {
    private val app = ApplicationProvider.getApplicationContext<App>()
    private val jobs = app.getSystemService(JobScheduler::class.java)

    @Before fun allowEverything() = shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, "android.permission.POST_NOTIFICATIONS")

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError(what)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }
    private fun byHand(merchant: String) = runBlocking { app.ledger.save(Target.Manual, EntryForm(amount = "20", date = LocalDate.now(), merchant = merchant)) }

    @Test fun anErrorDoesNotStopTheAppNorTellTheLogAboutTheSms() {
        assertFalse(runBlocking { survives { error("Not a number: $ZEPTO") } })
        assertFalse(runBlocking { survives { throw StackOverflowError(ZEPTO) } })
        assertTrue(runBlocking { survives { } })
        val said = ShadowLog.getLogsForTag("Expenses").map { it.msg + it.throwable }
        assertEquals(2, said.size)
        assertTrue(said.toString(), said.first().contains("IllegalStateException at io.github.sinayanaik.expenses.BackgroundTest") && said.none { "ZEPTO" in it })
        assertThrows("a stop is not an error", CancellationException::class.java) { runBlocking { survives { throw CancellationException() } } }
    }

    @Test fun anSmsThatCannotBeKeptIsNotLostInSilence() {
        runBlocking { app.ledger.known() }
        SQLiteDatabase.openDatabase(app.getDatabasePath("expenses.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TABLE pending_sms") }
        SmsReceiver().onReceive(app, smsIntent("VM-SBICRD", ZEPTO))
        until("Home does not tell") { LastSms.load(app)?.outcome?.startsWith("Something went wrong with it") == true }
        assertTrue(ShadowLog.getLogs().none { "ZEPTO" in it.msg.orEmpty() || "ZEPTO" in it.throwable?.message.orEmpty() })
        SmsReceiver().onReceive(app, smsIntent("VM-HDFCBK", "123456 is your OTP for txn of Rs.500.00 at FLIPKART on your HDFC Bank card ending 1234."))
        until("the next one is not seen") { LastSms.load(app)?.outcome?.startsWith("Ignored") == true }
    }

    /** A project without the newest supabase/update.sql: a commitment waits until it has that. */
    @Test fun whatCannotBeSentIsNotTriedWithEverySms() {
        val server = FakeSupabase().also { it.sql = 2 }
        app.http = server
        runBlocking {
            app.ledger.saveCommitment(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", LocalDate.now().plusDays(5), madeOn = LocalDate.now().minusDays(20)))
            app.syncer.connect(Connection(PROJECT, PUBLIC_KEY)); app.syncer.signIn(server.email, server.code)
            assertTrue(app.syncer.sync() is SyncStatus.Failed)
        }
        jobs.cancelAll()
        app.sendChanges()                                        // as at every start of the app
        Thread.sleep(500)
        assertEquals("nothing new to send", 0, jobs.allPendingJobs.size)
        byHand("Tea")
        until("a new entry is not sent") { jobs.allPendingJobs.size == 1 }
        // The app ended before that sync could run, and the phone restarted
        jobs.cancelAll(); app.sendChanges()
        until("the entry is forgotten") { jobs.allPendingJobs.size == 1 }
    }

    /** See the manifest for why one of them stays. */
    @Test fun theReaderOfReceiptsDoesNotStartWithTheAppAndTellsGoogleNothing() {
        val parts = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS or PackageManager.GET_SERVICES).run { providers.orEmpty().toList() + services.orEmpty() }.map { it.name.substringAfterLast('.') }
        assertEquals(listOf("JobInfoSchedulerService"), parts.filter { it in listOf("MlKitInitProvider", "TransportBackendDiscovery", "JobInfoSchedulerService") })
    }

    @Test fun aScreenYouDoNotSeeRestsAndIsUpToDateWhenYouComeBack() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var model: MainViewModel? = null
            scenario.onActivity { model = ViewModelProvider(it)[MainViewModel::class.java] }
            fun recent() = model!!.home.value?.recent?.map { it.merchant }
            until("empty") { recent() == emptyList<String>() }
            byHand("Tea"); until("not shown") { recent() == listOf("Tea") }
            scenario.moveToState(Lifecycle.State.CREATED)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            byHand("Bun")
            repeat(30) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() }          // long enough for it to show up, if it still did
            assertEquals("still working in the background", listOf("Tea"), recent())
            scenario.moveToState(Lifecycle.State.RESUMED)
            until("not up to date") { recent()?.toSet() == setOf("Tea", "Bun") }
        }
    }
}
