package dev.oathid

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.testng.annotations.Test
import java.net.URLDecoder
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowserSignInTest {
    private val redirect = "dev.oathid.sample:/oauth2/callback"

    private fun oathid(server: TestServer, store: SecureStore = InMemorySecureStore()): OathID =
        OathID.builder(OathIDConfig(server.issuer, "cli_browser", redirectUri = redirect))
            .store(store).locales { listOf("fr-CA", "en") }.build()

    private fun form(body: String): Map<String, String> = body.split('&').associate {
        val (k, v) = it.split('=', limit = 2)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    @Test
    fun `the authorization request has PKCE, state, nonce and the languages`() = runBlocking {
        TestServer().use { server ->
            val request = oathid(server).browser.start(BrowserSignInOptions(acrValues = listOf("urn:oathid:aal2"), prompt = "login"))
            val url = request.url.toHttpUrl()
            assertEquals("/oauth2/authorize", url.encodedPath)
            assertEquals("code", url.queryParameter("response_type"))
            assertEquals("cli_browser", url.queryParameter("client_id"))
            assertEquals(redirect, url.queryParameter("redirect_uri"))
            assertEquals("openid offline_access", url.queryParameter("scope"))
            assertEquals("S256", url.queryParameter("code_challenge_method"))
            assertEquals(43, url.queryParameter("code_challenge")!!.length)
            assertTrue(url.queryParameter("state")!!.isNotEmpty())
            assertTrue(url.queryParameter("nonce")!!.isNotEmpty())
            assertEquals("fr-CA en", url.queryParameter("ui_locales"))
            assertEquals("urn:oathid:aal2", url.queryParameter("acr_values"))
            assertEquals("login", url.queryParameter("prompt"))
        }
    }

    @Test
    fun `a redirect with an incorrect state is refused`() = runBlocking {
        TestServer().use { server ->
            val oathid = oathid(server)
            oathid.browser.start()
            val error = assertFailsWith<OathIDException> { oathid.browser.complete("$redirect?code=Y29kZQ&state=other") }
            assertEquals(ClientErrorCodes.STATE_MISMATCH, error.code)
            assertEquals(0, server.requestCount, "no token request")
            assertFalse(oathid.browser.isPending())
            assertFalse(oathid.session.isSignedIn())
        }
    }

    @Test
    fun `a redirect with an OAuth error gives the error code`() = runBlocking {
        TestServer().use { server ->
            val oathid = oathid(server)
            val state = oathid.browser.start().url.toHttpUrl().queryParameter("state")
            val error = assertFailsWith<OathIDException> { oathid.browser.complete("$redirect?error=access_denied&state=$state") }
            assertEquals("access_denied", error.code)
        }
    }

    @Test
    fun `a redirect from a different issuer is refused`() = runBlocking {
        TestServer().use { server ->
            val oathid = oathid(server)
            val state = oathid.browser.start().url.toHttpUrl().queryParameter("state")
            val error = assertFailsWith<OathIDException> {
                oathid.browser.complete("$redirect?code=Y29kZQ&state=$state&iss=https%3A%2F%2Fevil.example")
            }
            assertEquals(ClientErrorCodes.ISSUER_MISMATCH, error.code)
        }
    }

    @Test
    fun `a correct redirect gets the tokens with the verifier and the redirect URI`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val oathid = oathid(server, store)
            val url = oathid.browser.start().url.toHttpUrl()
            server.enqueue(200, tokenResponse(server.issuer, url.queryParameter("nonce"), aud = "cli_browser"))
            oathid.browser.complete("$redirect?code=Y29kZQ&state=${url.queryParameter("state")}&iss=${server.issuer}")
            val values = form(server.take().body!!.utf8())
            assertEquals("authorization_code", values["grant_type"])
            assertEquals(redirect, values["redirect_uri"])
            assertEquals(url.queryParameter("code_challenge"), Pkce.challenge(values["code_verifier"]!!))
            assertTrue(oathid.session.isSignedIn())
            assertFalse(oathid.browser.isPending())
        }
    }

    @Test
    fun `the pending request survives a restart of the app`() = runBlocking {
        TestServer().use { server ->
            val store = InMemorySecureStore()
            val url = oathid(server, store).browser.start().url.toHttpUrl()
            val second = oathid(server, store)
            assertTrue(second.browser.isPending())
            server.enqueue(200, tokenResponse(server.issuer, url.queryParameter("nonce"), aud = "cli_browser"))
            second.browser.complete("$redirect?code=Y29kZQ&state=${url.queryParameter("state")}")
            assertTrue(second.session.isSignedIn())
        }
    }
}
