package dev.oathid

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.testng.annotations.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StepUpTest {
    @Test
    fun `the interceptor adds the token and refreshes one time after a 401`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(401, null, emptyMap())
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3"))
            server.enqueue(200, """{"ok":true}""")
            val client = OkHttpClient.Builder().addInterceptor(AccessTokenInterceptor(oathid.session)).build()
            client.newCall(Request.Builder().url(server.issuer + "/api/orders").build()).execute().use { assertEquals(200, it.code) }
            assertEquals("Bearer b2xk", server.take().headers["Authorization"])
            assertEquals("/oauth2/token", server.take().target)
            assertEquals("Bearer bmV3", server.take().headers["Authorization"])
        }
    }

    @Test
    fun `a step-up challenge stays in the response and gives the acr values`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            val challenge = """Bearer error="insufficient_user_authentication", acr_values="urn:oathid:aal2", max_age=300"""
            server.enqueue(401, null, mapOf("WWW-Authenticate" to challenge))
            val client = OkHttpClient.Builder().addInterceptor(AccessTokenInterceptor(oathid.session)).build()
            client.newCall(Request.Builder().url(server.issuer + "/api/transfer").build()).execute().use { response ->
                assertEquals(401, response.code)
                val error = assertNotNull(AccessTokenInterceptor.stepUpRequired(response))
                assertEquals(listOf("urn:oathid:aal2"), error.acrValues)
                assertEquals(300L, error.maxAge)
            }
            assertEquals(1, server.requestCount, "no refresh for a step-up challenge")
        }
    }

    @Test
    fun `startStepUp starts a step_up flow with the acr values and the max age`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(201, flowJson(step = "step_up", flowToken = "dG9rZW4"))
            oathid.flows.startStepUp(StepUpRequiredException(listOf("urn:oathid:aal2"), 300))
            val body = jsonObject(server.take().body!!.utf8())
            assertEquals("step_up", (body["type"] as kotlinx.serialization.json.JsonPrimitive).content)
            assertEquals("urn:oathid:aal2", (body["acr_values"] as kotlinx.serialization.json.JsonPrimitive).content)
            assertEquals("300", body["max_age"].toString())
            assertNull(AccessTokenInterceptor.stepUpRequired(okhttp3.Response.Builder()
                .request(Request.Builder().url(server.issuer).build()).protocol(okhttp3.Protocol.HTTP_1_1).code(401).message("x").build()))
        }
    }

    @Test
    fun `the interceptor gives an IOException when the app is signed out`() = runBlocking {
        TestServer().use { server ->
            val oathid = testOathID(server)
            val client = OkHttpClient.Builder().addInterceptor(AccessTokenInterceptor(oathid.session)).build()
            val error = kotlin.test.assertFailsWith<OathIDIOException> {
                client.newCall(Request.Builder().url(server.issuer + "/api").build()).execute()
            }
            assertEquals(ClientErrorCodes.SIGNED_OUT, error.error.code)
            assertEquals(0, server.requestCount)
        }
    }
}
