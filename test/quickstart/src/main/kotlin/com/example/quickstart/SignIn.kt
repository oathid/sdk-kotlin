package com.example.quickstart

import dev.oathid.Flow
import dev.oathid.FlowType
import dev.oathid.Node
import dev.oathid.OathID

// 1. Start a sign-in, or continue the flow that was active before a restart.
suspend fun startSignIn(oathid: OathID): Flow =
    oathid.flows.resume() ?: oathid.flows.start(FlowType.SIGN_IN)

// 2. The step "identifier": send the email address, or use a passkey.
suspend fun submitEmail(oathid: OathID, flow: Flow, email: String): Flow =
    oathid.flows.submit(flow, mapOf("identifier" to email, "method" to "email_code"))

// Show the passkey button only if the step has a passkey node.
suspend fun signInWithPasskey(oathid: OathID, flow: Flow): Flow? =
    (flow.node("passkey") as? Node.Passkey)?.let { oathid.flows.submitPasskey(flow, it) }

// 3. The step "code": send the code of the email. Show the messages of the nodes
//    if the code is not correct (flow.hasErrors()).
suspend fun submitCode(oathid: OathID, flow: Flow, code: String): Flow =
    oathid.flows.submit(flow, mapOf("code" to code, "action" to "submit"))

// 4. When the flow is finished, the session has the tokens.
suspend fun isSignedIn(oathid: OathID): Boolean = oathid.session.isSignedIn()
