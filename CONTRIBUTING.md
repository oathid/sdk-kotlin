# Contributing to the OathID SDK for Kotlin and Android

Thank you for your contribution. This page gives the rules for code, commits,
documentation and pull requests.

All persons in the project obey the [code of conduct](CODE_OF_CONDUCT.md). To report a
security problem, do not open an issue. Read [SECURITY.md](SECURITY.md).

## Before you start

- For a small correction, open a pull request.
- For a new feature or a large change, open an issue first. A maintainer tells you if
  the change agrees with the roadmap and the design of the project.

## Design documents

The design documents of the project are never tracked in git. These documents include
the architecture, the API design, the roadmap and the decision records. The
maintainers keep them outside the repository. Do not add a design document to a
commit. The `.gitignore` file excludes the `.docs/` folder for this purpose.

## Repositories

This repository holds the SDK for Kotlin and Android only:

| Folder | Contents |
|---|---|
| `oathid-core/` | Kotlin for the JVM: the flow client, the session logic and the errors |
| `oathid-android/` | The platform parts for Android API 24 or a more recent version |
| `oathid-android-testing/` | Test helpers, for example the software passkey authenticator |
| `sample/` | The sample app of the end-to-end tests. Not published. |
| `openapi/` | A copy of the API contract of the server, with the server commit in `openapi/SOURCE` |

The server and the API contract (`api/openapi/`) are in the repository `oathid/oathid`.
A change of the API starts there. This repository then gets the new copy of the contract.
The workflow "Contract sync" compares `openapi/SOURCE` with the latest release tag of
`oathid/oathid` each day. If the tag is newer, the workflow opens a pull request with
the new copy. A manual run of the workflow does the same. If CI of that pull request
fails, add the changes of the SDK to the pull request.

Before release 1.0, the SDK supports only the current server release. The end-to-end
tests use the server release of the synced contract: the line `tag:` of
`openapi/SOURCE`. Thus a new server release changes the server of the end-to-end tests
only in the pull request of the contract sync.

## Development environment

1. Install JDK 17 and the Android SDK with the platform `android-36`. Set
   `ANDROID_HOME` to the folder of the Android SDK.
