package io.github.sinayanaik.expenses

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.sms.LastSms
import io.github.sinayanaik.expenses.ui.shortDate
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.sms.handleSms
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
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.milliseconds

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."
private const val CHAI = "Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26."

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
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before fun allowEverything() = shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, "android.permission.POST_NOTIFICATIONS")

    private fun card(target: Target, chooseCategory: Boolean = false) =
        ActivityScenario.launch<ReviewActivity>(ReviewActivity.intent(app, target, chooseCategory))
    private fun waiting(sms: String) = runBlocking { app.ledger.addWaiting(sms) }
    private fun entries(): List<TransactionRow> = runBlocking { app.ledger.home().recent }
    private fun names(row: TransactionRow) = runBlocking { app.ledger.known() }.let { listOf(it.category(row.categoryId)?.name, it.methodName(row.paymentMethodId)) }

    private fun tap(text: String) { ui.onNodeWithText(text).performClick(); ui.waitForIdle() }
    private fun scrollAndTap(text: String) { ui.onNodeWithText(text).performScrollTo().performClick(); ui.waitForIdle() }
    /** The database works on other threads and hands its answers to the main one, which only runs here when told to. */
    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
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
            ui.onNode(hasText("chai & snacks") and androidx.compose.ui.test.hasSetTextAction()).performImeAction()
            see("Check this payment")
            tap("Save")
            until("no change") { entries().isNotEmpty() }
        }
        assertEquals("chai & snacks", names(entries().single()).first())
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
            ui.onAllNodesWithContentDescription("Tick ₹1,002.00 at ZEPTO").onFirst().performClick()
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

    @Test fun scanAgain() {
        inbox(zepto(3), chai(60, 2), Triple("AX-ODDBNK", 1, "Rs 350 moved from your wallet of plenty."))
        scan().use {
            see("2 payments, all new.")
            tap("Scan"); see("2 payments. You already have them all.")
            tap("Rs 350 moved from your wallet of plenty.")
            until("opens it") { shadowOf(app).nextStartedActivity?.dataString == "expenses:waiting/3" }
            tap("Scan"); see("You already have them all.")
            assertTrue("added by hand", ui.onAllNodesWithText("Left out", substring = true).fetchSemanticsNodes().isEmpty())
            tap("Check 3 payments")
            tap("Skip 1"); see("Skip 1 ticked payment without saving?"); tap("Skip")
            see("0 of 2 ticked")
            it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
            see("Scan old SMS"); tap("Scan old SMS")
            see("Bring back skipped"); ui.onNode(isToggleable() and hasAnySibling(hasText("Bring back skipped and deleted ones"))).performClick()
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
            see("Spent ₹1,254.50 · Received ₹500.00"); see("3 entries"); see("+₹500.00")
            picture("entries")
            ui.onNodeWithContentDescription("Previous month").performClick()
            see("Spent ₹99.00 · Received ₹0.00"); see("1 entry")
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
}
