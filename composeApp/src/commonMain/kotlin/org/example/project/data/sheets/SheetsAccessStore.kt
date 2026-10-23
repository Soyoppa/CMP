package org.example.project.data.sheets

import org.example.project.data.firestore.FirestoreRestClient
import org.example.project.data.firestore.string

/**
 * Whether an account's transactions are mirrored into the household Google Sheet.
 *
 * [granted] means the project owner created `users/{uid}/access/ledger { source: "sheets" }` in
 * the Firebase console; `firestore.rules` makes that document read-only for clients, so nobody can
 * grant it to themselves. The account's own ledger always lives in Firestore regardless — the
 * sheet is a read-only copy the Apps Script gateway pulls on a timer (see
 * `apps-script/sheets-gateway.gs`), not a second place this account's data is written to.
 */
data class SheetsAccess(val granted: Boolean = false) {
    companion object {
        val NONE = SheetsAccess()
    }
}

/**
 * Reads the Sheets grant. Store users never have one.
 *
 * Fails closed: any error, or a build without a gateway URL, reads as no access.
 */
class SheetsAccessStore(
    private val firestore: FirestoreRestClient,
    private val gatewayConfigured: () -> Boolean,
) {

    suspend fun load(uid: String): SheetsAccess {
        if (!gatewayConfigured()) return SheetsAccess.NONE
        val grant = runCatching { firestore.getDocument(grantPath(uid)) }.getOrNull()
        return SheetsAccess(granted = grant?.string("source") == SHEETS_GRANT)
    }

    companion object {
        private const val SHEETS_GRANT = "sheets"
        fun grantPath(uid: String) = "users/$uid/access/ledger"
    }
}
