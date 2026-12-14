package dev.oathid.internal

import dev.oathid.ErrorSource
import dev.oathid.NetworkException
import dev.oathid.OathIDException
import dev.oathid.OathIDLogger
import dev.oathid.errorFromResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A response with its body as text. */
internal class HttpResponse(val status: Int, val body: String?, val headers: Headers, val traceId: String) {
    val isSuccess: Boolean get() = status in 200..299
}

/**
 * The HTTP layer of the SDK. Each request has `Accept`, `traceparent` and, if the device
 * has preferred languages, `Accept-Language`.
 */
internal class Http(
    private val client: OkHttpClient,
    issuer: String,
    private val locales: () -> List<String>,
    val logger: OathIDLogger,
) {
    val issuer: String = issuer.trimEnd('/')

    fun url(path: String): String = issuer + path

    fun jsonBody(o: JsonObject): RequestBody =
        // A ByteArray body keeps the media type as it is: no "; charset=utf-8".
        o.toString().toByteArray(Charsets.UTF_8).toRequestBody(JSON)

    fun formBody(values: Map<String, String?>): RequestBody =
        FormBody.Builder().apply { values.forEach { (k, v) -> if (v != null) add(k, v) } }.build()

    /** Builds a request with the headers of the SDK. */
    fun request(
        method: String,
        url: String,
        body: RequestBody?,
        traceId: String,
        headers: Map<String, String> = emptyMap(),
    ): Request {
        val builder = Request.Builder().url(url).method(method, body)
            .header("Accept", "application/json")
            .header("traceparent", traceparent(traceId))
        acceptLanguage(locales())?.let { builder.header("Accept-Language", it) }
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    /** Sends a request. Throws [NetworkException] if the request gets no response. */
    suspend fun send(request: Request, traceId: String): HttpResponse {
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw NetworkException(e)
        }
        return withContext(Dispatchers.IO) {
            response.use {
                val text = try {
                    it.body.string()
                } catch (e: IOException) {
                    throw NetworkException(e)
                }
                HttpResponse(it.code, text.ifEmpty { null }, it.headers, traceId)
            }
        }
    }

    /** The typed error of a response that is not a success. */
    fun error(source: ErrorSource, response: HttpResponse): OathIDException = errorFromResponse(
        source = source,
        status = response.status,
        body = response.body,
        retryAfterHeader = response.headers["Retry-After"],
        wwwAuthenticate = response.headers.values("WWW-Authenticate"),
        fallbackTraceId = response.traceId,
    )

    companion object {
        val JSON = "application/json".toMediaType()

        /* The preferred languages as an Accept-Language value, with q values (RFC 9110). */
        fun acceptLanguage(tags: List<String>): String? {
            val valid = tags.filter { it.isNotBlank() && it.length <= 35 && it.all { c -> c.isLetterOrDigit() || c == '-' } }
                .distinct().take(6)
            if (valid.isEmpty()) return null
            return valid.mapIndexed { i, tag -> if (i == 0) tag else "$tag;q=0.${10 - i}" }.joinToString(", ")
        }
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, _, _ -> response.close() }
        }
    })
}
