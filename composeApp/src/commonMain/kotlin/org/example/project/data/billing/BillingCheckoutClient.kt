package org.example.project.data.billing

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.example.project.data.firestore.defaultHttpClient
import org.example.project.util.UserFacingException

@Serializable
private data class CheckoutLinkResponse(val checkoutUrl: String)

/**
 * Calls the `createCheckoutLink` Cloud Function to start a PayMongo payment for the signed-in
 * account (see `functions/src/index.ts` and `SETUP.md` "Paid cloud sync"). A plain authenticated
 * HTTPS endpoint, not a Firebase Callable Function — one request shape works the same from every
 * KMP target instead of needing the callable wire format reimplemented per platform.
 */
class BillingCheckoutClient(
    private val functionsBaseUrl: () -> String,
    private val idToken: suspend (forceRefresh: Boolean) -> String?,
    private val http: HttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The PayMongo checkout page to send the user to. */
    suspend fun createCheckoutLink(): String {
        val token = idToken(false) ?: throw UserFacingException("Please sign in again.")
        val response = http.post("${functionsBaseUrl()}/createCheckoutLink") { bearerAuth(token) }
        val body = requireSuccess(response)
        return runCatching { json.decodeFromString(CheckoutLinkResponse.serializer(), body).checkoutUrl }
            .getOrElse { throw UserFacingException("Couldn't start checkout. Please try again.") }
    }

    private suspend fun requireSuccess(response: HttpResponse): String {
        val body = response.bodyAsText()
        if (response.status.isSuccess()) return body
        throw UserFacingException(
            when (response.status) {
                HttpStatusCode.Unauthorized -> "Your session expired. Please sign in again."
                HttpStatusCode.Conflict -> "This account already has cloud sync."
                else -> "Couldn't reach the payment service. Please try again."
            }
        )
    }
}
