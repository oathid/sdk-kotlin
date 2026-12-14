package dev.oathid

import dev.oathid.internal.int
import dev.oathid.internal.objects
import dev.oathid.internal.parseObject
import dev.oathid.internal.string
import kotlinx.serialization.json.JsonObject

/**
 * The base class of each error of the SDK (SDK plan, section 5.5).
 *
 * [code] is a stable string, for example `step_mismatch`. The message of the exception is
 * the code too: the SDK gives no text for persons. The app selects its own text from the
 * code.
 */
public open class OathIDException(
    public val code: String,
    /** The trace ID of the request, for support. */
    public val traceId: String? = null,
    cause: Throwable? = null,
) : Exception(code, cause)

/** Problem Details (RFC 9457) with the members of OathID. */
public class Problem internal constructor(
    public val type: String?,
    public val title: String?,
    public val status: Int?,
    public val detail: String?,
    public val code: String?,
    public val traceId: String?,
    public val errors: List<FieldError>,
    /** Only in the problem `reauthentication_required`: the maximum age of the authentication in seconds. */
    public val maxAge: Int?,
    /** All members of the problem. */
    public val json: JsonObject,
) {
    internal companion object {
        fun parse(o: JsonObject): Problem = Problem(
            type = o.string("type"),
            title = o.string("title"),
            status = o.int("status"),
            detail = o.string("detail"),
            code = o.string("code"),
            traceId = o.string("trace_id"),
            errors = o.objects("errors").map { FieldError(it.string("pointer"), it.string("code"), it.string("detail")) },
            maxAge = o.int("max_age"),
            json = o,
        )
    }
}

/** A field error of a validation problem. [pointer] is a JSON Pointer (RFC 6901). */
public class FieldError internal constructor(public val pointer: String?, public val code: String?, public val detail: String?)

/** The server returned a problem, or an error response without a known type. */
public open class ProblemException internal constructor(
    code: String,
    /** The HTTP status. */
    public val status: Int,
    /** The problem, or null if the response had no problem object. */
    public val problem: Problem?,
    traceId: String?,
) : OathIDException(code, traceId)

/** `409 step_mismatch`: the step of the submit is not the current step. Read the flow again. */
public class StepMismatchException internal constructor(status: Int, problem: Problem?, traceId: String?) :
    ProblemException("step_mismatch", status, problem, traceId)

/** `410 flow_expired`: the flow expired. Start a new flow. */
public class FlowExpiredException internal constructor(code: String, status: Int, problem: Problem?, traceId: String?) :
    ProblemException(code, status, problem, traceId)

/**
 * `403 reauthentication_required`: the request needs a recent sign-in. Start a `step_up`
 * flow with [maxAge], then send the request again.
 */
public class ReauthenticationRequiredException internal constructor(status: Int, problem: Problem?, traceId: String?) :
    ProblemException("reauthentication_required", status, problem, traceId) {
    public val maxAge: Int? get() = problem?.maxAge
}

/** `429 rate_limited`: a rate limit or the risk engine stopped the request. */
public open class RateLimitedException internal constructor(
    code: String,
    status: Int,
    problem: Problem?,
    traceId: String?,
    /** The seconds of the `Retry-After` header, or null. */
    public val retryAfter: Long?,
) : ProblemException(code, status, problem, traceId)

/** `429 email_code_locked`: release 0.1 of the server only. A passkey sign-in stays possible. */
public class EmailCodeLockedException internal constructor(status: Int, problem: Problem?, traceId: String?, retryAfter: Long?) :
    RateLimitedException("email_code_locked", status, problem, traceId, retryAfter)

/**
 * The session ended: the server refused the refresh token (`invalid_grant`), or an access
 * token after a refresh (`401 unauthenticated`). The SDK removed the tokens from the store.
 * Sign in again.
 */
public class SessionEndedException internal constructor(code: String, public val status: Int?, traceId: String?) :
    OathIDException(code, traceId)

/**
 * An API of the enterprise sent the step-up challenge of RFC 9470. Start a `step_up` flow
 * with [acrValues] and [maxAge].
 */
public class StepUpRequiredException(
    /** The requested `acr` values, in the sequence of preference. */
    public val acrValues: List<String>,
    /** The maximum age of the authentication in seconds, or null. */
    public val maxAge: Long?,
    public val status: Int? = null,
) : OathIDException("insufficient_user_authentication")

/** The request did not get a response, for example because the device has no network. */
public class NetworkException internal constructor(cause: Throwable?) : OathIDException("network_error", cause = cause)

/** The codes of [PasskeyException]. */
public object PasskeyErrorCodes {
    /** The device or the Android version has no passkeys. */
    public const val UNSUPPORTED: String = "passkey_unsupported"

