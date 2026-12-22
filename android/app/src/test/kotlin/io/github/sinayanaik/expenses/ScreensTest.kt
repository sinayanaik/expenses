package io.github.sinayanaik.expenses

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import io.github.sinayanaik.expenses.data.Target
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val ZEPTO = "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26."
private const val CHAI = "Rs.60.00 spent on your HDFC Bank Credit Card ending 4321 at CHAI POINT on 26/10/26."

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
    private fun receive(sms: String) = runBlocking { handleSms(app, "VM-SBICRD", sms, bannerAfter = Duration.ZERO) }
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
