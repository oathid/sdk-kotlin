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

> **Status:** developer preview. The SDK is in development, and it has no release at
> this time. The first release is 0.1.0.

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

## Verify a release

Each GitHub release has `checksums.txt` with the SHA-256 of each file, and the cosign
signature `checksums.txt.sig`. `deploy/cosign.pub` is the public key. Download the files
of the release into one folder, then examine them with
[cosign](https://github.com/sigstore/cosign):

```bash
cosign verify-blob --key deploy/cosign.pub --insecure-ignore-tlog=true \
  --signature checksums.txt.sig checksums.txt
sha256sum --check --ignore-missing checksums.txt
```

The signatures are not in the public transparency log. Thus the command works also at a
site without access to the internet.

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
