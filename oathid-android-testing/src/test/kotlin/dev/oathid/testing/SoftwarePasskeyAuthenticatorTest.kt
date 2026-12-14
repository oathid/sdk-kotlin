package dev.oathid.testing

import dev.oathid.Base64Url
import dev.oathid.PasskeyErrorCodes
import dev.oathid.PasskeyException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.testng.annotations.Test
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SoftwarePasskeyAuthenticatorTest {
    private val creation = """{"rp":{"id":"localhost","name":"OathID"},"user":{"id":"aWRuXzAx","name":"ada@example.com","displayName":"Ada"},""" +
        """"challenge":"MDEyMzQ1Njc4OTo7PD0-P0BBQkNERUZHSElKS0xNTk8","pubKeyCredParams":[{"type":"public-key","alg":-7}]}"""

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun JsonObject.str(vararg path: String): String {
        var o = this
        for (p in path.dropLast(1)) o = o[p]!!.jsonObject
        return o[path.last()]!!.jsonPrimitive.content
    }

    @Test
    fun `a registration has the attestation none and the client data of the origin`() = runBlocking {
        val authenticator = SoftwarePasskeyAuthenticator("http://localhost:8000")
        val registration = json(authenticator.create(creation))
        assertEquals(registration.str("id"), registration.str("rawId"))
        val clientData = json(String(Base64Url.decode(registration.str("response", "clientDataJSON"))))
        assertEquals("webauthn.create", clientData.str("type"))
        assertEquals("http://localhost:8000", clientData.str("origin"))
        assertEquals("MDEyMzQ1Njc4OTo7PD0-P0BBQkNERUZHSElKS0xNTk8", clientData.str("challenge"))
        val attestation = Base64Url.decode(registration.str("response", "attestationObject"))
        // a3 63 "fmt" 64 "none": a map of 3 items, then the key "fmt" with the value "none".
        assertEquals("a363666d74646e6f6e65", attestation.copyOf(10).joinToString("") { "%02x".format(it) })
        assertEquals(1, authenticator.size)
    }

    @Test
    fun `an assertion has a signature that the public key of the registration validates`() = runBlocking {
        val authenticator = SoftwarePasskeyAuthenticator("http://localhost:8000")
        val registration = json(authenticator.create(creation))
        val request = """{"challenge":"EBESExQVFhcYGRobHB0eHyAhIiMkJSYnKCkqKywtLi8","rpId":"localhost",""" +
            """"allowCredentials":[{"type":"public-key","id":"${registration.str("id")}"}]}"""
        val assertion = json(authenticator.get(request))
        assertEquals(registration.str("id"), assertion.str("id"))
        assertEquals("aWRuXzAx", assertion.str("response", "userHandle"))
        val authData = Base64Url.decode(assertion.str("response", "authenticatorData"))
        val clientData = Base64Url.decode(assertion.str("response", "clientDataJSON"))
        assertTrue(authData[32].toInt() and 0x05 == 0x05, "the flags UP and UV")
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64Url.decode(registration.str("response", "publicKey"))))
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(authData)
            update(MessageDigest.getInstance("SHA-256").digest(clientData))
            verify(Base64Url.decode(assertion.str("response", "signature")))
        }
        assertTrue(valid)
    }

    @Test
    fun `a discoverable sign-in uses the credential of the relying party`() = runBlocking {
        val authenticator = SoftwarePasskeyAuthenticator("http://localhost:8000")
        authenticator.create(creation)
        val assertion = json(authenticator.get("""{"challenge":"AAAA","rpId":"localhost"}"""))
        assertEquals("aWRuXzAx", assertion.str("response", "userHandle"))
        val error = assertFailsWith<PasskeyException> { authenticator.get("""{"challenge":"AAAA","rpId":"example.com"}""") }
        assertEquals(PasskeyErrorCodes.NO_CREDENTIAL, error.code)
    }

    @Test
    fun `an excluded credential gives passkey_exists`() = runBlocking {
        val authenticator = SoftwarePasskeyAuthenticator("http://localhost:8000")
        val id = json(authenticator.create(creation)).str("id")
        val again = creation.dropLast(1) + ""","excludeCredentials":[{"type":"public-key","id":"$id"}]}"""
        val error = assertFailsWith<PasskeyException> { authenticator.create(again) }
        assertEquals(PasskeyErrorCodes.EXISTS, error.code)
    }
}
