package org.example.project.data.billing

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import org.example.project.data.firestore.FirestoreRestClient
import org.example.project.model.BillingStatus

class BillingStoreTest {

    private fun store(handler: () -> Pair<HttpStatusCode, String>) = BillingStore(
        FirestoreRestClient(
            projectId = { "p" },
            idToken = { "t" },
            http = HttpClient(MockEngine {
                val (status, body) = handler()
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            }),
        )
    )

    @Test
    fun anActiveDocumentReadsAsEntitled() = runTest {
        val status = store {
            HttpStatusCode.OK to """{"fields":{"active":{"booleanValue":true},"plan":{"stringValue":"lifetime"},
                |"paidAt":{"integerValue":"1700000000000"}}}""".trimMargin()
        }.load("u1")

        assertEquals(BillingStatus(isActive = true, plan = "lifetime", paidAt = 1_700_000_000_000L), status)
    }

    @Test
    fun aMissingDocumentReadsAsNotEntitled() = runTest {
        val status = BillingStore(
            FirestoreRestClient(
                projectId = { "p" },
                idToken = { "t" },
                http = HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }),
            )
        ).load("u1")
        assertEquals(BillingStatus.NONE, status)
    }

    @Test
    fun aReadFailureFailsClosed() = runTest {
        val status = store { HttpStatusCode.InternalServerError to "{}" }.load("u1")
        assertFalse(status.isActive)
    }

    @Test
    fun anInactiveDocumentReadsAsNotEntitled() = runTest {
        val status = store { HttpStatusCode.OK to """{"fields":{"active":{"booleanValue":false}}}""" }.load("u1")
        assertFalse(status.isActive)
    }
}
