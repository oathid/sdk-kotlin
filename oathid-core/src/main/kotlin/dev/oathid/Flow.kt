package dev.oathid

import dev.oathid.internal.bool
import dev.oathid.internal.int
import dev.oathid.internal.obj
import dev.oathid.internal.objects
import dev.oathid.internal.string
import dev.oathid.internal.strings
import kotlinx.serialization.json.JsonObject

/**
 * A flow of the Flow API (API design, section 3).
 *
 * The SDK ignores the members that it does not know. [json] has all members of the
 * response, without the flow token: a bridge (Flutter, React Native) sends this text to
 * its own decoder.
 */
public class Flow internal constructor(
    /** The flow ID, with the prefix `flw_`. */
    public val id: String,
    public val type: FlowType,
    public val mode: FlowMode,
    public val state: FlowState,
    public val clientId: String?,
    /** The locale of the flow (BCP 47), for example `fr-CA`. Show the texts in this locale. */
    public val locale: String?,
    /** RFC 3339 time. */
    public val issuedAt: String?,
    /** RFC 3339 time. After this time, the server returns `410 flow_expired`. */
    public val expiresAt: String?,
    /** The current step, or null if the flow ended. */
    public val step: Step?,
    /** The result of a flow that ended, or null. */
    public val result: FlowResult?,
    /** The JSON object of the response, without the member `flow_token`. */
    public val json: JsonObject,
) {
    /** True if the flow has a result or a state other than `active`. */
    public val isFinished: Boolean get() = result != null || state != FlowState.ACTIVE

    /** The node with this name in the current step, or null. */
    public fun node(name: String): Node? = step?.nodes?.firstOrNull { it.name == name }

    /** The messages of the step and of all nodes. */
    public fun messages(): List<Message> = step?.let { s -> s.messages + s.nodes.flatMap { it.messages } }.orEmpty()

    /** True if the step or a node has a message of the type `error`. */
    public fun hasErrors(): Boolean = messages().any { it.type == MessageType.ERROR }

    /** The JSON text of the flow, without the flow token. */
    public fun toJson(): String = json.toString()

    override fun toString(): String = "Flow(id=$id, type=$type, state=$state, step=${step?.name}, result=${result?.type})"

    internal companion object {
        /* Parses a flow object. Returns null if the object has no `id`. */
        fun parse(o: JsonObject): Flow? {
            val id = o.string("id") ?: return null
            return Flow(
                id = id,
                type = FlowType.of(o.string("type").orEmpty()),
                mode = FlowMode.of(o.string("mode").orEmpty()),
                state = FlowState.of(o.string("state").orEmpty()),
                clientId = o.string("client_id"),
                locale = o.string("locale"),
                issuedAt = o.string("issued_at"),
                expiresAt = o.string("expires_at"),
                step = o.obj("step")?.let { Step.parse(it) },
                result = o.obj("result")?.let { FlowResult.parse(it) },
                json = JsonObject(o - "flow_token"),
            )
        }
    }
}

/** The current step of a flow. The app shows its nodes, and sends their values with a submit. */
public class Step internal constructor(
    /** The name of the step, for example `identifier`. A submit sends it. */
    public val name: String,
    public val nodes: List<Node>,
    /** The messages of the step. */
    public val messages: List<Message>,
    public val json: JsonObject,
) {
    internal companion object {
        fun parse(o: JsonObject): Step = Step(
            name = o.string("name").orEmpty(),
            nodes = o.objects("nodes").map { Node.parse(it) },
            messages = o.objects("messages").map { Message.parse(it) },
            json = o,
        )
    }
}

/** A text for the person. [key] finds the translation of the app; [text] is the default text in English. */
public class Label internal constructor(
    public val key: String,
    public val text: String,
    /** The values of the `{name}` placeholders of the text, or null. */
    public val context: JsonObject?,
) {
    override fun toString(): String = key

    internal companion object {
        fun parse(o: JsonObject): Label = Label(o.string("key").orEmpty(), o.string("text").orEmpty(), o.obj("context"))
    }
}

/** A message of a step or of a node. */
public class Message internal constructor(
    public val key: String,
    public val text: String,
    public val type: MessageType,
    public val context: JsonObject?,
) {
    override fun toString(): String = "$type:$key"

    internal companion object {
        fun parse(o: JsonObject): Message = Message(
            key = o.string("key").orEmpty(),
            text = o.string("text").orEmpty(),
            type = MessageType.of(o.string("type").orEmpty()),
            context = o.obj("context"),
        )
    }
}

/**
 * A node of a step. The app shows each node type that it knows, and ignores [Unknown]
 * nodes. A new node type occurs only when the tenant enables the feature that uses it.
 */
