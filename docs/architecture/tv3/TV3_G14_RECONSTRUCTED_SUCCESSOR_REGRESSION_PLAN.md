# Reconstructed successor regression plan

**ORIGINAL ARTIFACT NOT RECOVERED.** This mapping is derived from the G14 execution brief and earlier feedback. TV1 is requested to review policy coverage. TV2 is requested to supply the original artifact or review the mapping and Android behavior.

| Case | Finding and policy | Backend witness | Pending acceptance |
| --- | --- | --- | --- |
| 01 Legacy NULL | F06 / H01, H07 | Migration preserves NULL and history returns 409 before valid initialization. | TV1 policy review of witness. |
| 02 Prospective SEND | F06 / H01, H02 | Cutoff waits on PostgreSQL allocator. Audit outage rolls back cutoff and sequence. | Additional mixed cutoff, invite and removal race witness. |
| 03 Fresh subscribe and LIVE | F07 / H02, H06 | TLS WSS subscribe, ACK and fresh LIVE after prospective cutoff. | Android wire acceptance. |
| 04 Inclusive boundary | F05 / H01, H02 | Sequence 1 predates cutoff 2, and history starts at sequence 2. | Independent cross-check. |
| 05 Cursor lineage | F02, F05 / H02, H03, H07 | Snapshot pagination, actor/revision rejection and stale period cursor denial. | Android recovery. |
| 06 Rejoin isolation | F01, F03 / H03, H04 | Real invitation rejoin, distinct period, denied queued LIVE and old cursor. | Old unpersisted WSS operation contract and attachments. |
| 07 Revoked dispatch | F03, F04, F07 / H04, H05, H06 | Removal at enqueue and dispatch, OWNER transfer and ADMIN removal witnesses. | Independent observation review. |
| 08 Error semantics | F02, F08 / H02, H07 | HTTP unavailable history, concealed 404, invalid cursor and simulated DB outage. | Android transport recovery. |
| 09 Idle/reconnect | F01, F04 / H03, H06 | Idle sweep slot release, existing HTTP denial and fresh generation on reconnect. | Explicit Android observation bound. |
