package dev.oathid

import dev.oathid.internal.long
import dev.oathid.internal.parseObject
import dev.oathid.internal.string
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.SecureRandom

/** The options of [BrowserSignIn.start]. */
public class BrowserSignInOptions @JvmOverloads constructor(
    /** The requested `acr` values, in the sequence of preference. */
    public val acrValues: List<String> = emptyList(),
    /** The maximum age of the authentication in seconds (OIDC `max_age`). */
    public val maxAge: Long? = null,
    /** The OIDC `prompt`, for example `login`. */
    public val prompt: String? = null,
    /** The OIDC `login_hint`, for example the email address that the person typed. */
    public val loginHint: String? = null,
)

/** An authorization request: open [url] in the system browser. */
public class AuthorizationRequest internal constructor(
    /** The URL of the authorize endpoint with all parameters. */
    public val url: String,
    /** The redirect URI. The browser comes back to the app with this URI. */
    public val redirectUri: String,
) {
    override fun toString(): String = "AuthorizationRequest(redirectUri=$redirectUri)"
}

/**
 * The sign-in through the authorize endpoint in the system browser (RFC 8252, decision
 * D-3): PKCE S256, `state` and `nonce`. The tokens go to the same store and the same
 * refresh as the tokens of a flow.
 *
 * It is necessary for a client without the first-party flag, and for the social sign-in
 * until the server defines the `redirect` node in native mode.
 *
 * `oathid-android` opens the URL with Auth Tab or a Custom Tab. The pending request
 * (the verifier, `state` and `nonce`) stays in the secure store, thus the sign-in can
 * complete after the operating system stops the app while the browser is open.
 */
public class BrowserSignIn internal constructor(
    private val config: OathIDConfig,
    private val store: SecureStore,
    private val session: SessionManager,
    private val locales: () -> List<String>,
    private val random: SecureRandom = SecureRandom(),
) {
    private val mutex = Mutex()

    /**
     * Makes an authorization request, and keeps it as the pending request. A new request
     * replaces the pending request. [redirectUri] replaces the redirect URI of the
     * configuration.
     */
    @JvmOverloads
    public suspend fun start(options: BrowserSignInOptions = BrowserSignInOptions(), redirectUri: String? = null): AuthorizationRequest =
        mutex.withLock {
            val redirect = redirectUri ?: config.redirectUri ?: throw OathIDException(ClientErrorCodes.REDIRECT_URI_MISSING)
            val pkce = Pkce.create(random)
            val state = randomToken(random)
            val nonce = randomToken(random)
            val url = config.issuer.toHttpUrl().newBuilder()
                .addPathSegments("oauth2/authorize")
                .addQueryParameter("response_type", "code")
                .addQueryParameter("client_id", config.clientId)
                .addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("scope", config.scope)
                .addQueryParameter("state", state)
                .addQueryParameter("nonce", nonce)
                .addQueryParameter("code_challenge", pkce.challenge)
                .addQueryParameter("code_challenge_method", "S256")
                .apply {
                    val languages = locales().filter { it.isNotBlank() && it.length <= 35 }.distinct().take(6)
                    if (languages.isNotEmpty()) addQueryParameter("ui_locales", languages.joinToString(" "))
                    if (options.acrValues.isNotEmpty()) addQueryParameter("acr_values", options.acrValues.joinToString(" "))
                    options.maxAge?.let { addQueryParameter("max_age", it.toString()) }
                    options.prompt?.let { addQueryParameter("prompt", it) }
                    options.loginHint?.let { addQueryParameter("login_hint", it) }
                }
                .build()
            val pending = buildJsonObject {
                put("v", 1)
                put("code_verifier", pkce.verifier)
                put("state", state)
                put("nonce", nonce)
                put("redirect_uri", redirect)
                put("created_at", System.currentTimeMillis() / 1000)
            }
            store.write(PENDING_KEY, pending.toString())
            AuthorizationRequest(url.toString(), redirect)
        }

    /** True if a request waits for its redirect. */
    public suspend fun isPending(): Boolean = store.read(PENDING_KEY) != null

    /**
     * Completes the pending request with the redirect URI that the browser gave back to
     * the app. The SDK compares `state` and `iss`, gets the tokens with the code and the
     * PKCE verifier, and validates the ID token. After an error or a success, the request
     * is not pending.
     *
     * Errors: `state_mismatch`, the OAuth error of the redirect (for example
     * `access_denied`), or the errors of the token request.
     */
    public suspend fun complete(callbackUri: String): Unit = mutex.withLock {
        val pending = store.read(PENDING_KEY)?.let { parseObject(it) }?.takeIf { it.long("v") == 1L }
            ?: throw OathIDException(ClientErrorCodes.NO_FLOW)
        try {
            val url: HttpUrl = callbackUri.toHttpUrlOrNull() ?: callbackHttpUrl(callbackUri)
                ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE)
            if (url.queryParameter("state") != pending.string("state")) throw OathIDException(ClientErrorCodes.STATE_MISMATCH)
            // RFC 9207: if the server sends iss, it must be the issuer of the configuration.
            url.queryParameter("iss")?.let { if (it != config.issuer) throw OathIDException(ClientErrorCodes.ISSUER_MISMATCH) }
            url.queryParameter("error")?.let { throw OathIDException(it) }
            val code = url.queryParameter("code") ?: throw OathIDException(ClientErrorCodes.INVALID_RESPONSE)
            session.exchangeCode(code, pending.string("code_verifier"), pending.string("redirect_uri"), pending.string("nonce"), config.scope)
        } finally {
            store.delete(PENDING_KEY)
        }
    }

    /** Forgets the pending request, for example after the person closed the browser. */
    public suspend fun cancel(): Unit = mutex.withLock { store.delete(PENDING_KEY) }

    internal companion object {
        const val PENDING_KEY = "dev.oathid.browser"

        /* A redirect URI with a private-use scheme, for example com.example.app:/callback?code=...: only its query matters. */
        fun callbackHttpUrl(uri: String): HttpUrl? {
            val query = uri.substringAfter('?', "").substringBefore('#')
            return "https://callback.invalid/?$query".toHttpUrlOrNull()
        }
    }
}
