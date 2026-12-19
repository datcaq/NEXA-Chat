# TV2 to TV1 — password change and global unread

Android parent `91b59f45b799b46e052c2ba105b3a5b5c9b45e09`. TV3 publication `64a64889579d15249f35f298a7d94bc8112fd1cb`. The APK host gates both features to debug. Missing flags mean unavailable. Leave production disabled.

## Password change

Use the current authenticated foreground owner. Fetch `GET /api/v1/capabilities` with its scoped client and decode with `PremiumInboxWire.capabilities`, or use the current Inbox controller's `discovery()` while valid. Do not reuse capability results across sessions. Only enable the action when `caps.passwordChange` is true.

On the main thread request `auth.passwordChange(tlsTemplate, accountId, sessionEpoch)`. Pass the same trusted credential-free OkHttp template used for scoped requests, without any logging or tracing interceptor. The adapter applies the foreground bearer and configured origin. An empty Optional means unavailable. One adapter is shared by the current verified session.

Call `submit(caps, currentChars, replacementChars, callback)` only on explicit user action. Both arrays are consumed and cleared even for a rejected submission. Clear the input widgets as well. Never save the inputs in UI state, clipboard, analytics, disk, logs or navigation arguments. Do not trim or normalize. Local validation rejects blank, malformed UTF-8, over 72 bytes and unchanged values.

* A true return starts the exchange. Disable submit while pending. A false return starts no request. Invalid input can report INVALID synchronously.
* The adapter handles both POSTs and never returns the proof. Never automatically retry UNKNOWN or UNAVAILABLE. UNKNOWN means the change might already have committed. Ask the user to sign in again to establish the outcome.
* REJECTED indicates invalid credentials or rejected proof. INVALID means check the inputs. RATE_LIMITED is the shared five-attempt window across both operations in five minutes.
* CHANGED and SIGN_IN_REQUIRED retire the foreground owner before the callback. Let the auth observer render fresh sign-in. Do not invoke logout again. A replaced or retired owner suppresses stale completions.
* Use a lifecycle-safe callback. Do not keep a destroyed Activity or a password field in it. Discard the handle when the session ends.

## Account badge

After `DirectConversationListView.connect(...)`, bind `observeGlobalUnread(listener)` on the main thread. Read `globalUnread()` for the latest nullable Long. Null means unknown or unavailable. Zero is a confirmed zero. Use long arithmetic and apply display caps only at render time. Replace the listener with a no-op on view disposal if the list outlives the badge.

The list binds the server capability when discovery completes. It refreshes on Inbox recovery, archive mutation, accepted DIRECT/GROUP incoming messages, read commits and recovered subscriptions. If TV1 owns an additional event entry point, call `refreshGlobalUnread()` on that same owner. Do not open a new socket. For a host without a conversation list, construct `GlobalUnread` with the session-scoped client, HTTPS origin, verified Scope, current-scope supplier and main executor. Call `bind(caps)`, `refresh()` for relevant events, `invalidate()` on loss of admission and `close()` on teardown.

Only the server knows the total across pages. Work alone does not exclude a row. Archive does. Never use a page, a filtered subtotal, an ACK, or an Inbox revision to synthesize the badge.

## Message Requests

The current TV3 readiness document is a proposal. REJECTED is proposed for a recipient refusal. Expiry, retry, reverse requests and consent effects still require confirmation. Pending grants nothing. No request network route is enabled. [Questions to TV1 and TV3](https://github.com/datcaq/NEXA-Chat/pull/41#issuecomment-7864358647).
