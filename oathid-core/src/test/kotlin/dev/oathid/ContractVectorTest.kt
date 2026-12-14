package dev.oathid

import dev.oathid.internal.HttpResponse
import dev.oathid.internal.bool
import dev.oathid.internal.long
import dev.oathid.internal.obj
import dev.oathid.internal.objects
import dev.oathid.internal.string
import dev.oathid.internal.strings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Headers
import org.testng.SkipException
import org.testng.annotations.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Runs the contract test vectors of oathid/oathid (SDK plan, section 5.2) from the copy in
 * openapi/vectors/. The format is in openapi/vectors/README.md.
 *
 * Each test runs all vectors of one file and reports each vector that fails.
 */
class ContractVectorTest {
    private val dir: File? = System.getProperty("oathid.vectors")?.let { File(it) }

    private fun vectors(name: String): List<JsonObject> {
        val index = dir?.resolve("index.json")
        if (index == null || !index.isFile) {
            val source = System.getProperty("oathid.source")?.let { File(it) }
            if (source != null && source.isFile && source.readText().contains("\nvectors:")) {
                fail("openapi/SOURCE names vectors, but ${dir?.path} has no index.json")
            }
            throw SkipException("The copy of the contract has no vectors (oathid/oathid#155). Run scripts/contract.sh sync.")
        }
        val format = jsonObject(index.readText()).long("format")
        assertEquals(1L, format, "unknown format of the vectors: the SDK must stop (README.md, \"Versions\")")
        val file = jsonObject(dir.resolve(name).readText())
        assertEquals(1L, file.long("format"), "unknown format of $name")
        val vectors = file.objects("vectors")
        assertTrue(vectors.isNotEmpty(), "$name has no vectors")
        return vectors
    }

    private fun runAll(name: String, check: (JsonObject) -> Unit) {
        val failures = mutableListOf<String>()
        for (v in vectors(name)) {
            try {
                check(v)
            } catch (e: Throwable) {
                failures += "${v.string("id")}: ${e.message}"
            }
        }
        if (failures.isNotEmpty()) fail("${failures.size} vectors of $name failed:\n" + failures.joinToString("\n"))
    }

    @Test
    fun flows() = runAll("flows.json") { responseVector(it) }

    @Test
    fun compat() = runAll("compat.json") { responseVector(it) }

    @Test
    fun problems() = runAll("problems.json") { responseVector(it) }

    @Test
    fun pkce() = runAll("pkce.json") { v ->
        val verifier = v.string("code_verifier")!!
        v.string("verifier_octets")?.let { assertEquals(verifier, Base64Url.encode(hex(it)), "verifier of the octets") }
        assertEquals(v.string("code_challenge"), Pkce.challenge(verifier), "challenge")
        assertEquals("S256", v.string("code_challenge_method"))
    }

    @Test
    fun base64url() = runAll("base64url.json") { v ->
        val text = v.string("base64url")!!
        if (v.bool("valid") == true) {
            val bytes = hex(v.string("bytes")!!)
            assertEquals(text, Base64Url.encode(bytes), "encode")
            assertEquals(v.string("bytes"), hex(Base64Url.decode(text)), "decode")
        } else {
            val decoded = runCatching { Base64Url.decode(text) }
            assertTrue(decoded.isFailure, "the decode of an incorrect value must fail")
        }
    }

