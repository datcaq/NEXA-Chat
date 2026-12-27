# TV2 Premium P2 handoff

Parent 5c6e6f00d972b84a18d3ac06699f3501b0403ffc. No production changes.
TV3 publication [5f5d02c1](https://github.com/datcaq/NEXA-Chat/tree/5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4/docs/architecture/tv3/final-runtime) supplies serving-openapi.json, isolated openapi.json, events.schema.json and vectors.json.
[Release](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-group-lifecycle-2211c9f025) tested source 2211c9f0255072221b23854fdac0a149b74e7f4f.
ZIP SHA-256 6f407e06ef96d7d3811d1be3e2b5d80ae51dc64300fe76dad428d610fc10a9b0.
JAR SHA-256 87c2aeb0853920ee28305ad8ec6110180967a2baa180973c619fa455035f9b9c verified on app, replica and legacy.
Used the published source runtime/start.ps1 without -Serving, fresh private DB and verified disposable CA on 127.0.0.1 ports 33443 through 33445. The portable serving profile does not expose the lab.
Host Python runtime/probe.py exercised authenticated HTTPS and WSS against the Java backend. Android JVM tests used MockWebServer. No Android device or live Android client result.

## All six features are PARTIAL with public activation BLOCKED

Use only explicit disposable debug admission and a current bearer. All suffixes below are relative to /api/lab/v3/{room}/{lineage}/{revision}. Bind the viewer's current directAuthorityId or GROUP membershipPeriod and visibilityRevision. Discard callbacks, projections and media upon retirement. Never translate these routes to public paths.

| Feature | Isolated contract and TV1 boundary |
|---|---|
| Reply | POST /reply {clientMessageId,body,replyToMessageId} returns {messageId,clientMessageId,replyToMessageId}. GET /history/{message}/reply returns {replyToMessageId}. Resolve only visible content. Clear on null or denial. Await public SEND/HISTORY/LIVE correlation. |
| Reaction | GET or PUT /reactions/{message}. PUT {operationId,expectedRevision,emoji} with null removal. Response {messageId,revision,mine,counts,scope} with decimal strings. Enforce DIRECT_VISIBLE or GROUP SELF_ONLY. Await public mutation and disclosure contract. |
| Receipt | DIRECT recipient PUT /delivery/{message} empty, 204. Sender GET /history/{message}/receipt returns {messageId,deliveredAt,readAt} with nullable times. Require persisted recipient evidence or committed read. No ACK inference. read-receipt.v1 false. |
| GROUP MEDIA | PUT /uploads/{op} raw MIME bytes and X-Content-SHA256 returns {attachmentId}. DELETE by operation before settlement. POST /media {clientMessageId,attachmentIds,body?} returns {messageId}. Preserve order of 1 to 8 IDs. GET /history/{message}/media returns [{id,mime,length,sha}]. Append /{upload}?offset=N for binary chunks or GET /history/{message}/stream/{upload}. Await public GROUP settlement, quota and retrieval contract. |
| Voice | PUT /voice/{operation} audio/wav with SHA header returns {mime,codec,rate,samples,millis,bytes,sha256}. DELETE same path to cancel. POST /typed/{operation}/VOICE empty. GET /typed/{message}/audio audio/wav. Await public codec and playback authorization. |
| Location | POST /typed/{operation}/LOCATION {consent:true,point:{latitude,longitude,accuracyMeters?}}. Require explicit consent per send. Await public consent and disclosure contract. |

Typed sends and GET /typed/{message} return {id,seq,created_at,kind,latitude,longitude,accuracy,sha256}. GET /typed returns [{id,sequence,created_at,kind}]. Keep unified timeline off.
Only receipt has a corresponding explicit false flag. No approved public gates observed for the other five. Public read-cursor.v1 does not grant sender receipt disclosure. Preserve the existing foreground socket. Lab /realtime requires negotiated nexa.premium.lab.v1 before premium.sync. Event kinds READ_ADVANCED, DELIVERY_CONFIRMED and SUMMARY_CHANGED are scoped by lineage, visibility and revision. Do not register production Premium WSS.

## Regression and sanitized probe output

41 focused JVM tests passed, zero failed or skipped. LabTransportTest 27, MessageActionsTest 6, PremiumEvidenceTest 5, GroupMediaTransferTest 3. The fixture retains only the reaction transitions from direct-actions and group-actions plus sender receipt timestamps from receipt-vector. Message and operation UUIDs are replaced at test time. No production credentials or account data.
The following lines are host probe checkpoints, not device test counts.

    127.0.0.1:33443 {'capabilities': {'read-receipt.v1': False, 'inbox.v1': True, 'read-cursor.v1': False}}
    PASS real HTTPS A/B/C, WSS v2, timestamp, preview
    127.0.0.1:33444 {'capabilities': {'read-cursor.v1': True, 'inbox.v1': True, 'chat-archive.v1': True, 'work-classification.v1': True, 'session-management.v1': True, 'read-receipt.v1': False}}
    127.0.0.1:33445 {'capabilities': {'inbox.v1': True, 'read-cursor.v1': True, 'read-receipt.v1': False, 'session-management.v1': True, 'work-classification.v1': True, 'chat-archive.v1': True}}
    PASS two-node first observed prefix
    PASS UNREAD=1 and v3.1 projection
    PASS restart and cross-instance REST reconciliation SUMMARY_CHANGED|2
    PASS recipient ACK and authorized sender history
    PASS negotiated WSS replay across replicas
    PASS concealed self-reference and changed authorized parent conflict
    PASS reply + scoped reaction DIRECT_VISIBLE
    PASS fenced snapshot identity and quote
    PASS typed sequence, consent, retry/conflict, authorized playback and outsider denial
    PASS concealed self-reference and changed authorized parent conflict
    PASS reply + scoped reaction SELF_ONLY
    PASS fenced snapshot identity and quote
    PASS typed sequence, consent, retry/conflict, authorized playback and outsider denial
    PASS GROUP upload/retry/settle/download
    PASS caption sentinel, eight attachments, duplicate and oversize rejection
    PASS ordered GROUP captionless retry and reorder conflict
    PASS concurrent upload retry, pending/committed/capacity rejection, release
    PASS full file bytes 11000016
    PASS PNG JPEG MP4 structure, MIME, hash, expiry, cancellation, concurrent settlement, rollback, cross-account denial
    PASS voice and media after process restart
    PASS cancellation, logout and removal during download plus interrupted upload
    PASS GROUP observed prefix, outsider denial, retirement and fresh period
    PASS HTTP leave during upload and download, stale settlement and old attachment after rejoin
    PASS retired session rejected across instances
    PASS restored 9 table digests including Flyway lineage on isolated clone
    PASS clone GROUP and VOICE byte checksums with linkage
    PASS populated typed data rejected by migration precondition on restored clone
