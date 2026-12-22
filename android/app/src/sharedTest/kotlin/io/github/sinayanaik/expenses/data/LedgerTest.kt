package io.github.sinayanaik.expenses.data

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.STARTER_CATEGORIES
import io.github.sinayanaik.expenses.core.stableId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."
private const val CHAI = "Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26."

@RunWith(AndroidJUnit4::class)
class LedgerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Db.inMemory(context)
    private val dao = db.dao()
    private var clock = Instant.parse("2026-10-26T10:00:00Z")
    private val ledger = Ledger(db) { clock }

    @After fun close() = db.close()

    private fun test(block: suspend () -> Unit) = runBlocking { block() }
    private suspend fun saved(result: SaveResult) = (result as SaveResult.Saved).row
    private suspend fun categoryId(name: String) = ledger.known().categories.first { it.name == name }.id
    private suspend fun add(sms: String) = ledger.addWaiting(sms).id

    @Test fun startsWithTheWebAppsCategoriesAndCard() = test {
        val known = ledger.known()
        assertEquals(STARTER_CATEGORIES.map { it.first }, known.categories.map { it.name })
        assertEquals(stableId("local:cat:Groceries"), known.categories.first().id)
        assertEquals(listOf(stableId("local:pm:sbi-cc-1046")), known.methods.map { it.id })
        assertTrue(dao.categories().all { it.sync.seed && it.sync.dirty })
        ledger.known()
        assertEquals("only once", STARTER_CATEGORIES.size, dao.categoryCount())
        assertEquals("true", dao.meta("hasLocalRows"))
    }

    @Test fun oneTapSavesWhatTheBannerShows() = test {
        val review = ledger.addWaiting(ZEPTO)
        val row = saved(ledger.saveAsShown(review.id, review.draft.categoryId))
        assertEquals(100200L, row.amountPaise)
        assertEquals("2026-10-26", row.occurredOn)
        assertEquals(categoryId("Groceries"), row.categoryId)
        assertEquals(stableId("local:pm:sbi-cc-1046"), row.paymentMethodId)
        assertEquals("the web makes the same id for this SMS", stableId("local:tx:2026-10-26|1002.00|1046|zepto"), row.id)
        assertEquals(listOf("sms", ZEPTO, "2026-10-26T10:00:00.000Z"), listOf(row.source, row.rawSms, row.createdAt))
        assertEquals(listOf(row), dao.transactions())
        assertNull("no longer waiting", ledger.review(review.id))
    }

    @Test fun aDoubleTapSavesOnce() = test {
        val id = add(ZEPTO)
        saved(ledger.saveAsShown(id, null))
        assertEquals(SaveResult.AlreadyDone, ledger.saveAsShown(id, null))
        ledger.skip(id)
        assertEquals(1, dao.transactions().size)
    }

    @Test fun aSecondPaymentThatLooksTheSameNeedsYourAnswer() = test {
        val first = add(ZEPTO)
        val second = ledger.addWaiting(ZEPTO)
        assertNull("the first one is not the duplicate", ledger.review(first)!!.duplicate)
        assertNull("the other is still waiting", second.duplicate!!.savedId)

        val row = saved(ledger.saveAsShown(first, null))
        assertEquals(row.id, ledger.review(second.id)!!.duplicate!!.savedId)
        assertTrue(ledger.saveAsShown(second.id, null) is SaveResult.NeedsCheck)
        assertEquals("nothing overwritten", listOf(row), dao.transactions())

        val both = saved(ledger.save(Target.Waiting(second.id), EntryForm.of(second.draft), evenIfDuplicate = true))
        assertNotEquals(row.id, both.id)
        assertTrue(both.fingerprint!!.startsWith(row.fingerprint + "#"))
        assertEquals(2, dao.transactions().size)
    }

    @Test fun savingTheSecondOfTwoWaitingSmsLeavesAWarningOnTheFirst() = test {
        val first = add(ZEPTO)
        val second = ledger.addWaiting(ZEPTO)
        val row = saved(ledger.save(Target.Waiting(second.id), EntryForm.of(second.draft), evenIfDuplicate = true))
        assertEquals(row.id, ledger.review(first)!!.duplicate?.savedId)
        assertTrue("not in one tap", ledger.saveAsShown(first, null) is SaveResult.NeedsCheck)
        assertEquals(listOf(row), dao.transactions())
    }

    @Test fun learnsTheCategoryAndTheNewCard() = test {
        val first = ledger.addWaiting(CHAI)
        assertNull(first.draft.categoryId)
        assertEquals("HDFC Credit Card ••4321", first.draft.newMethod!!.name)
        val row = saved(ledger.saveAsShown(first.id, categoryId("Food & dining")))
        assertEquals("the card on the banner is saved with it", listOf("HDFC", "4321"), dao.method(row.paymentMethodId!!)!!.let { listOf(it.bank, it.last4) })

        val next = ledger.addWaiting(CHAI.replace("60.00", "75.00"))
        assertEquals(categoryId("Food & dining"), next.draft.categoryId)
        assertEquals("learned", next.draft.categorySource)
        assertEquals("the same card, not another new one", row.paymentMethodId, next.draft.methodId)
        saved(ledger.saveAsShown(next.id, next.draft.categoryId))
        assertEquals("nothing new to learn", 1, dao.rules().single().hits)
        assertEquals(stableId("local:rule:chai point"), dao.rules().single().id)
    }

    @Test fun twoSmsFromOneNewCardMakeOneCard() = test {
        val a = add(CHAI)
        val b = add(CHAI.replace("60.00", "75.00"))
        val form = EntryForm.of(ledger.review(b)!!.draft)            // read before the card is saved
        saved(ledger.saveAsShown(a, null))
        saved(ledger.save(Target.Waiting(b), form))
        assertEquals(1, dao.methods().count { it.last4 == "4321" })
    }

    @Test fun skippingErasesTheText() = test {
        val id = add(ZEPTO)
        ledger.skip(id)
        assertTrue(ledger.home().waiting.isEmpty())
        assertTrue(dao.transactions().isEmpty())
        db.openHelper.readableDatabase.query("SELECT body, fingerprint, body_hash FROM pending_sms").use {
            it.moveToFirst()
            assertTrue(it.isNull(0) && it.isNull(1))
            assertEquals(stableId(":sms:$ZEPTO"), it.getString(2))
        }
    }

    @Test fun editsAndDeletes() = test {
        val row = saved(ledger.saveAsShown(add(ZEPTO), null))
        val form = EntryForm(amount = "900", date = LocalDate.of(2026, 10, 25), merchant = "Zepto", methodId = row.paymentMethodId,
            categoryId = categoryId("Shopping"), notes = " birthday ", tagText = "gift")
        val edited = saved(ledger.save(Target.Saved(row.id), form))
        assertEquals(listOf(row.id, 90000L, "birthday", listOf("gift")), listOf(edited.id, edited.amountPaise, edited.notes, edited.tags))
        assertEquals("what came from the SMS stays", listOf(row.rawSms, row.fingerprint, row.createdAt, row.source), listOf(edited.rawSms, edited.fingerprint, edited.createdAt, edited.source))
        assertEquals(2, edited.sync.version)
        assertEquals("the correction is learned", categoryId("Shopping"), dao.rules().single().categoryId)

        ledger.delete(row.id)
        assertTrue(ledger.home().recent.isEmpty())
        assertEquals("kept, marked as deleted, for sync", 3, dao.transaction(row.id)!!.sync.version)
        assertEquals(SaveResult.AlreadyDone, ledger.save(Target.Saved(row.id), form))
        val again = saved(ledger.saveAsShown(add(ZEPTO), null))
        assertEquals("the same SMS brings the same row back", row.id, again.id)
        assertEquals(1, dao.transactions().size)
    }

    @Test fun savesByHand() = test {
        val form = EntryForm(amount = "20", date = LocalDate.of(2026, 10, 26), methodId = ledger.methodNamed(" cash "))
        val a = saved(ledger.save(Target.Manual, form))
        val b = saved(ledger.save(Target.Manual, form))
        assertNotEquals("two teas are two entries", a.id, b.id)
        assertEquals(listOf("manual", null, null), listOf(a.source, a.fingerprint, a.rawSms))
        assertEquals("cash", dao.method(a.paymentMethodId!!)!!.type)
        assertEquals(a.paymentMethodId, ledger.methodNamed("CASH"))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.save(Target.Manual, form.withAmount("0")) } }
    }

    @Test fun aFailureHalfwayLeavesNothingBehind() = test {
        val id = add(CHAI)
        val food = categoryId("Food & dining")
        // Learning is the last step but one: make it fail after the card and the entry were written
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER broken BEFORE INSERT ON merchant_rules BEGIN SELECT RAISE(ABORT, 'broken on purpose'); END")
        assertThrows(SQLiteException::class.java) { runBlocking { ledger.saveAsShown(id, food) } }
        assertTrue("no entry", dao.transactions().isEmpty())
        assertEquals("no new card", 1, dao.methods().size)
        assertEquals("still waiting", id, ledger.home().waiting.single().id)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER broken")
        saved(ledger.saveAsShown(id, food))
    }

    @Test fun readsPastedText() = test {
        assertEquals(2, ledger.addText("$ZEPTO\n\n$CHAI").size)
        assertEquals("short text is still kept", "No amount found", ledger.addText("hello").single().draft.sms.warnings.first())
        assertTrue(ledger.addText("  \n ").isEmpty())
        assertEquals(3, ledger.home().waiting.size)
    }

    @Test fun keepsOneDefaultAndRefusesBadNumbers() = test {
        val id = ledger.saveMethod(Method(null, "ICICI Account", "bank_account", "ICICI", "900", isDefault = true))
        assertEquals(listOf(id), dao.methods().filter { it.isDefault }.map { it.id })
        assertNull(dao.method(id)!!.last4)
        assertEquals("starter rows become normal ones once changed", 0, dao.methods().count { it.sync.seed })
        assertEquals(ledger.category("groceries ", "expense"), categoryId("Groceries"))
        val pets = ledger.category(" Pets", "expense")
        assertEquals("Pets", ledger.known().category(pets)!!.name)
    }

    @Test fun addingACategoryFirstStillGivesTheStarterOnes() = test {
        ledger.category("Pets", "expense")
        assertEquals(STARTER_CATEGORIES.size + 1, ledger.known().categories.size)
    }

    @Test fun theScreenHearsAboutChanges() = test {
        assertTrue(ledger.home.first().waiting.isEmpty())
        add(ZEPTO)
        assertEquals("₹1,002.00 at ZEPTO", ledger.home.first { it.waiting.isNotEmpty() }.waiting.single().title)
    }

    @Test fun survivesClosingTheApp() = test {
        val name = "expenses.db"
        context.deleteDatabase(name)
        Db.open(context).run { Ledger(this).run { addWaiting(ZEPTO); saveAsShown(addWaiting(CHAI).id, null) }; close() }
        Db.open(context).run {
            val home = Ledger(this).home()
            assertEquals(listOf("₹1,002.00 at ZEPTO"), home.waiting.map { it.title })
            assertEquals(listOf("CHAI POINT"), home.recent.map { it.merchant })
            close()
        }
        context.deleteDatabase(name)
    }
}
