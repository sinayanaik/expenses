package io.github.sinayanaik.expenses.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.CommitmentKind.BORROWED
import io.github.sinayanaik.expenses.core.CommitmentKind.CARD_EMI
import io.github.sinayanaik.expenses.core.CommitmentKind.FIXED
import io.github.sinayanaik.expenses.core.CommitmentKind.LENT
import io.github.sinayanaik.expenses.core.CommitmentKind.LOAN
import io.github.sinayanaik.expenses.core.CommitmentState
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.LENDING
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.toRemindOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

private const val RENT_SMS = "Rs.15,000.00 debited from A/c XX4321 on 05-11-26 to RAVI KUMAR. UPI Ref 512345678901. -HDFC Bank"

/** Rent, loans, purchases on EMI and money borrowed or lent: what the screens and alerts do with them. Which month is paid is tested in the core. */
@RunWith(AndroidJUnit4::class)
class CommitmentsTest {
    private val db = Db.inMemory(ApplicationProvider.getApplicationContext<Context>())
    private val dao = db.dao()
    private var clock = Instant.parse("2026-10-26T10:00:00Z")
    private val ledger = Ledger(db) { clock }

    @After fun close() = db.close()

    private fun test(block: suspend () -> Unit) = runBlocking { block() }
    private fun day(text: String): LocalDate = LocalDate.parse(text)
    private fun on(text: String) { clock = Instant.parse("${text}T10:00:00Z") }
    private suspend fun all() = ledger.cards().commitments
    private suspend fun the(name: String): CommitmentState = all().first { it.commitment.name == name }
    private suspend fun categoryId(name: String) = ledger.known().categories.first { it.name == name }.id
    private suspend fun bank() = ledger.saveMethod(Method(null, "HDFC", "bank_account", "HDFC", "4321", balancePaise = 50_000_00))
    private suspend fun byHand(merchant: String, rupees: String, on: String, direction: String = "debit", method: String? = null) =
        (ledger.save(Target.Manual, EntryForm(amount = rupees, direction = direction, date = day(on), merchant = merchant, methodId = method), evenIfDuplicate = true) as SaveResult.Saved).row
    private fun rent(starts: String = "2026-11-05") = CommitmentForm(FIXED, " House  rent ", "15,000", day(starts))
    private fun Due.told() = listOf(due.toString(), totalPaise, state.name)
    private suspend fun months(name: String = "House rent") = the(name).dues.map { it.told() }

    @Test fun theNextRentIsAlwaysOwedAndDueTenDaysBefore() = test {
        assertNull("nothing to owe", ledger.home().owe)
        ledger.saveCommitment(rent("2026-11-20"))
        assertEquals(listOf(15_000_00L, null, day("2026-11-20")), the("House rent").let { listOf(it.counts, it.due, it.next?.due) })
        assertEquals("owed, but not to be paid now", 15_000_00L to 0, ledger.home().let { it.owe to it.due.size })
        assertEquals("and an alert may ring before that", listOf(day("2026-11-20")), ledger.cards().ahead.toRemindOf().map { it.due })
        on("2026-11-10")
        assertEquals(listOf(15_000_00L, 15_000_00L), ledger.home().let { listOf(it.owe, it.due.single().toPay) })
        on("2026-12-09")
        assertEquals("a missed month stays", listOf(15_000_00L, listOf(day("2026-11-20"))), ledger.home().let { listOf(it.owe, it.due.map { b -> b.due }) })
        on("2026-12-10")
        assertEquals("and the next one comes on top", listOf(30_000_00L, listOf(day("2026-11-20"), day("2026-12-20"))), ledger.home().let { listOf(it.owe, it.due.map { b -> b.due }) })
    }

