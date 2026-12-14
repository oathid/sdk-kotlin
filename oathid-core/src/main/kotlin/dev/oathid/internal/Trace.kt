package dev.oathid.internal

import java.security.SecureRandom

/*
 * W3C Trace Context. The SDK sends a `traceparent` header on each request (record 0020).
 * All requests of one flow use one trace ID. Thus the server logs of a flow have the same
 * trace ID, and support can find them. The SDK sends no data to a third party.
 */

private val random = SecureRandom()

private fun randomHex(bytes: Int): String {
    val data = ByteArray(bytes)
    do {
        random.nextBytes(data)
    } while (data.all { it == 0.toByte() })
    return data.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** A new trace ID: 32 lowercase hexadecimal characters, not all zero. */
internal fun newTraceId(): String = randomHex(16)

/** A `traceparent` value for a trace ID, with a new parent ID and the flag "sampled". */
internal fun traceparent(traceId: String): String = "00-$traceId-${randomHex(8)}-01"
