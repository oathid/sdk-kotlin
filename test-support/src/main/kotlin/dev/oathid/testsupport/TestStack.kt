package dev.oathid.testsupport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The test stack of test/stack/compose.yaml: the server with the dev seed, and Mailpit.
 *
 * The dev tenant has the issuer `http://localhost:8000`. If the stack has other ports on
 * the computer, [httpClient] sends each request to the port of the stack with the Host
 * header `localhost:8000`.
 */
public class TestStack(
    public val publicPort: Int = System.getProperty("oathid.e2e.publicPort")?.toInt() ?: 8000,
    public val adminPort: Int = System.getProperty("oathid.e2e.adminPort")?.toInt() ?: 8001,
    public val mailpitPort: Int = System.getProperty("oathid.e2e.mailpitPort")?.toInt() ?: 8025,
    /*
     * 127.0.0.1, not localhost: Docker publishes the ports on IPv4 only, and a different
     * program can listen on the same port of ::1.
     */
    public val host: String = System.getProperty("oathid.e2e.host") ?: "127.0.0.1",
) {
    public val issuer: String = "http://localhost:8000"
    public val clientId: String = "cli_sample"
    public val adminKey: String = "oak_dev_local_only_0000000000000000"

    /** The HTTP client for the SDK: the port of the stack, the Host header of the tenant. */
    public val httpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(
            Interceptor { chain ->
                val request = chain.request()
                if (request.url.host == "localhost" && request.url.port == 8000 && (publicPort != 8000 || host != "localhost")) {
                    chain.proceed(
                        request.newBuilder()
                            .url(request.url.newBuilder().host(host).port(publicPort).build())
                            .header("Host", "localhost:8000")
                            .build(),
                    )
                } else {
                    chain.proceed(request)
                }
            },
        )
        .build()

    private val plain = OkHttpClient()

    /** A new email address for one test. Each test uses its own person. */
    public fun newEmail(prefix: String = "kotlin"): String = "$prefix-${UUID.randomUUID().toString().take(12)}@example.com"

    /** The mailbox of one address. */
    public fun inbox(email: String): Inbox = Inbox(this, email)

    /** Sends a request to the Admin API and returns the JSON response. */
    public fun admin(method: String, path: String, body: JsonObject? = null, headers: Map<String, String> = emptyMap()): Pair<Int, JsonElement?> {
        val builder = Request.Builder().url("http://$host:$adminPort/admin/v1$path")
            .header("Authorization", "Bearer $adminKey")
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.method(method, body?.toString()?.toByteArray()?.toRequestBody("application/json".toMediaType()))
        plain.newCall(builder.build()).execute().use { response ->
            val text = response.body.string()
            return response.code to text.takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it) }
        }
    }

    /** The ID of the dev tenant. */
    public fun tenantId(): String {
        val (_, body) = admin("GET", "/tenants")
        return body!!.jsonObject["data"]!!.jsonArray.map { it.jsonObject }
            .first { it["slug"]?.jsonPrimitive?.content == "dev" }["id"]!!.jsonPrimitive.content
    }

    /** Adds a public client for the browser sign-in, and returns its client ID. */
    public fun addClient(redirectUri: String, firstParty: Boolean = true): String {
        val body = JsonObject(
            mapOf(
                "name" to JsonPrimitive("Kotlin SDK e2e"),
                "token_endpoint_auth_method" to JsonPrimitive("none"),
                "redirect_uris" to JsonArray(listOf(JsonPrimitive(redirectUri))),
                "first_party" to JsonPrimitive(firstParty),
                "grant_types" to JsonArray(listOf(JsonPrimitive("authorization_code"), JsonPrimitive("refresh_token"))),
                "scopes" to JsonArray(listOf("openid", "profile", "email", "offline_access").map { JsonPrimitive(it) }),
            ),
        )
        val (status, response) = admin("POST", "/tenants/${tenantId()}/clients", body)
        check(status in 200..299) { "the Admin API gave $status: $response" }
        return response!!.jsonObject["id"]!!.jsonPrimitive.content
    }

    /**
     * Raises the thresholds of the risk engine for addresses: each test uses a new email
     * address, and all tests come from one address. The checks of codes stay.
     */
    public fun relaxRiskPolicy() {
        val path = "/admin/v1/tenants/${tenantId()}/risk-policy"
        val get = Request.Builder().url("http://$host:$adminPort$path").header("Authorization", "Bearer $adminKey").build()
        val (etag, policy) = plain.newCall(get).execute().use {
            checkNotNull(it.header("ETag")) { "the risk policy gave ${it.code} without an ETag" } to
                Json.parseToJsonElement(it.body.string()).jsonObject
        }
        fun high(name: String) = name to JsonObject(
            (policy[name] as JsonObject) + mapOf("delay_threshold" to JsonPrimitive(100_000), "block_threshold" to JsonPrimitive(200_000)),
        )
        val relaxed = JsonObject(policy - "updated_at" + high("ip_velocity") + high("ip_identifiers") + high("identifier_velocity"))
        val put = Request.Builder().url("http://$host:$adminPort$path")
            .header("Authorization", "Bearer $adminKey")
            .header("If-Match", etag)
            .put(relaxed.toString().toByteArray().toRequestBody("application/json".toMediaType()))
            .build()
        plain.newCall(put).execute().use { check(it.code in 200..299) { "the risk policy gave ${it.code}: ${it.body.string()}" } }
    }

    internal fun mailpit(path: String): JsonElement {
        val request = Request.Builder().url("http://$host:$mailpitPort$path").build()
        plain.newCall(request).execute().use { return Json.parseToJsonElement(it.body.string()) }
    }
}

