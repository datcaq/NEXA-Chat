# G14 PostgreSQL matrix

The scenarios below are derived from the execution brief. The original TV2 nine-case file was unavailable in inspected sources.

| Case | Candidate evidence | Remaining check |
| --- | --- | --- |
| REG-01 | PostgreSQL NULL frontier and HTTP HISTORY_UNAVAILABLE | Owner cutoff review |
| REG-02 | Real WSS SEND and ACK with two committed sequences, plus existing negative membership tests | Android approval |
| REG-03 | Shared WSS subscribe, reply LIVE and exact retry suppression | Android approval |
| REG-04 | Existing fixed-watermark and migration fail-closed checks | Explicit HTTP boundary samples beyond focused scope |
| REG-05 | Existing period/revision stale cursor checks and HTTP two-page read | Full client recovery acceptance |
| REG-06 | Joined HTTP/TLS WSS regression rejects the old cursor and queued LIVE during a real invitation rejoin | Android run pending |
| REG-07 | Existing revocation at enqueue and dispatch through HTTP remove | Owner acceptance |
| REG-08 | HTTP history unavailable, concealed denial, stale cursor and 503 with recovery after simulated stream-table outage | Physical network-interruption acceptance pending |
| REG-09 | Rejoin rejects the old subscription generation and admits a fresh subscription. Revocation is observable through the existing HTTP subscription action. | TV2 approval of client observation and cleanup |

Group, period, sequence and eligibility checks run under the existing conversation/session/account/period transaction fences. No socket write occurs in the database transaction.
