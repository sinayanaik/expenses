package io.github.sinayanaik.expenses

import android.app.Application
import android.content.Context
import android.util.Log
import io.github.sinayanaik.expenses.alerts.BillAlerts
import io.github.sinayanaik.expenses.data.Backup
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.Replica
import io.github.sinayanaik.expenses.sync.Account
import io.github.sinayanaik.expenses.sync.Http
import io.github.sinayanaik.expenses.sync.RealHttp
import io.github.sinayanaik.expenses.sync.SyncJob
import io.github.sinayanaik.expenses.sync.Syncer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

private const val SETTLE = 700L                                  // several changes in a row go together

class App : Application() {
    private val db by lazy { Db.open(this) }
    val ledger by lazy { Ledger(db) }
    val replica by lazy { Replica(db) }
    val backup by lazy { Backup(db) }
    var reader: ImageReader? = null                              // tests put a pretend reader here
    var http: Http = RealHttp                                    // tests put a pretend server here
    val syncer by lazy { Syncer(Account(this), replica, { method, url, headers, body -> http.send(method, url, headers, body) }) }
    /** For work that may outlive a screen or a receiver. Android can still end the app at any time. */
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        sendChanges()
        watchBills()
    }

    /** Android never calls this on a phone, only the desktop tests do: what one of them has started must not go on in the next. */
    override fun onTerminate() { background.cancel(); super.onTerminate() }

    /** Sets the alarm for the next card bill anew after every change, also one that an SMS or a sync made. That reads every entry, so it is not done each time an SMS wakes the app. */
    private fun watchBills() {
        watching = background.launch {
            launch { delay(SETTLE); survives { BillAlerts(this@App).start() } }
            survives {
                ledger.billsChanged.conflate().collect {
                    delay(SETTLE)
                    survives { BillAlerts(this@App).check() }
                }
            }
        }
    }
    /** Tests stop it, to choose the time themselves. */
    internal var watching: Job? = null
        private set

    private var sending: Job? = null

    /** From now on every change here is sent, as long as you are signed in. Costs nothing when you are not. */
    fun sendChanges() {
        sending?.cancel()
        if (!syncer.signedIn) return SyncJob.cancel(this)
        sending = background.launch {
            survives {
                var before = replica.stuck()
                replica.editsToSend.collect { n -> if (n > before) SyncJob.schedule(this@App); before = n }
            }
        }
    }
}

/**
 * Whether [work] got through. What goes wrong in the background is no reason for the app to stop. Only where it went wrong goes to the log: what exactly could quote an SMS.
 * Android ends a search through a text that is too much for it with a StackOverflowError.
 */
internal suspend fun survives(work: suspend () -> Unit): Boolean {
    val problem = try { work(); return true } catch (e: CancellationException) { throw e } catch (e: Exception) { e } catch (e: StackOverflowError) { e }
    Log.w("Expenses", "Failed in the background: ${problem.javaClass.name} at ${problem.stackTrace.let { at -> at.firstOrNull { "sinayanaik" in it.className } ?: at.firstOrNull() }}")
    return false
}

private val Context.app get() = applicationContext as App
val Context.ledger: Ledger get() = app.ledger
/** Another one each time, for the images that were shared together. */
fun Context.newReader(): ImageReader = app.reader ?: PhoneReader(app)
val Context.syncer: Syncer get() = app.syncer
val Context.background: CoroutineScope get() = app.background
