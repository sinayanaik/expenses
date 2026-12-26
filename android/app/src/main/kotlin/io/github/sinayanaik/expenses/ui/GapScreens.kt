package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.sinayanaik.expenses.CardPlace
import io.github.sinayanaik.expenses.core.CardState
import io.github.sinayanaik.expenses.core.CardTotals
import io.github.sinayanaik.expenses.core.Charge
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Money
import io.github.sinayanaik.expenses.core.Reason
import io.github.sinayanaik.expenses.core.ReasonType
import io.github.sinayanaik.expenses.core.isRecent
import io.github.sinayanaik.expenses.core.percentOf
import io.github.sinayanaik.expenses.core.rupees
import java.time.LocalDate
import kotlin.math.abs

// What is not accounted for on a card bill: how much, what it may be, and what puts it right. The web app's js/ui/gaps.js.
// Nothing here changes by itself. Each button is one step.

private const val NOT_ACCOUNTED = "Not accounted for"
private const val MORE_THAN_BILLS = "more in the app than on the bills"

private fun nameOf(t: Money) = "${t.merchant ?: "No name"}, ${shortDate(t.date)}"
private fun between(a: LocalDate, b: LocalDate) = if (a == b) "on ${shortDate(a)}" else "between ${shortDate(a)} and ${shortDate(b)}"

/** Under a card in the list. */
@Composable
internal fun CardGap(c: CardState) {
    val text = if (c.missing > 0) "${rupees(c.missing)} not accounted for" else if (c.extra > 0) "Your entries have ${rupees(c.extra)} more than its bills" else return
    Text(text, style = MaterialTheme.typography.bodySmall, color = warningColor())
}

/** For all cards together. */
@Composable
internal fun GapLine(t: CardTotals, onClick: () -> Unit) = Card(onClick, Modifier.fillMaxWidth()) {
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(if (t.missing > 0) NOT_ACCOUNTED else "More in the app than on the bills", style = MaterialTheme.typography.titleMedium, color = warningColor())
            Note(listOfNotNull("in ${counted(t.gaps, "bill")}", "${rupees(t.extra)} $MORE_THAN_BILLS".takeIf { t.missing > 0 && t.extra > 0 }).joinToString(" · "))
        }
        Text(rupees(if (t.missing > 0) t.missing else t.extra), style = MaterialTheme.typography.titleMedium, color = warningColor())
        Arrow()
    }
}

/** One thing that it may be, and what puts it right. */
@Composable
private fun Why(label: String, note: String, paise: Long, button: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    Fact(label, rupees(abs(paise)), note = note)
    OutlinedButton(onClick, Modifier.align(Alignment.End)) { Text(button, color = MaterialTheme.colorScheme.primary) }
}

private fun sharedWith(c: CardState) = if (c.shares.isEmpty()) "" else " It can also be from ${c.shares.joinToString(" or ") { it.name }}, which has the same limit."

@Composable
private fun WhyOf(r: Reason, b: Due, c: CardState, known: Known, actions: CardActions) {
    val on = r.entry?.methodId?.let { known.method(it)?.name }
    val more = r.paise > 0
    val asks = (if (on != null) "Is on $on." else "Has no account.") + " Was it with this card?"
    val (label, note, button) = when (r.type) {
        ReasonType.WAITING -> Triple(counted(r.count, "payment"), "Not saved yet, under To review.", "See ${if (r.count == 1) "it" else "them"}")
        ReasonType.DELETED -> Triple(nameOf(r.entry!!), "You deleted it.", "Bring back")
        ReasonType.ELSEWHERE -> Triple(if (more) nameOf(r.entry!!) else "Paid on ${shortDate(r.entry!!.date)}", asks, "Move here")
        ReasonType.NOWHERE -> Triple(nameOf(r.entry!!), asks, "Move here")
        ReasonType.LIMIT -> Triple("${if (more) "Spent" else "Came back"} ${between(r.from!!, r.to!!)}", "The limit went ${if (more) "down" else "up"} by this, and no entry says why.${sharedWith(c)}", "Add")
        ReasonType.CHARGES -> Triple("Interest, fees and tax", when (r.charge) {
            Charge.LATE -> "The bill before was paid late."
            Charge.PART -> "The bill before was not paid in full."
            else -> "Tax on the interest of what is on EMI."
        } + " Your statement has the exact sums.", "Save as fees")
        ReasonType.TWICE -> Triple(nameOf(r.entry!!), "Is here twice, also on ${shortDate(r.other!!.date)}.", "Delete one")
        ReasonType.SENT -> Triple("Paid on ${shortDate(r.entry!!.date)}", "${on?.let { "From $it. " }.orEmpty()}Was it for this card?", "Yes")
        ReasonType.REFUND -> Triple(nameOf(r.entry!!), "Cost exactly this much. Did the money come back?", "Add refund")
    }
    Why(label, note, r.paise, button) { actions.fix(b, r) }
}

