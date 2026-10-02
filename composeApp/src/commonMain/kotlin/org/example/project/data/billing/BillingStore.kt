package org.example.project.data.billing

import org.example.project.data.firestore.FirestoreRestClient
import org.example.project.data.firestore.boolean
import org.example.project.data.firestore.number
import org.example.project.data.firestore.string
import org.example.project.model.BillingStatus

/**
 * Reads whether an account has paid for cloud sync, from `users/{uid}/settings/billing`.
 * Write-only by the `paymongoWebhook` Cloud Function (via the Admin SDK, which bypasses
 * `firestore.rules`); clients can read their own doc but never write it — see `firestore.rules`.
 *
 * Fails closed: any read error, or a missing document (never paid), reads as not entitled.
 */
class BillingStore(private val firestore: FirestoreRestClient) {

    suspend fun load(uid: String): BillingStatus {
        val fields = runCatching { firestore.getDocument(path(uid)) }.getOrNull() ?: return BillingStatus.NONE
        return BillingStatus(
            isActive = fields.boolean(STATUS_ACTIVE) ?: false,
            plan = fields.string(PLAN),
            paidAt = fields.number(PAID_AT)?.toLong(),
        )
    }

    companion object {
        private const val STATUS_ACTIVE = "active"
        private const val PLAN = "plan"
        private const val PAID_AT = "paidAt"
        fun path(uid: String) = "users/$uid/settings/billing"
    }
}
