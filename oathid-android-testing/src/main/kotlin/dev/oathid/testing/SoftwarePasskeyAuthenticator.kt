package dev.oathid.testing

import dev.oathid.Base64Url
import dev.oathid.PasskeyAuthenticator
import dev.oathid.PasskeyCredentials
import dev.oathid.PasskeyErrorCodes
import dev.oathid.PasskeyException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/**
 * A software passkey authenticator for tests (decision D-9). It makes ES256 credentials
 * with the attestation `none`, and keeps the private keys in memory without protection.
 * Use it only in tests: never in a release build.
 *
 * [origin] is the origin in the client data, for example `http://localhost:8000`. The
 * server accepts only the origins of the tenant.
 */
public class SoftwarePasskeyAuthenticator @JvmOverloads constructor(
    private val origin: String,
    /** True: the authenticator reports user verification (the flag UV). */
    private val userVerification: Boolean = true,
    private val random: SecureRandom = SecureRandom(),
) : PasskeyAuthenticator {
    private class Credential(val id: ByteArray, val rpId: String, val userHandle: ByteArray, val keys: KeyPair, var signCount: Int)

    /* The credentials in the sequence of their registration. The lock of the map protects them. */
    private val credentials = java.util.Collections.synchronizedMap(LinkedHashMap<String, Credential>())

    /** The number of credentials of the authenticator. */
    public val size: Int get() = credentials.size

    /** Forgets all credentials, as a new device. */
    public fun clear() {
        credentials.clear()
    }

    override suspend fun create(optionsJson: String): String {
        val options = parse(optionsJson)
        val rpId = (options["rp"] as? JsonObject)?.string("id") ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
        val user = options["user"] as? JsonObject ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
        val userHandle = Base64Url.decode(user.string("id") ?: throw PasskeyException(PasskeyErrorCodes.FAILED))
        val algorithms = (options["pubKeyCredParams"] as? JsonArray).orEmpty()
            .mapNotNull { ((it as? JsonObject)?.get("alg") as? JsonPrimitive)?.content?.toIntOrNull() }
        if (ES256 !in algorithms) throw PasskeyException(PasskeyErrorCodes.UNSUPPORTED)
        val excluded = (options["excludeCredentials"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("id") }
        if (excluded.any { credentials[it]?.rpId == rpId }) throw PasskeyException(PasskeyErrorCodes.EXISTS)

        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        val id = ByteArray(16).also { random.nextBytes(it) }
        val credential = Credential(id, rpId, userHandle, keys, 0)
        val clientData = clientData("webauthn.create", options.string("challenge"))
        val publicKey = keys.public as ECPublicKey
        val coseKey = Cbor.map(
            listOf(
                Cbor.int(1) to Cbor.int(2), // kty: EC2
                Cbor.int(3) to Cbor.int(ES256), // alg: ES256
                Cbor.int(-1) to Cbor.int(1), // crv: P-256
                Cbor.int(-2) to Cbor.bytes(unsigned32(publicKey.w.affineX)),
                Cbor.int(-3) to Cbor.bytes(unsigned32(publicKey.w.affineY)),
            ),
        )
        val authData = ByteArrayOutputStream().apply {
            write(sha256(rpId.toByteArray()))
            write(flags(attested = true))
            write(ByteBuffer.allocate(4).putInt(0).array())
            write(ByteArray(16)) // AAGUID: zero for the attestation "none"
            write(ByteBuffer.allocate(2).putShort(id.size.toShort()).array())
            write(id)
            write(coseKey)
        }.toByteArray()
        // The order of the keys of CTAP2: shorter keys first.
        val attestationObject = Cbor.map(
            listOf(
                Cbor.text("fmt") to Cbor.text("none"),
                Cbor.text("attStmt") to Cbor.map(emptyList()),
                Cbor.text("authData") to Cbor.bytes(authData),
            ),
        )
        credentials[Base64Url.encode(id)] = credential
        return PasskeyCredentials.registration(
            rawId = id,
            clientDataJson = clientData,
            attestationObject = attestationObject,
            transports = listOf("internal", "hybrid"),
            authenticatorData = authData,
            publicKey = publicKey.encoded,
            publicKeyAlgorithm = ES256,
        ).toString()
    }

    override suspend fun get(optionsJson: String): String {
        val options = parse(optionsJson)
        val rpId = options.string("rpId") ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
        val allowed = (options["allowCredentials"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("id") }
        val credential = if (allowed.isEmpty()) {
            synchronized(credentials) { credentials.values.lastOrNull { it.rpId == rpId } }
        } else {
            allowed.firstNotNullOfOrNull { id -> credentials[id]?.takeIf { it.rpId == rpId } }
        } ?: throw PasskeyException(PasskeyErrorCodes.NO_CREDENTIAL)

        val clientData = clientData("webauthn.get", options.string("challenge"))
        credential.signCount++
        val authData = ByteArrayOutputStream().apply {
            write(sha256(rpId.toByteArray()))
            write(flags(attested = false))
            write(ByteBuffer.allocate(4).putInt(credential.signCount).array())
        }.toByteArray()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(credential.keys.private, random)
            update(authData)
            update(sha256(clientData))
            sign()
        }
        return PasskeyCredentials.assertion(
            rawId = credential.id,
            clientDataJson = clientData,
            authenticatorData = authData,
            signature = signature,
            userHandle = credential.userHandle,
        ).toString()
    }

    private fun clientData(type: String, challenge: String?): ByteArray {
        challenge ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
        return buildJsonObject {
            put("type", type)
            put("challenge", challenge)
            put("origin", origin)
            put("crossOrigin", false)
        }.toString().toByteArray(Charsets.UTF_8)
    }

    /* UP (user present), UV (user verified), BE and BS (a synced passkey), AT (attested data). */
    private fun flags(attested: Boolean): Int {
        var f = 0x01 or 0x08 or 0x10
        if (userVerification) f = f or 0x04
        if (attested) f = f or 0x40
        return f
    }

    private fun parse(text: String): JsonObject =
        runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrElse { throw PasskeyException(PasskeyErrorCodes.FAILED, it) }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content

    private companion object {
        const val ES256 = -7

        fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

        fun unsigned32(value: BigInteger): ByteArray {
            val bytes = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            return ByteArray(32 - bytes.size) + bytes
        }
    }
}

/* A small CBOR encoder (RFC 8949) for the attestation object and the COSE key. */
internal object Cbor {
    private fun head(major: Int, value: Long): ByteArray = when {
        value < 24 -> byteArrayOf(((major shl 5) or value.toInt()).toByte())
        value < 0x100 -> byteArrayOf(((major shl 5) or 24).toByte(), value.toByte())
        value < 0x10000 -> byteArrayOf(((major shl 5) or 25).toByte(), (value shr 8).toByte(), value.toByte())
        else -> byteArrayOf(((major shl 5) or 26).toByte()) + ByteBuffer.allocate(4).putInt(value.toInt()).array()
    }

    fun int(value: Int): ByteArray = if (value >= 0) head(0, value.toLong()) else head(1, (-1L - value))

    fun bytes(value: ByteArray): ByteArray = head(2, value.size.toLong()) + value

    fun text(value: String): ByteArray = value.toByteArray(Charsets.UTF_8).let { head(3, it.size.toLong()) + it }

    fun map(entries: List<Pair<ByteArray, ByteArray>>): ByteArray =
        entries.fold(head(5, entries.size.toLong())) { acc, (k, v) -> acc + k + v }
}
