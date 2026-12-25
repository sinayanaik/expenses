package io.github.sinayanaik.expenses

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.Receipt
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.Ledger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** A new version of the app opens the database of an older one, with everything still in it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)           // not our own: that one opens the same database to see which bills are due
class UpgradeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "expenses.db"

    @After fun clean() { context.deleteDatabase(name) }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    /** As version [n] of the database was made: schemas/ has its tables. */
    private fun make(n: Int, fill: SQLiteDatabase.() -> Unit) {
        val schema = JSONObject(File("schemas/io.github.sinayanaik.expenses.data.Db/$n.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (table in schema.getJSONArray("entities").objects()) {
                fun sql(o: JSONObject) = o.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName"))
                db.execSQL(sql(table))
                table.optJSONArray("indices")?.objects()?.forEach { db.execSQL(sql(it)) }
            }
            schema.getJSONArray("setupQueries").let { all -> repeat(all.length()) { db.execSQL(all.getString(it)) } }
            db.fill()
            db.version = n
        }
    }

    @Test fun fromTheFirstVersion() = runBlocking {
        make(1) {
            execSQL("INSERT INTO payment_methods (id, name, type, bank, last4, keywords, is_default, archived, dirty, _v, seed) VALUES ('card', 'SBI Credit Card', 'credit_card', 'SBI', '1046', '[]', 1, 0, 0, 3, 0)")
            execSQL("INSERT INTO categories (id, name, kind, sort_order, dirty, _v, seed) VALUES ('food', 'Food', 'expense', 0, 0, 1, 0)")
            execSQL("INSERT INTO transactions (id, amount_paise, direction, occurred_on, merchant, merchant_key, payment_method_id, category_id, tags, source, raw_sms, created_at, dirty, _v, seed) " +
                "VALUES ('tea', 2050, 'debit', '2026-10-25', 'Tea', 'tea', 'card', 'food', '[\"a\"]', 'sms', 'Rs.20.50 spent', '2026-10-25T10:00:00.000Z', 1, 1, 0)")
        }
        val db = Db.open(context)
        val entries = Ledger(db).entries()
        val tea = entries.rows.single()
        assertEquals(listOf("tea", 2050L, "Tea", listOf("a"), "Rs.20.50 spent", true), listOf(tea.id, tea.amountPaise, tea.merchant, tea.tags, tea.rawSms, tea.sync.dirty))
        assertEquals(listOf("Food", "SBI Credit Card"), listOf(entries.known.category("food")?.name, entries.known.methodName("card")))
        assertNull(entries.known.method("card")!!.balancePaise)
        assertEquals("the categories that are new in this version", listOf("Card bill payment", "Cashback", "Food", "From people"), entries.known.categories.map { it.name }.sorted())
        val card = entries.known.method("card")!!
        Ledger(db).saveMethod(card.copy(balancePaise = 5_00, billDay = 5))
        assertEquals(5_00L, Ledger(db).known().method("card")!!.balancePaise)
        db.close()
    }

    @Test fun fromTheSecondVersion() = runBlocking {
        make(2) {
            execSQL("INSERT INTO payment_methods (id, name, type, bank, last4, keywords, is_default, archived, balance_paise, bill_day, dirty, _v, seed) VALUES ('card', 'SBI Credit Card', 'credit_card', 'SBI', '1046', '[]', 1, 0, 500, 5, 0, 3, 0)")
        }
        val db = Db.open(context); val ledger = Ledger(db)
        assertEquals("500, 5", ledger.known().method("card")!!.let { "${it.balancePaise}, ${it.billDay}" })
        assertEquals(1, ledger.addText("Your Airtel postpaid bill of Rs.799.00 is due tomorrow.").reminders.size)
        assertEquals("Airtel", ledger.home().due.single().title)
        db.close()
    }

    @Test fun fromTheFourthVersion() = runBlocking {
        make(4) {
            execSQL("INSERT INTO categories (id, name, kind, sort_order, dirty, _v, seed) VALUES ('food', 'Food', 'expense', 0, 0, 1, 0)")
            execSQL("INSERT INTO payment_methods (id, name, type, bank, last4, keywords, is_default, archived, limit_paise, bill_day, dirty, _v, seed) VALUES ('card', 'SBI Credit Card', 'credit_card', 'SBI', '1046', '[]', 1, 0, 10000000, 20, 0, 3, 0)")
            execSQL("INSERT INTO reminders (id, kind, payee, amount_paise, min_paise, due_on, bank, last4, created_at, dirty, _v, seed) VALUES ('bill', 'card', 'SBI', 1234500, 61700, '2026-11-09', 'SBI', '1046', '2026-10-21T10:00:00.000Z', 0, 1, 0)")
        }
        val db = Db.open(context); val ledger = Ledger(db)
        val card = ledger.cards().cards.single()
        assertEquals("a bill from before finds its card", listOf(12_345_00L, 617_00L, LocalDate.of(2026, 10, 20), "SBI Credit Card"), card.bills.first { it.reminder.id == "bill" }.let { listOf(it.totalPaise, it.reminder.minPaise, it.made, it.title) })
        assertEquals(listOf(1_00_000_00L, null, null, null), card.card.let { listOf(it.limitPaise, it.dueDay, it.dueAfter, it.limitFrom) })
        ledger.saveMethod(card.card.copy(dueDay = 9))
        assertEquals(9, ledger.known().method("card")!!.dueDay)
        db.close()
    }

    @Test fun fromTheFifthVersion() = runBlocking {
        make(5) {
            execSQL("INSERT INTO categories (id, name, kind, sort_order, dirty, _v, seed) VALUES ('food', 'Food', 'expense', 0, 0, 1, 0)")
            execSQL("INSERT INTO payment_methods (id, name, type, bank, last4, keywords, is_default, archived, bill_day, due_day, dirty, _v, seed) VALUES ('card', 'SBI Credit Card', 'credit_card', 'SBI', '1046', '[]', 1, 0, 20, 9, 0, 3, 0)")
            execSQL("INSERT INTO reminders (id, kind, payee, amount_paise, due_on, payment_method_id, billed_on, created_at, dirty, _v, seed) VALUES ('bill', 'card', 'SBI', 1234500, '2026-11-09', 'card', '2026-10-20', '2026-10-21T10:00:00.000Z', 0, 1, 0)")
            execSQL("INSERT INTO transactions (id, amount_paise, direction, occurred_on, merchant, merchant_key, category_id, tags, source, created_at, dirty, _v, seed) VALUES ('rent', 1500000, 'debit', '2026-10-05', 'Ravi', 'ravi', 'food', '[]', 'manual', '2026-10-05T10:00:00.000Z', 0, 1, 0)")
        }
        val db = Db.open(context); val ledger = Ledger(db) { Instant.parse("2026-10-26T10:00:00Z") }
        val cards = ledger.cards()
        assertEquals(listOf(12_345_00L, false, null, 0), listOf(cards.cards.single().bills.first { it.reminder.id == "bill" }.totalPaise, cards.cards.single().card.payLater, ledger.entry("rent")!!.commitmentId, cards.commitments.size))
        ledger.saveCommitment(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", LocalDate.of(2026, 11, 5)), entryId = "rent")
        assertEquals(listOf(15_000_00L), ledger.cards().commitments.single().payments.map { it.amountPaise })
        db.close()
    }

    @Test fun fromTheSixthVersion() = runBlocking {
        make(6) {
            execSQL("INSERT INTO categories (id, name, kind, sort_order, dirty, _v, seed) VALUES ('food', 'Food', 'expense', 0, 0, 1, 0)")
            execSQL("INSERT INTO payment_methods (id, name, type, bank, last4, keywords, is_default, archived, dirty, _v, seed) VALUES ('card', 'SBI Credit Card', 'credit_card', 'SBI', '1046', '[]', 1, 0, 0, 3, 0)")
            for ((id, amount, made, due) in listOf(listOf("sep", "100000", "2026-09-20", "2026-10-09"), listOf("oct", "150000", "2026-10-20", "2026-11-09")))
                execSQL("INSERT INTO reminders (id, kind, payee, amount_paise, due_on, payment_method_id, billed_on, created_at, dirty, _v, seed) VALUES ('$id', 'card', 'SBI', $amount, '$due', 'card', '$made', '${made}T10:00:00.000Z', 0, 1, 0)")
        }
        val db = Db.open(context); val ledger = Ledger(db) { Instant.parse("2026-10-26T10:00:00Z") }
        val bill = ledger.cards().cards.single().bills.first()
        assertEquals("a bill from before that is off", 500_00L to false, bill.gap!!.let { it.paise to it.ok })
        ledger.leaveGaps(listOf(bill))
        assertEquals(0, ledger.cards().totals.gaps)
        db.close()
    }

    @Test fun fromTheThirdVersion() = runBlocking {
        make(3) {
            execSQL("INSERT INTO pending_sms (id, body, body_hash, fingerprint, received_at) VALUES (7, 'Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26.', 'x', '2026-10-26|60.00|4321|chai point', 1792998000000)")
        }
        val db = Db.open(context); val ledger = Ledger(db)
        assertEquals("an SMS that waited still waits", "CHAI POINT", ledger.review(7)!!.draft.sms.merchant)
        val review = ledger.addReceipt(Receipt(130_00, "debit", "Mr. Sharma", LocalDate.of(2026, 10, 26), "612345678901", null, "Green tea", null))
        assertEquals(listOf("Mr. Sharma", "Green tea"), ledger.review(review.id)!!.draft.let { listOf(it.sms.merchant, it.note) })
        db.close()
    }
}
