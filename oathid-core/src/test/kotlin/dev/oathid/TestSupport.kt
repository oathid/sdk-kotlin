package dev.oathid

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** A mock server for the HTTP tests. Each test gets its own server. */
internal class TestServer : AutoCloseable {
    val server: MockWebServer = MockWebServer().apply { start() }

    val issuer: String get() = server.url("/").toString().trimEnd('/')

    fun enqueue(status: Int, body: String? = null, headers: Map<String, String> = mapOf("Content-Type" to "application/json")) {
        val builder = MockResponse.Builder().code(status)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        if (body != null) builder.body(body)
        server.enqueue(builder.build())
    }

    fun enqueueJson(status: Int, body: JsonElement, headers: Map<String, String> = mapOf("Content-Type" to "application/json")) =
        enqueue(status, body.toString(), headers)

    fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "no request" }

    val requestCount: Int get() = server.requestCount

    override fun close() = server.close()
}

/** A logger that keeps each line. */
internal class RecordingLogger : OathIDLogger {
    val lines: MutableList<String> = CopyOnWriteArrayList()

    override fun log(event: String, fields: Map<String, String>) {
        lines += "$event $fields"
    }
}

internal fun testOathID(
    server: TestServer,
    store: SecureStore = InMemorySecureStore(),
    logger: OathIDLogger = OathIDLogger.NONE,
    locales: List<String> = listOf("en"),
    clientId: String = "cli_sample",
    clock: () -> Long = System::currentTimeMillis,
): OathID = OathID.builder(OathIDConfig(server.issuer, clientId))
    .store(store)
    .locales { locales }
    .logger(logger)
    .clock(clock)
    .build()

/** An unsigned JWT with these claims. The SDK does not validate the signature. */
internal fun jwt(claims: String): String =
    Base64Url.encode("""{"alg":"RS256","typ":"JWT"}""".toByteArray()) + "." + Base64Url.encode(claims.toByteArray()) + ".c2ln"

/** A token response of /oauth2/token. */
internal fun tokenResponse(
    issuer: String,
    nonce: String?,
    accessToken: String = "YWNjZXNzLTE",
    refreshToken: String? = "cmVmcmVzaC0x",
    expiresIn: Long = 900,
    aud: String = "cli_sample",
    exp: Long = System.currentTimeMillis() / 1000 + 900,
): String {
    val nonceClaim = if (nonce == null) "" else ""","nonce":"$nonce""""
    val idToken = jwt("""{"iss":"$issuer","sub":"idn_01","aud":"$aud","exp":$exp$nonceClaim}""")
    val refresh = if (refreshToken == null) "" else ""","refresh_token":"$refreshToken""""
    return """{"access_token":"$accessToken","token_type":"Bearer","expires_in":$expiresIn$refresh,"id_token":"$idToken","scope":"openid offline_access"}"""
}

/** Writes tokens to the store, as after a sign-in. */
internal suspend fun seedTokens(store: SecureStore, accessToken: String, refreshToken: String?, expiresAt: Long) {
    store.write(SessionManager.TOKENS_KEY, TokenSet(accessToken, refreshToken, null, expiresAt, "openid offline_access").toJson())
}

internal fun parseJson(text: String): JsonElement = Json.parseToJsonElement(text)

internal fun jsonObject(text: String): JsonObject = parseJson(text) as JsonObject

/** A flow object of native mode, for the tests. */
internal fun flowJson(
    id: String = "flw_01TEST",
    step: String? = "identifier",
    state: String = "active",
    result: String? = null,
    flowToken: String? = null,
    nodes: String = """[{"type":"input","name":"identifier","input_type":"email","required":true,"label":{"key":"field.identifier","text":"Email address"},"messages":[]}]""",
    stepMessages: String = "[]",
): String {
    val stepJson = if (step == null) "null" else """{"name":"$step","nodes":$nodes,"messages":$stepMessages}"""
    val tokenJson = if (flowToken == null) "" else ""","flow_token":"$flowToken""""
    return """{"id":"$id","type":"sign_in","mode":"native","state":"$state","client_id":"cli_sample","return_to":null,""" +
        """"locale":"en","expires_at":"2026-12-14T09:15:00Z"$tokenJson,"step":$stepJson,"result":${result ?: "null"}}"""
}