    @Test
    fun webauthnOptions() = runAll("webauthn.json") { v ->
        when (v.string("kind")) {
            "request_options", "creation_options" -> {
                val options = v.obj("json")!!
                for (b in v.objects("binary")) {
                    val value = pointer(options, b.string("pointer")!!) as? JsonPrimitive ?: error("no value at ${b.string("pointer")}")
                    assertEquals(b.string("bytes"), hex(Base64Url.decode(value.content)), b.string("pointer"))
                }
            }
            "registration", "assertion" -> {
                val bytes = v.objects("binary").associate { it.string("pointer")!! to hex(it.string("bytes")!!) }
                val expected = v.obj("json")!!
                val built = if (v.string("kind") == "registration") {
                    PasskeyCredentials.registration(
                        rawId = bytes.getValue("/rawId"),
                        clientDataJson = bytes.getValue("/response/clientDataJSON"),
                        attestationObject = bytes.getValue("/response/attestationObject"),
                        transports = expected.obj("response")!!.strings("transports"),
                        authenticatorAttachment = expected.string("authenticatorAttachment"),
                    )
                } else {
                    PasskeyCredentials.assertion(
                        rawId = bytes.getValue("/rawId"),
                        clientDataJson = bytes.getValue("/response/clientDataJSON"),
                        authenticatorData = bytes.getValue("/response/authenticatorData"),
                        signature = bytes.getValue("/response/signature"),
                        userHandle = bytes["/response/userHandle"],
                        authenticatorAttachment = expected.string("authenticatorAttachment"),
                    )
                }
                // Each member of the vector must have the same value. The SDK can add members.
                fun compare(e: JsonObject, a: JsonObject, at: String) {
                    for ((k, value) in e) {
                        if (value is JsonObject) compare(value, a[k] as? JsonObject ?: error("no $at/$k"), "$at/$k")
                        else assertEquals(value, a[k], "$at/$k")
                    }
                }
                compare(expected, built, "")
            }
            else -> error("unknown kind ${v.string("kind")}")
        }
    }

    @Test
    fun wwwAuthenticate() = runAll("www-authenticate.json") { v ->
        val challenge = StepUpChallenge.parse(v.strings("headers"))
        val expect = v.obj("expect")!!
        assertEquals(expect.bool("step_up"), challenge != null, "step_up")
        assertEquals(expect.string("acr_values"), challenge?.acrValues?.takeIf { it.isNotEmpty() }?.joinToString(" "), "acr_values")
        assertEquals(expect.long("max_age"), challenge?.maxAge, "max_age")
    }

    @Test
    fun requests() = runAll("requests.json") { v -> runBlocking { RequestVectors.run(v) } }

    private fun responseVector(v: JsonObject) {
        val response = v.obj("response")!!
        val headers = Headers.Builder().apply {
            response.obj("headers")?.forEach { (k, value) -> add(k, (value as JsonPrimitive).content) }
        }.build()
        val body = response["body"]?.takeIf { it !is JsonNull }?.toString() ?: response.string("body_text")
        val http = HttpResponse(response.long("status")!!.toInt(), body, headers, traceId = "")
        val expect = v.obj("expect")!!
        val source = v.string("source")
        when (expect.string("outcome")) {
            "flow" -> {
                assertEquals("flow_api", source)
                val decoded = decodeFlowResponse(http)
                compareFlow(expect.obj("flow")!!, decoded)
                expect.strings("unknown").forEach { assertUnknown(decoded.flow, it) }
            }
            "error" -> {
                val error: OathIDException = when (source) {
                    "flow_api" -> runCatching { decodeFlowResponse(http) }.exceptionOrNull() as? OathIDException
                        ?: error("no error")
                    "token_endpoint" -> errorFromResponse(
                        ErrorSource.TOKEN_ENDPOINT, http.status, http.body, headers["Retry-After"], headers.values("WWW-Authenticate"), null,
                    )
                    "resource_server" -> errorFromResponse(
                        ErrorSource.RESOURCE_SERVER, http.status, http.body, headers["Retry-After"], headers.values("WWW-Authenticate"), null,
                    )
                    else -> error("unknown source $source")
                }
                compareError(expect, error)
            }
            else -> error("unknown outcome ${expect.string("outcome")}")
        }
    }

