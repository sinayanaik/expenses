package io.github.sinayanaik.expenses.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.Access
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.Screen
import io.github.sinayanaik.expenses.core.EVERYTHING
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.Flows
import io.github.sinayanaik.expenses.core.Kind
import io.github.sinayanaik.expenses.core.Level
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.headline
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.totalOf
import io.github.sinayanaik.expenses.data.Home
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.data.ThisMonth
import io.github.sinayanaik.expenses.doubt
import io.github.sinayanaik.expenses.sms.LastSms
import java.time.LocalDate

private const val FIRST = 3                                      // the rest is one tap away

interface HomeActions {
    fun allowSms()
    fun allowNotifications()
    fun openAppInfo()
    fun paste()
    fun edit(target: Target, chooseCategory: Boolean = false)
    fun go(screen: Screen)
    /** The entries behind a sum of this month. */
    fun see(filter: Filter)
    fun showSample()
    fun useShorterList()
    fun keepList()
    /** Whether it was saved. If not, what is missing opens. */
    suspend fun save(review: Review): Boolean
    suspend fun skip(review: Review): Boolean
}

@Composable
fun HomeScreen(home: Home?, access: Access, lastSms: LastSms?, version: String, actions: HomeActions, dues: DueActions, messages: @Composable () -> Unit = {}, tabs: @Composable () -> Unit = {}) = Scaffold(bottomBar = tabs, snackbarHost = messages) { inner ->
    LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Expenses", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                IconButton({ actions.go(Screen.Settings) }) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings") }
            }
        }
        if (!access.sms || !access.notifications) item { Setup(access, actions) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(actions::paste) { Text("Paste SMS") }
                OutlinedButton({ actions.edit(Target.Manual) }) { Text("+ Add manually", color = MaterialTheme.colorScheme.primary) }
                OutlinedButton({ actions.go(Screen.Scan) }) { Text("Scan old SMS", color = MaterialTheme.colorScheme.primary) }
            }
        }
        if (home == null) return@LazyColumn

        if (home.waiting.isNotEmpty()) {
            item { ListTitle("To review (${home.waiting.size})", if (home.waiting.size > 1) "Check all" else null) { actions.go(Screen.Check) } }
            items(home.waiting.take(FIRST), key = { "waiting ${it.id}" }) {
                ReviewSwipe(it, actions::save, actions::skip, Modifier.animateItem()) { modifier ->
                    Entry(it.title, "${details(it)} · ${shortDate(it.draft.date)}", modifier, note = it.doubt) { actions.edit(Target.Waiting(it.id)) }
                }
            }
            item { Note(SWIPE_HINT) }
        }
        val open = home.due.filter { it.isOpen }
        if (open.isNotEmpty()) {
            item { ListTitle("Coming up (${open.size})", if (open.size > FIRST) "See all" else null) { actions.go(Screen.Accounts) } }
            items(open.take(FIRST), key = { "due ${it.reminder.id}" }) { DueRow(it, dues, Modifier.animateItem()) }
            item { Note(DUE_HINT) }
        }
        if (home.offerShortList) item { ShorterList(home.known.categories, actions::useShorterList, actions::keepList) }
        if (home.month.sums != Flows() || home.month.budgets.isNotEmpty()) item { Month(home.month, actions::see) { actions.go(Screen.Stats) } }
        if (home.have != null || home.owe != null) item { Balances(home.have, home.owe, onHave = { actions.go(Screen.Accounts) }, onOwe = { actions.go(Screen.Cards) }) }
        item { ListTitle("Recently saved", if (home.recent.isNotEmpty()) "All entries" else null) { actions.go(Screen.Entries) } }
        if (home.recent.isEmpty()) item { Note("Nothing yet. A payment you save shows up here, and you can tap it to change it.") }
        items(home.recent, key = { "saved ${it.id}" }) {
            Entry(headline(it.amountPaise, it.direction, it.merchant), "${details(it, home.known)} · ${shortDate(LocalDate.parse(it.occurredOn))}") { actions.edit(Target.Saved(it.id)) }
        }
        item { SmsStatus(access, lastSms, version, actions) }
    }
}

