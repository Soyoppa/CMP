package org.example.project.data.config

import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.example.project.data.firestore.FirestoreRestClient
import org.example.project.data.firestore.number
import org.example.project.data.firestore.string
import org.example.project.model.BudgetCycle
import org.example.project.model.BudgetPlan
import org.example.project.model.OptionList
import org.example.project.model.UserConfig

/**
 * An account's config in Firestore:
 *  - `users/{uid}/settings/{listId}`: `{ items: [..], updatedAt }`, one document per [OptionList]
 *  - `users/{uid}/budgets/{periodId}`: `{ total, categories: { name: amount }, updatedAt }`, one
 *    document per period ("2026-10-1" per cut-off, "2026-10" per month)
 *  - `users/{uid}/settings/preferences`: `{ budgetCycle, lastExpenseCategory, lastIncomeCategory,
 *    lastPaymentMode, categoryGroups: { <main>: [<member>, ...] }, excludedCategoryPatterns: [..],
 *    updatedAt }` — every field but `updatedAt` is independently optional, since [saveCycle],
 *    [saveLastUsed], [saveCategoryGroups] and [saveExcludedCategoryPatterns] each touch only their
 *    own fields (see [mergePreferences]).
 */
@OptIn(ExperimentalTime::class)
class CloudConfigStore(
    private val firestore: FirestoreRestClient,
    private val uid: String,
) : ConfigStore {

    override suspend fun load(): UserConfig = coroutineScope {
        val lists = OptionList.entries.map { list -> async { list to loadList(list) } }
        val budgets = async {
            firestore.listDocuments(budgetsPath(uid)).associate { doc -> doc.id to doc.fields.toBudgetPlan() }
        }
        val preferences = async { firestore.getDocument(preferencesPath(uid)).orEmpty() }
        val prefs = preferences.await()
        val cycle = BudgetCycle.entries.firstOrNull { it.name == prefs.string(BUDGET_CYCLE) } ?: BudgetCycle.CUT_OFF
        UserConfig(
            lists = lists.awaitAll().toMap(),
            budgets = budgets.await(),
            cycle = cycle,
            lastExpenseCategory = prefs.string(LAST_EXPENSE_CATEGORY).orEmpty(),
            lastIncomeCategory = prefs.string(LAST_INCOME_CATEGORY).orEmpty(),
            lastPaymentMode = prefs.string(LAST_PAYMENT_MODE).orEmpty(),
            categoryGroups = prefs.categoryGroups(),
            excludedCategoryPatterns = prefs.excludedCategoryPatterns(),
        )
    }

    override suspend fun saveList(list: OptionList, items: List<String>) {
        firestore.setDocument(listPath(uid, list), mapOf(ITEMS to items, UPDATED_AT to now()))
    }

    override suspend fun saveBudget(periodId: String, plan: BudgetPlan) {
        firestore.setDocument(
            "${budgetsPath(uid)}/$periodId",
            mapOf(
                TOTAL to plan.total,
                CATEGORIES to plan.byBucket.filterValues { it > 0.0 },
                UPDATED_AT to now(),
            ),
        )
    }

    override suspend fun saveCycle(cycle: BudgetCycle) {
        mergePreferences(mapOf(BUDGET_CYCLE to cycle.name))
    }

    override suspend fun saveLastUsed(lastExpenseCategory: String, lastIncomeCategory: String, lastPaymentMode: String) {
        mergePreferences(
            mapOf(
                LAST_EXPENSE_CATEGORY to lastExpenseCategory,
                LAST_INCOME_CATEGORY to lastIncomeCategory,
                LAST_PAYMENT_MODE to lastPaymentMode,
            )
        )
    }

    override suspend fun saveCategoryGroups(groups: Map<String, List<String>>) {
        mergePreferences(mapOf(CATEGORY_GROUPS to groups))
    }

    override suspend fun saveExcludedCategoryPatterns(patterns: List<String>) {
        mergePreferences(mapOf(EXCLUDED_CATEGORY_PATTERNS to patterns))
    }

    /**
     * [firestore.setDocument] fully replaces the document, so writing only the fields this call
     * cares about would silently drop whatever the other fields (cycle vs. last-used) currently
     * hold — read-merge-write instead.
     */
    private suspend fun mergePreferences(updates: Map<String, Any?>) {
        val current = firestore.getDocument(preferencesPath(uid)).orEmpty()
        firestore.setDocument(preferencesPath(uid), current + updates + (UPDATED_AT to now()))
    }

    private suspend fun loadList(list: OptionList): List<String> {
        val items = firestore.getDocument(listPath(uid, list))?.get(ITEMS) as? List<*> ?: return emptyList()
        return items.filterIsInstance<String>().filter { it.isNotBlank() }
    }

    /**
     * Category amounts live in the `categories` map. Budgets saved before it existed kept them as
     * top-level fields, so those still read (and are folded into the map on the next save).
     */
    private fun Map<String, Any?>.toBudgetPlan(): BudgetPlan {
        val nested = (this[CATEGORIES] as? Map<*, *>).orEmpty()
            .mapNotNull { (k, v) -> (k as? String)?.let { key -> (v as? Number)?.toDouble()?.let { key to it } } }
            .toMap()
        val legacy = keys
            .filter { it !in RESERVED_FIELDS }
            .mapNotNull { key -> number(key)?.let { key to it } }
            .toMap()
        return BudgetPlan(total = number(TOTAL) ?: 0.0, byBucket = legacy + nested)
    }

    /** `categoryGroups: { <main>: [<member>, ...], ... }` — absent or malformed entries read as empty. */
    private fun Map<String, Any?>.categoryGroups(): Map<String, List<String>> =
        (this[CATEGORY_GROUPS] as? Map<*, *>).orEmpty()
            .mapNotNull { (k, v) -> (k as? String)?.let { main -> main to (v as? List<*>).orEmpty().filterIsInstance<String>() } }
            .toMap()

    private fun Map<String, Any?>.excludedCategoryPatterns(): List<String> =
        (this[EXCLUDED_CATEGORY_PATTERNS] as? List<*>).orEmpty().filterIsInstance<String>()

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    companion object {
        private const val ITEMS = "items"
        private const val TOTAL = "total"
        private const val CATEGORIES = "categories"
        private const val UPDATED_AT = "updatedAt"
        private const val BUDGET_CYCLE = "budgetCycle"
        private const val LAST_EXPENSE_CATEGORY = "lastExpenseCategory"
        private const val LAST_INCOME_CATEGORY = "lastIncomeCategory"
        private const val LAST_PAYMENT_MODE = "lastPaymentMode"
        private const val CATEGORY_GROUPS = "categoryGroups"
        private const val EXCLUDED_CATEGORY_PATTERNS = "excludedCategoryPatterns"
        private val RESERVED_FIELDS = setOf(TOTAL, CATEGORIES, UPDATED_AT, "totalMonthly")

        fun budgetsPath(uid: String) = "users/$uid/budgets"
        fun settingsPath(uid: String) = "users/$uid/settings"
        fun listPath(uid: String, list: OptionList) = "${settingsPath(uid)}/${list.id}"
        fun preferencesPath(uid: String) = "${settingsPath(uid)}/$PREFERENCES_DOC"

        /** Settings document holding the budgeting cycle (not an option list). */
        const val PREFERENCES_DOC = "preferences"
    }
}
