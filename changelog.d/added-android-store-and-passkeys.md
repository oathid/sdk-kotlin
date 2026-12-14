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
