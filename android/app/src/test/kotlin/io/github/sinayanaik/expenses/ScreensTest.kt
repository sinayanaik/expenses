package io.github.sinayanaik.expenses

import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.data.SaveResult
import androidx.compose.ui.test.assertIsEnabled
import android.Manifest
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.ImageText
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.TextLine
import io.github.sinayanaik.expenses.core.stableId
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.sms.LastSms
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.sms.handleSms
import io.github.sinayanaik.expenses.sync.SyncStatus
import io.github.sinayanaik.expenses.ui.shortDate
import io.github.sinayanaik.expenses.ui.shortTitleOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.milliseconds

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."
private const val CHAI = "Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26."

/** Another app's images. */
class Gallery : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** Stands in for Android's store of SMS. Knows one question: those since a time, newest first. */
class Inbox : ContentProvider() {
    companion object { var rows = emptyList<Array<Any>>() }
    override fun onCreate() = true
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        assertEquals(listOf("content://sms/inbox", "date >= ?", "date DESC"), listOf(uri.toString(), where, order))
        assertEquals(listOf("address", "body", "date"), columns!!.toList())
        return MatrixCursor(columns).apply { rows.filter { it[2] as Long >= args!![0].toLong() }.sortedByDescending { it[2] as Long }.forEach(::addRow) }
    }
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** The screens, tapped as you would. Pictures land in app/build/screens. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<App>()

    @Before fun allowEverything() = shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, "android.permission.POST_NOTIFICATIONS")

    private fun card(target: Target, chooseCategory: Boolean = false) =
        ActivityScenario.launch<ReviewActivity>(ReviewActivity.intent(app, target, chooseCategory))
    private fun waiting(sms: String) = runBlocking { app.ledger.addWaiting(sms) }
    private fun entries(): List<TransactionRow> = runBlocking { app.ledger.home().recent }
    private fun names(row: TransactionRow) = runBlocking { app.ledger.known() }.let { listOf(it.category(row.categoryId)?.name, it.methodName(row.paymentMethodId)) }

    /** What a screen shows comes from the database, so it may not be there yet. */
    private fun await(what: SemanticsMatcher) = ui.onNode(what).also { until("nothing that ${what.description}") { ui.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() } }
    private fun tap(text: String) { await(hasText(text)).performClick(); ui.waitForIdle() }
    private fun scrollAndTap(text: String) { await(hasText(text)).performScrollTo().performClick(); ui.waitForIdle() }
    /** The database works on other threads and hands its answers to the main one, which only runs here when told to. */
    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what. On screen: " + runCatching { ui.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } } }.getOrElse { it.message })
            shadowOf(android.os.Looper.getMainLooper()).idle()
            ui.waitForIdle()
            Thread.sleep(10)
        }
    }
    private fun see(text: String) = until("\"$text\" is not shown") { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun picture(name: String) = File("build/screens").run {
        mkdirs()
        File(this, "$name.png").outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun checkAndSave() {
        card(Target.Waiting(waiting(ZEPTO).id)).use {
            see("Check this payment")
            see("Category · auto")
            picture("card")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        assertEquals(listOf("Groceries", "SBI Credit Card"), names(entries().single()))
    }

    @Test fun chooseACategoryAndKeepTheNewCard() {
        card(Target.Waiting(waiting(CHAI).id), chooseCategory = true).use {
            see("Food & dining")
            picture("categories")
            tap("Food & dining")
            see("HDFC Credit Card ••4321 (new)")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        assertEquals(listOf("Food & dining", "HDFC Credit Card ••4321"), names(entries().single()))
    }

    @Test fun addACategoryByTypingIt() {
        card(Target.Waiting(waiting(CHAI).id), chooseCategory = true).use {
            see("Search or add")
            ui.onNode(hasText("Search or add")).performTextInput("chai & snacks")
            see("+ Add “chai & snacks”")
            ui.onNode(hasText("chai & snacks") and hasSetTextAction()).performImeAction()
            see("Check this payment")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        assertEquals("chai & snacks", names(entries().single()).first())
    }

    // ---- Pushing rows aside --------------------------------------------------------------------

    private fun row(text: String) = await(hasText(text, substring = true) and hasClickAction()).also { if (runCatching { it.fetchSemanticsNode() }.isFailure) it.performScrollTo() }
    private fun right(text: String) { row(text).performTouchInput { swipeRight() }; ui.waitForIdle() }
    private fun left(text: String) { row(text).performTouchInput { swipeLeft() }; ui.waitForIdle() }
    private fun waits() = runBlocking { app.ledger.home().waiting.size }

    @Test fun swipeToSaveOrSkipAndTakeItBack() {
        waiting(ZEPTO); waiting(CHAI)
        ActivityScenario.launch(MainActivity::class.java).use {
            see("To review (2)")
            row("₹1,002.00 at Zepto").performTouchInput { down(centerLeft); moveBy(Offset(width * 0.5f, 0f)) }
            picture("swipe")
            row("₹1,002.00 at Zepto").performTouchInput { moveBy(Offset(-width * 0.45f, 0f)); advanceEventTime(500); moveBy(Offset(1f, 0f)); up() }
            see("To review (2)")
            assertEquals("a small push does nothing", listOf(2, 0), listOf(waits(), everything().size))
            row("₹1,002.00 at Zepto").performTouchInput { down(center); moveBy(Offset(-width * 0.45f, 0f)); moveBy(Offset(width * 0.45f, 0f)); up() }
            see("To review (2)")
            assertEquals("pushed back is not skipped", listOf(2, 0), listOf(waits(), everything().size))

            right("₹1,002.00 at Zepto")
            see("Saved ₹1,002.00 at Zepto"); see("To review (1)")
            picture("undo")
            assertEquals(listOf("Groceries", "SBI Credit Card"), names(entries().single()))
            tap("Undo"); see("To review (2)")
            assertEquals("not saved, and nothing learned", listOf(0, 0), listOf(everything().size, runBlocking { app.ledger.lists() }.rules.size))

            left("₹1,002.00 at Zepto"); see("Skipped ₹1,002.00 at Zepto"); see("To review (1)")
            tap("Undo"); see("To review (2)")
            assertEquals("the message is back too", ZEPTO, runBlocking { app.ledger.home() }.waiting.first { r -> r.title.endsWith("Zepto") }.draft.sms.raw)

            right("₹60.00 at CHAI POINT")                       // no category yet: it asks for one, and then saves
            see("Search or add"); see("₹60.00 at CHAI POINT")
            picture("choose-category")
            it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
            see("To review (2)")
            right("₹60.00 at CHAI POINT"); see("Search or add"); tap("Food & dining")
            see("Saved ₹60.00 at CHAI POINT"); see("To review (1)")
            assertEquals(listOf("Food & dining", "HDFC Credit Card ••4321"), names(entries().single()))
        }
    }

    @Test fun aSwipeDoesNotSaveADuplicate() {
        runBlocking { app.ledger.saveAsShown(waiting(ZEPTO).id, null) }
        val again = waiting(ZEPTO)
        ActivityScenario.launch(MainActivity::class.java).use {
            see("Possible duplicate")
            ui.onNode(hasText("Possible duplicate") and hasClickAction()).performTouchInput { swipeRight() }
            until("opens it") { shadowOf(app).nextStartedActivity?.dataString == "expenses:waiting/${again.id}" }
            assertEquals(1, everything().size)
        }
    }

    /** What a screen reader offers for the row, as nobody can swipe with it. */
    @Test fun swipesAreActionsForScreenReaders() {
        waiting(ZEPTO)
        ActivityScenario.launch(MainActivity::class.java).use {
            val actions = { row("₹1,002.00 at Zepto").fetchSemanticsNode().config[SemanticsActions.CustomActions] }
            assertEquals(listOf("Save", "Skip"), actions().map { a -> a.label })
            ui.runOnIdle { actions().first().action() }
            until("no change") { everything().size == 1 }
        }
    }

    @Test fun swipeSavedEntries() {
        runBlocking {
            app.ledger.save(Target.Manual, EntryForm(amount = "20", date = LocalDate.now(), merchant = "Tea stall"))
            app.ledger.saveAsShown(app.ledger.addWaiting(ZEPTO.replace("26/10/26", on(0))).id, null)
        }
        main {
            tab("Entries")
            tap("No category (1)"); see("1 entry")
            picture("no-category")
            right("Tea stall"); see("₹20.00 at Tea stall"); tap("Food & dining")
            see("Nothing matches these filters."); see("Tea stall · Food & dining")
            tap("Undo"); see("1 entry")
            tap("No category (1)"); see("2 entries")
            left("Zepto"); see("Deleted ₹1,002.00 at Zepto"); see("1 entry")
            tap("Undo"); see("2 entries")
        }
        assertEquals(setOf("Groceries", null), everything().map { names(it).first() }.toSet())
    }

    // ---- Accounts ------------------------------------------------------------------------------

    @Test fun accountsKeepCount() {
        val today = LocalDate.now()
        fun add(rupees: String, merchant: String?, category: String, method: String, direction: String = "debit") = runBlocking {
            val k = app.ledger.known()
            app.ledger.save(Target.Manual, EntryForm(amount = rupees, date = today, merchant = merchant.orEmpty(), direction = direction, categoryId = k.categories.first { it.name == category }.id, methodId = k.methods.first { it.name == method }.id), evenIfDuplicate = true)
        }
        add("1002", "Zepto", "Groceries", "SBI Credit Card")
        main {
            tab("Accounts"); see("Enter what each account has, and what you owe on each card, once.")
            tap("You owe"); see("You owe in all"); see("Enter the day its bill is made"); see("What you owe is not known yet")
            tap("SBI Credit Card"); see("No bill yet"); see("Add the day its bill is made, when it is due and its limit under Edit.")
            tap("Enter what you owe"); see("Edit payment method")
            type("What you owe on it now", "5,000"); type("Credit limit", "50000"); type("Day the bill is made", "35")
            ui.onNodeWithText("Save").assertIsNotEnabled()
            type("Day the bill is made", "5"); scrollAndTap("So many days after it is made")
            ui.onNodeWithText("Save").assertIsNotEnabled()
            type("Days after it is made", "20")
            picture("account-form")
            tap("Save"); see("₹5,000.00"); see("₹45,000.00 left of ₹50,000.00"); see("This bill")
            back(it); see("You owe in all")
            back(it); see("You owe"); see("₹5,000.00")
            scrollTo("+ Add account"); tap("+ Add account"); see("New payment method")
            type("Name", "Savings"); type("What is in it now", "20000.50"); tap("Save")
            see("₹20,000.50")
            scrollTo("+ Add account"); tap("+ Add account"); see("New payment method")
            type("Name", "GPay"); scrollAndTap("UPI")
            ui.onNode(hasText("Savings") and isSelectable()).performScrollTo().performClick(); tap("Save")
            see("Savings")
            until("no new account") { runBlocking { app.ledger.known() }.methods.any { m -> m.name == "GPay" } }
            Thread.sleep(5)                                      // after the balance was entered, not in the same millisecond
            add("500.50", "Tea", "Food & dining", "GPay")
            add("3000", null, "Card bill payment", "SBI Credit Card", "credit")
            add("25", null, "Cashback", "SBI Credit Card", "credit")
            see("₹19,500.00"); see("₹1,975.00")
            picture("accounts")
            tap("You owe"); see("You owe in all"); see("₹1,975.00"); back(it); see("Money you have")
            tab("Credit"); tap("SBI Credit Card"); scrollTo("What came and went by month"); tap("What came and went by month")
            see("Bills you paid"); see("+₹3,000.00"); see("₹977.00")
            picture("account")
            tap("Edit"); see("Edit payment method"); type("Name", "SBI Card"); tap("Save")
            see("SBI Card"); see("₹1,975.00")
            scrollTo("Bills you paid"); tap("Bills you paid"); see("Card bills · SBI Card"); see("₹3,000.00 in"); see("1 entry"); back(it)
            scrollTo("See all entries"); tap("See all entries")
            see("SBI Card  ×"); see("3 entries"); see("Not counted: card bills and transfers, ₹3,000.00 in")
            back(it); see("Bills you paid"); back(it); see("This bill"); back(it); see("You owe in all")
            back(it); see("Money you have"); see("₹19,500.00"); see("+₹25.00")
            picture("home-accounts")
            tab("Stats"); see("Cashback"); see("₹1,477.50"); picture("stats-cashback")
            scrollTo("Cashback by card")
        }
        val card = runBlocking { app.ledger.known() }.methods.first { it.name == "SBI Card" }
        assertEquals("a new name does not start the count again", 5_000_00L, card.balancePaise)
        assertEquals(50_000_00L to 5, card.limitPaise to card.billDay)
    }

    @Test fun duplicatesNeedAnotherLook() {
        runBlocking { app.ledger.saveAsShown(waiting(ZEPTO).id, null) }
        card(Target.Waiting(waiting(ZEPTO).id)).use {
            see("Possible duplicate")
            see("is already saved")
            picture("duplicate")
            tap("Save anyway")
            until("no change") { entries().size == 2 }
        }
    }

    @Test fun skip() {
        val id = waiting(ZEPTO).id
        card(Target.Waiting(id)).use { see("Skip"); tap("Skip"); until("no change") { runBlocking { app.ledger.review(id) } == null } }
        assertTrue(entries().isEmpty())
    }

    @Test fun addByHand() {
        card(Target.Manual).use {
            see("New entry")
            tap("Save")
            see("Enter the amount")
            assertTrue(entries().isEmpty())
            ui.onNodeWithText("Amount").performTextInput("45.5")
            ui.onNodeWithText("Merchant or person").performTextInput("Zepto")
            ui.onNodeWithText("Tags").performScrollTo().performTextInput("veg,home")
            ui.onNodeWithText("#veg  ×").assertExists()
            scrollAndTap("SBI Credit Card")
            see("Payment method")
            picture("methods")
            ui.onNodeWithText("Search or add").performTextInput("Cash")
            tap("+ Add “Cash”")
            see("New entry")
            picture("manual")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        val row = entries().single()
        assertEquals(listOf("Groceries", "Cash"), names(row))
        assertEquals(listOf(4550L, "manual", listOf("veg", "home")), listOf(row.amountPaise, row.source, row.tags))
    }

    @Test fun aStrayBackDoesNotLoseWhatYouTyped() {
        card(Target.Manual).use { scenario ->
            see("New entry")
            ui.onNodeWithText("Amount").performTextInput("45")
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            see("Discard your changes?")
            tap("Keep")
            ui.onNodeWithText("45").assertExists()
            tap("Cancel")
            see("Discard your changes?")
        }
    }

    @Test fun editAndDelete() {
        runBlocking { app.ledger.saveAsShown(waiting(ZEPTO).id, null) }
        val id = entries().single().id
        card(Target.Saved(id)).use {
            see("Edit entry")
            ui.onNodeWithText("1002.00").performTextReplacement("999")
            tap("Save")
            until("no change") { entries().single().amountPaise == 99_900L }
        }
        card(Target.Saved(id)).use {
            see("Edit entry")
            tap("Delete")
            see("Delete this entry?")
            ui.onAllNodesWithText("Delete")[1].performClick()
            until("no change") { entries().isEmpty() }
        }
    }

    @Test fun addACardWithItsDetails() {
        card(Target.Manual).use {
            see("New entry")
            scrollAndTap("SBI Credit Card")
            tap("+ New card or account")
            see("New payment method")
            ui.onNodeWithText("Name").performTextInput("Axis Debit")
            tap("Debit card")
            ui.onNodeWithText("Last 4 digits").performTextInput("33x44")
            picture("method-form")
            tap("Save")
            see("Axis Debit")
            see("New entry")
        }
        val m = runBlocking { app.ledger.known() }.methods.first { it.name == "Axis Debit" }
        assertEquals(listOf("debit_card", "3344"), listOf(m.type, m.last4))
    }

    @Test fun homeListsWhatWaitsAndWhatWasSaved() {
        runBlocking { app.ledger.saveAsShown(waiting(ZEPTO).id, null) }
        waiting(ZEPTO); waiting(CHAI)
        ActivityScenario.launch(MainActivity::class.java).use {
            see("To review (2)")
            see("HDFC Credit Card ••4321 · Choose a category")
            see("Possible duplicate")
            see("Groceries · SBI Credit Card")
            assertTrue(ui.onAllNodesWithText("Finish setting up").fetchSemanticsNodes().isEmpty())
            picture("home")
        }
    }

    // ---- Scanning, checking many, looking back -------------------------------------------------

    /** Android's inbox: sender, days ago, text. */
    private fun inbox(vararg sms: Triple<String, Long, String>) {
        Inbox.rows = sms.map { (from, daysAgo, body) -> arrayOf<Any>(from, body, Instant.now().minus(Duration.ofDays(daysAgo)).toEpochMilli()) }
        Robolectric.buildContentProvider(Inbox::class.java).create("sms")
    }
    private fun on(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).format(DateTimeFormatter.ofPattern("dd/MM/yy"))
    private fun zepto(daysAgo: Long) = Triple("VM-SBICRD", daysAgo, "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on ${on(daysAgo)}.")
    private fun chai(rupees: Int, daysAgo: Long) = Triple("AD-HDFCBK-S", daysAgo, "Rs.$rupees.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on ${on(daysAgo)}.")
    private fun scan() = ActivityScenario.launch(MainActivity::class.java).also {
        see("Scan old SMS"); tap("Scan old SMS")
        see("How far back?"); tap("Scan")
    }
    private fun everything() = runBlocking { app.ledger.entries().rows }

    @Test fun scanAndSaveMany() {
        inbox(zepto(3), zepto(3), zepto(5), chai(60, 2), chai(75, 1), zepto(45),
            Triple("VM-HDFCBK", 1, "123456 is your OTP for txn of Rs.500.00 at FLIPKART on your HDFC Bank card ending 1234."),
            Triple("AX-ODDBNK", 1, "Rs 350 moved from your wallet of plenty."),
            Triple("+919876543210", 1, "Paid Rs.500 for dinner, send me your half"))
        scan().use {
            see("Read 8 SMS since")
            see("5 payments, all new.")
            see("Left out (2)")
            picture("scan")
            tap("Check 5 payments")
            see("1 of 5 ticked")
            picture("check")

            ui.onAllNodesWithText("₹60.00 at CHAI POINT").onFirst().performClick()
            until("asks for the category") { shadowOf(app).peekNextStartedActivity()?.dataString?.endsWith("#category") == true }
            val open = shadowOf(app).nextStartedActivity
            ActivityScenario.launch<ReviewActivity>(open).use { see("Food & dining"); tap("Food & dining"); see("Check this payment"); tap("Save"); until("no change") { everything().size == 1 } }

            see("2 of 4 ticked")                                 // the other tea has its category now
            ui.onAllNodesWithContentDescription("Tick ₹1,002.00 at Zepto").onFirst().performClick()
            see("3 of 4 ticked")
            tap("Save 3")
            until("no change") { everything().size == 4 }
            see("0 of 1 ticked")
            ui.onNodeWithText("Skip 0").assertIsNotEnabled()
            tap("Tick the sure ones")
            see("0 of 1 ticked")
        }
        assertEquals("under the day of the SMS", listOf(1L, 2L, 3L, 5L).map { LocalDate.now().minusDays(it).toString() }, everything().map { it.occurredOn })
    }

    /** A bill of ₹12,345 that is due in five days, and ₹500 spent since. */
    private fun aCardWithABill(): String = runBlocking {
        val card = app.ledger.known().methods.first { it.last4 == "1046" }
        app.ledger.saveMethod(card.copy(dueAfter = 18, limitPaise = 1_00_000_00))
        app.ledger.addText("Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.12,345.00, Minimum Amount Due: Rs.617.00. Due date: ${later(5)}.")
        app.ledger.save(Target.Manual, EntryForm(amount = "500", date = LocalDate.now(), merchant = "Zepto", categoryId = app.ledger.known().categories.first { it.name == "Groceries" }.id, methodId = card.id))
        card.id!!
    }
    private fun type(label: String, text: String) { ui.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextReplacement(text) }

    @Test fun aCardFromItsBillToThePayment() {
        val card = aCardWithABill()
        fun state() = runBlocking { app.ledger.cards().cards.single() }
        main {
            row("minimum ₹617.00").performClick()              // under Coming up
            scrollTo("How it adds up"); scrollTo("Original SMS"); back(it); see("Recently saved")
            tab("Credit"); see("Due now"); see("₹12,345.00"); see("in 5 days"); see("You owe ₹12,845.00"); see("₹87,155.00 left of ₹1,00,000.00"); see("3 days before and on the day, at 9:00 am and 7:00 pm")
            picture("cards")
            row("in 5 days").performClick(); scrollTo("This bill"); see("5 days left"); see("₹617.00")
            picture("card")
            scrollTo("Record payment"); tap("Record payment"); see("Payment on SBI Credit Card")
            type("Amount", "5000"); picture("payment-form"); tap("Save")
            see("Payment saved"); see("₹5,000.00 paid"); see("₹7,345.00")
            assertEquals(7_845_00L, state().owed)
            tap("Undo"); until("not undone") { state().owed == 12_845_00L }

            scrollTo("See how it adds up"); tap("See how it adds up"); see("Enter the bill before this one")
            scrollTo("Change"); tap("Change"); see("Change the bill"); type("Total due", "12,400"); type("Minimum due", ""); picture("bill-form"); tap("Save")
            see("Bill saved"); see("₹12,400.00"); until("not changed") { state().bill!!.let { b -> b.totalPaise == 12_400_00L && b.reminder.minPaise == null } }
            until("the message stays") { ui.mainClock.advanceTimeBy(1_000); !has("Bill saved") }      // it covers what is at the bottom
            back(it); scrollTo("Since that bill")
            ui.onAllNodes(hasText("Spent") and hasClickAction()).onFirst().performScrollTo().performClick(); see("Spent · SBI Credit Card"); see("₹500.00"); back(it); see("Since that bill")
            picture("card-since")
            back(it); see("You owe in all"); back(it); see("Recently saved")
            right("Due ${shortDate(LocalDate.now().plusDays(5))}"); see("Paid: SBI Credit Card"); until("not paid") { !state().bill!!.isOpen }
        }
        assertEquals(listOf(12_400_00L, 500_00L), everything().map { it.amountPaise }.sortedDescending())
        assertEquals(500_00L, state().owed)
        assertEquals(card, state().card.id)
    }

    /** Two bills, the first one paid late. Of the second one the entries have ₹34,770, and ₹7,000 are missing. */
    private fun aBillThatIsOff(): String = runBlocking {
        val day = LocalDate.now()
        val card = app.ledger.saveMethod(Method(null, "ICICI Card", "credit_card", "ICICI", "9012", limitPaise = 2_00_000_00))
        fun words(back: Long) = day.minusDays(back).format(DateTimeFormatter.ofPattern("dd-MMM-yy", java.util.Locale.ENGLISH))
        for ((back, amount, limit) in listOf(Triple(30L, "30,000", "1,50,000"), Triple(25L, "2,000", "1,43,001"))) app.ledger.addWaiting("INR $amount spent using ICICI Bank Card XX9012 on ${words(back)} on IND*AMAZON. Avl Limit: INR $limit.00.").let { r ->
            app.ledger.saveAsShown(r.id, app.ledger.known().categories.first { it.name == "Shopping" }.id)
        }
        app.ledger.save(Target.Manual, EntryForm("2770", date = day.minusDays(20), merchant = "Croma", categoryId = app.ledger.known().categories.first { it.name == "Shopping" }.id, methodId = card))
        app.ledger.saveBill(card, null, 5_000_00, null, day.minusDays(35), day.minusDays(15))
        app.ledger.payCard(card, 5_000_00, day.minusDays(10))
        app.ledger.saveBill(card, null, 41_770_00, null, day.minusDays(5), day.plusDays(15))
        card
    }

    @Test fun whatABillHasAndTheEntriesDoNot() {
        val card = aBillThatIsOff()
        fun missing() = runBlocking { app.ledger.cards().totals.missing }
        val bill = "Bill of ${shortDate(LocalDate.now().minusDays(5))}"
        assertEquals(7_000_00L, missing())
        main {
            tab("Credit"); see("₹7,000.00 not accounted for"); see("in 1 bill"); picture("gaps-tab")
            row("in 1 bill").performClick(); see("In the last 12 months"); see("$bill · 2 hints"); picture("gaps-list")
            row("2 hints").performClick(); see(bill); scrollTo("What it may be"); see("Your entries say ₹34,770.00 of ₹41,770.00, 83%."); picture("gaps-bill")
            see("The bill before was paid late."); see("The limit went down by this, and no entry says why."); see("₹4,999.00")

            scrollAndTap("Save as fees"); see("Saved as fees and interest"); until("not saved") { missing() == 4_999_00L }
            tap("Undo"); until("not undone") { missing() == 7_000_00L }; noMessage()

            scrollTo("Spent between"); ui.onNodeWithText("Add").performScrollTo().performClick(); ui.waitForIdle()
            until("the new entry does not open") { shadowOf(app).peekNextStartedActivity() != null }
            ActivityScenario.launch<ReviewActivity>(shadowOf(app).nextStartedActivity).use {
                see("New entry"); ui.onNode(hasText("4999.00") and hasSetTextAction()).assertExists(); see("ICICI Card"); picture("gaps-new-entry")
                tap("Save"); until("no entry") { missing() == 2_001_00L }
            }
            assertEquals(listOf(LocalDate.now().minusDays(25).toString(), card, "debit"), everything().first { it.amountPaise == 4_999_00L }.let { listOf(it.occurredOn, it.paymentMethodId, it.direction) })

            until("the limit still says so") { !has("Spent between") }
            scrollTo("Look in old SMS"); scrollAndTap("Look in old SMS"); see("How far back?"); see("From a date"); see(shortDate(LocalDate.now().minusDays(34))); picture("gaps-scan"); back(it)
            scrollTo("Leave it"); scrollAndTap("Leave it"); see("You left it as it is."); until("not left") { missing() == 0L }; noMessage()
            back(it); see("Every bill adds up."); scrollAndTap("Show 1 left as they are"); see(bill)
            row(bill).performClick(); scrollTo("Count it again"); scrollAndTap("Count it again"); until("not counted") { missing() == 2_001_00L }; noMessage()
            back(it); back(it); see("₹2,001.00 not accounted for"); back(it); see("Recently saved")
        }
    }

    @Test fun theFirstBillAsksForTheOneBefore() {
        aCardWithABill()
        runBlocking { app.ledger.save(Target.Manual, EntryForm(amount = "300", date = LocalDate.now().minusDays(20), merchant = "Zepto", methodId = app.ledger.known().methods.first().id)) }
        main {
            tab("Credit"); row("in 5 days").performClick(); scrollTo("See how it adds up"); tap("See how it adds up")
            scrollTo("Enter the bill before"); see("From before, or not in the app"); see("₹12,045.00"); picture("gaps-first-bill")
            scrollAndTap("Enter the bill before"); see("Bill of SBI Credit Card"); type("Total due", "0"); tap("Save"); see("Bill saved")
            until("not compared") { runBlocking { app.ledger.cards().totals.missing } == 12_045_00L }; scrollTo("Add what is missing")
        }
    }

    @Test fun enterABillThatNoMessageToldOf() {
        runBlocking { app.ledger.known().methods.first().let { app.ledger.saveMethod(it.copy(billDay = LocalDate.now().minusDays(3).dayOfMonth, dueAfter = 18)) } }
        main {
            tab("Credit"); see("Enter bill"); tap("SBI Credit Card"); see("No message told of its amount")
            picture("card-without-amount")
            scrollTo("Enter bill"); tap("Enter bill"); see("Bill of SBI Credit Card")
            type("Total due", "8000"); type("Minimum due", "400"); tap("Save")
            see("Bill saved"); see("₹8,000.00"); see("in 15 days")
        }
        val bill = runBlocking { app.ledger.cards().cards.single().bill!! }
        assertEquals(listOf(LocalDate.now().minusDays(3), LocalDate.now().plusDays(15), 8_000_00L, 400_00L, false), listOf(bill.made, bill.due, bill.totalPaise, bill.reminder.minPaise, bill.estimated))
    }

    @Test fun chooseWhenToRemind() {
        val card = aCardWithABill()
        fun plans() = runBlocking { app.ledger.alertPlans() }
        // The page has to show a change before the next one builds on it
        fun switch(label: String, to: Boolean) {
            scrollTo(label); ui.onNode(isToggleable() and hasText(label)).performClick()
            until("\"$label\" did not change") { ui.onAllNodes((if (to) isOn() else isOff()) and hasText(label)).fetchSemanticsNodes().isNotEmpty() }
        }
        fun chip(label: String, to: Boolean) { tap(label); until("\"$label\" did not change") { ui.onAllNodes((if (to) isSelected() else isNotSelected()) and hasText(label)).fetchSemanticsNodes().isNotEmpty() } }
        main {
            tab("Credit"); await(hasContentDescription("Reminders")).performClick()
            see("Remind me of bills, rent and loans"); see("9:00 am"); picture("reminders")
            chip("7", true); chip("On the day", false)
            assertEquals(setOf(7, 3), plans().all.days)
            tap("9:00 am"); see("Cancel"); picture("reminder-time"); tap("Remove"); until("still there") { !has("9:00 am") }
            assertEquals(listOf(LocalTime.of(19, 0)), plans().all.times)
            tap("+ Add a time"); tap("OK"); see("9:00 am")
            assertEquals(listOf(LocalTime.of(9, 0), LocalTime.of(19, 0)), plans().all.times)
            switch("Every day after the due date, until it is paid", false); switch("Also when the SMS of a new bill comes", true)
            assertEquals(false to true, plans().all.let { p -> p.afterDue to p.onBill })
            scrollTo("Show a sample"); tap("Show a sample"); assertEquals("₹12,345.00 · SBI Credit Card", banner()!!.extras.getString("android.title"))
            scrollTo("For one of them"); scrollTo("SBI Credit Card"); tap("SBI Credit Card"); see("Now as for all: 7 and 3 days before")
            switch("Times of its own", true); see("Remind me of bills, rent and loans"); switch("Remind me of bills, rent and loans", false)
            assertEquals(false to true, plans().let { p -> p.own[card]?.on to p.all.on })
            picture("reminders-of-a-card")
            back(it); scrollTo("For one of them"); see("Off"); back(it); see("You owe in all")
            tap("SBI Credit Card"); scrollTo("Its own reminders"); tap("Its own reminders"); switch("Times of its own", false)
            assertTrue("as for all again", plans().own.isEmpty())
        }
    }

    @Test fun anAlertOpensItsCard() {
        val card = aCardWithABill()
        ActivityScenario.launch<MainActivity>(MainActivity.card(app, card)).use {
            see("This bill"); see("Record payment"); back(it); see("Recently saved")
        }
    }

    // ---- Rent, loans and the others --------------------------------------------------------------

    private fun promised(name: String) = runBlocking { app.ledger.cards().commitments.first { it.commitment.name == name } }
    private fun promise(form: CommitmentForm) = runBlocking { app.ledger.saveCommitment(form); promised(form.name).commitment.id }
    /** What is being changed is on screen only after it was read again. */
    private fun soon(what: String, check: () -> Boolean) = until("not $what", check)
    private val today: LocalDate = LocalDate.now()
    /** It covers what is at the bottom. */
    private fun noMessage() = until("the message stays") { ui.mainClock.advanceTimeBy(1_000); !has("Undo") }
    /** The calendar opens at the day that is there, or today. */
    private fun day(field: String) { ui.onNode(hasText(field) and hasClickAction()).performScrollTo().performClick(); ui.waitForIdle(); tap("OK") }

    @Test fun rentFromTheFormToThePayment() {
        main {
            tab("Credit"); see("Minimum on cards"); scrollTo("+ Add what you owe"); tap("+ Add what you owe")
            see("What do you want to add?"); see("Card purchase on EMI"); picture("credit-kinds"); tap("Fixed payment")
            see("Next one due on"); ui.onNodeWithText("Save").assertIsNotEnabled()
            type("Name", "House rent"); type("Amount each time", "15,000"); day("Next one due on")
            ui.onNodeWithText("Save").assertIsEnabled()
            type("How many are left", "601"); ui.onNodeWithText("Save").assertIsNotEnabled(); type("How many are left", "")
            type("Paid to", "Ravi Kumar"); picture("rent-form")
            scrollAndTap("Category"); see("Search or add"); see("Bills"); assertTrue("only what you spend on", !has("Salary")); tap("Groceries")
            see("Next one due on"); tap("Save")
            see("Added House rent"); see("₹15,000.00"); scrollTo("Fixed payments"); picture("credit")
            assertEquals(listOf(15_000_00L, today, "Ravi Kumar", "Groceries"), promised("House rent").let { s -> listOf(s.counts, s.due!!.due, s.commitment.payee, runBlocking { app.ledger.known() }.category(s.commitment.categoryId)?.name) })
            tap("House rent"); see("Due ${shortDate(today)}, today"); see("₹15,000.00 every month on the"); see("Paid to Ravi Kumar."); picture("rent")
            scrollTo("Every payment that was due"); scrollTo("Due ${shortDate(today.plusMonths(1))}"); see("In Due now from ${shortDate(today.plusMonths(1).minusDays(10))}")
            row("Due ${shortDate(today)}").performClick(); see("House rent, due ${shortDate(today)}"); picture("month-form"); type("Amount this time", "14000"); tap("Save")
            see("Changed: House rent"); soon("changed") { promised("House rent").counts == 14_000_00L }
            tap("Undo"); soon("as before") { promised("House rent").counts == 15_000_00L }

            scrollTo("Record payment"); tap("Record payment"); see("Payment for House rent"); type("Amount", "5000"); picture("commitment-payment"); tap("Save")
            see("Payment saved"); see("₹5,000.00 paid"); see("₹10,000.00")
            back(it); see("You owe in all"); tab("Home")
            see("Coming up (1)"); picture("home-with-rent"); right("House rent"); see("Paid for ${shortDate(today)}: House rent"); soon("paid") { promised("House rent").due == null }
            see("You owe"); scrollTo("₹10,000.00 at Ravi Kumar")
            tab("Credit"); tap("House rent"); see("Paid. The next one is due ${shortDate(today.plusMonths(1))}"); scrollTo("Entries that you put here"); scrollTo("₹10,000.00")

            noMessage(); scrollTo("It has ended"); tap("It has ended"); see("Settled: House rent"); see("Open again"); back(it)
            noMessage(); scrollTo("Show 1 settled"); tap("Show 1 settled"); scrollTo("House rent"); tap("House rent"); scrollTo("Open again"); tap("Open again"); soon("open") { !promised("House rent").finished }
            noMessage(); scrollTo("Edit"); tap("Edit"); see("Change House rent"); type("Name", "Flat"); tap("Save"); see("Changed Flat")
            noMessage(); scrollTo("Remove"); tap("Remove"); see("Removed Flat"); see("You owe in all")
            tap("Undo"); see("Flat")
        }
        assertEquals("spent, whatever became of it", listOf(10_000_00L, 5_000_00L), everything().map { it.amountPaise })
    }

    @Test fun skipAMonthButNotALoan() {
        promise(CommitmentForm(CommitmentKind.FIXED, "Maid", "3000", today))
        promise(CommitmentForm(CommitmentKind.LOAN, "Car loan", "8500", today, times = "9", timesAll = "36"))
        main {
            see("Coming up (2)")
            assertEquals("a loan does not go away", listOf(listOf("Paid", "Skip"), listOf("Paid")), listOf("Maid", "Car loan").map { name -> row(name).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { a -> a.label } })
            left("Car loan"); assertEquals(76_500_00L, promised("Car loan").counts); see("Coming up (2)")
            left("Maid"); see("Skipped: Maid"); see("Coming up (1)"); assertEquals("the next month", 3_000_00L, promised("Maid").counts)
            tap("Undo"); see("Coming up (2)")
            row("Car loan").performClick(); see("9 of 36 instalments are left."); see("₹76,500.00"); picture("loan"); back(it)
            row("Maid").performClick(); scrollTo("Tap one to change"); row("Due ${shortDate(today)}").performClick(); tap("Paid, no entry"); see("Paid: Maid"); soon("paid") { promised("Maid").due == null }
            row("Due ${shortDate(today)}").performClick(); tap("Not paid yet"); soon("open") { promised("Maid").due != null }
        }
        assertTrue(everything().isEmpty())
    }

    @Test fun moneyBetweenFriends() {
        runBlocking { app.ledger.saveMethod(Method(null, "HDFC", "bank_account", "HDFC", "4321", balancePaise = 50_000_00)) }
        main {
            tab("Credit"); scrollTo("+ Add what you owe"); tap("+ Add what you owe"); tap("Money you lent")
            type("To whom", "Meera"); type("How much in all", "700"); scrollAndTap("HDFC"); see("Choose one only when its own SMS is not in the app."); picture("lent-form"); tap("Save")
            see("Added Meera"); scrollTo("Others owe you"); tap("Meera"); see("Still to come back"); see("Since ${shortDate(today)}")
            tap("Lent more"); see("Lent Meera more"); type("Amount", "300"); tap("Save"); see("₹1,000.00")
            tap("Money came back"); see("Meera paid back"); see("Also put it in"); type("Amount", "400"); tap("Save"); see("₹600.00"); see("₹400.00 paid back")
            scrollTo("What went back and forth"); picture("lent"); scrollTo("+₹400.00")
        }
        assertEquals("never what you owe, and not spent", listOf(null, 0L, 600_00L), runBlocking { listOf(app.ledger.home().owe, app.ledger.home().month.spentPaise, app.ledger.cards().totals.lent) })
    }

    @Test fun anEntryIsPartOfSomething() {
        val rent = promise(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", today))
        promise(CommitmentForm(CommitmentKind.BORROWED, "Rahul", "2000", madeOn = today))
        val review = waiting("Rs.15,500.00 debited from A/c XX4321 on ${on(0)} to RAVI KUMAR. UPI Ref 512345678901. -HDFC Bank")
        card(Target.Waiting(review.id)).use {
            see("Check this payment"); scrollAndTap("Part of"); see("Fixed payments"); see("You borrowed"); picture("part-of")
            tap("Rahul"); see("Borrowed & lent"); scrollAndTap("Part of"); tap("House rent"); ui.onNode(hasText("House rent") and hasClickAction()).assertExists(); tap("Save"); soon("saved") { everything().isNotEmpty() }
        }
        assertEquals(listOf(rent, null, "RAVI KUMAR"), listOf(everything().single().commitmentId, promised("House rent").due, promised("House rent").commitment.payee))
        card(Target.Saved(everything().single().id)).use { see("Edit entry"); assertTrue("it is one already", !has("Add to Credit…")) }
    }

    @Test fun fromAnEntryToCredit() {
        val card = aCardWithABill()
        runBlocking { app.ledger.saveMethod(app.ledger.known().method(card)!!.copy(billDay = today.minusDays(13).dayOfMonth)) }     // its bill was made then
        val phone = runBlocking { (app.ledger.save(Target.Manual, EntryForm(amount = "24000", date = today, merchant = "Croma", methodId = card)) as SaveResult.Saved).row.id }
        card(Target.Saved(phone)).use {
            see("Edit entry"); scrollAndTap("Add to Credit…"); see("What is it?"); see("It comes again"); see("I lent this money"); picture("entry-to-credit"); tap("The card takes it in instalments")
            see("Card purchase on EMI"); see("Turned into EMI on"); ui.onNodeWithText("Save").assertIsNotEnabled()
            type("In each bill", "2150"); type("In how many bills", "12")
            picture("emi-form"); tap("Save"); soon("added") { runBlocking { app.ledger.cards().commitments.size } == 1 }
        }
        assertEquals(listOf(25_800_00L, phone), promised("Croma").let { listOf(it.counts, it.payments.single().id) })
        main {
            tab("Credit"); scrollTo("Card purchases on EMI"); picture("credit-with-emi"); scrollTo("Credit cards"); tap("SBI Credit Card"); see("Besides that, ₹25,800.00 is still to come into its bills")
            scrollTo("Turned into EMI"); see("+₹24,000.00"); scrollTo("On EMI"); picture("card-with-emi"); row("Croma").performClick(); see("12 of 12 still to come"); see("The price was ₹24,000.00.")
            scrollTo("The purchase"); picture("emi"); tap("See the card"); see("This bill")
        }
    }

    @Test fun aPayLaterApp() {
        main {
            tab("Credit"); scrollTo("+ Add what you owe"); tap("+ Add what you owe"); tap("Pay later app"); see("New payment method")
            assertTrue("no number", !has("Last 4 digits")); type("Name", "LazyPay"); type("What you owe on it now", "1200"); type("Day the bill is made", "1"); picture("pay-later-form"); tap("Save")
            scrollTo("Pay later"); see("LazyPay"); see("You owe ₹1,200.00")
        }
        assertEquals(true, runBlocking { app.ledger.known().methods.first { it.name == "LazyPay" }.payLater })
        settingsOf { tap("Payment methods"); see("LazyPay"); see("Pay later app") }
    }
    private fun settingsOf(block: () -> Unit) = main { settings(); block() }

    @Test fun anAlertOpensTheRent() {
        val rent = promise(CommitmentForm(CommitmentKind.FIXED, "House rent", "15000", today))
        ActivityScenario.launch<MainActivity>(MainActivity.commitment(app, rent)).use {
            see("Every payment that was due"); scrollTo("Reminders"); tap("Reminders"); see("Only for this"); see("House rent"); back(it); see("Every payment that was due"); back(it); see("Recently saved")
        }
    }

    private fun comingUp() = runBlocking { app.ledger.home().due.filter { it.isOpen }.map { it.title } }
    private fun later(days: Long) = LocalDate.now().plusDays(days).format(DateTimeFormatter.ofPattern("dd-MM-yy"))

    @Test fun billsAndAutopayComingUp() {
        runBlocking {
            app.ledger.addText(listOf("Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.12,345.00, Minimum Amount Due: Rs.617.00. Due date: ${later(12)}.",
                "Dear Customer, your Airtel postpaid bill of Rs.799.00 is due on ${later(5)}. Pay now to avoid late fee.",
                "Rs.649.00 will be debited from HDFC Bank A/c XX4321 on ${later(1)} for NETFLIX autopay.",
                "EMI of Rs.5,500.00 for your HDFC Bank loan a/c XX7788 is overdue since ${on(2).replace('/', '-')}. Please pay immediately.").joinToString("\n\n"))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            see("Coming up (4)"); see("Overdue since"); see("Autopay tomorrow")
            picture("coming-up")
            right("Netflix"); see("Paid: Netflix"); until("ticked off") { "Netflix" !in comingUp() }
            tap("Undo"); until("back") { "Netflix" in comingUp() }
            left("Netflix"); see("Removed: Netflix"); until("gone") { "Netflix" !in comingUp() }
            until("the list has caught up") { ui.onAllNodesWithText("Coming up (3)").fetchSemanticsNodes().isNotEmpty() }
            tap("Accounts")
            see("still to be paid"); see("₹18,644.00")
            picture("coming-up-all")
            row("Airtel").performClick(); see("Due on"); see("Original SMS")
            picture("reminder")
            ui.onNode(hasText("Amount") and hasSetTextAction()).performTextClearance(); ui.onNode(hasText("Amount") and hasSetTextAction()).performTextInput("850")
            tap("Save"); see("₹850.00")
            row("Airtel").performClick(); scrollAndTap("Mark as paid"); until("ticked off") { "Airtel" !in comingUp() }
            see("Show 1 paid"); tap("Show 1 paid"); see("· paid")
        }
        assertEquals(listOf("HDFC loan ••7788", "SBI Credit Card"), comingUp())
        assertTrue("never an entry", everything().isEmpty())
    }

    @Test fun aLeftOutMessageCanBeABill() {
        inbox(Triple("AX-SOCITY", 1, "Society Office has requested money of Rs.1,500.00 for maintenance."), Triple("VM-AIRTEL", 1, "Your Airtel postpaid bill of Rs.799.00 is due on ${later(5)}."))
        scan().use {
            see("1 reminder, now under Coming up."); see("Left out (1)")
            tap("Society Office has requested money of Rs.1,500.00 for maintenance."); see("What is it?"); picture("what-is-it")
            tap("A bill to pay later"); see("New reminder")
            ui.onNode(hasText("Who or what") and hasSetTextAction()).run { performTextClearance(); performTextInput("Society") }
            picture("new-reminder")
            tap("Save"); until("kept") { "Society" in comingUp() }
            until("no longer left out") { ui.onAllNodesWithText("Left out", substring = true).fetchSemanticsNodes().isEmpty() }
            tap("Scan"); see("Read 2 SMS")
            until("does not ask again") { ui.onAllNodesWithText("Left out", substring = true).fetchSemanticsNodes().isEmpty() }
        }
        assertEquals(setOf("Society", "Airtel"), comingUp().toSet())
    }

    @Test fun scanAgain() {
        inbox(zepto(3), chai(60, 2), Triple("AX-ODDBNK", 1, "Rs 350 moved from your wallet of plenty."))
        scan().use {
            see("2 payments, all new.")
            tap("Scan"); see("2 payments. You already have them all.")
            tap("Rs 350 moved from your wallet of plenty."); see("What is it?"); tap("A payment")
            until("opens it") { shadowOf(app).nextStartedActivity?.dataString == "expenses:waiting/3" }
            tap("Scan"); see("You already have them all.")
            assertTrue("added by hand", ui.onAllNodesWithText("Left out", substring = true).fetchSemanticsNodes().isEmpty())
            tap("Check 3 payments")
            tap("Skip 1"); see("Skip 1 ticked payment without saving?"); tap("Skip")
            see("0 of 2 ticked")
            it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
            see("Scan old SMS"); tap("Scan old SMS")
            see("Bring back skipped"); ui.onNode(isToggleable() and hasText("Bring back skipped and deleted ones")).performClick()
            tap("Scan"); see("2 payments: 1 new, 1 you already have.")
        }
    }

    @Test fun scanKnowsAPaymentToldTwice() {
        val swiggy = "Sent Rs.250.00 From HDFC Bank A/C *4321 To SWIGGY On ${on(1)} Ref 529812345678 Not You?"
        inbox(Triple("VM-HDFCBK", 1, swiggy), Triple("VM-UPIAPP", 1, "Paid Rs.250 to Swiggy Limited via UPI. Ref 529812345678"),
            Triple("VM-HDFCBK", 1, swiggy.replace("5678", "5679")), chai(60, 2), zepto(4))
        runBlocking { app.ledger.save(Target.Manual, EntryForm(amount = "1002", date = LocalDate.now().minusDays(4), merchant = "Vegetables")) }
        scan().use {
            see("4 payments, all new."); see("1 more SMS told about the same payments")
            picture("scan-repeats")
            tap("Check 4 payments")
            see("2 of 4 ticked")                                 // both orders from Swiggy: two numbers, two payments
            see("Same as ₹1,002.00 at Vegetables, ${shortDate(LocalDate.now().minusDays(4))} (saved)?")
            picture("check-repeats")
        }
        val zepto = runBlocking { app.ledger.home().waiting.last() }
        ActivityScenario.launch<ReviewActivity>(ReviewActivity.intent(app, Target.Waiting(zepto.id))).use { see("Is it the same payment?"); see("Save") }
        receive("Paid Rs.250 to SWIGGY via UPI. Ref 529812345678")
        assertEquals("no banner for the third message about it", 4, runBlocking { app.ledger.home() }.waiting.size)
        assertEquals("Told about a payment you already have", LastSms.load(app)?.outcome)
    }

    @Test fun scanWithoutPermissionOrMessages() {
        inbox()
        scan().use { see("There are no SMS on this phone since") }
        shadowOf(app).denyPermissions(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, app.packageName, app.packageName)
        ActivityScenario.launch(MainActivity::class.java).use {
            see("Scan old SMS"); tap("Scan old SMS")
            see("Cannot see bank SMS")
            assertTrue(ui.onAllNodesWithText("Scan").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun lookBackThroughAllEntries() {
        val thisMonth = LocalDate.now().withDayOfMonth(1)
        runBlocking {
            val food = app.ledger.known().categories.first { it.name == "Food & dining" }.id
            app.ledger.save(Target.Manual, EntryForm(amount = "1234.5", date = thisMonth, merchant = "Zepto", methodId = app.ledger.methodNamed("Cash")))
            app.ledger.save(Target.Manual, EntryForm(amount = "20", date = thisMonth, merchant = "Tea stall", categoryId = food))
            app.ledger.save(Target.Manual, EntryForm(amount = "500", date = thisMonth, merchant = "Asha", direction = "credit"))
            app.ledger.save(Target.Manual, EntryForm(amount = "99", date = thisMonth.minusMonths(1), merchant = "Dhaba", categoryId = food, notes = "with Ravi"))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            see("All entries"); tap("All entries")
            see("Spent ₹1,254.50"); see("Received ₹500.00"); see("3 entries"); see("+₹500.00")
            picture("entries")
            ui.onNodeWithContentDescription("Previous month").performClick()
            see("Spent ₹99.00"); see("Received ₹0.00"); see("1 entry")
            ui.onNodeWithContentDescription("Previous month").performClick()
            see("No entries in this month.")
            ui.onNodeWithText("Search all months").performTextInput("FOOD")
            see("Spent ₹119.00"); see("2 entries")
            ui.onNodeWithText("FOOD").performTextReplacement("ravi"); see("1 entry")
            tap("Dhaba")
            until("opens it") { shadowOf(app).nextStartedActivity?.dataString?.startsWith("expenses:saved/") == true }
            ui.onNodeWithText("ravi").performTextReplacement("nobody"); see("Nothing found.")
        }
    }

    // ---- Stats, filters and settings -----------------------------------------------------------

    private fun has(text: String) = ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    /** A tab at the bottom, which may have the name of something on the screen above it. */
    private fun tab(name: String) { await(hasText(name) and isSelectable()).performClick(); ui.waitForIdle() }
    /** The gear on the first screen. */
    private fun settings() { tab("Home"); await(hasContentDescription("Settings")).performClick(); ui.waitForIdle() }
    /** In a list, what is further down does not exist until you get there. */
    private fun scrollTo(text: String) {
        until("\"$text\" is not in the list") {
            try { ui.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text, substring = true)); true } catch (_: AssertionError) { false }
        }
        ui.waitForIdle()
    }
    private fun main(block: (ActivityScenario<MainActivity>) -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { see("Recently saved"); block(it) }
    private fun back(at: ActivityScenario<MainActivity>) = at.onActivity { it.onBackPressedDispatcher.onBackPressed() }.also { ui.waitForIdle() }

    /** Half a year of a normal life, the last day being today. */
    private fun someMonths() = runBlocking {
        val today = LocalDate.now()
        val k = app.ledger.known()
        fun id(name: String) = k.categories.first { it.name == name }.id
        val upi = app.ledger.methodNamed("HDFC UPI")
        suspend fun add(rupees: Int, date: LocalDate, merchant: String, category: String, method: String? = k.methods.first().id, direction: String = "debit", tags: List<String> = emptyList()) =
            app.ledger.save(Target.Manual, EntryForm(amount = "$rupees", date = date, merchant = merchant, categoryId = id(category), methodId = method, direction = direction, tags = tags), evenIfDuplicate = true)
        val first = today.withDayOfMonth(1)
        for (ago in 0L..6L) {
            val month = first.minusMonths(ago)
            add(18000, month, "Mr Rao", "Bills", upi)
            add(649, month, "Netflix", "Other")
            add(1200 + 310 * ago.toInt(), month, "Zepto", "Groceries", tags = listOf("home"))
            add(450 * (1 + ago.toInt() % 3), month, "Swiggy", "Food & dining", upi)
            add(82000, month, "Acme Ltd", "Salary", upi, "credit")
        }
        add(900, first, "Metro card", "Transport"); add(1500, first, "Apollo", "Health"); add(20000, first, "Savings", "Transfers", upi)
        app.ledger.setBudget("all", 25_000_00); app.ledger.setBudget(id("Food & dining"), 500_00); app.ledger.setBudget(id("Groceries"), 1_000_00)
    }

    @Test fun statsShowWhereTheMoneyWent() {
        someMonths()
        main {
            see("₹22,699.00"); see("₹200.00 over"); see("₹50.00 left")  // the month and its budgets, on Home
            picture("home-budgets")
            tab("Stats")
            see("₹82,000.00")
            see("Last six months")
            picture("stats")
            scrollTo("Spend by category"); see("Bills"); see("79%")
            picture("stats-categories")
            scrollTo("Every month"); see("Netflix"); see("7 months in a row")
            picture("stats-regular")

            scrollTo("Zepto"); ui.onNode(hasText("Zepto") and hasClickAction()).performClick()
            see("Spent · Zepto"); see("1 entry"); see("₹1,200.00")
            picture("entries-from-stats")
            back(it)
            scrollTo("Last six months")
            ui.onNodeWithContentDescription("${LocalDate.now().minusMonths(1).format(DateTimeFormatter.ofPattern("MMMM yyyy"))}: ₹21,059.00").performClick()
            see("₹21,059.00")
            tap("Year"); see("Spent each month")
            picture("stats-year")
            tap("Month")
        }
    }

    @Test fun totalsOpenTheirEntries() {
        someMonths()
        val first = LocalDate.now().withDayOfMonth(1)
        runBlocking {
            val k = app.ledger.known()
            suspend fun credit(rupees: String, category: String, merchant: String = "", date: LocalDate = first) = app.ledger.save(Target.Manual, EntryForm(amount = rupees, date = date, merchant = merchant, direction = "credit",
                categoryId = k.categories.first { it.name == category }.id, methodId = k.methods.first().id), evenIfDuplicate = true)
            credit("299", "Refunds", "Myntra"); credit("1299", "Shopping", "Amazon"); credit("250", "Refunds", "Ajio", first.minusMonths(1)); credit("75", "Cashback")
        }
        val before = shortTitleOf(Period.Month(YearMonth.now().minusMonths(1)))
        fun tapSum(name: String) = ui.onAllNodes(hasText(name) and hasClickAction()).onFirst().performClick().also { ui.waitForIdle() }
        main {
            scrollTo("Refunds"); tapSum("Refunds"); see("₹1,598.00"); see("2 entries"); back(it); see("Recently saved")
            tab("Stats")
            see("2 entries · ₹1,348.00 more than in $before")
            tapSum("Refunds"); see("Refunds"); see("₹1,598.00"); see("2 entries"); see("Money back from a shop")
            picture("entries-refunds")
            back(it); see("Last six months")
            tapSum("Income"); see("₹82,000.00"); see("1 entry"); back(it)
            tapSum("Spent"); see("₹22,699.00"); see("6 entries"); back(it)
            scrollTo("Spent after refunds"); tapSum("Spent after refunds and cashback"); see("₹21,026.00"); see("9 entries"); back(it)
            scrollTo("Every month"); ui.onAllNodes(hasText("Netflix") and hasClickAction()).onLast().performScrollTo().performClick()     // it is one of the top merchants too
            see("All months"); see("7 entries"); see("₹4,543.00")
            picture("entries-all-months")
            tap("Show by month"); see("₹649.00"); back(it); see("Every month")         // where you were, not the top of the page
            tab("Home"); tab("Stats"); see("Last six months")
            tab("Entries"); see("Not counted: card bills and transfers"); tapSum("Not counted: card bills and transfers, ₹20,000.00 out")
            see("Card bills and transfers"); see("₹20,000.00 out"); see("1 entry")
            back(it); see("Spent ₹22,699.00"); back(it); see("Recently saved")
        }
    }

    @Test fun statsWithNothingInThem() = main {
        tab("Stats")
        see("Nothing spent in this time."); see("Set a budget")
        picture("stats-empty")
        scrollTo("Set a budget"); tap("Set a budget")
        see("Everything"); tap("Everything")
        see("Everything in a month")
        ui.onNode(hasSetTextAction()).performTextInput("20000"); tap("Save")
        see("₹20,000.00")
        picture("budgets")
        back(it); see("₹20,000.00 left")
    }

    @Test fun filtersAndLongPress() {
        someMonths()
        main {
            tab("Entries")
            see("8 entries")
            ui.onAllNodes(hasText("Credit")).onFirst().performClick(); see("1 entry"); see("Received ₹82,000.00")
            tap("Debit"); see("7 entries")
            ui.onNode(hasText("Category") and hasClickAction()).performScrollTo().performClick()
            see("All categories")
            picture("filter-menu")
            ui.onNodeWithText("Other").performClick()
            see("1 entry"); see("Spent ₹649.00")
            tap("Clear"); see("8 entries")
            ui.onNode(hasText("Payment method") and hasClickAction()).performScrollTo().performClick()
            see("No payment method"); ui.onAllNodesWithText("HDFC UPI").onLast().performClick()
            see("4 entries")
            tab("Entries"); see("8 entries")
            ui.onNodeWithText("Search all months").performTextInput("649"); see("7 entries")
            ui.onNodeWithText("649").performTextReplacement("Apollo"); see("1 entry")
            ui.onNode(hasText("Apollo") and hasClickAction() and !hasSetTextAction()).performTouchInput { longClick() }
            see("Delete ₹1,500.00 at Apollo?"); tap("Delete")
            see("Nothing found.")
        }
        assertTrue(everything().none { it.merchant == "Apollo" })
    }

    @Test fun manageTheLists() {
        someMonths()
        main {
            settings()
            see("Off. Entries are only on this phone")
            picture("settings")
            tap("Categories"); see("Transfer category")
            tap("Other"); see("Edit category")
            ui.onNode(hasSetTextAction()).performTextReplacement("groceries"); see("There is one with this name")
            ui.onNode(hasSetTextAction()).performTextReplacement("Fun"); tap("Save"); see("Fun")
            picture("categories-page")
            tap("Bills"); see("Edit category"); tap("Delete"); see("Delete Bills? 7 entries will have no category."); ui.onAllNodesWithText("Delete").onLast().performClick()
            until("still there") { !has("Bills") }
            back(it); see("Learned rules"); tap("Learned rules"); see("mr rao"); see("Deleted category")
            picture("rules")
            tap("netflix"); see("Fun"); tap("Groceries"); see("Learned rules")
            until("no change") { runBlocking { app.ledger.lists() }.let { l -> l.known.category(l.rules.first { it.merchantKey == "netflix" }.categoryId)?.name } == "Groceries" }
            back(it); see("Payment methods"); tap("Payment methods")
            see("Credit card · SBI · ••1046 · default")
            tap("HDFC UPI"); see("Delete"); tap("Delete"); see("Delete HDFC UPI?"); ui.onAllNodesWithText("Delete").onLast().performClick()
            until("still there") { !has("HDFC UPI") }
            tap("+ Add payment method"); see("New payment method")
            ui.onNodeWithText("Name").performTextInput("Wallet"); tap("Save"); see("Wallet")
        }
        val known = runBlocking { app.ledger.known() }
        assertEquals(listOf(true, false), listOf("Fun", "Bills").map { name -> known.categories.any { it.name == name } })
        assertEquals(setOf("SBI Credit Card", "Wallet"), known.methods.map { it.name }.toSet())
    }

    @Test fun refundsAndWhatTheBankSays() {
        val day = LocalDate.now().format(DateTimeFormatter.ofPattern("dd-MM-yy"))
        runBlocking {
            for ((sms, category) in listOf(
                "Rs.8000.00 debited from HDFC Bank A/c XX4321 on $day to VPA stays@okaxis (UPI 612345670001). Avl bal INR 12,000.00" to "Travel",
                "Rs.3000.00 refunded to HDFC Bank A/c XX4321 on $day by VPA stays@okaxis (UPI 612345670001)" to "Travel",
                "Rs.799.00 spent on your SBI Credit Card ending 1046 at MYNTRA on $day." to "Shopping",
                "Refund of Rs.799.00 from MYNTRA has been credited to your SBI Credit Card ending 1046 on $day." to "Refunds",
            )) { app.ledger.saveAsShown(waiting(sms).id, app.ledger.category(category, "expense")); Thread.sleep(5) }
        }
        main {
            tab("Entries")
            see("₹3,000.00 refunded"); see("For ₹8,000.00 on"); see("Fully refunded"); see("For ₹799.00 on")
            picture("refunds")
            tab("Accounts"); see("₹15,000.00")
            tap("HDFC Account ••4321"); see("From the bank's message of ${shortDate(LocalDate.now())}")
            picture("balance-from-sms")
        }
    }

    /** A phone that has been in use since an earlier version: the longer list, and entries as that version read them. */
    private fun fromBefore() = runBlocking {
        fun category(name: String) = """{"id":"${stableId("local:cat:$name")}","name":"$name","kind":"expense"}"""
        app.backup.import("""{"tables":{
            "payment_methods":[{"id":"hdfc","name":"HDFC Account ••4321","type":"bank_account","bank":"HDFC","last4":"4321"},{"id":"savings","name":"Savings","type":"bank_account"}],
            "categories":[${listOf("Bills & utilities", "Entertainment", "Fuel", "Rent").joinToString { category(it) }}],
            "transactions":[
              {"id":"rent","amount":18000,"direction":"debit","occurred_on":"2026-10-01","merchant":"Mr Rao","merchant_key":"mr rao","category_id":"${stableId("local:cat:Rent")}"},
              {"id":"person","amount":4000,"direction":"credit","occurred_on":"2026-10-21","merchant":"VPA meera9@okicici (UPI 612345670002)","merchant_key":"vpa meera9","category_id":"${stableId("local:cat:Salary")}",
               "payment_method_id":"hdfc","source":"sms","raw_sms":"Rs.4000.00 credited to HDFC Bank A/c XX4321 on 21-10-26 from VPA meera9@okicici (UPI 612345670002)"},
              {"id":"shop","amount":99,"direction":"debit","occurred_on":"2026-10-22","merchant":"ZEPTO MARKETPLACE PVT LTD","merchant_key":"zepto marketplace",
               "source":"sms","raw_sms":"Rs.99.00 spent on your SBI Credit Card ending 1046 at ZEPTO MARKETPLACE PVT LTD on 22/10/26."},
              {"id":"named","amount":250,"direction":"debit","occurred_on":"2026-10-20","merchant":"Ravi, tent","merchant_key":"ravi tent","category_id":"${stableId("local:cat:Shopping")}",
               "source":"sms","raw_sms":"Sent Rs.250.00 from HDFC Bank A/c XX4321 on 20-10-26 to VPA ravi77@okaxis (UPI 612345670001). Not you? Call 18002586161"}]}}""")
    }

    @Test fun offersTheShorterList() {
        fromBefore()
        main {
            see("8 for spending instead of 10"); see("Bills with Bills & utilities, Rent"); see("Other with Entertainment")
            picture("shorter-list")
            tap("Use it"); see("You have the shorter list")
            until("still offered") { !has("Use it") }
            assertEquals(listOf("Bills", listOf("rent")), runBlocking { app.ledger.entry("rent")!!.let { listOf(app.ledger.known().category(it.categoryId)?.name, it.tags) } })
            tap("Undo"); see("Keep mine"); tap("Keep mine")
            until("still offered") { !has("Use it") }
            settings(); tap("Categories"); see("Use it"); tap("Use it"); see("You have the shorter list")
            until("still there") { !has("Fuel") }
        }
    }

    @Test fun improvesSavedEntriesAndMergesAccounts() {
        fromBefore()
        main {
            settings(); scrollTo("Improve saved entries"); tap("Improve saved entries")
            see("Change 3 entries"); see("Salary → From people"); see("meera9@okicici"); see("Add the payment number to 1 entry")
            picture("improve")
            row("ZEPTO MARKETPLACE").performClick(); tap("Change 2 entries")
            see("Changed 2 entries")
            val after = everything().associateBy { it.id }
            assertEquals(listOf("meera9@okicici", "612345670002"), after.getValue("person").let { listOf(it.merchant, it.refNo) })
            assertEquals(listOf("Ravi, tent", "612345670001"), after.getValue("named").let { listOf(it.merchant, it.refNo) })
            assertEquals("unticked", "ZEPTO MARKETPLACE PVT LTD", after.getValue("shop").merchant)

            back(it)
            tab("Accounts"); tap("HDFC Account ••4321"); scrollTo("Merge into…"); tap("Merge into…")
            see("Merge HDFC Account ••4321 into")
            picture("merge")
            tap("Savings"); see("is part of Savings now")
            until("not merged") { everything().first { it.id == "person" }.paymentMethodId == "savings" }
            see("4321")
        }
    }

    @Test fun preferencesAndTester() = main {
        settings()
        scrollTo("Keep the original SMS"); ui.onNode(isToggleable() and hasText("Keep the original SMS with each entry")).performClick()
        until("no change") { !runBlocking { app.ledger.lists() }.keepSms }
        scrollTo("Test an SMS"); tap("Test an SMS")
        see("Nothing is saved.")
        ui.onNode(hasSetTextAction()).performTextInput(ZEPTO)
        see("Asks you about it"); see("₹1,002.00"); see("Groceries (built-in)"); see("2026-10-26|1002.00|1046|zepto")
        picture("tester")
        ui.onNode(hasSetTextAction()).performTextReplacement("123456 is your OTP for txn of Rs.500.00")
        see("Ignored: ")
    }

    @Test fun backUpAndRestore() {
        val to = File(app.cacheDir, "backup.json")
        fun choose(at: ActivityScenario<MainActivity>, button: String, action: String) {
            shadowOf(app).run { while (nextStartedActivity != null) Unit }
            scrollTo(button); tap(button)
            until("asks for a file") { shadowOf(app).peekNextStartedActivityForResult() != null }
            val asked = shadowOf(app).nextStartedActivityForResult
            assertEquals(action, asked.intent.action)
            at.onActivity { shadowOf(it).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(Uri.fromFile(to))) }
        }
        fun says(text: String) = until("does not say \"$text\" but \"${ShadowToast.getTextOfLatestToast()}\"") { ShadowToast.getTextOfLatestToast() == text }
        someMonths()
        val before = everything().size
        main {
            settings()
            choose(it, "Back up", Intent.ACTION_CREATE_DOCUMENT); says("Backup saved")
            runBlocking { everything().filter { it.merchant == "Zepto" }.forEach { app.ledger.delete(it.id) }; app.replica.forget() }
            choose(it, "Restore", Intent.ACTION_OPEN_DOCUMENT); says("Added $before entries")
            assertEquals(before, everything().size)
            choose(it, "Restore", Intent.ACTION_OPEN_DOCUMENT); says("Added 0 entries, $before already here")
            scrollTo("This month"); picture("export")
            choose(it, "Export CSV", Intent.ACTION_CREATE_DOCUMENT); says("CSV saved")
            assertEquals("this month", 9, to.readLines().size)
            scrollTo("Everything"); tap("Everything")
            choose(it, "Export CSV", Intent.ACTION_CREATE_DOCUMENT); says("CSV saved")
            until("not all of them") { to.readLines().size == before + 1 }
            assertEquals("Excel needs it to read ₹", "\uFEFFDate,Type,", to.readText().take(11))
            choose(it, "Restore", Intent.ACTION_OPEN_DOCUMENT); says("This file is not a backup from this app")
        }
    }

    @Test fun connectSignInAndSync() {
        val server = FakeSupabase()
        app.http = server
        runBlocking { app.ledger.saveAsShown(waiting(ZEPTO).id, null) }
        main {
            settings(); tap("Sync with your other devices")
            see("Connect to your project")
            picture("connect")
            ui.onNodeWithText("Project URL").performTextInput("$PROJECT/")
            ui.onNodeWithText("Public key").performTextInput("sb_secret_oops")
            tap("Connect"); see("secret")
            assertTrue("it never leaves the phone", server.calls.isEmpty())
            ui.onNodeWithText("Public key").performTextReplacement(PUBLIC_KEY)
            server.offline = true
            tap("Connect"); see("Could not reach $PROJECT."); tap("Go back")
            server.offline = false
            tap("Connect"); see("Sign in to sync")
            ui.onNodeWithText("Email").performTextInput("me@example.com"); tap("Send code")
            see("A code was sent to me@example.com.")
            ui.onNodeWithText("Code").performTextInput("000000"); tap("Sign in"); see("Token has expired or is invalid")
            ui.onNodeWithText("Code").performTextReplacement(server.code)
            picture("sign-in")
            tap("Sign in")
            see("Signed in as me@example.com"); see("Up to date"); see("0 changes to send")
            picture("synced")
            assertEquals(listOf("Zepto"), server.live("transactions").map { it.getString("merchant") })
            val jobs = app.getSystemService(JobScheduler::class.java)
            jobs.cancelAll()
            runBlocking { app.ledger.save(Target.Manual, EntryForm(amount = "20", date = LocalDate.now(), merchant = "Tea")) }
            until("a change is not sent by itself") { jobs.allPendingJobs.size == 1 }
            see("1 change to send")
            tap("Sync now"); see("0 changes to send")
            until("the sync does not end") { app.syncer.state.value.status == SyncStatus.Done }     // until then it takes along what is saved meanwhile
            assertEquals(2, server.live("transactions").size)
            runBlocking { app.ledger.save(Target.Manual, EntryForm(amount = "30", date = LocalDate.now(), merchant = "Bun")) }
            see("1 change to send")
            tap("Sign out"); see("This clears the entries on this phone"); see("1 change not synced yet will be lost.")
            ui.onAllNodesWithText("Sign out").onLast().performClick()
            see("Sign in to sync")
        }
        assertTrue(everything().isEmpty())
        assertEquals("the account keeps them", 2, server.live("transactions").size)
    }

    @Test fun theBannerTellsAboutTheBudget() {
        runBlocking { app.ledger.setBudget("all", 1000_00) }
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yy"))
        receive(ZEPTO.replace("26/10/26", today))
        press("Save")
        until("no change") { everything().isNotEmpty() }
        until("says nothing about it") { banner()?.extras?.getString("android.text") == "Groceries · SBI Credit Card · ₹2.00 over the month's budget" }
    }

    @Test fun pasteSeveralSms() {
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("sms", "$ZEPTO\n\n$CHAI"))
        ActivityScenario.launch(MainActivity::class.java).use {
            see("Paste SMS")
            tap("Paste SMS")
            see("To review (2)")
        }
    }

    @Test fun explainsTheSmsLockBeforeAndroidRefuses() {
        shadowOf(app).denyPermissions(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, app.packageName, app.packageName)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            see("Cannot see bank SMS")
            tap("Allow SMS")
            scenario.onActivity { it.onRequestPermissionsResult(shadowOf(it).lastRequestedPermission.requestCode, shadowOf(it).lastRequestedPermission.requestedPermissions, intArrayOf(-1, -1)) }
            see("Allow restricted settings")
            see("Open App info")
            picture("locked")
            shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED).moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            until("no change") { ui.onAllNodesWithText("Finish setting up").fetchSemanticsNodes().isEmpty() }
        }
    }

    // ---- The banner --------------------------------------------------------------------------

    private fun banner() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.lastOrNull()
    private fun receive(sms: String) = runBlocking { handleSms(app, "VM-SBICRD", sms, bannerAfter = 0.milliseconds) }
    private fun press(button: String) {
        val action = banner()!!.actions.first { it.title == button }
        assertTrue("needs the phone unlocked", action.isAuthenticationRequired)
        action.actionIntent.send()
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test fun oneTapOnTheBannerSaves() {
        receive(ZEPTO)
        assertEquals(listOf("Save", "Change"), banner()!!.actions.map { it.title })
        press("Save")
        until("no change") { entries().isNotEmpty() && banner()?.extras?.getString("android.title")?.startsWith("Saved") == true }
        assertEquals("Groceries · SBI Credit Card", banner()!!.extras.getString("android.text"))
    }

    @Test fun theBannerComesAfterTheOneOfTheMessagesApp() {
        fun quiet() = banner()?.let { NotificationCompat.getGroupAlertBehavior(it) == NotificationCompat.GROUP_ALERT_SUMMARY }
        fun receiveQuietly() = runBlocking { handleSms(app, "VM-SBICRD", ZEPTO, bannerAfter = 500.milliseconds) }
        receiveQuietly()
        assertEquals("in the list at once, with its buttons", listOf("Save", "Change"), banner()!!.actions.map { it.title })
        assertEquals(true, quiet())
        until("no banner") { quiet() == false }

        ReviewNotifier(app).cancel(1)
        receiveQuietly()
        ReviewNotifier(app).cancel(2)
        Thread.sleep(800)
        assertNull("not again after it was swiped away", banner())
    }

    @Test fun theBannerOffersCategoriesForANewMerchant() {
        receive(CHAI)
        assertEquals(listOf("Groceries", "Food & dining", "Choose…"), banner()!!.actions.map { it.title })
        press("Food & dining")
        until("no change") { entries().isNotEmpty() }
        assertEquals(listOf("Food & dining", "HDFC Credit Card ••4321"), names(entries().single()))
    }

    @Test fun theBannerDoesNotSaveADuplicateInOneTap() {
        receive(ZEPTO)
        val first = banner()!!
        receive(ZEPTO)
        assertEquals(listOf("Check"), banner()!!.actions.map { it.title })
        first.actions.first { it.title == "Save" }.actionIntent.send()
        until("no change") { entries().isNotEmpty() }
        assertEquals(1, entries().size)
    }

    @Test fun aSharedSmsOpensItsCard() {
        val share = Intent(app, ShareActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, ZEPTO)
        ActivityScenario.launch<ShareActivity>(share).use {
            until("no change") { shadowOf(app).peekNextStartedActivity()?.data != null }
            assertEquals("expenses:waiting/1", shadowOf(app).nextStartedActivity.dataString)
        }
        assertTrue("nothing saved yet", entries().isEmpty())
    }

    // ---- Receipts shared as images ---------------------------------------------------

    private fun receiptLines(name: String, amount: String = "₹130", utr: String = "612345678901", status: String = "Transaction Successful") = listOf(
        TextLine(status, 205, 31, 700, 80), TextLine("07:12 pm on 14 Nov 2026", 205, 90, 620, 125), TextLine("Paid to", 67, 217, 200, 260),
        TextLine(name, 226, 322, 600, 370), TextLine(amount, 1100, 322, 1204, 370), TextLine("Payment Details", 181, 536, 480, 580),
        TextLine("Message", 67, 638, 210, 675), TextLine("Green tea", 67, 696, 250, 740), TextLine("Debited from", 67, 938, 280, 975),
        TextLine("412345XXXXXXXX46", 226, 1013, 690, 1060), TextLine(amount, 1104, 1013, 1204, 1060), TextLine("UTR: $utr", 226, 1108, 630, 1150))

    private fun image(name: String) = Uri.parse("content://upi.app/$name")

    /** Shares images from another app, and gives the address of what opened, if anything did. */
    private fun shareImages(vararg images: Pair<Uri, List<TextLine>?>, type: String = "image/jpeg"): String? {
        var closed = 0
        app.reader = object : ImageReader {
            override suspend fun read(image: Uri) = ImageText(1272, images.first { it.first == image }.second ?: throw IOException("gone"))
            override fun close() { closed++ }
        }
        val uris = images.map { it.first }
        val share = Intent(app, ShareActivity::class.java).setType(type).putExtra(Intent.EXTRA_TEXT, "Paid with my UPI app. Get it too!")
        if (uris.size == 1) share.setAction(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        else share.setAction(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        ActivityScenario.launch<ShareActivity>(share).use { shared ->
            var done = false
            until("still reading") { shared.state == Lifecycle.State.DESTROYED || run { shared.onActivity { done = it.isFinishing }; done } }
        }
        assertEquals("the reader stays in memory", 1, closed)
        return shadowOf(app).nextStartedActivity?.let { it.dataString ?: it.component!!.className }
    }
    private fun stillWaiting() = runBlocking { app.ledger.home().waiting }

    @Test fun aSharedReceiptOpensItsCard() {
        assertEquals("expenses:waiting/1", shareImages(image("1") to receiptLines("Mr. Sharma")))
        assertTrue("nothing saved yet", entries().isEmpty())
        card(Target.Waiting(1)).use {
            see("Mr. Sharma")
            see("Green tea")
            see("Show what the receipt says")
            picture("receipt")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        assertEquals(listOf("Mr. Sharma", 130_00L, "Green tea"), entries().single().let { listOf(it.merchant, it.amountPaise, it.notes) })
    }

    private val googlePay = listOf(
        TextLine("From asha rao", 440, 460, 830, 505), TextLine("+91 ••••• •3456", 500, 530, 770, 565), TextLine("₹120", 487, 644, 783, 764), TextLine("Completed", 565, 850, 772, 895),
        TextLine("14 Nov 2026, 7:12 pm", 455, 980, 818, 1015), TextLine("HDFC Bank 4321", 294, 1185, 630, 1225), TextLine("UPI reference number", 114, 1355, 520, 1395), TextLine("612345678901", 114, 1420, 366, 1455))

    @Test fun aSharedGooglePayReceiptOpensItsCard() {
        assertEquals("expenses:waiting/1", shareImages(image("1") to googlePay))
        card(Target.Waiting(1)).use {
            see("asha rao")
            see("Show what the receipt says")
            picture("receipt-google-pay")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        assertEquals(listOf("asha rao", 120_00L, "credit"), entries().single().let { listOf(it.merchant, it.amountPaise, it.direction) })
    }

    @Test fun anImageThatIsSharedAsAnyFile() {
        val image = Uri.parse("content://media/external/images/media/7")
        Robolectric.buildContentProvider(Gallery::class.java).create("media")
        assertEquals("expenses:waiting/1", shareImages(image to googlePay, type = "*/*"))
        assertEquals("asha rao", stillWaiting().single().draft.sms.merchant)
    }

    @Test fun severalReceiptsWaitTogether() {
        val opened = shareImages(image("1") to receiptLines("Mr. Sharma"), image("2") to receiptLines("Asha Rao", utr = "612345678902"), image("3") to null)
        assertEquals(MainActivity::class.java.name, opened)
        assertEquals(setOf("Mr. Sharma", "Asha Rao"), stillWaiting().map { it.draft.sms.merchant }.toSet())
        assertEquals("No payment in 1 of 3 images", ShadowToast.getTextOfLatestToast())
    }

    @Test fun anImageWithoutAPaymentSaysWhy() {
        assertNull(shareImages(image("1") to receiptLines("Mr. Sharma", status = "Transaction Failed")))
        assertEquals("Not added: this payment did not go through", ShadowToast.getTextOfLatestToast())
        assertNull(shareImages(image("2") to null))
        assertEquals("This image could not be opened", ShadowToast.getTextOfLatestToast())
        assertTrue(stillWaiting().isEmpty())
    }
}