@Composable
private fun Entry(title: String, details: String, modifier: Modifier = Modifier, note: String? = null, onClick: () -> Unit) = Card(onClick, modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Note(details)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/** Of the budgets, the one for everything and those that need care. */
@Composable
private fun Month(month: ThisMonth, onSee: (Filter) -> Unit, onClick: () -> Unit) = Card(onClick, Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Spent in ${shortTitleOf(Period.Month(month.month))}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(rupees(month.spentPaise), style = MaterialTheme.typography.titleMedium)
        }
        val s = month.sums
        for (kind in listOf(Kind.INCOME, Kind.PEOPLE, Kind.REFUND, Kind.CASHBACK)) totalOf(kind, s)?.takeIf { it > 0 }?.let { Fact(kind.label, "+${rupees(it)}", color = creditColor()) { onSee(Filter(kind = kind)) } }
        if (s.refund + s.cashback > 0) Fact(Kind.NET.label, rupees(s.net)) { onSee(Filter(kind = Kind.NET)) }
        for (b in month.budgets.filter { it.key == EVERYTHING || it.level != Level.FINE }) BudgetBar(b) { onSee(Filter(categoryId = b.key.takeIf { it != EVERYTHING }, kind = Kind.SPENT)) }
    }
}

/** What the accounts add up to, as far as you entered their balances. */
@Composable
private fun Balances(have: Long?, owe: Long?, onHave: () -> Unit, onOwe: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        if (have != null) Fact("Money you have", rupees(have), onClick = onHave)
        if (owe != null) Fact("You owe on cards", owedWords(owe), onClick = onOwe)
    }
}

/** With a way to the full list, where it is in sight however long the short list is. */
@Composable
private fun ListTitle(text: String, all: String?, onAll: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    if (all != null) TextButton(onAll) { Text(all) }
}

/** Shown only while something is missing. */
@Composable
private fun Setup(access: Access, actions: HomeActions) = Section("Finish setting up") {
    Permission(access.notifications, "Can show notifications", "Cannot show notifications", "Allow notifications", actions::allowNotifications)
    Permission(access.sms, "Can see bank SMS", "Cannot see bank SMS", "Allow SMS", actions::allowSms)
    if (access.locked) {
        Text("Android locks SMS access for apps from outside the Play Store. To unlock it, once:", Modifier.padding(top = 8.dp))
        Text("1. Tap Allow SMS. Android says access was denied: tap Close or OK. This makes the next step possible.")
        Text("2. Tap Open App info. Then tap ⋮ at the top right and Allow restricted settings.")
        Text("3. Come back and tap Allow SMS again. If nothing happens, tap Open App info, then Permissions, SMS, Allow.")
        Note("No ⋮? The page must be titled App info: if it says App permissions, go back one page. Advanced Protection also hides it.")
        Button(actions::openAppInfo) { Text("Open App info") }
    }
}

@Composable
private fun Permission(given: Boolean, yes: String, no: String, button: String, onAllow: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(if (given) "✓ $yes" else "✗ $no", Modifier.weight(1f))
    if (!given) Button(onAllow) { Text(button) }
}

@Composable
private fun SmsStatus(access: Access, last: LastSms?, version: String, actions: HomeActions) = Section("Bank SMS") {
    Text(if (last == null) "No SMS seen yet." else "Last SMS seen ${DateUtils.getRelativeTimeSpanString(last.at.toEpochMilli())}.\n${last.outcome}.")
    Note("If a bank message arrives and nothing changes here, open App info, then Battery, and allow background use. Xiaomi, Oppo, Vivo and Realme phones also have an Autostart switch.")
    if (access.notifications) {
        TextButton(actions::showSample, contentPadding = PaddingValues(0.dp)) { Text("Send a sample payment") }
        Note("It behaves like a real one, so skip or delete it afterwards.")
    }
    Note("Version $version")
}
