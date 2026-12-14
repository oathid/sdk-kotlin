# Changelog

This file gives all notable changes of the OathID SDK for Kotlin and Android: the
artifacts `dev.oathid:oathid-core`, `dev.oathid:oathid-android` and
`dev.oathid:oathid-android-testing`.

The format obeys [Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/). The
versions obey [Semantic Versioning 2.0.0](https://semver.org/spec/v2.0.0.html). Each
`feat`, `fix` or `perf` commit, and each breaking change, adds a fragment in
`changelog.d/`. The release workflow moves the fragments to the new version.

## [Unreleased]

## [0.1.0] - 2026-12-14

### Added

- CI runs end-to-end tests of `oathid-android` on an Android emulator against the
  current and the previous server release. The tests include a sign-in with an email
  code and a passkey registration and sign-in. Other tests restart the app during a
  flow, and restore a backup without the Keystore key.
- `oathid-android`: `KeystoreSecureStore` keeps the tokens and the active flow encrypted
  with an AES-256-GCM key of the Android Keystore. A value from a restored backup gives a
  signed-out state. `OathIDAndroid.create` makes the `OathID` instance of an app with this
  store, the preferred languages of the device and passkeys through Credential Manager.
- `oathid-core`: `FlowClient.submitPasskey` does the ceremony of a passkey node and
  submits the credential. `PasskeyAuthenticator` is the interface of the authenticators,
  and `PasskeyCredentials` makes the JSON forms of the credentials.
- `oathid-android`: `CredentialManagerAuthenticator` does the ceremonies with Credential
  Manager on Android 9 or a more recent version. Each failure or cancel gives a
  `PasskeyException` with a stable code.
- `oathid-android-testing`: `SoftwarePasskeyAuthenticator`, a software authenticator with
  ES256 keys for the tests of apps.
- `oathid-core`: `Jwt.claims` reads the claims of a token, for example the `acr` of the
  access token.
- `oathid-core`: `BrowserSignIn` signs in through the authorize endpoint in the system
  browser (RFC 8252), with PKCE S256, `state`, `nonce` and the preferred languages. It
  compares `state` and `iss` of the redirect. The tokens go to the same store and the
  same refresh as the tokens of a flow.
- `oathid-android`: `BrowserLauncher` opens the request in Auth Tab, or in a Custom Tab
  if the browser has no Auth Tab. `RedirectActivity` gets the redirect of a Custom Tab.
- `oathid-core`: `FlowClient.startStepUp` starts a `step_up` flow for the challenge of
  RFC 9470 or for `reauthentication_required`. `AccessTokenInterceptor` adds the access
  token to the requests of the APIs of the enterprise, and refreshes it one time after a
  401.
- `oathid-core`: the flow client of native mode for the flow types `sign_in`,
  `registration`, `verification`, `recovery`, `settings` and `step_up`. It sends PKCE
  S256, `state`, `nonce`, the W3C `traceparent` and the preferred languages of the person.
  The flow token and the PKCE verifier stay in the secure store. Thus a flow continues
  after a restart of the app (`FlowClient.resume`).
- `oathid-core`: the typed errors of the SDK, each with a stable code. The errors are
  `ProblemException`, `StepMismatchException`, `FlowExpiredException`,
  `ReauthenticationRequiredException`, `RateLimitedException`, `EmailCodeLockedException`,
  `SessionEndedException`, `StepUpRequiredException`, `NetworkException` and
  `PasskeyException`.
- `oathid-core`: the session. The SDK gets the tokens with the authorization code of a
  flow and validates the ID token. It refreshes one time at a time. It writes the new
  refresh token to the store before it gives the new access token to the app.
  `SessionManager` reads, lists and revokes the sessions, exports the data and signs out.
- The unit tests run all contract test vectors of the server release 0.10.0.

### Fixed

- The artifacts work in apps that compile with Kotlin 2.2 or a more recent version. An
  example is the built-in Kotlin of the Android Gradle plugin 9. The SDK has the
  metadata of Kotlin 2.3. Its libraries use the Kotlin 2.3 standard library or an
  earlier one.
- `oathid-core`: each read, submit and cancel of an active `settings` or `step_up` flow
  sends the access token of the session together with the flow token. The contract of
  server release 0.11.1 has this rule. A flow token alone never changes an account.
- `oathid-core`: after the deletion of the account (the result `signed_out`), the store
  has no tokens, and `SessionManager.isSignedIn` gives false.

[Unreleased]: https://github.com/oathid/sdk-kotlin/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/oathid/sdk-kotlin/releases/tag/v0.1.0
