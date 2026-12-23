package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sinayanaik.expenses.core.BudgetUse
import io.github.sinayanaik.expenses.core.Filter
import io.github.sinayanaik.expenses.core.MonthSum
import io.github.sinayanaik.expenses.core.NONE
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.Regular
import io.github.sinayanaik.expenses.core.Share
import io.github.sinayanaik.expenses.core.Stats
import io.github.sinayanaik.expenses.core.budgetUse
import io.github.sinayanaik.expenses.core.compactRupees
import io.github.sinayanaik.expenses.core.percentOf
import io.github.sinayanaik.expenses.core.regularPayments
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.stats
import io.github.sinayanaik.expenses.data.Entries
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Where the money went, in a month or a year. The web app's js/ui/stats.js, and more. */
@Composable
fun StatsScreen(entries: Entries?, period: Period, onPeriod: (Period) -> Unit, onSee: (Filter) -> Unit, onBudgets: () -> Unit, tabs: @Composable () -> Unit) = Scaffold(bottomBar = tabs) { inner ->
    Column(Modifier.padding(inner).fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            val month = (period as? Period.Month)?.month ?: YearMonth.now().let { if (it.year == (period as Period.Year).year) it else YearMonth.of(period.year, 12) }
            SegmentedButton(period is Period.Month, { onPeriod(Period.Month(month)) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Month") }
            SegmentedButton(period is Period.Year, { onPeriod(Period.Year(month.year)) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Year") }
        }
        PeriodBar(period, onPeriod)
        if (entries == null) return@Column
        val today = LocalDate.now()
        val s = remember(entries, period, today) { stats(entries.money, entries.known, period, today) }
        val budgets = remember(entries, period) { if (period is Period.Month) budgetUse(entries.budgets, entries.money, entries.known, period.month) else emptyList() }
        val regular = remember(entries, today) { regularPayments(entries.money, entries.known, today) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "sums") { Sums(s) }
            if (s.flows.people + s.flows.refund + s.flows.cashback > 0) item(key = "received") { Received(s) }
            item(key = "months") { Months(s, onPeriod) }
            if (period is Period.Month) item(key = "budgets") { Budgets(budgets, onBudgets) }
            item(key = "category") { Shares("Spend by category", s.byCategory, s.spent, { Filter(categoryId = it.key ?: NONE) }, onSee) }
            item(key = "method") { Shares("Spend by payment method", s.byMethod, s.spent, { Filter(methodId = it.key ?: NONE) }, onSee) }
            item(key = "merchant") { Shares("Top merchants", s.byMerchant, s.spent, { it.key?.let { key -> Filter(merchantKey = key) } }, onSee) }
            if (s.byTag.isNotEmpty()) item(key = "tag") { Shares("Spend by tag", s.byTag, s.spent, { Filter(tag = it.key) }, onSee) }
            if (s.cashbackByMethod.isNotEmpty()) item(key = "cashback") { Shares("Cashback by card", s.cashbackByMethod, s.flows.cashback, { null }, onSee) }
            if (regular.isNotEmpty()) item(key = "regular") { RegularPayments(regular) }
        }
    }
}

@Composable
private fun Sums(s: Stats) = Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val before = shortTitleOf(s.period.move(-1))
    val change = s.changePercent
    Tile("Spent", rupees(s.spent), Modifier.weight(1f)) {
        when {
            change == null -> Note("Nothing spent in $before")
            // More spent is bad news, less is good news. The arrow says it without the colour.
            else -> Text("${if (change > 0) "▲" else if (change < 0) "▼" else "="} ${abs(change)}% vs ${rupees(s.spentBefore)} in $before", style = MaterialTheme.typography.bodySmall,
                color = if (change > 0) MaterialTheme.colorScheme.error else if (change < 0) creditColor() else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.perDay?.takeIf { it > 0 }?.let { Note("${rupees(it)} a day") }
    }
    Tile("Received", rupees(s.received), Modifier.weight(1f)) { Note(counted(s.entries, "entry", "entries")) }
}

@Composable
internal fun Tile(label: String, value: String, modifier: Modifier, notes: @Composable () -> Unit = {}) = Card(modifier.fillMaxHeight()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Lakhs do not fit half a small phone: smaller, rather than a number broken over two lines
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize))
        notes()
    }
}