    @Test fun paidIsAnEntryForTheOldestMonth() = test {
        val bank = bank()
        ledger.saveCommitment(rent().copy(payee = "RAVI KUMAR", methodId = bank, categoryId = categoryId("Bills")))
        on("2026-12-02")
        val paid = ledger.payOldest(the("House rent").commitment.id)!!
        assertEquals(day("2026-11-05"), paid.due)
        val row = dao.transactions().single()
        assertEquals(listOf(15_000_00L, "debit", "2026-12-02", "RAVI KUMAR", "ravi kumar", bank, categoryId("Bills"), "manual"), listOf(row.amountPaise, row.direction, row.occurredOn, row.merchant, row.merchantKey, row.paymentMethodId, row.categoryId, row.source))
        assertEquals(listOf(listOf("2026-11-05", 15_000_00L, "PAID"), listOf("2026-12-05", 15_000_00L, "OPEN")), months())
        assertEquals("it is spent, and gone from the account", listOf(15_000_00L, 35_000_00L), ledger.home().let { listOf(it.month.spentPaise, it.have) })
        ledger.undo(paid.undo)
        assertEquals(listOf("OPEN", "OPEN"), the("House rent").dues.map { it.state.name })
        assertEquals("the same from the list and from an alert", 1, ledger.payBill(the("House rent").dues.last())!!.entries.size)
        ledger.payBill(the("House rent").dues.last())
        assertEquals("then the next one, before its month has come", day("2027-01-05"), ledger.payOldest(the("House rent").commitment.id)!!.due)
        assertEquals(day("2027-02-05"), the("House rent").next!!.due)
    }

    @Test fun anEntryThatYouPutThereTeachesTheName() = test {
        ledger.saveCommitment(rent())
        on("2026-11-05")
        val review = ledger.addWaiting(RENT_SMS.replace("15,000.00", "15,500.00"))
        val saved = ledger.save(Target.Waiting(review.id), EntryForm.of(review.draft).withCommitment(the("House rent").commitment.id)) as SaveResult.Saved
        assertEquals(listOf("RAVI KUMAR", "ravi kumar"), the("House rent").commitment.let { listOf(it.payee, it.payeeKey) })
        assertEquals("a little more is still that month's, and all of the next one is owed", listOf(15_000_00L, "PAID"), the("House rent").let { listOf(it.counts, it.dues.single().state.name) })
        ledger.undo(saved.undo)
        assertEquals(listOf(null, null, "OPEN"), the("House rent").let { listOf(it.commitment.payee, it.commitment.payeeKey, it.dues.single().state.name) })

        ledger.save(Target.Waiting(review.id), EntryForm.of(review.draft).withCommitment(the("House rent").commitment.id))
        on("2026-12-20")
        val late = ledger.addWaiting(RENT_SMS.replace("05-11-26", "20-12-26").replace("512345678901", "512345678902"))
        ledger.saveAsShown(late.id, late.draft.categoryId)
        assertEquals("next month its name is enough, also two weeks late", listOf("PAID", "PAID"), the("House rent").dues.map { it.state.name })
        assertNull("what you did not say yourself is not linked", ledger.entries().rows.first().commitmentId)
    }

    @Test fun editingAnEntryKeepsWhatItIsFor() = test {
        ledger.saveCommitment(rent())
        on("2026-11-05")
        val rent = the("House rent").commitment.id
        ledger.payOldest(rent)
        val row = dao.transactions().single()
        val form = EntryForm(amount = "14000", date = day("2026-11-05"), merchant = "House rent", commitmentId = row.commitmentId)
        ledger.save(Target.Saved(row.id), form)
        assertEquals(listOf("PART", 1_000_00L), the("House rent").let { listOf(it.dues.single().state.name, it.counts) })
        ledger.save(Target.Saved(row.id), form.withCommitment(null))
        assertEquals(listOf("OPEN", null), listOf(the("House rent").dues.single().state.name, dao.transactions().single().commitmentId))
        assertNull("typed by hand teaches nothing", the("House rent").commitment.payee)
    }

    @Test fun itsSmsMayComeDaysAfterYouSaidPaid() = test {
        ledger.saveCommitment(rent().copy(payee = "RAVI KUMAR"))
        on("2026-11-05")
        ledger.payOldest(the("House rent").commitment.id)
        on("2026-11-09")
        val told = ledger.addWaiting(RENT_SMS.replace("05-11-26", "09-11-26"))
        assertEquals(listOf(null, "₹15,000.00 at RAVI KUMAR"), listOf(told.duplicate, told.lookalike?.title))
        assertNull("another sum is another payment", ledger.addWaiting(RENT_SMS.replace("05-11-26", "09-11-26").replace("15,000", "15,001").replace("512345678901", "512345678909")).lookalike)
    }

