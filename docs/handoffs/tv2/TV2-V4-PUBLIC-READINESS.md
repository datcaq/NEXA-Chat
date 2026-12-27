# Android V4 transport boundaries

Compared Android 2078e0ee112d14b6e32fca090a1862f56da593af against TV3 1f3bd8e4a0fcf47115b42818bbca781478c6fbea. The reference files live under docs/architecture/tv3 in the TV3 tree.

## Serving contract

Only capabilities, Inbox and DIRECT/GROUP read cursor are public in final-runtime/serving-openapi.json. Capability discovery runs before each complete load. Legacy discovery can omit progress flags. Unknown unread stays null. Inbox page, row and preview shapes are closed. Compare snapshot revisions only for equality.

On a continuation 409 with CURSOR_EXPIRED or MEMBERSHIP_CHANGED, abandon the accumulator and rediscover once. A second failure leaves the projection invalid. Never retry concealed 404 with another identity. Reject an authority or GROUP visibility change even after the first history was loaded. Observation and PUT completion require the original session. Neither constitutes public receipt disclosure.

## Isolated runtime

The separate final-runtime/openapi.json covers debug-only transports. Keep original upload operation IDs for cancellation, ordered attachment IDs for settlement and an optional body. Reply visibility, DIRECT reaction aggregates, GROUP self-only reactions, authenticated delivery evidence, committed read evidence, scoped voice playback and per-send location consent remain lab features. Lab replay uses nexa.premium.lab.v1. No public Premium subprotocol, typed LIVE mapping or unified timeline follows from a lab snapshot.

## PROPOSED boundaries only

* MessagingContract.Command is an internal union. Never serialize the session or the whole object. REQUEST targets recipientId with operationId. ACCEPT and REJECT target requestId with operationId and the request's expectedRevision. ARCHIVE and UNARCHIVE target conversationId with operationId, authorityId and the corresponding archived boolean. Snapshot generation, aggregate revision and request unread are fixture projections. Authorization, cooldown and atomic grant creation belong to the server. Auto-unarchive and badge inclusion remain undecided.
* WorkSyncAdapter serializes one proposed change per account snapshot. Retry reuses the same operation. A newer confirmed snapshot wins. An explicit conflict invalidates and resubscribes. Inbox revision and Work revision are independent.
* CallSignalingDispatcher.Signal represents decoded DIRECT input only. Bind sender and generation from a trusted channel. Deduplicate operation and event per call. Revision gaps are legal. Keep old callbacks fenced on reconnect. Authorized call recovery, device arbitration, server timeout, TURN and GROUP topology still need a negotiated backend. Media connectivity remains a local peer state.
* TV3_V4_P1_ACCOUNT_MANAGEMENT_CONTRACT marks all nine operations inactive. No route, proof, password, challenge or recovery-token handling is added. Existing authenticated session ownership stays authoritative.

MockWebServer, injected sources, fake peers and AVD fixtures establish client behavior only. They do not establish serving-node or cross-device acceptance.
