# Android executable acceptance — 752325c3

[Release](https://github.com/datcaq/NEXA-Chat/releases/tag/untagged-841c060bb787106cacb5) published 752325c308ec1d7035ebb24bb98038986f6f407a, tested dc10c087caf4d1d75d04e5bfa25bb3b3de2d9c7c.

* ZIP SHA-256 e2f7b629aefbbb74e0157ed4354ae504565289e58a72e7836dd7d0c174697f99
* JAR SHA-256 aee9d75b271f1df59157358b05a6fa5421f7e7f97c7067a5508fac2f840179bd

Verified ZIP, JAR, mounted services and disposable CA. Separate serving and -Lab -WireTrial stacks, each with a shared PostgreSQL database for its own two nodes. Serving launcher encountered subnet overlap. Only generated Compose subnet 10.239.218 was changed to 10.239.233, then startup and provisioning continued. No backend source changes. Android Medium_Phone AVD used two client sessions, one device and adb reverse with HTTPS/WSS 127.0.0.1 and a verified IP SAN. No shared credentials or private keys in source.

## TV3 blocker — ordinary DIRECT message.live

Use the serving profile and two disposable users after authenticated friendship Request and Accept. Run GroupLifecycleExecutableTest with tv2GroupCandidate=true, tv2AdbReverse=true, tv2Direct=true and tv2CrossNode=true. Use the same private one-use group-input file as the GROUP test. Set tv2CrossNode=false for the same-node control. No trial flag or Premium subprotocol on these connections.

1. POST /api/v1/conversations/direct from both participants. Require one conversation and fresh actor-specific authority. Connect each to /realtime. After connection.ready POST /realtime/subscriptions with conversationId and X-Realtime-Connection.
2. A sends message.send schemaVersion 1 with its own directAuthorityId, fresh clientMessageId and synthetic TEXT. Time from send to message.ack. Wait up to 8000 ms after ACK for B's message.live. Retry identical command and verify identical persisted ACK. GET /api/v1/conversations/{conversationId}/messages at B, matching messageId, clientMessageId and serverSequence once.
3. Reconnect B, verify new generation and stale generation rejection 404. Subscribe again and repeat with a fresh command.

| Sender → subscriber | Round | ACK | LIVE | HISTORY and replay |
|---|---|---|---|---|
| 36445 → 36445 | Initial | 59 ms | PASS 77 ms | one row, matched |
| 36445 → 36445 | Reconnect | 56 ms | PASS 74 ms | one row, matched |
| 36444 → 36445 | Initial | 56 ms | FAIL after 8000 ms | one row, matched |
| 36444 → 36445 | Reconnect | 40 ms | FAIL after 8000 ms | one row, matched |

Synthetic failing message IDs in round order are ba3a7ad8-6163-44df-9a91-48b902e3cbe9 and 6473da12-d977-48a6-b2d6-f427a87741d3. An earlier run also missed 38640e1c-be29-4626-b1aa-ed2faa093f07. The [TV3 serving probe](https://github.com/datcaq/NEXA-Chat/blob/752325c308ec1d7035ebb24bb98038986f6f407a/docs/architecture/tv3/final-runtime/runtime/public_settlement.py#L70) keeps DIRECT WSS delivery local and tests cross-JVM replay. [DirectWebSocketGateway.fanout](https://github.com/datcaq/NEXA-Chat/blob/752325c308ec1d7035ebb24bb98038986f6f407a/backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java#L430) iterates local connections. TV3 owns cross-node propagation. No polling or synthetic LIVE was added.

## Other outcomes

* GROUP G14 36445 → 36445 PASS. H06 leave 1002 ms, removal 963 ms. GROUP G14 36444 → 36445 PASS. H06 leave 670 ms, removal 1947 ms. Matched first post-rejoin LIVE with persisted ID and one HISTORY row. Unrelated subscription stayed active. Transfer, exact retry, conflict, old period denial and former owner leave passed.
* Isolated Android wire trial PASS with tv2WireTrial=true on the explicit debug build. DIRECT and GROUP 33444 → 33445 negotiated page and unsolicited LIVE, synthetic reply and replay, reaction mutation, retry, authorized read and removal, static synthetic location with consent, generated WAV playback, DIRECT delivery evidence and GROUP upload/cancel/settle/download. No sensor use. Trial records used lab writes. This does not establish public availability or fix the serving failure.
* Host Python probe.py --wire-trial against the Java backend completed 33 PASS checkpoints. live_push.py passed DIRECT and GROUP in both directions on 33444 and 33445.
* Integrated Android JVM 150 passed with trial flags. Default gates and repository regression 76 passed. Suites overlap. Android integrated instrumentation 26 passed, zero failures or skips. Executable scenarios above are separate. Debug APK and instrumented APK builds and release Java compilation passed. No final signed APK or production deployment.
