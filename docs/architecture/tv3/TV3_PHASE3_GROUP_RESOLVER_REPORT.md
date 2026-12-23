# GROUP authority and socket candidate

Tested revision `9d97a8257c8cf8cf71de992546a21de58e160454`.

READY_FOR_OWNER_REVIEW for the transport component. BLOCKED_OWNER_DECISION for activation.
`GroupSocketBinding` is package-private and has no app registration. The caller must supply the same authenticated OkHttp session, account scope, origin and live socket. It checks account, group, period, eligibility, revision and cutoff before and after subscription. Null cutoff fails closed until legacy visibility is settled. Each SEND refreshes authority before serializing v2. A successful socket enqueue is not an ACK.

Run `./gradlew :app:testDebugUnitTest --tests '*GroupSocketBindingTest'`. MockWebServer receives the serialized frame over loopback WS. This proves neither authenticated WSS nor Android lifecycle wiring. TV2 must authorize the resolver installation in GroupHostAdapter, shared socket access, subscription lifecycle and null cutoff behavior. TV1 must review session continuity across screen transitions.