    @Test fun anotherAmountCountsFromTheNextOneNotPaid() = test {
        ledger.saveCommitment(rent("2026-10-05"))
        ledger.payOldest(the("House rent").commitment.id)
        on("2026-11-02")
        val before = the("House rent")
        val form = CommitmentForm.of(before)
        assertEquals(listOf("House rent", "15000", day("2026-11-05"), "", true, null), listOf(form.name, form.amount, form.startsOn, form.times, form.isComplete(before, false), form.problem(before, day("2026-11-02"))))
        val undo = ledger.saveCommitment(form.copy(amount = "16500", every = 1), before.commitment.id)
        assertEquals("the paid one is not asked for again", listOf(listOf("2026-11-05", 16_500_00L, "OPEN")), months())
        clock = clock.plusSeconds(60)
        ledger.payOldest(before.commitment.id)
        assertEquals(Triple(16_500_00L, day("2026-12-05"), 2), the("House rent").let { Triple(it.counts, it.next?.due, it.payments.size) })
        ledger.undo(undo)
        assertEquals("the rows are as before, with one payment more", listOf(15_000_00L, "2026-10-05"), dao.commitments().single().let { listOf(it.amountPaise, it.startsOn) })

        ledger.saveCommitment(CommitmentForm.of(the("House rent")).copy(name = "Flat"), before.commitment.id)
        assertEquals("only the name", listOf("2026-10-05", 15_000_00L), dao.commitments().single().let { listOf(it.startsOn, it.amountPaise) })
    }

    @Test fun oneMonthCanBeDifferent() = test {
        ledger.saveCommitment(rent())
        on("2026-11-02")
        val b = the("House rent").due!!
        val undo = ledger.saveMonth(b, 12_000_00, day("2026-11-10"))
        assertEquals(listOf(listOf("2026-11-10", 12_000_00L, "OPEN")), months())
        ledger.undo(undo)
        assertEquals("worked out again as if nothing had been", listOf(listOf("2026-11-05", 15_000_00L, "OPEN")), months())

        val done = ledger.markMonth(the("House rent").due!!, true)
        assertEquals(listOf("PAID", 0), listOf(the("House rent").dues.single().state.name, dao.transactions().size))
        ledger.markMonth(the("House rent").dues.single(), false)
        assertEquals("OPEN", the("House rent").dues.single().state.name)
        ledger.undo(done)

        val skipped = ledger.skipMonth(the("House rent").due!!)
        assertEquals(listOf(emptyList<Due>(), 15_000_00L, day("2026-12-05")), the("House rent").let { listOf(it.dues, it.counts, it.next?.due) })
        ledger.undo(skipped)
        assertEquals(15_000_00L, the("House rent").counts)
        assertEquals("nothing else is in the list", 1, ledger.home().due.size)
    }

    @Test fun aLoanCountsInFull() = test {
        ledger.saveCommitment(CommitmentForm(LOAN, "Car loan", "8500", day("2026-11-07"), every = 3, times = "9", timesAll = "36"))
        assertEquals(Triple(9, 76_500_00L, 1), the("Car loan").let { Triple(it.timesLeft, it.counts, it.commitment.every) })
        on("2026-11-07")
        ledger.payOldest(the("Car loan").commitment.id)
        assertEquals(8 to 68_000_00L, the("Car loan").let { it.timesLeft to it.counts })
        val id = the("Car loan").commitment.id
        val undo = ledger.settle(id, true)
        assertEquals(listOf(true, 0L), the("Car loan").let { listOf(it.finished, it.counts) })
        ledger.settle(id, false)
        assertEquals(68_000_00L, the("Car loan").counts)
        ledger.undo(undo)
        ledger.undo(ledger.removeCommitment(id).also { assertTrue(all().isEmpty()) })
        assertEquals(68_000_00L, the("Car loan").counts)
    }

