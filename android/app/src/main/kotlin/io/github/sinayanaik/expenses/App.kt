package io.github.sinayanaik.expenses

import android.app.Application
import android.content.Context
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.Ledger

class App : Application() {
    val ledger by lazy { Ledger(Db.open(this)) }
}

val Context.ledger: Ledger get() = (applicationContext as App).ledger