    private fun compareFlow(e: JsonObject, decoded: DecodedFlow) {
        val flow = decoded.flow
        assertEquals(e.string("id"), flow.id, "id")
        assertEquals(e.string("type"), flow.type.value, "type")
        assertEquals(e.string("mode"), flow.mode.value, "mode")
        assertEquals(e.string("state"), flow.state.value, "state")
        assertEquals(e.string("flow_token"), decoded.flowToken, "flow_token")
        assertEquals(e.string("csrf_token"), flow.json.string("csrf_token"), "csrf_token")
        assertTrue("flow_token" !in flow.json, "Flow.json must not have the flow token")
        val step = e.obj("step")
        if (step == null) {
            assertEquals(null, flow.step, "step")
        } else {
            val s = flow.step ?: error("no step")
            assertEquals(step.string("name"), s.name, "step name")
            assertEquals(step.strings("messages"), s.messages.map { it.key }, "step messages")
            val nodes = step.objects("nodes")
            assertEquals(nodes.size, s.nodes.size, "number of nodes")
            nodes.forEachIndexed { i, n ->
                val node = s.nodes[i]
                assertEquals(n.string("type"), node.type, "type of node $i")
                assertEquals(n.string("name"), node.name, "name of node $i")
                assertEquals(n.string("group"), node.group, "group of node $i")
                assertEquals(n.strings("messages"), node.messages.map { it.key }, "messages of node $i")
            }
        }
        assertEquals(e.string("result"), flow.result?.type, "result")
    }

    /* A value that the contract does not have stays as an unknown value with its text. */
    private fun assertUnknown(flow: Flow, ptr: String) {
        val parts = ptr.trim('/').split('/')
        val value: WireValue? = when {
            ptr == "/type" -> flow.type
            ptr == "/mode" -> flow.mode
            ptr == "/state" -> flow.state
            ptr == "/result/type" -> {
                assertTrue(flow.result is FlowResult.Unknown, "result must be Unknown")
                null
            }
            parts.size == 4 && parts[0] == "step" && parts[1] == "nodes" && parts[3] == "type" -> {
                val node = flow.step!!.nodes[parts[2].toInt()]
                assertTrue(node is Node.Unknown, "node ${parts[2]} must be Unknown")
                assertEquals(pointer(flow.json, ptr).let { (it as JsonPrimitive).content }, node.type)
                null
            }
            parts.size == 4 && parts[0] == "step" && parts[1] == "nodes" -> {
                val node = flow.step!!.nodes[parts[2].toInt()]
                when (parts[3]) {
                    "input_type" -> (node as Node.Input).inputType
                    "mediation" -> (node as Node.Passkey).mediation
                    "ceremony" -> (node as Node.Passkey).ceremony
                    else -> error("unknown pointer $ptr")
                }
            }
            parts.size == 6 && parts[3] == "messages" && parts[5] == "type" ->
                flow.step!!.nodes[parts[2].toInt()].messages[parts[4].toInt()].type
            else -> error("unknown pointer $ptr")
        }
        if (value != null) {
            assertTrue(!value.isKnown, "$ptr must be an unknown value")
            assertEquals((pointer(flow.json, ptr) as JsonPrimitive).content, value.value, "text of $ptr")
        }
    }

    private fun compareError(e: JsonObject, error: OathIDException) {
        val expected = e.obj("error")!!.string("native")!!.removeSuffix("Error") + "Exception"
        assertEquals(expected, error::class.simpleName, "error type")
        assertEquals(e.string("code"), error.code, "code")
        val status = when (error) {
            is ProblemException -> error.status
            is SessionEndedException -> error.status
            is StepUpRequiredException -> error.status
            else -> null
        }
        assertEquals(e.long("status")?.toInt(), status, "status")
        assertEquals(e.string("trace_id"), error.traceId, "trace_id")
        assertEquals(e.long("retry_after"), (error as? RateLimitedException)?.retryAfter, "retry_after")
        val maxAge = when (error) {
            is ReauthenticationRequiredException -> error.maxAge?.toLong()
            is StepUpRequiredException -> error.maxAge
            else -> null
        }
        assertEquals(e.long("max_age"), maxAge, "max_age")
        assertEquals(
            e.string("acr_values"),
            (error as? StepUpRequiredException)?.acrValues?.takeIf { it.isNotEmpty() }?.joinToString(" "),
            "acr_values",
        )
    }
}

/** The value at a JSON Pointer (RFC 6901), or null. */
internal fun pointer(root: JsonElement, ptr: String): JsonElement? {
    var current: JsonElement? = root
    if (ptr.isEmpty()) return root
    for (raw in ptr.removePrefix("/").split('/')) {
        val token = raw.replace("~1", "/").replace("~0", "~")
        current = when (current) {
            is JsonObject -> current[token]
            is JsonArray -> current.getOrNull(token.toInt())
            else -> null
        }
    }
    return current
}

internal fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