2. Install [lefthook](https://lefthook.dev/) (MIT), and then install the git hooks one
   time:

   ```bash
   lefthook install
   ```

3. Optional: install [gitleaks](https://github.com/gitleaks/gitleaks). The pre-commit
   hook then scans the staged changes for secrets.

| Task | Command |
|---|---|
| Build, unit tests and Android lint | `./gradlew build` |
| Unit tests of `oathid-core` only | `./gradlew :oathid-core:test` |
| License scan | `./gradlew licenseScan` |
| Changelog fragments | `scripts/release/changelog.sh check origin/main HEAD` |

## Git hooks

lefthook runs these hooks (`lefthook.yml`):

| Hook | Checks |
|---|---|
| `pre-commit` | No design documents, secret scan |
| `commit-msg` | Conventional Commits and the DCO sign-off |
| `pre-push` | The build with the unit tests and Android lint, the license scan and the changelog fragments |

CI runs the same checks again, because a person can skip a hook.

## Developer Certificate of Origin (DCO)

Each commit must have a DCO sign-off. With the sign-off, you certify that you have the
right to submit the change with the license of the project. The full text is at
[developercertificate.org](https://developercertificate.org/). The project does not use
a contributor license agreement (CLA). This agrees with the intellectual property rules
of the Cloud Native Computing Foundation (CNCF).

Dependabot signs off its commits as `dependabot[bot] <support@github.com>`, but its
commits have a different author address. The CI check accepts this one pair of
addresses, and only for commits that Dependabot is the author of.

To add the sign-off, use the `-s` flag:

```bash
git commit -s -m "feat(flow): add the verification flow"
```

The sign-off line must have your real name and the email address of the commit author:

```text
Signed-off-by: Ada Lovelace <ada@example.com>
```

If you forgot the sign-off, add it to your commits and push them again:

```bash
git rebase --signoff main
```

The CI workflow examines each commit of a pull request. A commit without a sign-off
stops the pull request.

## Commit messages

Commit messages obey [Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/):

```text
<type>(<optional scope>): <summary>

<optional body>

Signed-off-by: <name> <email>
```

| Type | Use |
|---|---|
| `feat` | A new feature |
| `fix` | The correction of a bug |
| `docs` | Documentation only |
| `test` | Tests only |
| `refactor` | A change of code that does not change the behavior |
| `perf` | A change that makes the code faster |
| `build` | The build or the dependencies |
| `ci` | The CI workflows |
| `chore` | Other maintenance |

A breaking change has `!` after the type, or a `BREAKING CHANGE:` footer.

## Code

- Kotlin only. The public API of each published module uses the explicit API mode of
  Kotlin: each public declaration has a visibility and a type.
- The compiler stops on each warning.
- No UI components. An app shows its own screens (record 0029, decision D-2).
- Errors have stable codes. The code of the SDK never uses English text to make a
  decision. The messages of the exceptions are codes, not sentences for persons.
- Logs contain no personal data, no codes and no tokens.
- Each acceptance criterion of an issue has a test.

## Documentation and prose

Write all prose in ASD-STE100 Simplified Technical English (STE). This includes the
documentation, the comments in code, the commit messages and the pull request
descriptions. STE makes the text clear for readers who do not have English as their
first language, and for translation tools.

The most important rules:

- Use short sentences: 20 words or less in an instruction, 25 words or less in a
  description.
- Use the active voice and the imperative: "Run the tests."
- Use one word for one meaning. Use the same term for the same item each time.
- Do not use contractions, phrasal verbs or Latin abbreviations.

## Dependencies

The project uses only dependencies with a license on the
[CNCF allowlist](https://github.com/cncf/foundation/blob/main/policies-guidance/allowed-third-party-license-policy.md).
The project rule is stricter: Apache-2.0, MIT, BSD or ISC. `./gradlew licenseScan`
scans the runtime classpaths of all modules against
[`.github/license-policy.json`](.github/license-policy.json). If a dependency has a
different license, a maintainer must approve an exception with a cause. Give the
license of each new dependency in the pull request.

## Dependency verification

Gradle examines each artifact of the build ([dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html)):

- `gradle/verification-metadata.xml` has the SHA-256 checksum of each artifact and
  metadata file, and the trusted PGP keys of the signed artifacts.
- `gradle/verification-keyring.keys` has these PGP keys. The build reads the keys only
  from this file, never from a key server.
- `test/quickstart/gradle/` has the same two files for the quickstart app.

An artifact with different bytes stops the build, also when a mirror served it. Thus a
change of a dependency or of a plugin must also change these files:

1. Change the version in `gradle/libs.versions.toml`.
2. Run `scripts/verification.sh update`. The script uses the network and an empty
   Gradle home for approximately 10 minutes. It reads the known keys from the keyring
   and downloads only new keys. It also adds the `aapt2` jar of the other operating
   system. If a key server does not supply a key in time, the script adds the key to the
   keyring and stops. Then run it again.
3. Examine the changes of the files: each new checksum and each new trusted key must
   belong to the new version.
4. Commit the files together with the change.

`scripts/verification.sh test` proves that a changed checksum stops the build. CI runs
it. The CI checks of a pull request of Dependabot do not pass until a maintainer runs the
update on its branch.

## Releases

Each push to `main` starts a release after CI passes. The next version comes from the
Conventional Commits since the last tag:

| Commits | Before 1.0 | From 1.0 |
|---|---|---|
| A breaking change (`!` or `BREAKING CHANGE:`) | Next minor version | Next major version |
| `feat` | Next minor version | Next minor version |
| `fix` or `perf` | Next patch version | Next patch version |
| Other types | No release | No release |

Do not commit version changes yourself: the tag is the version.

## Changelog

`CHANGELOG.md` obeys [Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/). Do
not edit `CHANGELOG.md` for a change. Add a fragment in `changelog.d/`. Write the entries
for the people who use the SDK, not as a copy of the commit messages.

- Each `feat`, `fix` or `perf` commit, and each breaking change, must have a fragment in
  `changelog.d/`, in the same push or pull request.
- The name of a fragment is `<section>-<slug>.md`, for example
  `changelog.d/added-flow-client.md`. The section is `added`, `changed`, `deprecated`,
  `removed`, `fixed` or `security`.
- The text of a fragment is one or more Markdown list items. Read
  [`changelog.d/README.md`](changelog.d/README.md).
- The `pre-push` hook and CI run `scripts/release/changelog.sh check`. The check stops
  the push or the build if a fragment is missing or incorrect, or if a change edits a
  released section of `CHANGELOG.md`. It also stops them if the section
  `## [Unreleased]` of `CHANGELOG.md` has an entry. The check examines the result of the
  merge of the change into `main`.

The release workflow moves the fragments to the new version, deletes them, commits
`docs(changelog): release x.y.z`, and tags that commit. It pushes the commit and the tag
together. The GitHub release uses the section of the version as its text.

## Pull requests

1. Make a branch from `main`.
2. Add tests for the change.
3. Make sure that the CI workflow passes.
4. A maintainer reviews the pull request. Two maintainers approve a change to the
   governance files.

## License

The SDK uses the [Apache License 2.0](LICENSE). Each contribution uses the same license.
