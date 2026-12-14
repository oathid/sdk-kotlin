package dev.oathid.sample

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.text.InputType as AndroidInputType
import android.util.Base64
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.oathid.Flow
import dev.oathid.FlowType
import dev.oathid.InputType
import dev.oathid.MessageType
import dev.oathid.Node
import dev.oathid.OathIDException
import dev.oathid.android.browser.BrowserLauncher
import kotlinx.coroutines.launch

/**
 * The screen of the sample. The SDK has no UI: the app shows the nodes of each step
 * with its own views. The view of each node has the node name as its tag, thus the
 * instrumented tests find them.
 */
class MainActivity : ComponentActivity() {
    private val oathid by lazy { (application as SampleApp).oathid }
    private lateinit var browser: BrowserLauncher
    private lateinit var content: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        browser = BrowserLauncher(this, oathid)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        setContentView(ScrollView(this).apply { addView(content) })
        status = TextView(this).apply { tag = "status" }
        showHome()
        // A flow that was active when the system stopped the app continues.
        run { oathid.flows.resume()?.let { render(it) } }
    }

    private fun showHome() {
        content.removeAllViews()
        content.addView(status)
        run { status.text = if (oathid.session.isSignedIn()) "signed_in ${oathid.session.current().acr}" else "signed_out" }
        action("start_sign_in", "Sign in") { render(oathid.flows.start(FlowType.SIGN_IN)) }
        action("start_registration", "Register") { render(oathid.flows.start(FlowType.REGISTRATION)) }
        action("start_browser", "Sign in with the browser") {
            browser.signIn()
            showHome()
        }
        action("start_settings", "Account settings") { render(oathid.flows.start(FlowType.SETTINGS)) }
        action("start_step_up", "Confirm with a second method (aal2)") {
            render(oathid.flows.start(FlowType.STEP_UP, dev.oathid.StartOptions(acrValues = listOf("urn:oathid:aal2"))))
        }
        action("sign_out", "Sign out") {
            oathid.session.signOut()
            showHome()
        }
    }

    /* Shows the nodes of the current step, or the home screen after the end of the flow. */
    private fun render(flow: Flow) {
        if (flow.isFinished) {
            showHome()
            return
        }
        content.removeAllViews()
        content.addView(status)
        status.text = "step ${flow.step?.name}"
        val inputs = mutableMapOf<String, View>()
        for (message in flow.step?.messages.orEmpty()) content.addView(messageView(message.key, message.type))
        for (node in flow.step?.nodes.orEmpty()) {
            when (node) {
                is Node.Input -> {
                    val view = if (node.inputType == InputType.CHECKBOX) {
                        CheckBox(this).apply { text = node.label?.text }
                    } else {
                        EditText(this).apply {
                            hint = node.label?.text
                            setText(node.value.orEmpty())
                            inputType = when (node.inputType) {
                                InputType.EMAIL -> AndroidInputType.TYPE_CLASS_TEXT or AndroidInputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                                InputType.CODE -> AndroidInputType.TYPE_CLASS_NUMBER
                                InputType.PASSWORD -> AndroidInputType.TYPE_CLASS_TEXT or AndroidInputType.TYPE_TEXT_VARIATION_PASSWORD
                                else -> AndroidInputType.TYPE_CLASS_TEXT
                            }
                            visibility = if (node.inputType == InputType.HIDDEN) View.GONE else View.VISIBLE
                        }
                    }
                    view.tag = node.name
                    inputs[node.name] = view
                    content.addView(view)
                }
                is Node.Button -> action("${node.name}=${node.value}", node.label?.text ?: node.value) {
                    render(oathid.flows.submit(flow, values(inputs) + (node.name to node.value)))
                }
                is Node.Passkey -> action(node.name, node.label?.text ?: node.name) {
                    render(oathid.flows.submitPasskey(flow, node))
                }
                is Node.Text -> {
                    content.addView(TextView(this).apply { tag = node.name; text = node.text?.text })
                    node.values.forEach { value -> content.addView(TextView(this).apply { text = value; setTextIsSelectable(true) }) }
                }
                is Node.Image -> {
                    // OathID sends a data URL. Another form shows the text alternative only.
                    val bitmap = runCatching {
                        val bytes = Base64.decode(node.src.substringAfter("base64,"), Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }.getOrNull()
                    if (bitmap != null) {
                        content.addView(ImageView(this).apply {
                            tag = node.name
                            contentDescription = node.label?.text
                            setImageBitmap(bitmap)
                        })
                    } else {
                        content.addView(TextView(this).apply { tag = node.name; text = node.label?.text })
                    }
                    node.value?.let { value -> content.addView(TextView(this).apply { tag = "${node.name}.value"; text = value }) }
                }
                is Node.Unknown -> Unit // A node type that the app does not know: ignore it.
            }
            node.messages.forEach { content.addView(messageView(it.key, it.type)) }
        }
    }

    private fun values(inputs: Map<String, View>): Map<String, Any?> = inputs.mapValues { (_, view) ->
        when (view) {
            is CheckBox -> view.isChecked
            is EditText -> view.text.toString()
            else -> null
        }
    }

    /* The sample shows the message key. A real app shows its own text for the key. */
    private fun messageView(key: String, type: MessageType): TextView = TextView(this).apply {
        tag = "message:$key"
        text = key
        if (type == MessageType.ERROR) setTextColor(Color.RED)
    }

    private fun action(tag: String, label: String, block: suspend () -> Unit) {
        content.addView(Button(this).apply {
            this.tag = tag
            text = label
            setOnClickListener { run(block) }
        })
    }

    private fun run(block: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                block()
            } catch (e: OathIDException) {
                status.text = "error ${e.code}"
            }
        }
    }
}
