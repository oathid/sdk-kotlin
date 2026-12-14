- `oathid-core`: each read, submit and cancel of an active `settings` or `step_up` flow
  sends the access token of the session together with the flow token. The contract of
  server release 0.11.1 has this rule. A flow token alone never changes an account.
- `oathid-core`: after the deletion of the account (the result `signed_out`), the store
  has no tokens, and `SessionManager.isSignedIn` gives false.
