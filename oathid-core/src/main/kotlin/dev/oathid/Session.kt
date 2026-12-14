package dev.oathid

import dev.oathid.internal.Http
import dev.oathid.internal.HttpResponse
import dev.oathid.internal.bool
import dev.oathid.internal.long
import dev.oathid.internal.newTraceId
import dev.oathid.internal.obj
import dev.oathid.internal.objects
import dev.oathid.internal.parseObject
import dev.oathid.internal.string
import dev.oathid.internal.strings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/** The current session and its identity (`GET /v1/session`). */
public class SessionInfo internal constructor(
    /** The session ID, with the prefix `ses_`. */
    public val id: String,
    /** The identity ID, with the prefix `idn_`. */
    public val identityId: String?,
    /** The traits of the identity, for example the name. */
    public val traits: JsonObject,
    public val identifiers: List<Identifier>,
    /** RFC 3339 time of the last authentication. */
    public val authenticatedAt: String?,
    public val expiresAt: String?,
    /** The authentication methods (RFC 8176), for example `hwk` and `user`. */
    public val amr: List<String>,
    /** The authentication level, for example `urn:oathid:aal2`. */
    public val acr: String?,
    public val json: JsonObject,
) {
    override fun toString(): String = "SessionInfo(id=$id, acr=$acr)"

    internal companion object {
        fun parse(o: JsonObject): SessionInfo? {
            val identity = o.obj("identity")
            return SessionInfo(
                id = o.string("id") ?: return null,
                identityId = identity?.string("id"),
                traits = identity?.obj("traits") ?: JsonObject(emptyMap()),
                identifiers = identity?.objects("identifiers").orEmpty().map {
                    Identifier(it.string("type").orEmpty(), it.string("value").orEmpty(), it.bool("verified") ?: false)
                },
                authenticatedAt = o.string("authenticated_at"),
                expiresAt = o.string("expires_at"),
                amr = o.strings("amr"),
                acr = o.string("acr"),
                json = o,
            )
        }
    }
}

/** An identifier of an identity, for example an email address. */
public class Identifier internal constructor(public val type: String, public val value: String, public val verified: Boolean) {
    override fun toString(): String = "Identifier(type=$type, verified=$verified)"
}

/** One session of the signed-in person (`GET /v1/sessions`). */
public class SessionSummary internal constructor(
    public val id: String,
    /** True for the session of this app. */
    public val current: Boolean,
    public val createdAt: String?,
    public val authenticatedAt: String?,
    public val expiresAt: String?,
    public val amr: List<String>,
    public val acr: String?,
    /** The `User-Agent` of the request that made the session, or null. The server does not parse it. */
    public val userAgent: String?,
    public val ipAddress: String?,
    public val json: JsonObject,
) {
    override fun toString(): String = "SessionSummary(id=$id, current=$current)"
}

/** A page of sessions. [nextCursor] is null on the last page. */
public class SessionPage internal constructor(public val data: List<SessionSummary>, public val nextCursor: String?)

/** The data export of the signed-in person: the JSON document and its file name. */
public class DataExport internal constructor(public val data: ByteArray, public val filename: String)

/* The tokens of the session in the secure store. */
internal class TokenSet(
    val accessToken: String,
    val refreshToken: String?,
    val idToken: String?,
    /* Epoch seconds. */
    val expiresAt: Long,
    val scope: String?,
) {
    fun toJson(): String = buildJsonObject {
        put("v", 1)
        put("access_token", accessToken)
        refreshToken?.let { put("refresh_token", it) }
        idToken?.let { put("id_token", it) }
        put("expires_at", expiresAt)
        scope?.let { put("scope", it) }
    }.toString()

    override fun toString(): String = "TokenSet(expiresAt=$expiresAt)"

    companion object {
        fun fromJson(text: String): TokenSet? {
            val o = parseObject(text) ?: return null
            if (o.long("v") != 1L) return null
            return TokenSet(
                accessToken = o.string("access_token") ?: return null,
                refreshToken = o.string("refresh_token"),
                idToken = o.string("id_token"),
                expiresAt = o.long("expires_at") ?: return null,
                scope = o.string("scope"),
            )
        }
    }
}

