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
