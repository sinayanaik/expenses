package io.github.sinayanaik.expenses

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.Connection
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.readReminder
import io.github.sinayanaik.expenses.core.STARTER_CATEGORIES
import io.github.sinayanaik.expenses.core.stableId
import io.github.sinayanaik.expenses.data.Backup
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.FoundSms
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.Replica
import io.github.sinayanaik.expenses.data.SaveResult
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.sync.Account
import io.github.sinayanaik.expenses.sync.ServerError
import io.github.sinayanaik.expenses.sync.SyncStatus
import io.github.sinayanaik.expenses.sync.Syncer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."
private const val CHAI = "Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26."

private const val AIRTEL = "Dear Customer, your Airtel postpaid bill of Rs.799.00 is due on 05-11-26. Pay now to avoid late fee."
private const val NETFLIX = "Rs.649.00 will be debited from HDFC Bank A/c XX4321 on 28-10-26 for NETFLIX autopay."

/** Phones and one pretend server between them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SyncTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val server = FakeSupabase()
    private var clock = Instant.parse("2026-10-26T10:00:00Z")
    private val phones = mutableListOf<Phone>()

    private inner class Phone(name: String, val to: FakeSupabase = server) {
        val db = Db.inMemory(context)
        val dao = db.dao()
        val ledger = Ledger(db) { clock }
        val replica = Replica(db)
        val account = Account(context, name)
        val syncer = Syncer(account, replica, to) { clock }
        init { phones += this }

        suspend fun signIn(): SyncStatus { syncer.connect(Connection(PROJECT, PUBLIC_KEY)); syncer.signIn(to.email, to.code); return syncer.sync() }
        suspend fun sync() = assertEquals(SyncStatus.Done, syncer.sync())
        suspend fun sms(text: String, category: String? = null) = (ledger.saveAsShown(ledger.addWaiting(text).id, category?.let { id(it) }) as SaveResult.Saved).row
        suspend fun byHand(merchant: String, rupees: String = "50", category: String? = null) =
            (ledger.save(Target.Manual, EntryForm(amount = rupees, date = LocalDate.of(2026, 10, 26), merchant = merchant, categoryId = category?.let { id(it) })) as SaveResult.Saved).row
        suspend fun id(category: String) = ledger.known().categories.first { it.name == category }.id
        suspend fun entries(): List<TransactionRow> = ledger.entries().rows
        suspend fun shown() = ledger.known().let { k -> entries().map { listOf(it.merchant, k.category(it.categoryId)?.name, k.methodName(it.paymentMethodId)) } }
    }

    @After fun close() = phones.forEach { it.db.close() }
    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    @Test fun sendsEverythingTheFirstTime() = test {
        val phone = Phone("a")
        phone.sms(ZEPTO)
        phone.byHand("Tea, \"hot\"", "20.5")
        assertEquals(SyncStatus.Done, phone.signIn())

        assertEquals(STARTER_CATEGORIES.map { it.name }.toSet(), server.live("categories").map { it.getString("name") }.toSet())
        assertEquals("the id the web app makes for this account", stableId(server.userId + ":cat:Groceries"), phone.id("Groceries"))
        val zepto = server.live("transactions").first { it.getString("merchant") == "Zepto" }
        assertEquals("the same id as on every device", stableId("${server.userId}:tx:2026-10-26|1002.00|1046|zepto"), zepto.getString("id"))
        assertEquals(listOf(1002.0, 20.5), server.live("transactions").map { it.getDouble("amount") }.sortedDescending())
        assertEquals(phone.id("Groceries"), zepto.getString("category_id"))
        assertEquals(listOf(listOf("Zepto", "Groceries", "SBI Credit Card"), listOf("Tea, \"hot\"", null, null)).toSet(), phone.shown().toSet())
        assertEquals("nothing is left to send", 0, phone.replica.toSend.first())
        server.calls.clear()
        phone.sync()
        assertTrue("nothing to say, so it only asks", server.calls.all { it.startsWith("GET") })
    }

    @Test fun twoPhonesShowTheSame() = test {
        val a = Phone("a"); val b = Phone("b")
        a.signIn(); b.signIn()
        val row = a.sms(CHAI, "Food & dining")
        a.sync(); b.sync()
        assertEquals(listOf(listOf("CHAI POINT", "Food & dining", "HDFC Credit Card ••4321")), b.shown())
        assertEquals("learned there too", "Food & dining", b.ledger.addWaiting(CHAI.replace("60", "75")).let { it.known.category(it.draft.categoryId)?.name })

        b.ledger.save(Target.Saved(row.id), EntryForm(amount = "61", date = LocalDate.of(2026, 10, 25), merchant = "Chai", notes = "with Ravi", tags = listOf("tea")))
        b.sync(); a.sync()
        assertEquals(listOf(6100L, "2026-10-25", "with Ravi", listOf("tea")), a.entries().single().let { listOf(it.amountPaise, it.occurredOn, it.notes, it.tags) })
        a.ledger.delete(row.id)
        a.sync(); b.sync()
        assertTrue(b.entries().isEmpty())
    }

    @Test fun thePhoneAndTheWebAppWereUsedApart() = test {
        // On the web: the same SMS with a note, its own idea of two starter categories, the same card and a category under other ids
        val mine = { key: String -> stableId(server.userId + key) }
        server.put("payment_methods", "id" to "web-hdfc", "name" to "HDFC Regalia", "type" to "credit_card", "bank" to "HDFC", "last4" to "4321", "keywords" to org.json.JSONArray(), "is_default" to true)
        server.put("categories", "id" to mine(":cat:Groceries"), "name" to "Kirana", "kind" to "expense", "sort_order" to 0)
        server.put("categories", "id" to mine(":cat:Travel"), "name" to "Travel", "kind" to "expense", "sort_order" to 4, "deleted_at" to "2026-10-01T00:00:00Z")
        server.put("categories", "id" to mine(":cat:Health"), "name" to "Health", "kind" to "expense", "sort_order" to 5, "deleted_at" to "2026-10-01T00:00:00Z")
        server.put("categories", "id" to "web-pets", "name" to "Pets", "kind" to "expense", "sort_order" to 20)
        server.put("transactions", "id" to mine(":tx:2026-10-26|1002.00|1046|zepto"), "amount" to 1002.0, "direction" to "debit", "occurred_on" to "2026-10-26", "merchant" to "ZEPTO", "merchant_key" to "zepto",
            "category_id" to mine(":cat:Groceries"), "payment_method_id" to null, "notes" to "for Diwali", "tags" to org.json.JSONArray(listOf("home")), "source" to "sms", "fingerprint" to "2026-10-26|1002.00|1046|zepto", "created_at" to "2026-10-26T09:00:00.123456+00:00")

        val phone = Phone("a")
        phone.sms(ZEPTO); phone.sms(CHAI, "Food & dining"); phone.byHand("Petrol", category = "Travel")
        val pets = phone.ledger.category("pets", "expense")
        phone.byHand("Vet", category = "pets")
        phone.ledger.setBudget(pets, 500_00); phone.ledger.setBudget(phone.id("Groceries"), 100_00)
        val banner = phone.ledger.addWaiting(CHAI.replace("60", "99"))
        val shownThere = phone.id("Other")
        assertEquals(SyncStatus.Done, phone.signIn())

        assertEquals(setOf(listOf("ZEPTO", "Kirana", null), listOf("CHAI POINT", "Food & dining", "HDFC Regalia"), listOf("Petrol", "Travel", null), listOf("Vet", "Pets", null)), phone.shown().toSet())
        assertEquals("the note made on the web is still there", listOf("for Diwali", listOf("home")), phone.entries().first { it.merchant == "ZEPTO" }.let { listOf(it.notes, it.tags) })
        val categories = phone.ledger.known().categories.map { it.name }
        assertEquals("one of each", categories.distinctBy { it.lowercase() }, categories)
        assertFalse("deleted on the web and not used here", "Health" in categories)
        assertTrue("deleted on the web, but an entry here has it", server.live("categories").any { it.getString("name") == "Travel" })
        assertEquals("one default card", listOf("HDFC Regalia"), phone.ledger.known().methods.filter { it.isDefault }.map { it.name })
        assertEquals("budgets follow", listOf("Kirana" to 1002_00L, "Pets" to 50_00L), phone.ledger.home().month.budgets.map { it.label to it.spentPaise })
        assertEquals("4 here, 4 there", 4, server.live("transactions").size)

        // A banner from before knows the category by its old id
        val row = (phone.ledger.saveAsShown(banner.id, shownThere) as SaveResult.Saved).row
        assertEquals(phone.id("Other"), row.categoryId)
        phone.sync()
    }

    @Test fun anEntryDeletedOnTheWebButSavedHereStays() = test {
        val fingerprint = "2026-10-26|1002.00|1046|zepto"
        server.put("transactions", "id" to "made-by-an-import", "amount" to 1002.0, "direction" to "debit", "occurred_on" to "2026-10-26", "fingerprint" to fingerprint, "deleted_at" to "2026-10-26T09:00:00Z")
        val phone = Phone("a")
        phone.sms(ZEPTO)
        assertEquals(SyncStatus.Done, phone.signIn())
        val row = server.live("transactions").single()
        assertTrue("the server allows each fingerprint once", row.getString("fingerprint").startsWith("$fingerprint#"))
    }

    @Test fun anEditDuringTheSyncIsSentToo() = test {
        val phone = Phone("a")
        phone.signIn()
        val row = phone.byHand("Tea")
        server.during = { if (it == "POST /rest/v1/transactions") { server.during = {}; phone.ledger.save(Target.Saved(row.id), EntryForm(amount = "70", date = LocalDate.of(2026, 10, 26))) } }
        phone.sync()
        assertEquals(70.0, server.live("transactions").single().getDouble("amount"), 0.0)
        assertEquals(7000L, phone.entries().single().amountPaise)
    }

    @Test fun yourEditWinsUntilItIsSent() = test {
        val phone = Phone("a")
        phone.signIn()
        val row = phone.byHand("Tea")
        phone.sync()
        server.put("transactions", "id" to row.id, "amount" to 1.0)
        phone.ledger.save(Target.Saved(row.id), EntryForm(amount = "2", date = LocalDate.of(2026, 10, 26)))
        phone.sync()
        assertEquals(2.0, server.live("transactions").single().getDouble("amount"), 0.0)
    }

    @Test fun offlineIsNotAnError() = test {
        val phone = Phone("a")
        phone.signIn()
        phone.byHand("Tea")
        phone.sync()
        phone.byHand("Biscuits")
        server.offline = true
        assertEquals(SyncStatus.Offline, phone.syncer.sync())
        assertEquals(1, phone.replica.toSend.first())
        server.offline = false
        phone.sync()
        assertEquals(0, phone.replica.toSend.first())
    }

    @Test fun oneBadRowDoesNotHoldUpTheOthers() = test {
        val phone = Phone("a")
        phone.signIn()
        val bad = phone.byHand("Bad")
        phone.dao.put(bad.copy(categoryId = "nobody knows"))
        phone.byHand("Good")
        val status = phone.syncer.sync() as SyncStatus.Failed
        assertTrue(status.why, status.why.startsWith("1 could not be sent. The first: transactions: insert on transactions violates foreign key"))
        assertEquals(listOf("Good"), server.live("transactions").map { it.getString("merchant") })
    }

    /** Otherwise every SMS that wakes the app would start another sync that ends the same way. */
    @Test fun whatTheServerDoesNotTakeIsKnown() = test {
        val phone = Phone("a", FakeSupabase().also { it.sql = 2 })
        suspend fun more() = phone.replica.editsToSend.first() - phone.replica.stuck()
        phone.byHand("Tea")
        assertTrue("not tried yet", more() > 0)
        phone.signIn()
        assertEquals(listOf(0L, 0L), listOf(more(), phone.replica.stuck()))

        phone.ledger.saveCommitment(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", LocalDate.of(2026, 11, 1), madeOn = LocalDate.of(2026, 10, 1)))
        assertTrue(more() > 0)
        assertTrue(phone.syncer.sync() is SyncStatus.Failed)
        assertTrue("it waits", phone.replica.toSend.first() > 0); assertEquals("but there is no use in trying again", 0L, more())
        phone.byHand("Bun"); assertTrue("something else can go", more() > 0)
        assertTrue(phone.syncer.sync() is SyncStatus.Failed); assertEquals(0L, more())
        val waiting = phone.replica.toSend.first()
        phone.ledger.settle(phone.ledger.cards().commitments.single().commitment.id, true)
        assertEquals("no more rows than before", waiting, phone.replica.toSend.first()); assertTrue("but another edit may go through", more() > 0)
        phone.to.sql = NEWEST
        phone.sync(); assertEquals(listOf(0L, 0L), listOf(more(), phone.replica.stuck()))
    }

    @Test fun manyRowsComeInPages() = test {
        val small = FakeSupabase(pageSize = 7)
        val a = Phone("a", small); val b = Phone("b", small)
        a.signIn()
        repeat(250) { a.byHand("Shop $it") }
        a.sync()
        b.signIn()
        assertEquals(250, b.entries().size)
        assertEquals("in groups, not one by one", 2, small.calls.count { it == "POST /rest/v1/transactions" })
    }

    @Test fun renewsTheSignIn() = test {
        val phone = Phone("a")
        phone.signIn()
        clock = clock.plusSeconds(3590)                          // about to run out
        phone.byHand("Tea")
        phone.sync()
        assertEquals("refresh2", phone.account.session?.refreshToken)
        server.expireAccess()                                    // earlier than it said
        phone.sync()
        assertEquals("refresh3", phone.account.session?.refreshToken)
    }

    @Test fun whenTheServerEndsTheSignInNothingIsLost() = test {
        val phone = Phone("a")
        phone.signIn()
        phone.byHand("Tea")
        server.endSessions()
        assertEquals("You were signed out. Sign in again to go on syncing", (phone.syncer.sync() as SyncStatus.Failed).why)
        assertNull(phone.syncer.state.value.email)
        assertEquals(1, phone.entries().size)

        server.userId = "00000000-0000-4000-8000-000000000002"
        val why = runCatching { phone.syncer.signIn("other@example.com", server.code) }.exceptionOrNull()
        assertTrue("$why", why?.message.orEmpty().startsWith("This phone has the entries of another account"))
        assertFalse(phone.syncer.signedIn)

        server.userId = "00000000-0000-4000-8000-000000000001"
        phone.syncer.signIn(server.email, server.code)
        phone.sync()
        assertEquals(1, server.live("transactions").size)
    }

    @Test fun signingOutClearsThePhoneAndSigningInBringsItBack() = test {
        val phone = Phone("a")
        phone.ledger.setKeepSms(true)
        phone.sms(ZEPTO)
        phone.signIn()
        phone.syncer.signOut(disconnect = false)
        assertTrue(phone.entries().isEmpty())
        assertNull(phone.replica.user())
        assertEquals("the address stays", PROJECT, phone.account.connection?.url)
        phone.signIn()
        assertEquals(listOf(listOf("Zepto", "Groceries", "SBI Credit Card")), phone.shown())
        assertEquals("an old SMS that is saved already is not asked about again", 0, phone.ledger.addFound(listOf(FoundSms(ZEPTO, clock))).new)
        phone.syncer.signOut(disconnect = true)
        assertNull(phone.account.connection)
    }

    @Test fun aFirstSyncCutOffHalfwayGoesOn() = test {
        val phone = Phone("a")
        phone.sms(ZEPTO)
        server.during = { if (it == "POST /rest/v1/transactions") server.offline = true }
        assertEquals(SyncStatus.Offline, phone.signIn())          // that request still went through
        server.during = { if (it == "POST /rest/v1/transactions") { server.during = {}; throw java.io.IOException("gone") } }
        server.offline = false
        val other = Phone("b")
        other.byHand("Tea", category = "Bills")
        assertEquals(SyncStatus.Offline, other.signIn())
        other.sync()
        assertEquals(setOf("Zepto", "Tea"), other.entries().map { it.merchant }.toSet())
        assertEquals(2, server.live("transactions").size)
    }

    @Test fun signingOutBeforeTheFirstSyncKeepsWhatIsHere() = test {
        val phone = Phone("a")
        phone.byHand("Tea")
        phone.syncer.connect(Connection(PROJECT, PUBLIC_KEY)); phone.syncer.signIn(server.email, server.code)
        server.offline = true
        phone.syncer.sync()
        phone.syncer.signOut(disconnect = true)
        assertEquals(1, phone.entries().size)
    }

    @Test fun saysWhatIsWrong() = test {
        val phone = Phone("a")
        suspend fun why(block: suspend () -> Unit) = runCatching { block() }.exceptionOrNull().let { (it as ServerError).message }
        assertEquals("The project rejected this key", why { phone.syncer.test(Connection(PROJECT, "sb_publishable_wrong")) })
        phone.syncer.connect(Connection(PROJECT, PUBLIC_KEY))
        assertEquals("Token has expired or is invalid", why { phone.syncer.signIn(server.email, "000000") })
        assertFalse(phone.syncer.signedIn)
    }

    @Test fun aBackupFromTheAccountIsNotAddedAgainAtSignIn() = test {
        val a = Phone("a")
        a.signIn()
        a.sms(ZEPTO); a.byHand("Vet", category = "Health")
        a.ledger.saveCategory(a.id("Groceries"), "Kirana", "expense")
        a.sync()
        val b = Phone("b")
        Backup(b.db) { clock }.import(Backup(a.db) { clock }.export())
        b.signIn()
        assertEquals(a.shown().toSet(), b.shown().toSet())
        assertEquals(a.ledger.known().categories.map { it.name }.toSet(), b.ledger.known().categories.map { it.name }.toSet())
        assertEquals(a.ledger.known().categories.size, b.ledger.known().categories.size)
        assertEquals(listOf(2, 1), listOf("transactions", "payment_methods").map { server.live(it).size })
    }

    private suspend fun Phone.details() = ledger.known().let { k -> k.methods.map { listOf(it.name, it.balancePaise, it.balanceAt, it.limitPaise, it.billDay, k.methodName(it.paysFrom)) }.toSet() }
    /** A savings account, a debit card that spends its money, and the starter card with a limit. */
    private suspend fun Phone.enterAccounts() {
        val savings = ledger.saveMethod(Method(null, "Savings", "bank_account", balancePaise = 20_000_50))
        ledger.saveMethod(Method(null, "A debit card", "debit_card", paysFrom = savings))
        ledger.saveMethod(ledger.known().methods.first { it.last4 == "1046" }.copy(balancePaise = 5_000_00, limitPaise = 50_000_00, billDay = 5))
    }

    @Test fun accountsGoAlong() = test {
        val a = Phone("a"); val b = Phone("b")
        a.enterAccounts()
        a.signIn(); b.signIn()
        assertEquals(a.details(), b.details())
        assertEquals(listOf(5000.0, 50000.0, 5), server.live("payment_methods").first { it.getString("last4") == "1046" }.let { listOf(it.getDouble("balance"), it.getDouble("credit_limit"), it.getInt("bill_day")) })
        b.ledger.saveMethod(b.ledger.known().methods.first { it.name == "Savings" }.copy(balancePaise = null))
        b.sync(); a.sync()
        assertNull("removed there, removed here", a.ledger.known().methods.first { it.name == "Savings" }.balancePaise)
    }

    @Test fun aProjectWithoutTheAccountColumnsSyncsTheRest() = test {
        server.sql = 0
        val a = Phone("a"); val b = Phone("b")
        a.enterAccounts()
        a.sms(ZEPTO); a.ledger.addText(AIRTEL)
        val status = a.signIn() as SyncStatus.Failed
        assertEquals("Everything is synced except account balances, limits and bill days and reminders. For those, run supabase/update.sql once in your project: Supabase, SQL Editor", status.why)
        assertEquals("the entry is there", listOf("Zepto"), server.live("transactions").map { it.getString("merchant") })
        assertEquals("so are the accounts", 3, server.live("payment_methods").size)
        val entered = a.details()
        assertEquals("what cannot be sent yet waits", 4, a.replica.toSend.first())

        assertEquals("nothing to tell, so nothing to say", SyncStatus.Done, b.signIn())
        b.ledger.saveMethod(b.ledger.known().methods.first { it.name == "Savings" }.copy(name = "My savings"))
        b.sync()
        a.syncer.sync()
        assertEquals("nothing entered here is lost", entered, a.details())

        server.sql = NEWEST                                      // the SQL was run
        a.sync(); b.sync()
        assertEquals(entered, b.details())
        assertEquals(listOf("Airtel"), b.due())
        assertEquals(0, a.replica.toSend.first())
    }

    private suspend fun Phone.cards() = ledger.cards().cards.map { c -> listOf(c.card.name, c.card.dueDay, c.card.dueAfter, c.limit, c.shares.map { it.name }, c.bill?.totalPaise, c.bill?.made, c.bill?.due, c.owed) }
    /** Two cards with one limit, a bill you typed, and a payment on it. */
    private suspend fun Phone.enterCards() {
        val sbi = ledger.known().methods.first { it.last4 == "1046" }.let { ledger.saveMethod(it.copy(limitPaise = 1_00_000_00, billDay = 20, dueDay = 9)) }
        ledger.saveMethod(Method(null, "A second card", "credit_card", "SBI", "7788", billDay = 2, dueAfter = 18, limitFrom = sbi))
        ledger.saveBill(sbi, null, 12_000_00, 600_00, LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 9))
        ledger.payCard(sbi, 2_000_00)
    }

    @Test fun cardsAndTheirBillsGoAlong() = test {
        val a = Phone("a"); val b = Phone("b")
        a.enterCards()
        val entered = a.cards()
        assertEquals(listOf("SBI Credit Card", 9, null, 1_00_000_00L, listOf("A second card"), 12_000_00L, LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 9), 10_000_00L), entered.single { it[0] == "SBI Credit Card" })
        a.signIn(); b.signIn()
        assertEquals("the ids changed with the account, and everything still belongs together", entered, a.cards())
        assertEquals(entered, b.cards())
        assertEquals(listOf("2026-10-20", 12000.0), server.live("reminders").single().let { listOf(it.getString("billed_on"), it.getDouble("amount")) })
        suspend fun Phone.sbi() = ledger.cards().cards.first { it.card.last4 == "1046" }
        b.ledger.saveBill(b.sbi().card.id!!, b.sbi().bill, 12_500_00, null, LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 10))
        b.sync(); a.sync()
        assertEquals(12_500_00L to LocalDate.of(2026, 11, 10), a.sbi().bill!!.let { it.totalPaise to it.due })
    }

    /** Whoever does not run the SQL again must not lose what synced until now. */
    @Test fun aProjectWithTheSqlOfTheLastVersionSyncsWhatItKnows() = test {
        server.sql = 1
        val a = Phone("a"); val b = Phone("b")
        a.enterAccounts(); a.ledger.addText(AIRTEL); a.enterCards()
        val status = a.signIn() as SyncStatus.Failed
        assertEquals("Everything is synced except due dates and shared limits of cards and the card and date of a bill. For those, run supabase/update.sql once in your project: Supabase, SQL Editor", status.why)
        assertEquals("balances, limits and bill days are there", listOf(20, 1_00_000.0), server.live("payment_methods").first { it.getString("last4") == "1046" }.let { listOf(it.getInt("bill_day"), it.getDouble("credit_limit")) })
        assertEquals("so is the bill", setOf(799.0, 12000.0), server.live("reminders").map { it.getDouble("amount") }.toSet())
        val entered = a.cards()
        assertEquals("the two cards and the typed bill wait", 3, a.replica.toSend.first())
        b.signIn(); a.syncer.sync()
        assertEquals("nothing entered here is lost", entered, a.cards())
        assertEquals("the limit is known on the other phone", 1_00_000_00L, b.ledger.cards().cards.first { it.card.last4 == "1046" }.limit)

        server.sql = NEWEST
        a.sync(); b.sync()
        assertEquals(entered, b.cards())
        assertEquals(0, a.replica.toSend.first())
    }

    /** Rent with one month that is different, a loan, money from a friend with its entry, and a pay later app. */
    private suspend fun Phone.enterCredit() {
        val bank = ledger.saveMethod(Method(null, "HDFC", "bank_account", "HDFC", "4321"))
        ledger.saveCommitment(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", LocalDate.of(2026, 10, 5), payee = "Ravi Kumar", methodId = bank, categoryId = id("Bills")))
        ledger.saveCommitment(CommitmentForm(CommitmentKind.LOAN, "Car loan", "8500.50", LocalDate.of(2026, 11, 7), times = "9", timesAll = "36"))
        ledger.saveCommitment(CommitmentForm(CommitmentKind.BORROWED, "Rahul", "2000", madeOn = LocalDate.of(2026, 10, 20), account = bank))
        ledger.saveMonth(ledger.cards().commitments.first { it.commitment.name == "House rent" }.due!!, 14_000_00, LocalDate.of(2026, 10, 6))
        ledger.saveMethod(Method(null, "LazyPay", "credit_card", payLater = true, billDay = 1))
    }
    private suspend fun Phone.credit() = ledger.cards().commitments.map { s -> listOf(s.commitment.name, s.counts, s.timesLeft, s.open?.due, s.open?.totalPaise, s.payments.map { it.amountPaise }, ledger.known().let { k -> k.methodName(s.commitment.methodId) to k.category(s.commitment.categoryId)?.name }) } +
        listOf(ledger.known().methods.filter { it.payLater }.map { it.name }, entries().map { ledger.known().commitment(it.commitmentId)?.name to ledger.known().category(it.categoryId)?.name })

    private val credit = listOf(listOf("Car loan", 76_504_50L, 9, LocalDate.of(2026, 11, 7), 8_500_50L, emptyList<Long>(), null to null),
        listOf("House rent", 29_000_00L, null, LocalDate.of(2026, 10, 6), 14_000_00L, emptyList<Long>(), "HDFC" to "Bills"),
        listOf("Rahul", 2_000_00L, null, null, null, listOf(2_000_00L), null to null), listOf("LazyPay"), listOf("Rahul" to "Borrowed & lent"))

    @Test fun rentLoansAndFriendsGoAlong() = test {
        val a = Phone("a"); val b = Phone("b")
        a.enterCredit()
        assertEquals(credit, a.credit())
        a.signIn(); b.signIn()
        assertEquals("the ids changed with the account, and everything still belongs together", credit, a.credit())
        assertEquals(credit, b.credit())
        assertEquals(listOf(15000.0, 1, "2026-10-05", 5, "Ravi Kumar", "ravi kumar"), server.live("commitments").first { it.getString("kind") == "fixed" }.let { listOf(it.getDouble("amount"), it.getInt("every"), it.getString("starts_on"), it.getInt("due_day"), it.getString("payee"), it.getString("payee_key")) })
        assertEquals("true or nothing, never false", setOf(true, JSONObject.NULL), server.live("payment_methods").map { it.get("pay_later") }.toSet())

        val rent = b.ledger.cards().commitments.first { it.commitment.name == "House rent" }.commitment.id
        b.ledger.payOldest(rent)
        b.sync(); a.sync()
        assertEquals("paid there, paid here, and the next one is left", listOf(15_000_00L, listOf(14_000_00L)), a.ledger.cards().commitments.first { it.commitment.id == rent }.let { s -> listOf(s.counts, s.payments.map { it.amountPaise }) })
        a.ledger.removeCommitment(rent)
        a.sync(); b.sync()
        assertEquals(listOf("Car loan", "Rahul"), b.ledger.cards().commitments.map { it.commitment.name })
        assertEquals("its entry stays", setOf("Ravi Kumar", "Rahul"), b.entries().map { it.merchant }.toSet())
    }

    @Test fun aProjectWithoutCommitmentsSyncsTheRest() = test {
        server.sql = 2
        val a = Phone("a"); val b = Phone("b")
        a.enterCredit(); a.enterCards(); a.sms(ZEPTO)
        val status = a.signIn() as SyncStatus.Failed
        assertEquals("Everything is synced except which accounts are pay later, rent, loans and other commitments, what an entry is a part of and single months of rent and loans. For those, run supabase/update.sql once in your project: Supabase, SQL Editor", status.why)
        assertEquals("the entries are there, without what they are a part of", setOf("Zepto", "Rahul"), server.live("transactions").mapNotNull { if (it.isNull("merchant")) null else it.getString("merchant") }.toSet())
        assertEquals("so are the pay later app, as a card, and the bill", 1 to 12000.0, server.live("payment_methods").count { it.getString("name") == "LazyPay" } to server.live("reminders").first { it.getString("kind") == "card" }.getDouble("amount"))
        assertEquals("the app, three commitments, an entry and a month wait", 6, a.replica.toSend.first())
        assertEquals("nothing to tell, so nothing to say", SyncStatus.Done, b.signIn())
        a.syncer.sync()
        assertEquals("nothing entered here is lost", credit.take(4), a.credit().take(4))

        server.sql = NEWEST
        a.sync(); b.sync()
        assertEquals(a.credit(), b.credit())
        assertEquals(0, a.replica.toSend.first())
    }

    @Test fun aBillThatMayStayAsItIsGoesAlong() = test {
        server.sql = 3
        val a = Phone("a"); val b = Phone("b")
        a.enterCards()
        val card = a.ledger.cards().cards.first { it.card.last4 == "1046" }.card.id!!
        a.ledger.saveBill(card, null, 9_000_00, null, LocalDate.of(2026, 9, 20), LocalDate.of(2026, 10, 9))
        a.ledger.saveBill(card, null, 800_00, null, LocalDate.of(2026, 8, 20), LocalDate.of(2026, 9, 9))
        suspend fun Phone.off() = ledger.cards().cards.first { it.card.last4 == "1046" }.bills.filter { it.gap != null }.map { it.made.toString() to it.gap!!.let { g -> g.paise to g.ok } }
        val left = a.ledger.cards().cards.first { it.card.last4 == "1046" }.bills.first { it.made == LocalDate.of(2026, 9, 20) }
        a.ledger.leaveGaps(listOf(left))
        val off = listOf("2026-10-20" to (3_000_00L to false), "2026-09-20" to (8_200_00L to true))
        assertEquals(off, a.off())
        assertEquals("Everything is synced except which bills may stay as they are. For those, run supabase/update.sql once in your project: Supabase, SQL Editor", (a.signIn() as SyncStatus.Failed).why)
        assertEquals("every bill is there", 3, server.live("reminders").size)
        b.signIn()
        assertEquals("only that you left it is not", listOf(3_000_00L to false, 8_200_00L to false), b.off().map { it.second })
        a.syncer.sync(); assertEquals("nor lost", off, a.off())

        server.sql = NEWEST
        a.sync(); b.sync()
        assertEquals(off, b.off()); assertEquals(0, a.replica.toSend.first())
    }

    private suspend fun Phone.due() = ledger.entries().due.map { it.title + if (it.isOpen) "" else ", paid" }

    @Test fun remindersGoAlong() = test {
        val a = Phone("a"); val b = Phone("b")
        a.ledger.addText("$AIRTEL\n\n$NETFLIX"); b.ledger.addText(AIRTEL)
        b.ledger.markPaid(b.ledger.entries().due.single().reminder.id)
        a.signIn(); b.signIn(); a.sync()
        assertEquals("the same bill on both, paid on one", listOf("Netflix", "Airtel, paid"), a.due())
        assertEquals(a.due(), b.due())
        assertEquals(listOf("Airtel", 799.0, "2026-11-05", AIRTEL), server.live("reminders").first { it.getString("kind") == "bill" }.let { listOf(it.getString("payee"), it.getDouble("amount"), it.getString("due_on"), it.getString("raw_sms")) })
        a.ledger.undo(a.ledger.removeReminder(a.ledger.entries().due.first().reminder.id))
        a.ledger.removeReminder(a.ledger.entries().due.last().reminder.id)
        a.sync(); b.sync()
        assertEquals(listOf("Netflix"), b.due())
        b.ledger.addReminder(readReminder(AIRTEL, LocalDate.of(2026, 10, 27))!!)
        assertEquals("the bank reminds again of what you removed on the other phone", listOf("Netflix"), b.due())
    }

    @Test fun aBalanceEnteredBeforeSigningInStays() = test {
        val web = Phone("web")
        web.signIn()
        val phone = Phone("a")
        phone.enterAccounts()
        phone.signIn()
        assertEquals("the card is in the account already, without a balance", 5_000_00L, phone.ledger.known().methods.first { it.last4 == "1046" }.balancePaise)
        web.sync()
        assertEquals(phone.details(), web.details())
    }

    @Test fun aNewCardAndCategoryGoAlong() = test {
        val phone = Phone("a")
        phone.signIn()
        phone.ledger.saveMethod(Method(null, "Axis Debit", "debit_card", "Axis", "3344", listOf("axis")))
        phone.ledger.saveCategory(null, "Pets", "expense")
        phone.ledger.deleteCategory(phone.id("Bills"))
        phone.sync()
        assertEquals(listOf("3344", "[\"axis\"]"), server.live("payment_methods").first { it.getString("name") == "Axis Debit" }.let { listOf(it.getString("last4"), it.getJSONArray("keywords").toString()) })
        assertEquals(listOf(true, false), listOf("Pets", "Bills").map { name -> server.live("categories").any { it.getString("name") == name } })
    }
}
