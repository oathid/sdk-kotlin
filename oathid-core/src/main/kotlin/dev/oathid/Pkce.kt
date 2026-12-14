package dev.oathid

import java.security.MessageDigest
import java.security.SecureRandom

/** A PKCE pair (RFC 7636) with the method S256. */
public class PkcePair internal constructor(
    /** Keep the verifier in the secure store. The token request sends it. */
    public val verifier: String,
    /** The start of a flow sends the challenge. */
    public val challenge: String,
) {
    /** Always `S256`. */
    public val method: String get() = "S256"

    override fun toString(): String = "PkcePair(S256)"
}

/** PKCE S256 (RFC 7636). */
public object Pkce {
    /** Makes a verifier from 32 random bytes of [random], and its challenge. */
    @JvmStatic
    @JvmOverloads
    public fun create(random: SecureRandom = SecureRandom()): PkcePair {
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val verifier = Base64Url.encode(bytes)
        return PkcePair(verifier, challenge(verifier))
    }

    /** The S256 challenge of a verifier (RFC 7636, section 4.2). */
    @JvmStatic
    public fun challenge(verifier: String): String =
        Base64Url.encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** A pair from a known verifier, for example after a restart of the app. */
    @JvmStatic
    public fun fromVerifier(verifier: String): PkcePair = PkcePair(verifier, challenge(verifier))
}

/** Random values for `state` and `nonce`: 16 random bytes in base64url. */
internal fun randomToken(random: SecureRandom = SecureRandom()): String =
    Base64Url.encode(ByteArray(16).also { random.nextBytes(it) })
