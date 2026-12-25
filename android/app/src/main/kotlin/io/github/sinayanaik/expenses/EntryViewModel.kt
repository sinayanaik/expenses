package io.github.sinayanaik.expenses

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sinayanaik.expenses.core.Commitment
import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.EntryForm
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.core.Money
import io.github.sinayanaik.expenses.core.plainAmount
import io.github.sinayanaik.expenses.data.Duplicate
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.data.SaveResult
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.data.toMoney
import io.github.sinayanaik.expenses.ui.budgetNote
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs

/** Which part of the card is on screen. */
sealed interface Page {
    data object Card : Page
    data object Categories : Page
    data object Methods : Page
    /** [balance]: what the account has now, if you ever entered it. */
    data class EditMethod(val method: Method?, val balance: Long?) : Page
    /** What the payment is a part of: rent, a loan, money borrowed or lent. */
    data object PartOf : Page
    /** What to make of it on the Credit tab. */
    data class Kinds(val entry: Money) : Page
    data class Promise(val form: CommitmentForm, val entry: Money) : Page
}

/** The card's state. Outlives turning the phone. */
class EntryViewModel(private val ledger: Ledger) : ViewModel() {
    lateinit var target: Target private set
    var form by mutableStateOf<EntryForm?>(null); private set           // null while loading
    var known by mutableStateOf(Known()); private set
    var duplicate by mutableStateOf<Duplicate?>(null); private set
    var lookalike by mutableStateOf<Duplicate?>(null); private set
    var warnings by mutableStateOf(emptyList<String>()); private set
    /** What was hard to read on a receipt. */
    var doubt by mutableStateOf<String?>(null); private set
    var amountMissing by mutableStateOf(false); private set
    var page by mutableStateOf<Page>(Page.Card)
    /** Set when the card can close. The text is worth a short message, unless it is empty. */
    var done by mutableStateOf<String?>(null); private set

    private var original: EntryForm? = null
    private var merchantEdited = false
    private var busy = false

    /** A manual entry that was started, or a saved one that was changed. A waiting SMS stays under "To review" anyway. */
    val losesChanges get() = target !is Target.Waiting && form != original

    fun load(target: Target, chooseCategory: Boolean) {
        if (this::target.isInitialized) return
        this.target = target
        if (chooseCategory) page = Page.Categories
        viewModelScope.launch {
            known = ledger.known()
            form = when (target) {
                is Target.Waiting -> ledger.review(target.id)?.let {
                    duplicate = it.duplicate
                    lookalike = it.lookalike
                    warnings = it.draft.sms.warnings
                    doubt = it.draft.doubt
                    EntryForm.of(it.draft)
                }
                is Target.Saved -> ledger.entry(target.id)?.let(::formOf)
                Target.Manual -> EntryForm(date = LocalDate.now(), methodId = known.methods.firstOrNull { it.isDefault }?.id)
                is Target.Missing -> EntryForm(plainAmount(abs(target.paise)), if (target.paise < 0) "credit" else "debit", target.day, methodId = target.cardId)
            }
            original = form
            if (form == null) done = "Already saved or skipped"
        }
    }

    private fun formOf(row: TransactionRow) = EntryForm(
        amount = plainAmount(row.amountPaise), direction = row.direction, date = LocalDate.parse(row.occurredOn), merchant = row.merchant.orEmpty(),
        methodId = row.paymentMethodId, categoryId = row.categoryId, notes = row.notes.orEmpty(), tags = row.tags,
        suggestedCategoryId = row.categoryId, raw = row.rawSms, commitmentId = row.commitmentId,
    )

    fun change(edit: EntryForm.() -> EntryForm) {
        val before = form ?: return
        form = before.edit()
        if (form?.merchant != before.merchant) merchantEdited = true
        if (form?.amountPaise != null) amountMissing = false
    }

    /** The merchant field was left: suggest a category for the new name. */
    fun merchantDone() {
        if (!merchantEdited) return
        merchantEdited = false
        change { suggestCategoryAgain(known) }
    }

    val lastTime get() = form?.lastTime(known, (target as? Target.Saved)?.id)

    fun save() = once {
        merchantDone()
        val form = form ?: return@once
        if (form.amountPaise == null) { amountMissing = true; return@once }
        when (val result = ledger.save(target, form, evenIfDuplicate = duplicate != null)) {
            is SaveResult.Saved -> done = "Saved ₹${form.amount.trim()}${known.category(form.categoryId)?.let { " · ${it.name}" }.orEmpty()}${budgetNote(ledger.budgetOf(result.row))}"
            is SaveResult.NeedsCheck -> duplicate = result.duplicate       // the button now says "Save anyway"
            SaveResult.AlreadyDone -> done = "Already saved or skipped"
        }
    }

    fun skip() = once { (target as? Target.Waiting)?.let { ledger.skip(it.id) }; done = "Skipped" }
    fun delete() = once { (target as? Target.Saved)?.let { ledger.delete(it.id) }; done = "Deleted" }

    fun pickCategory(id: String?) { change { withCategory(id) }; page = Page.Card }
    fun addCategory(name: String) = once {
        val id = ledger.category(name, if (form?.direction == "credit") "income" else "expense")
        known = ledger.known()
        pickCategory(id)
    }

    fun pickMethod(id: String?) { change { withMethod(id) }; page = Page.Card }
    fun editMethod(m: Method?) = once { page = Page.EditMethod(m, m?.id?.let { ledger.lists().balances[it] }) }
    fun addMethod(name: String) = once { val id = ledger.methodNamed(name); known = ledger.known(); pickMethod(id) }
    fun saveMethod(m: Method) = once { val id = ledger.saveMethod(m); known = ledger.known(); pickMethod(known.method(id)?.id) }

    /** What it can be a part of. What is settled is left out, unless it is that already. */
    val commitments get() = known.commitments.filter { it.id == form?.commitmentId || it.id == original?.commitmentId || it.doneAt == null && it.kind != CommitmentKind.CARD_EMI }
    fun pickCommitment(c: Commitment?) = once {
        // Money between friends is neither spent nor received, so it has a category of its own
        val lending = if (c?.kind?.isPersonal == true) ledger.lendingCategory().also { known = ledger.known() } else null
        change { withCommitment(c?.id, lending) }
        page = Page.Card
    }

    /** Not while something else is changed: that would be lost. */
    val canAddToCredit get() = target is Target.Saved && original?.commitmentId == null && form == original
    fun addToCredit() = once { (target as? Target.Saved)?.let { ledger.entry(it.id) }?.let { page = Page.Kinds(it.toMoney()) } }
    fun pickKind(kind: CommitmentKind) { (page as? Page.Kinds)?.let { page = Page.Promise(CommitmentForm.new(kind, known, LocalDate.now(), it.entry), it.entry) } }
    fun typed(form: CommitmentForm) { (page as? Page.Promise)?.let { page = it.copy(form = form) } }
    fun promiseCategory(name: String) = once { val id = ledger.category(name, "expense"); known = ledger.known(); (page as? Page.Promise)?.let { typed(it.form.copy(categoryId = id)) } }
    fun savePromise() = once { (page as? Page.Promise)?.let { ledger.saveCommitment(it.form, entryId = it.entry.id); done = "Added to Credit" } }

    /** Ignores a second tap while the first one is still being handled. */
    private fun once(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { work() } finally { busy = false } }
    }
}
