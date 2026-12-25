package io.github.sinayanaik.expenses.core

import java.time.LocalDate

// What the form of rent, a loan, a purchase on EMI or money borrowed or lent holds, as you type it.
// A port of askCommitment() in js/ui/commitments.js, kept apart from the screen so it can be tested without one. Ledger.saveCommitment() writes it.

private const val MOST_TIMES_EVER = 600
private val BILLS = setOf("bills", "bills & utilities")

/** What an amount looks like when you type it. */
fun typedAmount(paise: Long?): String = paise?.let(::plainAmount)?.removeSuffix(".00").orEmpty()

/** The first bill of a card that is made after [day], as far as its bill day is known. */
fun billAfter(card: Method?, day: LocalDate): LocalDate? = card?.billDay?.let { on -> inMonth(day, on).takeIf { it > day } ?: inMonth(day, on, 1) }

/**
 * [amount]: each time. Borrowed or lent: all of it. [startsOn]: the next one, or when it is to be paid back. [times]: how many are left; of a purchase on EMI all of them.
 * [methodId]: the account that it is paid from, or the card. [account]: only for borrowed or lent money that is new: where it also went, or came from.
 */
data class CommitmentForm(
    val kind: CommitmentKind,
    val name: String = "",
    val amount: String = "",
    val startsOn: LocalDate? = null,
    val every: Int = 1,
    val times: String = "",
    val timesAll: String = "",
    val payee: String = "",
    val methodId: String? = null,
    val categoryId: String? = null,
    val price: String = "",
    val madeOn: LocalDate? = null,
    val account: String? = null,
) {
    val amountPaise: Long? get() = parsePaise(amount)?.takeIf { it > 0 }
    val pricePaise: Long? get() = parsePaise(price)?.takeIf { it > 0 }
    val timesCount: Int? get() = times.toIntOrNull()
    val timesAllCount: Int? get() = timesAll.toIntOrNull()
    val wrongPrice get() = price.isNotBlank() && pricePaise == null
    val wrongTimes get() = times.isNotEmpty() && timesCount !in (if (kind == CommitmentKind.CARD_EMI) 1 else 0)..MOST_TIMES_EVER
    val wrongTimesAll get() = timesAll.isNotEmpty() && timesAllCount !in 1..MOST_TIMES_EVER

    /** Why it cannot be as you typed it, or null. [here]: the one that you are changing. */
    fun problem(here: CommitmentState?, today: LocalDate): String? {
        val told = here?.let(::toldByEntries) ?: 0
        val all = amountPaise
        return when {
            kind.isPersonal && all != null && all < told -> "Its entries say ${rupees(told)} already."
            kind.isPersonal && madeOn != null && madeOn > today -> "It cannot be after today."
            kind == CommitmentKind.LOAN && !wrongTimesAll && timesAllCount != null && (timesCount ?: 0) > timesAllCount!! -> "More are left than there are in all."
            else -> null
        }
    }

    /** Everything that it needs is there. [linked]: it is about an entry, so the day on which it was turned into EMI counts. */
    fun isComplete(here: CommitmentState?, linked: Boolean): Boolean = name.isNotBlank() && amountPaise != null && when {
        kind == CommitmentKind.CARD_EMI -> methodId != null && startsOn != null && times.isNotEmpty() && !wrongTimes && !wrongPrice && (!linked || madeOn != null)
        kind.isPersonal -> madeOn != null
        else -> !wrongTimes && (kind != CommitmentKind.LOAN || !wrongTimesAll) && (startsOn != null || here != null && here.open == null)
    }

    companion object {
        /** To change one. */
        fun of(state: CommitmentState): CommitmentForm = state.commitment.run {
            val plain = CommitmentForm(kind, name, typedAmount(amountPaise), startsOn, every, times?.toString().orEmpty(), timesAll?.toString().orEmpty(), payee.orEmpty(), methodId, categoryId, typedAmount(pricePaise), madeOn)
            if (kind == CommitmentKind.CARD_EMI) plain else if (kind.isPersonal) plain.copy(amount = typedAmount(state.dues.single().totalPaise))
            else plain.copy(startsOn = state.open?.due, times = state.timesLeft?.toString().orEmpty())
        }

        /** A new one. [entry]: the payment that you make it from. */
        fun new(kind: CommitmentKind, known: Known, today: LocalDate, entry: Money? = null): CommitmentForm {
            val name = entry?.merchant.orEmpty()
            val amount = typedAmount(entry?.amountPaise)
            if (kind.isPersonal) return CommitmentForm(kind, name, amount, madeOn = entry?.date ?: today)
            if (kind == CommitmentKind.CARD_EMI) {
                val card = if (entry == null) known.methods.firstOrNull { it.type == "credit_card" && !it.payLater } else known.anyMethod(entry.methodId)?.let { accountOf(it, known.allMethods) }
                return CommitmentForm(kind, name, price = amount, methodId = card?.id, startsOn = billAfter(card, entry?.date ?: today), madeOn = entry?.date)
            }
            if (entry == null) return CommitmentForm(kind, categoryId = known.categories.firstOrNull { it.name.lowercase() in BILLS }?.id)
            return CommitmentForm(kind, name, amount, inMonth(entry.date, entry.date.dayOfMonth, 1), payee = name, methodId = entry.methodId, categoryId = entry.categoryId)
        }
    }
}

/** How much of borrowed or lent money its entries say. */
fun toldByEntries(state: CommitmentState): Long = if (!state.commitment.kind.isPersonal) 0
    else state.payments.filter { it.direction == if (state.commitment.kind == CommitmentKind.LENT) "debit" else "credit" }.sumOf { it.amountPaise }

/** What a commitment made from this entry can be. */
fun kindsFor(entry: Money, known: Known): List<CommitmentKind> {
    if (entry.direction == "credit") return listOf(CommitmentKind.BORROWED)
    val card = known.anyMethod(entry.methodId)?.let { accountOf(it, known.allMethods) }?.let { it.type == "credit_card" && !it.payLater } == true
    return listOfNotNull(CommitmentKind.FIXED, CommitmentKind.LOAN, CommitmentKind.CARD_EMI.takeIf { card }, CommitmentKind.LENT)
}
