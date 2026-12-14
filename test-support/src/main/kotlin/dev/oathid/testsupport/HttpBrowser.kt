package dev.oathid.testsupport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * A browser for the end-to-end tests of the browser sign-in, without a UI: it follows
 * the redirects of the authorize endpoint, and completes the sign-in flow in browser
 * mode through the Flow API, as the account UI does. It keeps the cookies.
 *
 * The real system browser and its UI are part of the manual test on a phone.
 */
public class HttpBrowser(private val stack: TestStack) {
    private val cookies = mutableListOf<Cookie>()
    private val client = stack.httpClient.newBuilder()
        .followRedirects(false)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                this@HttpBrowser.cookies.removeAll { old -> cookies.any { it.name == old.name } }
                this@HttpBrowser.cookies += cookies
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }
        })
        .build()

    /**
     * Opens [url] and follows the redirects. Returns the first location that is not an
     * http URL of the issuer: the redirect URI of the app with the code. A redirect to the
     * sign-in page of the UI gets [signIn] for its flow first.
     */
    public fun authorize(url: String, signIn: (flowId: String, browser: HttpBrowser) -> String): String {
        var next = url
        repeat(10) {
            if (!next.startsWith(stack.issuer)) return next
            val parsed = next.toHttpUrl()
            if (parsed.encodedPath == "/sign-in" || parsed.encodedPath == "/step-up") {
                next = signIn(parsed.queryParameter("flow")!!, this)
                return@repeat
            }
            client.newCall(Request.Builder().url(parsed).build()).execute().use { response ->
                next = response.header("Location") ?: error("no redirect from $parsed: ${response.code}")
                if (next.startsWith("/")) next = stack.issuer + next
            }
        }
        error("too many redirects")
    }

    /** Reads a flow in browser mode. */
    public fun flow(flowId: String): JsonObject = call("GET", "/v1/flows/$flowId", null, null).second

    /** Submits a step in browser mode, with the CSRF token of the flow. Returns the flow. */
    public fun submit(flow: JsonObject, values: Map<String, String>): JsonObject {
        val step = (flow["step"] as JsonObject)["name"]!!.let { (it as JsonPrimitive).content }
        val body = JsonObject(mapOf("step" to JsonPrimitive(step), "values" to JsonObject(values.mapValues { JsonPrimitive(it.value) })))
        val csrf = (flow["csrf_token"] as JsonPrimitive).content
        val id = (flow["id"] as JsonPrimitive).content
        return call("POST", "/v1/flows/$id/submit", body, csrf).second
    }

    private fun call(method: String, path: String, body: JsonElement?, csrf: String?): Pair<Int, JsonObject> {
        val request = Request.Builder().url(stack.issuer + path)
            .method(method, body?.toString()?.toByteArray()?.toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
            .apply { if (csrf != null) header("X-OathID-CSRF", csrf) }
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body.string()
            check(response.code in 200..299 || response.code == 400) { "$method $path gave ${response.code}: $text" }
            return response.code to Json.parseToJsonElement(text).jsonObject
        }
    }
}
