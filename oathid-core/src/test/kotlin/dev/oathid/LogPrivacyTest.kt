package dev.oathid

import kotlinx.coroutines.runBlocking
import org.testng.annotations.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Issue #2: the logs contain no personal data, no codes and no tokens (record 0020).
 * The test runs a flow with values of each kind, and searches the log for them.
 */
class LogPrivacyTest {
    @Test
    fun `the log of a flow has no personal data, no codes and no tokens`() = runBlocking {
        val secrets = listOf(
            "ada@example.com", // personal data
            "Ada Lovelace", // personal data
            "731904", // an email code
            "Zmxvdy10b2tlbi1zZWNyZXQ", // the flow token
            "cmVjb3ZlcnktY29kZQ", // a recovery code
        )
        TestServer().use { server ->
            val logger = RecordingLogger()
            val store = InMemorySecureStore()
            val oathid = testOathID(server, store, logger)
            server.enqueue(201, flowJson(flowToken = secrets[3]))
            var flow = oathid.flows.start(FlowType.SIGN_IN)
            server.enqueue(200, flowJson(step = "code"))
            flow = oathid.flows.submit(flow, mapOf("identifier" to secrets[0], "method" to "email_code", "name" to secrets[1]))
            server.enqueue(400, flowJson(step = "code"))
            flow = oathid.flows.submit(flow, mapOf("code" to secrets[2]))
            server.enqueue(200, flowJson(step = "recovery_code"))
            flow = oathid.flows.submit(flow, mapOf("recovery_code" to secrets[4]))
            server.enqueue(410, """{"code":"flow_expired","title":"t","status":410}""", mapOf("Content-Type" to "application/problem+json"))
            assertFailsWith<FlowExpiredException> { oathid.flows.submit(flow, mapOf("code" to secrets[2])) }

            val verifierAndState = store.read(FlowClient.ACTIVE_FLOW_KEY).orEmpty()
            assertTrue(logger.lines.size >= 5, "each request writes one log line")
            for (line in logger.lines) {
                for (secret in secrets) assertTrue(secret !in line, "the log has a secret: $line")
                assertTrue(!line.contains("flow_token") && !line.contains("code_verifier"), "the log has a stored value: $line")
            }
            assertTrue(verifierAndState.isEmpty(), "the expired flow is not in the store")
        }
    }
}
