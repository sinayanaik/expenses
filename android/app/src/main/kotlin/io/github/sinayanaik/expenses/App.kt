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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

private const val SETTLE = 700L                                  // several changes in a row go together

class App : Application() {
    private val db by lazy { Db.open(this) }
    val ledger by lazy { Ledger(db) }
    val replica by lazy { Replica(db) }
    val backup by lazy { Backup(db) }
    var reader: ImageReader = PhoneReader(this)                  // tests put a pretend reader here
    var http: Http = RealHttp                                    // tests put a pretend server here
    val syncer by lazy { Syncer(Account(this), replica, { method, url, headers, body -> http.send(method, url, headers, body) }) }
    /** For work that may outlive a screen or a receiver. Android can still end the app at any time. */
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        sendChanges()
        watchBills()
    }

    /** Sets the alarm for the next card bill anew after every change, also one that an SMS or a sync made. */
    private fun watchBills() {
        watching = background.launch {
            ledger.billsChanged.conflate().collect {
                delay(SETTLE)
                try { BillAlerts(this@App).check() } catch (e: CancellationException) { throw e } catch (e: RuntimeException) { Log.w("Expenses", "The reminders could not be set", e) }     // no reason for the app to stop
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
            var before = 0
            replica.toSend.collect { n -> if (n > before) SyncJob.schedule(this@App); before = n }
        }
    }
}

private val Context.app get() = applicationContext as App
val Context.ledger: Ledger get() = app.ledger
val Context.reader: ImageReader get() = app.reader
val Context.syncer: Syncer get() = app.syncer
val Context.background: CoroutineScope get() = app.background
