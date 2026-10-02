package org.example.project.data.billing

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.example.project.util.UserFacingException

class BillingCheckoutClientTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(handler: (HttpRequestData) -> Pair<HttpStatusCode, String>, token: String? = "id-token") =
        BillingCheckoutClient(
            functionsBaseUrl = { "https://us-central1-p.cloudfunctions.net" },
            idToken = { token },
            http = HttpClient(MockEngine { request ->
                requests += request
                val (status, body) = handler(request)
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            }),
        )

    @Test
    fun returnsTheCheckoutUrlAndSendsTheBearerToken() = runTest {
        val url = client({ HttpStatusCode.OK to """{"checkoutUrl":"https://pm.link/abc"}""" }).createCheckoutLink()
        assertEquals("https://pm.link/abc", url)
        assertTrue(requests.single().url.toString().endsWith("/createCheckoutLink"))
        assertEquals("Bearer id-token", requests.single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun aMissingIdTokenFailsWithoutARequest() = runTest {
        val error = assertFailsWith<UserFacingException> { client({ HttpStatusCode.OK to "{}" }, token = null).createCheckoutLink() }
        assertEquals("Please sign in again.", error.message)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun alreadyPaidReadsAsAFriendlyConflictMessage() = runTest {
        val error = assertFailsWith<UserFacingException> {
            client({ HttpStatusCode.Conflict to """{"error":"Already paid"}""" }).createCheckoutLink()
        }
        assertEquals("This account already has cloud sync.", error.message)
    }

    @Test
    fun aServerErrorReadsAsAFriendlyMessage() = runTest {
        val error = assertFailsWith<UserFacingException> {
            client({ HttpStatusCode.BadGateway to """{"error":"boom"}""" }).createCheckoutLink()
        }
        assertEquals("Couldn't reach the payment service. Please try again.", error.message)
    }
}
