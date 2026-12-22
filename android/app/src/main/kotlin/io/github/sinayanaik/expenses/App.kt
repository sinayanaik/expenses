package io.github.sinayanaik.expenses

import android.app.Application
import android.content.Context
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.Ledger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    val ledger by lazy { Ledger(Db.open(this)) }
    /** For work that may outlive a screen or a receiver. Android can still end the app at any time. */
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

private val Context.app get() = applicationContext as App
val Context.ledger: Ledger get() = app.ledger
val Context.background: CoroutineScope get() = app.background
