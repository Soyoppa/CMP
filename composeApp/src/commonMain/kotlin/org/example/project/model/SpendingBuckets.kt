package org.example.project.model

/**
 * The Summary and Budget screens show spending per bucket. By default that's one bucket per
 * category, 1:1 — but a user can fold categories together into a Main category's tile (hold and
 * slide one onto another on the Summary screen; see [UserConfig.categoryGroups]), in which case
 * their spend rolls up into the Main's bucket instead of showing as its own row.
 *
 * Matching is normalized (lower-cased, trimmed, collapsed whitespace) so e.g. `"food"` and
 * `" Food "` resolve to the same bucket.
 */
class SpendingBuckets(
    /** Display buckets, in the order the Summary + Budget screens show them. */
    val names: List<String>,
    /** normalized member category name -> the Main bucket name it rolls up into. */
    private val memberToMain: Map<String, String> = emptyMap(),
    /** Main bucket name -> the categories folded into it (not including the Main itself). */
    private val membersByMain: Map<String, List<String>> = emptyMap(),
) {
    private val displayByKey: Map<String, String> = names.associateBy(::normalize)

    /** The display bucket [transactionCategory] belongs to, or [OTHER] when it matches none. */
    fun bucketFor(transactionCategory: String): String {
        val key = normalize(transactionCategory)
        return memberToMain[key] ?: displayByKey[key] ?: OTHER
    }

    /**
     * What [plan] has budgeted for [bucket]: its own line plus the lines of any categories folded
     * into it, so combining two categories never makes a budget silently disappear.
     */
    fun budgetIn(plan: BudgetPlan, bucket: String): Double =
        (listOf(bucket) + membersByMain[bucket].orEmpty()).sumOf { plan.byBucket[it] ?: 0.0 }

    companion object {
        /** Catch-all bucket for categories that match none of [names]. */
        const val OTHER = "Other"

        private fun normalize(value: String): String =
            value.trim().lowercase().split(Regex("\\s+")).joinToString(" ")

        /**
         * One bucket per category, except categories folded into a Main (via [groups]: Main name
         * -> its other member names) roll up into it instead of showing their own row.
         */
        fun of(categories: List<String>, groups: Map<String, List<String>> = emptyMap()): SpendingBuckets {
            if (groups.isEmpty()) return SpendingBuckets(categories)
            val folded = groups.values.flatten().toSet()
            val memberToMain = groups.entries
                .flatMap { (main, members) -> members.map { normalize(it) to main } }
                .toMap()
            return SpendingBuckets(categories.filterNot { it in folded }, memberToMain, groups)
        }
    }
}