/** What came in, told apart, and what your spending really cost you. */
@Composable
private fun Received(s: Stats) = Section("What you received") {
    for ((label, paise) in listOf("Income" to s.flows.income, "From people" to s.flows.people, "Refunds" to s.flows.refund, "Cashback" to s.flows.cashback))
        if (paise > 0) Fact(label, "+${rupees(paise)}", color = creditColor())
    if (s.flows.refund + s.flows.cashback > 0) { HorizontalDivider(); Fact("Spent after refunds and cashback", rupees(s.flows.net), strong = true) }
}

/** One column a month. The month on screen stands out, and a tap goes to another. */
@Composable
private fun Months(s: Stats, onPeriod: (Period) -> Unit) = Section(if (s.period is Period.Year) "Spent each month" else "Last six months") {
    val most = s.months.maxOf { it.amountPaise }
    if (most == 0L) { Note("Nothing spent in this time."); return@Section }
    val shown = (s.period as? Period.Month)?.month
    Column {
        Row(Modifier.fillMaxWidth().height(148.dp), verticalAlignment = Alignment.Bottom) {
            for (m in s.months) MonthColumn(m, most, shown == null || m.month == shown, labelled = m.month == shown || m.amountPaise == most, Modifier.weight(1f)) { onPeriod(Period.Month(m.month)) }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            for (m in s.months) Box(Modifier.weight(1f).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
                Text(m.month.format(DateTimeFormatter.ofPattern(if (s.months.size > 6) "MMMMM" else "MMM")), style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (m.month == shown) FontWeight.Bold else null, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MonthColumn(m: MonthSum, most: Long, strong: Boolean, labelled: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.fillMaxHeight().clickable(onClick = onClick).clearAndSetSemantics { contentDescription = "${monthName(m.month)}: ${rupees(m.amountPaise)}"; onClick("Show") { onClick(); true } },
    verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally,
) {
    if (labelled) Text(compactRupees(m.amountPaise), Modifier.wrapContentWidth(unbounded = true), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
    Box(Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp).widthIn(max = 24.dp).fillMaxWidth().height((120f * m.amountPaise / most).dp)
        .background(if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
}

@Composable
private fun Budgets(budgets: List<BudgetUse>, onBudgets: () -> Unit) = Section("Budgets") {
    if (budgets.isEmpty()) Note("Set how much you want to spend in a month, in all or on one category. You then see here how much is left.")
    for (b in budgets) BudgetBar(b)
    OutlinedButton(onBudgets) { Text(if (budgets.isEmpty()) "Set a budget" else "Change budgets", color = MaterialTheme.colorScheme.primary) }
}

private const val FIRST = 5

/** Largest first. Tap one to see its entries, unless [filter] has none for it. */
@Composable
private fun Shares(title: String, all: List<Share>, total: Long, filter: (Share) -> Filter?, onSee: (Filter) -> Unit) = Section(title) {
    var everything by rememberSaveable { mutableStateOf(false) }
    if (all.isEmpty()) Note("Nothing spent in this time.")
    for (share in if (everything) all else all.take(FIRST)) {
        val see = filter(share)?.copy(direction = "debit", withoutTransfers = true)
        Column((if (see == null) Modifier else Modifier.clickable(onClickLabel = "See the entries") { onSee(see) }).fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(share.label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
                Text(rupees(share.amountPaise), style = MaterialTheme.typography.bodyMedium)
            }
            Bar(share.amountPaise.toFloat() / total.coerceAtLeast(1))
            Note("${counted(share.count, "entry", "entries")} · ${percentOf(share.amountPaise, total)}%")
        }
    }
    if (all.size > FIRST) TextButton({ everything = !everything }, contentPadding = PaddingValues(0.dp)) { Text(if (everything) "Show fewer" else "Show all ${all.size}") }
}

@Composable
private fun RegularPayments(regular: List<Regular>) = Section("Every month") {
    Note("These come back each month, about ${rupees(regular.sumOf { it.amountPaise })} together.")
    for (r in regular) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(r.label, style = MaterialTheme.typography.bodyMedium)
            Note("${r.times} months in a row · next about ${shortDate(r.next)}")
        }
        Text(rupees(r.amountPaise), style = MaterialTheme.typography.bodyMedium)
    }
}
