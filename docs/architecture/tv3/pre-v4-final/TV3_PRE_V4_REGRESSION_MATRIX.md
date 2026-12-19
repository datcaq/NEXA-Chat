# Pre-V4 verification scope

Trial observations below refer to d33251e only. This build ran public serving tests listed in results.json. No trial or Android retest.
|Module|State|Evidence and remaining gate|
|---|---|---|
|C01|Backend control|See cross-node and relay logs. APK rerun belongs to TV2.|
|C02|ROOT_CAUSE_UNRESOLVED|Both nodes distinguished expired 404 from injected 503. All four public media control rounds passed. Historical 404 did not justify changing concealment.|
|C03|LAB_ONLY|DIRECT ACK and HISTORY. TV2/TV3 need public route, evidence revision and nullable sender HISTORY binding. No GROUP disclosure.|
|C04|CONTRACT_BLOCKED|Exact nexa.premium.v1 trial echo and scoped replay passed on two JVMs. Public selection and event envelope require TV2 agreement. Unsolicited timeline.live metadata verified in trial only.|
|C05|LAB_ONLY|DIRECT/GROUP visible references and retry conflicts. Public quote redaction and SEND/ACK/HISTORY/LIVE shape pending TV2/TV3.|
|C06|LAB_ONLY|DIRECT_VISIBLE and SELF_ONLY. TV2/TV3 need public mutation, revision and aggregate event wire.|
|C07|LAB_ONLY|Ordered atomic settlement, operation cancellation, retry, quota and download. Public operation path and download mapping pending TV2/TV3.|
|C08|LAB_ONLY|Per-send consent validated. Public representation depends on canonical typed transport.|
|C09|LAB_ONLY|WAV upload and authorized playback. Public playback and envelope depend on typed transport.|
|C10|IMPLEMENTATION_PENDING|Canonical snapshot, negotiated timeline.page replay, Voice preview, observed prefix and unread reset verified in trial. Bidirectional cross-node trial push verified. Public HISTORY mapping still pending. Do not order ambiguous legacy rows by timestamp. TV1 data policy needed for ambiguous conversion.|
|C11|Existing controls|No new client acceptance.|
|C12|Isolated package|No VPS or production activation.|

TV2 reference 25896921d705b17bc507a8b0df8647316eb701c5. Public Premium keys require joint approval. See results.json for this build.