    @Test fun moneyFromAFriendIsNeitherReceivedNorSpent() = test {
        val bank = bank()
        ledger.saveCommitment(CommitmentForm(BORROWED, "Rahul", "2000", madeOn = day("2026-10-20"), startsOn = day("2026-11-30"), account = bank))
        val id = the("Rahul").commitment.id
        assertEquals(listOf("credit", "2026-10-20", "Rahul", categoryId(LENDING)), dao.transactions().single().let { listOf(it.direction, it.occurredOn, it.merchant, it.categoryId) })
        ledger.payCommitment(id, 500_00, day("2026-10-25"), bank)
        ledger.payCommitment(id, 300_00, day("2026-10-26"), null, more = true)
        assertEquals(listOf(1_800_00L, 1_800_00L, 0L, 0L), ledger.home().let { listOf(the("Rahul").counts, it.owe, it.month.spentPaise, it.month.sums.income + it.month.sums.people) })
        assertTrue("nothing is learned about a friend", dao.rules().isEmpty())
        val form = CommitmentForm.of(the("Rahul"))
        assertEquals("2300", form.amount)
        assertEquals("Its entries say ₹2,300.00 already.", form.copy(amount = "2299").problem(the("Rahul"), day("2026-10-26")))
        ledger.saveCommitment(form.copy(amount = "2500"), id)
        assertEquals("what was borrowed without an entry", 200_00L, dao.commitments().single().amountPaise)
        assertEquals(2_000_00L, the("Rahul").counts)
        on("2026-11-02")
        assertEquals("the rest in one tap", 2_000_00L, dao.transaction(ledger.payOldest(id)!!.undo.entries.keys.single())!!.amountPaise)
        assertTrue(the("Rahul").finished)
        assertNull(ledger.payOldest(id))
    }

    @Test fun fromAnEntryThatIsThere() = test {
        val bank = bank()
        clock = clock.plusSeconds(60)                            // the balance was entered before
        val dinner = byHand("Meera", "3000", "2026-10-24", method = bank)
        val undo = ledger.saveCommitment(CommitmentForm(LENT, "Meera", "700", madeOn = day("2026-10-24")), entryId = dinner.id)
        assertEquals("a part of it: the entry stays as it is", listOf(700_00L, null, dinner), listOf(the("Meera").counts, ledger.home().owe, dao.transactions().single()))
        assertEquals(700_00L, ledger.cards().totals.lent)
        ledger.undo(undo)
        ledger.saveCommitment(CommitmentForm(LENT, "Meera", "3500", madeOn = day("2026-10-24")), entryId = dinner.id)
        val now = dao.transactions().single()
        assertEquals("all of it, and 500 more", listOf(3_500_00L, 500_00L, the("Meera").commitment.id, categoryId(LENDING)), listOf(the("Meera").counts, dao.commitments().single { it.deletedAt == null }.amountPaise, now.commitmentId, now.categoryId))
        ledger.payCommitment(the("Meera").commitment.id, 3_500_00, day("2026-10-26"), bank)
        assertEquals("the dinner was before the balance", listOf(true, 53_500_00L), listOf(the("Meera").finished, ledger.home().have))

        val fees = byHand("DPS School", "9000", "2026-10-10", method = bank)
        val known = ledger.known()
        val form = CommitmentForm.new(FIXED, known, day("2026-10-26"), fees.toMoney())
        assertEquals(listOf("DPS School", "9000", day("2026-11-10"), "DPS School", bank), listOf(form.name, form.amount, form.startsOn, form.payee, form.methodId))
        ledger.saveCommitment(form.copy(every = 3), entryId = fees.id)
        assertEquals("the one you have paid is not one of those to come", Triple(9_000_00L, day("2026-11-10"), 1) to "dps school", the("DPS School").let { Triple(it.counts, it.next?.due, it.payments.size) to it.commitment.payeeKey })
    }

