package dev.oathid

/** The configuration of the SDK for one client of one tenant. */
public class OathIDConfig @JvmOverloads constructor(
    /**
     * The issuer URL of the tenant, for example `https://login.example.com`. Plain `http`
     * is permitted only for a local server: `localhost`, `127.0.0.1`, `::1` or `10.0.2.2`
     * (the computer of the Android emulator).
     */
    issuer: String,
    /** The client ID. The flows of native mode need a client with the first-party flag. */
    public val clientId: String,
    /**
     * The scopes of the tokens. The server gives a refresh token only for the scope
     * `offline_access`, and only to a client with the grant `refresh_token`.
     */
    public val scopes: List<String> = listOf("openid", "offline_access"),
    /**
     * The redirect URI of the browser sign-in (RFC 8252): an app link (`https`) or a
     * private-use scheme, for example `com.example.app:/oauth2/callback`. The flows of
     * native mode do not use it.
     */
    public val redirectUri: String? = null,
) {
    /** The issuer URL without a slash at the end. */
    public val issuer: String = issuer.trimEnd('/')

    init {
        val url = java.net.URI(this.issuer)
        // Plain http only for a local server: the SDK trusts the ID token because of TLS.
        val local = url.host in setOf("localhost", "127.0.0.1", "[::1]", "::1", "10.0.2.2")
        require(url.scheme == "https" || (url.scheme == "http" && local)) { "issuer_invalid" }
        require(clientId.isNotBlank()) { "client_id_invalid" }
    }

    internal val scope: String get() = scopes.joinToString(" ")
}
