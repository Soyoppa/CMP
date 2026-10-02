package org.example.project.repository

import org.example.project.data.billing.BillingCheckoutClient
import org.example.project.data.billing.BillingStore
import org.example.project.model.BillingStatus

/**
 * Paid cloud sync: reads an account's [BillingStatus] and starts a PayMongo checkout for it.
 * Web-only by design (see `SETUP.md` "Paid cloud sync") — the native apps never call
 * [startCheckout]; they send people to the web app instead ([org.example.project.util.UrlOpener]).
 */
class BillingRepository(
    private val store: BillingStore,
    private val checkout: BillingCheckoutClient,
) {
    suspend fun load(uid: String): BillingStatus = store.load(uid)

    /** The PayMongo checkout page for the signed-in account. */
    suspend fun startCheckout(): Result<String> = runCatching { checkout.createCheckoutLink() }
}