/**
 * The session of the app: the token request, the store, the refresh and the sign-out
 * (SDK plan, section 4).
 *
 * The SDK refreshes one time at a time for each session. It writes the new refresh token
 * to the store before it gives the new access token to the app (decision D-11). The server
 * revokes the session when a used refresh token comes back, thus two parallel refreshes
 * would sign the person out.
 */
public class SessionManager internal constructor(
    private val config: OathIDConfig,
    private val http: Http,
    private val store: SecureStore,
    private val clock: () -> Long,
) {
    private val refreshMutex = Mutex()

    /** True if the store has tokens of a session. The function sends no request. */
    public suspend fun isSignedIn(): Boolean = load() != null

    /**
     * A valid access token. If the token expires in less than 60 seconds, the SDK
     * refreshes it first. Throws [SessionEndedException] if the app is not signed in, or
     * if the server ended the session.
     */
    public suspend fun accessToken(): String {
        val tokens = load() ?: throw SessionEndedException(ClientErrorCodes.SIGNED_OUT, null, null)
        if (tokens.expiresAt - nowSeconds() > EXPIRY_MARGIN_SECONDS) return tokens.accessToken
        return refresh(tokens).accessToken
    }

    /** Refreshes the tokens now, and returns the new access token. */
    public suspend fun refresh(): String {
        val tokens = load() ?: throw SessionEndedException(ClientErrorCodes.SIGNED_OUT, null, null)
        return refresh(tokens).accessToken
    }

    /** The claims of the ID token of the session, or null. The server validated the token. */
    public suspend fun idTokenClaims(): JsonObject? = load()?.idToken?.let { decodeJwtPayload(it) }

    /** Reads the current session and its identity (`GET /v1/session`). */
    public suspend fun current(): SessionInfo {
        val response = authorized("session.read") { token, traceId ->
            http.request("GET", http.url("/v1/session"), null, traceId, bearer(token))
        }
        return response.body?.let { parseObject(it) }?.let { SessionInfo.parse(it) }
            ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE, response.traceId)
    }

    /** Reads a page of the sessions of the signed-in person (`GET /v1/sessions`). */
    @JvmOverloads
    public suspend fun listSessions(cursor: String? = null, limit: Int? = null): SessionPage {
        val query = listOfNotNull(cursor?.let { "cursor=" + encode(it) }, limit?.let { "limit=$it" }).joinToString("&")
        val path = "/v1/sessions" + if (query.isEmpty()) "" else "?$query"
        val response = authorized("sessions.list") { token, traceId ->
            http.request("GET", http.url(path), null, traceId, bearer(token))
        }
        val o = response.body?.let { parseObject(it) } ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE, response.traceId)
        val data = o.objects("data").mapNotNull { s ->
            val device = s.obj("device")
            SessionSummary(
                id = s.string("id") ?: return@mapNotNull null,
                current = s.bool("current") ?: false,
                createdAt = s.string("created_at"),
                authenticatedAt = s.string("authenticated_at"),
                expiresAt = s.string("expires_at"),
                amr = s.strings("amr"),
                acr = s.string("acr"),
                userAgent = device?.string("user_agent"),
                ipAddress = device?.string("ip_address"),
                json = s,
            )
        }
        return SessionPage(data, o.string("next_cursor")?.takeIf { it.isNotEmpty() })
    }

    /** Revokes one session of the signed-in person (`DELETE /v1/sessions/{session_id}`). */
    public suspend fun revokeSession(sessionId: String) {
        authorized("sessions.revoke") { token, traceId ->
            http.request("DELETE", http.url("/v1/sessions/" + encode(sessionId)), null, traceId, bearer(token))
        }
    }

    /**
     * Exports all data of the signed-in person (`GET /v1/session/export`). Without a recent
     * sign-in, the server returns [ReauthenticationRequiredException]: start a `step_up`
     * flow with its `maxAge`, then call this function again.
     */
    public suspend fun exportData(): DataExport {
        val response = authorized("session.export") { token, traceId ->
            http.request("GET", http.url("/v1/session/export"), null, traceId, bearer(token))
        }
        val disposition = response.headers["Content-Disposition"].orEmpty()
        val filename = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
        return DataExport(response.body.orEmpty().toByteArray(Charsets.UTF_8), filename ?: "oathid-export.json")
    }

    /**
     * Signs out. The SDK ends the session on the server (`DELETE /v1/session`), revokes the
     * refresh token (RFC 7009) and removes the tokens from the store. The store is empty
     * also if the server does not answer.
     */
    public suspend fun signOut() {
        refreshMutex.withLock {
            var tokens = load() ?: return
            try {
                // An expired access token cannot end the session on the server: refresh it first.
                if (tokens.expiresAt - nowSeconds() <= 0 && tokens.refreshToken != null) {
                    val form = mapOf("grant_type" to "refresh_token", "refresh_token" to tokens.refreshToken, "client_id" to config.clientId)
                    tokens = runCatching { tokenRequest(form, null, tokens.scope, tokens) }.getOrNull() ?: tokens
                }
                if (tokens.expiresAt - nowSeconds() > 0) {
                    val traceId = newTraceId()
                    val response = http.send(
                        http.request("DELETE", http.url("/v1/session"), null, traceId, bearer(tokens.accessToken)),
                        traceId,
                    )
                    log("session.end", response)
                }
                tokens.refreshToken?.let { refreshToken ->
                    val traceId = newTraceId()
                    val body = http.formBody(
                        mapOf("token" to refreshToken, "token_type_hint" to "refresh_token", "client_id" to config.clientId),
                    )
                    val response = http.send(http.request("POST", http.url("/oauth2/revoke"), body, traceId), traceId)
                    log("token.revoke", response)
                }
            } catch (e: NetworkException) {
                http.logger.log("session.end", mapOf("code" to e.code))
            } finally {
                clear()
            }
        }
    }

    /*
     * The token request of the grant authorization_code with the PKCE verifier, as a public
     * client. The SDK validates the ID token and writes the tokens to the store. The new
     * tokens replace the tokens of the store, for example after a step-up.
     */
    internal suspend fun exchangeCode(code: String, codeVerifier: String?, redirectUri: String?, nonce: String?, scope: String?) {
        refreshMutex.withLock {
            val form = mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "code_verifier" to codeVerifier,
                "client_id" to config.clientId,
                "redirect_uri" to redirectUri,
            )
            val tokens = tokenRequest(form, expectedNonce = nonce, requestedScope = scope, previous = null)
            store.write(TOKENS_KEY, tokens.toJson())
        }
    }

    /* The session ended on the server, for example after the deletion of the account. */
    internal suspend fun forget() = refreshMutex.withLock { clear() }

    /* After a 401 of a request with the access token: refresh one time. True if the SDK has new tokens. */
    internal suspend fun refreshAfterUnauthenticated(usedToken: String?): Boolean {
        val tokens = load() ?: return false
        if (usedToken != null && tokens.accessToken != usedToken) return true // a different caller refreshed
        refresh(tokens)
        return true
    }

    /* The access token for a flow that needs a session, or null without a session. */
    internal suspend fun accessTokenOrNull(): String? = if (load() == null) null else accessToken()

    /* One refresh at a time: a caller that waited gets the tokens of the refresh before it. */
    private suspend fun refresh(seen: TokenSet): TokenSet = refreshMutex.withLock {
        val current = load() ?: throw SessionEndedException(ClientErrorCodes.SIGNED_OUT, null, null)
        if (current.accessToken != seen.accessToken) return@withLock current
        val refreshToken = current.refreshToken
        if (refreshToken == null) {
            clear()
            throw SessionEndedException("refresh_token_missing", null, null)
        }
        val form = mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to config.clientId)
        val tokens = try {
            tokenRequest(form, expectedNonce = null, requestedScope = current.scope, previous = current)
        } catch (e: SessionEndedException) {
            clear()
            throw e
        }
        // Store first (decision D-11): the app gets the new access token only after the write.
        store.write(TOKENS_KEY, tokens.toJson())
        tokens
    }

    private suspend fun tokenRequest(form: Map<String, String?>, expectedNonce: String?, requestedScope: String?, previous: TokenSet?): TokenSet {
        val traceId = newTraceId()
        val response = http.send(http.request("POST", http.url("/oauth2/token"), http.formBody(form), traceId), traceId)
        log(if (form["grant_type"] == "refresh_token") "token.refresh" else "token.request", response)
        if (!response.isSuccess) throw http.error(ErrorSource.TOKEN_ENDPOINT, response)
        val o = response.body?.let { parseObject(it) } ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE, traceId)
        val accessToken = o.string("access_token") ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE, traceId)
        val idToken = o.string("id_token")
        if (idToken != null) validateIdToken(idToken, expectedNonce, traceId)
        val scope = o.string("scope") ?: requestedScope
        if (idToken == null && previous == null && scope?.split(' ')?.contains("openid") == true) {
            throw OathIDException(ClientErrorCodes.ID_TOKEN_INVALID, traceId)
        }
        return TokenSet(
            accessToken = accessToken,
            // A refresh response without a refresh token keeps the token of the store (RFC 6749, section 6).
            refreshToken = o.string("refresh_token") ?: previous?.refreshToken,
            idToken = idToken ?: previous?.idToken,
            expiresAt = nowSeconds() + (o.long("expires_in") ?: DEFAULT_LIFETIME_SECONDS),
            scope = scope,
        )
    }

    /*
     * The ID token comes directly from the token endpoint over TLS. Thus the TLS server
     * validation replaces the signature check (OIDC Core 1.0, section 3.1.3.7). The SDK
     * compares iss, aud, exp and nonce.
     */
    private fun validateIdToken(idToken: String, expectedNonce: String?, traceId: String) {
        val claims = decodeJwtPayload(idToken) ?: throw OathIDException(ClientErrorCodes.ID_TOKEN_INVALID, traceId)
        val audience = when (val aud = claims["aud"]) {
            is JsonPrimitive -> listOf(aud.content)
            is JsonArray -> aud.mapNotNull { (it as? JsonPrimitive)?.content }
            else -> emptyList()
        }
        val valid = claims.string("iss") == config.issuer &&
            config.clientId in audience &&
            (claims.long("exp") ?: 0) > nowSeconds() - CLOCK_SKEW_SECONDS &&
            (expectedNonce == null || claims.string("nonce") == expectedNonce)
        if (!valid) throw OathIDException(ClientErrorCodes.ID_TOKEN_INVALID, traceId)
    }

    /*
     * Sends a request with the access token. After a 401, the SDK refreshes one time and
     * sends the request again. A second 401 ends the session.
     */
    private suspend fun authorized(event: String, build: (token: String, traceId: String) -> Request): HttpResponse {
        val traceId = newTraceId()
        var token = accessToken()
        var response = http.send(build(token, traceId), traceId)
        log(event, response)
        if (response.status == 401) {
            refreshAfterUnauthenticated(token)
            token = accessToken()
            response = http.send(build(token, traceId), traceId)
            log(event, response)
            if (response.status == 401) {
                // A second 401 after a refresh: the server does not accept the session.
                clear()
                val error = http.error(ErrorSource.FLOW_API, response)
                throw error as? SessionEndedException ?: SessionEndedException(error.code, 401, error.traceId)
            }
        }
        if (!response.isSuccess) throw http.error(ErrorSource.FLOW_API, response)
        return response
    }

    private suspend fun load(): TokenSet? = store.read(TOKENS_KEY)?.let { TokenSet.fromJson(it) }

    private suspend fun clear() = store.delete(TOKENS_KEY)

    private fun bearer(token: String): Map<String, String> = mapOf("Authorization" to "Bearer $token")

    private fun nowSeconds(): Long = clock() / 1000

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun log(event: String, response: HttpResponse) {
        http.logger.log(event, mapOf("status" to response.status.toString(), "trace_id" to response.traceId))
    }

    internal companion object {
        const val TOKENS_KEY = "dev.oathid.tokens"
        const val EXPIRY_MARGIN_SECONDS = 60L
        const val CLOCK_SKEW_SECONDS = 300L
        const val DEFAULT_LIFETIME_SECONDS = 900L
    }
}

/* The payload of a JWT as JSON, or null. The SDK does not validate the signature. */
internal fun decodeJwtPayload(jwt: String): JsonObject? {
    val parts = jwt.split('.')
    if (parts.size != 3) return null
    return runCatching { parseObject(String(Base64Url.decode(parts[1]), Charsets.UTF_8)) }.getOrNull()
}

/** Reads the claims of a JWT, for example the `acr` of an access token. */
public object Jwt {
    /**
     * The claims of the JWT, or null if the text is not a JWT. The function does not
     * validate the signature: use it only for a token that the SDK got from the server.
     */
    @JvmStatic
    public fun claims(jwt: String): JsonObject? = decodeJwtPayload(jwt)
}
