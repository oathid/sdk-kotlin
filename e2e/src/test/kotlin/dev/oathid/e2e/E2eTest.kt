package dev.oathid.e2e

import dev.oathid.Flow
import dev.oathid.FlowResult
import dev.oathid.FlowType
import dev.oathid.InMemorySecureStore
import dev.oathid.Node
import dev.oathid.OathID
import dev.oathid.OathIDConfig
import dev.oathid.SecureStore
import dev.oathid.SessionEndedException
import dev.oathid.StartOptions
import dev.oathid.Jwt
import dev.oathid.testing.SoftwarePasskeyAuthenticator
import dev.oathid.testsupport.HttpBrowser
import dev.oathid.testsupport.Inbox
import dev.oathid.testsupport.TestStack
import dev.oathid.testsupport.Totp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.testng.annotations.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The end-to-end tests of oathid-core against the test stack (issue #7). Each test uses a
 * new person. The passkey ceremonies use the software authenticator (decision D-9).
 */
class E2eTest {
    private val stack = TestStack().apply { relaxRiskPolicy() }

    private fun oathid(store: SecureStore = InMemorySecureStore(), passkeys: SoftwarePasskeyAuthenticator? = null): OathID =
        OathID.builder(OathIDConfig(stack.issuer, stack.clientId))
            .httpClient(stack.httpClient)
            .store(store)
            .locales { listOf("en") }
            .apply { if (passkeys != null) passkeys(passkeys) }
            .build()

    /** The state of a person in a test: the email address, the mailbox and the TOTP key. */
    private class Person(val email: String, val inbox: Inbox) {
        var totpSecret: String? = null
    }

    /**
     * Completes a flow: each known step gets its values. A passkey step uses the passkey
     * if [usePasskey] is true, else it is skipped.
     */
    private suspend fun complete(oathid: OathID, start: Flow, person: Person, usePasskey: Boolean = false, maxSteps: Int = 12): Flow {
        var flow = start
        var totpUsed = false
        repeat(maxSteps) {
            if (flow.isFinished) return flow
            val step = flow.step ?: fail("no step")
            flow = when (step.name) {
                "identifier" -> {
                    val passkey = flow.node("passkey") as? Node.Passkey
                    if (usePasskey && passkey != null) oathid.flows.submitPasskey(flow, passkey)
                    else oathid.flows.submit(flow, mapOf("identifier" to person.email, "method" to "email_code"))
                }
                "code" -> oathid.flows.submit(flow, mapOf("code" to person.inbox.nextCode(), "action" to "submit"))
                "passkey_enroll" -> {
                    val passkey = flow.node("passkey") as? Node.Passkey
                    if (usePasskey && passkey != null) oathid.flows.submitPasskey(flow, passkey)
                    else oathid.flows.submit(flow, mapOf("action" to "skip"))
                }
                "second_factor", "step_up" -> {
                    val secret = person.totpSecret
                    if (secret != null && !totpUsed && flow.node("totp_code") != null) {
                        totpUsed = true
                        oathid.flows.submit(flow, mapOf("method" to "totp", "totp_code" to Totp.code(secret)))
                    } else {
                        oathid.flows.submit(flow, mapOf("method" to "email_code"))
                    }
                }
                else -> fail("the test does not know the step ${step.name}: ${flow.toJson()}")
            }
            if (flow.hasErrors()) fail("the step ${step.name} gave errors: ${flow.messages()}")
        }
        fail("the flow did not end in $maxSteps steps")
    }

    private fun person(): Person = stack.newEmail().let { Person(it, stack.inbox(it)) }

    @Test
    fun `sign-in with an email code, the session endpoints, the refresh and the sign-out`(): Unit = runBlocking {
        val oathid = oathid()
        val person = person()
        val flow = complete(oathid, oathid.flows.start(FlowType.SIGN_IN), person)
        assertIs<FlowResult.AuthorizationCode>(flow.result)
        assertTrue(oathid.session.isSignedIn())

        val session = oathid.session.current()
        assertEquals(person.email, session.identifiers.single { it.type == "email" }.value)
        assertTrue("otp" in session.amr)
        val claims = assertNotNull(oathid.session.idTokenClaims())
        assertEquals(session.identityId, claims["sub"]?.jsonPrimitive?.content)

        val before = oathid.session.accessToken()
        val after = oathid.session.refresh()
        assertTrue(before != after, "the refresh gives a new access token")
        assertTrue(oathid.session.listSessions().data.any { it.current })

        oathid.session.signOut()
        assertFalse(oathid.session.isSignedIn())
        assertFailsWith<SessionEndedException> { oathid.session.current() }
    }

    @Test
    fun `registration with a passkey, then a sign-in with the passkey`() = runBlocking {
        val authenticator = SoftwarePasskeyAuthenticator(stack.issuer)
        val person = person()
        val first = oathid(passkeys = authenticator)
        complete(first, first.flows.start(FlowType.REGISTRATION), person, usePasskey = true)
        assertTrue(first.session.isSignedIn())
        assertEquals(1, authenticator.size, "the registration made a passkey")

        val second = oathid(passkeys = authenticator)
        val flow = complete(second, second.flows.start(FlowType.SIGN_IN), person, usePasskey = true)
        assertIs<FlowResult.AuthorizationCode>(flow.result)
        val amr = second.session.current().amr
        assertTrue("hwk" in amr, "a passkey sign-in has the amr hwk: $amr")
    }

    @Test
    fun `a flow continues after a restart of the app`() = runBlocking {
        val store = InMemorySecureStore()
        val person = person()
        val first = oathid(store)
        var flow = first.flows.start(FlowType.SIGN_IN)
        flow = first.flows.submit(flow, mapOf("identifier" to person.email, "method" to "email_code"))
        val stepBefore = flow.step?.name

        // A new instance with the same store: the operating system stopped the app.
        val second = oathid(store)
        val resumed = assertNotNull(second.flows.resume())
        assertEquals(stepBefore, resumed.step?.name)
        complete(second, resumed, person)
        assertTrue(second.session.isSignedIn())
    }

    @Test
    fun `settings adds a TOTP authenticator, and a step-up gives aal2`() = runBlocking {
        val oathid = oathid()
        val person = person()
        complete(oathid, oathid.flows.start(FlowType.SIGN_IN), person)

        var settings = oathid.flows.start(FlowType.SETTINGS)
        settings = oathid.flows.submit(settings, mapOf("action" to "add_totp"))
        if (settings.step?.name == "step_up") settings = complete(oathid, settings, person, maxSteps = 3)
        assertEquals("totp_enroll", settings.step?.name, settings.toJson())
        val secret = assertNotNull((settings.node("totp_qr") as Node.Image).value)
        person.totpSecret = secret
        settings = oathid.flows.submit(settings, mapOf("totp_code" to Totp.code(secret), "action" to "submit"))
        assertEquals("recovery_codes", settings.step?.name, settings.toJson())
        assertEquals(10, (settings.node("recovery_codes") as Node.Text).values.size)
        settings = oathid.flows.submit(settings, mapOf("action" to "done"))
        settings = oathid.flows.submit(settings, mapOf("action" to "done"))
        assertIs<FlowResult.Redirect>(settings.result)

        // The server accepts each time step of a TOTP key one time.
        Totp.nextStep()
        val stepUp = oathid.flows.start(FlowType.STEP_UP, StartOptions(acrValues = listOf("urn:oathid:aal2")))
        val done = complete(oathid, stepUp, person)
        assertIs<FlowResult.AuthorizationCode>(done.result)
        val acr = Jwt.claims(oathid.session.accessToken())?.get("acr")?.jsonPrimitive?.content
        assertEquals("urn:oathid:aal2", acr)
        assertEquals("urn:oathid:aal2", oathid.session.current().acr)
    }

    @Test
    fun `browser sign-in with a client of the Admin API`() = runBlocking {
        val redirect = "dev.oathid.sample:/oauth2/callback"
        val clientId = stack.addClient(redirect)
        val oathid = OathID.builder(OathIDConfig(stack.issuer, clientId, redirectUri = redirect))
            .httpClient(stack.httpClient).store(InMemorySecureStore()).locales { listOf("en") }.build()
        val person = person()
        val request = oathid.browser.start()
        val callback = HttpBrowser(stack).authorize(request.url) { flowId, browser ->
            var flow = browser.flow(flowId)
            repeat(8) {
                val result = flow["result"] as? JsonObject
                if (result != null) return@authorize (result["redirect_to"] as JsonPrimitive).content
                flow = when (val step = ((flow["step"] as JsonObject)["name"] as JsonPrimitive).content) {
                    "identifier" -> browser.submit(flow, mapOf("identifier" to person.email, "method" to "email_code"))
                    "code" -> browser.submit(flow, mapOf("code" to person.inbox.nextCode(), "action" to "submit"))
                    "passkey_enroll" -> browser.submit(flow, mapOf("action" to "skip"))
                    "consent" -> browser.submit(flow, mapOf("action" to "accept"))
                    else -> fail("the test does not know the step $step")
                }
            }
            fail("the browser flow did not end")
        }
        assertTrue(callback.startsWith("$redirect?"), callback)
        oathid.browser.complete(callback)
        assertTrue(oathid.session.isSignedIn())
        assertEquals(person.email, oathid.session.current().identifiers.single().value)
    }
}