public sealed class Node(
    /** The node type as the server sends it, for example `input`. */
    public val type: String,
    /** The name of the node. A submit uses it as the key of the value. */
    public val name: String,
    /** The group of the node, for example `totp`, or null for the default group. */
    public val group: String?,
    public val label: Label?,
    public val messages: List<Message>,
    public val json: JsonObject,
) {
    /** A field. */
    public class Input internal constructor(
        name: String,
        group: String?,
        label: Label?,
        messages: List<Message>,
        json: JsonObject,
        public val inputType: InputType,
        public val required: Boolean,
        /** A value to show in the field, for example the identifier. */
        public val value: String?,
        /** Hints for the field, for example `autocomplete`. */
        public val attributes: Map<String, String>,
    ) : Node("input", name, group, label, messages, json)

    /** A submit button. A submit sends [name] with [value]. */
    public class Button internal constructor(
        name: String,
        group: String?,
        label: Label?,
        messages: List<Message>,
        json: JsonObject,
        public val value: String,
    ) : Node("button", name, group, label, messages, json)

    /** A WebAuthn ceremony. [options] has the JSON form of WebAuthn Level 3. */
    public class Passkey internal constructor(
        name: String,
        group: String?,
        label: Label?,
        messages: List<Message>,
        json: JsonObject,
        public val ceremony: PasskeyCeremony,
        public val mediation: Mediation,
        /** `PublicKeyCredentialRequestOptionsJSON` or `PublicKeyCredentialCreationOptionsJSON`. */
        public val options: JsonObject,
    ) : Node("passkey", name, group, label, messages, json)

    /** A text for the person. */
    public class Text internal constructor(
        name: String,
        group: String?,
        label: Label?,
        messages: List<Message>,
        json: JsonObject,
        public val text: Message?,
        /** Values that the person must keep, for example the recovery codes. The server shows them one time. */
        public val values: List<String>,
    ) : Node("text", name, group, label, messages, json)

    /** An image, for example the QR code of a TOTP key. [label] is the text alternative. */
    public class Image internal constructor(
        name: String,
        group: String?,
        label: Label?,
        messages: List<Message>,
        json: JsonObject,
        /** A `data:` URL. */
        public val src: String,
        public val width: Int?,
        public val height: Int?,
        /** The content of the image as text, for example the TOTP key in base32. */
        public val value: String?,
        public val valueLabel: Label?,
    ) : Node("image", name, group, label, messages, json)

    /** A node type that this SDK does not know. Ignore it. */
    public class Unknown internal constructor(
        type: String,
        name: String,
        group: String?,
        label: Label?,
        messages: List<Message>,
        json: JsonObject,
    ) : Node(type, name, group, label, messages, json)

    override fun toString(): String = "$type:$name"

    internal companion object {
        fun parse(o: JsonObject): Node {
            val type = o.string("type").orEmpty()
            val name = o.string("name").orEmpty()
            val group = o.string("group")
            val label = o.obj("label")?.let { Label.parse(it) }
            val messages = o.objects("messages").map { Message.parse(it) }
            return when (type) {
                "input" -> Input(
                    name, group, label, messages, o,
                    inputType = InputType.of(o.string("input_type").orEmpty()),
                    required = o.bool("required") ?: false,
                    value = o.string("value"),
                    attributes = o.obj("attributes")?.keys?.mapNotNull { k -> o.obj("attributes")?.string(k)?.let { k to it } }
                        ?.toMap().orEmpty(),
                )
                "button" -> Button(name, group, label, messages, o, value = o.string("value").orEmpty())
                "passkey" -> Passkey(
                    name, group, label, messages, o,
                    ceremony = PasskeyCeremony.of(o.string("ceremony").orEmpty()),
                    mediation = Mediation.of(o.string("mediation").orEmpty()),
                    options = o.obj("options") ?: JsonObject(emptyMap()),
                )
                "text" -> Text(
                    name, group, label, messages, o,
                    text = o.obj("text")?.let { Message.parse(it) },
                    values = o.strings("values"),
                )
                "image" -> Image(
                    name, group, label, messages, o,
                    src = o.string("src").orEmpty(),
                    width = o.int("width"),
                    height = o.int("height"),
                    value = o.string("value"),
                    valueLabel = o.obj("value_label")?.let { Label.parse(it) },
                )
                else -> Unknown(type, name, group, label, messages, o)
            }
        }
    }
}

/** The result of a flow that ended. */
public sealed class FlowResult(
    /** The result type as the server sends it, for example `authorization_code`. */
    public val type: String,
    public val json: JsonObject,
) {
    /** The flow ended. `redirectTo` is the `return_to` value or null. The `verification` and `settings` flows give it. */
    public class Redirect internal constructor(json: JsonObject, public val redirectTo: String?) :
        FlowResult("redirect", json)

    /** Browser mode only. A native flow does not give it. */
    public class Session internal constructor(json: JsonObject, public val sessionId: String?, public val redirectTo: String?) :
        FlowResult("session", json)

    /**
     * Native mode: the authorization code. The SDK gets the tokens with it and the PKCE
     * verifier of the flow.
     */
    public class AuthorizationCode internal constructor(json: JsonObject, public val code: String, public val state: String?) :
        FlowResult("authorization_code", json) {
        override fun toString(): String = "authorization_code"
    }

    /** The session ended, for example after the deletion of the account. */
    public class SignedOut internal constructor(json: JsonObject, public val redirectTo: String?) :
        FlowResult("signed_out", json)

    /** A result type that this SDK does not know. */
    public class Unknown internal constructor(type: String, json: JsonObject) : FlowResult(type, json)

    override fun toString(): String = type

    internal companion object {
        fun parse(o: JsonObject): FlowResult = when (val type = o.string("type").orEmpty()) {
            "redirect" -> Redirect(o, o.string("redirect_to"))
            "session" -> Session(o, o.string("session_id"), o.string("redirect_to"))
            "authorization_code" -> o.string("code")?.let { AuthorizationCode(o, it, o.string("state")) } ?: Unknown(type, o)
            "signed_out" -> SignedOut(o, o.string("redirect_to"))
            else -> Unknown(type, o)
        }
    }
}
