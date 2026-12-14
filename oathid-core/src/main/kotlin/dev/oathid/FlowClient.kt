package dev.oathid

import dev.oathid.internal.Http
import dev.oathid.internal.HttpResponse
import dev.oathid.internal.long
import dev.oathid.internal.newTraceId
import dev.oathid.internal.parseObject
import dev.oathid.internal.string
import dev.oathid.internal.toJsonElement
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom

/** The options of [FlowClient.start]. */
public class StartOptions @JvmOverloads constructor(
    /** `sign_in` and `step_up`: the requested `acr` values, in the sequence of preference. */
    public val acrValues: List<String> = emptyList(),
    /** `step_up`: the maximum age of the authentication in seconds. */
    public val maxAge: Long? = null,
)

/**
 * The client of the Flow API in native mode (API design, section 3).
 *
 * The client keeps one active flow. Its flow token, its PKCE verifier, its `state` and its
 * `nonce` stay in the [SecureStore] while the flow is active. Thus a flow continues after
 * the operating system stops the app: call [resume].
 *
 * A submit with values that are not correct gives the flow with messages in the nodes,
 * not an error. Use [Flow.hasErrors] and [Flow.messages].
 */
public class FlowClient internal constructor(
    private val config: OathIDConfig,
    private val http: Http,
    private val store: SecureStore,
    private val locales: () -> List<String>,
    private val random: SecureRandom = SecureRandom(),
) {
    private val mutex = Mutex()

    /* The access token for the flows that need a session (settings, step_up). The session layer sets it. */
    internal var accessToken: (suspend () -> String?)? = null

    /*
     * Called with the authorization code of a completed flow, before submit returns. The
     * session layer gets the tokens with it. The active flow stays in the store until
     * this function returns.
     */
    internal var onAuthorizationCode: (suspend (ActiveFlow, FlowResult.AuthorizationCode) -> Unit)? = null

    /* Called when a flow ends with signed_out, for example after the deletion of the account. */
    internal var onSignedOut: (suspend () -> Unit)? = null

    /*
     * Sends a request that needs the session again one time after a 401 response, if this
     * function gives true (the session layer refreshed the tokens).
     */
    internal var onUnauthenticated: (suspend (usedToken: String?) -> Boolean)? = null

    /**
     * Starts a flow in native mode, with a new PKCE pair, `state` and `nonce`. The flow
     * replaces the active flow. The `settings` and `step_up` flows need a session.
     */
    public suspend fun start(type: FlowType, options: StartOptions = StartOptions()): Flow {
        val needsCode = type in CODE_FLOWS
        return startNative(
            type = type.value,
            codeVerifier = if (type == FlowType.SETTINGS) null else Pkce.create(random).verifier,
            scope = if (needsCode) config.scope else null,
            state = if (needsCode) randomToken(random) else null,
            nonce = if (needsCode) randomToken(random) else null,
            redirectUri = null,
            locale = locales().firstOrNull { it.isNotBlank() && it.length <= 35 },
            acrValues = options.acrValues.takeIf { it.isNotEmpty() }?.joinToString(" "),
            maxAge = options.maxAge,
            session = type == FlowType.SETTINGS || type == FlowType.STEP_UP,
        )
    }

    /* The start with explicit values. The contract vectors call it with their parameters. */
    internal suspend fun startNative(
        type: String,
        codeVerifier: String?,
        scope: String?,
        state: String?,
        nonce: String?,
        redirectUri: String?,
        locale: String?,
        acrValues: String?,
        maxAge: Long?,
        session: Boolean,
    ): Flow = mutex.withLock {
        val traceId = newTraceId()
        val body = startBody(
            type = type,
            clientId = config.clientId,
            codeChallenge = codeVerifier?.let { Pkce.challenge(it) },
            scope = scope,
            state = state,
            nonce = nonce,
            redirectUri = redirectUri,
            locale = locale,
            acrValues = acrValues,
            maxAge = maxAge,
        )
        val response = sendWithSession(session, traceId) { token ->
            val headers = if (token != null) mapOf("Authorization" to "Bearer $token") else emptyMap()
            http.request("POST", http.url("/v1/flows"), http.jsonBody(body), traceId, headers)
        }
        log("flow.start", type, null, response)
        val decoded = decodeFlowResponse(response)
        val flowToken = decoded.flowToken ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE, traceId)
        val active = ActiveFlow(
            flowId = decoded.flow.id,
            flowToken = flowToken,
            type = type,
            traceId = traceId,
            codeVerifier = codeVerifier,
            state = state,
            nonce = nonce,
            scope = scope,
            redirectUri = redirectUri,
            expiresAt = decoded.flow.expiresAt,
        )
        store.write(ACTIVE_FLOW_KEY, active.toJson())
        decoded.flow
    }

    /**
     * Reads the active flow again, for example after a restart of the app or after a
     * [StepMismatchException]. Returns null if no flow is active. Throws
     * [FlowExpiredException] if the flow expired: the SDK then forgets it.
     */
    public suspend fun resume(): Flow? = mutex.withLock {
        val active = readActive() ?: return@withLock null
        val response = sendFlow(active) { headers ->
            http.request("GET", http.url("/v1/flows/${active.flowId}"), null, active.traceId, headers)
        }
        log("flow.read", active.type, null, response)
        val flow = decodeOrForget(response).flow
        if (flow.isFinished) finish(active, flow) else flow
    }

    /**
     * Sends the values of the current step. The keys of [values] are node names. A button
     * sends its name with its value. A value is null, a String, a Boolean, a Number, a
     * JSON element, a Map or a List.
     *
     * If the flow completes with an authorization code, the session layer gets the tokens
     * before this function returns.
     */
    public suspend fun submit(flow: Flow, values: Map<String, Any?>): Flow =
        submit(flow, toJsonElement(values) as JsonObject)

    /** Sends the values of the current step as a JSON object. */
    public suspend fun submit(flow: Flow, values: JsonObject): Flow = mutex.withLock {
        val step = flow.step?.name ?: throw OathIDException(ClientErrorCodes.NO_STEP)
        val active = readActive()?.takeIf { it.flowId == flow.id } ?: throw OathIDException(ClientErrorCodes.NO_FLOW)
        val body = buildJsonObject {
            put("step", step)
            put("values", values)
        }
        val response = sendFlow(active) { headers ->
            http.request("POST", http.url("/v1/flows/${active.flowId}/submit"), http.jsonBody(body), active.traceId, headers)
        }
        log("flow.submit", active.type, step, response)
        val next = decodeOrForget(response).flow
        if (next.isFinished) finish(active, next) else next
    }

    /*
     * The authenticator of submitPasskey without an authenticator argument. The builder
     * sets it (OathID.Builder.passkeys).
     */
    internal var passkeys: PasskeyAuthenticator? = null

    /**
     * Does the ceremony of a passkey node, and submits its credential as the value of the
     * node. The person can cancel the ceremony: then [PasskeyException] with the code
     * [PasskeyErrorCodes.CANCELLED], and the flow stays at its step.
     */
    @JvmOverloads
    public suspend fun submitPasskey(flow: Flow, node: Node.Passkey, authenticator: PasskeyAuthenticator? = null): Flow {
        val passkeys = authenticator ?: this.passkeys ?: throw PasskeyException(PasskeyErrorCodes.UNSUPPORTED)
        val options = node.options.toString()
        val credential = when (node.ceremony) {
            PasskeyCeremony.CREATE -> passkeys.create(options)
            PasskeyCeremony.GET -> passkeys.get(options)
            else -> throw PasskeyException(PasskeyErrorCodes.UNSUPPORTED)
        }
        val value = parseObject(credential) ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
        return submit(flow, JsonObject(mapOf(node.name to value)))
    }

    /** Cancels the active flow and forgets it. Without an active flow, the function does nothing. */
    public suspend fun cancel(): Unit = mutex.withLock {
        val active = readActive() ?: return@withLock
        try {
            val response = sendFlow(active) { headers ->
                http.request("DELETE", http.url("/v1/flows/${active.flowId}"), null, active.traceId, headers)
            }
            log("flow.cancel", active.type, null, response)
            if (!response.isSuccess && response.status != 404 && response.status != 410) {
                throw http.error(ErrorSource.FLOW_API, response)
            }
        } finally {
            store.delete(ACTIVE_FLOW_KEY)
        }
    }

    /** The trace ID of the active flow, for support. Null if no flow is active. */
    public suspend fun traceId(): String? = readActive()?.traceId

    private suspend fun finish(active: ActiveFlow, flow: Flow): Flow {
        val result = flow.result
        try {
            if (result is FlowResult.AuthorizationCode) {
                if (active.state != null && result.state != active.state) {
                    throw OathIDException(ClientErrorCodes.STATE_MISMATCH, active.traceId)
                }
                onAuthorizationCode?.invoke(active, result)
            }
            // The session ended on the server: the tokens of the store are of no use.
            if (result is FlowResult.SignedOut) onSignedOut?.invoke()
        } catch (e: NetworkException) {
            // The token request got no response. The flow stays in the store: resume()
            // reads the completed flow and sends the token request again.
            throw e
        } catch (e: Throwable) {
            store.delete(ACTIVE_FLOW_KEY)
            throw e
        }
        store.delete(ACTIVE_FLOW_KEY)
        return flow
    }

    /* Decodes a response. After an error that ends the flow, the SDK forgets the active flow. */
    private suspend fun decodeOrForget(response: HttpResponse): DecodedFlow {
        try {
            return decodeFlowResponse(response)
        } catch (error: OathIDException) {
            if (error is FlowExpiredException || error.code == "flow_not_active" || error.code == "not_found") {
                store.delete(ACTIVE_FLOW_KEY)
            }
            throw error
        }
    }

    private suspend fun readActive(): ActiveFlow? = store.read(ACTIVE_FLOW_KEY)?.let { ActiveFlow.fromJson(it) }

    /*
     * Sends a request of the active flow with its flow token. A request of an active
     * settings or step_up flow also sends the access token of the session that started
     * the flow: a flow token alone never changes an account (contract of server 0.11.1).
     * After a 401, the SDK refreshes the tokens one time and sends the request again
     * (SDK plan, section 5.5).
     */
    private suspend fun sendFlow(active: ActiveFlow, build: (Map<String, String>) -> okhttp3.Request): HttpResponse {
        val headers = mapOf(FLOW_TOKEN_HEADER to active.flowToken)
        if (active.type !in SESSION_FLOWS) return http.send(build(headers), active.traceId)
        val token = accessToken?.invoke()
        val response = http.send(build(headers + bearer(token)), active.traceId)
        if (response.status != 401 || onUnauthenticated?.invoke(token) != true) return response
        return http.send(build(headers + bearer(accessToken?.invoke())), active.traceId)
    }

    private fun bearer(token: String?): Map<String, String> =
        if (token != null) mapOf("Authorization" to "Bearer $token") else emptyMap()

    /* Sends a request. A 401 of a request with a session gets one refresh and one more try. */
    private suspend fun sendWithSession(
        needsSession: Boolean,
        traceId: String,
        build: (String?) -> okhttp3.Request,
    ): HttpResponse {
        val token = if (needsSession) accessToken?.invoke() else null
        val response = http.send(build(token), traceId)
        if (needsSession && response.status == 401 && onUnauthenticated?.invoke(token) == true) {
            return http.send(build(accessToken?.invoke()), traceId)
        }
        return response
    }

    private fun log(event: String, type: String, step: String?, response: HttpResponse) {
        val fields = linkedMapOf("type" to type, "status" to response.status.toString(), "trace_id" to response.traceId)
        if (step != null) fields["step"] = step
        http.logger.log(event, fields)
    }

    internal companion object {
        const val FLOW_TOKEN_HEADER = "X-OathID-Flow-Token"
        const val ACTIVE_FLOW_KEY = "dev.oathid.flow"

        /* The flow types that end with an authorization code in native mode. */
        val CODE_FLOWS = setOf(FlowType.SIGN_IN, FlowType.REGISTRATION, FlowType.RECOVERY, FlowType.STEP_UP)

        /* The flow types that start with the session. */
        val SESSION_FLOWS = setOf(FlowType.SETTINGS.value, FlowType.STEP_UP.value)

        /* The body of POST /v1/flows in native mode. A null value is not in the body. */
        fun startBody(
            type: String,
            clientId: String,
            codeChallenge: String?,
            scope: String?,
            state: String?,
            nonce: String?,
            redirectUri: String?,
            locale: String?,
            acrValues: String?,
            maxAge: Long?,
        ): JsonObject = buildJsonObject {
            put("type", type)
            put("mode", "native")
            put("client_id", clientId)
            if (codeChallenge != null) {
                put("code_challenge", codeChallenge)
                put("code_challenge_method", "S256")
            }
            scope?.let { put("scope", it) }
            state?.let { put("state", it) }
            nonce?.let { put("nonce", it) }
            redirectUri?.let { put("redirect_uri", it) }
            locale?.let { put("locale", it) }
            acrValues?.let { put("acr_values", it) }
            maxAge?.let { put("max_age", it) }
        }
    }
}