/**
 * The mailbox of one email address in Mailpit. [nextCode] gives the code of the first
 * message that arrived after the start or after the last [nextCode].
 */
public class Inbox internal constructor(private val stack: TestStack, public val email: String) {
    private val seen = mutableSetOf<String>().apply { addAll(ids()) }

    private fun ids(): List<String> {
        val query = URLEncoder.encode("to:\"$email\"", "UTF-8")
        val result = stack.mailpit("/api/v1/search?query=$query&limit=50").jsonObject
        return (result["messages"] as? JsonArray).orEmpty().map { it.jsonObject["ID"]!!.jsonPrimitive.content }
    }

    /** Waits for the next email code (6 digits). */
    public fun nextCode(timeoutMillis: Long = 20_000): String {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            for (id in ids().reversed().filter { it !in seen }) {
                seen += id
                val message = stack.mailpit("/api/v1/message/$id").jsonObject
                val text = listOf("Subject", "Text", "HTML").joinToString("\n") { (message[it] as? JsonPrimitive)?.content.orEmpty() }
                Regex("\\b(\\d{6})\\b").find(text)?.let { return it.groupValues[1] }
            }
            Thread.sleep(250)
        }
        error("no email code in $timeoutMillis ms")
    }
}

/** A TOTP generator (RFC 6238): HMAC-SHA-1, 30 seconds, 6 digits. */
public object Totp {
    private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    public fun base32Decode(text: String): ByteArray {
        var bits = 0
        var value = 0
        val out = mutableListOf<Byte>()
        for (c in text.uppercase().filter { it != '=' && it != ' ' && it != '-' }) {
            val index = BASE32.indexOf(c)
            require(index >= 0) { "base32" }
            value = (value shl 5) or index
            bits += 5
            if (bits >= 8) {
                out += (value shr (bits - 8) and 0xff).toByte()
                bits -= 8
            }
        }
        return out.toByteArray()
    }

    /** The code of the time step of [timeMillis]. */
    public fun code(secretBase32: String, timeMillis: Long = System.currentTimeMillis()): String {
        val counter = timeMillis / 1000 / 30
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(base32Decode(secretBase32), "HmacSHA1")) }
        val hash = mac.doFinal(java.nio.ByteBuffer.allocate(8).putLong(counter).array())
        val offset = hash.last().toInt() and 0x0f
        val binary = ((hash[offset].toInt() and 0x7f) shl 24) or ((hash[offset + 1].toInt() and 0xff) shl 16) or
            ((hash[offset + 2].toInt() and 0xff) shl 8) or (hash[offset + 3].toInt() and 0xff)
        return (binary % 1_000_000).toString().padStart(6, '0')
    }

    /** Waits for the start of the next time step: the server accepts each time step one time. */
    public fun nextStep(): Unit = Thread.sleep(30_000 - System.currentTimeMillis() % 30_000 + 200)
}
