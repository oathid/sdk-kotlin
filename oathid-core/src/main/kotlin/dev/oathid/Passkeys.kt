package dev.oathid

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * An authenticator for the ceremonies of the `passkey` nodes, in the JSON forms of
 * WebAuthn Level 3.
 *
 * `oathid-android` has the authenticator of Credential Manager. `oathid-android-testing`
 * has a software authenticator for the tests (decision D-9).
 */
public interface PasskeyAuthenticator {
    /**
     * Makes a new credential. [optionsJson] is `PublicKeyCredentialCreationOptionsJSON`.
     * Returns `RegistrationResponseJSON`. Throws [PasskeyException] on a failure or a cancel.
     */
    public suspend fun create(optionsJson: String): String

    /**
     * Signs in with a credential. [optionsJson] is `PublicKeyCredentialRequestOptionsJSON`.
     * Returns `AuthenticationResponseJSON`. Throws [PasskeyException] on a failure or a cancel.
     */
    public suspend fun get(optionsJson: String): String
}

/**
 * The JSON forms of the credentials (`PublicKeyCredential.toJSON()`), from their bytes.
 * The value of a passkey node in a submit has this form.
 */
public object PasskeyCredentials {
    /** `RegistrationResponseJSON` of a new credential. */
    @JvmStatic
    @JvmOverloads
    public fun registration(
        rawId: ByteArray,
        clientDataJson: ByteArray,
        attestationObject: ByteArray,
        transports: List<String> = emptyList(),
        authenticatorAttachment: String? = "platform",
        authenticatorData: ByteArray? = null,
        publicKey: ByteArray? = null,
        publicKeyAlgorithm: Int? = null,
    ): JsonObject = buildJsonObject {
        put("id", Base64Url.encode(rawId))
        put("rawId", Base64Url.encode(rawId))
        put("type", "public-key")
        authenticatorAttachment?.let { put("authenticatorAttachment", it) }
        put("clientExtensionResults", JsonObject(emptyMap()))
        put(
            "response",
            buildJsonObject {
                put("clientDataJSON", Base64Url.encode(clientDataJson))
                put("attestationObject", Base64Url.encode(attestationObject))
                put("transports", JsonArray(transports.map { JsonPrimitive(it) }))
                authenticatorData?.let { put("authenticatorData", Base64Url.encode(it)) }
                publicKey?.let { put("publicKey", Base64Url.encode(it)) }
                publicKeyAlgorithm?.let { put("publicKeyAlgorithm", it) }
            },
        )
    }

    /** `AuthenticationResponseJSON` of a sign-in. */
    @JvmStatic
    @JvmOverloads
    public fun assertion(
        rawId: ByteArray,
        clientDataJson: ByteArray,
        authenticatorData: ByteArray,
        signature: ByteArray,
        userHandle: ByteArray?,
        authenticatorAttachment: String? = "platform",
    ): JsonObject = buildJsonObject {
        put("id", Base64Url.encode(rawId))
        put("rawId", Base64Url.encode(rawId))
        put("type", "public-key")
        authenticatorAttachment?.let { put("authenticatorAttachment", it) }
        put("clientExtensionResults", JsonObject(emptyMap()))
        put(
            "response",
            buildJsonObject {
                put("clientDataJSON", Base64Url.encode(clientDataJson))
                put("authenticatorData", Base64Url.encode(authenticatorData))
                put("signature", Base64Url.encode(signature))
                userHandle?.let { put("userHandle", Base64Url.encode(it)) }
            },
        )
    }
}
