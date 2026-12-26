package io.github.sinayanaik.expenses.data

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.DueState
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.plainAmount
import io.github.sinayanaik.expenses.core.ReasonType
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.FIRST_OF
import io.github.sinayanaik.expenses.core.HOME_OF
import io.github.sinayanaik.expenses.core.STARTER_CATEGORIES
import io.github.sinayanaik.expenses.core.readReminder
import io.github.sinayanaik.expenses.core.draftReminder
import io.github.sinayanaik.expenses.core.Flows
import io.github.sinayanaik.expenses.core.Receipt
import io.github.sinayanaik.expenses.core.stableId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."
private const val CHAI = "Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26."
private const val AIRTEL = "Dear Customer, your Airtel postpaid bill of Rs.799.00 is due on 05-11-26. Pay now to avoid late fee."
private const val CARD_BILL = "Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.12,345.00, Minimum Amount Due: Rs.617.00. Due date: 07-11-26."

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
        assertEquals(STARTER_CATEGORIES.map { it.name }, known.categories.map { it.name })
        assertEquals(stableId("local:cat:Groceries"), known.categories.first().id)
        assertEquals(listOf(stableId("local:pm:sbi-cc-1046")), known.methods.map { it.id })
        assertTrue(dao.categories().all { it.sync.seed && it.sync.dirty })
        ledger.known()
        assertEquals("only once", STARTER_CATEGORIES.size, dao.everyCategory().size)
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

    /** Everything is worked out again each time, so not for what no screen shows. */
    @Test fun whatTheAppNotesDownForItselfRedrawsNothing() = test {
        val replica = Replica(db)
        ledger.known()                                           // the starter categories
        val drawings = AtomicInteger(); fun drawn() = drawings.get()
        val screen = CoroutineScope(Dispatchers.IO).launch { ledger.home.collect { drawings.incrementAndGet() } }
        suspend fun until(times: Int) = withTimeout(10_000) { while (drawn() < times) delay(10) }
        until(1); delay(300); val before = drawn()
        ledger.setAlarmAt(clock); ledger.setLookedOn(LocalDate.of(2026, 10, 26)); replica.synced(clock); replica.setStuck(3)
        delay(700)
        assertEquals("nothing to see", before, drawn())
        ledger.setBudget("all", 1000_00); until(before + 1)
        assertEquals(1, ledger.home.first().month.budgets.size)
        delay(300); val then = drawn()
        add(ZEPTO); until(then + 1)
        screen.cancel()
    }

    @Test fun whatTheAppNotesDownStays() = test {
        assertEquals(listOf(null, null), listOf(ledger.alarmAt(), ledger.lookedOn()))
        repeat(2) { ledger.setAlarmAt(clock); ledger.setLookedOn(LocalDate.of(2026, 10, 26)) }
        assertEquals(listOf(clock, LocalDate.of(2026, 10, 26)), listOf(ledger.alarmAt(), ledger.lookedOn()))
        ledger.setAlarmAt(clock.plusSeconds(60)); assertEquals(clock.plusSeconds(60), ledger.alarmAt())
        ledger.setAlarmAt(null); assertNull(ledger.alarmAt())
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
        assertEquals(2, ledger.addText("$ZEPTO\n\n$CHAI").payments.size)
        assertEquals("short text is still kept", "No amount found", ledger.addText("hello").payments.single().draft.sms.warnings.first())
        assertTrue(ledger.addText("  \n ").payments.isEmpty())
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
        assertEquals("₹1,002.00 at Zepto", ledger.home.first { it.waiting.isNotEmpty() }.waiting.single().title)
    }

    // ---- Undo ----

    @Test fun takesBackASave() = test {
        val id = add(CHAI)
        val before = ledger.home()
        val result = ledger.saveAsShown(id, categoryId("Food & dining")) as SaveResult.Saved
        assertEquals(1, dao.rules().size)
        ledger.undo(result.undo)
        assertTrue(dao.transactions().isEmpty())
        assertTrue("nothing is learned from a mistake", dao.rules().isEmpty())
        val waiting = ledger.home().waiting.single()
        assertEquals(before.waiting.single().draft.sms, waiting.draft.sms)
        assertNull("not a duplicate of itself", waiting.duplicate)
        assertEquals("saved again, it is the same row", result.row.id, saved(ledger.saveAsShown(id, categoryId("Shopping"))).id)
        assertEquals(categoryId("Shopping"), dao.rules().single().categoryId)
    }

    @Test fun takesBackASkipAndErasesTheTextUntilThen() = test {
        val id = add(ZEPTO)
        val undo = ledger.skip(id)
        assertNull("not on the phone while it is skipped", dao.everySms().single().body)
        ledger.undo(undo)
        assertEquals("₹1,002.00 at Zepto", ledger.home().waiting.single().title)
    }

    @Test fun takesBackADeleteAndAnotherCategory() = test {
        val row = saved(ledger.saveAsShown(add(ZEPTO), null))
        val rule = dao.rules().single()
        val changed = ledger.changeCategory(row.id, categoryId("Shopping"))!!
        assertEquals(categoryId("Shopping"), dao.transactions().single().categoryId)
        assertEquals("the correction is learned", categoryId("Shopping"), dao.rules().single().categoryId)
        ledger.undo(changed)
        assertEquals(row.categoryId, dao.transactions().single().categoryId)
        assertEquals(rule.categoryId, dao.rules().single().categoryId)

        val deleted = ledger.delete(row.id)
        assertTrue(dao.transactions().isEmpty())
        ledger.undo(deleted)
        val back = dao.transactions().single()
        assertEquals(row.copy(sync = back.sync), back)
        assertTrue("the other devices have to hear of it", back.sync.dirty && back.sync.version > row.sync.version)
        assertNull("it is gone meanwhile", ledger.changeCategory("nobody", null))
    }

    @Test fun takesBackManyAtOnce() = test {
        ledger.addFound(listOf(FoundSms(CHAI, at("08:00")), FoundSms(CHAI.replace("60.00", "75.00"), at("09:00"))))
        val shown = ledger.home().waiting
        val all = ledger.saveAll(shown.map { Ticked(it.id, categoryId("Food & dining"), false) })
        assertEquals(2, all.count)
        ledger.undo(all.undo)
        assertTrue(dao.transactions().isEmpty() && dao.rules().isEmpty())
        assertEquals(shown.map { it.title }, ledger.home().waiting.map { it.title })
        ledger.undo(ledger.skipAll(shown.map { it.id }))
        assertEquals(2, ledger.home().waiting.size)
    }

    // ---- Accounts and cashback ----

    @Test fun cashbackSaysNothingAboutTheNextPurchase() = test {
        val row = saved(ledger.saveAsShown(add("Rs.25.00 cashback credited to your SBI Credit Card ending 1046 from CHAI POINT on 26/10/26."), categoryId("Cashback")))
        assertEquals("credit", row.direction)
        assertTrue(dao.rules().isEmpty())
        assertEquals(listOf(2500L, 0L), ledger.home().month.sums.let { listOf(it.cashback, it.income) })
    }

    @Test fun aPhoneInUseGetsTheNewCategoriesOnce() = test {
        ledger.known()
        val both = listOf("Cashback", "Card bill payment")
        for (name in both) dao.dropCategory(dao.categories().first { it.name == name }.id)       // as it was before this version
        assertEquals(both, ledger.known().categories.map { it.name }.filter { it in both })
        ledger.saveCategory(categoryId("Cashback"), "Money back", "income")
        ledger.deleteCategory(categoryId("Card bill payment"))
        val names = ledger.known().categories.map { it.name }
        assertTrue("renamed, it is still the one", "Money back" in names && "Cashback" !in names)
        assertTrue("deleted, it stays away", "Card bill payment" !in names)
    }

    @Test fun whatYouHaveAndOwe() = test {
        assertEquals(listOf(null, null), ledger.home().let { listOf(it.have, it.owe) })
        saved(ledger.saveAsShown(add(ZEPTO), null))                  // before the balance is entered, so it is in it
        val card = ledger.known().methods.single()
        ledger.saveMethod(card.copy(balancePaise = 5_000_00, limitPaise = 50_000_00, billDay = 5))
        val savings = ledger.saveMethod(Method(null, "Savings", "bank_account", balancePaise = 20_000_00))
        ledger.saveMethod(Method(null, "Debit card", "debit_card", paysFrom = savings))
        clock = clock.plusSeconds(60)
        saved(ledger.save(Target.Manual, EntryForm(amount = "250", date = LocalDate.of(2026, 10, 26), methodId = ledger.methodNamed("Debit card"))))
        saved(ledger.saveAsShown(add(ZEPTO.replace("1,002.00", "100.00")), null))
        assertEquals(listOf(19_750_00L, 5_100_00L), ledger.home().let { listOf(it.have, it.owe) })

        val at = dao.method(card.id!!)!!.balanceAt
        clock = clock.plusSeconds(60)
        ledger.saveMethod(ledger.known().method(card.id)!!.copy(name = "SBI Card"))
        assertEquals("another name does not start the balance again", at, dao.method(card.id!!)!!.balanceAt)
        assertEquals(5_100_00L, ledger.home().owe)
        ledger.saveMethod(ledger.known().method(card.id)!!.copy(balancePaise = 0, balanceAt = null))
        assertEquals("corrected: that is what it is now", 0L, ledger.home().owe)
    }

    // ---- Scanning the inbox ----

    private fun at(time: String) = Instant.parse("2026-10-26T$time:00Z")
    private suspend fun titles() = ledger.home().waiting.map { it.title }
    private fun tick(r: Review) = Ticked(r.id, r.draft.categoryId, r.duplicate != null)

    @Test fun aScanAddsOnlyWhatIsNotHereYet() = test {
        ledger.addWaiting(ZEPTO, at("10:00"))                    // seen when it arrived, a moment after Android stored it
        saved(ledger.saveAsShown(add(CHAI), null))
        ledger.skip(add(CHAI.replace("60.00", "61.00")))
        val metro = "Rs.40.00 spent on your SBI Credit Card ending 1046 at DMRC on 26/10/26."
        val inbox = listOf(FoundSms(ZEPTO, at("09:59")), FoundSms(CHAI, at("08:00")), FoundSms(CHAI.replace("60.00", "61.00"), at("08:01")),
            FoundSms(metro, at("18:00")), FoundSms(metro, at("09:00")))

        assertEquals(Added(new = 2, alreadyHere = 3), ledger.addFound(inbox))
        assertEquals("two equal fares are two payments", listOf("₹40.00 at DMRC", "₹1,002.00 at Zepto", "₹40.00 at DMRC"), titles())
        val (evening, _, morning) = ledger.home().waiting
        assertNull(morning.duplicate)
        assertEquals("the later one is the possible duplicate", at("18:00"), evening.receivedAt)
        assertTrue(evening.duplicate != null)
        assertEquals("either may be one payment told twice", "₹40.00 at DMRC", morning.lookalike?.title)
        assertEquals("scanning again adds nothing", Added(0, 5), ledger.addFound(inbox))

        // One fare arrived while the app was closed, after the other was seen
        assertEquals(Added(1, 5), ledger.addFound(inbox + FoundSms(metro, at("20:00"))))
        assertEquals(at("20:00"), ledger.home().waiting.first().receivedAt)
    }

    private val bank = "Rs 349.00 debited from A/c XX4321 to VPA zomato@icici on 26-10-2026. UPI Ref No 512345678901. -HDFC Bank"
    private val upiApp = "Paid Rs.349 to ZOMATO LTD via UPI. Ref 512345678901"

    @Test fun onePaymentToldTwiceIsAddedOnce() = test {
        val inbox = listOf(FoundSms(upiApp, at("10:00")), FoundSms(bank, at("10:01")), FoundSms(bank, at("10:02")),
            FoundSms(bank.replace("8901", "8902"), at("10:05")), FoundSms("Rs.349.00 reversed and credited to your A/c XX4321 on 26-10-26. UPI Ref No 512345678901", at("12:00")))
        assertEquals("two payments and a refund", Added(new = 3, alreadyHere = 0, repeats = 2), ledger.addFound(inbox))
        val waiting = ledger.home().waiting
        assertTrue("the message that names the account is kept", waiting.all { it.draft.sms.last4 == "4321" })
        assertTrue("nothing to ask", waiting.all { it.duplicate == null && it.lookalike == null })
        assertEquals(Added(0, 3, 2), ledger.addFound(inbox))

        val row = saved(ledger.saveAsShown(waiting.last().id, null))
        ledger.save(Target.Saved(row.id), EntryForm(amount = "174.50", date = LocalDate.of(2026, 10, 30), merchant = "Dinner, my half"))
        assertEquals("a changed entry is still that payment", Added(0, 0, 1), ledger.addFound(listOf(FoundSms(upiApp, at("10:00")))))
        ledger.skipAll(waiting.map { it.id })
        assertEquals("skipped: neither message comes back", Added(0, 3, 2), ledger.addFound(inbox))
        assertEquals("on request, but not the saved one", Added(2, 1, 2), ledger.addFound(inbox, again = true))
    }

    @Test fun aRefundIsKeptNextToItsPayment() = test {
        val refund = "Rs.349.00 reversed and credited to your A/c XX4321 on 26-10-26. UPI Ref No 512345678901"
        val rows = listOf(bank, refund).map { saved(ledger.saveAsShown(ledger.addArrived(it)!!.id, null)) }
        assertEquals(listOf("debit", "credit"), rows.map { it.direction })
        assertEquals(2, dao.transactions().size)
        ledger.save(Target.Saved(rows[0].id), EntryForm(amount = "349", date = LocalDate.of(2026, 10, 26), direction = "credit"))
        assertEquals("also when you changed the direction", rows[0].id, ledger.addText(bank).payments.single().duplicate?.savedId)
    }

    @Test fun aSecondSmsAboutAPaymentIsNotAskedAgain() = test {
        val first = ledger.addArrived(bank)!!
        assertNull("while it waits", ledger.addArrived(upiApp))
        saved(ledger.saveAsShown(first.id, null))
        assertNull("once it is saved", ledger.addArrived(upiApp.replace("LTD", "Limited")))
        assertEquals(0, ledger.home().waiting.size)
        assertEquals("pasted by hand it is shown, with a warning", true, ledger.addText(upiApp).payments.single().duplicate?.sure)
        assertTrue("without a number it may be a second payment", ledger.addArrived(ZEPTO) != null && ledger.addArrived(ZEPTO) != null)
    }

    @Test fun asksWhenAnEntryMadeByHandMayBeTheSame() = test {
        ledger.save(Target.Manual, EntryForm(amount = "60", date = LocalDate.of(2026, 10, 25), merchant = "Tea with Asha"))
        val review = ledger.addArrived(CHAI)!!
        assertNull(review.duplicate)
        assertEquals("₹60.00 at Tea with Asha", review.lookalike?.title)
        assertTrue(review.lookalike?.savedId != null)
        assertTrue("you decide", ledger.saveAsShown(review.id, null) is SaveResult.Saved)
    }

    @Test fun skippedAndDeletedOnesComeBackOnRequest() = test {
        val row = saved(ledger.saveAsShown(ledger.addWaiting(ZEPTO, at("10:00")).id, null))
        ledger.skip(ledger.addWaiting(CHAI, at("11:00")).id)
        val inbox = listOf(FoundSms(ZEPTO, at("10:00")), FoundSms(CHAI, at("11:00")))
        assertEquals("the saved one stays out", Added(1, 1), ledger.addFound(inbox, again = true))
        assertEquals(listOf("₹60.00 at CHAI POINT"), titles())
        assertEquals("it waits already", Added(0, 2), ledger.addFound(inbox, again = true))

        ledger.delete(row.id)
        assertEquals("not by itself", Added(0, 2), ledger.addFound(inbox))
        assertEquals(Added(1, 1), ledger.addFound(inbox, again = true))
        val back = ledger.home().waiting.last()
        assertEquals("not a duplicate of the deleted one", null, back.duplicate)
        assertEquals(row.id, saved(ledger.saveAsShown(back.id, null)).id)
    }

    @Test fun ofTwoEqualFaresOneSavedOnlyTheSkippedOneComesBack() = test {
        val inbox = listOf(FoundSms(ZEPTO, at("10:00")), FoundSms(ZEPTO, at("18:00")))
        ledger.addFound(inbox)
        val (later, first) = ledger.home().waiting
        assertEquals(1, ledger.saveAll(listOf(tick(first))).count)
        ledger.skipAll(listOf(later.id))
        assertEquals(Added(1, 1), ledger.addFound(inbox, again = true))
        assertTrue(ledger.home().waiting.single().duplicate != null)
    }

    @Test fun savesTheTickedOnesTogether() = test {
        ledger.addFound(listOf(FoundSms(ZEPTO, at("08:00")), FoundSms(ZEPTO, at("09:00")), FoundSms(CHAI, at("10:00")), FoundSms(CHAI.replace("60.00", "75.00"), at("11:00"))))
        val food = categoryId("Food & dining")
        val shown = ledger.home().waiting.reversed()
        val ticks = listOf(tick(shown[1]), tick(shown[0]), Ticked(shown[2].id, food, false), Ticked(shown[3].id, food, false))
        assertEquals("a ticked duplicate was shown as one", 4, ledger.saveAll(ticks).count)
        assertEquals(4, dao.transactions().map { it.id }.toSet().size)
        assertEquals("one new card", 1, dao.methods().count { it.last4 == "4321" })
        assertEquals(food, dao.rules().single { it.merchantKey == "chai point" }.categoryId)
        assertTrue(ledger.home().waiting.isEmpty())
        assertEquals("a second tap does nothing", 0, ledger.saveAll(ticks).count)
    }

    @Test fun aDuplicateNobodySawStaysWaiting() = test {
        val shown = ledger.addWaiting(ZEPTO)
        saved(ledger.save(Target.Waiting(add(ZEPTO)), EntryForm.of(shown.draft), evenIfDuplicate = true))
        assertEquals(0, ledger.saveAll(listOf(tick(shown))).count)
        assertEquals(1, ledger.home().waiting.size)
        assertEquals(1, dao.transactions().size)
    }

    @Test fun savingManyFailsAsAWhole() = test {
        ledger.addFound(listOf(FoundSms(ZEPTO, at("08:00")), FoundSms(CHAI, at("10:00"))))
        val ticks = ledger.home().waiting.map { Ticked(it.id, categoryId("Shopping"), false) }
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER broken BEFORE INSERT ON merchant_rules WHEN NEW.merchant_key = 'chai point' BEGIN SELECT RAISE(ABORT, 'broken on purpose'); END")
        assertThrows(SQLiteException::class.java) { runBlocking { ledger.saveAll(ticks) } }
        assertTrue(dao.transactions().isEmpty())
        assertEquals(2, ledger.home().waiting.size)
    }

    @Test fun listsEveryEntryNewestDayFirst() = test {
        for (day in listOf(3, 28, 14)) ledger.save(Target.Manual, EntryForm(amount = "$day", date = LocalDate.of(2026, 9, day)))
        repeat(8) { ledger.save(Target.Manual, EntryForm(amount = "1", date = LocalDate.of(2026, 10, 1))) }
        assertEquals(List(8) { 100L } + listOf(2800L, 1400L, 300L), ledger.entries().rows.map { it.amountPaise })
    }

    // ---- Managing the lists, budgets ----------------------------------------------------------

    private suspend fun spend(rupees: String, category: String?, day: Int = 20, merchant: String = "") =
        saved(ledger.save(Target.Manual, EntryForm(amount = rupees, date = LocalDate.of(2026, 10, day), merchant = merchant, categoryId = category?.let { categoryId(it) })))

    @Test fun aDeletedCategoryLeavesItsEntries() = test {
        val rent = ledger.category("Rent", "expense")
        val row = spend("50", "Rent", merchant = "Mr Rao")
        ledger.setBudget(rent, 100_00)
        assertEquals(1, ledger.entriesInCategory(rent))
        ledger.deleteCategory(rent)
        assertEquals(listOf(row.id), ledger.entries().rows.map { it.id })
        val lists = ledger.lists()
        assertNull(lists.known.category(rent))
        assertEquals("its budget goes too", emptyMap<String, Long>(), lists.budgets)
        assertNull("the rule points nowhere", ledger.addWaiting(ZEPTO.replace("ZEPTO", "MR RAO")).draft.categoryId)
        assertEquals("a second Rent is a new one", "Rent", ledger.category("rent", "expense").let { id -> ledger.saveCategory(id, "Rent", "expense"); ledger.known().category(id)?.name })
    }

    @Test fun aDeletedCardLeavesItsEntries() = test {
        val row = saved(ledger.saveAsShown(add(ZEPTO), null))
        ledger.deleteMethod(row.paymentMethodId!!)
        assertEquals(1, ledger.entries().rows.size)
        assertNull(ledger.known().methodName(row.paymentMethodId))
        assertTrue("an SMS from it brings it back as new", ledger.addWaiting(ZEPTO.replace("1,002", "3")).draft.newMethod != null)
    }

    @Test fun changesAndForgetsWhatWasLearned() = test {
        spend("50", "Food & dining", merchant = "Chai Point")
        val rule = ledger.lists().rules.single()
        ledger.changeRule(rule.id, categoryId("Other"))
        suspend fun guess() = ledger.addWaiting(CHAI).let { r -> r.draft.categorySource to r.known.category(r.draft.categoryId)?.name }
        assertEquals("learned" to "Other", guess())
        ledger.deleteRule(rule.id)
        assertEquals(emptyList<RuleRow>(), ledger.lists().rules)
        assertNotEquals("learned", guess().first)
        spend("50", "Food & dining", merchant = "Chai Point")
        assertEquals("learned again, in the same row", listOf(rule.id), ledger.lists().rules.map { it.id })
    }

    @Test fun budgetsOfTheMonth() = test {
        val food = categoryId("Food & dining")
        ledger.setBudget(food, 100_00); ledger.setBudget("all", 1_000_00)
        spend("79.99", "Food & dining")
        spend("500", "Food & dining", day = 1).let { ledger.save(Target.Saved(it.id), EntryForm(amount = "500", date = LocalDate.of(2026, 9, 30), categoryId = food)) }
        spend("300", "Transfers")
        val row = spend("0.01", "Food & dining")
        val month = ledger.home().month
        assertEquals("transfers and other months do not count", 80_00L, month.spentPaise)
        assertEquals(listOf("Everything" to 8, "Food & dining" to 80), month.budgets.map { it.label to it.percent })
        assertEquals("the one that is closest to its end", "Food & dining", ledger.budgetOf(row)?.label)
        ledger.setBudget(food, null)
        assertEquals("Everything", ledger.budgetOf(row)?.label)
        assertNull("money that came in", ledger.budgetOf(row.copy(direction = "credit")))
    }

    @Test fun theBankSaysWhatYouHave() = test {
        val row = saved(ledger.saveAsShown(add("Rs.75.00 debited from HDFC Bank A/c XX4321 on 24-10-26 to VPA shop9@okaxis (UPI 612345670001). Avl bal INR 9,000.50"), categoryId("Shopping")))
        val account = row.paymentMethodId!!
        assertEquals("nobody entered anything", 9_000_50L, ledger.home().have)
        clock = clock.plusSeconds(60)
        ledger.save(Target.Manual, EntryForm(amount = "1000", date = LocalDate.of(2026, 10, 25), direction = "credit", methodId = account))
        assertEquals(10_000_50L, ledger.lists().balances[account])
        assertNull("still not entered", dao.method(account)!!.balancePaise)
        ledger.saveMethod(ledger.known().method(account)!!.copy(balancePaise = 500_00))
        assertEquals("yours is newer", 500_00L, ledger.home().have)
    }

    @Test fun moneyThatComesBackTakesTheCategoryOfItsPurchase() = test {
        saved(ledger.saveAsShown(add("Rs.8000.00 debited from HDFC Bank A/c XX4321 on 20-10-26 to VPA stays@okaxis (UPI 612345670001)"), categoryId("Travel")))
        val back = ledger.addWaiting("Rs.3000.00 refunded to HDFC Bank A/c XX4321 on 26-10-26 by VPA stays@okaxis (UPI 612345670001)")
        assertEquals("credit" to "Travel", back.draft.sms.direction to ledger.known().category(back.draft.categoryId)?.name)
        assertNull("not the same payment", back.duplicate)
    }

    // ---- Tidying up ---------------------------------------------------------------------------

    /** As a phone has it that has been in use since the first version. */
    private suspend fun oldList() {
        ledger.known()
        for (row in dao.categories()) FIRST_OF[row.name]?.let { dao.put(row.copy(name = it)) }
        for ((i, name) in (HOME_OF.keys - FIRST_OF.values.toSet()).withIndex())
            dao.put(CategoryRow(stableId("local:cat:$name"), name, sortOrder = 30 + i, sync = Sync(stableKey = ":cat:$name")))
    }
    private suspend fun shown() = ledger.known().let { k -> ledger.entries().rows.associate { it.merchant to listOf(k.category(it.categoryId)?.name, it.tags) } }

    @Test fun theShorterList() = test {
        assertFalse("a new phone has it", ledger.home().offerShortList)
        oldList()
        ledger.category("Pets", "expense")
        assertTrue(ledger.home().offerShortList)
        spend("18000", "Rent", merchant = "Mr Rao"); spend("99", "Bills & utilities", merchant = "Jio"); spend("300", "Entertainment", merchant = "Cinema")
        spend("500", "Education", merchant = "Book fair"); spend("40", "Pets", merchant = "Vet")
        ledger.setBudget(categoryId("Rent"), 20_000_00); ledger.setBudget(categoryId("Bills & utilities"), 1_000_00); ledger.setBudget(categoryId("Pets"), 100_00)
        val before = shown(); val names = ledger.known().categories.map { it.name }; val budgets = ledger.lists().budgets
        val fuel = categoryId("Fuel"); val bills = categoryId("Bills & utilities")

        val undo = ledger.useShorterList()!!
        assertEquals(listOf("Groceries", "Food & dining", "Shopping", "Transport", "Travel", "Bills", "Health", "Other", "Pets"),
            ledger.lists().categories.filter { it.kind == "expense" }.map { it.name })
        assertEquals("the same row, for your other devices", bills, categoryId("Bills"))
        assertEquals(mapOf("Mr Rao" to listOf("Bills", listOf("rent")), "Jio" to listOf("Bills", emptyList<String>()), "Cinema" to listOf("Other", listOf("entertainment")),
            "Book fair" to listOf("Other", listOf("education")), "Vet" to listOf("Pets", emptyList<String>())), shown())
        assertEquals("what was learned moves along", categoryId("Bills"), dao.rules().first { it.merchantKey == "mr rao" }.categoryId)
        assertEquals("budgets are added up", mapOf(bills to 21_000_00L, categoryId("Pets") to 100_00L), ledger.lists().budgets)
        assertFalse(ledger.home().offerShortList); assertNull(ledger.useShorterList())
        assertTrue("the other devices have to hear of it", dao.everyCategory().first { it.id == fuel }.sync.dirty)
        val petrol = saved(ledger.save(Target.Manual, EntryForm(amount = "5", date = LocalDate.of(2026, 10, 2), categoryId = fuel)))
        assertEquals("a card that was open", "Transport", ledger.known().category(petrol.categoryId)?.name)
        ledger.delete(petrol.id)

        ledger.undo(undo)
        assertEquals(before, shown())
        assertEquals(names.toSet(), ledger.known().categories.map { it.name }.toSet())
        assertEquals(budgets, ledger.lists().budgets)
        assertEquals(categoryId("Rent"), dao.rules().first { it.merchantKey == "mr rao" }.categoryId)
        ledger.keepList()
        assertFalse("you said no", ledger.home().offerShortList)
    }

    @Test fun twoAccountsThatAreOne() = test {
        val mine = ledger.saveMethod(Method(null, "Savings", "bank_account", balancePaise = 5_000_00))
        val sms = "Rs.75.00 debited from HDFC Bank A/c XX4321 on 26-10-26 to VPA ravi77@okaxis (UPI 612345670001)"
        val entry = saved(ledger.saveAsShown(add(sms), categoryId("Shopping")))
        val double = entry.paymentMethodId!!
        val upi = ledger.saveMethod(Method(null, "UPI", "upi", paysFrom = double))
        val undo = ledger.mergeMethods(double, mine)!!
        assertEquals(mine, dao.transaction(entry.id)!!.paymentMethodId)
        assertEquals(listOf(mine, mine), listOf(dao.rules().single().paymentMethodId, dao.method(upi)!!.paysFrom))
        assertEquals(listOf("Savings", "HDFC", "4321", 5_000_00L), dao.method(mine)!!.let { listOf(it.name, it.bank, it.last4, it.balancePaise) })
        assertFalse(dao.methods().any { it.id == double })
        assertEquals("its next SMS finds it", mine, ledger.addWaiting(sms.replace("75.00", "80.00").replace("0001)", "0002)")).draft.methodId)
        assertNull("there is no such account any more", ledger.mergeMethods(double, mine))
        ledger.undo(undo)
        assertEquals(double, dao.transaction(entry.id)!!.paymentMethodId)
        assertEquals(listOf(null, null, double), listOf(dao.method(mine)!!.last4, dao.method(mine)!!.bank, dao.method(upi)!!.paysFrom))
    }

    @Test fun readsSavedEntriesAgain() = test {
        val sms = "Rs.4000.00 credited to HDFC Bank A/c XX4321 on 21-10-26 from VPA meera9@okicici (UPI 612345670002)"
        val salary = categoryId("Salary")
        val row = saved(ledger.saveAsShown(add(sms), salary))
        // As version 0.1.43 saved it
        dao.put(row.copy(merchant = "VPA meera9@okicici (UPI 612345670002)", merchantKey = "vpa meera9", refNo = null))
        for (r in dao.rules()) dao.put(r.copy(merchantKey = "vpa meera9"))
        val typed = saved(ledger.saveAsShown(add(ZEPTO), categoryId("Shopping")))
        val found = ledger.improvements().single()
        assertEquals(listOf("meera9@okicici", "meera9", "612345670002", categoryId("From people")), found.better.after.let { listOf(it.merchant, it.merchantKey, it.refNo, it.categoryId) })
        val undo = ledger.improve(listOf(found.better), emptyList())
        assertEquals(listOf("meera9@okicici", categoryId("From people")), dao.transaction(row.id)!!.let { listOf(it.merchant, it.categoryId) })
        assertEquals("she is not your employer", listOf("zepto"), dao.rules().map { it.merchantKey })
        assertEquals("the same id, so a scan finds nothing new", 0, ledger.addFound(listOf(FoundSms(sms, at("08:00")))).new)
        assertEquals(typed.categoryId, dao.transaction(typed.id)!!.categoryId)
        assertTrue(ledger.improvements().isEmpty())
        ledger.undo(undo)
        assertEquals(salary, dao.transaction(row.id)!!.categoryId)
        assertEquals(2, dao.rules().size)
        ledger.save(Target.Saved(row.id), EntryForm(amount = "4000", date = LocalDate.of(2026, 10, 21), merchant = "Meera", direction = "credit", categoryId = salary))
        ledger.improve(listOf(found.better), emptyList())
        assertEquals("changed in the meantime", "Meera", dao.transaction(row.id)!!.merchant)
    }

    @Test fun keepsTheSmsOnlyIfYouWant() = test {
        ledger.setKeepSms(false)
        assertNull(saved(ledger.saveAsShown(add(ZEPTO), null)).rawSms)
        ledger.setKeepSms(true)
        assertEquals(CHAI, saved(ledger.saveAsShown(add(CHAI), null)).rawSms)
    }

    @Test fun survivesClosingTheApp() = test {
        val name = "closing.db"                                  // the app itself has the other one open
        context.deleteDatabase(name)
        Db.open(context, name).run { Ledger(this).run { addWaiting(ZEPTO); saveAsShown(addWaiting(CHAI).id, null) }; close() }
        Db.open(context, name).run {
            val home = Ledger(this).home()
            assertEquals(listOf("₹1,002.00 at Zepto"), home.waiting.map { it.title })
            assertEquals(listOf("CHAI POINT"), home.recent.map { it.merchant })
            close()
        }
        context.deleteDatabase(name)
    }

    // ---- Reminders ----

    private suspend fun due() = ledger.home().due.map { "${it.title} ${it.state} ${it.leftPaise}" }
    private suspend fun remind(sms: String, again: Boolean = false) = ledger.addReminder(readReminder(sms, LocalDate.of(2026, 10, 26))!!, clock, again)

    @Test fun aPaymentTicksOffItsBill() = test {
        assertTrue(remind(CARD_BILL))
        assertFalse("the bank says it again", remind(CARD_BILL.replace("is generated", "is ready")))
        assertEquals(listOf("SBI Credit Card OPEN 1234500"), due())
        assertEquals("not spent", Flows(), ledger.home().month.sums)
        val part = ledger.addWaiting("Payment of Rs.2,345.00 received towards your SBI Credit Card ending 1046 on 26/10/26. Ref 612345670001.")
        val undo = (ledger.saveAsShown(part.id, part.draft.categoryId) as SaveResult.Saved).undo
        assertEquals(listOf("SBI Credit Card PART 1000000"), due())
        val rest = ledger.addWaiting("Payment of Rs.10,000.00 received towards your SBI Credit Card ending 1046 on 26/10/26. Ref 612345670002.")
        ledger.saveAsShown(rest.id, rest.draft.categoryId)
        assertEquals(listOf("SBI Credit Card PAID 0"), due())
        ledger.undo(undo)
        assertEquals(listOf("SBI Credit Card PART 234500"), due())
    }

    @Test fun whatYouRemovedStaysAway() = test {
        remind(AIRTEL)
        val id = ledger.home().due.single().reminder.id
        val undo = ledger.removeReminder(id)
        assertFalse(remind(AIRTEL)); assertEquals(emptyList<String>(), due())
        ledger.undo(undo); assertEquals(listOf("Airtel OPEN 79900"), due())
        val paid = ledger.markPaid(id)
        assertFalse(remind(AIRTEL)); assertEquals(listOf("Airtel PAID 0"), due())
        ledger.undo(paid); ledger.removeReminder(id)
        val pasted = ledger.addText(AIRTEL)
        assertEquals("unless you paste it", listOf(0, 1), listOf(pasted.payments.size, pasted.reminders.size))
        assertEquals(listOf("Airtel OPEN 79900"), due())
    }

    @Test fun aReminderCanBeCorrected() = test {
        remind(AIRTEL)
        val r = ledger.home().due.single().reminder
        val undo = ledger.changeReminder(r.copy(payee = " Airtel  Black ", amountPaise = 850_00, dueOn = LocalDate.of(2026, 10, 20)))
        val now = ledger.home().due.single()
        assertEquals(listOf("Airtel Black", "airtel", 850_00L, true, r.id), listOf(now.reminder.payee, now.reminder.payeeKey, now.reminder.amountPaise, now.overdue, now.reminder.id))
        ledger.undo(undo); assertEquals(listOf("Airtel OPEN 79900"), due())
    }

    @Test fun oldSmsBringOnlyWhatStillMatters() = test {
        fun found(sms: String, on: String) = readReminder(sms, LocalDate.parse(on))!! to Instant.parse("${on}T10:00:00Z")
        val lastMonth = found(AIRTEL.replace("05-11-26", "05-10-26"), "2026-09-28")
        assertEquals(1, ledger.addOldReminders(listOf(lastMonth, found(AIRTEL, "2026-10-25"), found(AIRTEL.replace("Dear", "Hello"), "2026-10-26"))))
        assertEquals(listOf("Airtel OPEN 79900"), due())
        assertTrue("so a scan does not ask about it", ledger.seenBefore()(AIRTEL))
        val odd = "Society office: maintenance Rs.1,500"
        ledger.addByHand(draftReminder(odd, LocalDate.of(2026, 10, 26)).copy(payee = "Society", dueOn = LocalDate.of(2026, 10, 30)), odd, clock)
        assertEquals(listOf("Society OPEN 150000", "Airtel OPEN 79900"), due())
        assertTrue(ledger.seenBefore()(odd))
        assertEquals("nothing waits", 0, ledger.home().waiting.size)
    }

    // ---- Card bills ----

    private suspend fun sbi() = ledger.cards().cards.first { it.card.last4 == "1046" }
    /** A bill on the 20th, due on the 9th. It is the 26th of October. */
    private suspend fun aCard() = ledger.saveMethod(ledger.known().methods.first { it.last4 == "1046" }.copy(limitPaise = 1_00_000_00, billDay = 20, dueDay = 9))
    private val made = LocalDate.of(2026, 10, 20)
    private val dueOn = LocalDate.of(2026, 11, 9)

    @Test fun aBillYouTypeIn() = test {
        val card = aCard()
        assertEquals("worked out, without an amount", listOf(true, null, made, dueOn), sbi().bill!!.let { listOf(it.estimated, it.totalPaise, it.made, it.due) })
        assertNull("so there is nothing to pay in one tap", ledger.payBill(sbi().bill!!))
        val undo = ledger.saveBill(card, sbi().bill, 12_000_00, 600_00, made, dueOn)
        assertEquals(listOf(false, 12_000_00L, 12_000_00L, 600_00L), sbi().bill!!.let { listOf(it.estimated, it.totalPaise, it.leftPaise, it.reminder.minPaise) })
        assertEquals(12_000_00L to 88_000_00L, sbi().owed to sbi().left)
        assertEquals(12_000_00L, ledger.home().owe)
        assertEquals("also in the list of payment methods", 12_000_00L, ledger.lists().balances[card])
        ledger.undo(undo)
        assertEquals("the one that was worked out is back", listOf(1, true, null), sbi().let { listOf(it.bills.size, it.bill!!.estimated, it.owed) })

        ledger.saveBill(card, null, 12_000_00, null, made, dueOn)
        ledger.saveBill(card, null, 12_100_00, null, made, dueOn)
        assertEquals("a second time corrects the first", listOf(12_100_00L), sbi().bills.map { it.totalPaise })
        remind(CARD_BILL)
        assertEquals("its SMS is the same bill, and knows better", listOf(1, 12_345_00L, 617_00L, LocalDate.of(2026, 11, 7), made), sbi().let { c -> listOf(c.bills.size, c.bill!!.totalPaise, c.bill!!.reminder.minPaise, c.bill!!.due, c.bill!!.made) })
    }

    @Test fun aBillWithoutItsDayIsAtLeastWhatYouOwe() = test {
        remind(CARD_BILL)                                        // the bank does not say when it was made, and you did not enter the bill day
        assertEquals("not all of it is known", listOf(null, null, 12_345_00L), sbi().let { listOf(it.bill!!.made, it.owed, it.bill!!.leftPaise) })
        assertEquals("Home and Cards say the same", 12_345_00L to 12_345_00L, ledger.home().owe to ledger.cards().totals.owed)
        assertEquals("only the bill of one card", 1 to 0, ledger.cards().totals.let { it.billOnly to it.notKnown })
        aCard()
        assertEquals("with the bill day", 12_345_00L to 0, sbi().owed to ledger.cards().totals.billOnly)
    }

    @Test fun payingABillIsAnEntryLikeAnyOther() = test {
        val card = aCard()
        ledger.saveBill(card, null, 12_000_00, 600_00, made, dueOn)
        val undo = ledger.payBill(sbi().bill!!)!!
        assertEquals(listOf(false, 0L, LocalDate.of(2026, 10, 26), 0L), sbi().let { listOf(it.bill!!.isOpen, it.bill!!.leftPaise, it.bill!!.paidOn, it.owed) })
        val entry = dao.transactions().single()
        assertEquals(listOf(12_000_00L, "credit", card, "manual"), listOf(entry.amountPaise, entry.direction, entry.paymentMethodId, entry.source))
        assertEquals("not spent and no income", listOf(0L, 0L), ledger.home().month.sums.let { listOf(it.spent, it.received) })
        ledger.undo(undo)
        assertEquals(listOf(true, 12_000_00L), sbi().let { listOf(it.bill!!.isOpen, it.owed) })
        ledger.payCard(card, 5_000_00)
        assertEquals("the rest", 7_000_00L, sbi().bill!!.leftPaise)
        ledger.payBill(sbi().bill!!)
        assertEquals(listOf(false, 0L), sbi().let { listOf(it.bill!!.isOpen, it.owed) })
    }

    @Test fun aPaymentThatIsAlsoTakenOffTheBankAccount() = test {
        val card = aCard()
        val bank = ledger.saveMethod(Method(null, "Savings", "bank_account", balancePaise = 50_000_00))
        ledger.saveBill(card, null, 12_000_00, 600_00, made, dueOn)
        clock = clock.plusSeconds(60)                            // the balance was entered before
        val undo = ledger.payCard(card, 5_000_00, from = bank)
        assertEquals("one payment, not two", listOf(5_000_00L, 7_000_00L, 7_000_00L), sbi().let { listOf(it.bill!!.paidPaise, it.bill!!.leftPaise, it.owed) })
        assertEquals(45_000_00L to 7_000_00L, ledger.home().let { it.have to it.owe })
        ledger.undo(undo)
        assertEquals(50_000_00L to 12_000_00L, ledger.home().let { it.have to it.owe })
    }

    @Test fun theBankTellsLaterOfAPaymentYouSaved() = test {
        ledger.saveBill(aCard(), null, 12_000_00, 600_00, made, dueOn)
        ledger.payBill(sbi().bill!!)
        clock = Instant.parse("2026-10-29T10:00:00Z")
        val sms = "Payment of Rs.12,000.00 received towards your SBI Credit Card ending 1046 on 29/10/26. Ref 612345670001."
        val review = ledger.addWaiting(sms)
        assertEquals("asks whether it is the same", LocalDate.of(2026, 10, 26), review.lookalike?.date)
        assertNull("another amount is another payment", ledger.addWaiting(sms.replace("12,000", "11,000").replace("0001.", "0002.")).lookalike)
    }

    @Test fun aRemovedBillStaysAway() = test {
        aCard()
        val undo = ledger.removeBill(sbi().bill!!)
        assertEquals("also one that was only worked out", emptyList<Any>(), sbi().bills)
        ledger.undo(undo)
        assertEquals(1, sbi().bills.size)
        remind(CARD_BILL.replace("07-11-26", "09-11-26"))
        val again = ledger.removeBill(sbi().bill!!)
        assertEquals(emptyList<Any>(), sbi().bills)
        ledger.undo(again)
        assertEquals(12_345_00L, sbi().bill!!.totalPaise)
    }

    // ---- What a bill has and the entries do not ----

    private suspend fun bought(card: String?, paise: Long, merchant: String = "Zepto") =
        saved(ledger.save(Target.Manual, EntryForm(plainAmount(paise), date = LocalDate.of(2026, 9, 12), merchant = merchant, methodId = card, categoryId = categoryId("Groceries")))).id
    /** A bill of ₹5,000 that was paid in time, and the next one of [amount]. */
    private suspend fun twoBills(amount: Long): String {
        val card = ledger.saveMethod(ledger.known().methods.first { it.last4 == "1046" }.copy(limitPaise = 2_00_000_00))
        ledger.saveBill(card, null, 5_000_00, null, LocalDate.of(2026, 9, 5), LocalDate.of(2026, 9, 25))
        ledger.saveBill(card, null, amount, null, LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 25))
        ledger.payCard(card, 5_000_00, LocalDate.of(2026, 9, 20))
        return card
    }
    private suspend fun lastBill() = ledger.entries().cards.cards.first { it.card.last4 == "1046" }.bills.first()
    private suspend fun why() = lastBill().gap?.let { g -> listOf(g.paise, g.rest) + g.reasons.map { it.type } }

    @Test fun aBillHasWhatYouDeleted() = test {
        val card = twoBills(1_640_00)
        bought(card, 1_000_00); val tea = bought(card, 640_00)
        assertNull(why())
        val taken = ledger.delete(tea)
        assertEquals("gone again at once: you took it back", listOf(640_00L, 640_00L), why())
        ledger.undo(taken)
        clock = clock.plusSeconds(3600)
        ledger.delete(tea)
        assertEquals(listOf(640_00L, 0L, ReasonType.DELETED), why())
        dao.put(dao.transaction(tea)!!.let { it.copy(deletedAt = it.deletedAt!!.replace("Z", "+00:00")) })
        assertEquals("as the server writes it", listOf(640_00L, 0L, ReasonType.DELETED), why())
        assertEquals(tea, lastBill().gap!!.reasons.single().entry!!.id)
        val undo = ledger.bringBack(tea)
        assertNull(why())
        ledger.undo(undo)
        assertEquals("deleted again", listOf(640_00L, 0L, ReasonType.DELETED), why())
    }

    @Test fun aBillHasWhatIsOnNoAccount() = test {
        val card = twoBills(1_640_00)
        bought(card, 1_000_00); val tea = bought(null, 640_00)
        assertEquals(listOf(640_00L, 0L, ReasonType.ELSEWHERE), why())
        val undo = ledger.moveEntry(tea, card)
        assertNull(why()); assertEquals(card, ledger.entry(tea)!!.paymentMethodId)
        ledger.undo(undo)
        assertNull(ledger.entry(tea)!!.paymentMethodId)
    }

    @Test fun aBillHasWhatWaitsToBeSaved() = test {
        bought(twoBills(1_640_00), 1_000_00)
        val sms = "Rs.640.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 12/09/26."
        val id = ledger.addWaiting(sms, Instant.parse("2026-09-12T10:00:00Z")).id
        assertEquals(listOf(640_00L, 0L, ReasonType.WAITING), why())
        assertEquals("the sums are the same everywhere", 640_00L to 1, ledger.home().cards.totals.let { it.missing to it.gaps })
        saved(ledger.saveAsShown(id, null))
        assertNull(why())
        ledger.saveBill(lastBill().cardId!!, lastBill(), 2_280_00, null, LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 25))
        ledger.addWaiting(sms, Instant.parse("2026-09-12T10:00:00Z"))
        assertEquals("one that is here already explains nothing", listOf(640_00L, 640_00L), why())
    }

    @Test fun theLimitTellsOfAPurchaseWithoutAnSms() = test {
        for ((day, amount, left) in listOf(Triple("06-10-26", "1,000", 150000), Triple("11-10-26", "1,200", 146301)))
            saved(ledger.saveAsShown(add("Spent INR $amount using Axis Bank Credit Card no. XX3040 on $day at ZEPTO. Avl limit: INR $left. Not you?"), null))
        for ((made, due, total) in listOf(Triple("21-09-26", "27-10-26", "500.00"), Triple("21-10-26", "15-11-26", "5,199.00")))
            remind("Your Axis Bank Credit Card ending 3040 statement dated $made is generated. Total Amount Due: Rs.$total, Minimum Amount Due: Rs.100.00. Due date: $due.")
        suspend fun card() = ledger.entries().cards.cards.first { it.card.last4 == "3040" }
        val jump = card().bills.first().gap!!.reasons.first { it.type == ReasonType.LIMIT }
        assertEquals(listOf(2_499_00L, LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 11)), listOf(jump.paise, jump.from, jump.to))
        val card = card().card.id!!
        saved(ledger.save(Target.Missing(card, jump.paise, jump.to!!), EntryForm(plainAmount(jump.paise), "debit", jump.to!!, methodId = card)))
        assertNull(card().bills.first().gap)
    }

    @Test fun whatACardCostsYou() = test {
        bought(twoBills(1_640_00), 1_000_00)
        assertEquals(listOf(640_00L, 640_00L), why())
        val undo = ledger.saveFees(lastBill(), 640_00)
        assertNull(why())
        val fees = ledger.entries().rows.first { it.merchant == "Interest and fees" }
        assertEquals(listOf("2026-10-05", 640_00L, "debit", "Fees & interest", "expense"), listOf(fees.occurredOn, fees.amountPaise, fees.direction) + ledger.known().category(fees.categoryId)!!.let { listOf(it.name, it.kind) })
        assertEquals("the web makes the same category", stableId("local:cat:Fees & interest"), fees.categoryId)
        ledger.undo(undo)
        assertEquals(listOf(640_00L, 640_00L), why())
        ledger.saveCategory(fees.categoryId, "Bank charges", "expense")
        ledger.saveFees(lastBill(), 640_00)
        assertEquals("also with another name", 1, dao.categories().count { it.icon == "Fees & interest" })
    }

    @Test fun aPurchaseThatCameBack() = test {
        val card = twoBills(1_000_00)
        bought(card, 1_000_00); val shoes = bought(card, 640_00, "Myntra")
        assertEquals(listOf(-640_00L, 0L, ReasonType.REFUND), why())
        assertEquals(shoes, lastBill().gap!!.reasons.single().entry!!.id)
        ledger.saveRefund(lastBill(), shoes)
        assertNull(why())
        assertEquals(listOf("credit", "myntra", categoryId("Groceries")), ledger.entries().rows.first { it.direction == "credit" && it.merchant == "Myntra" }.let { listOf(it.direction, it.merchantKey, it.categoryId) })
    }

    @Test fun whatYouLeftComesBackWhenItChanges() = test {
        bought(twoBills(1_640_00), 1_000_00)
        suspend fun off() = ledger.cards().totals.let { it.missing to it.gaps }
        val undo = ledger.leaveGaps(listOf(lastBill()))
        assertEquals(0L to 0, off()); assertTrue(lastBill().gap!!.ok)
        ledger.undo(undo)
        assertEquals(640_00L to 1, off())
        ledger.leaveGaps(listOf(lastBill()))
        ledger.saveBill(lastBill().cardId!!, lastBill(), 1_700_00, null, LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 25))
        assertEquals("another sum is told of again", 700_00L to 1, off())
        ledger.leaveGaps(listOf(lastBill())); ledger.leaveGaps(listOf(lastBill()), false)
        assertEquals(700_00L to 1, off())
    }

    @Test fun theBillOfACardThatIsNotInTheAppIsOnlyMarked() = test {
        remind(CARD_BILL.replace("SBI", "Axis Bank").replace("1046", "9999"))
        val bill = ledger.cards().due.single()
        assertNull(bill.cardId)
        val undo = ledger.payBill(bill)!!
        assertEquals(listOf(DueState.PAID, 0), listOf(ledger.cards().due.single().state, dao.transactions().size))
        ledger.undo(undo)
        assertEquals(DueState.OPEN, ledger.cards().due.single().state)
    }

    @Test fun twoCardsThatAreOne() = test {
        val card = aCard()
        val double = ledger.saveMethod(Method(null, "SBI again", "credit_card", "SBI", null))
        val third = ledger.saveMethod(Method(null, "Third", "credit_card", "SBI", "7788", limitFrom = double))
        ledger.saveBill(double, null, 12_000_00, 600_00, made, dueOn)
        val off = AlertPlan(on = false)
        ledger.setAlertPlan(double, off)
        val undo = ledger.mergeMethods(double, card)!!
        assertEquals("its bill goes along", listOf(12_000_00L), sbi().bills.map { it.totalPaise })
        assertEquals("so do the limit it shared and its reminders", listOf(card, off), listOf(dao.method(third)!!.limitFrom, ledger.alertPlans().own[card]))
        ledger.undo(undo)
        assertEquals(listOf(double, null, off), listOf(dao.method(third)!!.limitFrom, ledger.alertPlans().own[card], ledger.alertPlans().own[double]))
        assertEquals(12_000_00L, ledger.cards().cards.first { it.card.id == double }.bill!!.totalPaise)
    }

    // ---- Receipts shared as images ---------------------------------------------------

    private val receipt = Receipt(130_00, "debit", "Mr. Sharma", LocalDate.parse("2026-10-25"), "612345678901", "46", "Green tea", null)
    private val itsSms = "Rs.130.00 spent on your SBI Credit Card ending 1046 at SHARMA TEA on 25-10-26 via UPI (Ref No. 612345678901)."

    @Test fun aReceiptWaitsLikeAnSms() = test {
        val review = ledger.addReceipt(receipt)
        val row = saved(ledger.save(Target.Waiting(review.id), EntryForm.of(review.draft)))
        assertEquals(listOf(130_00L, "debit", "2026-10-25", "Mr. Sharma", "Green tea", "612345678901", stableId("local:pm:sbi-cc-1046")),
            listOf(row.amountPaise, row.direction, row.occurredOn, row.merchant, row.notes, row.refNo, row.paymentMethodId))
        assertEquals("the server only knows sms, manual and import", "sms", row.source)
        assertEquals("Rs.130.00 paid to Mr. Sharma on 25-10-2026 from SBI Credit Card ending 1046. UPI Ref 612345678901.", row.rawSms)
        assertTrue("nothing to improve in it, above all not the name", ledger.improvements().isEmpty())
    }

    @Test fun aReceiptAndItsSmsAreOnePayment() = test {
        val first = ledger.addReceipt(receipt)
        assertNull("the SMS comes while the receipt waits", ledger.addArrived(itsSms))
        ledger.saveAsShown(first.id, null)
        assertNull("the SMS comes later", ledger.addArrived(itsSms))
        assertEquals("a scan of old SMS", Added(new = 0, alreadyHere = 0, repeats = 1), ledger.addFound(listOf(FoundSms("$itsSms Not you? Call 18001234567", clock))))
        assertEquals(1, dao.transactions().size)
    }

    @Test fun anSmsAndItsReceiptAreOnePayment() = test {
        ledger.saveAsShown(add(itsSms), null)
        val review = ledger.addReceipt(receipt)
        assertEquals(true, review.duplicate?.sure)
        assertTrue(ledger.save(Target.Waiting(review.id), EntryForm.of(review.draft)) is SaveResult.NeedsCheck)
    }

    @Test fun theSameReceiptTwice() = test {
        val first = ledger.addReceipt(receipt)
        assertEquals("while it waits, its card opens again", first.id, ledger.addReceipt(receipt).id)
        assertEquals(1, ledger.home().waiting.size)
        ledger.saveAsShown(first.id, null)
        assertEquals("Mr. Sharma", ledger.addReceipt(receipt).duplicate?.title?.substringAfter("at "))
        val unnumbered = receipt.copy(ref = null)
        assertNotEquals("without a number these can be two payments", ledger.addReceipt(unnumbered).id, ledger.addReceipt(unnumbered).id)
    }

    @Test fun skippingAReceiptErasesAllOfIt() = test {
        val review = ledger.addReceipt(receipt.copy(doubt = "The amount could also be ₹30.00."))
        assertEquals("The amount could also be ₹30.00.", ledger.review(review.id)!!.draft.doubt)
        val undo = ledger.skip(review.id)
        val left = dao.everySms().single()
        assertEquals(listOf(null, null, null, null, null), listOf(left.body, left.fingerprint, left.payee, left.note, left.doubt))
        ledger.undo(undo)
        assertEquals(listOf("Mr. Sharma", "Green tea"), ledger.review(review.id)!!.draft.let { listOf(it.sms.merchant, it.note) })
    }
}