    @Test fun aPurchaseOnEmiLeavesTheRunningBill() = test {
        val card = ledger.known().methods.single().let { ledger.saveMethod(it.copy(balancePaise = 0, billDay = 10, limitPaise = 1_00_000_00, dueDay = 28)) }
        clock = clock.plusSeconds(60)
        val phone = byHand("Croma", "24000", "2026-10-26", method = card)
        suspend fun owed() = ledger.cards().cards.single().let { listOf(it.owed, it.emi, it.left) }
        assertEquals(listOf(24_000_00L, 0L, 76_000_00L), owed())
        val form = CommitmentForm.new(CARD_EMI, ledger.known(), day("2026-10-26"), phone.toMoney())
        assertEquals(listOf("Croma", "", "24000", card, day("2026-11-10"), day("2026-10-26")), listOf(form.name, form.amount, form.price, form.methodId, form.startsOn, form.madeOn))
        ledger.saveCommitment(form.copy(amount = "2150", times = "12"), entryId = phone.id)
        assertEquals("not on the running bill, but still off the limit", listOf(0L, 25_800_00L, 76_000_00L), owed())
        assertEquals("all of it is owed", 25_800_00L, ledger.home().owe)
        on("2026-11-12")
        assertEquals(listOf(2_150_00L, 23_650_00L, 75_850_00L), owed())
        assertEquals("spent once, on the day you bought it", listOf(0L, "Croma"), listOf(ledger.home().month.spentPaise, the("Croma").payments.single().merchant))
    }

    @Test fun aPayLaterAppIsACardWithoutANumber() = test {
        val app = ledger.saveMethod(Method(null, "LazyPay", "credit_card", "HDFC", "1234", payLater = true, billDay = 1, dueDay = 5))
        assertEquals(listOf(true, null, null, listOf("LazyPay")), dao.method(app)!!.let { listOf(it.payLater, it.bank, it.last4, it.keywords) })
        assertEquals("what you pay it is its bill, not spent again", "Card bill payment", ledger.known().category(dao.rules().single().categoryId)?.name)
        ledger.changeRule(dao.rules().single().id, categoryId("Groceries"))
        ledger.saveMethod(ledger.known().method(app)!!.copy(payLater = false))
        assertNull("true or nothing", dao.method(app)!!.payLater)
        ledger.saveMethod(ledger.known().method(app)!!.copy(payLater = true, keywords = listOf("lazy")))
        assertEquals("what you said yourself stays", "Groceries" to listOf("lazy"), ledger.known().category(dao.rules().single().categoryId)?.name to dao.method(app)!!.keywords)
    }

    @Test fun mergingAndTidyingTakeThemAlong() = test {
        val bank = bank()
        val twin = ledger.saveMethod(Method(null, "HDFC again", "bank_account", "HDFC", "4321"))
        ledger.saveCategory(null, "Rent", "expense")
        ledger.saveCommitment(rent().copy(methodId = twin, categoryId = categoryId("Rent")))
        val undo = ledger.mergeMethods(twin, bank)!!
        assertEquals(bank, the("House rent").commitment.methodId)
        ledger.undo(undo)
        assertEquals(twin, the("House rent").commitment.methodId)
        val shorter = ledger.useShorterList()!!
        assertEquals("Bills", ledger.known().category(the("House rent").commitment.categoryId)?.name)
        ledger.undo(shorter)
        assertEquals("Rent", ledger.known().category(the("House rent").commitment.categoryId)?.name)
    }

    @Test fun theOldestOpenMonthIsWhatAnAlertIsAbout() = test {
        ledger.saveCommitment(rent())
        ledger.saveCommitment(CommitmentForm(LENT, "Meera", "700", madeOn = day("2026-10-20"), startsOn = day("2026-11-01")))
        on("2026-12-02")
        assertEquals("nobody is reminded to ask for money", listOf("House rent" to day("2026-11-05"), "House rent" to day("2026-12-05"), "House rent" to day("2027-01-05")), ledger.cards().ahead.toRemindOf().map { it.title to it.due })
        assertEquals(day("2026-11-05"), the("House rent").open!!.due)
        assertEquals(CommitmentKind.LENT, the("Meera").commitment.kind)
    }
}