/** On the page of a bill. */
@Composable
internal fun GapSection(b: Due, c: CardState, known: Known, actions: CardActions) {
    val g = b.gap ?: return
    val k = b.check ?: return
    val bill = b.totalPaise ?: return
    val made = b.made ?: return
    val more = g.paise > 0
    val size = abs(g.paise)
    Section(if (more) NOT_ACCOUNTED else "More than the bill", rupees(size)) {
        if (g.ok) {
            Note("You left it as it is.")
            OutlinedButton({ actions.leaveGaps(listOf(b), false) }) { Text("Count it again", color = MaterialTheme.colorScheme.primary) }
            return@Section
        }
        if (more && k.expected >= 0 && bill > 0) {
            Bar(k.expected.toFloat() / bill)
            Note("Your entries say ${rupees(k.expected)} of ${rupees(bill)}, ${k.expected * 100 / bill}%.")
        }
        if (!more) Note("The bill is ${rupees(bill)}. Your entries say ${rupees(k.expected)}.")
        if (g.from < k.from) Note("Nobody told how much the bill before was. So it can be from any day since ${shortDate(g.from)}.")
        if (g.reasons.isNotEmpty()) Text("What it may be", style = MaterialTheme.typography.titleSmall)
        else Note(if (more) "No message and no entry says what it is. The statement of your bank lists every purchase and fee." else "Is a refund, cashback or payment missing, or a purchase here that is not from this card?")
        for (r in g.reasons) WhyOf(r, b, c, known, actions)
        if (more && g.rest > 0 && g.reasons.any { it.type != ReasonType.NOWHERE }) Fact("Nobody knows", rupees(g.rest), strong = true)
        val rest = if (g.rest > 0) g.rest else size
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ actions.addMissing(b.cardId!!, if (more) rest else -size, made) }) { Text(if (more) "Add what is missing" else "Add what came back") }
            if (more && g.reasons.none { it.type == ReasonType.CHARGES }) OutlinedButton({ actions.saveFees(b, rest) }) { Text("${rupees(rest)} is fees", color = MaterialTheme.colorScheme.primary) }
            if (more) OutlinedButton({ actions.scanFrom(g.from) }) { Text("Look in old SMS", color = MaterialTheme.colorScheme.primary) }
            OutlinedButton({ actions.leaveGaps(listOf(b), true) }) { Text("Leave it", color = MaterialTheme.colorScheme.primary) }
        }
    }
}

/** A bill with nothing before it. */
@Composable
internal fun FirstBillLines(b: Due, c: CardState, actions: CardActions) {
    val f = b.first
    val made = b.made
    val bill = b.totalPaise
    if (f == null || made == null || bill == null) return Note("There is nothing to compare it with yet. The next bill is compared with this one.")
    Fact("Your entries from ${shortDate(f.from)} to ${shortDate(made)}", rupees(f.paise))
    if (bill > f.paise) Fact("From before, or not in the app", rupees(bill - f.paise))
    Note("Enter the bill before this one, also when it was ₹0. Then the app can say what is missing.")
    OutlinedButton({ actions.enterBill(c, made = f.from.minusDays(1)) }) { Text("Enter the bill before", color = MaterialTheme.colorScheme.primary) }
}

/** On the page of a card: what the limit says since its last bill. */
@Composable
internal fun SinceJumps(c: CardState, actions: CardActions) {
    for (j in c.jumps) Why("Spent ${between(j.from, j.to)}", "The limit went down by this, and no entry says why.${sharedWith(c)}", j.paise, "Add") { actions.addMissing(c.card.id!!, j.paise, j.to) }
}

/** Every bill that is off, the newest first. */
@Composable
internal fun GapPage(cards: List<CardState>, actions: CardActions) {
    val today = LocalDate.now()
    val (left, open) = cards.filterNot { it.card.archived }.flatMap { c -> c.bills.filter { it.gap != null && isRecent(it.made!!, today) }.map { it to c } }
        .sortedWith(compareByDescending<Pair<Due, CardState>> { it.first.made }.thenBy { it.second.card.name.lowercase() }).partition { it.first.gap!!.ok }
    var showLeft by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "open") {
            Section("In the last 12 months") {
                Note("What the bills say, and your entries do not. It is not counted as spent until you add it.")
                if (open.isEmpty()) Text("Every bill adds up.")
                for ((b, c) in open) GapOf(b, c, actions)
                if (open.size > 1) OutlinedButton({ actions.leaveGaps(open.map { it.first }, true) }) { Text("Leave all as they are", color = MaterialTheme.colorScheme.primary) }
            }
        }
        if (left.isNotEmpty()) item(key = "left") {
            TextButton({ showLeft = !showLeft }) { Text(if (showLeft) "Hide what you left" else "Show ${left.size} left as they are") }
            if (showLeft) Section("Left as they are") { for ((b, c) in left) GapOf(b, c, actions) }
        }
    }
}

@Composable
private fun ColumnScope.GapOf(b: Due, c: CardState, actions: CardActions) {
    val g = b.gap!!
    Fact(c.card.name, rupees(abs(g.paise)), color = if (g.paise < 0) creditColor() else MaterialTheme.colorScheme.onSurface,
        note = listOfNotNull("Bill of ${shortDate(b.made!!)}", counted(g.reasons.size, "hint").takeIf { !g.ok && g.reasons.isNotEmpty() }, "more in the app than on the bill".takeIf { g.paise < 0 }).joinToString(" · ")) { actions.openCards(CardPlace(c.card.id, b.reminder.id)) }
}
