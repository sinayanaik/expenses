package io.github.sinayanaik.expenses

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.EVERYTHING
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.stableId
import io.github.sinayanaik.expenses.data.Backup
import io.github.sinayanaik.expenses.data.Db
import io.github.sinayanaik.expenses.data.FoundSms
import io.github.sinayanaik.expenses.data.Imported
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.NotABackup
import io.github.sinayanaik.expenses.data.SaveResult
import io.github.sinayanaik.expenses.data.Target
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = Instant.parse("2026-10-26T10:00:00Z")
    private val phones = mutableListOf<Phone>()

    private inner class Phone {
        val db = Db.inMemory(context)
        val ledger = Ledger(db) { clock }
        val backup = Backup(db) { clock }
        init { phones += this }
        suspend fun id(category: String) = ledger.known().categories.first { it.name == category }.id
        suspend fun byHand(merchant: String, rupees: String, category: String? = null, method: String? = null, notes: String = "", tags: List<String> = emptyList()) =
            (ledger.save(Target.Manual, EntryForm(amount = rupees, date = LocalDate.of(2026, 10, 25), merchant = merchant, categoryId = category?.let { id(it) }, methodId = method, notes = notes, tags = tags)) as SaveResult.Saved).row
        suspend fun shown() = ledger.known().let { k -> ledger.entries().rows.map { listOf(it.merchant, it.amountPaise, k.category(it.categoryId)?.name, k.methodName(it.paymentMethodId), it.notes, it.tags) } }
    }

    @After fun close() = phones.forEach { it.db.close() }
    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    private suspend fun full() = Phone().apply {
        ledger.saveAsShown(ledger.addWaiting(ZEPTO).id, id("Groceries"))
        val axis = ledger.saveMethod(Method(null, "Axis Debit", "debit_card", "Axis", "3344", listOf("axis"), isDefault = true))
        ledger.saveCategory(null, "Pets", "expense")
        ledger.saveCategory(id("Bills"), "House", "expense")
        byHand("Vet", "500.50", "Pets", axis, "a \"check-up\",\nyearly", listOf("cat"))
        ledger.setBudget(EVERYTHING, 10_000_00); ledger.setBudget(id("Pets"), 600_00)
    }

    @Test fun aNewPhoneGetsEverythingBack() = test {
        val old = full(); val new = Phone()
        assertEquals(Imported(new = 2, changed = 0, here = 0, unreadable = 0), new.backup.import(old.backup.export()))
        assertEquals(old.shown(), new.shown())
        val known = new.ledger.known()
        assertEquals(old.ledger.known().categories.map { it.name }, known.categories.map { it.name })
        assertEquals("one default", listOf("Axis Debit"), known.methods.filter { it.isDefault }.map { it.name })
        assertEquals(old.ledger.lists().budgets, new.ledger.lists().budgets)
        assertEquals("learned too", "Pets", new.ledger.lists().rules.first { it.merchantKey == "vet" }.let { known.category(it.categoryId)?.name })
        assertEquals("the SMS is known, so a scan does not bring it up again", 0, new.ledger.addFound(listOf(FoundSms(ZEPTO, clock))).new)
        assertEquals("a second time adds nothing", Imported(0, 0, 2, 0), new.backup.import(old.backup.export()))
        assertEquals(old.shown(), new.shown())
    }

    @Test fun rentAndLoansAreInTheFile() = test {
        val old = Phone(); val new = Phone()
        val bank = old.ledger.saveMethod(Method(null, "HDFC", "bank_account", "HDFC", "4321"))
        old.ledger.saveMethod(Method(null, "LazyPay", "credit_card", payLater = true))
        old.ledger.saveCommitment(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", LocalDate.of(2026, 10, 5), methodId = bank))
        old.ledger.saveCommitment(CommitmentForm(CommitmentKind.LENT, "Meera", "700", madeOn = LocalDate.of(2026, 10, 20), account = bank))
        val rent = old.ledger.cards().commitments.first { it.commitment.name == "House rent" }
        old.ledger.skipMonth(rent.due!!)
        old.ledger.setAlertPlan(rent.commitment.id, AlertPlan(on = false))
        suspend fun Phone.credit() = ledger.cards().run { commitments.map { s -> listOf(s.commitment.name, s.counts, s.dues.size, s.payments.map { it.amountPaise }, ledger.known().methodName(s.commitment.methodId)) } to totals.lent }
        assertEquals("October is skipped, November is left", listOf(listOf("House rent", 15_000_00L, 1, emptyList<Long>(), "HDFC"), listOf("Meera", 700_00L, 1, listOf(700_00L), null)) to 700_00L, old.credit())
        new.backup.import(old.backup.export())
        assertEquals(old.credit(), new.credit())
        assertEquals(listOf(listOf("LazyPay"), old.ledger.alertPlans().own, 1), listOf(new.ledger.known().methods.filter { it.payLater }.map { it.name }, new.ledger.alertPlans().own, new.ledger.known().categories.count { it.name == "Borrowed & lent" }))
        new.backup.import(old.backup.export())
        assertEquals("a second time adds nothing", old.credit(), new.credit())
    }

    @Test fun addsToWhatIsHereAlready() = test {
        val old = full(); val file = old.backup.export()
        val here = Phone()
        here.ledger.saveAsShown(here.ledger.addWaiting(ZEPTO).id, here.id("Groceries"))
        here.byHand("Tea", "20")
        here.ledger.saveCategory(null, "pets", "expense")
        here.ledger.setBudget(EVERYTHING, 1_00)
        assertEquals("the same SMS is one entry", Imported(1, 0, 1, 0), here.backup.import(file))
        assertEquals(setOf("Zepto", "Tea", "Vet"), here.shown().map { it[0] }.toSet())
        assertEquals("one category for pets", 1, here.ledger.known().categories.count { it.name.equals("pets", ignoreCase = true) })
        assertEquals("pets", here.shown().first { it[0] == "Vet" }[2])
        assertEquals("a budget set here stays", 1_00L, here.ledger.lists().budgets[EVERYTHING])
    }

    /** As exportJson() in js/ui/settings.js writes it, on a signed-in browser. */
    @Test fun readsAFileFromTheWebApp() = test {
        val user = "00000000-0000-4000-8000-000000000001"
        fun mine(key: String) = stableId(user + key)
        val file = """{"app":"expense-pwa","version":1,"exported_at":"2026-10-26T10:00:00.000Z","tables":{
            "payment_methods":[{"id":"${mine(":pm:sbi-cc-1046")}","name":"SBI Credit Card","type":"credit_card","bank":"SBI","last4":"1046","keywords":[],"is_default":true,"archived":false,"deleted_at":null,"updated_at":"2026-10-20T10:00:00.1+00:00"}],
            "categories":[{"id":"${mine(":cat:Groceries")}","name":"Kirana","kind":"expense","sort_order":0,"deleted_at":null},{"id":"${mine(":cat:Travel")}","name":"Travel","kind":"expense","sort_order":4,"deleted_at":"2026-10-20T10:00:00Z"}],
            "merchant_rules":[{"id":"${mine(":rule:zepto")}","merchant_key":"zepto","category_id":"${mine(":cat:Groceries")}","hits":3}],
            "transactions":[
              {"id":"${mine(":tx:2026-10-26|1002.00|1046|zepto")}","amount":1002,"direction":"debit","occurred_on":"2026-10-26","occurred_time":null,"merchant":"ZEPTO","merchant_key":"zepto","category_id":"${mine(":cat:Groceries")}","payment_method_id":"${mine(":pm:sbi-cc-1046")}","notes":null,"tags":["home"],"source":"sms","raw_sms":null,"ref_no":null,"fingerprint":"2026-10-26|1002.00|1046|zepto","created_at":"2026-10-26T10:00:00.000Z","deleted_at":null},
              {"id":"8e7e4c4e-0000-4000-8000-000000000000","amount":0.1,"direction":"credit","occurred_on":"2026-10-25","merchant":"Interest"},
              {"id":"8e7e4c4e-0000-4000-8000-000000000001","amount":5,"direction":"debit","occurred_on":"yesterday"},
              {"id":"8e7e4c4e-0000-4000-8000-000000000002","amount":7,"direction":"debit","occurred_on":"2026-10-25","deleted_at":"2026-10-25T10:00:00Z"}]}}"""
        val phone = Phone()
        assertEquals(Imported(new = 2, changed = 0, here = 0, unreadable = 1), phone.backup.import(file))
        assertEquals(listOf(listOf("ZEPTO", 1002_00L, "Kirana", "SBI Credit Card"), listOf("Interest", 10L, null, null)), phone.shown().map { it.take(4) })
        assertEquals("keeps the account's id, so that it is the same one after signing in", mine(":cat:Groceries"), phone.id("Kirana"))
        assertEquals("one starter card", 1, phone.ledger.known().methods.size)
        assertTrue("nothing here is deleted by a file", phone.ledger.known().categories.any { it.name == "Travel" })
    }

    @Test fun theWebAppCanReadOurs() = test {
        val file = JSONObject(full().backup.export())
        assertEquals("expense-pwa", file.getString("app"))
        val tables = file.getJSONObject("tables")
        assertEquals(setOf("payment_methods", "categories", "merchant_rules", "commitments", "transactions", "reminders"), tables.keys().asSequence().toSet())
        val vet = tables.getJSONArray("transactions").let { a -> (0 until a.length()).map(a::getJSONObject) }.first { it.getString("merchant") == "Vet" }
        assertEquals(500.5, vet.getDouble("amount"), 0.0)
        assertEquals("""["cat"]""", vet.getJSONArray("tags").toString())
        assertTrue("empty is null, not missing", vet.has("raw_sms") && vet.isNull("raw_sms"))
    }

    @Test fun writesASpreadsheet() = test {
        val phone = full()
        val lines = phone.backup.csv().removePrefix("\uFEFF").split("\r\n")
        assertEquals("Date,Type,Money out,Money in,Merchant,Category,Account,Account type,Tags,Notes,Reference,Added from,Original message", lines[0])
        assertEquals("""2026-10-25,Spent,500.50,,Vet,Pets,Axis Debit,Debit card,cat,"a ""check-up"", yearly",,By hand,""", lines[1])
        assertEquals("""2026-10-26,Spent,1002.00,,Zepto,Groceries,SBI Credit Card,Credit card,,,,SMS,"$ZEPTO"""", lines[2])
        assertEquals(listOf("2026-10-26,Spent,1002.00,,Zepto,Groceries,SBI Credit Card,Credit card,,,,SMS"),
            phone.backup.csv(from = LocalDate.of(2026, 10, 26), messages = false).trim().split("\r\n").drop(1))
        assertEquals("only the head", 1, phone.backup.csv(to = LocalDate.of(2026, 9, 30)).trim().split("\r\n").size)
    }

    @Test fun accountDetailsGoAlongAndAnOlderBackupDoesNotEraseThem() = test {
        val old = full()
        val before = old.backup.export()
        val savings = old.ledger.saveMethod(Method(null, "Savings", "bank_account", balancePaise = -12_50, billDay = null))
        val axis = old.ledger.known().methods.first { it.name == "Axis Debit" }
        old.ledger.saveMethod(axis.copy(paysFrom = savings, limitPaise = 99_99, billDay = 31))
        val new = Phone()
        new.backup.import(old.backup.export())
        suspend fun details(phone: Phone) = phone.ledger.known().let { k -> k.methods.map { listOf(it.name, it.balancePaise, it.balanceAt, it.limitPaise, it.billDay, k.methodName(it.paysFrom)) }.toSet() }
        assertEquals(details(old), details(new))

        val columns = listOf("balance", "balance_at", "credit_limit", "bill_day", "pays_from")
        val without = JSONObject(before).apply {                 // as the version before this one wrote it
            getJSONObject("tables").getJSONArray("payment_methods").let { rows -> for (i in 0 until rows.length()) columns.forEach { rows.getJSONObject(i).remove(it) } }
        }
        old.backup.import(without.toString())
        assertEquals(details(new), details(old))
    }

    @Test fun remindersAreInItToo() = test {
        val old = Phone()
        old.ledger.addText("Dear Customer, your Airtel postpaid bill of Rs.799.00 is due on 05-11-26. Pay now to avoid late fee.")
        old.ledger.addText("Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.12,345.00, Minimum Amount Due: Rs.617.00. Due date: 12-11-26.")
        old.ledger.markPaid(old.ledger.entries().due.first().reminder.id)
        val new = Phone()
        suspend fun due(phone: Phone) = phone.ledger.entries().due.map { listOf(it.title, it.state, it.reminder.amountPaise, it.reminder.minPaise, it.reminder.dueOn, it.reminder.sms) }
        repeat(2) { new.backup.import(old.backup.export()); assertEquals(due(old), due(new)) }
        assertEquals(2, due(new).size)
    }

    @Test fun whatYouLeftOfABillIsInItToo() = test {
        val old = Phone()
        val sbi = old.ledger.known().methods.first().id!!
        old.ledger.saveBill(sbi, null, 1_000_00, null, LocalDate.of(2026, 9, 20), LocalDate.of(2026, 10, 9))
        old.ledger.saveBill(sbi, null, 700_50, null, LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 9))
        suspend fun Phone.gaps() = ledger.cards().cards.single().bills.mapNotNull { it.gap }.map { it.paise to it.ok }
        old.ledger.leaveGaps(old.ledger.cards().cards.single().bills.filter { it.gap != null })
        assertEquals("less than the entries say", listOf(-299_50L to true), old.gaps())
        val new = Phone()
        repeat(2) { new.backup.import(old.backup.export()); assertEquals(old.gaps(), new.gaps()) }
    }

    @Test fun cardsBillsAndWhenToRemindAreInItToo() = test {
        val old = Phone()
        val sbi = old.ledger.saveMethod(old.ledger.known().methods.first().copy(limitPaise = 1_00_000_00, billDay = 20, dueDay = 9))
        old.ledger.saveMethod(Method(null, "Second", "credit_card", "SBI", "7788", billDay = 2, dueAfter = 18, limitFrom = sbi))
        old.ledger.saveBill(sbi, null, 12_000_00, 600_00, LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 9))
        old.ledger.setAlertPlan(null, AlertPlan(days = setOf(5)))
        old.ledger.setAlertPlan(sbi, AlertPlan(on = false))
        suspend fun Phone.all() = ledger.cards().cards.map { c -> listOf(c.card.name, c.card.dueDay, c.card.dueAfter, c.limit, c.shares.map { it.name }, c.bill?.totalPaise, c.bill?.made, c.owed) }
        val new = Phone()
        repeat(2) { new.backup.import(old.backup.export()); assertEquals(old.all(), new.all()) }
        val plans = new.ledger.alertPlans()
        assertEquals(setOf(5), plans.all.days)
        assertEquals(mapOf("SBI Credit Card" to false), plans.own.mapKeys { new.ledger.known().methodName(it.key) }.mapValues { it.value.on })
        new.ledger.setAlertPlan(null, AlertPlan(days = setOf(1)))
        new.backup.import(old.backup.export())
        assertEquals("what you chose here stays", setOf(1), new.ledger.alertPlans().all.days)
    }

    @Test fun refusesOtherFiles() = test {
        val phone = full()
        for (text in listOf("", "date,amount", "[]", "{}", """{"tables":[]}""")) assertThrows(text, NotABackup::class.java) { runBlocking { phone.backup.import(text) } }
        assertEquals(2, phone.shown().size)
    }
}
