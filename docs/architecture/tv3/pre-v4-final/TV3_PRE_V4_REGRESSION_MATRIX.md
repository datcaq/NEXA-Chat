# Pre-V4 verification scope
|Module|State|Evidence and remaining gate|
|---|---|---|
|C01|Backend control|See cross-node and relay logs. APK rerun belongs to TV2.|
|C02|ROOT_CAUSE_UNRESOLVED|Prior bounded runs only. Historical 404 did not justify changing concealment.|
|C03|LAB_ONLY|DIRECT ACK and HISTORY. TV2/TV3 need public route, evidence revision and nullable sender HISTORY binding. No GROUP disclosure.|
|C04|CONTRACT_BLOCKED|Lab replay on explicit sync. TV2/TV3 need official authenticated subscription and replay envelope. No unsolicited Premium push claim.|
|C05|LAB_ONLY|DIRECT/GROUP visible references and retry conflicts. Public quote redaction and SEND/ACK/HISTORY/LIVE shape pending TV2/TV3.|
|C06|LAB_ONLY|DIRECT_VISIBLE and SELF_ONLY. TV2/TV3 need public mutation, revision and aggregate event wire.|
|C07|LAB_ONLY|Ordered atomic settlement, operation cancellation, retry, quota and download. Public operation path and download mapping pending TV2/TV3.|
|C08|LAB_ONLY|Per-send consent validated. Public representation depends on canonical typed transport.|
|C09|LAB_ONLY|WAV upload and authorized playback. Public playback and envelope depend on typed transport.|
|C10|IMPLEMENTATION_PENDING|Canonical lab snapshot only. TV3 must integrate typed LIVE, Inbox, read and unread. Do not order ambiguous legacy rows by timestamp. TV1 data policy needed for ambiguous conversion.|
|C11|Existing controls|No new client acceptance.|
|C12|Isolated package|No VPS or production activation.|

TV2 reference 16df366e3b9bdccdcd1aa3aa8be7824b9a9a6125, TV2-P2-PREMIUM.md explicitly scopes the six transports to lab. A serving key cannot be inferred from an isolated path.
