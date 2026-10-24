package org.example.project.domain.transaction

object TransactionFormReducer {
    // Validates "optional digits, optional decimal point, up to 2 decimal digits".
    // Hoisted so the Regex is compiled once rather than on every AmountChanged/VoiceResultApplied
    // event (i.e. on every keystroke while typing an amount).
    private val decimalAmountRegex = Regex("^\\d*\\.?\\d{0,2}$")

    fun reduce(state: TransactionFormState, event: TransactionFormEvent): TransactionFormState =
        when (event) {
            is TransactionFormEvent.AmountChanged -> {
                // Cap at 20 chars — no legitimate monetary amount needs more, and this
                // prevents unbounded input growth consistent with the description cap.
                // Only allow valid decimal input.
                val capped = event.amount.take(20)
                if (capped.isEmpty() || capped.matches(decimalAmountRegex)) {
                    state.copy(amount = capped)
                } else {
                    state
                }
            }
            is TransactionFormEvent.DescriptionChanged ->
                // Cap at 200 chars — prevents unbounded heap growth and limits the token
                // surface area if the description is later injected into an AI prompt.
                state.copy(description = event.description.take(200))
            is TransactionFormEvent.DateChanged ->
                state.copy(selectedDate = event.date)
            is TransactionFormEvent.CategorySelected ->
                // The category field is locked while isTransfer is on; nothing can override it.
                if (state.isTransfer) state
                else state.copy(
                    selectedCategory = event.category,
                    showCategoryDropdown = false
                )
            is TransactionFormEvent.PaymentModeSelected ->
                state.copy(
                    selectedPaymentMode = event.paymentMode,
                    showPaymentDropdown = false
                )
            is TransactionFormEvent.TransactionTypeChanged ->
                // Income and expense have different category lists, so a selection never carries over.
                // The Transfer toggle only applies to income, so leaving it clears/unlocks the category too.
                if (event.isIncome == state.isIncome) state
                else state.copy(isIncome = event.isIncome, selectedCategory = "", isTransfer = false)
            is TransactionFormEvent.IsPaidChanged ->
                state.copy(isPaid = event.isPaid)
            is TransactionFormEvent.IsTransferChanged ->
                state.copy(
                    isTransfer = event.isTransfer,
                    selectedCategory = if (event.isTransfer) TransactionFormState.TRANSFER_CATEGORY else "",
                )
            TransactionFormEvent.CategoryDropdownToggled ->
                state.copy(
                    showCategoryDropdown = !state.showCategoryDropdown,
                    showPaymentDropdown = false
                )
            TransactionFormEvent.PaymentDropdownToggled ->
                state.copy(
                    showPaymentDropdown = !state.showPaymentDropdown,
                    showCategoryDropdown = false
                )
            TransactionFormEvent.FormSubmitted ->
                state.copy(isLoading = true, errorMessage = null)

            // Side effects owned by the ViewModel; no state change here.
            TransactionFormEvent.VoiceInputToggled -> state
            TransactionFormEvent.ClearForm -> state
            is TransactionFormEvent.OptionCreated -> state

            is TransactionFormEvent.OptionsLoaded -> state.copy(
                expenseCategories = event.expenseCategories,
                incomeCategories = event.incomeCategories,
                paymentModes = event.paymentModes,
            ).let { next ->
                // A selection that was renamed or deleted elsewhere is no longer a valid choice.
                // "Transfer" is a reserved pseudo-category, never part of the user's own list.
                next.copy(
                    selectedCategory = next.selectedCategory.takeIf {
                        next.isTransfer || it in next.categoryOptions
                    }.orEmpty(),
                    selectedPaymentMode = next.selectedPaymentMode.takeIf { it in next.paymentModes }.orEmpty(),
                )
            }

            is TransactionFormEvent.VoiceStatusChanged ->
                state.copy(voiceStatus = event.status)

            is TransactionFormEvent.VoiceResultApplied -> {
                // Only overwrite a field when voice produced a confident value; otherwise keep what's there.
                val validAmount = event.amount?.takeIf {
                    it.isNotEmpty() && it.matches(decimalAmountRegex)
                }
                // Apply the same 200-char cap as manual entry so voice-derived text
                // cannot produce an unbounded description (or AI-prompt injection surface).
                val safeDescription = event.description.take(200).ifBlank { state.description }
                val nextIsIncome = event.isIncome ?: state.isIncome
                state.copy(
                    amount = validAmount ?: state.amount,
                    description = safeDescription,
                    isIncome = nextIsIncome,
                    selectedCategory = event.category ?: state.selectedCategory,
                    selectedPaymentMode = event.modeOfPayment ?: state.selectedPaymentMode,
                    // Transfer only applies to income; a voice-dictated expense clears it.
                    isTransfer = state.isTransfer && nextIsIncome,
                )
            }

            is TransactionFormEvent.VoiceAiUsageReported ->
                state.copy(voiceAiUsage = event.usage)
        }
}
