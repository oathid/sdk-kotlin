package dev.oathid

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Starts a `step_up` flow for the challenge of RFC 9470 of an API of the enterprise. When
 * the flow completes, the SDK replaces the tokens of the session: the new access token
 * has the requested `acr`.
 */
public suspend fun FlowClient.startStepUp(challenge: StepUpRequiredException): Flow =
    start(FlowType.STEP_UP, StartOptions(acrValues = challenge.acrValues, maxAge = challenge.maxAge))

/**
 * Starts a `step_up` flow after `403 reauthentication_required`, for example of the data
 * export. Send the request again after the flow.
 */
public suspend fun FlowClient.startStepUp(error: ReauthenticationRequiredException): Flow =
    start(FlowType.STEP_UP, StartOptions(maxAge = error.maxAge?.toLong() ?: 0L))

/**
 * An OkHttp interceptor for the APIs of the enterprise: it adds the access token of the
 * session in the `Authorization` header. After a 401 without a step-up challenge, it
 * refreshes the tokens one time and sends the request again.
 *
 * A response with the step-up challenge of RFC 9470 stays as it is. Read it with
 * [StepUpChallenge.parse], or call [stepUpRequired]. Use the interceptor only for the
 * hosts of the enterprise: never send the access token to a third party.
 */
public class AccessTokenInterceptor(private val session: SessionManager) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = try {
        authorize(chain)
    } catch (e: OathIDException) {
        // OkHttp gives only an IOException to the callback of an asynchronous call.
        throw OathIDIOException(e)
    }

    private fun authorize(chain: Interceptor.Chain): Response {
        val token = runBlocking { session.accessToken() }
        val response = chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $token").build())
        if (response.code != 401 || stepUpRequired(response) != null) return response
        val refreshed = runBlocking { runCatching { session.refreshAfterUnauthenticated(token) }.getOrDefault(false) }
        if (!refreshed) return response
        response.close()
        val again = runBlocking { session.accessToken() }
        return chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $again").build())
    }

    public companion object {
        /** The step-up challenge of a response, as an exception, or null. */
        @JvmStatic
        public fun stepUpRequired(response: Response): StepUpRequiredException? =
            StepUpChallenge.parse(response.headers("WWW-Authenticate"))?.toException(response.code)
    }
}

/**
 * The IOException of [AccessTokenInterceptor]: OkHttp gives only an IOException to the
 * callback of a call. [error] is the error of the SDK, for example [SessionEndedException].
 */
public class OathIDIOException(public val error: OathIDException) : java.io.IOException(error.code, error)
