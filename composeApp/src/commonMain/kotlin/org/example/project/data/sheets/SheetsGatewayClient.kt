package org.example.project.data.sheets

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.example.project.config.ConfigManager
import org.example.project.data.firestore.defaultHttpClient
import org.example.project.util.UserFacingException

data class SheetSyncResult(val rowsSynced: Int, val syncedAt: String?)

/**
 * Talks to the household sheet's Apps Script gateway (apps-script/sheets-gateway.gs) — just to
 * trigger an immediate mirror sync on demand. The gateway itself also runs this on a time-based
 * trigger (every 6 hours); this is the manual "sync now" the Settings screen offers granted
 * accounts.
 *
 * Every request carries the caller's Firebase ID token; the gateway verifies it server-side and
 * checks the uid against its allow-list, so the spreadsheet itself stays private and the app
 * ships no Sheets API key.
 *
 * Requests are `POST` with a `text/plain` JSON body: that's a CORS "simple request", so browsers
 * send it without a preflight (Apps Script can't answer one). Works on every platform — see
 * [call] for the redirect Apps Script replies with.
 */
class SheetsGatewayClient(
    private val idToken: suspend () -> String?,
    private val gatewayUrl: () -> String = { ConfigManager.getConfig().sheetsGatewayUrl },
    private val http: HttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Pulls this account's (and every other granted account's) Firestore ledger into the sheet now. */
    suspend fun forceSync(): SheetSyncResult {
        val reply = call("sync")
        return SheetSyncResult(
            rowsSynced = reply["synced"]?.jsonPrimitive?.intOrNull ?: 0,
            syncedAt = reply["at"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private suspend fun call(action: String): JsonObject {
        val url = gatewayUrl()
        if (url.isBlank()) throw UserFacingException("The shared sheet isn't configured on this build.")
        val token = idToken() ?: throw UserFacingException("Please sign in again.")

        val body = JsonObject(mapOf("action" to JsonPrimitive(action), "idToken" to JsonPrimitive(token))).toString()

        val response = try {
            val posted = http.post(url) { setBody(TextContent(body, ContentType.Text.Plain)) }
            // Apps Script answers a POST with a 302 to a one-time result URL. Browsers follow it
            // (as a GET) on their own; Ktor on Android/iOS/desktop doesn't follow redirects for
            // POST, so fetch the result ourselves. The script has already run at this point.
            val location = posted.headers[HttpHeaders.Location]
            if (posted.status.value in 301..303 && location != null) http.get(location) else posted
        } catch (e: Exception) {
            throw UserFacingException("Couldn't reach the shared sheet. Check your connection and try again.")
        }
        val text = response.bodyAsText()
        val reply = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (!response.status.isSuccess() || reply == null) {
            val isWebPage = text.trimStart().startsWith("<")
            throw UserFacingException(
                if (isWebPage) {
                    // An HTML page means the URL isn't running sheets-gateway.gs (old script, the
                    // deployment wasn't updated, or access isn't "Anyone") — retrying won't help.
                    "The shared sheet isn't set up correctly. Redeploy the Sheets gateway script and check its URL."
                } else {
                    "The shared sheet returned an unexpected response. Please try again."
                }
            )
        }
        if (reply["success"]?.jsonPrimitive?.booleanOrNull != true) {
            val error = reply["error"]?.jsonPrimitive?.contentOrNull
            throw UserFacingException(
                when (error) {
                    "Unauthorized" -> "This account doesn't have access to the shared sheet."
                    else -> "The shared sheet rejected the request: ${error ?: "unknown error"}"
                }
            )
        }
        return reply
    }
}
