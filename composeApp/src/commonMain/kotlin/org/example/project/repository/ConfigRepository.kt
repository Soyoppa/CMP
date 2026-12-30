package org.example.project.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.example.project.config.LedgerProfile
import org.example.project.data.config.ConfigStore
import org.example.project.model.BudgetCycle
import org.example.project.model.BudgetPeriod
import org.example.project.model.BudgetPlan
import org.example.project.model.OptionList
import org.example.project.model.UserConfig
import org.example.project.util.UserFacingException
import org.example.project.util.toUserMessage

data class ConfigState(
    /** True until the first load finishes. */
    val isLoading: Boolean = true,
    val config: UserConfig = UserConfig(),
    /** The last load failed; screens keep what they have and offer a retry. */
    val error: String? = null,
)

/**
 * The session's option lists and budgets — one instance per session, shared by every screen, so
 * an edit made anywhere (a new category from the Add form, a budget saved in its sheet) shows up
 * everywhere at once through [state].
 *
 * Writes go to the [ConfigStore] first and only then update [state], so the screen never shows
 * something that wasn't saved. Every failure is a [UserFacingException] message.
 */
class ConfigRepository(
    private val store: ConfigStore,
    private val profile: LedgerProfile = LedgerProfile.STANDARD,
) {
    private val _state = MutableStateFlow(ConfigState())
    val state: StateFlow<ConfigState> = _state.asStateFlow()

    val config: UserConfig get() = _state.value.config

    private val loadLock = Mutex()
    private val writeLock = Mutex()
    private var loaded = false

    /** Loads once per session; a no-op afterwards unless the last attempt failed. */
    suspend fun ensureLoaded() = loadLock.withLock { if (!loaded) load() }

    /** Re-reads the store — e.g. when the app comes back to the foreground after edits on the web. */
    suspend fun refresh() = loadLock.withLock { load() }

    private suspend fun load() {
        try {
            val loadedConfig = profile.withBuiltIns(store.load())
            loaded = true
            _state.value = ConfigState(isLoading = false, config = loadedConfig)
            // Temporary instrumentation (see LedgerRepository.logRead) — this always re-fetches
            // (ensureLoaded only calls it once per session; refresh() is the repeat case), so every
            // line here is a real read: 3 option-list docs + preferences + one per saved budget.
            println("[config-read] caller=ConfigRepository.load result=FETCH budgets=${loadedConfig.budgets.size}")
        } catch (e: Exception) {
            _state.update { it.copy(isLoading = false, error = e.toUserMessage("Couldn't load your settings.")) }
        }
    }

    /** Appends [rawName] to [list]; returns the saved (cleaned-up) name. */
    suspend fun addOption(list: OptionList, rawName: String): Result<String> = mutate { config ->
        val name = clean(rawName, list)
        val items = config.items(list)
        if (items.any { it.equals(name, ignoreCase = true) }) throw UserFacingException("\"$name\" is already in the list.")
        if (items.size >= MAX_ITEMS) throw UserFacingException("You can have up to $MAX_ITEMS ${list.plural}.")
        store.saveList(list, items + name)
        config.withItems(list, items + name) to name
    }

    /**
     * Renames [from] in place (keeping its position). An expense category's budgets follow it;
     * past transactions are relabelled by [org.example.project.domain.config.RenameOptionUseCase].
     * If [from] is a Main category or one of its members (see [combineCategories]), the grouping
     * follows the new name too — renaming a Main is how its Summary tile gets a new name.
     */
    suspend fun renameOption(list: OptionList, from: String, rawTo: String): Result<String> = mutate { config ->
        val to = clean(rawTo, list)
        val items = config.items(list)
        if (from !in items) throw UserFacingException("\"$from\" isn't in the list anymore.")
        if (to == from) return@mutate config to to
        if (items.any { it != from && it.equals(to, ignoreCase = true) }) throw UserFacingException("\"$to\" is already in the list.")

        val renamed = items.map { if (it == from) to else it }
        store.saveList(list, renamed)
        var next = config.withItems(list, renamed)
        if (list == OptionList.EXPENSE_CATEGORIES) {
            val moved = config.budgets
                .filterValues { from in it.byBucket }
                .mapValues { (_, plan) -> plan.copy(byBucket = plan.byBucket.mapKeys { (k, _) -> if (k == from) to else k }) }
            moved.forEach { (periodId, plan) -> store.saveBudget(periodId, plan) }
            next = next.copy(budgets = config.budgets + moved)

            val renamedGroups = config.categoryGroups
                .mapKeys { (main, _) -> if (main == from) to else main }
                .mapValues { (_, members) -> members.map { if (it == from) to else it } }
            if (renamedGroups != config.categoryGroups) {
                store.saveCategoryGroups(renamedGroups)
                next = next.copy(categoryGroups = renamedGroups)
            }
        }
        next to to
    }

    /**
     * Removes [name] from [list]. Past transactions keep the label they were saved with. For an
     * expense category, any grouping it took part in is cleaned up too: deleting a Main ungroups
     * its members (they go back to their own tiles); deleting a member just drops it from its
     * Main's list (ungrouping the Main entirely if that was its only member).
     */
    suspend fun deleteOption(list: OptionList, name: String): Result<Unit> = mutate { config ->
        val items = config.items(list).filterNot { it == name }
        store.saveList(list, items)
        var next = config.withItems(list, items)
        if (list == OptionList.EXPENSE_CATEGORIES && name in config.categoryGroups.keys + config.categoryGroups.values.flatten()) {
            val prunedGroups = (config.categoryGroups - name)
                .mapValues { (_, members) -> members.filterNot { it == name } }
                .filterValues { it.isNotEmpty() }
            store.saveCategoryGroups(prunedGroups)
            next = next.copy(categoryGroups = prunedGroups)
        }
        next to Unit
    }

    /**
     * Folds [source]'s Summary tile into [into]'s — hold-and-slide one category tile onto another.
     * Neither category's own transactions change label; only the display grouping does. [into]
     * becomes (or extends) a Main category and keeps its name. If [source] is itself a Main, it
     * and everything folded into it move under [into]. Both must be tiles on the Summary — a
     * category already folded under some other Main has no tile, so it has to be ungrouped first
     * rather than being silently moved between Mains.
     */
    suspend fun combineCategories(source: String, into: String): Result<Unit> = mutate { config ->
        val categories = config.expenseCategories
        if (source == into) throw UserFacingException("Can't combine a category with itself.")
        if (source !in categories || into !in categories) {
            throw UserFacingException("That category isn't in your list anymore.")
        }
        if (config.mainOf(source) != null) {
            throw UserFacingException("\"$source\" is already grouped under another category.")
        }
        if (config.mainOf(into) != null) {
            throw UserFacingException("\"$into\" is already grouped under another category.")
        }
        val movedMembers = listOf(source) + config.categoryGroups[source].orEmpty()
        val members = (config.categoryGroups[into].orEmpty() + movedMembers).distinct()
        val groups = (config.categoryGroups - source) + (into to members)
        store.saveCategoryGroups(groups)
        config.copy(categoryGroups = groups) to Unit
    }

    /** Breaks up [main]'s Summary tile — every folded member goes back to being its own tile. */
    suspend fun ungroupCategory(main: String): Result<Unit> = mutate { config ->
        if (main !in config.categoryGroups) throw UserFacingException("\"$main\" isn't grouping any categories.")
        val groups = config.categoryGroups - main
        store.saveCategoryGroups(groups)
        config.copy(categoryGroups = groups) to Unit
    }

    /**
     * Adds a category-matching substring to the exclude list (see [UserConfig.isExcluded]) — any
     * ledger entry whose category contains it, anywhere and case-insensitively, is filtered out
     * everywhere: Summary, Budgets, Transaction History, Paid & Unpaid, and the AI assistant.
     */
    suspend fun addExcludedPattern(rawPattern: String): Result<Unit> = mutate { config ->
        val pattern = rawPattern.trim()
        if (pattern.isEmpty()) throw UserFacingException("Type something to match first.")
        if (config.excludedCategoryPatterns.any { it.equals(pattern, ignoreCase = true) }) {
            throw UserFacingException("\"$pattern\" is already excluded.")
        }
        val next = config.excludedCategoryPatterns + pattern
        store.saveExcludedCategoryPatterns(next)
        config.copy(excludedCategoryPatterns = next) to Unit
    }

    /** Removes a previously-added exclude pattern. */
    suspend fun removeExcludedPattern(pattern: String): Result<Unit> = mutate { config ->
        val next = config.excludedCategoryPatterns - pattern
        store.saveExcludedCategoryPatterns(next)
        config.copy(excludedCategoryPatterns = next) to Unit
    }

    suspend fun saveBudget(period: BudgetPeriod, plan: BudgetPlan): Result<Unit> = mutate { config ->
        store.saveBudget(period.id, plan)
        config.copy(budgets = config.budgets + (period.id to plan)) to Unit
    }

    /**
     * Switches between budgeting per cut-off and per month. Budgets of both cycles are kept — they
     * have separate ids — so switching back shows the old figures again.
     */
    suspend fun setCycle(cycle: BudgetCycle): Result<Unit> = mutate { config ->
        if (cycle == config.cycle) return@mutate config to Unit
        store.saveCycle(cycle)
        config.copy(cycle = cycle) to Unit
    }

    /**
     * Remembers what the Add form should pre-fill with next time it opens — called after a
     * successful save. Only the category for [isIncome]'s side updates; the other type's last
     * category is untouched, since the two lists are unrelated.
     */
    suspend fun saveLastUsed(category: String, isIncome: Boolean, paymentMode: String): Result<Unit> = mutate { config ->
        val next = if (isIncome) config.copy(lastIncomeCategory = category, lastPaymentMode = paymentMode)
        else config.copy(lastExpenseCategory = category, lastPaymentMode = paymentMode)
        store.saveLastUsed(next.lastExpenseCategory, next.lastIncomeCategory, next.lastPaymentMode)
        next to Unit
    }

    /** Runs one write against the latest config; publishes the result only once it's saved. */
    private suspend fun <T> mutate(block: suspend (UserConfig) -> Pair<UserConfig, T>): Result<T> =
        writeLock.withLock {
            runCatching {
                ensureLoaded()
                if (!loaded) throw UserFacingException(_state.value.error ?: "Couldn't load your settings.")
                val (next, result) = block(_state.value.config)
                _state.update { it.copy(config = next) }
                result
            }.recoverCatching { e -> throw UserFacingException(e.toUserMessage("Couldn't save your changes.")) }
        }

    /** Trims, collapses inner whitespace and caps the length (mirrors firestore.rules). */
    private fun clean(raw: String, list: OptionList): String {
        val name = raw.trim().split(Regex("\\s+")).joinToString(" ").take(MAX_NAME_LENGTH)
        if (name.isEmpty()) throw UserFacingException("Type a ${list.noun} name first.")
        return name
    }

    companion object {
        const val MAX_NAME_LENGTH = 60
        const val MAX_ITEMS = 100
    }
}
