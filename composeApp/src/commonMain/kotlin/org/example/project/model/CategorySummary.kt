package org.example.project.model

/**
 * One spending bucket's row in the Summary: what was spent, what was budgeted, and how many
 * transactions landed in it, in each cut-off. All maps are keyed by [BudgetPeriod.id]; periods
 * with no data read as 0.
 */
data class CategorySummary(
    val category: String,
    val spendByPeriod: Map<String, Double>,
    val budgetByPeriod: Map<String, Double> = emptyMap(),
    val countByPeriod: Map<String, Int> = emptyMap(),
) {
    /** Spend across every charted cut-off. */
    val totalSpent: Double get() = spendByPeriod.values.sum()

    /** Transaction count across every charted cut-off — how often this category gets used. */
    val totalCount: Int get() = countByPeriod.values.sum()

    fun spentIn(periodId: String): Double = spendByPeriod[periodId] ?: 0.0

    /** This bucket's budget for the cut-off; 0 = none set. */
    fun budgetFor(periodId: String): Double = budgetByPeriod[periodId] ?: 0.0

    fun countIn(periodId: String): Int = countByPeriod[periodId] ?: 0
}
