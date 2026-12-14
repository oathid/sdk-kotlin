package dev.oathid

/**
 * A string value of the API with a set of known values, for example a flow type.
 *
 * The server can send a value that this SDK does not know (API design, section 2). The
 * SDK keeps such a value with its text: [isKnown] is false. Compare values with `==` or
 * with a `when` expression on the known constants.
 */
public abstract class WireValue internal constructor(
    /** The value as the server sends it, for example `sign_in`. */
    public val value: String,
    /** True if this SDK knows the value. */
    public val isKnown: Boolean,
) {
    override fun equals(other: Any?): Boolean =
        other != null && other::class == this::class && (other as WireValue).value == value

    override fun hashCode(): Int = 31 * this::class.hashCode() + value.hashCode()

    override fun toString(): String = value
}

/** The type of a flow (API design, section 3). */
public class FlowType private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val SIGN_IN: FlowType = FlowType("sign_in", true)
        @JvmField public val REGISTRATION: FlowType = FlowType("registration", true)
        @JvmField public val VERIFICATION: FlowType = FlowType("verification", true)
        @JvmField public val RECOVERY: FlowType = FlowType("recovery", true)
        @JvmField public val SETTINGS: FlowType = FlowType("settings", true)
        @JvmField public val STEP_UP: FlowType = FlowType("step_up", true)

        /** Browser mode only. A native app never starts it. */
        @JvmField public val LOGOUT: FlowType = FlowType("logout", true)

        private val known = listOf(SIGN_IN, REGISTRATION, VERIFICATION, RECOVERY, SETTINGS, STEP_UP, LOGOUT)
            .associateBy { it.value }

        /** The known value with this text, or a new unknown value. */
        @JvmStatic public fun of(value: String): FlowType = known[value] ?: FlowType(value, false)

        /** The known values. */
        @JvmStatic public fun values(): List<FlowType> = known.values.toList()
    }
}

/** The mode of a flow. This SDK starts native flows only. */
public class FlowMode private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val BROWSER: FlowMode = FlowMode("browser", true)
        @JvmField public val NATIVE: FlowMode = FlowMode("native", true)
        private val known = listOf(BROWSER, NATIVE).associateBy { it.value }

        @JvmStatic public fun of(value: String): FlowMode = known[value] ?: FlowMode(value, false)

        @JvmStatic public fun values(): List<FlowMode> = known.values.toList()
    }
}

/** The state of a flow. */
public class FlowState private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val ACTIVE: FlowState = FlowState("active", true)
        @JvmField public val COMPLETED: FlowState = FlowState("completed", true)
        @JvmField public val FAILED: FlowState = FlowState("failed", true)
        @JvmField public val EXPIRED: FlowState = FlowState("expired", true)
        private val known = listOf(ACTIVE, COMPLETED, FAILED, EXPIRED).associateBy { it.value }

        @JvmStatic public fun of(value: String): FlowState = known[value] ?: FlowState(value, false)

        @JvmStatic public fun values(): List<FlowState> = known.values.toList()
    }
}

/** The type of an input node. */
public class InputType private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val TEXT: InputType = InputType("text", true)
        @JvmField public val EMAIL: InputType = InputType("email", true)
        @JvmField public val TEL: InputType = InputType("tel", true)
        @JvmField public val PASSWORD: InputType = InputType("password", true)
        @JvmField public val CODE: InputType = InputType("code", true)
        @JvmField public val CHECKBOX: InputType = InputType("checkbox", true)
        @JvmField public val HIDDEN: InputType = InputType("hidden", true)
        private val known = listOf(TEXT, EMAIL, TEL, PASSWORD, CODE, CHECKBOX, HIDDEN).associateBy { it.value }

        @JvmStatic public fun of(value: String): InputType = known[value] ?: InputType(value, false)

        @JvmStatic public fun values(): List<InputType> = known.values.toList()
    }
}

/** The ceremony of a passkey node: `get` signs in, `create` makes a new passkey. */
public class PasskeyCeremony private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val GET: PasskeyCeremony = PasskeyCeremony("get", true)
        @JvmField public val CREATE: PasskeyCeremony = PasskeyCeremony("create", true)
        private val known = listOf(GET, CREATE).associateBy { it.value }

        @JvmStatic public fun of(value: String): PasskeyCeremony = known[value] ?: PasskeyCeremony(value, false)

        @JvmStatic public fun values(): List<PasskeyCeremony> = known.values.toList()
    }
}

/**
 * The mediation of a passkey node. On Android, the app starts each ceremony after an
 * action of the person, also for `conditional`.
 */
public class Mediation private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val CONDITIONAL: Mediation = Mediation("conditional", true)
        @JvmField public val OPTIONAL: Mediation = Mediation("optional", true)
        @JvmField public val REQUIRED: Mediation = Mediation("required", true)
        private val known = listOf(CONDITIONAL, OPTIONAL, REQUIRED).associateBy { it.value }

        @JvmStatic public fun of(value: String): Mediation = known[value] ?: Mediation(value, false)

        @JvmStatic public fun values(): List<Mediation> = known.values.toList()
    }
}

/** The type of a message. */
public class MessageType private constructor(value: String, known: Boolean) : WireValue(value, known) {
    public companion object {
        @JvmField public val INFO: MessageType = MessageType("info", true)
        @JvmField public val ERROR: MessageType = MessageType("error", true)
        @JvmField public val SUCCESS: MessageType = MessageType("success", true)
        private val known = listOf(INFO, ERROR, SUCCESS).associateBy { it.value }

        @JvmStatic public fun of(value: String): MessageType = known[value] ?: MessageType(value, false)

        @JvmStatic public fun values(): List<MessageType> = known.values.toList()
    }
}