/* The state of the active flow in the secure store. */
internal class ActiveFlow(
    val flowId: String,
    val flowToken: String,
    val type: String,
    val traceId: String,
    val codeVerifier: String?,
    val state: String?,
    val nonce: String?,
    val scope: String?,
    val redirectUri: String?,
    val expiresAt: String?,
) {
    fun toJson(): String = buildJsonObject {
        put("v", 1)
        put("flow_id", flowId)
        put("flow_token", flowToken)
        put("type", type)
        put("trace_id", traceId)
        codeVerifier?.let { put("code_verifier", it) }
        state?.let { put("state", it) }
        nonce?.let { put("nonce", it) }
        scope?.let { put("scope", it) }
        redirectUri?.let { put("redirect_uri", it) }
        expiresAt?.let { put("expires_at", it) }
    }.toString()

    companion object {
        fun fromJson(text: String): ActiveFlow? {
            val o = parseObject(text) ?: return null
            if (o.long("v") != 1L) return null
            return ActiveFlow(
                flowId = o.string("flow_id") ?: return null,
                flowToken = o.string("flow_token") ?: return null,
                type = o.string("type").orEmpty(),
                traceId = o.string("trace_id") ?: return null,
                codeVerifier = o.string("code_verifier"),
                state = o.string("state"),
                nonce = o.string("nonce"),
                scope = o.string("scope"),
                redirectUri = o.string("redirect_uri"),
                expiresAt = o.string("expires_at"),
            )
        }
    }
}

/* A decoded flow and its flow token (the start response only). */
internal class DecodedFlow(val flow: Flow, val flowToken: String?)

/*
 * Decodes a response of the Flow API. A 2xx response with a flow, and a 400 response with
 * a flow (the values are not correct), give the flow. Each other response gives the typed
 * error of the SDK plan, section 5.5.
 */
internal fun decodeFlowResponse(response: HttpResponse): DecodedFlow {
    val isProblem = response.headers["Content-Type"]?.contains("problem+json") == true
    if (response.isSuccess || (response.status == 400 && !isProblem)) {
        val o = response.body?.let { parseObject(it) }
        val flow = o?.let { Flow.parse(it) }
        if (o != null && flow != null) return DecodedFlow(flow, o.string("flow_token"))
        if (response.isSuccess) throw OathIDException(ClientErrorCodes.INVALID_RESPONSE, response.traceId)
    }
    throw errorFromResponse(
        source = ErrorSource.FLOW_API,
        status = response.status,
        body = response.body,
        retryAfterHeader = response.headers["Retry-After"],
        wwwAuthenticate = response.headers.values("WWW-Authenticate"),
        fallbackTraceId = response.traceId,
    )
}
