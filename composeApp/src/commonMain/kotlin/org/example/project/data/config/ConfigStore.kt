package org.example.project.data.config

import org.example.project.model.BudgetCycle
import org.example.project.model.BudgetPlan
import org.example.project.model.OptionList
import org.example.project.model.UserConfig

/**
 * Persistence for a [UserConfig]: [DeviceConfigStore] on a phone without an account,
 * [CloudConfigStore] for accounts. Picked per session; the UI only talks to
 * [org.example.project.repository.ConfigRepository].
 */
interface ConfigStore {
    /** The saved config; lists and budgets that were never saved read as empty. */
    suspend fun load(): UserConfig

    suspend fun saveList(list: OptionList, items: List<String>)

    suspend fun saveBudget(periodId: String, plan: BudgetPlan)

    /** Persists how often the user budgets; their saved budgets of either cycle are untouched. */
    suspend fun saveCycle(cycle: BudgetCycle)

    /** Persists what the Add form should pre-fill with next time it opens. */
    suspend fun saveLastUsed(lastExpenseCategory: String, lastIncomeCategory: String, lastPaymentMode: String)

    /** Persists which expense categories are folded under a Main category's Summary tile. */
    suspend fun saveCategoryGroups(groups: Map<String, List<String>>)

    /** Persists the category-matching substrings that filter entries out everywhere. */
    suspend fun saveExcludedCategoryPatterns(patterns: List<String>)
}
