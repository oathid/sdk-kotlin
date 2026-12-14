package dev.oathid

import dev.oathid.internal.long
import dev.oathid.internal.obj
import dev.oathid.internal.string
import dev.oathid.internal.strings
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The request vectors (requests.json): the SDK gets the `params` of a vector, and the test
 * compares the HTTP request that the SDK sends with `request`.
 */
internal object RequestVectors {
    suspend fun run(v: JsonObject) {
        TestServer().use { server ->
            val params = v.obj("params")!!
            val expected = v.obj("request")!!
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store, locales = emptyList())
            val flows = oathid.flows
            // A request of a settings or step_up flow sends the access token of its session.
            params.string("access_token")?.let { token -> flows.accessToken = { token } }
            when (val operation = v.string("operation")) {
                "startFlow" -> {
                    server.enqueue(201, flowJson(flowToken = "dGVzdA"))
                    val token = params.string("access_token")
                    if (token != null) flows.accessToken = { token }
                    flows.startNative(
                        type = params.string("type")!!,
                        codeVerifier = params.string("code_verifier"),
                        scope = params.string("scope"),
                        state = params.string("state"),
                        nonce = params.string("nonce"),
                        redirectUri = params.string("redirect_uri"),
                        locale = params.string("locale"),
                        acrValues = params.string("acr_values"),
                        maxAge = params.long("max_age"),
                        session = token != null,
                    )
                }
                "getFlow" -> {
                    seedActiveFlow(store, params)
                    server.enqueue(200, flowJson(id = params.string("flow_id")!!))
                    flows.resume()
                }
                "submitFlow" -> {
                    seedActiveFlow(store, params)
                    val body = expected.obj("body")!!
                    server.enqueue(200, flowJson(id = params.string("flow_id")!!, step = "next"))
                    val flow = Flow.parse(jsonObject(flowJson(id = params.string("flow_id")!!, step = body.string("step"))))!!
                    flows.submit(flow, body.obj("values")!!)
                }
                "cancelFlow" -> {
                    seedActiveFlow(store, params)
                    server.enqueue(204, null, emptyMap())
                    flows.cancel()
                }
                "getSession" -> {
                    seedTokens(store, params.string("access_token")!!, null, System.currentTimeMillis() / 1000 + 900)
                    server.enqueue(200, """{"id":"ses_01","identity":{"id":"idn_01","traits":{},"identifiers":[]},"amr":["otp"],"acr":"urn:oathid:aal1"}""")
                    oathid.session.current()
                }
                "deleteSession" -> {
                    seedTokens(store, params.string("access_token")!!, null, System.currentTimeMillis() / 1000 + 900)
                    server.enqueue(204, null, emptyMap())
                    oathid.session.signOut()
                }
                else -> error("the operation $operation is not in the SDK at this time")
            }
            compare(expected, server.take())
        }
    }

    private suspend fun seedActiveFlow(store: SecureStore, params: JsonObject) {
        val active = ActiveFlow(
            flowId = params.string("flow_id")!!,
            flowToken = params.string("flow_token")!!,
            type = params.string("flow_type") ?: "sign_in",
            traceId = "4bf92f3577b34da6a3ce929d0e0e4736",
            codeVerifier = null,
            state = null,
            nonce = null,
            scope = null,
            redirectUri = null,
            expiresAt = null,
        )
        store.write(FlowClient.ACTIVE_FLOW_KEY, active.toJson())
    }

    private fun compare(expected: JsonObject, actual: mockwebserver3.RecordedRequest) {
        assertEquals(expected.string("method"), actual.method, "method")
        assertEquals(expected.string("path"), actual.target, "path")
        expected.obj("headers")?.forEach { (name, rule) ->
            val value = actual.headers[name] ?: error("no header $name")
            val r = rule as JsonObject
            r.string("value")?.let { assertEquals(it, value, "header $name") }
            r.string("pattern")?.let { assertTrue(Regex(it).matches(value), "header $name: $value does not match $it") }
        }
        expected.strings("absent_headers").forEach { assertNull(actual.headers[it], "header $it must be absent") }
        val body: JsonElement? = expected["body"]?.takeIf { it !is JsonNull }
        val actualBody = actual.body?.utf8()?.takeIf { it.isNotEmpty() }
        if (body == null) {
            assertNull(actualBody, "body")
        } else {
            assertEquals(body, parseJson(actualBody ?: error("no body")), "body")
        }
    }
}
