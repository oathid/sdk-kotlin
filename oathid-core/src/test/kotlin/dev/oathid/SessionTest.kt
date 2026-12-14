package dev.oathid

import dev.oathid.internal.string
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.RecordedRequest
import org.testng.annotations.Test
import java.net.URLDecoder
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionTest {
    private fun form(request: RecordedRequest): Map<String, String> = request.body!!.utf8().split('&').associate {
        val (k, v) = it.split('=', limit = 2)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    /* Starts a sign-in and gives the start request body (state and nonce). */
    private suspend fun signIn(server: TestServer, oathid: OathID, nonceOverride: String? = null, aud: String = "cli_sample"): RecordedRequest {
        server.enqueue(201, flowJson(flowToken = "dG9rZW4"))
        var flow = oathid.flows.start(FlowType.SIGN_IN)
        val start = jsonObject(server.take().body!!.utf8())
        val state = start.string("state")!!
        server.enqueue(200, flowJson(step = null, state = "completed", result = """{"type":"authorization_code","code":"Y29kZQ","state":"$state"}"""))
        server.enqueue(200, tokenResponse(server.issuer, nonceOverride ?: start.string("nonce"), aud = aud))
        flow = oathid.flows.submit(flow, mapOf("code" to "123456"))
        assertTrue(flow.isFinished)
        server.take() // the submit
        val token = server.take()
        val values = form(token)
        assertEquals(Pkce.challenge(values["code_verifier"]!!), start.string("code_challenge"), "the verifier of the start")
        return token
    }

    @Test
    fun `a completed flow gets the tokens with the code and the PKCE verifier`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            val token = signIn(server, oathid)
            assertEquals("/oauth2/token", token.target)
            val values = form(token)
            assertEquals("authorization_code", values["grant_type"])
            assertEquals("Y29kZQ", values["code"])
            assertEquals("cli_sample", values["client_id"])
            assertNull(values["client_secret"])
            assertTrue(oathid.session.isSignedIn())
            assertEquals("YWNjZXNzLTE", oathid.session.accessToken())
            assertEquals("idn_01", oathid.session.idTokenClaims()?.string("sub"))
            assertNull(store.read(FlowClient.ACTIVE_FLOW_KEY), "the flow is not active after the code")
        }
    }

    @Test
    fun `an ID token with a different nonce is refused`() = runBlocking {
        TestServer().use { server ->
            val oathid = testOathID(server)
            val error = assertFailsWith<OathIDException> { signIn(server, oathid, nonceOverride = "other") }
            assertEquals(ClientErrorCodes.ID_TOKEN_INVALID, error.code)
            assertFalse(oathid.session.isSignedIn())
        }
    }

    @Test
    fun `an ID token for a different client is refused`() = runBlocking {
        TestServer().use { server ->
            val oathid = testOathID(server)
            val error = assertFailsWith<OathIDException> { signIn(server, oathid, aud = "cli_other") }
            assertEquals(ClientErrorCodes.ID_TOKEN_INVALID, error.code)
        }
    }

    @Test
    fun `parallel calls send only one refresh request`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = 0)
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3", refreshToken = "cmVmcmVzaC0x"))
            val tokens = (1..20).map { async { oathid.session.accessToken() } }.awaitAll()
            assertEquals(List(20) { "bmV3" }, tokens)
            assertEquals(1, server.requestCount, "one refresh request")
            val values = form(server.take())
            assertEquals("refresh_token", values["grant_type"])
            assertEquals("cmVmcmVzaC0w", values["refresh_token"])
        }
    }

    @Test
    fun `the store has the new refresh token before the app gets the new access token`() = runBlocking {
        TestServer().use { server ->
            val events = Collections.synchronizedList(mutableListOf<String>())
            val inner = InMemorySecureStore()
            val store = object : SecureStore by inner {
                override suspend fun write(key: String, value: String) {
                    delay(50) // a slow store
                    inner.write(key, value)
                    TokenSet.fromJson(value)?.let { events += "stored ${it.refreshToken}" }
                }
            }
            val oathid = testOathID(server, store)
            seedTokens(inner, "b2xk", "cmVmcmVzaC0w", expiresAt = 0)
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3", refreshToken = "cmVmcmVzaC0x"))
            val token = oathid.session.accessToken()
            events += "returned $token"
            assertEquals(listOf("stored cmVmcmVzaC0x", "returned bmV3"), events)
        }
    }

    @Test
    fun `a store that cannot write the new tokens gives no access token`(): Unit = runBlocking {
        TestServer().use { server ->
            val inner = InMemorySecureStore()
            val store = object : SecureStore by inner {
                override suspend fun write(key: String, value: String) = throw IllegalStateException("disk full")
            }
            val oathid = testOathID(server, store)
            seedTokens(inner, "b2xk", "cmVmcmVzaC0w", expiresAt = 0)
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3"))
            assertFailsWith<IllegalStateException> { oathid.session.accessToken() }
        }
    }

    @Test
    fun `invalid_grant ends the session and empties the store`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = 0)
            server.enqueue(400, """{"error":"invalid_grant"}""")
            val error = assertFailsWith<SessionEndedException> { oathid.session.accessToken() }
            assertEquals("invalid_grant", error.code)
            assertNull(store.read(SessionManager.TOKENS_KEY))
            assertFalse(oathid.session.isSignedIn())
        }
    }

    @Test
    fun `a 401 of a session request gives one refresh and one more request`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(401, """{"code":"unauthenticated","title":"t","status":401}""", mapOf("Content-Type" to "application/problem+json"))
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3"))
            server.enqueue(200, """{"id":"ses_01","identity":{"id":"idn_01","traits":{"name":"Ada"},"identifiers":[{"type":"email","value":"ada@example.com","verified":true}]},"amr":["hwk","user"],"acr":"urn:oathid:aal2"}""")
            val session = oathid.session.current()
            assertEquals("ses_01", session.id)
            assertEquals("urn:oathid:aal2", session.acr)
            assertEquals(listOf("hwk", "user"), session.amr)
            assertEquals("Bearer b2xk", server.take().headers["Authorization"])
            assertEquals("/oauth2/token", server.take().target)
            assertEquals("Bearer bmV3", server.take().headers["Authorization"])
        }
    }

    @Test
    fun `a second 401 ends the session`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            val unauthenticated = """{"code":"unauthenticated","title":"t","status":401}"""
            server.enqueue(401, unauthenticated, mapOf("Content-Type" to "application/problem+json"))
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3"))
            server.enqueue(401, unauthenticated, mapOf("Content-Type" to "application/problem+json"))
            assertFailsWith<SessionEndedException> { oathid.session.current() }
            assertFalse(oathid.session.isSignedIn())
        }
    }

    @Test
    fun `sign-out ends the session, revokes the refresh token and empties the store`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(204, null, emptyMap())
            server.enqueue(200, null, emptyMap())
            oathid.session.signOut()
            val delete = server.take()
            assertEquals("DELETE", delete.method)
            assertEquals("/v1/session", delete.target)
            assertEquals("Bearer b2xk", delete.headers["Authorization"])
            val revoke = server.take()
            assertEquals("/oauth2/revoke", revoke.target)
            assertEquals(mapOf("token" to "cmVmcmVzaC0w", "token_type_hint" to "refresh_token", "client_id" to "cli_sample"), form(revoke))
            assertNull(store.read(SessionManager.TOKENS_KEY))
        }
    }

    @Test
    fun `sign-out empties the store also without the server`() = runBlocking {
        val server = TestServer()
        val store = InMemorySecureStore()
        val oathid = testOathID(server, store)
        seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
        server.close()
        oathid.session.signOut()
        assertNull(store.read(SessionManager.TOKENS_KEY))
    }

    @Test
    fun `the export without a recent sign-in gives the max age for the step-up`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(403, """{"code":"reauthentication_required","title":"t","status":403,"max_age":900}""", mapOf("Content-Type" to "application/problem+json"))
            val error = assertFailsWith<ReauthenticationRequiredException> { oathid.session.exportData() }
            assertEquals(900, error.maxAge)
            server.enqueue(200, """{"identity":{}}""", mapOf("Content-Type" to "application/json", "Content-Disposition" to "attachment; filename=\"oathid-export.json\""))
            val export = oathid.session.exportData()
            assertEquals("oathid-export.json", export.filename)
            assertEquals("""{"identity":{}}""", String(export.data))
        }
    }

    @Test
    fun `the session list has the sessions and the cursor`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", null, expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(200, """{"data":[{"id":"ses_01","current":true,"created_at":"2026-12-14T09:00:00Z","authenticated_at":"2026-12-14T09:00:00Z","expires_at":"2027-01-13T09:00:00Z","amr":["otp"],"acr":"urn:oathid:aal1","device":{"user_agent":"okhttp","ip_address":null}}],"next_cursor":"Y3Vy"}""")
            val page = oathid.session.listSessions(limit = 10)
            assertEquals("/v1/sessions?limit=10", server.take().target)
            assertEquals("ses_01", page.data.single().id)
            assertTrue(page.data.single().current)
            assertEquals("Y3Vy", page.nextCursor)
            server.enqueue(204, null, emptyMap())
            oathid.session.revokeSession("ses_02")
            val revoke = server.take()
            assertEquals("DELETE", revoke.method)
            assertEquals("/v1/sessions/ses_02", revoke.target)
        }
    }

    @Test
    fun `an access token without a session gives SessionEndedException`() = runBlocking {
        TestServer().use { server ->
            val error = assertFailsWith<SessionEndedException> { testOathID(server).session.accessToken() }
            assertEquals(ClientErrorCodes.SIGNED_OUT, error.code)
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `a step-up replaces the tokens of the session`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(201, flowJson(step = "step_up", flowToken = "dG9rZW4"))
            var flow = oathid.flows.start(FlowType.STEP_UP, StartOptions(acrValues = listOf("urn:oathid:aal2")))
            val start = server.take()
            assertEquals("Bearer b2xk", start.headers["Authorization"])
            val body = jsonObject(start.body!!.utf8())
            assertEquals("urn:oathid:aal2", body.string("acr_values"))
            server.enqueue(200, flowJson(step = null, state = "completed", result = """{"type":"authorization_code","code":"c3R1cA","state":"${body.string("state")}"}"""))
            server.enqueue(200, tokenResponse(server.issuer, body.string("nonce"), accessToken = "YWFsMg", refreshToken = "cmVmcmVzaC1hYWwy"))
            flow = oathid.flows.submit(flow, mapOf("method" to "totp", "totp_code" to "123456"))
            assertTrue(flow.isFinished)
            assertEquals("YWFsMg", oathid.session.accessToken())
        }
    }

    @Test
    fun `a token request without a response keeps the flow, and resume gets the tokens`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            // No automatic retry of OkHttp: the test needs one request without a response.
            val oathid = OathID.builder(OathIDConfig(server.issuer, "cli_sample")).store(store)
                .httpClient(okhttp3.OkHttpClient.Builder().retryOnConnectionFailure(false).build()).build()
            server.enqueue(201, flowJson(flowToken = "dG9rZW4"))
            val flow = oathid.flows.start(FlowType.SIGN_IN)
            val start = jsonObject(server.take().body!!.utf8())
            val completed = flowJson(step = null, state = "completed", result = """{"type":"authorization_code","code":"Y29kZQ","state":"${start.string("state")}"}""")
            server.enqueue(200, completed)
            server.server.enqueue(mockwebserver3.MockResponse.Builder().onResponseStart(mockwebserver3.SocketEffect.ShutdownConnection).build())
            assertFailsWith<NetworkException> { oathid.flows.submit(flow, mapOf("code" to "123456")) }
            assertFalse(oathid.session.isSignedIn())
            server.enqueue(200, completed)
            server.enqueue(200, tokenResponse(server.issuer, start.string("nonce")))
            assertTrue(oathid.flows.resume()!!.isFinished)
            assertTrue(oathid.session.isSignedIn())
            assertNull(store.read(FlowClient.ACTIVE_FLOW_KEY))
        }
    }

    @Test
    fun `a second 401 without a problem also ends the session`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(401, "<html></html>", mapOf("Content-Type" to "text/html"))
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3"))
            server.enqueue(401, "<html></html>", mapOf("Content-Type" to "text/html"))
            val error = assertFailsWith<SessionEndedException> { oathid.session.current() }
            assertEquals("http_401", error.code)
            assertFalse(oathid.session.isSignedIn())
        }
    }

    @Test
    fun `sign-out with an expired access token refreshes it to end the session`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = 0)
            server.enqueue(200, tokenResponse(server.issuer, null, accessToken = "bmV3", refreshToken = "cmVmcmVzaC0x"))
            server.enqueue(204, null, emptyMap())
            server.enqueue(200, null, emptyMap())
            oathid.session.signOut()
            assertEquals("/oauth2/token", server.take().target)
            assertEquals("Bearer bmV3", server.take().headers["Authorization"])
            assertEquals("cmVmcmVzaC0x", form(server.take())["token"])
            assertNull(store.read(SessionManager.TOKENS_KEY))
        }
    }

    @Test
    fun `plain http is permitted only for a local issuer`() {
        OathIDConfig("http://localhost:8000", "cli_sample")
        OathIDConfig("http://10.0.2.2:8000", "cli_sample")
        OathIDConfig("https://login.example.com/", "cli_sample")
        assertFailsWith<IllegalArgumentException> { OathIDConfig("http://login.example.com", "cli_sample") }
    }

    @Test
    fun `the deletion of the account removes the tokens of the session`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store)
            seedTokens(store, "b2xk", "cmVmcmVzaC0w", expiresAt = System.currentTimeMillis() / 1000 + 900)
            server.enqueue(201, flowJson(step = "delete_account", flowToken = "dG9rZW4"))
            val flow = oathid.flows.start(FlowType.SETTINGS)
            server.enqueue(200, flowJson(step = null, state = "completed", result = """{"type":"signed_out","redirect_to":null}"""))
            val done = oathid.flows.submit(flow, mapOf("confirm" to true, "action" to "delete"))
            assertTrue(done.result is FlowResult.SignedOut)
            assertFalse(oathid.session.isSignedIn())
            assertNull(store.read(SessionManager.TOKENS_KEY))
        }
    }
}