    /** The person cancelled the ceremony. */
    public const val CANCELLED: String = "passkey_cancelled"

    /** The system stopped the ceremony, for example because the app went to the background. */
    public const val ABORTED: String = "passkey_aborted"

    /** The authenticator has a passkey for this account. */
    public const val EXISTS: String = "passkey_exists"

    /** The domain of the relying party does not agree with the app (association files). */
    public const val SECURITY: String = "passkey_security"

    /** No passkey of the account is on the device. */
    public const val NO_CREDENTIAL: String = "passkey_no_credential"

    /** Each other failure. */
    public const val FAILED: String = "passkey_failed"
}

/** A WebAuthn ceremony did not complete. [code] is one of [PasskeyErrorCodes]. */
public class PasskeyException(code: String, cause: Throwable? = null) : OathIDException(code, cause = cause)

/** The codes of the errors that the SDK makes itself, not the server. */
public object ClientErrorCodes {
    /** A response is not in the form of the contract. */
    public const val INVALID_RESPONSE: String = "invalid_response"

    /** The `state` of a result is not the `state` of the request. */
    public const val STATE_MISMATCH: String = "state_mismatch"

    /** The `iss` of a redirect of the browser sign-in is not the issuer (RFC 9207). */
    public const val ISSUER_MISMATCH: String = "issuer_mismatch"

    /** The ID token is not valid: `iss`, `aud`, `exp` or `nonce`. */
    public const val ID_TOKEN_INVALID: String = "id_token_invalid"

    /** The flow has no current step, or no node with this name. */
    public const val NO_STEP: String = "no_step"

    /** No flow is active. */
    public const val NO_FLOW: String = "no_flow"

    /** The browser sign-in has no redirect URI: set it in the configuration. */
    public const val REDIRECT_URI_MISSING: String = "redirect_uri_missing"

    /** The app is not signed in. */
    public const val SIGNED_OUT: String = "signed_out"
}

/** Reads a `Retry-After` value: a number of seconds or an HTTP date. */
internal fun parseRetryAfter(value: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return null
    if (text.all { it in '0'..'9' }) return text.toLongOrNull()
    val time = runCatching {
        java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("GMT")
            isLenient = false
        }.parse(text)?.time
    }.getOrNull() ?: return null
    return maxOf(0L, (time - nowMillis + 999) / 1000)
}

/** The source of an error response: the decoder selects the type from it (contract vectors, `source`). */
internal enum class ErrorSource { FLOW_API, TOKEN_ENDPOINT, RESOURCE_SERVER }

/**
 * Makes the typed error for an HTTP response that is not a success. The code comes from
 * the problem (`code`), the OAuth error (`error`) or the step-up challenge. Without a code,
 * the code is `http_<status>`.
 */
internal fun errorFromResponse(
    source: ErrorSource,
    status: Int,
    body: String?,
    retryAfterHeader: String?,
    wwwAuthenticate: List<String>,
    fallbackTraceId: String?,
): OathIDException {
    if (source == ErrorSource.RESOURCE_SERVER || status == 401 || status == 403) {
        val challenge = StepUpChallenge.parse(wwwAuthenticate)
        if (challenge != null) return StepUpRequiredException(challenge.acrValues, challenge.maxAge, status)
    }
    val o = body?.let { parseObject(it) }
    val problem = o?.takeIf { it.string("code") != null || it.string("title") != null || it.string("type") != null }
        ?.let { Problem.parse(it) }
    val oauthError = o?.string("error")
    val code = problem?.code ?: oauthError ?: "http_$status"
    val traceId = problem?.traceId ?: fallbackTraceId?.takeIf { it.isNotEmpty() && source == ErrorSource.FLOW_API }
    val retryAfter = parseRetryAfter(retryAfterHeader)
    val hasCode = problem?.code != null || oauthError != null
    return when {
        code == "step_mismatch" -> StepMismatchException(status, problem, traceId)
        code == "reauthentication_required" -> ReauthenticationRequiredException(status, problem, traceId)
        code == "flow_expired" || (!hasCode && status == 410) -> FlowExpiredException(code, status, problem, traceId)
        code == "email_code_locked" -> EmailCodeLockedException(status, problem, traceId, retryAfter)
        code == "rate_limited" || (!hasCode && status == 429) -> RateLimitedException(code, status, problem, traceId, retryAfter)
        code == "unauthenticated" -> SessionEndedException(code, status, traceId)
        source == ErrorSource.TOKEN_ENDPOINT && code == "invalid_grant" -> SessionEndedException(code, status, traceId)
        else -> ProblemException(code, status, problem, traceId)
    }
}
