package org.example.project.model

/**
 * The user-editable option lists. Every list starts empty — the user builds their own — and can
 * be added to, renamed and pruned at any time.
 *
 * [id] is the storage key (Firestore `settings/{id}`, device `config/lists/{id}`).
 */
enum class OptionList(val id: String, val noun: String, val plural: String) {
    EXPENSE_CATEGORIES("categories", "category", "categories"),
    INCOME_CATEGORIES("incomeCategories", "income source", "income sources"),
    PAYMENT_MODES("paymentModes", "payment mode", "payment modes"),
}

/** Everything a user configures: their option lists, their budgets, and how often they budget. */
data class UserConfig(
    val lists: Map<OptionList, List<String>> = emptyMap(),
    /** Budgets keyed by [BudgetPeriod.id] — both cycles' budgets live here, under distinct ids. */
    val budgets: Map<String, BudgetPlan> = emptyMap(),
    /** Whether budgets run per cut-off (1–15, 16–end) or per calendar month. */
    val cycle: BudgetCycle = BudgetCycle.CUT_OFF,
    /** The Add form pre-fills with these on open — last category per type, since the lists differ. */
    val lastExpenseCategory: String = "",
    val lastIncomeCategory: String = "",
    val lastPaymentMode: String = "",
    /**
     * Expense categories folded together on the Summary tiles (hold-and-slide one tile onto
     * another to combine them). Key = the Main category's name; value = its other members. The
     * key is itself an implicit member, same as [SpendingBuckets] — it's a real expense category,
     * not a separate label, so renaming or deleting it behaves exactly like any other category.
     */
    val categoryGroups: Map<String, List<String>> = emptyMap(),
    /**
     * Substrings (case-insensitive) that filter a ledger entry out everywhere — Summary, Budgets,
     * Transaction History, Paid & Unpaid, and the AI assistant's context — the moment any of them
     * is found in its category. Set from Settings; see [isExcluded].
     */
    val excludedCategoryPatterns: List<String> = emptyList(),
) {
    fun items(list: OptionList): List<String> = lists[list].orEmpty()

    val expenseCategories: List<String> get() = items(OptionList.EXPENSE_CATEGORIES)
    val incomeCategories: List<String> get() = items(OptionList.INCOME_CATEGORIES)
    val paymentModes: List<String> get() = items(OptionList.PAYMENT_MODES)

    fun lastCategoryFor(isIncome: Boolean): String = if (isIncome) lastIncomeCategory else lastExpenseCategory

    /** The Main category [category] is grouped under, or null when it's ungrouped or is a Main itself. */
    fun mainOf(category: String): String? =
        categoryGroups.entries.firstOrNull { (main, members) -> main != category && category in members }?.key

    fun withItems(list: OptionList, items: List<String>): UserConfig = copy(lists = lists + (list to items))

    /** True when [category] contains any of [excludedCategoryPatterns] (case-insensitive). */
    fun isExcluded(category: String): Boolean =
        excludedCategoryPatterns.any { pattern -> pattern.isNotBlank() && category.contains(pattern, ignoreCase = true) }

    /** The budget saved for [period], if it has one. */
    fun planFor(period: BudgetPeriod): BudgetPlan? = budgets[period.id]?.takeUnless { it.isEmpty }

    /**
     * What to pre-fill for a period that has no budget yet, so the user reviews rather than
     * retypes: the most recent earlier period of the same cycle (a monthly budget is no
     * suggestion for a cut-off, or the other way round).
     */
    fun suggestedPlan(period: BudgetPeriod): BudgetPlan? =
        budgets
            .filterKeys { key ->
                BudgetPeriod.fromId(key)?.let { it.cycle == period.cycle && it < period } == true
            }
            .maxByOrNull { (key, _) -> key }
            ?.value
            ?.takeUnless { it.isEmpty }
}
