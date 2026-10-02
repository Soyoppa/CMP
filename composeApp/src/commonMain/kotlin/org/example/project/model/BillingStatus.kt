package org.example.project.model

/**
 * Whether an account has paid for cloud sync (see `SETUP.md` "Paid cloud sync"). Written only by
 * the `paymongoWebhook` Cloud Function once PayMongo confirms a payment — never by the client.
 */
data class BillingStatus(
    val isActive: Boolean = false,
    /** Currently always "lifetime" — the only plan this app sells. */
    val plan: String? = null,
    val paidAt: Long? = null,
) {
    companion object {
        val NONE = BillingStatus()
    }
}
