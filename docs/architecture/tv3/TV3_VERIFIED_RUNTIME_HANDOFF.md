# TV3 runtime handoff for TV1 and TV2

Compatibility remains **conditional**. PR #41 is Draft and its latest inspected head is `b794aa08dfe36c992af70963897b2f3e02cbea21`. The TV2 branch pin `725476db9b3f225ebdc6347a1843d2fb52553d4f` and TV1 pin `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f` still match the remote. TV2's mapper rejects nonempty attachment lists. PR #41 supplied no recorded approval for the outstanding wire decisions.

## Decisions required

| Owner | Request |
| --- | --- |
| TV2 | Confirm whether attachment-only SEND uses `MEDIA` with an empty body, whether text can accompany it, the attachment count and duplicate-ID rules, or specify the replacement type and payload. |
| TV2 | Confirm the UTF-8 encoding, JSON escaping, treatment of Unicode and ordered ID/digest tuples in the proposed fingerprint. Confirm how a reordered same-key retry is represented after current admission. |
| TV2 | Specify the exact ACK, HISTORY and LIVE envelopes, nullable fields and shared attachment metadata. Confirm where persisted state lives and how Android settles a pending send. |
| TV2 | Approve or revise GROUP REST SEND status/body for created, replay and conflict, and HISTORY ordering, pagination and stale-cursor response. The client codec already parses `items` and `nextCursor`. |
| TV2 | Confirm shared subscription handling for stale generation, revoked membership, malformed input and unavailable authority. The current gateway maps 400 to INVALID_REQUEST, 401 to UNAUTHENTICATED, 404 to NOT_FOUND, 409 to IDEMPOTENCY_CONFLICT and other failures to AUTHORITY_UNAVAILABLE. Confirm the socket close-versus-retry behavior. |
| TV1 | Specify member leave, OWNER remove, OWNER transfer, last OWNER and legacy history visibility. Define which invitation state survives an accept/remove race. |

[Payload proposal and SHA-256 vectors](TV3_ATTACHMENT_SEND_R1_DECISIONS.md) · [GROUP wire and compatibility](../../tv3-full-p0/TV3_GROUP_CHAT_CONTRACT_FINAL.md).

## Reproduce without credentials from a prior run

The bundle differentiates two JARs. The original staging JAR is from `d2ed57b8f5e73259093378c9e0621576d2f1cfc9` and has SHA‑256 `6215547a234d4b434cfe1f9dc66b26d9e9c0c0c22a1734b96307e4d975ab6061`. The Media limits JAR is from `b763f04a2d8e75d9f209db0252a06115f9f953ef` and has SHA‑256 `dfb1605bdcbf835a208094e195b03ac5b9733642e6e08a4a5f3a117e045efbbf`. Historical smoke results apply to the first JAR. Maven Verify 310 applies to the second.

1. Verify SHA‑256 against the handoff manifest. Use Java 21 and PostgreSQL 16.16. The recorded source builds used Maven 3.9.16.
2. Run `backend/staging/verify-loopback.ps1 -Release tv3-full-p0 -Artifact <original-jar> -EvidencePath <new-directory> -Python <python> -HttpsPort 24444 -HttpPort 24081`. The runner uses Docker, OpenSSL, JDK keytool and Python with bcrypt and websocket-client. Caddy binds to loopback for this command. PostgreSQL remains on the internal Compose network. [Compose settings](../../../backend/staging/compose.yaml).
3. The runner generates a disposable CA and leaf with SAN `DNS:nexa-stage.test`, verifies the chain and runs real HTTPS and WSS at `/realtime`. The historical public issuer name, leaf fingerprint and validity are in `tls-local.txt`. The old CA key and ephemeral certificate files were removed with the isolated runtime. Use the new run's CA and SAN. [Historical TLS and runtime report](TV3_FINAL_P0_ACCEPTANCE_REPORT.md).
4. The Auth fixture provisions isolated A/B/C accounts and independent sessions. The probe establishes A/B friendship, tests C isolation, verifies persisted ACK and bidirectional LIVE, correlates committed PostgreSQL messages and compares REST history after restart. It checks that the revoked bearer is rejected by both REST and WSS. Temporary credentials remain within the probe. [Fixture and assertions](../../../backend/staging/verify.py).

The loopback project tears down its own containers and volumes. Physical Android acceptance requires a shared HTTPS/WSS origin verified from both devices, with current trusted TLS and a private credential channel.
