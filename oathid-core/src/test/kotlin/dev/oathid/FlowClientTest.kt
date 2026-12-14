package dev.oathid

import dev.oathid.internal.string
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.testng.annotations.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlowClientTest {
    @Test
    fun `start sends a native request with PKCE, state, nonce, scope and the locale`() = runBlocking {
        TestServer().use { server ->
            server.enqueue(201, flowJson(flowToken = "dG9rZW4"))
            val oathid = testOathID(server, locales = listOf("fr-CA", "fr", "en"))
            val flow = oathid.flows.start(FlowType.SIGN_IN)
            assertEquals("flw_01TEST", flow.id)
            assertNull(flow.json["flow_token"], "Flow.json must not have the flow token")

            val request = server.take()
            assertEquals("POST", request.method)
            assertEquals("/v1/flows", request.target)
            assertEquals("fr-CA, fr;q=0.9, en;q=0.8", request.headers["Accept-Language"])
            assertTrue(Regex("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$").matches(request.headers["traceparent"]!!))
            assertNull(request.headers["Authorization"])
            val body = jsonObject(request.body!!.utf8())
            assertEquals("native", body.string("mode"))
            assertEquals("cli_sample", body.string("client_id"))
            assertEquals("S256", body.string("code_challenge_method"))
            assertEquals(43, body.string("code_challenge")!!.length)
            assertEquals("openid offline_access", body.string("scope"))
            assertNotNull(body.string("state"))
            assertNotNull(body.string("nonce"))
            assertEquals("fr-CA", body.string("locale"))
        }
    }

    @Test
    fun `a verification start has PKCE, and no state, nonce or scope`() = runBlocking {
        TestServer().use { server ->
            server.enqueue(201, flowJson(flowToken = "dG9rZW4"))
            testOathID(server, locales = emptyList()).flows.start(FlowType.VERIFICATION)
            val request = server.take()
            assertEquals("application/json", request.headers["Accept"], "Accept is exactly application/json")
            assertEquals("application/json", request.headers["Content-Type"])
            val body = jsonObject(request.body!!.utf8())
            assertEquals(setOf("type", "mode", "client_id", "code_challenge", "code_challenge_method"), body.keys)
            assertEquals("verification", body.string("type"))
        }
    }

    @Test
    fun `a flow continues after a restart of the app with the stored flow token`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            server.enqueue(201, flowJson(flowToken = "c3RvcmVkLXRva2Vu"))
            val first = testOathID(server, store)
            val started = first.flows.start(FlowType.SIGN_IN)
            val traceId = first.flows.traceId()!!
            server.take()

            // A new instance with the same store: the app started again.
            val second = testOathID(server, store)
            server.enqueue(200, flowJson(step = "code"))
            val resumed = second.flows.resume()!!
            assertEquals(started.id, resumed.id)
            assertEquals("code", resumed.step?.name)
            val request = server.take()
            assertEquals("GET", request.method)
            assertEquals("/v1/flows/flw_01TEST", request.target)
            assertEquals("c3RvcmVkLXRva2Vu", request.headers["X-OathID-Flow-Token"])
            assertEquals(traceId, request.headers["traceparent"]!!.split('-')[1], "one trace ID for the flow")

            server.enqueue(200, flowJson(step = "passkey_enroll"))
            val next = second.flows.submit(resumed, mapOf("code" to "123456", "action" to "submit"))
            assertEquals("passkey_enroll", next.step?.name)
            val submit = server.take()
            assertEquals("c3RvcmVkLXRva2Vu", submit.headers["X-OathID-Flow-Token"])
            assertEquals(jsonObject("""{"step":"code","values":{"code":"123456","action":"submit"}}"""), jsonObject(submit.body!!.utf8()))
        }
    }

    @Test
    fun `resume without an active flow returns null`() = runBlocking {
        TestServer().use { server ->
            assertNull(testOathID(server).flows.resume())
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `a submit with values that are not correct gives the flow with messages`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            val nodes = """[{"type":"input","name":"code","input_type":"code","required":true,"label":{"key":"field.code","text":"Code"},""" +
                """"messages":[{"key":"error.code_invalid","text":"The code is not correct.","type":"error"}]}]"""
            server.enqueue(400, flowJson(step = "code", nodes = nodes))
            val flow = oathid.flows.submit(currentFlow("identifier"), mapOf("identifier" to "ada@example.com"))
            assertTrue(flow.hasErrors())
            assertEquals(listOf("error.code_invalid"), flow.messages().map { it.key })
            assertEquals(MessageType.ERROR, flow.messages().single().type)
        }
    }

    @Test
    fun `a 400 problem is an error, not a flow`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(400, """{"type":"about:blank","title":"x","status":400,"code":"invalid_request"}""", mapOf("Content-Type" to "application/problem+json"))
            val error = assertFailsWith<ProblemException> { oathid.flows.submit(currentFlow("identifier"), emptyMap()) }
            assertEquals("invalid_request", error.code)
            assertEquals(400, error.status)
        }
    }

    @Test
    fun `step_mismatch keeps the active flow`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(409, problem(409, "step_mismatch"), problemHeaders)
            assertFailsWith<StepMismatchException> { oathid.flows.submit(currentFlow("identifier"), emptyMap()) }
            server.enqueue(200, flowJson(step = "code"))
            assertEquals("code", oathid.flows.resume()?.step?.name)
        }
    }

    @Test
    fun `flow_expired forgets the active flow`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(410, problem(410, "flow_expired"), problemHeaders)
            assertFailsWith<FlowExpiredException> { oathid.flows.submit(currentFlow("identifier"), emptyMap()) }
            assertNull(oathid.flows.resume())
        }
    }

    @Test
    fun `rate_limited gives the seconds of Retry-After`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(429, problem(429, "rate_limited"), problemHeaders + ("Retry-After" to "30"))
            val error = assertFailsWith<RateLimitedException> { oathid.flows.submit(currentFlow("code"), emptyMap()) }
            assertEquals(30L, error.retryAfter)
            assertEquals("4bf92f3577b34da6a3ce929d0e0e4736", error.traceId)
        }
    }

    @Test
    fun `an authorization code with a different state stops the flow`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(200, flowJson(step = null, state = "completed", result = """{"type":"authorization_code","code":"Y29kZQ","state":"other"}"""))
            val error = assertFailsWith<OathIDException> { oathid.flows.submit(currentFlow("code"), emptyMap()) }
            assertEquals(ClientErrorCodes.STATE_MISMATCH, error.code)
            assertNull(oathid.flows.resume(), "the SDK forgets the flow")
        }
    }

    @Test
    fun `a finished flow is forgotten`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server, type = FlowType.VERIFICATION)
            server.enqueue(200, flowJson(step = null, state = "completed", result = """{"type":"redirect","redirect_to":null}"""))
            val flow = oathid.flows.submit(currentFlow("code"), emptyMap())
            assertTrue(flow.isFinished)
            assertIs<FlowResult.Redirect>(flow.result)
            assertNull(oathid.flows.resume())
        }
    }

    @Test
    fun `settings sends the access token and no PKCE, and tries again after a refresh`() = runBlocking {
        TestServer().use { server ->
            val oathid = testOathID(server)
            var token = "b2xk"
            var refreshes = 0
            oathid.flows.accessToken = { token }
            oathid.flows.onUnauthenticated = { _ ->
                refreshes++
                token = "bmV3"
                true
            }
            server.enqueue(401, problem(401, "unauthenticated"), problemHeaders)
            server.enqueue(201, flowJson(step = "settings", flowToken = "dG9rZW4"))
            oathid.flows.start(FlowType.SETTINGS)
            val first = server.take()
            assertEquals("Bearer b2xk", first.headers["Authorization"])
            val body = jsonObject(first.body!!.utf8())
            assertNull(body["code_challenge"], "settings has no PKCE")
            assertNull(body["state"])
            assertEquals("Bearer bmV3", server.take().headers["Authorization"])
            assertEquals(1, refreshes)
        }
    }

    @Test
    fun `cancel deletes the flow and forgets it`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(204, null, emptyMap())
            oathid.flows.cancel()
            val request = server.take()
            assertEquals("DELETE", request.method)
            assertEquals("dG9rZW4", request.headers["X-OathID-Flow-Token"])
            assertNull(oathid.flows.resume())
        }
    }

    @Test
    fun `a submit for a flow that is not active fails without a request`() = runBlocking {
        TestServer().use { server ->
            val error = assertFailsWith<OathIDException> { testOathID(server).flows.submit(currentFlow("code"), emptyMap()) }
            assertEquals(ClientErrorCodes.NO_FLOW, error.code)
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `no response gives a NetworkException`() = runBlocking {
        val server = TestServer()
        val oathid = testOathID(server)
        server.close()
        val error = assertFailsWith<NetworkException> { oathid.flows.start(FlowType.SIGN_IN) }
        assertEquals("network_error", error.code)
    }

    @Test
    fun `unknown node types, result types and values stay with their text`() {
        val nodes = """[{"type":"captcha","name":"captcha","messages":[]},""" +
            """{"type":"input","name":"x","input_type":"color","required":false,"label":{"key":"k","text":"t"},"messages":[]}]"""
        val flow = Flow.parse(jsonObject(flowJson(state = "paused", nodes = nodes, result = """{"type":"device_code","code":"x"}""")))!!
        assertFalse(flow.state.isKnown)
        assertEquals("paused", flow.state.value)
        val unknown = assertIs<Node.Unknown>(flow.step!!.nodes[0])
        assertEquals("captcha", unknown.type)
        assertEquals(InputType.of("color"), assertIs<Node.Input>(flow.step.nodes[1]).inputType)
        assertFalse(InputType.of("color").isKnown)
        assertEquals("device_code", assertIs<FlowResult.Unknown>(flow.result).type)
        assertTrue(flow.isFinished)
    }

    @Test
    fun `the values of a submit accept the Kotlin types`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            server.enqueue(200, flowJson(step = "next"))
            oathid.flows.submit(
                currentFlow("settings"),
                mapOf("confirm" to true, "n" to 3, "list" to listOf("a"), "obj" to mapOf("k" to JsonPrimitive("v")), "none" to null),
            )
            val values = jsonObject(server.take().body!!.utf8())["values"] as JsonObject
            assertEquals(jsonObject("""{"confirm":true,"n":3,"list":["a"],"obj":{"k":"v"},"none":null}"""), values)
        }
    }

    @Test
    fun `each request of a settings flow sends the access token with the flow token`() = runBlocking {
        TestServer().use { server ->
            val oathid = testOathID(server)
            oathid.flows.accessToken = { "YWNjZXNz" }
            server.enqueue(201, flowJson(step = "settings", flowToken = "dG9rZW4"))
            val flow = oathid.flows.start(FlowType.SETTINGS)
            assertEquals("Bearer YWNjZXNz", server.take().headers["Authorization"])
            server.enqueue(200, flowJson(step = "totp_enroll"))
            oathid.flows.submit(flow, mapOf("action" to "add_totp"))
            server.enqueue(200, flowJson(step = "totp_enroll"))
            oathid.flows.resume()
            server.enqueue(204, null, emptyMap())
            oathid.flows.cancel()
            repeat(3) {
                val request = server.take()
                assertEquals("Bearer YWNjZXNz", request.headers["Authorization"], "${request.method} ${request.target}")
                assertEquals("dG9rZW4", request.headers["X-OathID-Flow-Token"])
            }
            assertEquals(4, server.requestCount, "one request for each call: no second try")
        }
    }

    @Test
    fun `a 401 of a step_up submit gives one refresh and one more request`() = runBlocking {
        TestServer().use { server ->
            val oathid = testOathID(server)
            var token = "b2xk"
            oathid.flows.accessToken = { token }
            oathid.flows.onUnauthenticated = { used ->
                assertEquals("b2xk", used)
                token = "bmV3"
                true
            }
            server.enqueue(201, flowJson(step = "step_up", flowToken = "dG9rZW4"))
            val flow = oathid.flows.start(FlowType.STEP_UP)
            server.take()
            server.enqueue(401, problem(401, "unauthenticated"), problemHeaders)
            server.enqueue(200, flowJson(step = "code"))
            assertEquals("code", oathid.flows.submit(flow, mapOf("method" to "email_code")).step?.name)
            assertEquals("Bearer b2xk", server.take().headers["Authorization"])
            assertEquals("Bearer bmV3", server.take().headers["Authorization"])
        }
    }

    @Test
    fun `a sign-in submit never sends the access token`() = runBlocking {
        TestServer().use { server ->
            val oathid = startedFlow(server)
            oathid.flows.accessToken = { "YWNjZXNz" }
            server.enqueue(401, problem(401, "unauthenticated"), problemHeaders)
            assertFailsWith<SessionEndedException> { oathid.flows.submit(currentFlow("identifier"), emptyMap()) }
            assertEquals(1, server.requestCount - 1)
        }
    }

    private suspend fun startedFlow(server: TestServer, type: FlowType = FlowType.SIGN_IN): OathID {
        val oathid = testOathID(server)
        server.enqueue(201, flowJson(flowToken = "dG9rZW4"))
        oathid.flows.start(type)
        server.take()
        return oathid
    }

    private fun currentFlow(step: String): Flow = Flow.parse(jsonObject(flowJson(step = step)))!!

    private val problemHeaders = mapOf("Content-Type" to "application/problem+json")

    private fun problem(status: Int, code: String): String =
        """{"type":"https://docs.oathid.dev/errors/$code","title":"t","status":$status,"code":"$code","trace_id":"4bf92f3577b34da6a3ce929d0e0e4736"}"""
}
