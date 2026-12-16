- The SDK has no `EmailCodeLockedException`. The server does not send the problem
  `email_code_locked`. The risk engine blocks the email codes of one source, and the SDK
  then gives `RateLimitedException` with the code `rate_limited`.
