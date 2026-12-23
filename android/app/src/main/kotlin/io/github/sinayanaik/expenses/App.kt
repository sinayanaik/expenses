package io.github.sinayanaik.expenses

import android.app.Application
import android.content.Context
import io.github.sinayanaik.expenses.data.Backup
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.Replica
import io.github.sinayanaik.expenses.sync.Account
import io.github.sinayanaik.expenses.sync.Http
import io.github.sinayanaik.expenses.sync.RealHttp
import io.github.sinayanaik.expenses.sync.SyncJob
import io.github.sinayanaik.expenses.sync.Syncer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
    }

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
