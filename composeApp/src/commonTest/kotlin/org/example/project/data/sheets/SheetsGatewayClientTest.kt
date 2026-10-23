package org.example.project.data.sheets

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.example.project.util.UserFacingException

class SheetsGatewayClientTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun gateway(reply: String, token: String? = "id-token") = SheetsGatewayClient(
        idToken = { token },
        gatewayUrl = { "https://script.google.com/macros/s/abc/exec" },
        http = HttpClient(MockEngine { request ->
            requests += request
            respond(reply, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }),
    )

    @Test
    fun forceSyncSendsTokenInPlainTextPostAndParsesResult() = runTest {
        val result = gateway("""{"success":true,"synced":12,"at":"2026-10-23T00:00:00Z"}""").forceSync()
        assertEquals(12, result.rowsSynced)
        assertEquals("2026-10-23T00:00:00Z", result.syncedAt)

        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        val body = request.body as TextContent
        // text/plain keeps it a CORS "simple request" (no preflight, which Apps Script can't answer).
        assertEquals(ContentType.Text.Plain, body.contentType.withoutParameters())
        assertTrue(""""idToken":"id-token"""" in body.text)
        assertTrue(""""action":"sync"""" in body.text)
    }

    @Test
    fun unauthorizedReadsAsAFriendlyError() = runTest {
        val error = assertFailsWith<UserFacingException> {
            gateway("""{"success":false,"error":"Unauthorized"}""").forceSync()
        }
        assertEquals("This account doesn't have access to the shared sheet.", error.message)
    }

    @Test
    fun missingTokenNeverHitsTheNetwork() = runTest {
        assertFailsWith<UserFacingException> { gateway("{}", token = null).forceSync() }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun followsAppsScriptRedirectWithGetOnNativeClients() = runTest {
        val client = SheetsGatewayClient(
            idToken = { "id-token" },
            gatewayUrl = { "https://script.google.com/macros/s/abc/exec" },
            http = HttpClient(MockEngine { request ->
                requests += request
                if (request.method == HttpMethod.Post) {
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://script.googleusercontent.com/echo?x=1"))
                } else {
                    respond("""{"success":true,"synced":3,"at":"2026-10-23T00:00:00Z"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }),
        )
        assertEquals(3, client.forceSync().rowsSynced)
        assertEquals(listOf(HttpMethod.Post, HttpMethod.Get), requests.map { it.method })
        assertEquals("https://script.googleusercontent.com/echo?x=1", requests.last().url.toString())
    }

    @Test
    fun htmlPageFromWrongDeploymentGetsActionableMessage() = runTest {
        val error = assertFailsWith<UserFacingException> {
            gateway("""<!DOCTYPE html><html><head><title>Error</title></head></html>""").forceSync()
        }
        assertEquals(
            "The shared sheet isn't set up correctly. Redeploy the Sheets gateway script and check its URL.",
            error.message,
        )
    }
}
