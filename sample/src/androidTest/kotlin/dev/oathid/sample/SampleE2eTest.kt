package dev.oathid.sample

import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.oathid.Flow
import dev.oathid.FlowResult
import dev.oathid.FlowType
import dev.oathid.Node
import dev.oathid.OathID
import dev.oathid.OathIDConfig
import dev.oathid.android.KeystoreSecureStore
import dev.oathid.android.OathIDAndroid
import dev.oathid.testing.SoftwarePasskeyAuthenticator
import dev.oathid.testsupport.Inbox
import dev.oathid.testsupport.TestStack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

/**
 * The end-to-end tests of the sample app on the Android emulator (issue #7). The test
 * stack runs on the computer of the emulator: adb reverse maps the ports 8000, 8001 and
 * 8025 of the emulator to the computer. The passkeys use the software authenticator
 * (decision D-9).
 */
@RunWith(AndroidJUnit4::class)
class SampleE2eTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val stack = TestStack(host = "127.0.0.1").apply { relaxRiskPolicy() }

    private fun oathid(storeName: String, passkeys: SoftwarePasskeyAuthenticator? = null): OathID =
        OathIDAndroid.create(context, OathIDConfig(BuildConfig.OATHID_ISSUER, BuildConfig.OATHID_CLIENT_ID)) {
            store(KeystoreSecureStore(context, storeName))
            if (passkeys != null) passkeys(passkeys)
        }

    private val stores = mutableListOf<String>()

    private fun newStore(): String = ("e2e-" + System.nanoTime()).also { stores += it }

    /* Removes the stores and the Keystore keys of the test from the device. */
    @After
    fun removeStores() {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        for (name in stores) {
            context.deleteSharedPreferences(name)
            if (keyStore.containsAlias("$name.key")) keyStore.deleteEntry("$name.key")
        }
    }

    private suspend fun complete(oathid: OathID, start: Flow, email: String, inbox: Inbox, usePasskey: Boolean = false): Flow {
        var flow = start
        repeat(10) {
            if (flow.isFinished) return flow
            flow = when (val step = flow.step?.name) {
                "identifier" -> {
                    val passkey = flow.node("passkey") as? Node.Passkey
                    if (usePasskey && passkey != null) oathid.flows.submitPasskey(flow, passkey)
                    else oathid.flows.submit(flow, mapOf("identifier" to email, "method" to "email_code"))
                }
                "code" -> oathid.flows.submit(flow, mapOf("code" to inbox.nextCode(), "action" to "submit"))
                "passkey_enroll" -> {
                    val passkey = flow.node("passkey") as? Node.Passkey
                    if (usePasskey && passkey != null) oathid.flows.submitPasskey(flow, passkey)
                    else oathid.flows.submit(flow, mapOf("action" to "skip"))
                }
                else -> fail("unknown step $step").let { flow }
            }
        }
        fail("the flow did not end")
        return flow
    }

    @Test
    fun signInWithAnEmailCodeKeepsTheSessionInTheKeystoreStore() = runBlocking {
        val store = newStore()
        val email = stack.newEmail("android")
        val inbox = stack.inbox(email)
        val first = oathid(store)
        val flow = complete(first, first.flows.start(FlowType.SIGN_IN), email, inbox)
        assertTrue(flow.result is FlowResult.AuthorizationCode)

        // A new instance with the same Keystore store: the app started again.
        val second = oathid(store)
        assertTrue(second.session.isSignedIn())
        assertEquals(email, second.session.current().identifiers.single().value)
        second.session.signOut()
        assertFalse(second.session.isSignedIn())
        assertNull(KeystoreSecureStore(context, store).read("dev.oathid.tokens"))
    }

    @Test
    fun aFlowContinuesAfterARestartOfTheApp() = runBlocking {
        val store = newStore()
        val email = stack.newEmail("android")
        val inbox = stack.inbox(email)
        val first = oathid(store)
        var flow = first.flows.start(FlowType.SIGN_IN)
        flow = first.flows.submit(flow, mapOf("identifier" to email, "method" to "email_code"))
        val resumed = oathid(store).flows.resume()
        assertNotNull(resumed)
        resumed!!
        assertEquals(flow.step?.name, resumed.step?.name)
        complete(oathid(store), resumed, email, inbox)
        assertTrue(oathid(store).session.isSignedIn())
    }

    @Test
    fun registrationAndSignInWithAPasskey() = runBlocking {
        val authenticator = SoftwarePasskeyAuthenticator(BuildConfig.OATHID_ISSUER)
        val email = stack.newEmail("android")
        val inbox = stack.inbox(email)
        val first = oathid(newStore(), authenticator)
        complete(first, first.flows.start(FlowType.REGISTRATION), email, inbox, usePasskey = true)
        assertEquals(1, authenticator.size)
        val second = oathid(newStore(), authenticator)
        complete(second, second.flows.start(FlowType.SIGN_IN), email, inbox, usePasskey = true)
        assertTrue("hwk" in second.session.current().amr)
    }

    @Test
    fun aRestoredBackupWithoutTheKeystoreKeyGivesASignedOutState() = runBlocking {
        val store = newStore()
        val email = stack.newEmail("android")
        val first = oathid(store)
        complete(first, first.flows.start(FlowType.SIGN_IN), email, stack.inbox(email))
        assertTrue(first.session.isSignedIn())
        // A backup restores the SharedPreferences, but the Keystore has no key: delete the key.
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("$store.key")
        assertFalse(oathid(store).session.isSignedIn())
    }

    @Test
    fun theSampleScreensSignInWithAnEmailCode() {
        val email = stack.newEmail("android-ui")
        val inbox = stack.inbox(email)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun tap(tag: String) = scenario.onActivity { it.window.decorView.findViewWithTag<View>(tag).performClick() }
            fun type(tag: String, text: String) = scenario.onActivity { it.window.decorView.findViewWithTag<EditText>(tag).setText(text) }
            fun status(): String {
                var text = ""
                scenario.onActivity { text = it.window.decorView.findViewWithTag<TextView>("status").text.toString() }
                return text
            }
            fun waitFor(prefix: String) {
                val deadline = System.currentTimeMillis() + 20_000
                while (System.currentTimeMillis() < deadline) {
                    if (status().startsWith(prefix)) return
                    Thread.sleep(200)
                }
                fail("the status is \"${status()}\", not \"$prefix\"")
            }

            tap("start_sign_in")
            waitFor("step identifier")
            type("identifier", email)
            tap("method=email_code")
            // The steps after the identifier: the code and, for a new person, the passkey offer.
            val deadline = System.currentTimeMillis() + 60_000
            var last = ""
            while (System.currentTimeMillis() < deadline) {
                val now = status()
                if (now.startsWith("signed_in")) break
                if (now != last) {
                    when (now) {
                        "step code" -> {
                            type("code", inbox.nextCode())
                            tap("action=submit")
                        }
                        "step passkey_enroll" -> tap("action=skip")
                    }
                    last = now
                }
                Thread.sleep(200)
            }
            waitFor("signed_in")
            tap("sign_out")
            waitFor("signed_out")
        }
    }
}
