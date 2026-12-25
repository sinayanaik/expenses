package io.github.sinayanaik.expenses.core

import java.time.LocalDate

// What the editor card holds and how its fields affect each other. A port of draftCard() in js/ui/add.js,
// kept apart from the screen so it can be tested without one.

enum class Field { AMOUNT, DIRECTION, DATE, MERCHANT, METHOD, CATEGORY, TAGS }

data class EntryForm(
    val amount: String = "",
    val direction: String = "debit",
    val date: LocalDate,
    val merchant: String = "",
    val methodId: String? = null,
    val newMethod: Method? = null,          // named by the SMS, not saved yet
    val useNewMethod: Boolean = false,      // it is the chosen one, and saving the entry saves it too
    val categoryId: String? = null,
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val tagText: String = "",               // typed but not yet turned into a tag
    val filledBy: Map<Field, String> = emptyMap(),              // "auto", "learned" or "last time", until you change the field
    val categoryTouched: Boolean = false,
    val suggestedCategoryId: String? = null,
    val raw: String? = null,
    /** The rent, loan or person that it is for. */
    val commitmentId: String? = null,
) {
    /** Null unless it is a number above zero. */
    val amountPaise: Long? get() = parsePaise(amount)?.takeIf { it > 0 }
    val merchantName: String? get() = merchant.trim().ifEmpty { null }
    val allTags: List<String> get() = addTag(tags, tagText)

    private fun touched(field: Field) = filledBy - field

    fun withAmount(text: String) = copy(amount = text, filledBy = touched(Field.AMOUNT))
    fun withDirection(d: String) = copy(direction = d, filledBy = touched(Field.DIRECTION))
    fun withDate(d: LocalDate) = copy(date = d, filledBy = touched(Field.DATE))
    fun withMerchant(text: String) = copy(merchant = text, filledBy = touched(Field.MERCHANT))
    fun withMethod(id: String?) = copy(methodId = id, useNewMethod = false, filledBy = touched(Field.METHOD))
    fun withNewMethod() = copy(methodId = null, useNewMethod = newMethod != null)
    fun withCategory(id: String?) = copy(categoryId = id, categoryTouched = true, filledBy = touched(Field.CATEGORY))

    /** [lending]: the category of money between friends, which is neither spent nor received. For anything else null: then the category stays. */
    fun withCommitment(id: String?, lending: String? = null) = copy(commitmentId = id).let { if (lending == null) it else it.withCategory(lending) }

    fun withTag(tag: String) = copy(tags = addTag(tags, tag), tagText = "", filledBy = touched(Field.TAGS))
    fun withoutTag(tag: String) = copy(tags = tags - tag, filledBy = touched(Field.TAGS))
    /** A comma ends a tag. */
    fun withTagText(text: String): EntryForm =
        if (',' in text) text.split(',').fold(copy(tagText = "")) { form, t -> form.withTag(t) } else copy(tagText = text)

    /** Typed or corrected merchant: suggest its category, unless you already picked one. */
    fun suggestCategoryAgain(known: Known): EntryForm {
        if (categoryTouched) return this
        val key = merchantKey(merchantName)
        val sms = raw?.let { parseSms(it) }
        val asSms = ParsedSms(null, direction, "", null, sms?.instrumentType, null, sms?.viaUpi == true, merchantName, key, null, emptyList(), raw.orEmpty())
        val found = suggestCategory(asSms, known.rules, known.categories)
        val id = found.category?.id ?: return this
        return copy(categoryId = id, suggestedCategoryId = id, filledBy = filledBy + (Field.CATEGORY to label(found.source)))
    }

    /** What you chose for this merchant last time, when that differs from the card. [ownId] is the entry being edited. */
    fun lastTime(known: Known, ownId: String? = null): Suggestion? {
        val last = merchantKey(merchantName)?.let { known.history.lastByMerchant[ruleKey(it, direction)] }?.takeIf { it.id != ownId } ?: return null
        // Leave out a category or method that has since been deleted or archived
        val usable = last.copy(categoryId = known.category(last.categoryId)?.id, paymentMethodId = known.method(last.paymentMethodId)?.id)
        return lastTimeSuggestion(usable, Suggestion(categoryId, methodId, allTags))
    }

    fun apply(s: Suggestion): EntryForm {
        var form = this
        fun stamp(field: Field) = form.filledBy + (field to LAST_TIME)
        if (s.categoryId != null && s.categoryId != categoryId)
            form = form.copy(categoryId = s.categoryId, categoryTouched = true, filledBy = stamp(Field.CATEGORY))
        if (s.paymentMethodId != null && s.paymentMethodId != methodId)
            form = form.copy(methodId = s.paymentMethodId, useNewMethod = false, filledBy = stamp(Field.METHOD))
        if (s.tags.isNotEmpty() && s.tags.map { it.lowercase() }.toSet() != allTags.map { it.lowercase() }.toSet())
            form = form.copy(tags = s.tags.fold(emptyList(), ::addTag), tagText = "", filledBy = stamp(Field.TAGS))
        return form
    }

    companion object {
        private const val AUTO = "auto"
        private const val LAST_TIME = "last time"
        private fun label(source: String?) = if (source == "learned") source else AUTO

        fun of(d: Draft): EntryForm {
            // The last four digits make the new method certain enough to choose it. A bank name alone is only offered.
            val sure = d.newMethod?.last4?.length == 4
            return EntryForm(
                amount = d.sms.amountPaise?.let(::plainAmount).orEmpty(),
                direction = d.sms.direction,
                date = d.date,
                merchant = d.sms.merchant.orEmpty(),
                methodId = d.methodId,
                newMethod = d.newMethod,
                useNewMethod = sure,
                categoryId = d.categoryId,
                suggestedCategoryId = d.categoryId,
                notes = d.note.orEmpty(),
                raw = d.sms.raw,
                filledBy = buildMap {
                    if (d.sms.amountPaise != null) put(Field.AMOUNT, AUTO)
                    put(Field.DIRECTION, AUTO)
                    put(Field.DATE, AUTO)
                    if (d.sms.merchant != null) put(Field.MERCHANT, AUTO)
                    if (d.methodId != null || sure) put(Field.METHOD, AUTO)
                    if (d.categoryId != null) put(Field.CATEGORY, label(d.categorySource))
                },
            )
        }
    }
}
