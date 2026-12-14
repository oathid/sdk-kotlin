package dev.oathid

import dev.oathid.internal.Http
import okhttp3.OkHttpClient
import java.util.Locale

/**
 * The entry point of the SDK for one client of one tenant. Make one instance for each
 * process, and keep it: the instance serializes the changes of the stored state.
 *
 * On Android, `OathIDAndroid.create()` of `oathid-android` makes the instance with the
 * secure store of the Android Keystore and the preferred languages of the device.
 */
public class OathID private constructor(
    /** The configuration. */
    public val config: OathIDConfig,
    /** The client of the Flow API in native mode. */
    public val flows: FlowClient,
    /** The session: the tokens, the refresh, the session endpoints and the sign-out. */
    public val session: SessionManager,
    /** The sign-in through the authorize endpoint in the system browser (RFC 8252). */
    public val browser: BrowserSignIn,
) {
    /** Makes an [OathID] instance. */
    public class Builder(private val config: OathIDConfig) {
        private var store: SecureStore = InMemorySecureStore()
        private var httpClient: OkHttpClient? = null
        private var locales: () -> List<String> = { listOf(Locale.getDefault().toLanguageTag()) }
        private var logger: OathIDLogger = OathIDLogger.NONE
        private var clock: () -> Long = System::currentTimeMillis
        private var passkeys: PasskeyAuthenticator? = null

        /** The secure store of the tokens and of the active flow. The default keeps them in memory only. */
        public fun store(store: SecureStore): Builder = apply { this.store = store }

        /** The HTTP client, for example with the certificate pinning of the app. */
        public fun httpClient(client: OkHttpClient): Builder = apply { this.httpClient = client }

        /**
         * The preferred languages of the person (BCP 47), in the sequence of preference.
         * The start of a flow sends the first one in `locale`. Each request sends all of
         * them in `Accept-Language`.
         */
        public fun locales(locales: () -> List<String>): Builder = apply { this.locales = locales }

        /** The authenticator of [FlowClient.submitPasskey]. `oathid-android` sets Credential Manager. */
        public fun passkeys(authenticator: PasskeyAuthenticator): Builder = apply { this.passkeys = authenticator }

        /** The log of the SDK. The default writes nothing. */
        public fun logger(logger: OathIDLogger): Builder = apply { this.logger = logger }

        /* The clock in epoch milliseconds, for tests. */
        internal fun clock(clock: () -> Long): Builder = apply { this.clock = clock }

        public fun build(): OathID {
            val http = Http(httpClient ?: OkHttpClient(), config.issuer, locales, logger)
            val session = SessionManager(config, http, store, clock)
            val flows = FlowClient(config, http, store, locales)
            flows.passkeys = passkeys
            flows.accessToken = { session.accessTokenOrNull() }
            flows.onUnauthenticated = { used -> session.refreshAfterUnauthenticated(used) }
            flows.onSignedOut = { session.forget() }
            flows.onAuthorizationCode = { active, result ->
                session.exchangeCode(result.code, active.codeVerifier, active.redirectUri, active.nonce, active.scope)
            }
            return OathID(config, flows, session, BrowserSignIn(config, store, session, locales))
        }
    }

    public companion object {
        /** A builder with the defaults: a store in memory and the default locale of the JVM. */
        @JvmStatic
        public fun builder(config: OathIDConfig): Builder = Builder(config)
    }
}
