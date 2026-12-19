# Executable scope

| IDs | Evidence |
|---|---|
| GL01–GL06, GN01–GN06 | lifecycle.py, owner and outsider ACL, terminal invite, member read and text |
| GL07–GL14, GN07–GN11, GN18 | lifecycle.py, subscription.retired, fresh UUID and first delivery. Maven GroupWssCandidatePostgresTest controls queued delivery |
| GL15–GL19 | lifecycle.py and policy.py, ordered prefix, stale cursor, Work/Archive and global counts |
| GL20, GN12–GN15 | lifecycle_races.py concurrent requests and restored clone. HTTP outcomes are recorded without assuming scheduler order |
| GN16–GN17 | probe.py paired partial upload and download barriers with HTTP removal and voluntary departure. Lab only |
| GN19 | lifecycle_extra.py concurrent logout and send, unrelated session retained |
| GN20 | policy.py password change while subscribed to GROUP. All sessions retired |
| Extra | lifecycle_extra.py accept/reject and stale read/rejoin. Maven owner constraints, rollback, stale Leave, concurrent acceptance. |

Maven clean verify is the only suite total. Runtime probes are separate. No claim for disband, invitation cancellation, new avatar disclosure, public GROUP media, production or cross-device Android verification.
