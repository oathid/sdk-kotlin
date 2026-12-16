# OathID SDK for Kotlin and Android

The flow SDK of [OathID](https://github.com/oathid/oathid) for Kotlin and Android API 24
or a more recent version. An app uses it to sign in persons with its own screens:

- The Flow API of OathID in native mode, for each flow type: `sign_in`, `registration`,
  `verification`, `recovery`, `settings` and `step_up`
- The session: the token request with PKCE, the token store with the Android Keystore,
  the refresh and the sign-out
- Passkeys through Credential Manager
- The browser sign-in through the authorize endpoint (RFC 8252), with Auth Tab or a
  Custom Tab
- The step-up for the challenge of RFC 9470
- Typed errors with stable codes

The SDK contains no UI. The app shows its own screens for the nodes of each step.

> **Status:** developer preview. A 0.x release can change the API in a minor version.
> Read CHANGELOG.md before you update.

## Artifacts

| Artifact | Contents |
|---|---|
| `dev.oathid:oathid-core` | Kotlin for the JVM: the flow client, the session logic and the errors |
| `dev.oathid:oathid-android` | The platform parts for Android. It includes `oathid-core`. |
| `dev.oathid:oathid-android-testing` | Test helpers, for example a software passkey authenticator. Use it only in tests. |

## Requirements

- Android API 24 or a more recent version. Passkeys need Android 9 (API 28) or a more
  recent version.
- An OathID server, and a client of the tenant with the first-party flag for the flows
  in native mode.

## Quickstart

1. Add the dependency. The artifacts are in Maven Central (`mavenCentral()`), in GitHub
   Packages (`https://maven.pkg.github.com/oathid/sdk-kotlin`) and in the GitHub
   releases.

   ```kotlin
   dependencies {
       implementation("dev.oathid:oathid-android:0.1.0")
   }
   ```

2. Make one `OathID` instance for the process, with the issuer URL of the tenant and the
   client ID:

<!-- quickstart: src/main/kotlin/com/example/quickstart/App.kt -->

```kotlin
package com.example.quickstart

import android.app.Application
import dev.oathid.OathID
import dev.oathid.OathIDConfig
import dev.oathid.android.OathIDAndroid

class App : Application() {
    lateinit var oathid: OathID

    override fun onCreate() {
        super.onCreate()
        oathid = OathIDAndroid.create(
            this,
            OathIDConfig(issuer = "https://login.example.com", clientId = "cli_example"),
        )
    }
}
```

3. Run a flow with your own screens. Each step has nodes: show them, and send their
   values:

<!-- quickstart: src/main/kotlin/com/example/quickstart/SignIn.kt -->

```kotlin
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
```

4. Call the APIs of your company with the access token:

<!-- quickstart: src/main/kotlin/com/example/quickstart/Api.kt -->

```kotlin
package com.example.quickstart

import dev.oathid.AccessTokenInterceptor
import dev.oathid.OathID
import okhttp3.OkHttpClient
import okhttp3.Request

// Call an API of your company with the access token. The SDK refreshes the token.
fun apiClient(oathid: OathID): OkHttpClient =
    OkHttpClient.Builder().addInterceptor(AccessTokenInterceptor(oathid.session)).build()

fun ordersRequest(): Request = Request.Builder().url("https://api.example.com/orders").build()
```

CI builds this code against the artifacts of the commit (`test/quickstart/`). The sample
app in `sample/` shows a screen for each node type.

## Passkeys

`OathIDAndroid.create` uses Credential Manager. For passkeys on Android 9 to 13, add
`androidx.credentials:credentials-play-services-auth` to the app: the SDK does not add
it, because Google Play services is not open source. The domain of the tenant must have
the file `/.well-known/assetlinks.json` for the app. Server release 0.11.0 or a more
recent version makes it from the field `android_apps` of the client.

## Browser sign-in

Use the browser sign-in for a client without the first-party flag, and for social
sign-in. Give the redirect URI in `OathIDConfig(redirectUri = ...)`. Make a
`BrowserLauncher` in `onCreate` of the activity, and call `signIn()`.

For a browser without Auth Tab, the SDK opens a Custom Tab. Then declare the intent
filter of the redirect URI in the manifest of the app:

```xml
<activity
    android:name="dev.oathid.android.browser.RedirectActivity"
    android:exported="true"
    tools:node="merge"
    tools:replace="android:exported">
    <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="com.example.app" />
    </intent-filter>
</activity>
```

## Errors

Each error is an `OathIDException` with a stable `code`, and a `traceId` for support.
The SDK gives no text for persons: select your own text from the code.

| Exception | Cause | Action of the app |
|---|---|---|
| `StepMismatchException` | The step is not the current step | `flows.resume()` |
| `FlowExpiredException` | The flow expired | Start a new flow |
| `RateLimitedException` | A rate limit or the risk engine | Wait `retryAfter` seconds |
| `ReauthenticationRequiredException` | A recent sign-in is necessary | `flows.startStepUp(e)` |
| `StepUpRequiredException` | An API sent the challenge of RFC 9470 | `flows.startStepUp(e)` |
| `SessionEndedException` | The session ended | Sign in again |
| `PasskeyException` | The passkey ceremony did not complete | Offer a different method |
| `NetworkException` | No response | Try again after a wait |
| `ProblemException` | Each other problem of the server | Read `code` |

## Verify a release

Each GitHub release has `checksums.txt` with the SHA-256 of each file, and the cosign
signature `checksums.txt.sig`. Cosign also writes the signature to Rekor, the public
transparency log of Sigstore. `checksums.txt.bundle` has the signature and the proof of
its log entry. The public key is `deploy/cosign.pub` of this repository. Use the key of
the repository, not the copy in the release. Download the files of the release into one
folder. Then go to that folder, and examine the files with
[cosign](https://github.com/sigstore/cosign):

```bash
curl -fsSLO https://raw.githubusercontent.com/oathid/sdk-kotlin/main/deploy/cosign.pub
cosign verify-blob --key cosign.pub --bundle checksums.txt.bundle checksums.txt
sha256sum --check --ignore-missing checksums.txt
```

The `verify-blob` command examines the signature with the key, and the log entry with
the public key of Rekor. Cosign gets the public key of Rekor from the Sigstore TUF
repository. To read the log entry, get its index with
`jq .rekorBundle.Payload.logIndex checksums.txt.bundle`. Then open
`https://search.sigstore.dev/?logIndex=<index>`.

At a site without access to the internet, or for a release without
`checksums.txt.bundle`, examine the signature with the key only:

```bash
cosign verify-blob --key cosign.pub --insecure-ignore-tlog=true \
  --signature checksums.txt.sig checksums.txt
```

Each file of a release also has a PGP signature (`.asc`), as Maven Central requires. The
public key is `deploy/release-signing-key.asc`, "OathID Release", with the fingerprint
`4ECD 6009 1DBC 2602 F119 7D64 29A0 858C C817 D44C`.

## Development

Read [CONTRIBUTING.md](CONTRIBUTING.md). Build and test the SDK with JDK 17 and the
Android SDK:

```bash
./gradlew build
```

## Security

To report a vulnerability, read [SECURITY.md](SECURITY.md).

## License

[Apache License 2.0](LICENSE)
