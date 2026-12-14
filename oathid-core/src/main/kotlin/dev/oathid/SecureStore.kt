package dev.oathid

import java.util.concurrent.ConcurrentHashMap

/**
 * The secure store of the SDK: the tokens of the session and the state of the active
 * flow (the flow token and the PKCE verifier).
 *
 * `oathid-android` has a store with a key of the Android Keystore. A store must keep the
 * values on this device only. If a store cannot decrypt a value, for example after the
 * restore of a backup, [read] returns null: the SDK then reports a signed-out state.
 */
public interface SecureStore {
    /** The value of [key], or null. */
    public suspend fun read(key: String): String?

    /** Writes the value of [key]. The value is in the store when the function returns. */
    public suspend fun write(key: String, value: String)

    /** Removes the value of [key]. */
    public suspend fun delete(key: String)
}

/** A store in memory: the values go away with the process. For tests and for the JVM. */
public class InMemorySecureStore : SecureStore {
    private val values = ConcurrentHashMap<String, String>()

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        values[key] = value
    }

    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

/**
 * The log of the SDK. The SDK gives only event names and safe fields: the flow type, the
 * step name, the HTTP status, the error code and the trace ID. It never gives personal
 * data, codes or tokens (record 0020).
 */
public fun interface OathIDLogger {
    public fun log(event: String, fields: Map<String, String>)

    public companion object {
        /** A logger that writes nothing. The default. */
        @JvmField public val NONE: OathIDLogger = OathIDLogger { _, _ -> }
    }
}
