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
